package com.mihomoturbo.phone.ui.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.core.AmneziaWGConfig
import com.mihomoturbo.phone.core.EasyTierVPNConfig
import com.mihomoturbo.phone.core.MasqueVPNConfig
import com.mihomoturbo.phone.core.OpenVPNConfig
import com.mihomoturbo.phone.core.TrustTunnelVPNConfig
import com.mihomoturbo.phone.core.VPNSecretMask
import com.mihomoturbo.phone.core.VPNSecretsInput
import com.mihomoturbo.phone.core.WireGuardPeerConfig
import com.mihomoturbo.phone.core.WireGuardVPNConfig
import com.mihomoturbo.phone.core.ZeroTierOrbitConfig
import com.mihomoturbo.phone.core.ZeroTierVPNConfig
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTheme

private val IP_STACK_OPTIONS = listOf(
    SegmentOption("", "默认"),
    SegmentOption("auto", "auto"),
    SegmentOption("mips", "mips"),
    SegmentOption("gvisor", "gvisor"),
)

private val CONGESTION_OPTIONS = listOf(
    "" to "默认",
    "cubic" to "cubic",
    "reno" to "reno",
    "bbr" to "bbr",
    "bbr3" to "bbr3",
)

private val QUIC_CONGESTION_OPTIONS = listOf(
    "" to "默认",
    "cubic" to "cubic",
    "bbr" to "bbr",
)

private val BBR_PROFILE_OPTIONS = listOf(
    "" to "默认",
    "standard" to "standard",
    "conservative" to "conservative",
    "aggressive" to "aggressive",
)

private val ZEROTIER_TCP_FALLBACK_OPTIONS = listOf(
    "" to "默认",
    "auto" to "auto",
    "force" to "force",
    "disable" to "disable",
)

private val AWG_VERSION_OPTIONS = listOf(
    0 to "自动",
    1 to "v1",
    2 to "v2",
    3 to "v3",
)

// =============================================================================
// OpenVPN 高级参数区
// =============================================================================

@Composable
internal fun OpenVpnAdvancedFields(
    cfg: OpenVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    onUpdateCfg: (OpenVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 加密与认证套件
        SubSectionLabel(title = "加密与压缩套件")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.cipher,
                onValueChange = { onUpdateCfg(cfg.copy(cipher = it.trim())) },
                label = "加密算法（cipher）",
                placeholder = "AES-256-GCM",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.auth,
                onValueChange = { onUpdateCfg(cfg.copy(auth = it.trim())) },
                label = "摘要算法（auth）",
                placeholder = "SHA256",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        BufferedDelimitedListField(
            items = cfg.dataCiphers,
            delimiter = ":",
            splitDelimiters = arrayOf(":", ",", "\n", "\r"),
            onItemsChange = { onUpdateCfg(cfg.copy(dataCiphers = it)) },
            label = "Data Ciphers（冒号分隔，可选）",
            placeholder = "AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305",
            singleLine = true,
        )
        MihomoTextField(
            value = cfg.dataCipherFallback,
            onValueChange = { onUpdateCfg(cfg.copy(dataCipherFallback = it.trim())) },
            label = "回退加密算法（data-ciphers-fallback）",
            placeholder = "例如 AES-256-CBC（兼容旧服务端）",
            monospace = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.keyDirection,
                onValueChange = { onUpdateCfg(cfg.copy(keyDirection = it.trim())) },
                label = "key-direction",
                placeholder = "0 / 1 / bidirectional",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.compLzo,
                onValueChange = { onUpdateCfg(cfg.copy(compLzo = it.trim())) },
                label = "comp-lzo",
                placeholder = "no / yes / adaptive",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }

        MihomoHairlineDivider()

        // 传输超时与心跳
        SubSectionLabel(title = "传输参数与心跳超时")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.mtu > 0) cfg.mtu.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(mtu = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "MTU",
                placeholder = "1500",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.handshakeTimeout > 0) cfg.handshakeTimeout.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(handshakeTimeout = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "握手超时（秒）",
                placeholder = "60",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.ping > 0) cfg.ping.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(ping = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "Ping 心跳（秒）",
                placeholder = "10",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.pingRestart > 0) cfg.pingRestart.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(pingRestart = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "Ping-Restart（秒）",
                placeholder = "60",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = cfg.tranWindow?.toString().orEmpty(),
            onValueChange = { raw ->
                val digits = raw.filter(Char::isDigit)
                onUpdateCfg(cfg.copy(tranWindow = if (digits.isEmpty()) null else digits.toIntOrNull()))
            },
            label = "Tran-Window（秒，可选）",
            placeholder = "3600",
            monospace = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )

        IpStackModeSelector(
            mode = cfg.ipStackMode,
            onSelect = { onUpdateCfg(cfg.copy(ipStackMode = it)) },
        )
        ChipOptionSelector(
            label = "拥塞控制（congestion-controller）",
            selectedValue = cfg.congestionController,
            options = CONGESTION_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(congestionController = it)) },
        )

        CompactSwitchRow(
            title = "启用 UDP 转发",
            subtitle = "允许内网 UDP 流量经由此 OpenVPN 隧道转发",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )
        CompactSwitchRow(
            title = "强制远程 DNS 解析（remote-dns-resolve）",
            subtitle = "经由 OpenVPN 隧道内部解析目标域名（配置内网 DNS 时自动开启）",
            checked = cfg.remoteDnsResolve,
            onCheckedChange = { onUpdateCfg(cfg.copy(remoteDnsResolve = it)) },
        )

        BufferedPeerInfoField(
            peerInfo = cfg.peerInfo,
            onPeerInfoChange = { onUpdateCfg(cfg.copy(peerInfo = it)) },
        )

        MihomoHairlineDivider()

        // TLS 通道静态密钥
        SubSectionLabel(
            title = "TLS 通道密钥（三者互斥，按服务端要求择一填写）",
        )
        VpnSecretField(
            label = "TLS-Auth 静态密钥（可选）",
            value = secrets.openvpnTlsAuth,
            onValueChange = { onUpdateSecrets(secrets.copy(openvpnTlsAuth = it)) },
            hasSaved = mask.hasOpenvpnTlsAuth,
            cleared = secrets.clearOpenvpnTlsAuth,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearOpenvpnTlsAuth = cleared,
                        openvpnTlsAuth = if (cleared) "" else secrets.openvpnTlsAuth,
                    ),
                )
            },
            placeholder = "-----BEGIN OpenVPN Static key V1-----",
            singleLine = false,
        )
        VpnSecretField(
            label = "TLS-Crypt 密钥（可选）",
            value = secrets.openvpnTlsCrypt,
            onValueChange = { onUpdateSecrets(secrets.copy(openvpnTlsCrypt = it)) },
            hasSaved = mask.hasOpenvpnTlsCrypt,
            cleared = secrets.clearOpenvpnTlsCrypt,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearOpenvpnTlsCrypt = cleared,
                        openvpnTlsCrypt = if (cleared) "" else secrets.openvpnTlsCrypt,
                    ),
                )
            },
            placeholder = "-----BEGIN OpenVPN Static key V1-----",
            singleLine = false,
        )
        VpnSecretField(
            label = "TLS-Crypt-V2 密钥（可选）",
            value = secrets.openvpnTlsCryptV2,
            onValueChange = { onUpdateSecrets(secrets.copy(openvpnTlsCryptV2 = it)) },
            hasSaved = mask.hasOpenvpnTlsCryptV2,
            cleared = secrets.clearOpenvpnTlsCryptV2,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearOpenvpnTlsCryptV2 = cleared,
                        openvpnTlsCryptV2 = if (cleared) "" else secrets.openvpnTlsCryptV2,
                    ),
                )
            },
            placeholder = "-----BEGIN OpenVPN tls-crypt-v2 client key-----",
            singleLine = false,
        )
    }
}

// =============================================================================
// WireGuard / AmneziaWG 高级参数区
// =============================================================================

@Composable
internal fun WireGuardAdvancedFields(
    cfg: WireGuardVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    awgExpanded: Boolean,
    onToggleAwg: () -> Unit,
    onUpdateCfg: (WireGuardVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    val hasAwgExtended = remember(cfg.amneziaWg) {
        val a = cfg.amneziaWg
        a != null && (
            a.version > 0 || a.s3 != 0 || a.s4 != 0 ||
                a.i2.isNotBlank() || a.i3.isNotBlank() || a.i4.isNotBlank() || a.i5.isNotBlank() ||
                a.j1.isNotBlank() || a.j2.isNotBlank() || a.j3.isNotBlank() ||
                a.itime != 0L || a.headerProtectionKey.isNotBlank() ||
                a.contentPaddingAddition.isNotBlank() || a.rekeyAfterTime.isNotBlank() ||
                a.rekeyTimeout.isNotBlank() || a.rejectAfterTime.isNotBlank() ||
                a.keepaliveTimeout.isNotBlank() || a.maxHandshakeAttempts.isNotBlank() ||
                a.randomTrailers || a.disableCookies
            )
    }
    var awgV3Expanded by remember(hasAwgExtended) { mutableStateOf(hasAwgExtended) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VpnSecretField(
            label = "预共享密钥（pre-shared-key，可选）",
            value = secrets.wireguardPreSharedKey,
            onValueChange = { onUpdateSecrets(secrets.copy(wireguardPreSharedKey = it.trim())) },
            hasSaved = mask.hasWireguardPreSharedKey,
            cleared = secrets.clearWireguardPreSharedKey,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearWireguardPreSharedKey = cleared,
                        wireguardPreSharedKey = if (cleared) "" else secrets.wireguardPreSharedKey,
                    ),
                )
            },
            placeholder = "可选 PSK 增强抗量子安全",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.mtu > 0) cfg.mtu.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(mtu = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "MTU",
                placeholder = "1420",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.persistentKeepalive > 0) cfg.persistentKeepalive.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(persistentKeepalive = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "保活秒数",
                placeholder = "25",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.workers > 0) cfg.workers.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(workers = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "Workers 线程数",
                placeholder = "默认自动",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.refreshServerIpInterval > 0) cfg.refreshServerIpInterval.toString() else "",
                onValueChange = {
                    onUpdateCfg(
                        cfg.copy(
                            refreshServerIpInterval = it.filter(Char::isDigit).toIntOrNull() ?: 0,
                        ),
                    )
                },
                label = "DDNS 刷新间隔（秒）",
                placeholder = "如 60（动态域名）",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        BufferedDelimitedListField(
            items = cfg.allowedIps,
            delimiter = ", ",
            splitDelimiters = arrayOf(",", "\n", "\r"),
            onItemsChange = { onUpdateCfg(cfg.copy(allowedIps = it)) },
            label = "AllowedIPs（单对端模式，逗号或换行分隔）",
            placeholder = "留空默认 0.0.0.0/0；如 10.0.0.0/24, 192.168.50.0/24",
            singleLine = false,
            minLines = 2,
            maxLines = 4,
        )
        BufferedReservedField(
            reserved = cfg.reserved,
            onReservedChange = { onUpdateCfg(cfg.copy(reserved = it)) },
            label = "Reserved 字段（3 个字节整数，逗号分隔，可选）",
        )

        IpStackModeSelector(
            mode = cfg.ipStackMode,
            onSelect = { onUpdateCfg(cfg.copy(ipStackMode = it)) },
        )
        ChipOptionSelector(
            label = "拥塞控制（congestion-controller）",
            selectedValue = cfg.congestionController,
            options = CONGESTION_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(congestionController = it)) },
        )

        CompactSwitchRow(
            title = "强制远程 DNS 解析（remote-dns-resolve）",
            subtitle = "通过 WireGuard 隧道内部解析目标域名（配置内网 DNS 时自动开启）",
            checked = cfg.remoteDnsResolve,
            onCheckedChange = { onUpdateCfg(cfg.copy(remoteDnsResolve = it)) },
        )
        CompactSwitchRow(
            title = "启用 UDP 转发",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )

        MihomoHairlineDivider()

        // 多对端 Peers 列表编辑器
        WireGuardPeersEditor(
            peers = cfg.peers,
            peerPsks = secrets.wireguardPeerPreSharedKeys,
            onUpdatePeers = { nextPeers, nextPeerPsks ->
                onUpdateCfg(cfg.copy(peers = nextPeers))
                if (nextPeerPsks != secrets.wireguardPeerPreSharedKeys) {
                    onUpdateSecrets(secrets.copy(wireguardPeerPreSharedKeys = nextPeerPsks))
                }
            },
        )

        MihomoHairlineDivider()

        // AmneziaWG 混淆扩展
        CompactSwitchRow(
            title = "启用 AmneziaWG 混淆扩展",
            subtitle = "配置 Jc / Jmin / Jmax / S1-S4 / H1-H4 / v1.5 & v3 抗识别参数",
            checked = awgExpanded,
            onCheckedChange = { enable ->
                onToggleAwg()
                if (enable && cfg.amneziaWg == null) {
                    onUpdateCfg(cfg.copy(amneziaWg = AmneziaWGConfig()))
                } else if (!enable) {
                    onUpdateCfg(cfg.copy(amneziaWg = null))
                }
            },
        )
        AnimatedVisibility(visible = awgExpanded) {
            val awg = cfg.amneziaWg ?: AmneziaWGConfig()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = if (awg.jc > 0) awg.jc.toString() else "",
                        onValueChange = {
                            onUpdateCfg(cfg.copy(amneziaWg = awg.copy(jc = it.filter(Char::isDigit).toIntOrNull() ?: 0)))
                        },
                        label = "Jc",
                        placeholder = "4",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    MihomoTextField(
                        value = if (awg.jmin > 0) awg.jmin.toString() else "",
                        onValueChange = {
                            onUpdateCfg(cfg.copy(amneziaWg = awg.copy(jmin = it.filter(Char::isDigit).toIntOrNull() ?: 0)))
                        },
                        label = "Jmin",
                        placeholder = "40",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    MihomoTextField(
                        value = if (awg.jmax > 0) awg.jmax.toString() else "",
                        onValueChange = {
                            onUpdateCfg(cfg.copy(amneziaWg = awg.copy(jmax = it.filter(Char::isDigit).toIntOrNull() ?: 0)))
                        },
                        label = "Jmax",
                        placeholder = "70",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = if (awg.s1 > 0) awg.s1.toString() else "",
                        onValueChange = {
                            onUpdateCfg(cfg.copy(amneziaWg = awg.copy(s1 = it.filter(Char::isDigit).toIntOrNull() ?: 0)))
                        },
                        label = "S1",
                        placeholder = "0",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    MihomoTextField(
                        value = if (awg.s2 > 0) awg.s2.toString() else "",
                        onValueChange = {
                            onUpdateCfg(cfg.copy(amneziaWg = awg.copy(s2 = it.filter(Char::isDigit).toIntOrNull() ?: 0)))
                        },
                        label = "S2",
                        placeholder = "0",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = awg.h1,
                        onValueChange = { onUpdateCfg(cfg.copy(amneziaWg = awg.copy(h1 = it.trim()))) },
                        label = "H1",
                        placeholder = "1",
                        monospace = true,
                        modifier = Modifier.weight(1f),
                    )
                    MihomoTextField(
                        value = awg.h2,
                        onValueChange = { onUpdateCfg(cfg.copy(amneziaWg = awg.copy(h2 = it.trim()))) },
                        label = "H2",
                        placeholder = "2",
                        monospace = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = awg.h3,
                        onValueChange = { onUpdateCfg(cfg.copy(amneziaWg = awg.copy(h3 = it.trim()))) },
                        label = "H3",
                        placeholder = "3",
                        monospace = true,
                        modifier = Modifier.weight(1f),
                    )
                    MihomoTextField(
                        value = awg.h4,
                        onValueChange = { onUpdateCfg(cfg.copy(amneziaWg = awg.copy(h4 = it.trim()))) },
                        label = "H4",
                        placeholder = "4",
                        monospace = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                MihomoTextField(
                    value = awg.i1,
                    onValueChange = { onUpdateCfg(cfg.copy(amneziaWg = awg.copy(i1 = it.trim()))) },
                    label = "I1（AWG 1.5 CPS 报文，可选）",
                    placeholder = "如 <b 0xc700000001><r 16>",
                    monospace = true,
                )

                // AmneziaWG v1.5 / v3 扩展子折叠区
                SubCollapsibleToggle(
                    title = "AmneziaWG v1.5 / v3 扩展参数",
                    subtitle = "version、S3-S4、I2-I5、J1-J3、Itime 与头保护密钥",
                    expanded = awgV3Expanded,
                    onToggle = { awgV3Expanded = !awgV3Expanded },
                )
                AnimatedVisibility(visible = awgV3Expanded) {
                    AmneziaWgV3Fields(
                        awg = awg,
                        onUpdateAwg = { onUpdateCfg(cfg.copy(amneziaWg = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WireGuardPeersEditor(
    peers: List<WireGuardPeerConfig>,
    peerPsks: Map<String, String>,
    onUpdatePeers: (List<WireGuardPeerConfig>, Map<String, String>) -> Unit,
) {
    val colors = MihomoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "多对端 Peers 列表",
                    color = colors.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (peers.isNotEmpty()) {
                    MihomoBadge(
                        text = "${peers.size} 个",
                        tone = SemanticTone.Accent,
                    )
                }
            }
            MihomoButton(
                text = "添加 Peer",
                onClick = {
                    val next = peers + WireGuardPeerConfig(port = 51820)
                    onUpdatePeers(next, peerPsks)
                },
                variant = MihomoButtonVariant.Secondary,
                leadingIcon = MihomoIcons.Plus,
                compact = true,
            )
        }
        Text(
            text = "配置多对端 Peers 后，出站将按各对端 AllowedIPs 自动路由；单对端场景留空即可使用上方基础端点。",
            color = colors.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )

        peers.forEachIndexed { index, peer ->
            val cardShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(colors.insetBg, cardShape)
                    .border(1.dp, colors.border, cardShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "对端 #${index + 1}",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    MihomoIconButton(
                        icon = MihomoIcons.Trash2,
                        contentDescription = "删除此对端",
                        onClick = {
                            val nextPeers = peers.toMutableList().apply { removeAt(index) }
                            val stillUsed = peer.publicKey.isNotBlank() &&
                                nextPeers.any { it.publicKey == peer.publicKey }
                            val nextPsks = if (peer.publicKey.isNotBlank() && !stillUsed) {
                                peerPsks - peer.publicKey
                            } else {
                                peerPsks
                            }
                            onUpdatePeers(nextPeers, nextPsks)
                        },
                        tone = SemanticTone.Rose,
                        size = 28.dp,
                        iconSize = 13.dp,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MihomoTextField(
                        value = peer.server,
                        onValueChange = { v ->
                            val next = peers.toMutableList().apply {
                                set(index, peer.copy(server = v.trim()))
                            }
                            onUpdatePeers(next, peerPsks)
                        },
                        label = "对端地址（必填）",
                        placeholder = "peer.example.com",
                        monospace = true,
                        modifier = Modifier.weight(2f),
                    )
                    MihomoTextField(
                        value = if (peer.port > 0) peer.port.toString() else "",
                        onValueChange = { v ->
                            val next = peers.toMutableList().apply {
                                set(index, peer.copy(port = v.filter(Char::isDigit).toIntOrNull() ?: 0))
                            }
                            onUpdatePeers(next, peerPsks)
                        },
                        label = "端口",
                        placeholder = "51820",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }

                MihomoTextField(
                    value = peer.publicKey,
                    onValueChange = { raw ->
                        val newKey = raw.trim()
                        val oldKey = peer.publicKey
                        val nextPeers = peers.toMutableList().apply {
                            set(index, peer.copy(publicKey = newKey))
                        }
                        val nextPsks = if (oldKey != newKey && oldKey.isNotBlank() && peerPsks.containsKey(oldKey)) {
                            val oldVal = peerPsks[oldKey].orEmpty()
                            val migrated = peerPsks.toMutableMap()
                            if (nextPeers.none { it.publicKey == oldKey }) {
                                migrated.remove(oldKey)
                            }
                            if (newKey.isNotBlank() && oldVal.isNotBlank()) {
                                migrated[newKey] = oldVal
                            }
                            migrated.toMap()
                        } else {
                            peerPsks
                        }
                        onUpdatePeers(nextPeers, nextPsks)
                    },
                    label = "对端公钥（public-key，必填）",
                    placeholder = "Base64 编码的对端公钥",
                    monospace = true,
                )

                val pskValue = if (peer.publicKey.isNotBlank()) {
                    peerPsks[peer.publicKey].orEmpty()
                } else {
                    ""
                }
                MihomoTextField(
                    value = pskValue,
                    onValueChange = { raw ->
                        if (peer.publicKey.isBlank()) return@MihomoTextField
                        val trimmed = raw.trim()
                        val nextPsks = if (trimmed.isEmpty()) {
                            peerPsks - peer.publicKey
                        } else {
                            peerPsks + (peer.publicKey to trimmed)
                        }
                        onUpdatePeers(peers, nextPsks)
                    },
                    label = "对端预共享密钥（pre-shared-key，可选）",
                    placeholder = if (peer.publicKey.isBlank()) "请先填写对端公钥" else "可选 PSK（留空保持已有密库值）",
                    isSecret = true,
                    monospace = true,
                    enabled = peer.publicKey.isNotBlank(),
                )

                BufferedDelimitedListField(
                    items = peer.allowedIps,
                    delimiter = ", ",
                    splitDelimiters = arrayOf(",", "\n", "\r"),
                    onItemsChange = { list ->
                        val next = peers.toMutableList().apply {
                            set(index, peer.copy(allowedIps = list))
                        }
                        onUpdatePeers(next, peerPsks)
                    },
                    label = "AllowedIPs（逗号或换行分隔）",
                    placeholder = "如 10.0.0.0/24, 172.16.0.0/16",
                    singleLine = true,
                )

                BufferedReservedField(
                    reserved = peer.reserved,
                    onReservedChange = { ints ->
                        val next = peers.toMutableList().apply {
                            set(index, peer.copy(reserved = ints))
                        }
                        onUpdatePeers(next, peerPsks)
                    },
                    label = "Reserved（3 个字节，可选）",
                )
            }
        }
    }
}

@Composable
private fun AmneziaWgV3Fields(
    awg: AmneziaWGConfig,
    onUpdateAwg: (AmneziaWGConfig) -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.insetBg, shape)
            .border(1.dp, colors.border, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IntChipOptionSelector(
            label = "协议版本（version）",
            selectedValue = awg.version,
            options = AWG_VERSION_OPTIONS,
            onSelect = { onUpdateAwg(awg.copy(version = it)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (awg.s3 > 0) awg.s3.toString() else "",
                onValueChange = { onUpdateAwg(awg.copy(s3 = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "S3",
                placeholder = "0",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (awg.s4 > 0) awg.s4.toString() else "",
                onValueChange = { onUpdateAwg(awg.copy(s4 = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "S4",
                placeholder = "0",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (awg.itime > 0L) awg.itime.toString() else "",
                onValueChange = { onUpdateAwg(awg.copy(itime = it.filter(Char::isDigit).toLongOrNull() ?: 0L)) },
                label = "Itime",
                placeholder = "0",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = awg.i2,
            onValueChange = { onUpdateAwg(awg.copy(i2 = it.trim())) },
            label = "I2（CPS 报文，可选）",
            placeholder = "留空不启用",
            monospace = true,
        )
        MihomoTextField(
            value = awg.i3,
            onValueChange = { onUpdateAwg(awg.copy(i3 = it.trim())) },
            label = "I3（CPS 报文，可选）",
            placeholder = "留空不启用",
            monospace = true,
        )
        MihomoTextField(
            value = awg.i4,
            onValueChange = { onUpdateAwg(awg.copy(i4 = it.trim())) },
            label = "I4（CPS 报文，可选）",
            placeholder = "留空不启用",
            monospace = true,
        )
        MihomoTextField(
            value = awg.i5,
            onValueChange = { onUpdateAwg(awg.copy(i5 = it.trim())) },
            label = "I5（CPS 报文，可选）",
            placeholder = "留空不启用",
            monospace = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = awg.j1,
                onValueChange = { onUpdateAwg(awg.copy(j1 = it.trim())) },
                label = "J1",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = awg.j2,
                onValueChange = { onUpdateAwg(awg.copy(j2 = it.trim())) },
                label = "J2",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = awg.j3,
                onValueChange = { onUpdateAwg(awg.copy(j3 = it.trim())) },
                label = "J3",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = awg.headerProtectionKey,
            onValueChange = { onUpdateAwg(awg.copy(headerProtectionKey = it.trim())) },
            label = "头保护密钥（header-protection-key，AWG v3）",
            placeholder = "可选",
            monospace = true,
        )
        MihomoTextField(
            value = awg.contentPaddingAddition,
            onValueChange = { onUpdateAwg(awg.copy(contentPaddingAddition = it.trim())) },
            label = "填充增量（content-padding-addition）",
            placeholder = "可选",
            monospace = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = awg.rekeyAfterTime,
                onValueChange = { onUpdateAwg(awg.copy(rekeyAfterTime = it.trim())) },
                label = "rekey-after-time",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = awg.rekeyTimeout,
                onValueChange = { onUpdateAwg(awg.copy(rekeyTimeout = it.trim())) },
                label = "rekey-timeout",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = awg.rejectAfterTime,
                onValueChange = { onUpdateAwg(awg.copy(rejectAfterTime = it.trim())) },
                label = "reject-after-time",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = awg.keepaliveTimeout,
                onValueChange = { onUpdateAwg(awg.copy(keepaliveTimeout = it.trim())) },
                label = "keepalive-timeout",
                placeholder = "可选",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = awg.maxHandshakeAttempts,
            onValueChange = { onUpdateAwg(awg.copy(maxHandshakeAttempts = it.trim())) },
            label = "最大握手重试（max-handshake-attempts）",
            placeholder = "可选",
            monospace = true,
        )
        CompactSwitchRow(
            title = "随机尾部填充（random-trailers）",
            checked = awg.randomTrailers,
            onCheckedChange = { onUpdateAwg(awg.copy(randomTrailers = it)) },
        )
        CompactSwitchRow(
            title = "禁用 Cookie 校验（disable-cookies）",
            checked = awg.disableCookies,
            onCheckedChange = { onUpdateAwg(awg.copy(disableCookies = it)) },
        )
    }
}

// =============================================================================
// EasyTier 高级参数区
// =============================================================================

@Composable
internal fun EasyTierAdvancedFields(
    cfg: EasyTierVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    onUpdateCfg: (EasyTierVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.instanceName,
                onValueChange = { onUpdateCfg(cfg.copy(instanceName = it.trim())) },
                label = "实例名",
                placeholder = "instance-name",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.tldDnsZone,
                onValueChange = { onUpdateCfg(cfg.copy(tldDnsZone = it.trim())) },
                label = "DNS 域名后缀",
                placeholder = "et.net",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.encryptionAlgorithm,
                onValueChange = { onUpdateCfg(cfg.copy(encryptionAlgorithm = it.trim())) },
                label = "加密算法",
                placeholder = "aes-gcm / chacha20",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.mtu > 0) cfg.mtu.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(mtu = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "MTU（可选）",
                placeholder = "留空默认",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        BufferedDelimitedListField(
            items = cfg.proxyNetworks,
            delimiter = "\n",
            splitDelimiters = arrayOf("\n", "\r", ","),
            onItemsChange = { onUpdateCfg(cfg.copy(proxyNetworks = it)) },
            label = "子网转发网段（proxy-networks，每行一个）",
            placeholder = "如 192.168.1.0/24",
            singleLine = false,
            minLines = 2,
            maxLines = 4,
        )
        BufferedDelimitedListField(
            items = cfg.exitNodes,
            delimiter = "\n",
            splitDelimiters = arrayOf("\n", "\r", ","),
            onItemsChange = { onUpdateCfg(cfg.copy(exitNodes = it)) },
            label = "出口节点列表（exit-nodes，每行一个）",
            placeholder = "填写充当出口的虚拟 IP，如 10.144.0.1",
            singleLine = false,
            minLines = 2,
            maxLines = 4,
        )

        MihomoHairlineDivider()
        SubSectionLabel(title = "监听与网络拓扑")

        CompactSwitchRow(
            title = "禁用本地监听（no-listener）",
            subtitle = "移动端客户端建议开启，不对外开放监听端口",
            checked = cfg.noListener ?: true,
            onCheckedChange = { onUpdateCfg(cfg.copy(noListener = it)) },
        )
        AnimatedVisibility(visible = !(cfg.noListener ?: true)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BufferedDelimitedListField(
                    items = cfg.listeners,
                    delimiter = "\n",
                    splitDelimiters = arrayOf("\n", "\r", ","),
                    onItemsChange = { onUpdateCfg(cfg.copy(listeners = it)) },
                    label = "本地监听地址（listeners，每行一个）",
                    placeholder = "如 tcp://0.0.0.0:11010\nudp://0.0.0.0:11010",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                BufferedDelimitedListField(
                    items = cfg.mappedListeners,
                    delimiter = "\n",
                    splitDelimiters = arrayOf("\n", "\r", ","),
                    onItemsChange = { onUpdateCfg(cfg.copy(mappedListeners = it)) },
                    label = "映射公网地址（mapped-listeners，每行一个）",
                    placeholder = "如 tcp://1.2.3.4:11010",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
            }
        }

        MihomoHairlineDivider()
        SubSectionLabel(title = "传输优化与安全开关")

        CompactSwitchRow(
            title = "接收组网内置 DNS（accept-dns）",
            checked = cfg.acceptDns ?: true,
            onCheckedChange = { onUpdateCfg(cfg.copy(acceptDns = it)) },
        )
        CompactSwitchRow(
            title = "作为出口节点（enable-exit-node）",
            checked = cfg.enableExitNode ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(enableExitNode = it)) },
        )
        CompactSwitchRow(
            title = "私有模式（private-mode）",
            subtitle = "仅允许相同网络密钥的对端中继，拒绝公共网络转发",
            checked = cfg.privateMode ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(privateMode = it)) },
        )
        CompactSwitchRow(
            title = "低延迟优先（latency-first）",
            checked = cfg.latencyFirst ?: true,
            onCheckedChange = { onUpdateCfg(cfg.copy(latencyFirst = it)) },
        )
        CompactSwitchRow(
            title = "启用传输加密（enable-encryption）",
            checked = cfg.enableEncryption ?: true,
            onCheckedChange = { onUpdateCfg(cfg.copy(enableEncryption = it)) },
        )
        CompactSwitchRow(
            title = "禁用 P2P 直连（disable-p2p，仅中继）",
            checked = cfg.disableP2p ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(disableP2p = it)) },
        )
        CompactSwitchRow(
            title = "启用 KCP 代理（enable-kcp-proxy）",
            checked = cfg.enableKcpProxy ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(enableKcpProxy = it)) },
        )
        CompactSwitchRow(
            title = "禁用 KCP 入站（disable-kcp-input）",
            checked = cfg.disableKcpInput ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(disableKcpInput = it)) },
        )
        CompactSwitchRow(
            title = "启用 QUIC 代理（enable-quic-proxy）",
            checked = cfg.enableQuicProxy ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(enableQuicProxy = it)) },
        )
        CompactSwitchRow(
            title = "禁用 QUIC 入站（disable-quic-input）",
            checked = cfg.disableQuicInput ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(disableQuicInput = it)) },
        )
        CompactSwitchRow(
            title = "安全模式（secure-mode）",
            checked = cfg.secureMode ?: false,
            onCheckedChange = { onUpdateCfg(cfg.copy(secureMode = it)) },
        )
        CompactSwitchRow(
            title = "启用 UDP 转发（udp）",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )

        MihomoHairlineDivider()
        SubSectionLabel(title = "固定节点密钥对（可选）")

        MihomoTextField(
            value = cfg.localPublicKey,
            onValueChange = { onUpdateCfg(cfg.copy(localPublicKey = it.trim())) },
            label = "本地节点公钥（local-public-key，需配合私钥）",
            placeholder = "留空自动生成",
            monospace = true,
        )
        VpnSecretField(
            label = "本地节点私钥（local-private-key，可选）",
            value = secrets.easytierLocalPrivateKey,
            onValueChange = { onUpdateSecrets(secrets.copy(easytierLocalPrivateKey = it)) },
            hasSaved = mask.hasEasytierLocalPrivateKey,
            cleared = secrets.clearEasytierLocalPrivateKey,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearEasytierLocalPrivateKey = cleared,
                        easytierLocalPrivateKey = if (cleared) "" else secrets.easytierLocalPrivateKey,
                    ),
                )
            },
            placeholder = "留空自动生成",
        )
    }
}

// =============================================================================
// ZeroTier 高级参数区
// =============================================================================

@Composable
internal fun ZeroTierAdvancedFields(
    cfg: ZeroTierVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    onUpdateCfg: (ZeroTierVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VpnSecretField(
            label = "固定 Identity 密钥（identity-secret，可选）",
            value = secrets.zerotierIdentitySecret,
            onValueChange = { onUpdateSecrets(secrets.copy(zerotierIdentitySecret = it)) },
            hasSaved = mask.hasZerotierIdentitySecret,
            cleared = secrets.clearZerotierIdentitySecret,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearZerotierIdentitySecret = cleared,
                        zerotierIdentitySecret = if (cleared) "" else secrets.zerotierIdentitySecret,
                    ),
                )
            },
            placeholder = "留空由状态目录自动持久生成",
        )
        BufferedOrbitField(
            orbits = cfg.orbit,
            onOrbitsChange = { onUpdateCfg(cfg.copy(orbit = it)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.mtu > 0) cfg.mtu.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(mtu = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "虚拟 MTU",
                placeholder = "2800",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.physicalMtu > 0) cfg.physicalMtu.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(physicalMtu = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "物理 MTU",
                placeholder = "physical-mtu",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.primaryPort > 0) cfg.primaryPort.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(primaryPort = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "主端口",
                placeholder = "9993",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.secondaryPort > 0) cfg.secondaryPort.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(secondaryPort = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "副端口",
                placeholder = "留空随机",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        ChipOptionSelector(
            label = "TCP 回退模式（tcp-fallback-mode）",
            selectedValue = cfg.tcpFallbackMode,
            options = ZEROTIER_TCP_FALLBACK_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(tcpFallbackMode = it)) },
        )
        MihomoTextField(
            value = cfg.tcpFallbackRelay,
            onValueChange = { onUpdateCfg(cfg.copy(tcpFallbackRelay = it.trim())) },
            label = "TCP 回退中继（tcp-fallback-relay，可选）",
            placeholder = "如 relay.example.com:443",
            monospace = true,
        )

        IpStackModeSelector(
            mode = cfg.ipStackMode,
            onSelect = { onUpdateCfg(cfg.copy(ipStackMode = it)) },
        )
        ChipOptionSelector(
            label = "拥塞控制（congestion-controller）",
            selectedValue = cfg.congestionController,
            options = CONGESTION_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(congestionController = it)) },
        )

        CompactSwitchRow(
            title = "低带宽模式（low-bandwidth）",
            checked = cfg.lowBandwidth,
            onCheckedChange = { onUpdateCfg(cfg.copy(lowBandwidth = it)) },
        )
        CompactSwitchRow(
            title = "加密握手（encrypted-hello）",
            checked = cfg.encryptedHello,
            onCheckedChange = { onUpdateCfg(cfg.copy(encryptedHello = it)) },
        )
        CompactSwitchRow(
            title = "强制远程 DNS 解析（remote-dns-resolve）",
            checked = cfg.remoteDnsResolve,
            onCheckedChange = { onUpdateCfg(cfg.copy(remoteDnsResolve = it)) },
        )
        CompactSwitchRow(
            title = "启用 UDP 转发",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )

        MihomoHairlineDivider()
        SubSectionLabel(title = "远程诊断跟踪（可选）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.remoteTraceTarget,
                onValueChange = { onUpdateCfg(cfg.copy(remoteTraceTarget = it.trim())) },
                label = "Trace 目标节点 ID",
                placeholder = "10 位节点 ID",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.remoteTraceLevel > 0L) cfg.remoteTraceLevel.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(remoteTraceLevel = it.filter(Char::isDigit).toLongOrNull() ?: 0L))
                },
                label = "Trace 级别",
                placeholder = "0",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// =============================================================================
// MASQUE 高级参数区
// =============================================================================

@Composable
internal fun MasqueAdvancedFields(
    cfg: MasqueVPNConfig,
    onUpdateCfg: (MasqueVPNConfig) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MihomoSegmentedControl(
            options = listOf(
                SegmentOption("", "默认 H3"),
                SegmentOption("h2", "HTTP/2"),
                SegmentOption("h3-l4proxy", "H3 L4Proxy"),
            ),
            selectedValue = cfg.network,
            onSelect = { onUpdateCfg(cfg.copy(network = it)) },
            equalWidth = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
        MihomoTextField(
            value = cfg.uri,
            onValueChange = { onUpdateCfg(cfg.copy(uri = it.trim())) },
            label = "自定义 URI 路径（可选）",
            placeholder = "https://.../well-known/masque/ip/*/*/",
            monospace = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.mtu > 0) cfg.mtu.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(mtu = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "MTU",
                placeholder = "1280",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.cwnd > 0) cfg.cwnd.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(cwnd = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "CWND",
                placeholder = "默认",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = if (cfg.handshakeTimeout > 0) cfg.handshakeTimeout.toString() else "",
            onValueChange = {
                onUpdateCfg(cfg.copy(handshakeTimeout = it.filter(Char::isDigit).toIntOrNull() ?: 0))
            },
            label = "握手超时（handshake-timeout，秒）",
            placeholder = "10",
            monospace = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        ChipOptionSelector(
            label = "拥塞控制（congestion-controller）",
            selectedValue = cfg.congestionController,
            options = QUIC_CONGESTION_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(congestionController = it)) },
        )
        ChipOptionSelector(
            label = "BBR 策略配置（bbr-profile）",
            selectedValue = cfg.bbrProfile,
            options = BBR_PROFILE_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(bbrProfile = it)) },
        )
        IpStackModeSelector(
            mode = cfg.ipStackMode,
            onSelect = { onUpdateCfg(cfg.copy(ipStackMode = it)) },
        )
        CompactSwitchRow(
            title = "强制远程 DNS 解析（remote-dns-resolve）",
            checked = cfg.remoteDnsResolve,
            onCheckedChange = { onUpdateCfg(cfg.copy(remoteDnsResolve = it)) },
        )
        CompactSwitchRow(
            title = "跳过服务端证书校验（skip-cert-verify）",
            checked = cfg.skipCertVerify,
            onCheckedChange = { onUpdateCfg(cfg.copy(skipCertVerify = it)) },
        )
        CompactSwitchRow(
            title = "启用 UDP 转发",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )
    }
}

// =============================================================================
// TrustTunnel 高级参数区
// =============================================================================

@Composable
internal fun TrustTunnelAdvancedFields(
    cfg: TrustTunnelVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    onUpdateCfg: (TrustTunnelVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BufferedDelimitedListField(
            items = cfg.alpn,
            delimiter = ",",
            splitDelimiters = arrayOf(",", "\n", "\r"),
            onItemsChange = { onUpdateCfg(cfg.copy(alpn = it)) },
            label = "ALPN（逗号分隔，可选）",
            placeholder = "h2,http/1.1",
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.clientFingerprint,
                onValueChange = { onUpdateCfg(cfg.copy(clientFingerprint = it.trim())) },
                label = "TLS 指纹",
                placeholder = "chrome",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.nameCertVerify,
                onValueChange = { onUpdateCfg(cfg.copy(nameCertVerify = it.trim())) },
                label = "证书域名校验",
                placeholder = "name-cert-verify",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = cfg.fingerprint,
            onValueChange = { onUpdateCfg(cfg.copy(fingerprint = it.trim())) },
            label = "服务端证书指纹（fingerprint，可选）",
            placeholder = "SHA256 证书指纹",
            monospace = true,
        )

        MihomoHairlineDivider()
        SubSectionLabel(title = "拥塞控制与连接池调优")

        ChipOptionSelector(
            label = "QUIC 拥塞控制（congestion-controller）",
            selectedValue = cfg.congestionController,
            options = QUIC_CONGESTION_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(congestionController = it)) },
        )
        ChipOptionSelector(
            label = "BBR 策略配置（bbr-profile）",
            selectedValue = cfg.bbrProfile,
            options = BBR_PROFILE_OPTIONS,
            onSelect = { onUpdateCfg(cfg.copy(bbrProfile = it)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.cwnd > 0) cfg.cwnd.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(cwnd = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "CWND",
                placeholder = "默认",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.maxConnections > 0) cfg.maxConnections.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(maxConnections = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "最大连接数",
                placeholder = "默认",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = if (cfg.minStreams > 0) cfg.minStreams.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(minStreams = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "最小并发流",
                placeholder = "min-streams",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = if (cfg.maxStreams > 0) cfg.maxStreams.toString() else "",
                onValueChange = {
                    onUpdateCfg(cfg.copy(maxStreams = it.filter(Char::isDigit).toIntOrNull() ?: 0))
                },
                label = "最大并发流",
                placeholder = "max-streams",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        CompactSwitchRow(
            title = "连接健康检查（health-check）",
            checked = cfg.healthCheck,
            onCheckedChange = { onUpdateCfg(cfg.copy(healthCheck = it)) },
        )
        CompactSwitchRow(
            title = "跳过服务端证书校验（skip-cert-verify）",
            checked = cfg.skipCertVerify,
            onCheckedChange = { onUpdateCfg(cfg.copy(skipCertVerify = it)) },
        )
        CompactSwitchRow(
            title = "启用 UDP 转发",
            checked = cfg.udp,
            onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
        )

        MihomoHairlineDivider()
        SubSectionLabel(title = "客户端 mTLS 证书（可选）")

        VpnSecretField(
            label = "客户端证书 PEM（可选）",
            value = secrets.trusttunnelCertificate,
            onValueChange = { onUpdateSecrets(secrets.copy(trusttunnelCertificate = it)) },
            hasSaved = mask.hasTrusttunnelCertificate,
            cleared = secrets.clearTrusttunnelCertificate,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearTrusttunnelCertificate = cleared,
                        trusttunnelCertificate = if (cleared) "" else secrets.trusttunnelCertificate,
                    ),
                )
            },
            placeholder = "-----BEGIN CERTIFICATE-----",
            singleLine = false,
        )
        VpnSecretField(
            label = "客户端私钥 PEM（可选）",
            value = secrets.trusttunnelPrivateKey,
            onValueChange = { onUpdateSecrets(secrets.copy(trusttunnelPrivateKey = it)) },
            hasSaved = mask.hasTrusttunnelPrivateKey,
            cleared = secrets.clearTrusttunnelPrivateKey,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearTrusttunnelPrivateKey = cleared,
                        trusttunnelPrivateKey = if (cleared) "" else secrets.trusttunnelPrivateKey,
                    ),
                )
            },
            placeholder = "-----BEGIN PRIVATE KEY-----",
            singleLine = false,
        )
    }
}

// =============================================================================
// 高级区私有辅助控件（严格零表情符号，防输入草稿闪烁）
// =============================================================================

@Composable
private fun SubSectionLabel(title: String) {
    val colors = MihomoTheme.colors
    Text(
        text = title,
        color = colors.textSecondary,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SubCollapsibleToggle(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.insetBg, shape)
            .border(1.dp, colors.border, shape)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!expanded && subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = if (expanded) MihomoIcons.ChevronDown else MihomoIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun IpStackModeSelector(
    mode: String,
    onSelect: (String) -> Unit,
) {
    val colors = MihomoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = "IP 协议栈模式（ip-stack）",
            color = colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        MihomoSegmentedControl(
            options = IP_STACK_OPTIONS,
            selectedValue = mode.lowercase().trim(),
            onSelect = onSelect,
            equalWidth = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipOptionSelector(
    label: String,
    selectedValue: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    val colors = MihomoTheme.colors
    val normalized = selectedValue.lowercase().trim()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            color = colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (value, displayLabel) ->
                PresetChip(
                    text = displayLabel,
                    active = normalized == value,
                    onClick = { onSelect(value) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntChipOptionSelector(
    label: String,
    selectedValue: Int,
    options: List<Pair<Int, String>>,
    onSelect: (Int) -> Unit,
) {
    val colors = MihomoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            color = colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (value, displayLabel) ->
                PresetChip(
                    text = displayLabel,
                    active = selectedValue == value,
                    onClick = { onSelect(value) },
                )
            }
        }
    }
}

@Composable
private fun BufferedDelimitedListField(
    items: List<String>,
    delimiter: String,
    splitDelimiters: Array<String>,
    onItemsChange: (List<String>) -> Unit,
    label: String,
    placeholder: String,
    singleLine: Boolean,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 5,
) {
    fun parse(raw: String): List<String> = raw.split(*splitDelimiters)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    var draft by remember { mutableStateOf(items.joinToString(delimiter)) }
    LaunchedEffect(items) {
        if (parse(draft) != items) {
            draft = items.joinToString(delimiter)
        }
    }
    MihomoTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            onItemsChange(parse(raw))
        },
        label = label,
        placeholder = placeholder,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        monospace = true,
    )
}

@Composable
private fun BufferedReservedField(
    reserved: List<Int>,
    onReservedChange: (List<Int>) -> Unit,
    label: String,
) {
    fun parse(raw: String): List<Int> = raw.split(",", " ")
        .mapNotNull { it.trim().toIntOrNull() }

    var draft by remember { mutableStateOf(reserved.joinToString(",")) }
    LaunchedEffect(reserved) {
        if (parse(draft) != reserved) {
            draft = reserved.joinToString(",")
        }
    }
    val parsed = parse(draft)
    val invalid = draft.isNotBlank() && (parsed.size != 3 || parsed.any { it !in 0..255 })

    MihomoTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            onReservedChange(parse(raw))
        },
        label = label,
        placeholder = "如 0,0,0",
        isError = invalid,
        supportingText = if (invalid) "Reserved 需为 3 个 0-255 之间的整数，以逗号分隔" else null,
        monospace = true,
    )
}

@Composable
private fun BufferedPeerInfoField(
    peerInfo: Map<String, String>,
    onPeerInfoChange: (Map<String, String>) -> Unit,
) {
    fun format(map: Map<String, String>): String = map.entries
        .sortedBy { it.key }
        .joinToString("\n") { "${it.key}=${it.value}" }

    fun parse(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val k = trimmed.substring(0, idx).trim()
                val v = trimmed.substring(idx + 1).trim()
                if (k.isNotEmpty()) {
                    result[k] = v
                }
            }
        }
        return result
    }

    var draft by remember { mutableStateOf(format(peerInfo)) }
    LaunchedEffect(peerInfo) {
        if (parse(draft) != peerInfo) {
            draft = format(peerInfo)
        }
    }

    MihomoTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            onPeerInfoChange(parse(raw))
        },
        label = "PeerInfo 键值对（每行 key=value，可选）",
        placeholder = "例如 IV_GUI_VER=MihomoTurbo\nIV_SSO=openurl",
        singleLine = false,
        minLines = 2,
        maxLines = 5,
        monospace = true,
    )
}

@Composable
private fun BufferedOrbitField(
    orbits: List<ZeroTierOrbitConfig>,
    onOrbitsChange: (List<ZeroTierOrbitConfig>) -> Unit,
) {
    fun format(list: List<ZeroTierOrbitConfig>): String =
        list.joinToString("\n") { "${it.world},${it.seed}" }

    fun parse(raw: String): List<ZeroTierOrbitConfig> = raw.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val parts = line.split(",", " ").filter { it.isNotBlank() }
            if (parts.size >= 2) ZeroTierOrbitConfig(parts[0], parts[1]) else null
        }

    var draft by remember { mutableStateOf(format(orbits)) }
    LaunchedEffect(orbits) {
        if (parse(draft) != orbits) {
            draft = format(orbits)
        }
    }

    MihomoTextField(
        value = draft,
        onValueChange = { raw ->
            draft = raw
            onOrbitsChange(parse(raw))
        },
        label = "Moon Orbit 节点（每行：world,seed）",
        placeholder = "例如 000000dead,deadbeef01",
        singleLine = false,
        minLines = 2,
        maxLines = 4,
        monospace = true,
    )
}
