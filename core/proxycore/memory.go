package proxycore

import (
	"math"
	"runtime"
	"runtime/debug"
	"runtime/metrics"
	"strconv"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

const (
	defaultLowMemGCPercent  = 30
	standardGCPercent       = 100
	defaultIdleTrimInterval = 5 * time.Minute
	idleTrafficRateCapBytes = 256 * 1024 // 256 KB/s low-load threshold on mobile
)

// GetGoRuntimeMemoryBytes returns the Go runtime's active memory footprint matching GOMEMLIMIT
// accounting (/memory/classes/total:bytes minus /memory/classes/heap/released:bytes) without STW.
// Falls back to runtime.MemStats (Sys - HeapReleased) if the runtime metrics are unavailable.
func GetGoRuntimeMemoryBytes() uint64 {
	samples := [2]metrics.Sample{
		{Name: "/memory/classes/total:bytes"},
		{Name: "/memory/classes/heap/released:bytes"},
	}
	metrics.Read(samples[:])
	if samples[0].Value.Kind() == metrics.KindUint64 && samples[1].Value.Kind() == metrics.KindUint64 {
		total := samples[0].Value.Uint64()
		released := samples[1].Value.Uint64()
		if total > released {
			return total - released
		}
	}
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	if ms.Sys > ms.HeapReleased {
		return ms.Sys - ms.HeapReleased
	}
	return ms.Sys
}

// parseProcSmapsRollupPSS extracts the "Pss:" value (in kB) from /proc/self/smaps_rollup content
// and returns it in bytes, or 0 if missing or malformed.
func parseProcSmapsRollupPSS(raw string) uint64 {
	return parseProcKBField(raw, "Pss:")
}

// parseProcStatusRssAnon extracts the "RssAnon:" value (in kB) from /proc/self/status content
// and returns it in bytes, or 0 if missing or malformed.
func parseProcStatusRssAnon(raw string) uint64 {
	return parseProcKBField(raw, "RssAnon:")
}

func parseProcKBField(raw, prefix string) uint64 {
	for _, line := range strings.Split(raw, "\n") {
		trimmed := strings.TrimSpace(line)
		if !strings.HasPrefix(trimmed, prefix) {
			continue
		}
		rest := strings.TrimSpace(strings.TrimPrefix(trimmed, prefix))
		fields := strings.Fields(rest)
		if len(fields) == 0 {
			return 0
		}
		val, err := strconv.ParseUint(fields[0], 10, 64)
		if err != nil || val == 0 {
			return 0
		}
		if len(fields) >= 2 && !strings.EqualFold(fields[1], "kb") {
			return 0
		}
		if val > math.MaxUint64/1024 {
			return 0
		}
		return val * 1024
	}
	return 0
}

func computeFreedBytesEstimate(beforeGo, afterGo, beforePSS, afterPSS, beforeRSS, afterRSS uint64) uint64 {
	var goFreed, pssFreed, rssFreed uint64
	if beforeGo > afterGo {
		goFreed = beforeGo - afterGo
	}
	if beforePSS > afterPSS {
		pssFreed = beforePSS - afterPSS
	}
	if beforeRSS > afterRSS {
		rssFreed = beforeRSS - afterRSS
	}
	freed := max(goFreed, pssFreed)
	if freed == 0 {
		freed = rssFreed
	}
	return freed
}

// MemoryController manages dynamic Go GC tuning, GOMEMLIMIT soft limits,
// on-demand and scheduled memory reclamation, and low-load periodic cleanup.
type MemoryController struct {
	mu                 sync.Mutex
	lowMemoryMode      bool
	memoryLimitMB      int
	gcPercent          int
	lastTrimmedAt      string
	lastTrimReason     string
	freedBytesEstimate uint64

	trafficRateFn func() int64

	bgMu        sync.Mutex
	idleStopCh  chan struct{}
	idleRunning bool
	timers      map[*time.Timer]struct{}
}

// NewMemoryController creates a MemoryController initialized with mobile low-memory settings.
func NewMemoryController(lowMemoryMode bool, limitMB int) *MemoryController {
	mc := &MemoryController{
		lowMemoryMode: lowMemoryMode,
		memoryLimitMB: clampMemoryLimitMB(limitMB),
		gcPercent:     standardGCPercent,
		timers:        make(map[*time.Timer]struct{}),
	}
	mc.applyRuntimeLimitsLocked()
	return mc
}

// Configure updates low-memory mode and soft memory limit (in MiB) and applies them immediately.
func (c *MemoryController) Configure(lowMemoryMode bool, limitMB int) {
	c.mu.Lock()
	c.lowMemoryMode = lowMemoryMode
	c.memoryLimitMB = clampMemoryLimitMB(limitMB)
	c.applyRuntimeLimitsLocked()
	c.mu.Unlock()
}

// SetTrafficRateFn registers a lock-free callback returning current combined proxy throughput (bytes/sec).
func (c *MemoryController) SetTrafficRateFn(fn func() int64) {
	c.mu.Lock()
	c.trafficRateFn = fn
	c.mu.Unlock()
}

// OptimizeNow executes a Go GC cycle, returns unused heap spans to the OS via FreeOSMemory,
// and returns updated MemoryStats.
func (c *MemoryController) OptimizeNow(reason string) model.MemoryStats {
	cleanReason := strings.TrimSpace(reason)
	if cleanReason == "" {
		cleanReason = "manual"
	}

	beforeGo := GetGoRuntimeMemoryBytes()
	beforePSS := GetProcessPSSBytes()
	beforeRSS := GetProcessRSSBytes()

	runtime.GC()
	debug.FreeOSMemory()

	afterGo := GetGoRuntimeMemoryBytes()
	afterPSS := GetProcessPSSBytes()
	afterRSS := GetProcessRSSBytes()

	freed := computeFreedBytesEstimate(beforeGo, afterGo, beforePSS, afterPSS, beforeRSS, afterRSS)

	c.mu.Lock()
	c.lastTrimmedAt = time.Now().Format(time.RFC3339)
	c.lastTrimReason = cleanReason
	c.freedBytesEstimate = freed
	c.mu.Unlock()

	return c.Stats()
}

// ScheduleOptimize schedules a one-shot delayed memory optimization (e.g. 3s after proxy start).
func (c *MemoryController) ScheduleOptimize(delay time.Duration, reason string) {
	if delay <= 0 {
		go func() {
			c.OptimizeNow(reason)
		}()
		return
	}

	c.bgMu.Lock()
	var t *time.Timer
	t = time.AfterFunc(delay, func() {
		c.bgMu.Lock()
		delete(c.timers, t)
		c.bgMu.Unlock()
		c.OptimizeNow(reason)
	})
	c.timers[t] = struct{}{}
	c.bgMu.Unlock()
}

// StartIdleLoop launches the background periodic low-load memory cleanup loop.
func (c *MemoryController) StartIdleLoop(interval time.Duration) {
	if interval <= 0 {
		interval = defaultIdleTrimInterval
	}

	c.bgMu.Lock()
	if c.idleRunning {
		c.bgMu.Unlock()
		return
	}
	stopCh := make(chan struct{})
	c.idleStopCh = stopCh
	c.idleRunning = true
	c.bgMu.Unlock()

	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()

		for {
			select {
			case <-stopCh:
				return
			case <-ticker.C:
				c.maybeRunIdleCleanup()
			}
		}
	}()
}

// StopBackground halts the periodic idle cleanup loop and cancels all pending scheduled trims.
func (c *MemoryController) StopBackground() {
	c.bgMu.Lock()
	if c.idleRunning && c.idleStopCh != nil {
		close(c.idleStopCh)
		c.idleStopCh = nil
		c.idleRunning = false
	}
	for t := range c.timers {
		t.Stop()
		delete(c.timers, t)
	}
	c.bgMu.Unlock()
}

// Stats snapshots live OS RSS/PSS, Go runtime memory, heap stats, goroutine count, and tuning parameters.
func (c *MemoryController) Stats() model.MemoryStats {
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	rss := GetProcessRSSBytes()
	pss := GetProcessPSSBytes()
	goRuntime := GetGoRuntimeMemoryBytes()

	c.mu.Lock()
	defer c.mu.Unlock()

	return model.MemoryStats{
		ProcessRSSBytes:    rss,
		ProcessPSSBytes:    pss,
		GoRuntimeBytes:     goRuntime,
		GoHeapAllocBytes:   ms.HeapAlloc,
		GoHeapInuseBytes:   ms.HeapInuse,
		GoHeapSysBytes:     ms.HeapSys,
		GoSysBytes:         ms.Sys,
		Goroutines:         runtime.NumGoroutine(),
		GCPercent:          c.gcPercent,
		MemoryLimitMB:      c.memoryLimitMB,
		LowMemoryMode:      c.lowMemoryMode,
		LastTrimmedAt:      c.lastTrimmedAt,
		LastTrimReason:     c.lastTrimReason,
		FreedBytesEstimate: c.freedBytesEstimate,
	}
}

func (c *MemoryController) maybeRunIdleCleanup() {
	c.mu.Lock()
	lowMem := c.lowMemoryMode
	rateFn := c.trafficRateFn
	c.mu.Unlock()

	if !lowMem {
		return
	}
	if rateFn != nil && rateFn() >= idleTrafficRateCapBytes {
		return
	}
	c.OptimizeNow("idle_periodic_trim")
}

func (c *MemoryController) applyRuntimeLimitsLocked() {
	if !c.lowMemoryMode {
		c.gcPercent = standardGCPercent
		debug.SetGCPercent(standardGCPercent)
		debug.SetMemoryLimit(math.MaxInt64)
		return
	}
	c.gcPercent = defaultLowMemGCPercent
	debug.SetGCPercent(defaultLowMemGCPercent)
	debug.SetMemoryLimit(int64(c.memoryLimitMB) << 20)
}

func clampMemoryLimitMB(limitMB int) int {
	if limitMB <= 0 {
		return model.DefaultMemoryLimitMB
	}
	if limitMB < model.MinMemoryLimitMB {
		return model.MinMemoryLimitMB
	}
	if limitMB > model.MaxMemoryLimitMB {
		return model.MaxMemoryLimitMB
	}
	return limitMB
}
