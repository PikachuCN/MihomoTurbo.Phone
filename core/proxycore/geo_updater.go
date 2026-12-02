package proxycore

import (
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/component/mmdb"

	"mihomoturbo-phone/core/model"
)

const (
	countryMMDBFileName = "Country.mmdb"
	maxGeoMMDBBytes     = 100 << 20 // 100 MiB safety cap
	fullGeoDBThreshold  = 1 << 20   // >= 1 MiB indicates full Country.mmdb vs lightweight CN-only (~200 KB)
)

var defaultCountryMirrors = []string{
	"https://github.com/MetaCubeX/meta-rules-dat/releases/latest/download/country.mmdb",
	"https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@release/country.mmdb",
	"https://github.com/P3TERX/GeoLite.mmdb/raw/download/GeoLite2-Country.mmdb",
	"https://cdn.jsdelivr.net/gh/P3TERX/GeoLite.mmdb@download/GeoLite2-Country.mmdb",
}

// GeoUpdater manages Country.mmdb synchronization, verification, online multi-mirror update,
// and local file import inside Mihomo's isolated HomeDir.
type GeoUpdater struct {
	mu          sync.Mutex
	homeDir     string
	bundledPath string
	httpClient  *http.Client
	mirrors     []string
}

// NewGeoUpdater constructs a GeoUpdater targeting homeDir/Country.mmdb.
func NewGeoUpdater(homeDir string, bundledPath string) *GeoUpdater {
	return &GeoUpdater{
		homeDir:     strings.TrimSpace(homeDir),
		bundledPath: strings.TrimSpace(bundledPath),
		httpClient: &http.Client{
			Timeout: 90 * time.Second,
		},
		mirrors: append([]string(nil), defaultCountryMirrors...),
	}
}

// SetHTTPClient overrides the HTTP client (for tests).
func (g *GeoUpdater) SetHTTPClient(client *http.Client) {
	g.mu.Lock()
	if client != nil {
		g.httpClient = client
	}
	g.mu.Unlock()
}

// SetMirrors overrides the download mirror URLs (for tests).
func (g *GeoUpdater) SetMirrors(mirrors []string) {
	g.mu.Lock()
	g.mirrors = append([]string(nil), mirrors...)
	g.mu.Unlock()
}

func (g *GeoUpdater) targetDir() string {
	g.mu.Lock()
	dir := g.homeDir
	g.mu.Unlock()
	if dir != "" {
		return dir
	}
	return HomeDir()
}

func (g *GeoUpdater) targetPath() string {
	return filepath.Join(g.targetDir(), countryMMDBFileName)
}

// SyncBundled ensures Mihomo's HomeDir has a verified Country.mmdb, copying from bundledPath
// when the destination is absent or invalid (never downgrading an already-installed full DB).
func (g *GeoUpdater) SyncBundled(bundledPath string) model.GeoDBStatus {
	g.mu.Lock()
	if strings.TrimSpace(bundledPath) != "" {
		g.bundledPath = strings.TrimSpace(bundledPath)
	}
	src := g.bundledPath
	g.mu.Unlock()

	dir := g.targetDir()
	if dir == "" {
		_ = InitHomeDir(DefaultHomeDir)
		dir = HomeDir()
	}
	_ = os.MkdirAll(dir, 0o755)

	// Remove stale alternate filenames so Mihomo deterministically loads Country.mmdb.
	for _, stale := range []string{"geoip.metadb", "geoip.db"} {
		_ = os.Remove(filepath.Join(dir, stale))
	}

	dest := filepath.Join(dir, countryMMDBFileName)
	destValid := mmdb.Verify(dest)

	if src != "" {
		if srcInfo, err := os.Stat(src); err == nil && !srcInfo.IsDir() && srcInfo.Size() > 0 && mmdb.Verify(src) {
			shouldCopy := !destValid
			if destValid {
				// Only overwrite existing valid DB if source is not smaller than an already-installed full DB
				// and the files differ (e.g. bundled DB updated in a new app release).
				if dstInfo, dErr := os.Stat(dest); dErr == nil {
					if dstInfo.Size() < fullGeoDBThreshold && !filesIdentical(src, dest) {
						shouldCopy = true
					}
				}
			}
			if shouldCopy {
				_ = copyFileVerifiedMMDB(src, dest)
			}
		}
	}

	if !mmdb.Verify(dest) {
		_ = os.Remove(dest)
	}
	return g.Status()
}

// HasVerifiedGeoIP returns true when homeDir/Country.mmdb passes mmdb.Verify.
func (g *GeoUpdater) HasVerifiedGeoIP() bool {
	return mmdb.Verify(g.targetPath())
}

// Status reports the current verification state, size, and edition of Country.mmdb.
func (g *GeoUpdater) Status() model.GeoDBStatus {
	dest := g.targetPath()
	fi, err := os.Stat(dest)
	if err != nil || fi.IsDir() || fi.Size() <= 0 {
		return model.GeoDBStatus{
			Ready:   false,
			Path:    dest,
			Message: "未检测到离线 GeoIP 库，可在设置页一键下载或导入",
		}
	}
	if !mmdb.Verify(dest) {
		return model.GeoDBStatus{
			Ready:     false,
			Path:      dest,
			SizeBytes: fi.Size(),
			Message:   "GeoIP 数据库校验失败，请重新下载或导入合法 Country.mmdb",
		}
	}

	isFull := fi.Size() >= fullGeoDBThreshold
	msg := "已加载轻量内置 CN GeoIP 库（支持 GEOIP,CN,DIRECT；可按需升级完整版）"
	if isFull {
		msg = "已加载完整版离线 Country.mmdb GeoIP 库"
	}
	return model.GeoDBStatus{
		Ready:     true,
		Path:      dest,
		SizeBytes: fi.Size(),
		UpdatedAt: fi.ModTime().Format(time.RFC3339),
		IsFullDB:  isFull,
		Message:   msg,
	}
}

// UpdateFromMirrors downloads Country.mmdb using multi-mirror fallback, validates via mmdb.Verify,
// and atomically replaces homeDir/Country.mmdb.
func (g *GeoUpdater) UpdateFromMirrors(ctx context.Context) (model.GeoDBStatus, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	dir := g.targetDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return g.Status(), fmt.Errorf("创建 GeoIP 目录失败: %w", err)
	}

	g.mu.Lock()
	client := g.httpClient
	mirrors := append([]string(nil), g.mirrors...)
	g.mu.Unlock()

	if client == nil {
		client = &http.Client{Timeout: 90 * time.Second}
	}
	if len(mirrors) == 0 {
		return g.Status(), errors.New("未配置 GeoIP 下载镜像地址")
	}

	dest := filepath.Join(dir, countryMMDBFileName)
	var lastErr error
	for _, mirrorURL := range mirrors {
		if ctx.Err() != nil {
			return g.Status(), ctx.Err()
		}
		err := downloadAndReplaceMMDB(ctx, client, mirrorURL, dest)
		if err == nil {
			return g.Status(), nil
		}
		lastErr = err
	}
	return g.Status(), fmt.Errorf("所有 GeoIP 镜像下载均失败: %w", lastErr)
}

// ImportFile validates a local .mmdb file via mmdb.Verify and atomically installs it into homeDir/Country.mmdb.
func (g *GeoUpdater) ImportFile(filePath string) (model.GeoDBStatus, error) {
	src := strings.TrimSpace(filePath)
	if src == "" {
		return g.Status(), errors.New("GeoIP 文件路径不能为空")
	}
	fi, err := os.Stat(src)
	if err != nil {
		return g.Status(), fmt.Errorf("读取 GeoIP 文件失败: %w", err)
	}
	if fi.IsDir() || fi.Size() <= 0 {
		return g.Status(), errors.New("无效的 GeoIP 文件")
	}
	if fi.Size() > maxGeoMMDBBytes {
		return g.Status(), fmt.Errorf("GeoIP 文件过大 (%d 字节)", fi.Size())
	}
	if !mmdb.Verify(src) {
		return g.Status(), errors.New("所选文件不是合法的 MaxMind Country.mmdb 数据库")
	}

	dest := g.targetPath()
	absSrc, err1 := filepath.Abs(src)
	absDst, err2 := filepath.Abs(dest)
	if err1 == nil && err2 == nil && strings.EqualFold(absSrc, absDst) {
		return g.Status(), nil
	}

	if err := copyFileVerifiedMMDB(src, dest); err != nil {
		return g.Status(), fmt.Errorf("导入 GeoIP 文件失败: %w", err)
	}
	return g.Status(), nil
}

func downloadAndReplaceMMDB(ctx context.Context, client *http.Client, rawURL, destPath string) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "MihomoTurbo-Phone/1.0")

	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer func() { _ = resp.Body.Close() }()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("HTTP %d (%s)", resp.StatusCode, rawURL)
	}

	dir := filepath.Dir(destPath)
	tmpFile, err := os.CreateTemp(dir, ".Country-dl-*.mmdb.tmp")
	if err != nil {
		return err
	}
	tmpPath := tmpFile.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpPath)
		}
	}()

	written, err := io.Copy(tmpFile, io.LimitReader(resp.Body, maxGeoMMDBBytes+1))
	if err != nil {
		_ = tmpFile.Close()
		return err
	}
	if written <= 0 || written > maxGeoMMDBBytes {
		_ = tmpFile.Close()
		return fmt.Errorf("下载文件大小异常 (%d 字节)", written)
	}
	if err := tmpFile.Sync(); err != nil {
		_ = tmpFile.Close()
		return err
	}
	if err := tmpFile.Close(); err != nil {
		return err
	}

	if !mmdb.Verify(tmpPath) {
		return fmt.Errorf("下载的 Country.mmdb 校验未通过 (%s)", rawURL)
	}

	if err := os.Rename(tmpPath, destPath); err != nil {
		return err
	}
	cleanup = false
	return nil
}

func filesIdentical(srcPath, dstPath string) bool {
	srcInfo, err := os.Stat(srcPath)
	if err != nil || srcInfo.IsDir() {
		return false
	}
	dstInfo, err := os.Stat(dstPath)
	if err != nil || dstInfo.IsDir() {
		return false
	}
	if srcInfo.Size() != dstInfo.Size() {
		return false
	}
	h1, err := fileSHA256(srcPath)
	if err != nil {
		return false
	}
	h2, err := fileSHA256(dstPath)
	if err != nil {
		return false
	}
	return h1 == h2
}

func fileSHA256(path string) ([32]byte, error) {
	var zero [32]byte
	f, err := os.Open(path)
	if err != nil {
		return zero, err
	}
	defer func() { _ = f.Close() }()

	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return zero, err
	}
	var sum [32]byte
	copy(sum[:], h.Sum(nil))
	return sum, nil
}

func copyFileVerifiedMMDB(srcPath, destPath string) error {
	dir := filepath.Dir(destPath)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	src, err := os.Open(srcPath)
	if err != nil {
		return err
	}
	defer func() { _ = src.Close() }()

	tmpFile, err := os.CreateTemp(dir, ".Country-*.mmdb.tmp")
	if err != nil {
		return err
	}
	tmpPath := tmpFile.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpPath)
		}
	}()

	if _, err := io.Copy(tmpFile, src); err != nil {
		_ = tmpFile.Close()
		return err
	}
	if err := tmpFile.Sync(); err != nil {
		_ = tmpFile.Close()
		return err
	}
	if err := tmpFile.Close(); err != nil {
		return err
	}
	if !mmdb.Verify(tmpPath) {
		return errors.New("proxycore: copied MMDB failed verification")
	}

	if err := os.Rename(tmpPath, destPath); err != nil {
		return err
	}
	cleanup = false
	return nil
}
