package com.seerium.browser

import android.net.Uri

object AdBlocker {
    private val blockedHosts = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
        "google-analytics.com", "adservice.google.com", "adnxs.com", "adsrvr.org", "criteo.com",
        "criteo.net", "taboola.com", "outbrain.com", "scorecardresearch.com", "quantserve.com",
        "amazon-adsystem.com", "moatads.com", "rubiconproject.com", "pubmatic.com", "openx.net",
        "casalemedia.com", "hotjar.com", "popads.net", "propellerads.com", "adsterra.com",
        "mgid.com", "marketgid.com", "adskeeper.com", "revcontent.com", "smartadserver.com",
        "33across.com", "bidswitch.net", "advertising.com", "adform.net", "serving-sys.com",
        "teads.tv", "yieldmo.com", "sharethrough.com", "zedo.com", "adcolony.com", "applovin.com",
        "inmobi.com", "mopub.com", "chartbeat.net", "exoclick.com", "juicyads.com",
        "trafficjunky.net", "onclickads.net", "clickadu.com", "hilltopads.net", "ads.yahoo.com",
        "analytics.tiktok.com", "ads.twitter.com", "static.ads-twitter.com", "analytics.twitter.com",
        "bat.bing.com", "clarity.ms", "tubecontext.com",
        // Россия / СНГ
        "mc.yandex.ru", "mc.yandex.com", "an.yandex.ru", "yabs.yandex.ru", "awaps.yandex.net",
        "adfox.ru", "adfox.yandex.ru", "yandexadexchange.net", "adriver.ru", "begun.ru",
        "directadvert.ru", "tns-counter.ru", "counter.yadro.ru", "top-fwz1.mail.ru", "ad.mail.ru",
        "mediametrics.ru", "ads.vk.com"
    )

    private val blockedPathParts = listOf("/pagead/", "/adserver/", "/adsbygoogle", "/prebid")

    fun shouldBlock(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        var h = host
        while (true) {
            if (h in blockedHosts) return true
            val dot = h.indexOf('.')
            if (dot < 0) break
            h = h.substring(dot + 1)
        }
        val path = uri.path?.lowercase() ?: return false
        return blockedPathParts.any { path.contains(it) }
    }
}
