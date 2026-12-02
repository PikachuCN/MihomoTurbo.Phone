package proxycore

import (
	"math"
	"runtime"
	"runtime/debug"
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

	beforeRSS := GetProcessRSSBytes()
	runtime.GC()
	debug.FreeOSMemory()
	afterRSS := GetProcessRSSBytes()

	var freed uint64
	if beforeRSS > afterRSS {
		freed = beforeRSS - afterRSS
	}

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

// Stats snapshots live OS RSS, Go heap stats, goroutine count, and tuning parameters.
func (c *MemoryController) Stats() model.MemoryStats {
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	rss := GetProcessRSSBytes()

	c.mu.Lock()
	defer c.mu.Unlock()

	return model.MemoryStats{
		ProcessRSSBytes:    rss,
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
