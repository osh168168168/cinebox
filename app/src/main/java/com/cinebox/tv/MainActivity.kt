package com.cinebox.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.HistoryStore
import com.cinebox.tv.data.PlaylistRepository
import com.cinebox.tv.data.Quality
import com.cinebox.tv.data.SettingsStore
import com.cinebox.tv.data.Source
import com.cinebox.tv.data.SourceStore
import com.cinebox.tv.ui.LibraryAdapter
import com.cinebox.tv.ui.SourceAdapter
import com.cinebox.tv.ui.TvFocus

class MainActivity : Activity() {

    private lateinit var sourceStore: SourceStore
    private lateinit var historyStore: HistoryStore
    private lateinit var settings: SettingsStore

    private lateinit var pageLibrary: View
    private lateinit var pageSources: View
    private lateinit var pageSettings: View

    private lateinit var navLibrary: TextView
    private lateinit var navSources: TextView
    private lateinit var navSettings: TextView

    private lateinit var grid: RecyclerView
    private lateinit var emptyState: View
    private lateinit var emptyDesc: TextView
    private lateinit var libraryStatus: TextView
    private lateinit var btnHdFilter: TextView
    private lateinit var listSources: ListView
    private lateinit var sourcesEmpty: View

    private lateinit var channelAdapter: LibraryAdapter
    private lateinit var sourceAdapter: SourceAdapter

    private var currentPage = PAGE_LIBRARY
    private lateinit var sectionBar: android.widget.LinearLayout
    private lateinit var navPanel: View
    private lateinit var navDivider: View
    private lateinit var navToggle: TextView
    private var navOpen = false
    private var selectedSection: String? = null
    private var currentSource: Source? = null
    private var channels: List<Channel> = emptyList()
    private var onlyHd = false   // 由设置里「只看高清」初始化
    private val counts = HashMap<String, Int>()
    /** 上次播放的频道地址：从播放器返回时回到该条目的位置 */
    private var lastPlayedUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        setContentView(R.layout.activity_main)

        sourceStore = SourceStore(this)
        historyStore = HistoryStore(this)
        settings = SettingsStore(this)
        onlyHd = settings.hdOnly

        bindViews()
        setupNav()
        setupGrid()
        setupSourceList()
        setupSettings()

        val version = runCatching { BuildConfig.VERSION_NAME }.getOrDefault("1.0.0")
        findViewById<TextView>(R.id.version_text).text = "v$version"

        val sources = sourceStore.all()
        currentSource = sources.firstOrNull { it.id == settings.lastSourceId } ?: sources.firstOrNull()

        refreshSourcesPage()
        showPage(PAGE_LIBRARY, takeFocus = false)

        libraryStatus.text = ""
        emptyState.visibility = View.VISIBLE
        currentSource?.let { load(it, force = false, takeFocus = false) } ?: run {
            emptyDesc.text = getString(R.string.empty_library_desc)
        }

        navLibrary.requestFocus()
        maybeAutoRefresh()
        autoUpdateOnLaunch()
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // 从播放器回来时，刷新一下列表上的状态（例如进度变化），并回到上次播放的条目
        refreshSourcesPage()
        restoreLastPlayed()
    }

    /** 回到上次播放的频道条目：优先取播放器最近一条历史记录，再退回本次进入时的条目，滚动到位并聚焦 */
    private fun restoreLastPlayed() {
        val url = historyStore.recent(1).firstOrNull()?.url ?: lastPlayedUrl ?: return
        val ch = channels.firstOrNull { it.url == url } ?: return
        val pos = channelAdapter.positionOf(ch)
        if (pos < 0) return
        grid.scrollToPosition(pos)
        grid.post {
            val holder = grid.findViewHolderForAdapterPosition(pos)
            holder?.itemView?.isSelected = true
            holder?.itemView?.requestFocus()
        }
    }

    // ---------------- 视图初始化 ----------------

    private fun bindViews() {
        pageLibrary = findViewById(R.id.page_library)
        pageSources = findViewById(R.id.page_sources)
        pageSettings = findViewById(R.id.page_settings)
        sectionBar = findViewById(R.id.section_bar)

        navLibrary = findViewById(R.id.nav_library)
        navSources = findViewById(R.id.nav_sources)
        navSettings = findViewById(R.id.nav_settings)
        navPanel = findViewById(R.id.nav_panel)
        navDivider = findViewById(R.id.nav_divider)
        navToggle = findViewById(R.id.btn_nav_toggle)

        grid = findViewById(R.id.grid_channels)
        emptyState = findViewById(R.id.empty_state)
        emptyDesc = findViewById(R.id.empty_desc)
        libraryStatus = findViewById(R.id.library_status)
        btnHdFilter = findViewById(R.id.btn_hd_filter)
        listSources = findViewById(R.id.list_sources)
        sourcesEmpty = findViewById(R.id.sources_empty)
    }

    private fun setupNav() {
        navLibrary.setOnClickListener { showPage(PAGE_LIBRARY, takeFocus = true) }
        navSources.setOnClickListener { showPage(PAGE_SOURCES, takeFocus = true) }
        navLibrary.setOnClickListener {
            showPage(PAGE_LIBRARY, takeFocus = true)
            closeNav()
        }
        navSources.setOnClickListener {
            showPage(PAGE_SOURCES, takeFocus = true)
            closeNav()
        }
        navSettings.setOnClickListener {
            showPage(PAGE_SETTINGS, takeFocus = true)
            closeNav()
        }
        navToggle.setOnClickListener { if (navOpen) closeNav() else openNav() }
        TvFocus.attach(navLibrary, navSources, navSettings, navToggle)
    }

    // ---------------- 右侧导航抽屉 ----------------

    private fun openNav() {
        navOpen = true
        navPanel.visibility = View.VISIBLE
        navDivider.visibility = View.VISIBLE
        navToggle.text = "›"
        navLibrary.requestFocus()
    }

    private fun closeNav() {
        if (!navOpen) return
        navOpen = false
        navPanel.visibility = View.GONE
        navDivider.visibility = View.GONE
        navToggle.text = "‹"
        when (currentPage) {
            PAGE_LIBRARY -> if (channelAdapter.itemCount > 0) grid.requestFocus()
            PAGE_SOURCES -> if (listSources.count > 0) listSources.requestFocus()
            else -> navToggle.requestFocus()
        }
    }

    private fun setupGrid() {
        channelAdapter = LibraryAdapter { channel -> openChannel(channel) }

        grid.layoutManager = LinearLayoutManager(this)
        grid.adapter = channelAdapter
        grid.itemAnimator = null
        grid.setHasFixedSize(false)
        val density = resources.displayMetrics.density
        grid.addItemDecoration(
            LibraryAdapter.Spacing(1, (16 * density).toInt(), (10 * density).toInt())
        )

        btnHdFilter.setOnClickListener {
            onlyHd = !onlyHd
            renderHdFilter()
            renderChannels()
            if (channelAdapter.itemCount > 0) grid.requestFocus() else btnHdFilter.requestFocus()
        }
        TvFocus.attach(btnHdFilter)
        renderHdFilter()
    }

    private fun renderHdFilter() {
        btnHdFilter.text = getString(if (onlyHd) R.string.filter_hd else R.string.filter_all)
        btnHdFilter.setTextColor(
            resources.getColor(if (onlyHd) R.color.accent else R.color.text_primary)
        )
    }

    /** 当前媒体库实际可见的清单：套用「只看高清」与当前分区过滤，播放器切台按此顺序 */
    private fun visibleChannels(): List<Channel> {
        val base = if (onlyHd) channels.filter { Quality.isHd(it) } else channels
        val section = selectedSection
        return if (section == null) base else base.filter { ChannelNames.section(it) == section }
    }

    /** 媒体库统一出口：过滤与空状态只维护一份逻辑 */
    private fun renderChannels() {
        val list = visibleChannels()
        channelAdapter.submit(list, withHeader = selectedSection == null)
        renderSections()

        emptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        if (list.isEmpty()) {
            emptyDesc.text = when {
                channels.isEmpty() -> getString(R.string.empty_library_desc)
                onlyHd -> "这个源里没有标注高清的频道，关掉「只看高清」可以看全部 ${channels.size} 个"
                else -> getString(R.string.empty_library_desc)
            }
        }
    }

    /** 左侧分区竖列：全部 / 央视 / 卫视 / 地方台 / 海南 / 港澳台 / 海外 / 其它 */
    private fun renderSections() {
        val counts = LinkedHashMap<String, Int>()
        channels.forEach {
            val sec = ChannelNames.section(it)
            counts[sec] = (counts[sec] ?: 0) + 1
        }
        val ordered = counts.keys.sortedBy { ChannelNames.sectionRank(it) }
        if (selectedSection != null && selectedSection !in ordered) selectedSection = null

        sectionBar.removeAllViews()
        val entries = ArrayList<Pair<String?, String>>()
        entries.add(Pair(null, "全部"))
        ordered.forEach { entries.add(Pair(it, it)) }

        val density = resources.displayMetrics.density
        entries.forEach { (key, name) ->
            val active = selectedSection == key
            val tv = TextView(this)
            val count = if (key == null) channels.size else (counts[key] ?: 0)
            tv.text = if (count > 0) "$name $count" else name
            tv.textSize = 15f
            tv.gravity = android.view.Gravity.CENTER_VERTICAL
            tv.setPadding(
                (16 * density).toInt(), (13 * density).toInt(),
                (16 * density).toInt(), (13 * density).toInt()
            )
            tv.isFocusable = true
            tv.isClickable = true
            val lp = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = (8 * density).toInt()
            tv.layoutParams = lp

            val paint = {
                val focused = tv.isFocused
                when {
                    active -> {
                        tv.background = resources.getDrawable(R.drawable.bg_section_selected)
                        tv.setTextColor(resources.getColor(R.color.text_on_accent))
                    }
                    focused -> {
                        tv.background = resources.getDrawable(R.drawable.bg_section_focused)
                        tv.setTextColor(resources.getColor(R.color.accent))
                    }
                    else -> {
                        tv.background = resources.getDrawable(R.drawable.bg_section)
                        tv.setTextColor(resources.getColor(R.color.text_primary))
                    }
                }
            }
            tv.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> paint() }
            tv.setOnClickListener {
                selectedSection = key
                renderChannels()
                if (channelAdapter.itemCount > 0) grid.requestFocus()
            }
            TvFocus.attach(tv)
            paint()
            sectionBar.addView(tv)
        }
    }

    private fun setupSourceList() {
        sourceAdapter = SourceAdapter(
            onClick = { source -> selectSource(source) },
            onDelete = { source -> confirmDelete(source) }
        )
        listSources.adapter = sourceAdapter

        findViewById<View>(R.id.btn_add).apply {
            setOnClickListener { showAddSourceDialog(null) }
            TvFocus.attach(this)
        }
        findViewById<View>(R.id.btn_scan).apply {
            setOnClickListener { showScanDialog() }
            TvFocus.attach(this)
        }
        findViewById<View>(R.id.btn_refresh).apply {
            setOnClickListener { refreshAllSources() }
            TvFocus.attach(this)
        }
    }

    private fun setupSettings() {
        val rowResume = findViewById<View>(R.id.row_resume)
        val resumeState = findViewById<TextView>(R.id.resume_state)

        fun paint(state: TextView, on: Boolean) {
            state.text = if (on) "开启" else "关闭"
            state.setTextColor(
                resources.getColor(if (on) R.color.accent else R.color.text_secondary)
            )
        }

        paint(resumeState, settings.autoResume)
        rowResume.setOnClickListener {
            settings.autoResume = !settings.autoResume
            paint(resumeState, settings.autoResume)
        }
        TvFocus.attach(rowResume)

        val rowHd = findViewById<View>(R.id.row_hd)
        val hdState = findViewById<TextView>(R.id.hd_state)
        paint(hdState, onlyHd)
        rowHd.setOnClickListener {
            onlyHd = !onlyHd
            settings.hdOnly = onlyHd
            paint(hdState, onlyHd)
            renderHdFilter()
            renderChannels()
        }
        TvFocus.attach(rowHd)

        val rowRefreshAll = findViewById<View>(R.id.row_refresh_all)
        rowRefreshAll.setOnClickListener {
            refreshAllSources()
            showPage(PAGE_LIBRARY, takeFocus = false)
        }
        TvFocus.attach(rowRefreshAll)

        val rowAutoRefresh = findViewById<View>(R.id.row_auto_refresh)
        val autoRefreshState = findViewById<TextView>(R.id.auto_refresh_state)
        paint(autoRefreshState, settings.autoRefresh)
        rowAutoRefresh.setOnClickListener {
            settings.autoRefresh = !settings.autoRefresh
            paint(autoRefreshState, settings.autoRefresh)
        }
        TvFocus.attach(rowAutoRefresh)

        val rowClear = findViewById<View>(R.id.row_clear_history)
        rowClear.setOnClickListener { confirmClearHistory() }
        TvFocus.attach(rowClear)

        val rowUpdate = findViewById<View>(R.id.row_update)
        val updateState = findViewById<TextView>(R.id.update_state)
        updateState.text = "v" + UpdateChecker.currentName(this)
        TvFocus.attach(rowUpdate)
        rowUpdate.setOnClickListener {
            updateState.text = "检查中…"
            checkUpdate(manual = true) { text -> updateState.text = text }
        }

        findViewById<TextView>(R.id.about_version).text = buildString {
            append("v")
            append(runCatching { BuildConfig.VERSION_NAME }.getOrDefault("1.0.0"))
        }
    }

    // ---------------- 版本更新 ----------------

    /** 打开电视就自动检查：有新版本则后台下载并调起安装器 */
    private fun autoUpdateOnLaunch() {
        val root = findViewById<View>(R.id.page_library)
        root.postDelayed({
            UpdateChecker.fetch { info ->
                if (info == null) return@fetch
                if (info.versionCode <= UpdateChecker.currentCode(this)) return@fetch
                runOnUiThread { startDownload(info) }
            }
        }, 2500)
    }

    private fun startDownload(info: UpdateChecker.Info) {
        toast("发现新版本 v${info.versionName}，正在后台下载…")
        UpdateChecker.download(
            this,
            info,
            { p ->
                if (p == 50) runOnUiThread { toast("更新下载中…50%") }
            }
        ) { file ->
            runOnUiThread {
                if (file == null) {
                    toast("更新下载失败，稍后可在设置里重试")
                    return@runOnUiThread
                }
                try {
                    UpdateChecker.install(this, file)
                    toast("下载完成，按一下「安装」就更新好了")
                } catch (e: Exception) {
                    toast("系统没让调起安装器，请检查「安装未知应用」权限")
                }
            }
        }
    }

    /** 手动检查：有新版本直接下载安装，没有则回显"已是最新" */
    private fun checkUpdate(manual: Boolean, state: (String) -> Unit) {
        UpdateChecker.fetch { info ->
            runOnUiThread {
                if (info == null) {
                    state(if (manual) "检查失败，稍后再试" else "v" + UpdateChecker.currentName(this))
                    return@runOnUiThread
                }
                if (info.versionCode > UpdateChecker.currentCode(this)) {
                    state("发现 v${info.versionName}")
                    startDownload(info)
                } else {
                    state("已是最新")
                }
            }
        }
    }

    // ---------------- 页面切换 ----------------

    private fun showPage(page: Int, takeFocus: Boolean) {
        currentPage = page
        pageLibrary.visibility = if (page == PAGE_LIBRARY) View.VISIBLE else View.GONE
        pageSources.visibility = if (page == PAGE_SOURCES) View.VISIBLE else View.GONE
        pageSettings.visibility = if (page == PAGE_SETTINGS) View.VISIBLE else View.GONE

        val accent = resources.getColor(R.color.accent)
        val normal = resources.getColor(R.color.text_primary)
        navLibrary.setTextColor(if (page == PAGE_LIBRARY) accent else normal)
        navSources.setTextColor(if (page == PAGE_SOURCES) accent else normal)
        navSettings.setTextColor(if (page == PAGE_SETTINGS) accent else normal)

        if (!takeFocus) return
        when (page) {
            PAGE_LIBRARY ->
                if (channelAdapter.itemCount > 0) grid.requestFocus() else navLibrary.requestFocus()
            PAGE_SOURCES ->
                if (listSources.count > 0) listSources.requestFocus()
                else findViewById<View>(R.id.btn_add).requestFocus()
            PAGE_SETTINGS ->
                findViewById<View>(R.id.row_resume).requestFocus()
        }
    }

    // ---------------- 内容源 ----------------

    private fun load(source: Source, force: Boolean, takeFocus: Boolean = true) {
        libraryStatus.text = "正在加载「${source.name}」…"
        PlaylistRepository.load(this, source, force) { result ->
            if (!isFinishing && !isDestroyed) {
                onSourceLoaded(source, result, takeFocus)
            }
        }
    }

    private fun onSourceLoaded(
        source: Source,
        result: PlaylistRepository.FetchResult,
        takeFocus: Boolean
    ) {
        currentSource = source
        channels = result.channels
        counts[source.id] = result.channels.size
        settings.lastSourceId = source.id

        libraryStatus.text = buildString {
            append(source.name)
            append(" · ")
            append(result.channels.size)
            append(" 个条目")
            if (result.fromCache) append(" · 本地缓存")
            if (result.error != null) append("  ·  ").append(result.error)
        }

        if (result.channels.isEmpty() && result.error != null) {
            emptyDesc.text = "加载失败：${result.error}\n可以到「订阅源」按「刷新」重试"
        }
        renderChannels()
        if (result.channels.isNotEmpty() && takeFocus && currentPage == PAGE_LIBRARY) {
            grid.requestFocus()
        }
        refreshSourcesPage()
    }

    private fun refreshSourcesPage() {
        val sources = sourceStore.all()
        sources.forEach { s ->
            if (!counts.containsKey(s.id)) {
                PlaylistRepository.cached(s.id)?.let { counts[s.id] = it.size }
            }
        }
        sourceAdapter.submit(sources, HashMap(counts))
        val empty = sources.isEmpty()
        sourcesEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        listSources.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun selectSource(source: Source) {
        currentSource = source
        settings.lastSourceId = source.id
        val cached = PlaylistRepository.cached(source.id)
        if (cached != null) {
            channels = cached
            libraryStatus.text = "${source.name} · ${cached.size} 个条目 · 本地缓存"
            renderChannels()
        } else {
            channels = emptyList()
            renderChannels()
        }
        showPage(PAGE_LIBRARY, takeFocus = true)
        load(source, force = false)
    }

    private fun refreshAllSources(silent: Boolean = false) {
        val sources = sourceStore.all()
        if (sources.isEmpty()) {
            if (!silent) toast("还没有订阅源，先添加一个")
            return
        }
        if (!silent) toast("正在刷新 ${sources.size} 个源…")
        sources.forEach { source ->
            PlaylistRepository.load(this, source, forceRefresh = true) { result ->
                if (!isFinishing && !isDestroyed) {
                    counts[source.id] = result.channels.size
                    if (source.id == currentSource?.id) {
                        channels = result.channels
                        renderChannels()
                        libraryStatus.text = buildString {
                            append(source.name)
                            append(" · ")
                            append(result.channels.size)
                            append(" 个条目")
                            if (result.error != null) append("  ·  ").append(result.error)
                        }
                    }
                    refreshSourcesPage()
                }
            }
        }
    }

    /**
     * 每天自动更新一次订阅清单：
     * 每次打开 App 检查一次，距上次自动刷新满 24 小时就静默重拉所有源。
     * 这样云端每晚巡检更新的清单，第二天打开就能自动拿到，不用手动点刷新。
     */
    private fun maybeAutoRefresh() {
        if (!settings.autoRefresh) return
        if (sourceStore.all().isEmpty()) return
        val now = System.currentTimeMillis()
        val last = settings.lastAutoRefresh
        // 每次开机都静默拉一次最新清单（10 分钟内重复启动不重复拉）
        if (last > 0L && now - last < 10 * 60 * 1000L) return
        settings.lastAutoRefresh = now
        refreshAllSources(silent = true)
        libraryStatus.text = "正在自动更新订阅清单…"
    }

    private fun openChannel(channel: Channel) {
        val uri = channel.url
        if (!uri.startsWith("http://") && !uri.startsWith("https://") &&
            !uri.startsWith("rtsp://") && !uri.startsWith("rtmp://") &&
            !uri.startsWith("file://") && !uri.startsWith("/")
        ) {
            toast("这个条目不是可播放的地址")
            return
        }
        val list = visibleChannels()
        val index = list.indexOfFirst { it.url == channel.url && it.name == channel.name }
            .let { if (it < 0) 0 else it }
        lastPlayedUrl = channel.url
        PlayerActivity.start(this, channel, list, index)
    }

    // ---------------- 添加 / 删除源 ----------------

    /** 手机扫码添加：电视起局域网配置页，展示二维码，手机提交后自动入库。 */
    private fun showScanDialog() {
        val ip = LanImportServer.localIp()
        if (ip == null) {
            toast("电视还没连上网，先连上 WiFi 或网线再试")
            return
        }
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_scan_add, null)
        val qr = view.findViewById<ImageView>(R.id.scan_qr)
        val addr = view.findViewById<TextView>(R.id.scan_addr)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.scan_title)
            .setView(view)
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        var server: LanImportServer? = null
        server = LanImportServer { url ->
            runOnUiThread {
                if (sourceStore.containsUrl(url)) {
                    toast("这个源已经添加过了")
                } else {
                    val source = sourceStore.add("", url)
                    refreshSourcesPage()
                    selectSource(source)
                    toast("已从手机添加：「${source.name}」")
                }
                try {
                    dialog.dismiss()
                } catch (ignore: Throwable) {
                }
            }
        }
        if (!server.start()) {
            toast("端口被占用了，稍后重试或直接用遥控器输入")
            return
        }
        val page = "http://$ip:${server.port}"
        addr.text = page
        QrUtil.make(page, 720)?.let { qr.setImageBitmap(it) }

        dialog.setOnDismissListener {
            server.stop()
        }
        dialog.show()
    }

    private fun showAddSourceDialog(prefillUrl: String?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_source, null)
        val inputName = view.findViewById<EditText>(R.id.input_name)
        val inputUrl = view.findViewById<EditText>(R.id.input_url)
        if (!prefillUrl.isNullOrBlank()) inputUrl.setText(prefillUrl)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_add_title)
            .setView(view)
            .setPositiveButton(R.string.action_ok, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = inputUrl.text.toString().trim()
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    toast("请填写 http/https 开头的播放列表地址")
                    return@setOnClickListener
                }
                if (sourceStore.containsUrl(url)) {
                    toast("这个源已经添加过了")
                    return@setOnClickListener
                }
                dialog.dismiss()
                val source = sourceStore.add(inputName.text.toString(), url)
                refreshSourcesPage()
                selectSource(source)
            }
            inputUrl.requestFocus()
        }
        dialog.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun confirmDelete(source: Source) {
        AlertDialog.Builder(this)
            .setTitle("删除订阅源")
            .setMessage("确定删除「${source.name}」？\n只删除这条订阅，不影响你原来的播放列表文件。")
            .setPositiveButton("删除") { _, _ ->
                sourceStore.remove(source.id)
                PlaylistRepository.evict(source.id)
                counts.remove(source.id)
                if (currentSource?.id == source.id) {
                    currentSource = sourceStore.all().firstOrNull()
                    settings.lastSourceId = currentSource?.id
                    channels = emptyList()
                    renderChannels()
                    val next = currentSource
                    if (next == null) {
                        libraryStatus.text = ""
                        emptyDesc.text = getString(R.string.empty_library_desc)
                    } else {
                        load(next, force = false)
                    }
                }
                refreshSourcesPage()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("清除播放记录")
            .setMessage("会删掉所有续播进度，播放内容和订阅源不受影响。")
            .setPositiveButton("清除") { _, _ ->
                historyStore.clear()
                toast("播放记录已清除")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 分享进来的链接 ----------------

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val url = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { firstUrl(it) }
            else -> null
        } ?: return

        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        if (sourceStore.containsUrl(clean)) {
            toast("这个源已经添加过了")
            return
        }
        window.decorView.post { showAddSourceDialog(clean) }
    }

    private fun firstUrl(text: String): String? =
        Regex("""https?://[^\s"')<>]+""").find(text)?.value

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PAGE_LIBRARY = 0
        private const val PAGE_SETTINGS = 2
        private const val PAGE_SOURCES = 1

        /** 自动刷新订阅的间隔：1 天 */
        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
