package proxycore

import (
	"fmt"
	"math"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

const (
	// realSpeedWindowSize is the number of 500ms buckets in the sustained sliding window (4 * 500ms = 2.0s).
	realSpeedWindowSize        = 4
	realSpeedBucketFlushMin    = 450 * time.Millisecond
	realSpeedMinBucketDuration = 250 * time.Millisecond
	realSpeedMaxFirstSeenAge   = 1500 * time.Millisecond
	realSpeedMaxFutureSkew     = 500 * time.Millisecond
	realSpeedMaxTickInterval   = 3 * time.Second
	realSpeedActiveFloorMbps   = 0.5
	realSpeedDiagDirectMinMbps = 5.0
	realSpeedDiagCooldown      = 10 * time.Second
	realSpeedDirectCooldown    = 15 * time.Second
	realSpeedDiagDirectKey     = "\x00DIRECT"
	realSpeedDiagUnmappedPref  = "\x00UNMAPPED:"
)

// RealSpeedSample describes a newly observed sustained 2-second real-usage peak speed
// attributed to one leaf proxy node.
type RealSpeedSample struct {
	ProxyName    string
	NodeID       string
	DownloadMbps float64
	UploadMbps   float64
	ObservedAt   string
}

type connTrafficRecord struct {
	ID            string
	LeafProxy     string
	IsInner       bool
	DownloadTotal int64
	UploadTotal   int64
	Start         time.Time
	Closed        bool
}

type connByteSnap struct {
	down int64
	up   int64
}

type bytePair struct {
	down int64
	up   int64
}

type speedPair struct {
	dl float64
	ul float64
}

type proxySpeedWindow struct {
	samples   [realSpeedWindowSize]speedPair
	count     int
	pos       int
	idleTicks int
}

func (w *proxySpeedWindow) push(dl, ul float64) {
	w.samples[w.pos] = speedPair{dl: dl, ul: ul}
	w.pos = (w.pos + 1) % realSpeedWindowSize
	if w.count < realSpeedWindowSize {
		w.count++
	}
	if dl < realSpeedActiveFloorMbps && ul < realSpeedActiveFloorMbps {
		w.idleTicks++
	} else {
		w.idleTicks = 0
	}
}

func (w *proxySpeedWindow) sustained() (dlMbps, ulMbps float64) {
	if w.count < realSpeedWindowSize {
		return 0, 0
	}
	dlMbps = computeSustained4(w.samples[0].dl, w.samples[1].dl, w.samples[2].dl, w.samples[3].dl)
	ulMbps = computeSustained4(w.samples[0].ul, w.samples[1].ul, w.samples[2].ul, w.samples[3].ul)
	return dlMbps, ulMbps
}

func computeSustained4(a, b, c, d float64) float64 {
	if a < realSpeedActiveFloorMbps || b < realSpeedActiveFloorMbps || c < realSpeedActiveFloorMbps || d < realSpeedActiveFloorMbps {
		return 0
	}
	s0, s1, s2, s3 := sort4(a, b, c, d)
	avg := (s0 + s1 + s2 + s3) / 4.0
	if capVal := s1 * 2.5; avg > capVal {
		avg = capVal
	}
	return roundSpeed2(avg)
}

func sort4(a, b, c, d float64) (float64, float64, float64, float64) {
	if a > b {
		a, b = b, a
	}
	if c > d {
		c, d = d, c
	}
	if a > c {
		a, c = c, a
	}
	if b > d {
		b, d = d, b
	}
	if b > c {
		b, c = c, b
	}
	return a, b, c, d
}

// realSpeedTracker tracks per-connection byte deltas at 250ms sub-ticks, aggregates deltas
// into 500ms buckets, smooths via a 4-bucket (2-second) active sliding window with anti-spike
// protection, and emits upward peak speed discoveries.
type realSpeedTracker struct {
	mu          sync.Mutex
	lastSubTick time.Time
	bucketStart time.Time
	prevConns   map[string]connByteSnap
	bucketDelta map[string]bytePair
	windows     map[string]*proxySpeedWindow
	highWater   map[string]speedPair
	lastDiagAt  map[string]time.Time
}

func newRealSpeedTracker() *realSpeedTracker {
	return &realSpeedTracker{
		prevConns:   make(map[string]connByteSnap),
		bucketDelta: make(map[string]bytePair),
		windows:     make(map[string]*proxySpeedWindow),
		highWater:   make(map[string]speedPair),
		lastDiagAt:  make(map[string]time.Time),
	}
}

func (t *realSpeedTracker) Reset() {
	if t == nil {
		return
	}
	t.mu.Lock()
	t.lastSubTick = time.Time{}
	t.bucketStart = time.Time{}
	t.prevConns = make(map[string]connByteSnap)
	t.bucketDelta = make(map[string]bytePair)
	t.windows = make(map[string]*proxySpeedWindow)
	t.highWater = make(map[string]speedPair)
	t.lastDiagAt = make(map[string]time.Time)
	t.mu.Unlock()
}

func (t *realSpeedTracker) ResetWindows() {
	if t == nil {
		return
	}
	t.mu.Lock()
	t.lastSubTick = time.Time{}
	t.bucketStart = time.Time{}
	t.prevConns = make(map[string]connByteSnap)
	t.bucketDelta = make(map[string]bytePair)
	t.windows = make(map[string]*proxySpeedWindow)
	t.lastDiagAt = make(map[string]time.Time)
	t.mu.Unlock()
}

func (t *realSpeedTracker) SyncBaseline(proxyName string, dlMbps, ulMbps float64) {
	if t == nil {
		return
	}
	name := strings.TrimSpace(proxyName)
	if name == "" {
		return
	}
	t.mu.Lock()
	if dlMbps <= 0 && ulMbps <= 0 {
		delete(t.highWater, name)
	} else {
		t.highWater[name] = speedPair{
			dl: roundSpeed2(max(0, dlMbps)),
			ul: roundSpeed2(max(0, ulMbps)),
		}
	}
	t.mu.Unlock()
}

func (t *realSpeedTracker) ObserveSubTickDetailed(
	now time.Time,
	conns []connTrafficRecord,
	metaLookup func(name string) (ProxyRuntimeMeta, bool),
) ([]RealSpeedSample, []string) {
	if t == nil || metaLookup == nil {
		return nil, nil
	}
	if now.IsZero() {
		now = time.Now()
	}

	t.mu.Lock()
	defer t.mu.Unlock()

	nextConns := make(map[string]connByteSnap, len(conns))

	if t.lastSubTick.IsZero() || now.Sub(t.lastSubTick) > realSpeedMaxTickInterval || now.Before(t.lastSubTick) {
		for _, c := range conns {
			if c.ID == "" || c.IsInner || c.Closed {
				continue
			}
			nextConns[c.ID] = connByteSnap{down: c.DownloadTotal, up: c.UploadTotal}
		}
		t.prevConns = nextConns
		t.bucketDelta = make(map[string]bytePair)
		t.windows = make(map[string]*proxySpeedWindow)
		t.lastSubTick = now
		t.bucketStart = now
		return nil, nil
	}

	t.lastSubTick = now
	if t.bucketStart.IsZero() || now.Before(t.bucketStart) {
		t.bucketStart = now
	}

	metaCache := make(map[string]ProxyRuntimeMeta)
	unmappedCache := make(map[string]bool)

	for _, c := range conns {
		if c.ID == "" || c.IsInner {
			continue
		}
		if !c.Closed {
			nextConns[c.ID] = connByteSnap{down: c.DownloadTotal, up: c.UploadTotal}
		}

		leaf := strings.TrimSpace(c.LeafProxy)
		if leaf == "" {
			continue
		}

		var bucketKey string
		if strings.EqualFold(leaf, "DIRECT") {
			bucketKey = realSpeedDiagDirectKey
		} else if isIgnoredRealSpeedProxy(leaf) {
			continue
		} else if unmappedCache[leaf] {
			bucketKey = realSpeedDiagUnmappedPref + leaf
		} else if _, cached := metaCache[leaf]; cached {
			bucketKey = leaf
		} else {
			meta, ok := metaLookup(leaf)
			if !ok {
				unmappedCache[leaf] = true
				bucketKey = realSpeedDiagUnmappedPref + leaf
			} else if meta.Kind == "group" || meta.Kind == "builtin" || meta.Kind == "vpn" {
				continue
			} else if meta.NodeID == "" {
				unmappedCache[leaf] = true
				bucketKey = realSpeedDiagUnmappedPref + leaf
			} else {
				metaCache[leaf] = meta
				bucketKey = leaf
			}
		}

		var dDown, dUp int64
		if prev, seen := t.prevConns[c.ID]; seen {
			if c.DownloadTotal > prev.down {
				dDown = c.DownloadTotal - prev.down
			}
			if c.UploadTotal > prev.up {
				dUp = c.UploadTotal - prev.up
			}
		} else if !c.Closed && !c.Start.IsZero() {
			age := now.Sub(c.Start)
			if age >= -realSpeedMaxFutureSkew && age <= realSpeedMaxFirstSeenAge {
				if c.DownloadTotal > 0 {
					dDown = c.DownloadTotal
				}
				if c.UploadTotal > 0 {
					dUp = c.UploadTotal
				}
			}
		}

		if dDown > 0 || dUp > 0 {
			bp := t.bucketDelta[bucketKey]
			bp.down += dDown
			bp.up += dUp
			t.bucketDelta[bucketKey] = bp
		}
	}
	t.prevConns = nextConns

	elapsed := now.Sub(t.bucketStart)
	if elapsed < realSpeedBucketFlushMin {
		return nil, nil
	}
	if elapsed < realSpeedMinBucketDuration {
		elapsed = realSpeedMinBucketDuration
	}
	dtSec := elapsed.Seconds()
	t.bucketStart = now

	deltaByProxy := t.bucketDelta
	t.bucketDelta = make(map[string]bytePair)

	activeKeys := make(map[string]struct{}, len(deltaByProxy)+len(t.windows))
	for name := range deltaByProxy {
		activeKeys[name] = struct{}{}
	}
	for name := range t.windows {
		activeKeys[name] = struct{}{}
	}

	var peaks []RealSpeedSample
	var diags []string
	observedAt := now.Format(time.RFC3339)

	for name := range activeKeys {
		bp := deltaByProxy[name]
		instDl := bytesToDecimalMbps(bp.down, dtSec)
		instUl := bytesToDecimalMbps(bp.up, dtSec)

		win := t.windows[name]
		if win == nil {
			if instDl < realSpeedActiveFloorMbps && instUl < realSpeedActiveFloorMbps {
				continue
			}
			win = &proxySpeedWindow{}
			t.windows[name] = win
		}
		win.push(instDl, instUl)

		if win.idleTicks >= realSpeedWindowSize {
			delete(t.windows, name)
			continue
		}

		sustainedDl, sustainedUl := win.sustained()

		if name == realSpeedDiagDirectKey {
			if (sustainedDl >= realSpeedDiagDirectMinMbps || sustainedUl >= realSpeedDiagDirectMinMbps) &&
				t.shouldEmitDiagLocked(name, now, realSpeedDirectCooldown) {
				diags = append(diags, fmt.Sprintf(
					"观测到 2s 高速直连流量（DIRECT，下行 %.1f / 上行 %.1f Mbps），已按规则排除不计入代理节点",
					sustainedDl, sustainedUl,
				))
			}
			continue
		}

		if sustainedDl < model.RealSpeedMinValidMbps && sustainedUl < model.RealSpeedMinValidMbps {
			continue
		}

		if strings.HasPrefix(name, realSpeedDiagUnmappedPref) {
			rawName := strings.TrimPrefix(name, realSpeedDiagUnmappedPref)
			if t.shouldEmitDiagLocked(name, now, realSpeedDiagCooldown) {
				diags = append(diags, fmt.Sprintf(
					"观测到未映射代理「%s」2s 持续流量（下行 %.1f / 上行 %.1f Mbps）",
					rawName, sustainedDl, sustainedUl,
				))
			}
			continue
		}

		meta, ok := metaCache[name]
		if !ok {
			meta, ok = metaLookup(name)
			if !ok {
				continue
			}
		}

		hw := t.highWater[name]
		baseDl := max(meta.RealPeakDownloadMbps, hw.dl)
		baseUl := max(meta.RealPeakUploadMbps, hw.ul)

		dlImproves := qualifiesRealPeakGain(baseDl, sustainedDl)
		ulImproves := qualifiesRealPeakGain(baseUl, sustainedUl)
		if !dlImproves && !ulImproves {
			continue
		}

		sample := RealSpeedSample{
			ProxyName:  name,
			NodeID:     meta.NodeID,
			ObservedAt: observedAt,
		}
		nextHW := speedPair{dl: baseDl, ul: baseUl}
		if dlImproves {
			sample.DownloadMbps = sustainedDl
			nextHW.dl = sustainedDl
		}
		if ulImproves {
			sample.UploadMbps = sustainedUl
			nextHW.ul = sustainedUl
		}
		t.highWater[name] = nextHW
		peaks = append(peaks, sample)
	}

	return peaks, diags
}

func (t *realSpeedTracker) shouldEmitDiagLocked(key string, now time.Time, cooldown time.Duration) bool {
	if last, ok := t.lastDiagAt[key]; ok && now.Sub(last) < cooldown {
		return false
	}
	t.lastDiagAt[key] = now
	return true
}

func isIgnoredRealSpeedProxy(name string) bool {
	if _, reserved := mihomoReservedTargets[name]; reserved {
		return true
	}
	switch strings.ToUpper(strings.TrimSpace(name)) {
	case "DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL":
		return true
	default:
		return false
	}
}

func qualifiesRealPeakGain(current, observed float64) bool {
	if observed < model.RealSpeedMinValidMbps {
		return false
	}
	if current <= 0 {
		return true
	}
	return observed >= current+model.RealSpeedMinAbsoluteGainMbps &&
		observed >= current*(1.0+model.RealSpeedMinRelativeGainRatio)
}

func bytesToDecimalMbps(nBytes int64, dtSec float64) float64 {
	if nBytes <= 0 || dtSec <= 0 {
		return 0
	}
	return float64(nBytes) * 8.0 / (dtSec * 1_000_000.0)
}

func roundSpeed2(v float64) float64 {
	if math.IsNaN(v) || math.IsInf(v, 0) || v <= 0 {
		return 0
	}
	return math.Round(v*100) / 100
}
