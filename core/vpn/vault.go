package vpn

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"mihomoturbo-phone/core/model"
)

const (
	// DefaultVaultPath is the default encrypted VPN credentials vault file path.
	DefaultVaultPath = "./data/vpn_secrets.enc"
)

var (
	vaultMagicAES = []byte("MTVPNA")

	// ErrVaultUnreadable indicates an existing encrypted VPN vault could not be decrypted.
	ErrVaultUnreadable = errors.New("无法解密本地 VPN 凭据密库，请重新录入 VPN 敏感凭据")
)

// Cipher encrypts and decrypts the serialized VPN vault payload.
type Cipher interface {
	Encrypt(plaintext []byte) ([]byte, error)
	Decrypt(ciphertext []byte) ([]byte, error)
}

// VPNSecretBundle stores all sensitive credentials for a single VPN profile.
// Values in this bundle are persisted ONLY inside the encrypted SecretVault and never written to vpn_profiles.json.
type VPNSecretBundle struct {
	WireGuardPrivateKey        string            `json:"wireguardPrivateKey,omitempty"`
	WireGuardPreSharedKey      string            `json:"wireguardPreSharedKey,omitempty"`
	WireGuardPeerPreSharedKeys map[string]string `json:"wireguardPeerPreSharedKeys,omitempty"`

	EasyTierNetworkSecret   string `json:"easytierNetworkSecret,omitempty"`
	EasyTierLocalPrivateKey string `json:"easytierLocalPrivateKey,omitempty"`

	TailscaleAuthKey string `json:"tailscaleAuthKey,omitempty"`

	SSHPassword             string `json:"sshPassword,omitempty"`
	SSHPrivateKey           string `json:"sshPrivateKey,omitempty"`
	SSHPrivateKeyPassphrase string `json:"sshPrivateKeyPassphrase,omitempty"`

	MasquePrivateKey string `json:"masquePrivateKey,omitempty"`

	TrustTunnelPassword    string `json:"trusttunnelPassword,omitempty"`
	TrustTunnelPrivateKey  string `json:"trusttunnelPrivateKey,omitempty"`
	TrustTunnelCertificate string `json:"trusttunnelCertificate,omitempty"`

	ZeroTierIdentitySecret string `json:"zerotierIdentitySecret,omitempty"`

	OpenVPNKey        string `json:"openvpnKey,omitempty"`
	OpenVPNTLSAuth    string `json:"openvpnTlsAuth,omitempty"`
	OpenVPNTLSCrypt   string `json:"openvpnTlsCrypt,omitempty"`
	OpenVPNTLSCryptV2 string `json:"openvpnTlsCryptV2,omitempty"`
	OpenVPNPassword   string `json:"openvpnPassword,omitempty"`
}

type vaultPayload struct {
	Version  int                        `json:"version"`
	Profiles map[string]VPNSecretBundle `json:"profiles"`
}

// SecretVault provides thread-safe pure AES-256-GCM encrypted persistence for sensitive VPN credentials.
// On Android, Kotlin unwraps a 32-byte master key via Android Keystore and passes it via
// NewSecretVaultWithKey or SetMasterKey so no plaintext key ever touches disk.
// When no external master key is supplied (unit tests / fallback), a local random key file is used.
type SecretVault struct {
	mu             sync.RWMutex
	path           string
	keyPath        string
	usingKeystore  bool
	cipher         Cipher
	profiles       map[string]VPNSecretBundle
	loadErr        error
}

// VaultKeyPath derives the fallback local AES-256-GCM key file path from vaultPath.
func VaultKeyPath(vaultPath string) string {
	vaultPath = strings.TrimSpace(vaultPath)
	if vaultPath == "" {
		vaultPath = DefaultVaultPath
	}
	if len(vaultPath) >= 4 && strings.EqualFold(vaultPath[len(vaultPath)-4:], ".enc") {
		return vaultPath[:len(vaultPath)-4] + ".key"
	}
	return vaultPath + ".key"
}

// NewSecretVault opens or initializes a VPN SecretVault at path using a local auto-generated
// random AES-256-GCM key file (fallback for tests and non-Keystore environments).
func NewSecretVault(path string) (*SecretVault, error) {
	path = strings.TrimSpace(path)
	if path == "" {
		path = DefaultVaultPath
	}
	keyPath := VaultKeyPath(path)

	v := &SecretVault{
		path:     path,
		keyPath:  keyPath,
		profiles: make(map[string]VPNSecretBundle),
	}

	raw, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			if initErr := v.initLocalFallbackKeyLocked(); initErr != nil {
				return nil, initErr
			}
			return v, nil
		}
		_ = v.initLocalFallbackKeyLocked()
		v.loadErr = fmt.Errorf("读取 VPN 密库文件失败: %w", err)
		return v, v.loadErr
	}

	if len(raw) == 0 {
		if initErr := v.initLocalFallbackKeyLocked(); initErr != nil {
			return nil, initErr
		}
		return v, nil
	}

	keyHex, kErr := readAESKey(keyPath)
	if kErr != nil {
		if errors.Is(kErr, os.ErrNotExist) {
			v.loadErr = fmt.Errorf("%w: 缺少本地密库密钥文件 (%s)", ErrVaultUnreadable, filepath.Base(keyPath))
		} else {
			v.loadErr = fmt.Errorf("%w: 读取本地密库密钥文件失败: %v", ErrVaultUnreadable, kErr)
		}
		return v, v.loadErr
	}

	c, cErr := NewAESGCMCipher([]byte(keyHex))
	if cErr != nil {
		v.loadErr = fmt.Errorf("%w: 初始化 AES-256-GCM 加密器失败: %v", ErrVaultUnreadable, cErr)
		return v, v.loadErr
	}
	v.cipher = c

	if decErr := v.loadFromRawBytesLocked(raw); decErr != nil {
		v.loadErr = decErr
		return v, v.loadErr
	}
	return v, nil
}

// NewSecretVaultWithKey opens or initializes a VPN SecretVault at path using an externally supplied
// masterKey (recommended: 32 random bytes protected by Android Keystore). No key file is written to disk.
func NewSecretVaultWithKey(path string, masterKey []byte) (*SecretVault, error) {
	if len(masterKey) == 0 {
		return NewSecretVault(path)
	}
	c, err := NewAESGCMCipher(masterKey)
	if err != nil {
		return nil, err
	}
	v, loadErr := NewSecretVaultWithCipher(path, c)
	if v != nil {
		v.mu.Lock()
		v.usingKeystore = true
		v.mu.Unlock()
	}
	return v, loadErr
}

// NewSecretVaultWithCipher opens or initializes a VPN SecretVault backed by an explicit Cipher.
func NewSecretVaultWithCipher(path string, c Cipher) (*SecretVault, error) {
	path = strings.TrimSpace(path)
	if path == "" {
		path = DefaultVaultPath
	}
	if c == nil {
		return nil, errors.New("密库加密器不能为空")
	}
	v := &SecretVault{
		path:     path,
		keyPath:  VaultKeyPath(path),
		cipher:   c,
		profiles: make(map[string]VPNSecretBundle),
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return v, nil
		}
		v.loadErr = fmt.Errorf("读取 VPN 密库文件失败: %w", err)
		return v, v.loadErr
	}
	if len(raw) == 0 {
		return v, nil
	}
	if decErr := v.loadFromRawBytesLocked(raw); decErr != nil {
		v.loadErr = decErr
		return v, decErr
	}
	return v, nil
}

// SetMasterKey injects (or rotates) a 32-byte Android Keystore master key into the vault.
// If the vault currently has a loadErr and an encrypted file exists on disk, SetMasterKey first
// attempts to decrypt the existing file with masterKey; otherwise it adopts masterKey and
// re-encrypts any in-memory credentials atomically (removing any legacy fallback .key file).
func (v *SecretVault) SetMasterKey(masterKey []byte) error {
	if len(masterKey) == 0 {
		return errors.New("AES-GCM 主密钥不能为空")
	}
	newCipher, err := NewAESGCMCipher(masterKey)
	if err != nil {
		return err
	}

	v.mu.Lock()
	defer v.mu.Unlock()

	prevCipher := v.cipher
	prevKeystore := v.usingKeystore
	prevLoadErr := v.loadErr

	v.cipher = newCipher
	v.usingKeystore = true

	// If the vault was previously unreadable (e.g. opened before Keystore key was ready), try decrypting disk file now.
	if prevLoadErr != nil {
		if raw, rErr := os.ReadFile(v.path); rErr == nil && len(raw) > 0 {
			if decErr := v.loadFromRawBytesLocked(raw); decErr == nil {
				v.loadErr = nil
				return nil
			}
		}
	}

	if len(v.profiles) > 0 {
		if err := v.persistLocked(); err != nil {
			v.cipher = prevCipher
			v.usingKeystore = prevKeystore
			v.loadErr = prevLoadErr
			return err
		}
	} else {
		v.loadErr = nil
	}
	if v.keyPath != "" {
		_ = os.Remove(v.keyPath)
	}
	return nil
}

// Path returns the backing encrypted file path.
func (v *SecretVault) Path() string {
	return v.path
}

// UsingExternalMasterKey reports whether the vault is protected by an externally injected key (e.g. Android Keystore).
func (v *SecretVault) UsingExternalMasterKey() bool {
	v.mu.RLock()
	defer v.mu.RUnlock()
	return v.usingKeystore
}

// LoadError returns any non-fatal vault load/decryption error observed on startup.
func (v *SecretVault) LoadError() error {
	v.mu.RLock()
	defer v.mu.RUnlock()
	return v.loadErr
}

func (v *SecretVault) initLocalFallbackKeyLocked() error {
	keyHex, err := loadOrCreateAESKey(v.keyPath)
	if err != nil {
		return err
	}
	c, err := NewAESGCMCipher([]byte(keyHex))
	if err != nil {
		return err
	}
	v.cipher = c
	v.usingKeystore = false
	return nil
}

func (v *SecretVault) loadFromRawBytesLocked(raw []byte) error {
	if !bytes.HasPrefix(raw, vaultMagicAES) {
		return fmt.Errorf("%w: 文件头无效", ErrVaultUnreadable)
	}
	return v.decryptAndLoadPayloadLocked(raw[len(vaultMagicAES):])
}

func (v *SecretVault) decryptAndLoadPayloadLocked(ciphertext []byte) error {
	plaintext, err := v.cipher.Decrypt(ciphertext)
	if err != nil {
		return fmt.Errorf("%w: %v", ErrVaultUnreadable, err)
	}
	var payload vaultPayload
	if err := json.Unmarshal(plaintext, &payload); err != nil {
		return fmt.Errorf("%w: 内容解析失败: %v", ErrVaultUnreadable, err)
	}
	if payload.Profiles == nil {
		payload.Profiles = make(map[string]VPNSecretBundle)
	}
	v.profiles = payload.Profiles
	return nil
}

func (v *SecretVault) persistLocked() error {
	if v.cipher == nil {
		if err := v.initLocalFallbackKeyLocked(); err != nil {
			return err
		}
	}

	payload := vaultPayload{
		Version:  1,
		Profiles: v.profiles,
	}
	plaintext, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("序列化 VPN 密库失败: %w", err)
	}
	ciphertext, err := v.cipher.Encrypt(plaintext)
	if err != nil {
		return fmt.Errorf("加密 VPN 密库失败: %w", err)
	}

	out := make([]byte, 0, len(vaultMagicAES)+len(ciphertext))
	out = append(out, vaultMagicAES...)
	out = append(out, ciphertext...)

	var backedUpFrom string
	if v.loadErr != nil {
		if _, err := os.Stat(v.path); err == nil {
			backupPath := fmt.Sprintf("%s.unreadable-%s", v.path, time.Now().Format("20060102150405"))
			if rErr := os.Rename(v.path, backupPath); rErr == nil {
				backedUpFrom = backupPath
			}
		}
	}

	if err := writeFileAtomic(v.path, out, 0o600); err != nil {
		if backedUpFrom != "" {
			_ = os.Rename(backedUpFrom, v.path)
		}
		return fmt.Errorf("保存 VPN 密库文件失败: %w", err)
	}
	v.loadErr = nil
	return nil
}

// Get returns a deep copy of the stored VPNSecretBundle for profileID.
func (v *SecretVault) Get(profileID string) (VPNSecretBundle, bool) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	b, ok := v.profiles[strings.TrimSpace(profileID)]
	if !ok {
		return VPNSecretBundle{}, false
	}
	return cloneVPNSecretBundle(b), true
}

// Set replaces the full VPNSecretBundle for profileID and persists the encrypted vault.
func (v *SecretVault) Set(profileID string, bundle VPNSecretBundle) error {
	profileID = strings.TrimSpace(profileID)
	if profileID == "" {
		return errors.New("VPN 配置 ID 不能为空")
	}
	v.mu.Lock()
	defer v.mu.Unlock()
	v.profiles[profileID] = normalizeSecretBundle(bundle)
	return v.persistLocked()
}

// ApplyUpdate merges a partial VPNSecretsInput into existing credentials for profileID and persists atomically.
func (v *SecretVault) ApplyUpdate(profileID string, input model.VPNSecretsInput) (VPNSecretBundle, error) {
	profileID = strings.TrimSpace(profileID)
	if profileID == "" {
		return VPNSecretBundle{}, errors.New("VPN 配置 ID 不能为空")
	}
	v.mu.Lock()
	defer v.mu.Unlock()
	merged := MergeSecrets(v.profiles[profileID], input)
	v.profiles[profileID] = merged
	if err := v.persistLocked(); err != nil {
		return VPNSecretBundle{}, err
	}
	return cloneVPNSecretBundle(merged), nil
}

// Delete removes all stored credentials for profileID and persists the encrypted vault.
func (v *SecretVault) Delete(profileID string) error {
	profileID = strings.TrimSpace(profileID)
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, exists := v.profiles[profileID]; !exists {
		return nil
	}
	delete(v.profiles, profileID)
	return v.persistLocked()
}

// HasSecretFlags returns sanitized boolean presence flags for profileID without revealing any secret material.
func (v *SecretVault) HasSecretFlags(profileID string) model.VPNSecretMask {
	b, ok := v.Get(profileID)
	if !ok {
		return model.VPNSecretMask{}
	}
	return MaskForBundle(b)
}

// MaskForBundle derives a sanitized VPNSecretMask from a secret bundle.
func MaskForBundle(b VPNSecretBundle) model.VPNSecretMask {
	hasPeerPSK := false
	for _, val := range b.WireGuardPeerPreSharedKeys {
		if strings.TrimSpace(val) != "" {
			hasPeerPSK = true
			break
		}
	}
	return model.VPNSecretMask{
		HasWireGuardPrivateKey:   strings.TrimSpace(b.WireGuardPrivateKey) != "",
		HasWireGuardPreSharedKey: strings.TrimSpace(b.WireGuardPreSharedKey) != "" || hasPeerPSK,
		HasEasyTierNetworkSecret: strings.TrimSpace(b.EasyTierNetworkSecret) != "",
		HasEasyTierLocalPrivKey:  strings.TrimSpace(b.EasyTierLocalPrivateKey) != "",
		HasTailscaleAuthKey:      strings.TrimSpace(b.TailscaleAuthKey) != "",
		HasSSHPassword:           b.SSHPassword != "",
		HasSSHPrivateKey:         strings.TrimSpace(b.SSHPrivateKey) != "",
		HasSSHPassphrase:         b.SSHPrivateKeyPassphrase != "",
		HasMasquePrivateKey:      strings.TrimSpace(b.MasquePrivateKey) != "",
		HasTrustTunnelPassword:   b.TrustTunnelPassword != "",
		HasTrustTunnelPrivateKey: strings.TrimSpace(b.TrustTunnelPrivateKey) != "",
		HasTrustTunnelCert:       strings.TrimSpace(b.TrustTunnelCertificate) != "",
		HasZeroTierIdentity:      strings.TrimSpace(b.ZeroTierIdentitySecret) != "",
		HasOpenVPNKey:            strings.TrimSpace(b.OpenVPNKey) != "",
		HasOpenVPNTLSAuth:        strings.TrimSpace(b.OpenVPNTLSAuth) != "",
		HasOpenVPNTLSCrypt:       strings.TrimSpace(b.OpenVPNTLSCrypt) != "",
		HasOpenVPNTLSCryptV2:     strings.TrimSpace(b.OpenVPNTLSCryptV2) != "",
		HasOpenVPNPassword:       b.OpenVPNPassword != "",
	}
}

// MergeSecrets applies a partial VPNSecretsInput onto an existing VPNSecretBundle without side effects.
func MergeSecrets(existing VPNSecretBundle, input model.VPNSecretsInput) VPNSecretBundle {
	out := cloneVPNSecretBundle(existing)

	// WireGuard
	if s := strings.TrimSpace(input.WireGuardPrivateKey); s != "" {
		out.WireGuardPrivateKey = s
	}
	if input.ClearWireGuardPreSharedKey {
		out.WireGuardPreSharedKey = ""
		out.WireGuardPeerPreSharedKeys = nil
	} else {
		if s := strings.TrimSpace(input.WireGuardPreSharedKey); s != "" {
			out.WireGuardPreSharedKey = s
		}
		if len(input.WireGuardPeerPreSharedKeys) > 0 {
			if out.WireGuardPeerPreSharedKeys == nil {
				out.WireGuardPeerPreSharedKeys = make(map[string]string, len(input.WireGuardPeerPreSharedKeys))
			}
			for pub, psk := range input.WireGuardPeerPreSharedKeys {
				pub = strings.TrimSpace(pub)
				psk = strings.TrimSpace(psk)
				if pub == "" {
					continue
				}
				if psk == "" {
					delete(out.WireGuardPeerPreSharedKeys, pub)
				} else {
					out.WireGuardPeerPreSharedKeys[pub] = psk
				}
			}
		}
	}

	// EasyTier
	if input.ClearEasyTierNetworkSecret {
		out.EasyTierNetworkSecret = ""
	} else if input.EasyTierNetworkSecret != "" {
		out.EasyTierNetworkSecret = strings.TrimSpace(input.EasyTierNetworkSecret)
	}
	if input.ClearEasyTierLocalPrivateKey {
		out.EasyTierLocalPrivateKey = ""
	} else if s := strings.TrimSpace(input.EasyTierLocalPrivateKey); s != "" {
		out.EasyTierLocalPrivateKey = s
	}

	// Tailscale
	if input.ClearTailscaleAuthKey {
		out.TailscaleAuthKey = ""
	} else if s := strings.TrimSpace(input.TailscaleAuthKey); s != "" {
		out.TailscaleAuthKey = s
	}

	// SSH
	if input.ClearSSHPassword {
		out.SSHPassword = ""
	} else if input.SSHPassword != "" {
		out.SSHPassword = input.SSHPassword
	}
	newSSHKey := strings.TrimSpace(input.SSHPrivateKey) != ""
	if input.ClearSSHPrivateKey {
		out.SSHPrivateKey = ""
		out.SSHPrivateKeyPassphrase = ""
	} else if newSSHKey {
		out.SSHPrivateKey = normalizeLF(input.SSHPrivateKey)
	}
	switch {
	case input.ClearSSHPassphrase:
		out.SSHPrivateKeyPassphrase = ""
	case input.SSHPrivateKeyPassphrase != "":
		out.SSHPrivateKeyPassphrase = input.SSHPrivateKeyPassphrase
	case newSSHKey && !input.ClearSSHPrivateKey:
		out.SSHPrivateKeyPassphrase = ""
	}

	// MASQUE
	if s := strings.TrimSpace(input.MasquePrivateKey); s != "" {
		out.MasquePrivateKey = s
	}

	// TrustTunnel
	if input.ClearTrustTunnelPassword {
		out.TrustTunnelPassword = ""
	} else if input.TrustTunnelPassword != "" {
		out.TrustTunnelPassword = input.TrustTunnelPassword
	}
	if input.ClearTrustTunnelPrivateKey {
		out.TrustTunnelPrivateKey = ""
	} else if strings.TrimSpace(input.TrustTunnelPrivateKey) != "" {
		out.TrustTunnelPrivateKey = normalizeLF(input.TrustTunnelPrivateKey)
	}
	if input.ClearTrustTunnelCertificate {
		out.TrustTunnelCertificate = ""
	} else if strings.TrimSpace(input.TrustTunnelCertificate) != "" {
		out.TrustTunnelCertificate = normalizeLF(input.TrustTunnelCertificate)
	}

	// ZeroTier
	if input.ClearZeroTierIdentitySecret {
		out.ZeroTierIdentitySecret = ""
	} else if s := strings.TrimSpace(input.ZeroTierIdentitySecret); s != "" {
		out.ZeroTierIdentitySecret = s
	}

	// OpenVPN
	if input.ClearOpenVPNKey {
		out.OpenVPNKey = ""
	} else if strings.TrimSpace(input.OpenVPNKey) != "" {
		out.OpenVPNKey = normalizeLF(input.OpenVPNKey)
	}
	if input.ClearOpenVPNTLSAuth {
		out.OpenVPNTLSAuth = ""
	} else if strings.TrimSpace(input.OpenVPNTLSAuth) != "" {
		out.OpenVPNTLSAuth = normalizeLF(input.OpenVPNTLSAuth)
	}
	if input.ClearOpenVPNTLSCrypt {
		out.OpenVPNTLSCrypt = ""
	} else if strings.TrimSpace(input.OpenVPNTLSCrypt) != "" {
		out.OpenVPNTLSCrypt = normalizeLF(input.OpenVPNTLSCrypt)
	}
	if input.ClearOpenVPNTLSCryptV2 {
		out.OpenVPNTLSCryptV2 = ""
	} else if strings.TrimSpace(input.OpenVPNTLSCryptV2) != "" {
		out.OpenVPNTLSCryptV2 = normalizeLF(input.OpenVPNTLSCryptV2)
	}
	if input.ClearOpenVPNPassword {
		out.OpenVPNPassword = ""
	} else if input.OpenVPNPassword != "" {
		out.OpenVPNPassword = input.OpenVPNPassword
	}

	return normalizeSecretBundle(out)
}

func normalizeSecretBundle(in VPNSecretBundle) VPNSecretBundle {
	out := cloneVPNSecretBundle(in)
	out.WireGuardPrivateKey = strings.TrimSpace(out.WireGuardPrivateKey)
	out.WireGuardPreSharedKey = strings.TrimSpace(out.WireGuardPreSharedKey)
	out.EasyTierNetworkSecret = strings.TrimSpace(out.EasyTierNetworkSecret)
	out.EasyTierLocalPrivateKey = strings.TrimSpace(out.EasyTierLocalPrivateKey)
	out.TailscaleAuthKey = strings.TrimSpace(out.TailscaleAuthKey)
	out.SSHPrivateKey = normalizeLF(out.SSHPrivateKey)
	out.MasquePrivateKey = strings.TrimSpace(out.MasquePrivateKey)
	out.TrustTunnelPrivateKey = normalizeLF(out.TrustTunnelPrivateKey)
	out.TrustTunnelCertificate = normalizeLF(out.TrustTunnelCertificate)
	out.ZeroTierIdentitySecret = strings.TrimSpace(out.ZeroTierIdentitySecret)
	out.OpenVPNKey = normalizeLF(out.OpenVPNKey)
	out.OpenVPNTLSAuth = normalizeLF(out.OpenVPNTLSAuth)
	out.OpenVPNTLSCrypt = normalizeLF(out.OpenVPNTLSCrypt)
	out.OpenVPNTLSCryptV2 = normalizeLF(out.OpenVPNTLSCryptV2)
	return out
}

func cloneVPNSecretBundle(in VPNSecretBundle) VPNSecretBundle {
	out := in
	if len(in.WireGuardPeerPreSharedKeys) > 0 {
		out.WireGuardPeerPreSharedKeys = make(map[string]string, len(in.WireGuardPeerPreSharedKeys))
		for k, val := range in.WireGuardPeerPreSharedKeys {
			out.WireGuardPeerPreSharedKeys[k] = val
		}
	} else {
		out.WireGuardPeerPreSharedKeys = nil
	}
	return out
}

func normalizeLF(s string) string {
	s = strings.ReplaceAll(s, "\r\n", "\n")
	s = strings.ReplaceAll(s, "\r", "\n")
	return strings.TrimSpace(s)
}

func readAESKey(keyPath string) (string, error) {
	raw, err := os.ReadFile(keyPath)
	if err != nil {
		return "", err
	}
	trimmed := strings.TrimSpace(string(raw))
	if trimmed == "" {
		return "", errors.New("AES 密库密钥文件为空")
	}
	return trimmed, nil
}

func generateAESKeyHex() (string, error) {
	keyBytes := make([]byte, 32)
	if _, err := rand.Read(keyBytes); err != nil {
		return "", fmt.Errorf("生成 AES 密库随机密钥失败: %w", err)
	}
	return hex.EncodeToString(keyBytes), nil
}

func loadOrCreateAESKey(keyPath string) (string, error) {
	keyHex, err := readAESKey(keyPath)
	if err == nil {
		return keyHex, nil
	}
	if !errors.Is(err, os.ErrNotExist) {
		return "", fmt.Errorf("读取 AES 密库密钥文件失败: %w", err)
	}
	keyHex, err = generateAESKeyHex()
	if err != nil {
		return "", err
	}
	if err := writeFileAtomic(keyPath, []byte(keyHex), 0o600); err != nil {
		return "", fmt.Errorf("保存 AES 密库密钥文件失败: %w", err)
	}
	return keyHex, nil
}

func writeFileAtomic(path string, data []byte, perm os.FileMode) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return fmt.Errorf("创建目录失败: %w", err)
	}
	tmpPath := path + ".tmp"
	f, err := os.OpenFile(tmpPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, perm)
	if err != nil {
		return fmt.Errorf("创建临时文件失败: %w", err)
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return fmt.Errorf("写入临时文件失败: %w", err)
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return fmt.Errorf("刷新临时文件失败: %w", err)
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmpPath)
		return fmt.Errorf("关闭临时文件失败: %w", err)
	}
	if err := os.Rename(tmpPath, path); err != nil {
		if wErr := os.WriteFile(path, data, perm); wErr != nil {
			_ = os.Remove(tmpPath)
			return fmt.Errorf("替换目标文件失败: %w", wErr)
		}
		_ = os.Remove(tmpPath)
	}
	_ = os.Chmod(path, perm)
	return nil
}

type aesGCMCipher struct {
	aead cipher.AEAD
}

// NewAESGCMCipher constructs a pure AES-256-GCM Cipher derived from keyMaterial.
func NewAESGCMCipher(keyMaterial []byte) (Cipher, error) {
	if len(keyMaterial) == 0 {
		return nil, errors.New("AES-GCM 密钥材料不能为空")
	}
	sum := sha256.Sum256(keyMaterial)
	block, err := aes.NewCipher(sum[:])
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return &aesGCMCipher{aead: aead}, nil
}

func (c *aesGCMCipher) Encrypt(plaintext []byte) ([]byte, error) {
	nonce := make([]byte, c.aead.NonceSize())
	if _, err := io.ReadFull(rand.Reader, nonce); err != nil {
		return nil, fmt.Errorf("生成随机 nonce 失败: %w", err)
	}
	return c.aead.Seal(nonce, nonce, plaintext, nil), nil
}

func (c *aesGCMCipher) Decrypt(ciphertext []byte) ([]byte, error) {
	ns := c.aead.NonceSize()
	if len(ciphertext) < ns {
		return nil, errors.New("密文长度无效")
	}
	nonce := ciphertext[:ns]
	data := ciphertext[ns:]
	plaintext, err := c.aead.Open(nil, nonce, data, nil)
	if err != nil {
		return nil, errors.New("密文认证校验失败")
	}
	return plaintext, nil
}
