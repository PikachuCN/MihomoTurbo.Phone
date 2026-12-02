//go:build !linux && !android

package proxycore

import "runtime"

// GetProcessRSSBytes approximates process memory usage via Go runtime MemStats on non-Linux hosts.
func GetProcessRSSBytes() uint64 {
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	return ms.Sys
}
