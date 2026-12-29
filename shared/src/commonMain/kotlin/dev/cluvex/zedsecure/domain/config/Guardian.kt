package dev.cluvex.zedsecure.domain.config

import dev.cluvex.zedsecure.domain.model.AppSettings

/**
 * Guardian: content blocking by category. Each category blocks its geosite codes (only those the
 * installed geosite.dat really has, so a missing code never breaks the config) plus an inline list in
 * Xray matcher syntax ("domain:" = suffix, "full:" = exact host), which also covers imported sing-box
 * configs and installs without geo files.
 *
 * Geosite codes were checked against FDeghy/Iran-v2ray-rules and Loyalsoldier/v2ray-rules-dat (2026-12).
 */
enum class GuardianCategory(val geosite: List<String>, private val inline: () -> List<String>) {
    Malware(listOf("malware", "cryptominers"), { listOf("domain:coinhive.com", "domain:coin-hive.com", "domain:cryptoloot.pro") }),
    Ads(listOf("category-ads-all"), { GENERAL_ADS }),
    Phishing(listOf("phishing"), { emptyList() }),
    YoutubeAds(emptyList(), { YOUTUBE_ADS }),
    Adult(listOf("category-porn", "nsfw"), { ADULT }),
    Government(listOf("category-gov-ir"), { listOf("domain:gov.ir", "domain:dolat.ir", "domain:president.ir", "domain:majlis.ir", "domain:parliran.ir", "domain:mfa.ir", "domain:police.ir", "domain:adliran.ir") }),
    Payment(listOf("category-payment-ir"), { PAYMENT }),
    Social(listOf("category-social-media-!cn", "category-social-media-ir"), { SOCIAL }),
    Crypto(listOf("category-cryptocurrency"), { CRYPTO }),
    FakeNews(emptyList(), { GuardianFakeNews.DOMAINS.map { "domain:$it" } }),
    ;

    val domains: List<String> get() = inline()

    companion object {
        fun enabled(s: AppSettings): Set<GuardianCategory> = buildSet {
            if (s.guardMalware) add(Malware)
            if (s.blockAds) add(Ads)
            if (s.guardPhishing) add(Phishing)
            if (s.blockYoutubeAds) add(YoutubeAds)
            if (s.guardAdult) add(Adult)
            if (s.guardGovernment) add(Government)
            if (s.guardPayment) add(Payment)
            if (s.guardSocial) add(Social)
            if (s.guardCrypto) add(Crypto)
            if (s.guardFakeNews) add(FakeNews)
        }

        fun isOn(s: AppSettings, c: GuardianCategory): Boolean = c in enabled(s)

        fun set(s: AppSettings, c: GuardianCategory, on: Boolean): AppSettings = when (c) {
            Malware -> s.copy(guardMalware = on)
            Ads -> s.copy(blockAds = on)
            Phishing -> s.copy(guardPhishing = on)
            YoutubeAds -> s.copy(blockYoutubeAds = on)
            Adult -> s.copy(guardAdult = on)
            Government -> s.copy(guardGovernment = on)
            Payment -> s.copy(guardPayment = on)
            Social -> s.copy(guardSocial = on)
            Crypto -> s.copy(guardCrypto = on)
            FakeNews -> s.copy(guardFakeNews = on)
        }

        /** Inline hosts for the categories that are on, deduplicated. */
        fun inlineDomains(on: Set<GuardianCategory>): List<String> =
            entries.filter { it in on }.flatMap { it.domains }.distinct()

        /** Geosite codes for the categories that are on, kept only when [has] says the file carries them. */
        fun geositeCodes(on: Set<GuardianCategory>, has: (String) -> Boolean): List<String> =
            entries.filter { it in on }.flatMap { it.geosite }.distinct().filter(has)

        /** sing-box route rule matchers (used with action "reject"); null when nothing is on. */
        fun singBoxRule(on: Set<GuardianCategory>): Map<String, List<String>>? {
            val all = inlineDomains(on)
            if (all.isEmpty()) return null
            val suffix = all.filter { it.startsWith("domain:") }.map { it.removePrefix("domain:") }
            val full = all.filter { it.startsWith("full:") }.map { it.removePrefix("full:") }
            return buildMap {
                if (suffix.isNotEmpty()) put("domain_suffix", suffix)
                if (full.isNotEmpty()) put("domain", full)
            }
        }

        private val GENERAL_ADS = listOf(
            "domain:doubleclick.net",
            "domain:googlesyndication.com",
            "domain:googleadservices.com",
            "domain:adservice.google.com",
            "domain:app-measurement.com",
            "domain:admob.com",
            "domain:applovin.com",
            "domain:applvn.com",
            "domain:unityads.unity3d.com",
            "domain:ads.tiktok.com",
            "domain:pangle.io",
            "domain:pangolin-sdk-toutiao.com",
            "domain:pangolin-sdk-toutiao-b.com",
            "domain:adcolony.com",
            "domain:vungle.com",
            "domain:chartboost.com",
            "domain:inmobi.com",
            "domain:mopub.com",
            "domain:ironsrc.com",
            "domain:supersonicads.com",
            "domain:an.yandex.ru",
            "domain:mc.yandex.ru",
            "domain:tapsell.ir",
            "domain:adivery.com",
            "domain:yektanet.com",
            "domain:mediaad.org",
        )

        /**
         * Best-effort YouTube ad endpoints. Never add googlevideo.com, youtube.com, ytimg.com,
         * youtubei.googleapis.com or s.youtube.com: they carry or report video playback.
         */
        private val YOUTUBE_ADS = listOf(
            "domain:googleads.g.doubleclick.net",
            "domain:ad.doubleclick.net",
            "domain:static.doubleclick.net",
            "domain:pagead2.googlesyndication.com",
            "domain:googleadservices.com",
            "domain:imasdk.googleapis.com",
            "full:ads.youtube.com",
            "full:ad.youtube.com",
        )

        private val ADULT = listOf(
            "domain:pornhub.com", "domain:xvideos.com", "domain:xnxx.com", "domain:xhamster.com",
            "domain:youporn.com", "domain:redtube.com", "domain:tube8.com", "domain:spankbang.com",
            "domain:onlyfans.com", "domain:chaturbate.com", "domain:stripchat.com", "domain:brazzers.com",
            "domain:eporner.com", "domain:porn.com", "domain:phncdn.com",
        )

        private val PAYMENT = listOf(
            "domain:shaparak.ir", "domain:zarinpal.com", "domain:idpay.ir", "domain:payping.ir",
            "domain:sep.ir", "domain:pec.ir", "domain:pay.ir", "domain:asanpardakht.com",
            "domain:asanpardakht.ir", "domain:behpardakht.com", "domain:sadadpsp.ir", "domain:mydigipay.com",
            "domain:vandar.io", "domain:nextpay.org", "domain:paypal.com",
        )

        private val SOCIAL = listOf(
            "domain:instagram.com", "domain:cdninstagram.com", "domain:facebook.com", "domain:fbcdn.net",
            "domain:twitter.com", "domain:x.com", "domain:twimg.com", "domain:tiktok.com",
            "domain:tiktokcdn.com", "domain:tiktokv.com", "domain:telegram.org", "domain:t.me",
            "domain:telegram.me", "domain:snapchat.com", "domain:threads.net", "domain:linkedin.com",
            "domain:reddit.com", "domain:bsky.app", "domain:rubika.ir", "domain:eitaa.com", "domain:bale.ai",
        )

        private val CRYPTO = listOf(
            "domain:binance.com", "domain:coinbase.com", "domain:kucoin.com", "domain:bybit.com",
            "domain:okx.com", "domain:kraken.com", "domain:nobitex.ir", "domain:wallex.ir",
            "domain:ramzinex.com", "domain:exir.io", "domain:bitpin.ir", "domain:excoino.com",
        )
    }
}
