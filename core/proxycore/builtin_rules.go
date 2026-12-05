package proxycore

import (
	"strings"

	"mihomoturbo-phone/core/model"
)

// strategyGroupFlags tracks which built-in manual select groups survived sanitization
// so rule compilation targets only valid, existing proxy groups.
type strategyGroupFlags struct {
	HasAI             bool
	HasStreaming      bool
	HasDevGoogle      bool
	HasSocial         bool
	HasAppleMicrosoft bool
	HasDomestic       bool
	HasFallback       bool
}

// Curated offline-safe domain suffix sets (zero external network / geosite.dat dependency).
// Ordered by specificity when assembled into Mihomo rules:
// AI -> Streaming -> Social -> Dev & Google -> Apple & Microsoft -> Other Overseas -> Domestic -> GEOIP,CN -> MATCH.

var builtinAIDomains = []string{
	// OpenAI / ChatGPT / Sora
	"openai.com",
	"chatgpt.com",
	"oaistatic.com",
	"oaiusercontent.com",
	"sora.com",
	// Anthropic / Claude
	"anthropic.com",
	"claude.ai",
	"claude.com",
	"claudeusercontent.com",
	// Google AI (must precede general google.com / googleapis.com)
	"gemini.google.com",
	"generativelanguage.googleapis.com",
	"aistudio.google.com",
	"makersuite.google.com",
	"deepmind.com",
	"deepmind.google",
	"notebooklm.google.com",
	"labs.google",
	// Microsoft & GitHub AI (must precede microsoft.com / github.com)
	"copilot.microsoft.com",
	"copilot.github.com",
	"githubcopilot.com",
	// xAI / Perplexity / Coding & General AI platforms
	"perplexity.ai",
	"x.ai",
	"grok.com",
	"cursor.sh",
	"cursor.com",
	"windsurf.com",
	"codeium.com",
	"poe.com",
	"huggingface.co",
	"hf.co",
	"midjourney.com",
	"mistral.ai",
	"groq.com",
	"together.ai",
	"openrouter.ai",
	"replicate.com",
	"civitai.com",
	"cohere.com",
}

var builtinStreamingDomains = []string{
	// Netflix
	"netflix.com",
	"netflix.net",
	"nflxvideo.net",
	"nflxso.net",
	"nflximg.net",
	"nflximg.com",
	"nflxext.com",
	// Disney+
	"disneyplus.com",
	"disney-plus.net",
	"bamgrid.com",
	"dssott.com",
	"disneystreaming.com",
	// YouTube (must precede general google.com)
	"youtube.com",
	"googlevideo.com",
	"ytimg.com",
	"youtu.be",
	"ggpht.com",
	"youtubei.googleapis.com",
	// TikTok
	"tiktok.com",
	"tiktokv.com",
	"tiktokcdn.com",
	"tiktokcdn-us.com",
	"musical.ly",
	// Spotify
	"spotify.com",
	"scdn.co",
	"spotifycdn.com",
	"spoti.fi",
	// Other international streaming & overseas Bilibili API
	"max.com",
	"hbomax.com",
	"hbo.com",
	"hulu.com",
	"primevideo.com",
	"twitch.tv",
	"ttvnw.net",
	"jtvnw.net",
	"crunchyroll.com",
	"dazn.com",
	"viu.com",
	"bahamut.com.tw",
	"gamer.com.tw",
	"abema.tv",
	"niconico.jp",
	"nicovideo.jp",
	"api.global.bilibili.com",
}

var builtinSocialDomains = []string{
	// Telegram
	"telegram.org",
	"t.me",
	"tdesktop.com",
	"telegra.ph",
	"telesco.pe",
	"telegram.me",
	"tx.me",
	// X / Twitter
	"x.com",
	"twitter.com",
	"twimg.com",
	"t.co",
	// Reddit
	"reddit.com",
	"redd.it",
	"redditmedia.com",
	"redditstatic.com",
	// Discord
	"discord.com",
	"discord.gg",
	"discordapp.com",
	"discordapp.net",
	"discord.media",
	// Meta (Instagram / Facebook / Threads / WhatsApp)
	"instagram.com",
	"cdninstagram.com",
	"facebook.com",
	"fbcdn.net",
	"fb.com",
	"messenger.com",
	"threads.net",
	"whatsapp.com",
	"whatsapp.net",
	// Other global social & messaging
	"line.me",
	"line-scdn.net",
	"signal.org",
	"pinterest.com",
	"pinimg.com",
	"snapchat.com",
	"bsky.app",
	"bsky.social",
	"mastodon.social",
	"quora.com",
	"medium.com",
	"substack.com",
	"tumblr.com",
	"linkedin.com",
}

// Telegram direct IP ranges (no-resolve so pure domain traffic never triggers DNS here).
var builtinSocialIPCIDRs = []string{
	"91.108.4.0/22",
	"91.108.8.0/22",
	"91.108.12.0/22",
	"91.108.16.0/22",
	"91.108.56.0/22",
	"149.154.160.0/20",
}

var builtinDevGoogleDomains = []string{
	// Google ecosystem
	"google.com",
	"google.com.hk",
	"google.co.jp",
	"google.co.uk",
	"google.de",
	"google.sg",
	"google.com.tw",
	"googleapis.com",
	"googleusercontent.com",
	"gstatic.com",
	"gvt1.com",
	"gvt2.com",
	"gmail.com",
	"googlemail.com",
	"android.com",
	"chromium.org",
	"firebaseio.com",
	"firebaseapp.com",
	"web.app",
	"appspot.com",
	"golang.org",
	"go.dev",
	"g.co",
	"goo.gl",
	"blogger.com",
	"blogspot.com",
	"recaptcha.net",
	"withgoogle.com",
	// GitHub & Git platforms
	"github.com",
	"githubusercontent.com",
	"githubassets.com",
	"github.io",
	"github.dev",
	"githubapp.com",
	"ghcr.io",
	"gitlab.com",
	"bitbucket.org",
	// Developer packages, docs & cloud
	"stackoverflow.com",
	"stackexchange.com",
	"sstatic.net",
	"docker.com",
	"docker.io",
	"k8s.io",
	"kubernetes.io",
	"pypi.org",
	"pythonhosted.org",
	"npmjs.org",
	"npmjs.com",
	"yarnpkg.com",
	"crates.io",
	"rust-lang.org",
	"brew.sh",
	"cloudflare.com",
	"cloudflare-dns.com",
	"workers.dev",
	"pages.dev",
	"vercel.com",
	"vercel.app",
	"netlify.com",
	"netlify.app",
	"digitalocean.com",
	"notion.so",
	"notion.site",
	"figma.com",
	"linear.app",
	"slack.com",
	"atlassian.com",
	"atlassian.net",
	"jetbrains.com",
	"mozilla.org",
	"v2ex.com",
}

var builtinAppleMicrosoftDomains = []string{
	// Apple / iCloud / App Store
	"apple.com",
	"icloud.com",
	"icloud-content.com",
	"mzstatic.com",
	"cdn-apple.com",
	"aaplimg.com",
	"me.com",
	"apple-cloudkit.com",
	"apple-dns.net",
	// Microsoft / Office / OneDrive / Xbox
	"microsoft.com",
	"live.com",
	"outlook.com",
	"office.com",
	"office365.com",
	"office.net",
	"onedrive.com",
	"sharepoint.com",
	"msftncsi.com",
	"msftconnecttest.com",
	"msn.com",
	"bing.com",
	"xbox.com",
	"xboxlive.com",
	"windowsupdate.com",
	"msedge.net",
	"azure.com",
	"skype.com",
}

var builtinOtherOverseasDomains = []string{
	// Knowledge, search & archives
	"wikipedia.org",
	"wikimedia.org",
	"wiktionary.org",
	"duckduckgo.com",
	"archive.org",
	"archive.is",
	"archive.ph",
	"goodreads.com",
	// Global news & publications
	"bbc.com",
	"bbc.co.uk",
	"nytimes.com",
	"reuters.com",
	"bloomberg.com",
	"economist.com",
	"wsj.com",
	"theguardian.com",
	"washingtonpost.com",
	"cnn.com",
	"apnews.com",
	"ft.com",
	"nhk.or.jp",
	"yahoo.com",
	"yahoo.co.jp",
	// Overseas tools, cloud storage, communities & commerce
	"dropbox.com",
	"dropboxusercontent.com",
	"mega.nz",
	"mega.io",
	"proton.me",
	"protonmail.com",
	"bitwarden.com",
	"1password.com",
	"pixiv.net",
	"pximg.net",
	"steamcommunity.com",
	"paypal.com",
	"stripe.com",
	"amazon.com",
	"amazon.co.jp",
	"ebay.com",
	"airbnb.com",
	"booking.com",
	"speedtest.net",
	"fast.com",
	"ipinfo.io",
	"ipapi.is",
	"ip-api.com",
	"ipwho.is",
	"ipleak.net",
	"scamalytics.com",
	"whois.com",
	"v2fly.org",
	"metacubex.one",
}

var builtinDomesticDomains = []string{
	// China country-code TLD
	"cn",
	// Search, portals & knowledge communities
	"baidu.com",
	"bdstatic.com",
	"bdimg.com",
	"bcebos.com",
	"baidupcs.com",
	"zhihu.com",
	"zhimg.com",
	"weibo.com",
	"weibocdn.com",
	"sina.com",
	"sinaimg.cn",
	"sohu.com",
	"sogou.com",
	"360.cn",
	"douban.com",
	"doubanio.com",
	"csdn.net",
	"cnblogs.com",
	"juejin.cn",
	"sspai.com",
	"hupu.com",
	"tieba.baidu.com",
	"jianshu.com",
	"oschina.net",
	"gitee.com",
	"163.com",
	"126.com",
	"126.net",
	"netease.com",
	"ntescdn.com",
	"ydstatic.com",
	// Tencent / WeChat / QQ
	"qq.com",
	"weixin.qq.com",
	"wechat.com",
	"tencent.com",
	"tencent-cloud.net",
	"qcloud.com",
	"myqcloud.com",
	"gtimg.com",
	"qpic.cn",
	"qlogo.cn",
	"weiyun.com",
	"wx.qq.com",
	// Alibaba / Taobao / Alipay / DingTalk / Amap
	"taobao.com",
	"tmall.com",
	"alicdn.com",
	"aliyun.com",
	"aliyuncs.com",
	"alidns.com",
	"alipay.com",
	"alipayobjects.com",
	"alibaba.com",
	"1688.com",
	"mmstat.com",
	"dingtalk.com",
	"amap.com",
	"autonavi.com",
	"ele.me",
	"goofish.com",
	"fliggy.com",
	"yuque.com",
	"cainiao.com",
	"youku.com",
	"ykimg.com",
	// ByteDance / Douyin / Toutiao / Feishu
	"douyin.com",
	"douyinpic.com",
	"douyinvod.com",
	"iesdouyin.com",
	"bytedance.com",
	"byteimg.com",
	"bytecdn.cn",
	"toutiao.com",
	"pstatp.com",
	"snssdk.com",
	"feishu.cn",
	"larkoffice.com",
	"ixigua.com",
	"fanqienovel.com",
	// E-commerce, local life & travel
	"jd.com",
	"360buyimg.com",
	"jdcloud.com",
	"pinduoduo.com",
	"yangkeduo.com",
	"pddpic.com",
	"meituan.com",
	"meituan.net",
	"dianping.com",
	"dpfile.com",
	"xiaohongshu.com",
	"xhscdn.com",
	"dewu.com",
	"poizon.com",
	"ctrip.com",
	"trip.com",
	"qunar.com",
	"didiglobal.com",
	"xiaojukeji.com",
	"sf-express.com",
	"zto.com",
	"yto.net.cn",
	"sto.cn",
	"suning.com",
	"vip.com",
	// Video, music, reading & gaming
	"bilibili.com",
	"hdslb.com",
	"bilivideo.com",
	"biliapi.com",
	"biliapi.net",
	"kuaishou.com",
	"kwimgs.com",
	"yximgs.com",
	"iqiyi.com",
	"qiyipic.com",
	"mgtv.com",
	"hitv.com",
	"ximalaya.com",
	"xmcdn.com",
	"kugou.com",
	"kuwo.cn",
	"huya.com",
	"douyu.com",
	"douyucdn.cn",
	"mihoyo.com",
	"hoyoverse.com",
	"qidian.com",
	"weread.qq.com",
	// Hardware, cloud, office & public DNS
	"huawei.com",
	"huaweicloud.com",
	"hicloud.com",
	"vmall.com",
	"honor.com",
	"xiaomi.com",
	"mi.com",
	"miui.com",
	"mi-img.com",
	"oppo.com",
	"heytapmobi.com",
	"vivo.com",
	"meizu.com",
	"oneplus.com",
	"lenovo.com",
	"wps.com",
	"kdocs.cn",
	"kingsoft.com",
	"shimo.im",
	"qiniu.com",
	"qiniucdn.com",
	"upyun.com",
	"volcengine.com",
	"doh.pub",
	"dns.pub",
	"alidns.com",
	// Major Chinese banks & payment
	"unionpay.com",
	"95516.com",
	"cmbchina.com",
	"icbc.com.cn",
	"ccb.com",
	"abchina.com",
	"boc.cn",
	"bankcomm.com",
	"pingan.com",
	"cib.com.cn",
	"spdb.com.cn",
	"citicbank.com",
	"psbc.com",
}

type ruleAccumulator struct {
	rules       []string
	seenDomain  map[string]struct{}
	seenExact   map[string]struct{}
}

func newRuleAccumulator(capHint int) *ruleAccumulator {
	return &ruleAccumulator{
		rules:      make([]string, 0, capHint),
		seenDomain: make(map[string]struct{}, capHint),
		seenExact:  make(map[string]struct{}, capHint),
	}
}

func (a *ruleAccumulator) addRaw(rule string) {
	r := strings.TrimSpace(rule)
	if r == "" {
		return
	}
	if _, dup := a.seenExact[r]; dup {
		return
	}
	a.seenExact[r] = struct{}{}
	a.rules = append(a.rules, r)
}

func (a *ruleAccumulator) addRawSlice(rules []string) {
	for _, r := range rules {
		a.addRaw(r)
	}
}

func (a *ruleAccumulator) addDomainSuffixes(domains []string, target string) {
	t := strings.TrimSpace(target)
	if t == "" {
		return
	}
	for _, raw := range domains {
		d := strings.ToLower(strings.TrimSpace(raw))
		if d == "" {
			continue
		}
		if _, claimed := a.seenDomain[d]; claimed {
			continue
		}
		a.seenDomain[d] = struct{}{}
		a.addRaw("DOMAIN-SUFFIX," + d + "," + t)
	}
}

func (a *ruleAccumulator) addIPCIDRsNoResolve(cidrs []string, target string) {
	t := strings.TrimSpace(target)
	if t == "" {
		return
	}
	for _, raw := range cidrs {
		c := strings.TrimSpace(raw)
		if c == "" {
			continue
		}
		a.addRaw("IP-CIDR," + c + "," + t + ",no-resolve")
	}
}

// buildStrategyRules compiles the offline-safe routing rules for a built-in manual strategy.
// Rule precedence is always:
//  1. Local / LAN bypass (when enabled)
//  2. Scenario & curated overseas domains (AI -> Streaming -> Social -> Dev/Google -> Apple/Microsoft -> Other Overseas)
//  3. Domestic CN domains + GEOIP,CN (resolving via domestic DNS when Country.mmdb is verified, for bypass-CN strategies)
//  4. Final fallback MATCH (proxy fallback for bypass-CN strategies, DIRECT for overseas_only blacklist)
func buildStrategyRules(
	strategy string,
	flags strategyGroupFlags,
	hasVerifiedGeoIP bool,
	bypassLan bool,
) []string {
	norm := model.NormalizeGroupStrategy(strategy)
	acc := newRuleAccumulator(384)
	acc.addRawSlice(offlineSafeLANRules(bypassLan))

	aiTarget := GroupNameMain
	if flags.HasAI {
		aiTarget = GroupNameAI
	}
	streamTarget := GroupNameMain
	if flags.HasStreaming {
		streamTarget = GroupNameStreaming
	}
	socialTarget := GroupNameMain
	if flags.HasSocial {
		socialTarget = GroupNameSocial
	}
	devGoogleTarget := GroupNameMain
	if flags.HasDevGoogle {
		devGoogleTarget = GroupNameDevGoogle
	}
	appleMsTarget := "DIRECT"
	if flags.HasAppleMicrosoft {
		appleMsTarget = GroupNameAppleMicrosoft
	}
	domesticTarget := "DIRECT"
	if flags.HasDomestic {
		domesticTarget = GroupNameDomestic
	}
	fallbackTarget := GroupNameMain
	if flags.HasFallback {
		fallbackTarget = GroupNameFallback
	}

	switch norm {
	case model.GroupStrategyFineGrained:
		// 1. Dedicated scenario domains (highest specificity first)
		acc.addDomainSuffixes(builtinAIDomains, aiTarget)
		acc.addDomainSuffixes(builtinStreamingDomains, streamTarget)
		acc.addDomainSuffixes(builtinSocialDomains, socialTarget)
		acc.addIPCIDRsNoResolve(builtinSocialIPCIDRs, socialTarget)
		acc.addDomainSuffixes(builtinDevGoogleDomains, devGoogleTarget)
		acc.addDomainSuffixes(builtinAppleMicrosoftDomains, appleMsTarget)
		acc.addDomainSuffixes(builtinOtherOverseasDomains, GroupNameMain)
		// 2. Chinese domains & Chinese IPs -> 国内直连 (default DIRECT)
		acc.addDomainSuffixes(builtinDomesticDomains, domesticTarget)
		if hasVerifiedGeoIP {
			// Deliberately omit no-resolve so unmatched domestic .com/.net domains resolve via
			// domestic DNS and match Country.mmdb CN before falling back to proxy.
			acc.addRaw("GEOIP,CN," + domesticTarget)
		}
		// 3. Fallback -> 漏网之鱼 (default 节点选择)
		acc.addRaw("MATCH," + fallbackTarget)

	case model.GroupStrategyOverseasOnly:
		// Blacklist mode: proxy AI, streaming, and curated overseas domains; everything else goes DIRECT.
		acc.addDomainSuffixes(builtinAIDomains, aiTarget)
		acc.addDomainSuffixes(builtinStreamingDomains, streamTarget)
		acc.addDomainSuffixes(builtinSocialDomains, GroupNameMain)
		acc.addIPCIDRsNoResolve(builtinSocialIPCIDRs, GroupNameMain)
		acc.addDomainSuffixes(builtinDevGoogleDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinOtherOverseasDomains, GroupNameMain)
		acc.addRaw("MATCH,DIRECT")

	case model.GroupStrategyMinimal:
		// Minimal groups (节点选择 + regions only), still preventing DNS poisoning on major overseas domains
		// before matching Chinese domains & Chinese IPs direct, then falling back to 节点选择.
		acc.addDomainSuffixes(builtinAIDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinStreamingDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinSocialDomains, GroupNameMain)
		acc.addIPCIDRsNoResolve(builtinSocialIPCIDRs, GroupNameMain)
		acc.addDomainSuffixes(builtinDevGoogleDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinOtherOverseasDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinDomesticDomains, "DIRECT")
		if hasVerifiedGeoIP {
			acc.addRaw("GEOIP,CN,DIRECT")
		}
		acc.addRaw("MATCH," + GroupNameMain)

	default: // model.GroupStrategySmart
		// Default bypass-CN strategy:
		// AI -> Streaming -> Common overseas domains (prevent domestic DNS hijack) ->
		// Domestic domains -> GEOIP,CN (triggers domestic DNS + Country.mmdb) -> MATCH,漏网之鱼
		acc.addDomainSuffixes(builtinAIDomains, aiTarget)
		acc.addDomainSuffixes(builtinStreamingDomains, streamTarget)
		acc.addDomainSuffixes(builtinSocialDomains, GroupNameMain)
		acc.addIPCIDRsNoResolve(builtinSocialIPCIDRs, GroupNameMain)
		acc.addDomainSuffixes(builtinDevGoogleDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinOtherOverseasDomains, GroupNameMain)
		acc.addDomainSuffixes(builtinDomesticDomains, "DIRECT")
		if hasVerifiedGeoIP {
			acc.addRaw("GEOIP,CN,DIRECT")
		}
		acc.addRaw("MATCH," + fallbackTarget)
	}

	return acc.rules
}
