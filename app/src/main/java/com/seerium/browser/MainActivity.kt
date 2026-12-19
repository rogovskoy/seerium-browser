package com.seerium.browser

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.seerium.browser.databinding.ActivityMainBinding
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private lateinit var voice: MaratVoice
    private lateinit var tabsAdapter: TabsAdapter

    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var nextId = 1
    private var incognitoMode = false
    private var adBlockEnabled = true
    private val blocked = AtomicInteger(0)

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: (() -> Unit)? = null
    private var followUpListen = false
    private var lastHeard: String? = null
    private var pulse: ObjectAnimator? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideCard = Runnable { b.maratCard.visibility = View.GONE }

    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startMarat()
            else say("Без доступа к микрофону я тебя не услышу. Но подсказки на экране можно нажимать.")
        }

    private val storageLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingDownload
            pendingDownload = null
            if (granted) action?.invoke() else toast("Нет разрешения на сохранение файлов")
        }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            fileCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data)
            )
            fileCallback = null
        }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = getSharedPreferences("seerium", MODE_PRIVATE)
        adBlockEnabled = prefs.getBoolean("adblock", true)

        setupAddressBar()
        setupButtons()
        setupTabsOverlay()
        setupStartScreen()
        setupVoice()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        val data = intent?.dataString
        if (data != null) newTab(data, false) else newTab()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val data = intent.dataString ?: return
        newTab(data, false)
    }

    override fun onResume() {
        super.onResume()
        if (voice.continuous && voice.hasPermission()) voice.resumeIfContinuous()
    }

    override fun onPause() {
        super.onPause()
        voice.stopListening()
        voice.stopSpeaking()
        stopPulse()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        voice.destroy()
        tabs.toList().forEach { destroyTab(it) }
        tabs.clear()
        super.onDestroy()
    }

    private fun handleBack() {
        val t = current
        if (customView != null) { exitFullscreen(); return }
        if (b.tabsOverlay.visibility == View.VISIBLE) { hideTabs(); return }
        if (b.urlInput.hasFocus()) {
            b.urlInput.clearFocus()
            hideKeyboard()
            updateUrlBar()
            return
        }
        if (t != null && !t.isStart && t.webView.canGoBack()) { t.webView.goBack(); return }
        if (t != null && !t.isStart) {
            if (tabs.size > 1) closeTab(t) else goHome()
            return
        }
        if (t != null && tabs.size > 1) { closeTab(t); return }
        finish()
    }

    // ------------------------------------------------------------------ UI setup

    private fun setupAddressBar() {
        b.urlInput.setOnEditorActionListener { v, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                submitAddress(v.text.toString())
                true
            } else false
        }
        b.urlInput.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) updateUrlBar() }
    }

    private fun setupButtons() {
        b.btnBack.setOnClickListener { current?.webView?.let { if (it.canGoBack()) it.goBack() } }
        b.btnForward.setOnClickListener { current?.webView?.let { if (it.canGoForward()) it.goForward() } }
        b.btnTabs.setOnClickListener { showTabs() }
        b.btnMenu.setOnClickListener { showMenu() }
        b.btnMarat.setOnClickListener {
            if (voice.listening) {
                voice.stopListening()
                stopPulse()
                b.maratCard.visibility = View.GONE
            } else startMarat()
        }
        b.btnMarat.setOnLongClickListener {
            setContinuous(!voice.continuous)
            true
        }
    }

    private fun setupTabsOverlay() {
        tabsAdapter = TabsAdapter(onSelect = { selectTab(it) }, onClose = { closeTab(it) })
        b.tabsList.layoutManager = LinearLayoutManager(this)
        b.tabsList.adapter = tabsAdapter
        b.btnNewTab.setOnClickListener { newTab(null, false) }
        b.btnNewIncognitoTab.setOnClickListener { newTab(null, true) }
        b.btnCloseAll.setOnClickListener { closeAllTabs() }
        b.btnCloseTabs.setOnClickListener { hideTabs() }
    }

    private fun setupStartScreen() {
        b.btnStartTalk.setOnClickListener { startMarat() }
        MaratBrain.hints.forEach { h ->
            val chip = Chip(this)
            chip.text = h
            chip.setOnClickListener { runText(h) }
            b.hintsGroup.addView(chip)
        }
        MaratBrain.quickSites.forEach { (name, url) ->
            val chip = Chip(this)
            chip.text = name
            chip.setOnClickListener {
                say("Открываю $name")
                loadUrl(url)
            }
            b.quickGroup.addView(chip)
        }
    }

    private fun showMenu() {
        val pm = PopupMenu(this, b.btnMenu)
        pm.menuInflater.inflate(R.menu.main_menu, pm.menu)
        pm.menu.findItem(R.id.menuIncognito).isChecked = incognitoMode
        val ad = pm.menu.findItem(R.id.menuAdblock)
        ad.isChecked = adBlockEnabled
        ad.title = "AdBlock (заблокировано: ${blocked.get()})"
        pm.menu.findItem(R.id.menuAlwaysListen).isChecked = voice.continuous
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menuNewTab -> newTab()
                R.id.menuBack -> current?.webView?.let { if (it.canGoBack()) it.goBack() }
                R.id.menuForward -> current?.webView?.let { if (it.canGoForward()) it.goForward() }
                R.id.menuRefresh -> current?.let { if (!it.isStart) it.webView.reload() }
                R.id.menuHome -> goHome()
                R.id.menuIncognito -> setIncognito(!incognitoMode)
                R.id.menuAdblock -> setAdBlock(!adBlockEnabled)
                R.id.menuAlwaysListen -> setContinuous(!voice.continuous)
            }
            true
        }
        pm.show()
    }

    // ------------------------------------------------------------------ tabs

    private fun tabFor(view: WebView?): Tab? = tabs.firstOrNull { it.webView === view }

    private fun newTab(
        url: String? = null,
        incognito: Boolean = incognitoMode,
        select: Boolean = true,
        startScreen: Boolean = url == null
    ): Tab {
        val wv = createWebView(incognito)
        val tab = Tab(nextId++, wv, incognito)
        tab.isStart = startScreen
        tabs.add(tab)
        if (select) selectTab(tab) else updateTabCount()
        if (url != null) {
            tab.url = url
            wv.loadUrl(url)
        }
        return tab
    }

    private fun selectTab(tab: Tab) {
        current = tab
        incognitoMode = tab.incognito
        b.webContainer.removeAllViews()
        (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
        b.webContainer.addView(tab.webView)
        applyStartVisibility(tab)
        b.startTitle.text = if (tab.incognito) "Seerium · Инкогнито" else "Seerium"
        updateUrlBar()
        updateProgress(tab)
        updateTabCount()
        updateIncognitoUi(tab.incognito)
        hideTabs()
    }

    private fun applyStartVisibility(tab: Tab) {
        b.startScreen.visibility = if (tab.isStart) View.VISIBLE else View.GONE
    }

    private fun closeTab(tab: Tab) {
        val idx = tabs.indexOf(tab)
        if (idx < 0) return
        tabs.removeAt(idx)
        destroyTab(tab)
        if (tabs.none { it.incognito }) incognitoMode = false
        if (tabs.isEmpty()) {
            current = null
            newTab(null, false)
            return
        }
        if (current === tab) selectTab(tabs[minOf(idx, tabs.size - 1)]) else updateTabCount()
        refreshTabsList()
    }

    private fun closeAllTabs() {
        val copy = tabs.toList()
        tabs.clear()
        current = null
        copy.forEach { destroyTab(it) }
        incognitoMode = false
        newTab(null, false)
    }

    private fun destroyTab(tab: Tab) {
        tab.webView.stopLoading()
        (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
        tab.webView.destroy()
    }

    private fun showTabs() {
        hideKeyboard()
        tabsAdapter.submit(tabs, current)
        b.tabsTitle.text = "Вкладки (${tabs.size})"
        b.tabsOverlay.visibility = View.VISIBLE
    }

    private fun hideTabs() {
        b.tabsOverlay.visibility = View.GONE
    }

    private fun refreshTabsList() {
        if (b.tabsOverlay.visibility == View.VISIBLE) {
            tabsAdapter.submit(tabs, current)
            b.tabsTitle.text = "Вкладки (${tabs.size})"
        }
    }

    private fun updateTabCount() {
        b.tabCount.text = tabs.size.toString()
    }

    private fun updateIncognitoUi(on: Boolean) {
        b.incognitoBadge.visibility = if (on) View.VISIBLE else View.GONE
        b.bottomBar.setBackgroundColor(
            if (on) 0xFF1A1226.toInt() else ContextCompat.getColor(this, R.color.surface)
        )
    }

    private fun updateProgress(t: Tab) {
        b.progress.progress = t.progress
        b.progress.visibility = if (!t.isStart && t.progress in 1..99) View.VISIBLE else View.INVISIBLE
    }

    private fun updateUrlBar() {
        if (b.urlInput.hasFocus()) return
        val t = current
        b.urlInput.setText(if (t == null || t.isStart) "" else t.url)
    }

    private fun goHome() {
        val t = current ?: return
        t.isStart = true
        t.webView.stopLoading()
        applyStartVisibility(t)
        updateUrlBar()
        updateProgress(t)
        refreshTabsList()
    }

    private fun submitAddress(text: String) {
        val url = UrlUtils.resolve(text)
        if (url.isEmpty()) return
        b.urlInput.clearFocus()
        hideKeyboard()
        loadUrl(url)
    }

    private fun loadUrl(url: String) {
        val t = current ?: return
        t.isStart = false
        t.url = url
        applyStartVisibility(t)
        t.webView.loadUrl(url)
        updateUrlBar()
        refreshTabsList()
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(b.urlInput.windowToken, 0)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun setIncognito(on: Boolean) {
        if (on == incognitoMode) return
        if (on) {
            newTab(null, true)
        } else {
            val normal = tabs.lastOrNull { !it.incognito }
            if (normal != null) selectTab(normal) else newTab(null, false)
        }
    }

    private fun setAdBlock(on: Boolean) {
        adBlockEnabled = on
        prefs.edit().putBoolean("adblock", on).apply()
        toast(if (on) "AdBlock включён" else "AdBlock выключен")
    }

    // ------------------------------------------------------------------ WebView

    private fun createWebView(incognito: Boolean): WebView {
        val wv = WebView(this)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.allowFileAccess = false
        s.cacheMode = if (incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        s.saveFormData = !incognito
        s.userAgentString = s.userAgentString.replace("; wv", "")

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, !incognito)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return when (uri.scheme) {
                    "http", "https", "about", "javascript", "data", "blob" -> false
                    else -> {
                        openExternal(uri.toString())
                        true
                    }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (adBlockEnabled && !request.isForMainFrame && AdBlocker.shouldBlock(request.url)) {
                    blocked.incrementAndGet()
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                val t = tabFor(view) ?: return
                t.url = url ?: ""
                t.isStart = false
                if (t === current) {
                    applyStartVisibility(t)
                    updateUrlBar()
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                val t = tabFor(view) ?: return
                if (url != null) t.url = url
                t.title = view.title ?: t.title
                if (t === current) updateUrlBar()
                refreshTabsList()
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                val t = tabFor(view) ?: return
                t.progress = newProgress
                if (t === current) updateProgress(t)
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                val t = tabFor(view) ?: return
                t.title = title ?: ""
                refreshTabsList()
            }

            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?
            ): Boolean {
                if (!isUserGesture || resultMsg == null) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val parent = tabFor(view)
                val nt = newTab(null, parent?.incognito ?: false, true, false)
                transport.webView = nt.webView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || callback == null) return
                enterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(fileChooserParams.createIntent())
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?, callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }

        wv.setOnLongClickListener {
            val r = wv.hitTestResult
            val extra = r.extra
            if (extra == null) false
            else when (r.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> { showLinkDialog(extra, incognito); true }
                WebView.HitTestResult.IMAGE_TYPE -> { showImageDialog(extra, wv); true }
                else -> false
            }
        }
        return wv
    }

    private fun openExternal(url: String) {
        try {
            val intent = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            startActivity(intent)
        } catch (e: Exception) {
            toast("Не удалось открыть ссылку")
        }
    }

    private fun showLinkDialog(url: String, incognito: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(url.take(80))
            .setItems(arrayOf("Открыть в новой вкладке", "Копировать ссылку")) { _, which ->
                when (which) {
                    0 -> newTab(url, incognito)
                    1 -> {
                        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("url", url))
                        toast("Ссылка скопирована")
                    }
                }
            }
            .show()
    }

    private fun showImageDialog(url: String, wv: WebView) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Изображение")
            .setItems(arrayOf("Скачать изображение", "Открыть в новой вкладке")) { _, which ->
                when (which) {
                    0 -> startDownload(url, wv.settings.userAgentString, null, null)
                    1 -> newTab(url, false)
                }
            }
            .show()
    }

    private fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast("Скачивание такого файла не поддерживается")
            return
        }
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = { startDownload(url, userAgent, contentDisposition, mimeType) }
            storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url))
            if (!mimeType.isNullOrBlank()) req.setMimeType(mimeType)
            if (!userAgent.isNullOrBlank()) req.addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setTitle(fileName)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            toast("Скачивание: $fileName")
        } catch (e: Exception) {
            toast("Не удалось начать скачивание")
        }
    }

    // ------------------------------------------------------------------ fullscreen video

    private fun enterFullscreen(view: View, cb: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            cb.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = cb
        b.fullscreenContainer.addView(
            view,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        b.fullscreenContainer.visibility = View.VISIBLE
        b.mainContent.visibility = View.GONE
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        b.fullscreenContainer.removeView(v)
        b.fullscreenContainer.visibility = View.GONE
        b.mainContent.visibility = View.VISIBLE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    // ------------------------------------------------------------------ Marat

    private fun setupVoice() {
        voice = MaratVoice(this)
        voice.continuous = prefs.getBoolean("always_listen", false)

        voice.onListeningStart = { manual ->
            startPulse()
            if (manual) showCard("Слушаю…", null, false)
        }
        voice.onPartialText = { t -> showCard("Слушаю…", t, false) }
        voice.onFinalText = { text, manual ->
            stopPulse()
            if (!manual && !text.lowercase().contains("марат")) {
                voice.resumeIfContinuous()
            } else {
                lastHeard = text
                execute(MaratBrain.parse(text))
            }
        }
        voice.onFailure = { msg ->
            stopPulse()
            say(msg)
        }
        voice.onSpeechFinished = {
            scheduleHideCard()
            if (followUpListen) {
                followUpListen = false
                startMarat()
            } else voice.resumeIfContinuous()
        }
    }

    private fun startMarat() {
        if (!voice.hasPermission()) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        voice.stopSpeaking()
        voice.startListening(true)
    }

    private fun setContinuous(on: Boolean) {
        voice.continuous = on
        prefs.edit().putBoolean("always_listen", on).apply()
        if (on) {
            if (!voice.hasPermission()) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else say("Постоянное прослушивание включено. Говори «Марат» и команду.")
        } else {
            voice.stopListening()
            stopPulse()
            say("Постоянное прослушивание выключено.")
        }
    }

    private fun startPulse() {
        if (pulse?.isRunning == true) return
        val a = ObjectAnimator.ofPropertyValuesHolder(
            b.btnMarat,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f)
        )
        a.duration = 600
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.start()
        pulse = a
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        b.btnMarat.scaleX = 1f
        b.btnMarat.scaleY = 1f
    }

    private fun showCard(text: String, heard: String?, autoHide: Boolean) {
        handler.removeCallbacks(hideCard)
        b.maratText.text = text
        if (heard.isNullOrBlank()) {
            b.maratHeard.visibility = View.GONE
        } else {
            b.maratHeard.visibility = View.VISIBLE
            b.maratHeard.text = "«$heard»"
        }
        b.maratCard.visibility = View.VISIBLE
        if (autoHide) handler.postDelayed(hideCard, 6000)
    }

    private fun scheduleHideCard() {
        handler.removeCallbacks(hideCard)
        handler.postDelayed(hideCard, 2500)
    }

    /** Марат отвечает и текстом в карточке, и голосом. */
    private fun say(text: String) {
        showCard(text, lastHeard, false)
        lastHeard = null
        voice.speak(text)
    }

    private fun runText(text: String) {
        lastHeard = text
        execute(MaratBrain.parse(text))
    }

    private fun execute(cmd: Command) {
        val t = current
        when (cmd) {
            Command.Greeting -> say("Привет! Я Марат, твой голосовой помощник, куда отправимся?")
            Command.WhoAreYou -> say("Я Марат — голосовой помощник браузера Seerium. Открываю сайты, ищу в сети и управляю вкладками.")
            Command.Help -> say("Я умею открывать сайты, искать в интернете, управлять вкладками, листать страницу и читать её вслух. Скажи, например: открой ютуб, или найди погоду в Москве.")
            Command.Thanks -> say("Всегда пожалуйста!")
            is Command.Open -> {
                val url = MaratBrain.resolveSite(cmd.target)
                if (url != null) {
                    say("Открываю ${cmd.target}")
                    loadUrl(url)
                } else {
                    say("Не знаю такого сайта, ищу в сети.")
                    loadUrl(UrlUtils.searchUrl(cmd.target))
                }
            }
            is Command.Search -> {
                say("Ищу в сети")
                loadUrl(UrlUtils.searchUrl(cmd.query, cmd.google))
            }
            Command.NeedQuery -> {
                followUpListen = true
                say("Что найти?")
            }
            Command.NewTab -> {
                newTab()
                say("Открываю новую вкладку")
            }
            Command.CloseTab -> {
                if (t != null) closeTab(t)
                say("Вкладка закрыта")
            }
            Command.CloseAllTabs -> {
                closeAllTabs()
                say("Все вкладки закрыты")
            }
            Command.Reload -> {
                if (t == null || t.isStart) say("Пока нечего обновлять")
                else {
                    t.webView.reload()
                    say("Обновляю страницу")
                }
            }
            Command.Back -> {
                if (t != null && t.webView.canGoBack()) {
                    t.webView.goBack()
                    say("Назад")
                } else say("Назад пути нет")
            }
            Command.Forward -> {
                if (t != null && t.webView.canGoForward()) {
                    t.webView.goForward()
                    say("Вперёд")
                } else say("Вперёд пути нет")
            }
            Command.Home -> {
                goHome()
                say("Возвращаюсь на главный экран")
            }
            is Command.Incognito -> {
                val on = cmd.enable ?: !incognitoMode
                if (on == incognitoMode) {
                    say(if (on) "Режим инкогнито уже включён" else "Инкогнито и так выключено")
                } else {
                    setIncognito(on)
                    say(if (on) "Режим инкогнито включён, открыта приватная вкладка" else "Режим инкогнито выключен")
                }
            }
            is Command.AdBlock -> {
                setAdBlock(cmd.enable)
                say(if (cmd.enable) "Блокировка рекламы включена" else "Блокировка рекламы выключена")
            }
            Command.ScrollDown -> scrollPage(t, "Вниз") { it.pageDown(false) }
            Command.ScrollUp -> scrollPage(t, "Вверх") { it.pageUp(false) }
            Command.ScrollBottom -> scrollPage(t, "В самый низ") { it.pageDown(true) }
            Command.ScrollTop -> scrollPage(t, "В самый верх") { it.pageUp(true) }
            Command.ReadPage -> readPage()
            Command.StopReading -> {
                voice.stopSpeaking()
                showCard("Молчу.", lastHeard, true)
                lastHeard = null
                voice.resumeIfContinuous()
            }
            is Command.Unknown -> say("Не понял команду. Скажи «Что ты умеешь?», и я расскажу.")
            else -> {}
        }
    }

    private fun scrollPage(t: Tab?, reply: String, action: (WebView) -> Unit) {
        if (t == null || t.isStart) {
            say("Здесь нечего листать")
            return
        }
        action(t.webView)
        say(reply)
    }

    private fun readPage() {
        val t = current ?: return
        if (t.isStart) {
            say("Сначала открой страницу, и я её прочитаю.")
            return
        }
        val js = "(function(){var s=(window.getSelection()||'').toString();" +
            "if(s&&s.length>20)return s;" +
            "var a=document.querySelector('article')||document.querySelector('main')||document.body;" +
            "return document.title+'. '+((a&&a.innerText)||'');})()"
        t.webView.evaluateJavascript(js) { value ->
            val text = try {
                (JSONTokener(value ?: "null").nextValue() as? String)?.trim().orEmpty()
            } catch (e: Exception) {
                ""
            }
            if (text.length < 5) {
                say("На странице не нашлось текста для чтения.")
            } else {
                showCard("Читаю страницу… Скажи «стоп», чтобы я замолчал.", lastHeard, false)
                lastHeard = null
                voice.speak(text)
            }
        }
    }
}
