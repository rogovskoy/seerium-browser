package com.seerium.browser

import android.webkit.WebView

class Tab(val id: Int, val webView: WebView, val incognito: Boolean) {
    var title: String = ""
    var url: String = ""
    var isStart: Boolean = true
    var progress: Int = 0
}
