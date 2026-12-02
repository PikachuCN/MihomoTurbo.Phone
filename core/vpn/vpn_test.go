package vpn

import (
	"context"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/pem"
	"errors"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	C "github.com/metacubex/mihomo/constant"
	ovpn "github.com/metacubex/mihomo/transport/openvpn"

	"mihomoturbo-phone/core/model"
)

func genWGKeyBase64(t *testing.T) string {
	t.Helper()
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		t.Fatalf("rand.Read: %v", err)
	}
	return base64.StdEncoding.EncodeToString(b)
}

func genECDSAP256Base64Pair(t *testing.T) (privB64, pubB64 string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("ecdsa.GenerateKey: %v", err)
	}
	privDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatalf("MarshalECPrivateKey: %v", err)
	}
	pubDER, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatalf("MarshalPKIXPublicKey: %v", err)
	}
	return base64.StdEncoding.EncodeToString(privDER), base64.StdEncoding.EncodeToString(pubDER)
}

func genSelfSignedPEM(t *testing.T) (certPEM, keyPEM string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("ecdsa.GenerateKey: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "test-vpn.local"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageCertSign,
		IsCA:         true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("CreateCertificate: %v", err)
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatalf("MarshalECPrivateKey: %v", err)
	}
	certPEM = string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}))
	keyPEM = string(pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER}))
	return certPEM, keyPEM
}

func genSSHEd25519PEM(t *testing.T) string {
	t.Helper()
	_, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("ed25519.GenerateKey: %v", err)
	}
	pkcs8, err := x509.MarshalPKCS8PrivateKey(priv)
	if err != nil {
		t.Fatalf("MarshalPKCS8PrivateKey: %v", err)
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: pkcs8}))
}

func TestAllEightProtocolsBuildAndValidateWithMihomo(t *testing.T) {
	wgPriv := genWGKeyBase64(t)
	wgPub := genWGKeyBase64(t)
	wgPSK := genWGKeyBase64(t)
	masquePriv, masquePub := genECDSAP256Base64Pair(t)
	caPEM, clientKeyPEM := genSelfSignedPEM(t)
	sshPrivPEM := genSSHEd25519PEM(t)

	acceptRoutes := true
	acceptDNS := true
	cases := []struct {
		name    string
		profile model.VPNProfileRecord
		secrets VPNSecretBundle
	}{
		{
			name: "tailscale",
			profile: model.VPNProfileRecord{
				ID:       "vpn-ts-1",
				Name:     "公司 Tailscale",
				Protocol: model.VPNProtocolTailscale,
				Enabled:  true,
				Routing: model.VPNRoutingConfig{
					IntranetCIDRs:     []string{"100.64.0.0/10"},
					IntranetDomains:   []string{"ts.net"},
					IncludeInVPNGroup: true,
				},
				Tailscale: &model.TailscaleVPNConfig{
					Hostname:     "phone-test",
					AcceptRoutes: &acceptRoutes,
					UDP:          true,
				},
			},
			secrets: VPNSecretBundle{TailscaleAuthKey: "tskey-auth-test-123456"},
		},
		{
			name: "easytier",
			profile: model.VPNProfileRecord{
				ID:       "vpn-et-1",
				Name:     "团队 EasyTier",
				Protocol: model.VPNProtocolEasyTier,
				Enabled:  true,
				Routing: model.VPNRoutingConfig{
					IntranetCIDRs:     []string{"10.144.0.0/16"},
					IntranetDomains:   []string{"et.local"},
					IncludeInVPNGroup: true,
				},
				EasyTier: &model.EasyTierVPNConfig{
					NetworkName: "team-mesh",
					Hostname:    "phone-et",
					DHCP:        true,
					Peers:       []string{"tcp://public.easytier.top:11010"},
					AcceptDNS:   &acceptDNS,
					UDP:         true,
				},
			},
			secrets: VPNSecretBundle{EasyTierNetworkSecret: "mesh-secret-123"},
		},
		{
			name: "zerotier",
			profile: model.VPNProfileRecord{
				ID:       "vpn-zt-1",
				Name:     "办公室 ZeroTier",
				Protocol: model.VPNProtocolZeroTier,
				Enabled:  true,
				Routing: model.VPNRoutingConfig{
					IntranetCIDRs:     []string{"172.22.0.0/16"},
					IncludeInVPNGroup: true,
				},
				ZeroTier: &model.ZeroTierVPNConfig{
					Network: "8056c2e21c000001",
					UDP:     true,
				},
			},
			secrets: VPNSecretBundle{},
		},
		{
			name: "wireguard_single_amnezia",
			profile: model.VPNProfileRecord{
				ID:       "vpn-wg-1",
				Name:     "自建 WireGuard",
				Protocol: model.VPNProtocolWireGuard,
				Enabled:  true,
				Routing: model.VPNRoutingConfig{
					IntranetCIDRs:     []string{"10.8.0.0/24"},
					IntranetDNS:       []string{"10.8.0.1"},
					IntranetDomains:   []string{"corp.internal"},
					IncludeInVPNGroup: true,
				},
				WireGuard: &model.WireGuardVPNConfig{
					Server:    "wg.example.com",
					Port:      51820,
					IP:        "10.8.0.2/32",
					PublicKey: wgPub,
					MTU:       1380,
					UDP:       true,
					AmneziaWG: &model.AmneziaWGConfig{
						JC:   4,
						JMin: 40,
						JMax: 70,
						S1:   15,
						S2:   25,
						H1:   "10001",
						H2:   "10002",
						H3:   "10003",
						H4:   "10004",
					},
				},
			},
			secrets: VPNSecretBundle{
				WireGuardPrivateKey:   wgPriv,
				WireGuardPreSharedKey: wgPSK,
			},
		},
		{
			name: "wireguard_multi_peer",
			profile: model.VPNProfileRecord{
				ID:       "vpn-wg-multi",
				Name:     "多对端 WireGuard",
				Protocol: model.VPNProtocolWireGuard,
				Enabled:  true,
				WireGuard: &model.WireGuardVPNConfig{
					IP:  "10.9.0.2/32",
					UDP: true,
					Peers: []model.WireGuardPeerConfig{
						{Server: "p1.example.com", Port: 51820, PublicKey: wgPub, AllowedIPs: []string{"10.9.1.0/24"}},
						{Server: "p2.example.com", Port: 51821, PublicKey: genWGKeyBase64(t), AllowedIPs: []string{"10.9.2.0/24"}},
					},
				},
			},
			secrets: VPNSecretBundle{WireGuardPrivateKey: wgPriv},
		},
		{
			name: "openvpn",
			profile: model.VPNProfileRecord{
				ID:       "vpn-ovpn-1",
				Name:     "企业 OpenVPN",
				Protocol: model.VPNProtocolOpenVPN,
				Enabled:  true,
				OpenVPN: &model.OpenVPNConfig{
					Server:   "vpn.corp.example.com",
					Port:     1194,
					Proto:    "udp",
					Dev:      "tun",
					Cipher:   "AES-256-GCM",
					Username: "alice",
					CA:       caPEM,
					Cert:     caPEM,
					UDP:      true,
				},
			},
			secrets: VPNSecretBundle{
				OpenVPNKey:      clientKeyPEM,
				OpenVPNPassword: "ovpn-password",
			},
		},
		{
			name: "ssh_key",
			profile: model.VPNProfileRecord{
				ID:       "vpn-ssh-1",
				Name:     "跳板机 SSH",
				Protocol: model.VPNProtocolSSH,
				Enabled:  true,
				SSH: &model.SSHVPNConfig{
					Server:   "bastion.example.com",
					Port:     22,
					Username: "ops",
					AuthType: "key",
				},
			},
			secrets: VPNSecretBundle{SSHPrivateKey: sshPrivPEM},
		},
		{
			name: "masque",
			profile: model.VPNProfileRecord{
				ID:       "vpn-masque-1",
				Name:     "Cloudflare MASQUE",
				Protocol: model.VPNProtocolMasque,
				Enabled:  true,
				Masque: &model.MasqueVPNConfig{
					Server:    "162.159.198.1",
					Port:      443,
					PublicKey: masquePub,
					IP:        "172.16.0.2",
					SNI:       "consumer-masque.cloudflareclient.com",
					UDP:       true,
				},
			},
			secrets: VPNSecretBundle{MasquePrivateKey: masquePriv},
		},
		{
			name: "trusttunnel",
			profile: model.VPNProfileRecord{
				ID:       "vpn-tt-1",
				Name:     "公司 TrustTunnel",
				Protocol: model.VPNProtocolTrustTunnel,
				Enabled:  true,
				TrustTunnel: &model.TrustTunnelVPNConfig{
					Server:   "tt.example.com",
					Port:     443,
					Username: "user1",
					SNI:      "tt.example.com",
					UDP:      true,
				},
			},
			secrets: VPNSecretBundle{TrustTunnelPassword: "tt-secret-password"},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if err := ValidateProfile(tc.profile, tc.secrets); err != nil {
				t.Fatalf("ValidateProfile(%s) failed: %v", tc.name, err)
			}

			maskedPreview := RenderYAMLPreview(tc.profile, tc.secrets, false)
			if !maskedPreview.Valid {
				t.Fatalf("RenderYAMLPreview(%s) invalid: %s", tc.name, maskedPreview.ValidationError)
			}
			if !strings.Contains(maskedPreview.ProxyYAML, "type: "+tc.profile.Protocol) {
				t.Fatalf("expected type %s in preview YAML:\n%s", tc.profile.Protocol, maskedPreview.ProxyYAML)
			}
			if tc.secrets.WireGuardPrivateKey != "" && strings.Contains(maskedPreview.ProxyYAML, tc.secrets.WireGuardPrivateKey) {
				t.Fatalf("masked YAML preview leaked private key!")
			}
			if tc.secrets.TrustTunnelPassword != "" && !strings.Contains(maskedPreview.ProxyYAML, MaskedSecretPlaceholder) {
				t.Fatalf("expected masked secret placeholder in preview YAML")
			}

			revealedPreview := RenderYAMLPreview(tc.profile, tc.secrets, true)
			if !revealedPreview.Valid || !revealedPreview.SecretsRevealed {
				t.Fatalf("revealed preview failed: %+v", revealedPreview)
			}
			if EndpointSummary(tc.profile) == "" {
				t.Fatalf("empty EndpointSummary for %s", tc.name)
			}
		})
	}
}

func TestBuildRoutingRulesAndDNS(t *testing.T) {
	ts := model.VPNProfileRecord{
		ID:       "vpn-ts",
		Name:     "MyTailscale",
		Protocol: model.VPNProtocolTailscale,
		Routing: model.VPNRoutingConfig{
			IntranetCIDRs:   []string{"100.64.0.0/10", "fd7a:115c:a1e0::/48"},
			IntranetDomains: []string{"ts.net", "full:gitlab.internal"},
			AutoProtocolDNS: true,
		},
		Tailscale: &model.TailscaleVPNConfig{UDP: true},
	}
	rb := BuildRoutingRulesAndDNS(ts, "MyTailscale")
	if len(rb.Rules) != 4 {
		t.Fatalf("expected 4 rules, got %v", rb.Rules)
	}
	// Tier 1 emits domains first, followed by LPM-sorted CIDRs (/48 before /10).
	if rb.Rules[0] != "DOMAIN-SUFFIX,ts.net,MyTailscale" {
		t.Fatalf("unexpected domain suffix rule: %s", rb.Rules[0])
	}
	if rb.Rules[1] != "DOMAIN,gitlab.internal,MyTailscale" {
		t.Fatalf("unexpected exact domain rule: %s", rb.Rules[1])
	}
	if rb.Rules[2] != "IP-CIDR6,fd7a:115c:a1e0::/48,MyTailscale,no-resolve" {
		t.Fatalf("unexpected IPv6 rule: %s", rb.Rules[2])
	}
	if rb.Rules[3] != "IP-CIDR,100.64.0.0/10,MyTailscale,no-resolve" {
		t.Fatalf("unexpected IPv4 rule: %s", rb.Rules[3])
	}
	if got := rb.NameserverPolicy["+.ts.net"]; len(got) == 0 || got[0] != "tailscale://MyTailscale" {
		t.Fatalf("expected tailscale:// nameserver-policy, got %#v", rb.NameserverPolicy)
	}
	if len(rb.FakeIPFilter) != 2 || rb.FakeIPFilter[0] != "+.ts.net" || rb.FakeIPFilter[1] != "gitlab.internal" {
		t.Fatalf("expected FakeIPFilter [+.ts.net gitlab.internal], got %v", rb.FakeIPFilter)
	}

	// Disabling BypassFakeIP suppresses FakeIPFilter output.
	tsNoFakeIP := ts
	tsNoFakeIP.Routing.BypassFakeIP = model.BoolPtr(false)
	rbNoFakeIP := BuildRoutingRulesAndDNS(tsNoFakeIP, "MyTailscale")
	if len(rbNoFakeIP.FakeIPFilter) != 0 {
		t.Fatalf("expected empty FakeIPFilter when bypassFakeIp=false, got %v", rbNoFakeIP.FakeIPFilter)
	}

	et := model.VPNProfileRecord{
		ID:       "vpn-et",
		Name:     "TeamMesh",
		Protocol: model.VPNProtocolEasyTier,
		Routing: model.VPNRoutingConfig{
			IntranetDomains: []string{"et.local"},
			AutoProtocolDNS: true,
		},
		EasyTier: &model.EasyTierVPNConfig{NetworkName: "net", Peers: []string{"tcp://1.2.3.4:11010"}, TLDDNSZone: "et.local"},
	}
	rbET := BuildRoutingRulesAndDNS(et, "TeamMesh")
	if got := rbET.NameserverPolicy["+.et.local"]; len(got) == 0 || got[0] != "easytier://TeamMesh" {
		t.Fatalf("expected easytier:// nameserver-policy, got %#v", rbET.NameserverPolicy)
	}

	wg := model.VPNProfileRecord{
		ID:       "vpn-wg",
		Name:     "CorpWG",
		Protocol: model.VPNProtocolWireGuard,
		Routing: model.VPNRoutingConfig{
			IntranetDomains: []string{"corp.lan"},
			IntranetDNS:     []string{"10.0.0.53"},
		},
		WireGuard: &model.WireGuardVPNConfig{Server: "1.1.1.1", Port: 51820, IP: "10.0.0.2/32", PublicKey: "pub"},
	}
	rbWG := BuildRoutingRulesAndDNS(wg, "CorpWG")
	if got := rbWG.NameserverPolicy["+.corp.lan"]; len(got) == 0 || got[0] != "udp://10.0.0.53#CorpWG" {
		t.Fatalf("expected custom intranet DNS policy, got %#v", rbWG.NameserverPolicy)
	}
}

func TestImportersWireGuardOpenVPNAndYAML(t *testing.T) {
	wgPriv := genWGKeyBase64(t)
	wgPub := genWGKeyBase64(t)
	wgConf := `
[Interface]
PrivateKey = ` + wgPriv + `
Address = 10.7.0.2/32, fd00::2/128
DNS = 10.7.0.1
MTU = 1380
Jc = 4
Jmin = 40
Jmax = 70
S1 = 10
S2 = 20
H1 = 111
H2 = 222
H3 = 333
H4 = 444

[Peer]
PublicKey = ` + wgPub + `
Endpoint = wg.corp.example.com:51820
AllowedIPs = 10.7.0.0/24, 192.168.50.0/24
PersistentKeepalive = 25
`
	wgRes, err := ImportWireGuardConf(wgConf, "office-awg.conf")
	if err != nil {
		t.Fatalf("ImportWireGuardConf failed: %v", err)
	}
	if wgRes.Input.Protocol != model.VPNProtocolWireGuard || wgRes.Input.WireGuard == nil || wgRes.Input.WireGuard.AmneziaWG == nil {
		t.Fatalf("expected WireGuard + AmneziaWG import, got %+v", wgRes.Input)
	}
	if wgRes.Input.Secrets.WireGuardPrivateKey != wgPriv {
		t.Fatalf("private key mismatch")
	}
	if len(wgRes.Input.Routing.IntranetCIDRs) != 2 {
		t.Fatalf("expected 2 intranet CIDRs, got %v", wgRes.Input.Routing.IntranetCIDRs)
	}

	caPEM, keyPEM := genSelfSignedPEM(t)
	ovpnConf := `
client
dev tun
proto udp
remote ovpn.corp.example.com 1194
cipher AES-256-GCM
route 10.20.0.0 255.255.0.0
dhcp-option DNS 10.20.0.53
dhcp-option DOMAIN corp.internal
<ca>
` + caPEM + `
</ca>
<cert>
` + caPEM + `
</cert>
<key>
` + keyPEM + `
</key>
`
	ovpnRes, err := ImportOpenVPNConf(ovpnConf, "corp.ovpn")
	if err != nil {
		t.Fatalf("ImportOpenVPNConf failed: %v", err)
	}
	if ovpnRes.Input.Protocol != model.VPNProtocolOpenVPN || ovpnRes.Input.OpenVPN == nil {
		t.Fatalf("expected OpenVPN import, got %+v", ovpnRes.Input)
	}
	if ovpnRes.Input.OpenVPN.Server != "ovpn.corp.example.com" || ovpnRes.Input.Secrets.OpenVPNKey == "" {
		t.Fatalf("missing OpenVPN parsed fields: %+v", ovpnRes.Input.OpenVPN)
	}
	if len(ovpnRes.Input.Routing.IntranetCIDRs) != 1 || ovpnRes.Input.Routing.IntranetCIDRs[0] != "10.20.0.0/16" {
		t.Fatalf("unexpected OpenVPN routes: %v", ovpnRes.Input.Routing.IntranetCIDRs)
	}

	yamlSnippet := `
proxies:
  - name: "ZeroTier-Office"
    type: zerotier
    network: 8056c2e21c000001
    udp: true
`
	yamlRes, err := ImportMihomoYAML(yamlSnippet)
	if err != nil {
		t.Fatalf("ImportMihomoYAML failed: %v", err)
	}
	if yamlRes.Input.Protocol != model.VPNProtocolZeroTier || yamlRes.Input.ZeroTier == nil || yamlRes.Input.ZeroTier.Network != "8056c2e21c000001" {
		t.Fatalf("unexpected YAML import: %+v", yamlRes.Input)
	}
}

func TestSecretVaultWithKeystoreKeyAndRotation(t *testing.T) {
	dir := t.TempDir()
	vaultPath := filepath.Join(dir, "vpn_secrets.enc")

	key1 := make([]byte, 32)
	key2 := make([]byte, 32)
	_, _ = rand.Read(key1)
	_, _ = rand.Read(key2)

	v, err := NewSecretVaultWithKey(vaultPath, key1)
	if err != nil {
		t.Fatalf("NewSecretVaultWithKey failed: %v", err)
	}
	if !v.UsingExternalMasterKey() {
		t.Fatalf("expected UsingExternalMasterKey=true")
	}

	if err := v.Set("vpn-1", VPNSecretBundle{
		WireGuardPrivateKey:   "priv-abc",
		WireGuardPreSharedKey: "psk-123",
	}); err != nil {
		t.Fatalf("vault.Set failed: %v", err)
	}

	// Ensure NO plaintext fallback .key file was written to disk
	if _, statErr := os.Stat(VaultKeyPath(vaultPath)); !os.IsNotExist(statErr) {
		t.Fatalf("fallback .key file must not exist when external Keystore master key is used")
	}

	// Reload with correct key succeeds
	v2, err := NewSecretVaultWithKey(vaultPath, key1)
	if err != nil {
		t.Fatalf("reopen with key1 failed: %v", err)
	}
	got, ok := v2.Get("vpn-1")
	if !ok || got.WireGuardPrivateKey != "priv-abc" || got.WireGuardPreSharedKey != "psk-123" {
		t.Fatalf("decrypted bundle mismatch: ok=%v got=%+v", ok, got)
	}

	// Reload with wrong key fails with ErrVaultUnreadable
	_, wrongErr := NewSecretVaultWithKey(vaultPath, key2)
	if !errors.Is(wrongErr, ErrVaultUnreadable) {
		t.Fatalf("expected ErrVaultUnreadable with wrong key, got: %v", wrongErr)
	}

	// ApplyUpdate preserves existing private key and clears PSK
	updated, err := v2.ApplyUpdate("vpn-1", model.VPNSecretsInput{
		ClearWireGuardPreSharedKey: true,
	})
	if err != nil {
		t.Fatalf("ApplyUpdate failed: %v", err)
	}
	if updated.WireGuardPrivateKey != "priv-abc" || updated.WireGuardPreSharedKey != "" {
		t.Fatalf("ApplyUpdate merge/clear mismatch: %+v", updated)
	}

	// Key rotation via SetMasterKey
	if err := v2.SetMasterKey(key2); err != nil {
		t.Fatalf("SetMasterKey rotation failed: %v", err)
	}
	v3, err := NewSecretVaultWithKey(vaultPath, key2)
	if err != nil {
		t.Fatalf("reopen after rotation failed: %v", err)
	}
	got3, ok := v3.Get("vpn-1")
	if !ok || got3.WireGuardPrivateKey != "priv-abc" {
		t.Fatalf("rotated vault read mismatch: ok=%v got=%+v", ok, got3)
	}
}

func TestStatusTrackerLogParsingAllOverlayEvents(t *testing.T) {
	var events []model.VPNStatusUpdate
	tr := NewStatusTracker(func(u model.VPNStatusUpdate) {
		events = append(events, u)
	})

	profiles := []model.VPNProfileRecord{
		{ID: "ts-1", Name: "TS-Home", Protocol: model.VPNProtocolTailscale, Enabled: true},
		{ID: "zt-1", Name: "ZT-Corp", Protocol: model.VPNProtocolZeroTier, Enabled: true},
		{ID: "et-1", Name: "ET-Lab", Protocol: model.VPNProtocolEasyTier, Enabled: true},
	}
	runtimeNames := map[string]string{
		"ts-1": "TS-Home",
		"zt-1": "ZT-Corp",
		"et-1": "ET-Lab",
	}
	tr.SyncProfiles(profiles, runtimeNames, true)

	// Tailscale auth URL -> connected
	tr.ConsumeLog("info", "[Tailscale](TS-Home) To authenticate, visit: https://login.tailscale.com/a/1234abcd")
	tsInfo := tr.Get("ts-1")
	if tsInfo.State != model.VPNStateAuthRequired || tsInfo.AuthURL != "https://login.tailscale.com/a/1234abcd" {
		t.Fatalf("Tailscale auth capture failed: %+v", tsInfo)
	}
	tr.ConsumeLog("info", "[Tailscale](TS-Home) Startup complete")
	tsInfo = tr.Get("ts-1")
	if tsInfo.State != model.VPNStateConnected || tsInfo.AuthURL != "" {
		t.Fatalf("Tailscale connected transition failed: %+v", tsInfo)
	}

	// ZeroTier 10-char Node ID & SSO URL
	tr.ConsumeLog("info", "[ZeroTier](ZT-Corp) node a1b2c3d4e5 initialized; authorize this ID on network 8056c2e21c000001")
	ztInfo := tr.Get("zt-1")
	if ztInfo.State != model.VPNStateAuthRequired || ztInfo.ZeroTierNodeID != "a1b2c3d4e5" {
		t.Fatalf("ZeroTier node ID capture failed: %+v", ztInfo)
	}
	tr.ConsumeLog("info", "[ZeroTier](ZT-Corp) complete login at https://my.zerotier.com/sso/xyz987")
	ztInfo = tr.Get("zt-1")
	if ztInfo.AuthURL != "https://my.zerotier.com/sso/xyz987" {
		t.Fatalf("ZeroTier SSO URL capture failed: %+v", ztInfo)
	}

	// EasyTier running + peer event
	tr.ConsumeLog("info", "[EasyTier](ET-Lab) instance et-inst-01 running")
	tr.ConsumeLog("info", "[EasyTier](ET-Lab) peer_added: 10.144.0.2")
	etInfo := tr.Get("et-1")
	if etInfo.State != model.VPNStateConnected || etInfo.EasyTierInstanceID != "et-inst-01" || etInfo.PeerSummary == "" {
		t.Fatalf("EasyTier status capture failed: %+v", etInfo)
	}

	// Reset clears identity & auth state
	tr.ResetProfile("zt-1")
	ztAfterReset := tr.Get("zt-1")
	if ztAfterReset.ZeroTierNodeID != "" || ztAfterReset.AuthURL != "" {
		t.Fatalf("expected cleared ZeroTier state after reset: %+v", ztAfterReset)
	}
	if len(events) == 0 {
		t.Fatalf("expected status update callback invocations")
	}
}

func TestParseStaticRouteEntryAndBatch(t *testing.T) {
	validCases := []struct {
		raw    string
		cidr   string
		action string
		note   string
	}{
		{raw: "10.20.5.12/16", cidr: "10.20.0.0/16", action: "vpn"},
		{raw: "fd00:1234::5/48", cidr: "fd00:1234::/48", action: "vpn"},
		{raw: "192.168.50.0 255.255.255.0", cidr: "192.168.50.0/24", action: "vpn"},
		{raw: "192.168.50.0/255.255.255.0 # 办公室网段", cidr: "192.168.50.0/24", action: "vpn", note: "办公室网段"},
		{raw: "10.20.1.5 ; 单机堡垒机", cidr: "10.20.1.5/32", action: "vpn", note: "单机堡垒机"},
		{raw: "fd00::1", cidr: "fd00::1/128", action: "vpn"},
		{raw: "!192.168.1.0/24 # 排除家庭网段", cidr: "192.168.1.0/24", action: "direct", note: "排除家庭网段"},
		{raw: "! 192.168.0.0 255.255.255.0", cidr: "192.168.0.0/24", action: "direct"},
		{raw: "route 172.20.0.0 255.255.0.0", cidr: "172.20.0.0/16", action: "vpn"},
		{raw: "route 172.21.0.0 255.255.0.0 vpn_gateway", cidr: "172.21.0.0/16", action: "vpn"},
		{raw: "route 192.168.2.0 255.255.255.0 net_gateway", cidr: "192.168.2.0/24", action: "direct"},
		{raw: `push "route 10.30.0.0 255.255.0.0" # 推送指令`, cidr: "10.30.0.0/16", action: "vpn", note: "推送指令"},
		{raw: "route-ipv6 fd00:abcd::/48", cidr: "fd00:abcd::/48", action: "vpn"},
		{raw: `push "route-ipv6 fd00:ef00::/48"`, cidr: "fd00:ef00::/48", action: "vpn"},
	}

	for _, tc := range validCases {
		got, err := ParseStaticRouteEntry(tc.raw)
		if err != nil {
			t.Fatalf("ParseStaticRouteEntry(%q) unexpected error: %v", tc.raw, err)
		}
		if got.CIDR != tc.cidr || got.Action != tc.action || !got.Enabled || got.Note != tc.note {
			t.Fatalf("ParseStaticRouteEntry(%q) = %+v, want cidr=%s action=%s note=%q", tc.raw, got, tc.cidr, tc.action, tc.note)
		}
	}

	invalidCases := []string{
		"",
		"# pure comment",
		"; semicolon comment",
		"not-an-ip",
		"192.168.1.0/33",
		"192.168.1.0 255.0.255.0",
		"192.168.1.0/255.0.255.0",
		"route net_gateway",
		"192.168.1.0 invalid-mask",
	}
	for _, raw := range invalidCases {
		if got, err := ParseStaticRouteEntry(raw); err == nil {
			t.Fatalf("expected error for invalid entry %q, got %+v", raw, got)
		}
	}

	batch := `
# 公司核心网段
10.20.0.0/16 # 研发网
192.168.50.0 255.255.255.0 ; 财务网
!192.168.1.0/24 # 家庭局域网
10.20.0.0/16
0.0.0.0/0
10.99.0.0/24, !10.99.0.1
bad-cidr-entry
`
	routes, warnings, errs := ParseStaticRoutesBatch(batch)
	if len(routes) != 6 {
		t.Fatalf("expected 6 deduplicated routes, got %d: %+v", len(routes), routes)
	}
	if len(warnings) < 2 {
		t.Fatalf("expected duplicate and default-route warnings, got %v", warnings)
	}
	if len(errs) != 1 {
		t.Fatalf("expected 1 line error, got %v", errs)
	}
}

func TestLegacyIntranetCIDRsMigrationAndStoreCachedPush(t *testing.T) {
	dir := t.TempDir()
	storePath := filepath.Join(dir, "vpn_profiles.json")
	caPEM, _ := genSelfSignedPEM(t)

	// Write legacy v1 profile JSON without staticRoutes / routeMode / bypassFakeIp / acceptPushed*.
	legacyJSON := `{
  "version": 1,
  "profiles": [
    {
      "id": "vpn-legacy-1",
      "name": "旧版 OpenVPN",
      "protocol": "openvpn",
      "enabled": true,
      "sortOrder": 10,
      "routing": {
        "intranetCidrs": ["10.20.0.0/16", "192.168.50.1"],
        "intranetDomains": ["corp.internal"],
        "intranetDns": ["10.20.0.53"],
        "autoProtocolDns": false,
        "includeInVpnGroup": true
      },
      "probe": {"mode": "auto", "timeoutMs": 8000},
      "openvpn": {
        "server": "ovpn.example.com",
        "port": 1194,
        "proto": "udp",
        "dev": "tun",
        "udp": true,
        "username": "alice",
        "ca": "` + strings.ReplaceAll(strings.TrimSpace(caPEM), "\n", `\n`) + `"
      }
    }
  ]
}`
	if err := os.WriteFile(storePath, []byte(legacyJSON), 0o600); err != nil {
		t.Fatalf("write legacy json: %v", err)
	}

	st, err := NewStore(storePath)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}
	rec, ok := st.Get("vpn-legacy-1")
	if !ok {
		t.Fatalf("expected legacy profile to load")
	}
	if rec.Routing.RouteMode != model.VPNRouteModeSplit {
		t.Fatalf("expected default routeMode=split, got %q", rec.Routing.RouteMode)
	}
	if !rec.Routing.EffectiveBypassFakeIP() || !rec.Routing.EffectiveAcceptPushedRoutes() || !rec.Routing.EffectiveAcceptPushedDNS() {
		t.Fatalf("expected default-true effective booleans for legacy record")
	}
	if len(rec.Routing.StaticRoutes) != 2 || rec.Routing.StaticRoutes[0].CIDR != "10.20.0.0/16" || rec.Routing.StaticRoutes[1].CIDR != "192.168.50.1/32" {
		t.Fatalf("legacy intranetCidrs migration mismatch: %+v", rec.Routing.StaticRoutes)
	}

	// Update static routes with a disabled route and an exclude route; IntranetCIDRs should mirror only enabled "vpn" routes.
	rec.Routing.StaticRoutes = []model.VPNStaticRoute{
		{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true, Note: "研发"},
		{CIDR: "10.30.0.0/16", Action: "vpn", Enabled: false, Note: "停用"},
		{CIDR: "10.20.1.0/24", Action: "direct", Enabled: true, Note: "排除"},
	}
	saved, err := st.Upsert(rec)
	if err != nil {
		t.Fatalf("Upsert failed: %v", err)
	}
	if !slices.Equal(saved.Routing.IntranetCIDRs, []string{"10.20.0.0/16"}) {
		t.Fatalf("expected IntranetCIDRs mirrored to [10.20.0.0/16], got %v", saved.Routing.IntranetCIDRs)
	}

	// UpdateCachedPush: first push changes and strips 0.0.0.0/0 into RedirectGateway.
	push1 := model.VPNPushedState{
		AssignedIPs: []string{"10.8.0.6/24"},
		Routes:      []string{"172.20.0.0/16", "0.0.0.0/0", "192.168.88.0/24"},
		DNS:         []string{"10.8.0.1"},
	}
	changed, updated, err := st.UpdateCachedPush(saved.ID, push1)
	if err != nil || !changed || updated.CachedPush == nil {
		t.Fatalf("first UpdateCachedPush failed: changed=%v err=%v cached=%+v", changed, err, updated.CachedPush)
	}
	if !updated.CachedPush.RedirectGateway {
		t.Fatalf("expected 0.0.0.0/0 to set RedirectGateway=true")
	}
	if !slices.Equal(updated.CachedPush.Routes, []string{"172.20.0.0/16", "192.168.88.0/24"}) {
		t.Fatalf("unexpected normalized pushed routes: %v", updated.CachedPush.Routes)
	}

	// Identical push (even with new UpdatedAt) must report changed=false.
	push1Again := push1
	push1Again.UpdatedAt = time.Now().Add(time.Minute).Format(time.RFC3339)
	changed2, _, err := st.UpdateCachedPush(saved.ID, push1Again)
	if err != nil || changed2 {
		t.Fatalf("expected idempotent UpdateCachedPush changed=false, got changed=%v err=%v", changed2, err)
	}

	// Dynamic IP rotation with identical routes/DNS: PushedRoutingDiffers must return false (prevents reload loop).
	pushIPRotated := push1
	pushIPRotated.AssignedIPs = []string{"10.8.0.9/24"}
	if PushedRoutingDiffers(updated.CachedPush, pushIPRotated, true, true) {
		t.Fatalf("ephemeral AssignedIPs change must not report routing diff")
	}
	changed3, updated3, err := st.UpdateCachedPush(saved.ID, pushIPRotated)
	if err != nil || !changed3 || updated3.CachedPush.AssignedIPs[0] != "10.8.0.9/24" {
		t.Fatalf("expected AssignedIPs update to persist: changed=%v err=%v", changed3, err)
	}

	// Editing note on same OpenVPN server preserves CachedPush when input has CachedPush=nil.
	editCopy := updated3
	editCopy.Note = "更新备注"
	editCopy.CachedPush = nil
	afterEdit, err := st.Upsert(editCopy)
	if err != nil || afterEdit.CachedPush == nil || len(afterEdit.CachedPush.Routes) != 2 {
		t.Fatalf("expected Upsert on same server to preserve CachedPush: %+v err=%v", afterEdit.CachedPush, err)
	}

	// Changing OpenVPN server clears stale CachedPush.
	serverChange := afterEdit
	serverChange.CachedPush = nil
	serverChange.OpenVPN.Server = "new-ovpn.example.com"
	afterServerChange, err := st.Upsert(serverChange)
	if err != nil || afterServerChange.CachedPush != nil {
		t.Fatalf("expected server change to clear stale CachedPush: %+v err=%v", afterServerChange.CachedPush, err)
	}
}

func TestLPMSortingExcludeOverrideResolveRoutesAndModes(t *testing.T) {
	caPEM, keyPEM := genSelfSignedPEM(t)
	ovpnRec := model.VPNProfileRecord{
		ID:       "vpn-lpm-1",
		Name:     "CorpOVPN",
		Protocol: model.VPNProtocolOpenVPN,
		Enabled:  true,
		Routing: model.VPNRoutingConfig{
			StaticRoutes: []model.VPNStaticRoute{
				{CIDR: "10.0.0.0/8", Action: "vpn", Enabled: true},
				{CIDR: "10.20.1.0/24", Action: "vpn", Enabled: true},
				{CIDR: "10.20.2.0/24", Action: "direct", Enabled: true},
				{CIDR: "172.20.0.0/16", Action: "direct", Enabled: true}, // overrides identical pushed route
				{CIDR: "10.20.1.5/32", Action: "vpn", Enabled: true},
				{CIDR: "fd00:1::1/128", Action: "vpn", Enabled: true},
			},
			IntranetDomains:   []string{"corp.internal"},
			RouteMode:         model.VPNRouteModeSplit,
			ResolveRoutes:     false,
			IncludeInVPNGroup: true,
			IPVersion:         "ipv4-prefer",
		},
		CachedPush: &model.VPNPushedState{
			AssignedIPs: []string{"10.8.0.2/24"},
			Routes:      []string{"172.20.0.0/16", "172.21.0.0/16"},
			DNS:         []string{"10.8.0.1"},
		},
		OpenVPN: &model.OpenVPNConfig{
			Server: "ovpn.corp.local",
			Port:   1194,
			Proto:  "udp",
			Dev:    "tun",
			CA:     caPEM,
			Cert:   caPEM,
			UDP:    true,
		},
	}

	// Verify ip-version and pushed DNS merged into outbound map + real Mihomo validation.
	secrets := VPNSecretBundle{OpenVPNKey: keyPEM}
	if err := ValidateProfile(ovpnRec, secrets); err != nil {
		t.Fatalf("ValidateProfile with ip-version and pushed DNS failed: %v", err)
	}
	outMap, err := BuildOutboundMap(ovpnRec, secrets, "CorpOVPN", "")
	if err != nil {
		t.Fatalf("BuildOutboundMap failed: %v", err)
	}
	if outMap["ip-version"] != "ipv4-prefer" {
		t.Fatalf("expected ip-version=ipv4-prefer in outbound map, got %v", outMap["ip-version"])
	}
	if outMap["remote-dns-resolve"] != true {
		t.Fatalf("expected pushed DNS to enable remote-dns-resolve")
	}

	bundle := BuildRoutingRulesAndDNS(ovpnRec, "CorpOVPN")
	// Expected SpecificRules order:
	// 0: DOMAIN-SUFFIX,corp.internal,CorpOVPN
	// 1: /128 vpn (fd00:1::1/128)
	// 2: /32 vpn (10.20.1.5/32)
	// 3: /24 direct BEFORE /24 vpn (10.20.2.0/24 DIRECT before 10.20.1.0/24 CorpOVPN)
	// 4: /24 vpn (10.20.1.0/24)
	// 5: /16 direct (172.20.0.0/16 DIRECT overrides pushed route)
	// 6: /16 vpn (172.21.0.0/16 from CachedPush)
	// 7: /8 vpn (10.0.0.0/8)
	wantSpecific := []string{
		"DOMAIN-SUFFIX,corp.internal,CorpOVPN",
		"IP-CIDR6,fd00:1::1/128,CorpOVPN,no-resolve",
		"IP-CIDR,10.20.1.5/32,CorpOVPN,no-resolve",
		"IP-CIDR,10.20.2.0/24,DIRECT,no-resolve",
		"IP-CIDR,10.20.1.0/24,CorpOVPN,no-resolve",
		"IP-CIDR,172.20.0.0/16,DIRECT,no-resolve",
		"IP-CIDR,172.21.0.0/16,CorpOVPN,no-resolve",
		"IP-CIDR,10.0.0.0/8,CorpOVPN,no-resolve",
	}
	if !slices.Equal(bundle.SpecificRules, wantSpecific) {
		t.Fatalf("LPM SpecificRules mismatch:\ngot:  %v\nwant: %v", bundle.SpecificRules, wantSpecific)
	}
	if got := bundle.NameserverPolicy["+.corp.internal"]; !slices.Equal(got, []string{"udp://10.8.0.1#CorpOVPN"}) {
		t.Fatalf("expected pushed DNS in nameserver-policy, got %v", got)
	}

	// Disabling AcceptPushedRoutes and AcceptPushedDNS suppresses pushed route & pushed DNS.
	ovpnNoPush := cloneProfileRecord(ovpnRec)
	ovpnNoPush.Routing.AcceptPushedRoutes = model.BoolPtr(false)
	ovpnNoPush.Routing.AcceptPushedDNS = model.BoolPtr(false)
	bundleNoPush := BuildRoutingRulesAndDNS(ovpnNoPush, "CorpOVPN")
	for _, r := range bundleNoPush.SpecificRules {
		if strings.Contains(r, "172.21.0.0/16") {
			t.Fatalf("pushed route leaked when acceptPushedRoutes=false: %v", bundleNoPush.SpecificRules)
		}
	}
	if len(bundleNoPush.NameserverPolicy) != 0 {
		t.Fatalf("pushed DNS leaked into nameserver-policy when acceptPushedDns=false: %v", bundleNoPush.NameserverPolicy)
	}

	// ResolveRoutes=true omits ,no-resolve on SpecificRules and PrivateRules.
	ovpnPrivate := cloneProfileRecord(ovpnRec)
	ovpnPrivate.Routing.RouteMode = model.VPNRouteModePrivate
	ovpnPrivate.Routing.ResolveRoutes = true
	bundlePriv := BuildRoutingRulesAndDNS(ovpnPrivate, "CorpOVPN")
	if len(bundlePriv.PrivateRules) != 3 {
		t.Fatalf("expected 3 RFC1918 PrivateRules, got %v", bundlePriv.PrivateRules)
	}
	for _, r := range append(append([]string(nil), bundlePriv.SpecificRules...), bundlePriv.PrivateRules...) {
		if strings.Contains(r, "no-resolve") {
			t.Fatalf("expected no-resolve omitted when resolveRoutes=true, got %q", r)
		}
	}

	// Global mode produces NETWORK,TCP/UDP in GlobalRules and safety DIRECT rules before them in merged Rules.
	ovpnGlobal := cloneProfileRecord(ovpnRec)
	ovpnGlobal.Routing.RouteMode = model.VPNRouteModeGlobal
	bundleGlob := BuildRoutingRulesAndDNS(ovpnGlobal, "CorpOVPN")
	if !slices.Equal(bundleGlob.GlobalRules, []string{"NETWORK,TCP,CorpOVPN", "NETWORK,UDP,CorpOVPN"}) {
		t.Fatalf("unexpected GlobalRules: %v", bundleGlob.GlobalRules)
	}
	idxSafety := slices.Index(bundleGlob.Rules, "IP-CIDR,127.0.0.0/8,DIRECT,no-resolve")
	idxNetTCP := slices.Index(bundleGlob.Rules, "NETWORK,TCP,CorpOVPN")
	if idxSafety < 0 || idxNetTCP < 0 || idxSafety >= idxNetTCP {
		t.Fatalf("expected safety DIRECT rule before NETWORK,TCP in merged Rules: %v", bundleGlob.Rules)
	}
}

func TestOpenVPNHandshakeLogParsingAndStatusTracker(t *testing.T) {
	line := "handshake complete: prefixes=[10.8.0.6/24 fd00::6/64] routes=[172.20.0.0/16 0.0.0.0/0 192.168.50.0/24] peer-id=3 dns=[10.8.0.1 172.20.0.53] redirect=false block-ipv6=false"
	push, ok := ParseOpenVPNHandshakeLog(line)
	if !ok {
		t.Fatalf("ParseOpenVPNHandshakeLog failed to parse valid line")
	}
	if !slices.Equal(push.AssignedIPs, []string{"10.8.0.6/24", "fd00::6/64"}) {
		t.Fatalf("unexpected AssignedIPs: %v", push.AssignedIPs)
	}
	if !slices.Equal(push.Routes, []string{"172.20.0.0/16", "192.168.50.0/24"}) {
		t.Fatalf("unexpected Routes (0.0.0.0/0 must be stripped): %v", push.Routes)
	}
	if !slices.Equal(push.DNS, []string{"10.8.0.1", "172.20.0.53"}) {
		t.Fatalf("unexpected DNS: %v", push.DNS)
	}
	if !push.RedirectGateway {
		t.Fatalf("expected RedirectGateway=true due to 0.0.0.0/0 route")
	}

	// Empty routes/dns with redirect=true
	emptyLine := "handshake complete: prefixes=[10.8.0.2/32] routes=[] peer-id=0 dns=[] redirect=true block-ipv6=false"
	pushEmpty, ok := ParseOpenVPNHandshakeLog(emptyLine)
	if !ok || !pushEmpty.RedirectGateway || len(pushEmpty.Routes) != 0 || len(pushEmpty.AssignedIPs) != 1 {
		t.Fatalf("unexpected empty handshake parse: ok=%v push=%+v", ok, pushEmpty)
	}

	// StatusTracker passive capture + callback delivery.
	var gotProfileID string
	var gotPush model.VPNPushedState
	tr := NewStatusTracker(nil)
	tr.SetOnOpenVPNPush(func(profileID string, p model.VPNPushedState) {
		gotProfileID = profileID
		gotPush = p
	})
	tr.SyncProfiles(
		[]model.VPNProfileRecord{{ID: "ovpn-1", Name: "CorpOVPN", Protocol: model.VPNProtocolOpenVPN, Enabled: true}},
		map[string]string{"ovpn-1": "CorpOVPN"},
		true,
	)
	tr.ConsumeLog("debug", "[OpenVPN](CorpOVPN) "+line)
	rt := tr.Get("ovpn-1")
	if rt.State != model.VPNStateConnected || !rt.PushedRedirectGateway || len(rt.PushedRoutes) != 2 || len(rt.PushedDNS) != 2 {
		t.Fatalf("StatusTracker OpenVPN runtime mismatch: %+v", rt)
	}
	if gotProfileID != "ovpn-1" || len(gotPush.Routes) != 2 {
		t.Fatalf("onOpenVPNPush callback mismatch: id=%q push=%+v", gotProfileID, gotPush)
	}
}

func TestOpenVPNPushReplyConversionAndFetchValidation(t *testing.T) {
	reply, err := ovpn.ParsePushReply("PUSH_REPLY,route 172.20.0.0 255.255.0.0,route 0.0.0.0 0.0.0.0,route-ipv6 fd00:10::/48,dhcp-option DNS 10.8.0.1,ifconfig 10.8.0.6 255.255.255.0,redirect-gateway def1")
	if err != nil {
		t.Fatalf("ovpn.ParsePushReply failed: %v", err)
	}
	st := PushReplyToState(reply)
	if !st.RedirectGateway {
		t.Fatalf("expected RedirectGateway=true")
	}
	if !slices.Equal(st.AssignedIPs, []string{"10.8.0.6/24"}) {
		t.Fatalf("unexpected AssignedIPs: %v", st.AssignedIPs)
	}
	if !slices.Equal(st.Routes, []string{"172.20.0.0/16", "fd00:10::/48"}) {
		t.Fatalf("unexpected Routes: %v", st.Routes)
	}
	if !slices.Equal(st.DNS, []string{"10.8.0.1"}) {
		t.Fatalf("unexpected DNS: %v", st.DNS)
	}

	// Non-OpenVPN protocol rejected
	if _, err := FetchOpenVPNPush(context.Background(), model.VPNProfileRecord{Protocol: model.VPNProtocolWireGuard}, VPNSecretBundle{}, nil); err == nil {
		t.Fatalf("expected error for non-OpenVPN profile")
	}

	// Propagates custom dialFn error cleanly
	caPEM, keyPEM := genSelfSignedPEM(t)
	ovpnProf := model.VPNProfileRecord{
		ID:       "ovpn-err",
		Name:     "ErrOVPN",
		Protocol: model.VPNProtocolOpenVPN,
		OpenVPN: &model.OpenVPNConfig{
			Server: "127.0.0.1",
			Port:   1194,
			Proto:  "tcp",
			Dev:    "tun",
			CA:     caPEM,
			Cert:   caPEM,
		},
	}
	dialErr := errors.New("mock dial refused")
	_, err = FetchOpenVPNPush(context.Background(), ovpnProf, VPNSecretBundle{OpenVPNKey: keyPEM}, func(ctx context.Context, network, addr string) (net.Conn, error) {
		return nil, dialErr
	})
	if err == nil || !strings.Contains(err.Error(), "mock dial refused") {
		t.Fatalf("expected dial error propagation, got: %v", err)
	}
}

func TestImportOpenVPNExtendedDirectivesAndYAMLIpVersion(t *testing.T) {
	caPEM, keyPEM := genSelfSignedPEM(t)
	ovpnConf := `
client
dev tun
proto udp
remote ovpn.corp.example.com 1194
cipher AES-256-GCM
link-mtu 1500
mssfix 1400
handshake-timeout 25
tran-window 1800
push-peer-info
setenv UV_CLIENT mihomoturbo
route-nopull
pull-filter ignore "dhcp-option DNS"
redirect-gateway def1
route 10.20.0.0 255.255.0.0
route 192.168.1.0 255.255.255.0 net_gateway
route-ipv6 fd00:20::/48
<ca>
` + caPEM + `
</ca>
<cert>
` + caPEM + `
</cert>
<key>
` + keyPEM + `
</key>
`
	res, err := ImportOpenVPNConf(ovpnConf, "office-full.ovpn")
	if err != nil {
		t.Fatalf("ImportOpenVPNConf failed: %v", err)
	}
	in := res.Input
	if in.Routing.EffectiveRouteMode() != model.VPNRouteModeSplit {
		t.Fatalf("redirect-gateway must NOT auto-switch routeMode to global; got %q", in.Routing.RouteMode)
	}
	if in.Routing.EffectiveAcceptPushedRoutes() {
		t.Fatalf("route-nopull must disable AcceptPushedRoutes")
	}
	if in.Routing.EffectiveAcceptPushedDNS() {
		t.Fatalf("pull-filter ignore dhcp-option DNS must disable AcceptPushedDNS")
	}
	if len(in.Routing.StaticRoutes) != 3 {
		t.Fatalf("expected 3 StaticRoutes (route + net_gateway + route-ipv6), got %+v", in.Routing.StaticRoutes)
	}
	if in.Routing.StaticRoutes[0].Note != "来自 .ovpn" || in.Routing.StaticRoutes[1].Action != "direct" || in.Routing.StaticRoutes[2].CIDR != "fd00:20::/48" {
		t.Fatalf("unexpected parsed StaticRoutes: %+v", in.Routing.StaticRoutes)
	}
	if in.OpenVPN.HandshakeTimeout != 25 || in.OpenVPN.TranWindow == nil || *in.OpenVPN.TranWindow != 1800 {
		t.Fatalf("unexpected handshake-timeout/tran-window: %+v", in.OpenVPN)
	}
	if in.OpenVPN.PeerInfo["UV_CLIENT"] != "mihomoturbo" {
		t.Fatalf("expected setenv UV_CLIENT in PeerInfo, got %+v", in.OpenVPN.PeerInfo)
	}
	joinedWarn := strings.Join(res.Warnings, "\n")
	for _, kw := range []string{"redirect-gateway", "link-mtu", "mssfix"} {
		if !strings.Contains(joinedWarn, kw) {
			t.Fatalf("expected warning mentioning %q, got warnings: %v", kw, res.Warnings)
		}
	}

	// YAML import parses ip-version
	yamlSnippet := `
name: WG-IPv4Prefer
type: wireguard
server: wg.example.com
port: 51820
ip: 10.0.0.2/32
public-key: pubkey
private-key: privkey
ip-version: ipv4-prefer
`
	yRes, err := ImportMihomoYAML(yamlSnippet)
	if err != nil {
		t.Fatalf("ImportMihomoYAML failed: %v", err)
	}
	if yRes.Input.Routing.IPVersion != "ipv4-prefer" {
		t.Fatalf("expected ip-version=ipv4-prefer, got %q", yRes.Input.Routing.IPVersion)
	}
}

func TestDetectRoutingConflicts(t *testing.T) {
	profiles := []model.VPNProfileRecord{
		{
			ID:        "vpn-1",
			Name:      "主隧道",
			Protocol:  model.VPNProtocolWireGuard,
			Enabled:   true,
			SortOrder: 10,
			Routing: model.VPNRoutingConfig{
				RouteMode: model.VPNRouteModeGlobal,
				StaticRoutes: []model.VPNStaticRoute{
					{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true},
					{CIDR: "172.20.0.0/16", Action: "direct", Enabled: true},
				},
			},
		},
		{
			ID:        "vpn-2",
			Name:      "副隧道",
			Protocol:  model.VPNProtocolOpenVPN,
			Enabled:   true,
			SortOrder: 20,
			Routing: model.VPNRoutingConfig{
				RouteMode: model.VPNRouteModeGlobal,
				StaticRoutes: []model.VPNStaticRoute{
					{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true},
					{CIDR: "172.20.5.0/24", Action: "vpn", Enabled: true},
				},
			},
		},
		{
			ID:        "vpn-disabled",
			Name:      "停用隧道",
			Protocol:  model.VPNProtocolWireGuard,
			Enabled:   false,
			SortOrder: 30,
			Routing: model.VPNRoutingConfig{
				RouteMode: model.VPNRouteModeGlobal,
				StaticRoutes: []model.VPNStaticRoute{
					{CIDR: "10.20.0.0/16", Action: "vpn", Enabled: true},
				},
			},
		},
	}

	conflicts := DetectRoutingConflicts(profiles)
	if len(conflicts["vpn-disabled"]) != 0 {
		t.Fatalf("disabled tunnel must not produce conflicts: %v", conflicts["vpn-disabled"])
	}
	c1 := strings.Join(conflicts["vpn-1"], "\n")
	c2 := strings.Join(conflicts["vpn-2"], "\n")
	if !strings.Contains(c1, "全局接管") || !strings.Contains(c1, "10.20.0.0/16") {
		t.Fatalf("expected global & duplicate conflicts on vpn-1, got: %v", conflicts["vpn-1"])
	}
	if !strings.Contains(c2, "全局接管") || !strings.Contains(c2, "10.20.0.0/16") || !strings.Contains(c2, "172.20.5.0/24") {
		t.Fatalf("expected global, duplicate, and exclude-shadow conflicts on vpn-2, got: %v", conflicts["vpn-2"])
	}
}

func TestZeroTierWakeProbeClassificationAndErrorTranslation(t *testing.T) {
	base := model.VPNProbeResult{
		Mode:     "wake",
		Target:   "100.100.100.100:80",
		TestedAt: time.Now().Format(time.RFC3339),
	}

	// 1. Outside managed routes on dummy wake address proves ZeroTier stack & controller routes are ready.
	res := classifyWakeOverlayError(C.ZeroTier, base, errors.New("destination 100.100.100.100 is outside ZeroTier managed routes"))
	if !res.OK || res.Error != "" || res.RTTMs != 0 || !strings.Contains(res.Message, "ZeroTier 隧道已就绪") {
		t.Fatalf("expected wake OK with readiness message, got: %+v", res)
	}

	// 2. IPv6-only ZeroTier network rejecting IPv4 wake address also proves readiness.
	resV6 := classifyWakeOverlayError(C.ZeroTier, base, errors.New("ZeroTier network has no managed IPv4 address"))
	if !resV6.OK || resV6.Error != "" || resV6.RTTMs != 0 {
		t.Fatalf("expected IPv6-only ZeroTier wake OK, got: %+v", resV6)
	}

	// 3. Real ZeroTier failures must NOT be falsely classified as OK.
	resDenied := classifyWakeOverlayError(C.ZeroTier, base, errors.New("ZeroTier network access denied"))
	if resDenied.OK || !strings.Contains(resDenied.Error, "勾选授权") {
		t.Fatalf("expected access denied failure with Chinese guidance, got: %+v", resDenied)
	}

	resNotFound := classifyWakeOverlayError(C.ZeroTier, base, errors.New("ZeroTier network not found or controller unsupported"))
	if resNotFound.OK || !strings.Contains(resNotFound.Error, "16 位网络 ID") {
		t.Fatalf("expected network not found failure (not generic wake ok), got: %+v", resNotFound)
	}

	resTimeout := classifyWakeOverlayError(C.ZeroTier, base, context.DeadlineExceeded)
	if resTimeout.OK || !strings.Contains(resTimeout.Error, "超时") {
		t.Fatalf("expected Chinese timeout guidance, got: %+v", resTimeout)
	}

	// 4. Tailscale generic no-route wake remains OK without fake RTT.
	resTS := classifyWakeOverlayError(C.Tailscale, base, errors.New("no route to host"))
	if !resTS.OK || resTS.RTTMs != 0 || !strings.Contains(resTS.Message, "Tailscale") {
		t.Fatalf("expected Tailscale wake OK with zero RTT, got: %+v", resTS)
	}

	// 5. Explicit TCP/HTTP probe targeting an IP outside ZeroTier managed routes translates to clear Chinese.
	explicitErr := formatProbeError(C.ZeroTier, "192.168.1.1:80", errors.New("destination 192.168.1.1 is outside ZeroTier managed routes"))
	if !strings.Contains(explicitErr, "192.168.1.1:80") || !strings.Contains(explicitErr, "托管路由网段") {
		t.Fatalf("unexpected translated explicit ZeroTier probe error: %q", explicitErr)
	}
}

func TestZeroTierJoinedLogAndWakeProbeStatusTracking(t *testing.T) {
	tr := NewStatusTracker(nil)
	profiles := []model.VPNProfileRecord{
		{ID: "zt-1", Name: "ZeroTier-Home", Protocol: model.VPNProtocolZeroTier, Enabled: true},
	}
	tr.SyncProfiles(profiles, map[string]string{"zt-1": "ZeroTier-Home"}, true)

	// Step 1: node initialized -> auth_required
	tr.ConsumeLog("info", "[ZeroTier](ZeroTier-Home) node 9c591578b9 initialized; authorize this ID on network abfd31bd4766e42a")
	info := tr.Get("zt-1")
	if info.State != model.VPNStateAuthRequired || info.ZeroTierNodeID != "9c591578b9" {
		t.Fatalf("expected auth_required with node id, got: %+v", info)
	}

	// Step 2: wake probe times out while auth_required -> must NOT stamp LastProbeError
	tr.RecordProbe("zt-1", model.VPNProbeResult{
		ProfileID: "zt-1",
		OK:        false,
		Mode:      "wake",
		Error:     "ZeroTier 握手等待超时",
	})
	info = tr.Get("zt-1")
	if info.State != model.VPNStateAuthRequired || info.LastProbeError != "" || info.LastProbeMode != "wake" {
		t.Fatalf("wake timeout during auth_required must not set error banner: %+v", info)
	}

	// Step 3: user authorizes node and ZeroTier logs joined network with addresses & routes
	tr.ConsumeLog("info", "[ZeroTier](ZeroTier-Home) joined network abfd31bd4766e42a (HomeNet), addresses=[10.147.20.5/24] routes=[{10.147.20.0/24 invalid IP 0 0} {172.18.0.0/16 10.147.20.1 0 0} {0.0.0.0/0 10.147.20.1 0 0}] mtu=2800")
	info = tr.Get("zt-1")
	if info.State != model.VPNStateConnected {
		t.Fatalf("expected connected after joined network log, got: %+v", info)
	}
	if !slices.Equal(info.AssignedIPs, []string{"10.147.20.5/24"}) {
		t.Fatalf("unexpected ZeroTier AssignedIPs: %v", info.AssignedIPs)
	}
	if !slices.Equal(info.PushedRoutes, []string{"10.147.20.0/24", "172.18.0.0/16"}) {
		t.Fatalf("unexpected ZeroTier managed routes (0.0.0.0/0 should be excluded): %v", info.PushedRoutes)
	}

	// Step 4: wake probe succeeds with readiness message -> clears error and keeps connected with zero RTT
	tr.RecordProbe("zt-1", model.VPNProbeResult{
		ProfileID: "zt-1",
		OK:        true,
		Mode:      "wake",
		RTTMs:     0,
		Message:   "ZeroTier 隧道已就绪；未配置探活目标，填写网段内设备地址可测量真实延迟",
	})
	info = tr.Get("zt-1")
	if !info.LastProbeOK || info.LastProbeMode != "wake" || info.LastProbeRTTMs != 0 || info.LastProbeError != "" {
		t.Fatalf("unexpected wake probe state: %+v", info)
	}
}
