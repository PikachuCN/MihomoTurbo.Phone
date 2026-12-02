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
