//go:build linux || android

package proxycore

import (
	"os"
	"runtime"
	"strconv"
	"strings"
)

// GetProcessRSSBytes reads resident set size from /proc/self/statm on Linux/Android.
func GetProcessRSSBytes() uint64 {
	raw, err := os.ReadFile("/proc/self/statm")
	if err == nil {
		fields := strings.Fields(string(raw))
		if len(fields) >= 2 {
			if pages, pErr := strconv.ParseUint(fields[1], 10, 64); pErr == nil && pages > 0 {
				return pages * uint64(os.Getpagesize())
			}
		}
	}
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	return ms.Sys
}

// GetProcessPSSBytes reads proportional set size (PSS) from /proc/self/smaps_rollup on Linux/Android,
// falling back to anonymous RSS (RssAnon) from /proc/self/status, and finally to GetProcessRSSBytes().
func GetProcessPSSBytes() uint64 {
	if raw, err := os.ReadFile("/proc/self/smaps_rollup"); err == nil {
		if pss := parseProcSmapsRollupPSS(string(raw)); pss > 0 {
			return pss
		}
	}
	if raw, err := os.ReadFile("/proc/self/status"); err == nil {
		if anon := parseProcStatusRssAnon(string(raw)); anon > 0 {
			return anon
		}
	}
	return GetProcessRSSBytes()
}
