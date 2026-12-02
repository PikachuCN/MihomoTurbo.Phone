package vpn

import (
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
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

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
	if !strings.HasPrefix(rb.Rules[0], "IP-CIDR,100.64.0.0/10,MyTailscale,no-resolve") {
		t.Fatalf("unexpected IPv4 rule: %s", rb.Rules[0])
	}
	if !strings.HasPrefix(rb.Rules[1], "IP-CIDR6,fd7a:115c:a1e0::/48,MyTailscale,no-resolve") {
		t.Fatalf("unexpected IPv6 rule: %s", rb.Rules[1])
	}
	if got := rb.NameserverPolicy["+.ts.net"]; len(got) == 0 || got[0] != "tailscale://MyTailscale" {
		t.Fatalf("expected tailscale:// nameserver-policy, got %#v", rb.NameserverPolicy)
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
