package com.cinebox.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.HistoryStore
import com.cinebox.tv.data.MaintainService
import com.cinebox.tv.data.MaintainStore
import com.cinebox.tv.data.MaintenanceScheduler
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
    private lateinit var maintainStore: MaintainStore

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
    private lateinit var currentSectionTitle: TextView
    private lateinit var btnHdFilter: TextView
    private lateinit var listSources: ListView
    private lateinit var sourcesEmpty: View

    private lateinit var channelAdapter: LibraryAdapter
    private lateinit var sourceAdapter: SourceAdapter
    private var linearSpacing: RecyclerView.ItemDecoration? = null
    private var gridSpacing: RecyclerView.ItemDecoration? = null
    private var movieGridMode = false

    private var currentPage = PAGE_LIBRARY
    private lateinit var sectionBar: android.widget.LinearLayout
    private lateinit var navPanel: View
    private lateinit var navDivider: View
    private lateinit var navToggle: TextView
    private var navOpen = false
    private var lastNavInteraction = 0L
    private val navIdleHandler = Handler(Looper.getMainLooper())
    private val navIdleRunnable = Runnable {
        if (!navOpen) return@Runnable
        val idleMs = SystemClock.elapsedRealtime() - lastNavInteraction
        if (idleMs >= NAV_IDLE_MS) {
            closeNav()
        } else {
            scheduleNavIdle()
        }
    }
    // 启动默认落在卫视频道分组（不是央视、也不是全部平铺）；清单里没有卫视时自动退回全部
    private var selectedSection: String? = ChannelNames.SEC_SAT

    // 冷启动只自动进播放态一次：优先续播上次频道，否则挑一个卫视台
    private var autoplayStarted = false
    /** 从播放器返回主界面时置位：别再自动跳回播放，否则返回键出不来 */
    private var autoPlaySuppressed = false
    private var currentSource: Source? = null
    private var channels: List<Channel> = emptyList()
    private var onlyHd = false   // 由设置里「只看高清」初始化
    private val counts = HashMap<String, Int>()
    /** 上次播放的频道地址：从播放器返回时回到该条目的位置 */
    private var lastPlayedUrl: String? = null
    /** 从播放器主页面板跳过来时要直达的页面；消费一次后清空 */
    private var pendingTargetPage: Int? = null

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

        navLibrary.requestFocus()
        // 从播放器跳过来（带目标页）说明用户是主动回主界面，不自动起播
        autoPlaySuppressed = intent.hasExtra(EXTRA_TARGET_PAGE)
        startInitialLoad(sources)
        autoUpdateOnLaunch()
        // 排每日维护任务；排不上就置 degrade，界面如实显示退化状态
        if (maintainStore.enabled) MaintenanceScheduler.schedule(this)
        handleShareIntent(intent)
        pendingTargetPage = targetPageFromIntent(intent)
        clearCrashIfVersionChanged()
        showLastCrashIfAny()
    }

    /**
     * 启动时的加载只做一次：要么「自动刷新」真正重拉网络，要么普通加载（可能命中本地缓存）。
     * 以前这两条路会同时跑，并发拉两遍、渲染两遍，是启动阶段最不该有的竞态。
     */
    private fun startInitialLoad(sources: List<Source>) {
        if (sources.isEmpty()) {
            emptyDesc.text = getString(R.string.empty_library_desc)
            return
        }
        val now = System.currentTimeMillis()
        val last = settings.lastAutoRefresh
        val due = settings.autoRefresh && (last <= 0L || now - last >= AUTO_REFRESH_MIN_GAP_MS)
        if (due) {
            settings.lastAutoRefresh = now
            currentSource?.let { libraryStatus.text = "正在加载「${it.name}」…" }
            refreshAllSources(silent = true)
        } else {
            val source = currentSource
            if (source == null) {
                emptyDesc.text = getString(R.string.empty_library_desc)
            } else {
                load(source, force = false, takeFocus = false)
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
        if (intent != null) {
            setIntent(intent)
            pendingTargetPage = targetPageFromIntent(intent)
            if (intent.hasExtra(EXTRA_TARGET_PAGE)) autoPlaySuppressed = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (navOpen) scheduleNavIdle()
        // 从播放器回来时，刷新一下列表上的状态（例如进度变化），并回到上次播放的条目
        refreshSourcesPage()
        val target = pendingTargetPage
        if (target != null) {
            // 播放器主页面板直达：落到指定页面并把焦点交给它，不再回滚到上次播放条目
            pendingTargetPage = null
            showPage(target, takeFocus = true)
        } else {
            restoreLastPlayed()
        }
        // 从「允许安装未知应用」设置页回来时，继续没做完的安装
        ApkInstaller.resumePending(
            this,
            onState = { msg -> updateInstallState(msg) },
            onManual = { path, fileName, reason -> showManualInstall(path, fileName, reason) }
        )
        // 后台定时被 ROM 限制时，靠前台补做：距上次维护超过 24 小时就补一轮
        seedUpstreamIfNeeded()
        MaintenanceScheduler.maybeRunFallback(this)
        runCatching {
            runCatching { findViewById<TextView>(R.id.maintain_info)?.text = MaintainService.statusText(this) }
        }
    }

    override fun onPause() {
        super.onPause()
        navIdleHandler.removeCallbacks(navIdleRunnable)
        ApkInstaller.detachListener()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 两级返回的第二级：已回到影匣媒体库列表时再按返回，退出影匣回电视主页；
        // 播放器那一级由 PlayerActivity.goToMain 回到本界面，不在此吞返回键。
        finish()
    }

    /** 安装过程的状态回显：写在「检查结果」那行 + 顶部 Toast（不动「当前版本」行） */
    private fun updateInstallState(text: String) {
        runOnUiThread {
            runCatching {
                findViewById<TextView>(R.id.update_result)?.let {
                    it.text = text
                    it.setTextColor(resources.getColor(R.color.text_secondary))
                }
            }
            toast(text)
        }
    }

    /** 解析跳转目标页：非法/缺失值按无目标处理，留在当前页 */
    private fun targetPageFromIntent(intent: Intent?): Int? {
        val v = intent?.getIntExtra(EXTRA_TARGET_PAGE, -1) ?: return null
        return if (v in PAGE_LIBRARY..PAGE_SETTINGS) v else null
    }

    /** 回到上次播放的频道条目：优先取播放器最近一条历史记录，再退回本次进入时的条目，滚动到位并聚焦 */
    private fun restoreLastPlayed() {        val url = historyStore.recent(1).firstOrNull()?.url ?: lastPlayedUrl ?: return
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
        currentSectionTitle = findViewById(R.id.current_section_title)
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
        lastNavInteraction = SystemClock.elapsedRealtime()
        navPanel.visibility = View.VISIBLE
        navDivider.visibility = View.VISIBLE
        navToggle.text = "›"
        navLibrary.requestFocus()
        scheduleNavIdle()
    }

    private fun closeNav() {
        if (!navOpen) return
        navOpen = false
        navIdleHandler.removeCallbacks(navIdleRunnable)
        navPanel.visibility = View.GONE
        navDivider.visibility = View.GONE
        navToggle.text = "‹"
        when (currentPage) {
            PAGE_LIBRARY -> if (channelAdapter.itemCount > 0) grid.requestFocus()
            PAGE_SOURCES -> if (listSources.count > 0) listSources.requestFocus()
            else -> navToggle.requestFocus()
        }
    }

    private fun scheduleNavIdle() {
        navIdleHandler.removeCallbacks(navIdleRunnable)
        val elapsed = SystemClock.elapsedRealtime() - lastNavInteraction
        val delay = (NAV_IDLE_MS - elapsed).coerceAtLeast(0L)
        navIdleHandler.postDelayed(navIdleRunnable, delay)
    }

    private fun noteNavInteraction() {
        lastNavInteraction = SystemClock.elapsedRealtime()
    }

    private fun resetNavIdle() {
        if (navOpen) {
            noteNavInteraction()
            scheduleNavIdle()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // DOWN / UP / 长按重复事件都算操作；连续按遥控器时不断重置 5 秒计时。
        resetNavIdle()
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        resetNavIdle()
    }

    private fun setupGrid() {
        channelAdapter = LibraryAdapter { channel -> openChannel(channel) }

        grid.layoutManager = LinearLayoutManager(this)
        grid.adapter = channelAdapter
        grid.itemAnimator = null
        grid.setHasFixedSize(false)
        val density = resources.displayMetrics.density
        val ls = LibraryAdapter.Spacing(1, (16 * density).toInt(), (10 * density).toInt())
        linearSpacing = ls
        // 电影卡片自身已有 6dp 外边距，这里纵向装饰置 0，避免行间距叠加过大
        gridSpacing = LibraryAdapter.Spacing(gridColumns(), (8 * density).toInt(), 0)
        grid.addItemDecoration(ls)

        // 窗口宽度变化（如分屏/外接显示）时重算电影网格列数；卡片自身 margin 已提供间距
        grid.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (movieGridMode) {
                val lm = grid.layoutManager as? GridLayoutManager
                val cols = gridColumns()
                if (lm != null && lm.spanCount != cols) lm.spanCount = cols
            }
        }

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
        val filtered = if (section == null) base else base.filter { ChannelNames.section(it) == section }
        return filtered.sortedWith(
            compareBy<Channel> { ChannelNames.sectionRank(ChannelNames.section(it)) }
                .thenBy { ChannelNames.channelOrder(it).first }
                .thenBy { ChannelNames.channelOrder(it).second }
                .thenByDescending { Quality.of(it).rank }
        )
    }

    /** 电影分区用多列方块网格，其它分区保持单列文字行；切换时只在模式变化时重建布局 */
    private fun applyLayoutMode(movie: Boolean) {
        if (movie == movieGridMode) return
        movieGridMode = movie
        if (movie) {
            linearSpacing?.let { grid.removeItemDecoration(it) }
            gridSpacing?.let { grid.addItemDecoration(it) }
            grid.layoutManager = GridLayoutManager(this, gridColumns())
            channelAdapter.setCardMode(true)
        } else {
            gridSpacing?.let { grid.removeItemDecoration(it) }
            linearSpacing?.let { grid.addItemDecoration(it) }
            grid.layoutManager = LinearLayoutManager(this)
            channelAdapter.setCardMode(false)
        }
    }

    /** 电影方块列数：按可用宽度，每块约 150dp，限制 3~6 列 */
    private fun gridColumns(): Int {
        val width = grid.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val minCard = (150 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        return (width / minCard).coerceIn(3, 6)
    }

    /** 顶部当前分区标签，让“点了哪个分类、右侧是哪组”一目了然 */
    private fun updateCurrentSectionTitle(count: Int) {
        val sec = selectedSection
        if (sec == null) {
            currentSectionTitle.visibility = View.GONE
        } else {
            currentSectionTitle.visibility = View.VISIBLE
            currentSectionTitle.text = "$sec · $count 个频道"
        }
    }

    /** 切换分区后归零滚动并把焦点移到该组第一个频道，避免停留在上一组的中下部 */
    private fun focusFirstChannel() {
        // 先取消旧列表的焦点，防止 RecyclerView 复用旧 View 后焦点仍停在上一个分区。
        grid.clearFocus()
        grid.post {
            val first = channelAdapter.firstChannelPosition()
            android.util.Log.i(
                "CineBoxSection",
                "focus post section=$selectedSection first=$first " +
                    "childCount=${grid.childCount} layout=${grid.layoutManager?.javaClass?.simpleName}"
            )
            if (first < 0) {
                grid.requestFocus()
                return@post
            }
            // 先立即归零，再在布局完成后做一次，避免 submit 后布局尚未完成导致停在旧位置。
            grid.scrollToPosition(first)
            grid.post {
                grid.scrollToPosition(first)
                val holder = grid.findViewHolderForAdapterPosition(first)
                android.util.Log.i(
                    "CineBoxSection",
                    "focus second pass first=$first holder=${holder != null} " +
                        "focused=${grid.findFocus()?.javaClass?.simpleName}"
                )
                if (holder != null) {
                    holder.itemView.requestFocus()
                } else {
                    grid.requestFocus()
                }
            }
        }
    }

    /**
     * 分类切换的统一入口。
     * moveFocus=true：遥控器确认/点击后把焦点交给右侧首项；
     * moveFocus=false：只是焦点在左侧分类上移动，右侧列表联动刷新，焦点仍留在左侧。
     */
    private fun selectSection(section: String?, moveFocus: Boolean = true) {
        val target = section
        if (target != null && target !in ChannelNames.KNOWN_SECTIONS) {
            android.util.Log.w("CineBoxSection", "unknown section clicked: $target")
            return
        }
        val changed = selectedSection != target
        android.util.Log.i(
            "CineBoxSection",
            "select section=$target moveFocus=$moveFocus changed=$changed before=$selectedSection " +
                "channels=${channels.size} visible=${visibleChannels().size} adapter=${channelAdapter.itemCount}"
        )
        if (changed) {
            selectedSection = target
            onlyHd = false
            renderHdFilter()
            renderChannels()
            grid.scrollToPosition(0)
            if (moveFocus) {
                focusFirstChannel()
            } else {
                restoreSectionFocus(target)
            }
        } else if (!moveFocus) {
            restoreSectionFocus(target)
        }
        android.util.Log.i(
            "CineBoxSection",
            "after section=$selectedSection visible=${visibleChannels().size} " +
                "adapter=${channelAdapter.itemCount} first=${channelAdapter.firstChannelPosition()} " +
                "title=${currentSectionTitle.text}"
        )
    }

    private fun sectionTag(section: String?): String =
        "section:${section ?: "__all__"}"

    private fun restoreSectionFocus(section: String?) {
        val tag = sectionTag(section)
        sectionBar.post {
            val view = sectionBar.findViewWithTag<View>(tag)
            if (view != null) view.requestFocus()
        }
    }

    /** 媒体库统一出口：过滤与空状态只维护一份逻辑 */
    private fun renderChannels() {
        val list = visibleChannels()
        applyLayoutMode(
            selectedSection == ChannelNames.SEC_MOVIE ||
                selectedSection == ChannelNames.SEC_STAR_MOVIES
        )
        channelAdapter.submit(list, withHeader = false)
        android.util.Log.i(
            "CineBoxSection",
            "render section=$selectedSection input=${channels.size} filtered=${list.size} " +
                "adapter=${channelAdapter.itemCount} first=${channelAdapter.firstChannelPosition()} " +
                "firstName=${list.firstOrNull()?.name}"
        )
        // 分区条是动态建的，出问题也不能把整个列表带崩
        runCatching { renderSections() }.onFailure { t ->
            CrashLog.save(application as android.app.Application, Thread.currentThread(), t)
            libraryStatus.text = "分区列出错：${t.javaClass.simpleName}: ${t.message}"
        }
        updateCurrentSectionTitle(list.size)

        emptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        if (list.isEmpty()) {
            emptyDesc.text = when {
                channels.isEmpty() -> getString(R.string.empty_library_desc)
                onlyHd -> "这个源里没有标注高清的频道，关掉「只看高清」可以看全部 ${channels.size} 个"
                selectedSection != null -> "「$selectedSection」分类下暂时没有可播放频道，可稍后刷新订阅源或关闭「只看高清」"
                else -> getString(R.string.empty_library_desc)
            }
        }
    }

    private fun sectionLabel(section: String): String = ChannelNames.sectionLabel(section)

    /** 左侧分区竖列：全部 / 央视 / 卫视 / 地方台 / 海南 / 港澳台 / 海外 / 其它 */
    private fun renderSections() {
        val counts = LinkedHashMap<String, Int>()
        channels.forEach {
            val sec = ChannelNames.section(it)
            counts[sec] = (counts[sec] ?: 0) + 1
        }
        // 选中的内置分区即使当前没有频道也保留在左侧（显示 0），避免高亮被静默重置、
        // 右侧却停在空态/其它分类的不一致；只有未知分区才回退到“全部”
        val sel = selectedSection
        if (sel != null && !ChannelNames.isKnownSection(sel)) {
            selectedSection = null
        }
        val ordered = ChannelNames.KNOWN_SECTIONS
            .filter { it != ChannelNames.SEC_FAV }
            .plus(counts.keys.filter { it !in ChannelNames.KNOWN_SECTIONS })
            .distinct()
            .sortedBy { ChannelNames.sectionRank(it) }

        val entries = ArrayList<Pair<String?, String>>()
        entries.add(Pair(null, "全部"))
        ordered.forEach { entries.add(Pair(it, sectionLabel(it))) }

        // 焦点在分类之间移动时只更新文字/高亮，不重建整列。重建会让旧 View 失焦、
        // 新 View 再 post 抢焦，电视遥控器上容易出现“分类变了但列表没跟上/焦点丢失”。
        val existing = (0 until sectionBar.childCount).mapNotNull {
            sectionBar.getChildAt(it) as? TextView
        }
        val structureSame = existing.size == entries.size &&
            entries.indices.all { i -> existing[i].tag == sectionTag(entries[i].first) }

        if (!structureSame) {
            sectionBar.removeAllViews()
            entries.forEach { (key, name) ->
                sectionBar.addView(createSectionView(key, name, counts[key] ?: 0))
            }
        } else {
            entries.forEachIndexed { i, (key, name) ->
                val tv = existing[i]
                val count = if (key == null) channels.size else (counts[key] ?: 0)
                tv.text = if (count > 0) "$name $count" else "$name 0"
                paintSectionView(tv, key)
            }
        }
    }

    private fun createSectionView(key: String?, name: String, count: Int): TextView {
        val density = resources.displayMetrics.density
        val tv = TextView(this)
        tv.text = if (count > 0) "$name $count" else "$name 0"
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
        tv.tag = sectionTag(key)
        tv.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            paintSectionView(tv, key)
            // 焦点在左侧分类间移动时，右侧列表立即联动；不把焦点抢到右侧
            if (hasFocus) selectSection(key, false)
        }
        tv.setOnClickListener {
            android.util.Log.i(
                "CineBoxSection",
                "section view clicked key=$key text=${tv.text} active=${selectedSection == key}"
            )
            // 遥控器确认/点击后切到该组，并把焦点交给右侧首项
            selectSection(key, true)
        }
        TvFocus.attach(tv)
        paintSectionView(tv, key)
        return tv
    }

    private fun paintSectionView(tv: TextView, key: String?) {
        val active = selectedSection == key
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

        // ---- 源自动维护 ----
        maintainStore = MaintainStore(this)
        val rowMaintain = findViewById<View>(R.id.row_maintain)
        val maintainState = findViewById<TextView>(R.id.maintain_state)
        val maintainInfo = findViewById<TextView>(R.id.maintain_info)
        refreshMaintainUi(maintainState, maintainInfo)
        rowMaintain.setOnClickListener {
            maintainStore.enabled = !maintainStore.enabled
            if (maintainStore.enabled) {
                MaintenanceScheduler.schedule(this)
            } else {
                MaintenanceScheduler.cancel(this)
            }
            refreshMaintainUi(maintainState, maintainInfo)
        }
        TvFocus.attach(rowMaintain)

        val rowUpstream = findViewById<View>(R.id.row_upstream)
        rowUpstream.setOnClickListener { showUpstreamDialog(maintainInfo) }
        TvFocus.attach(rowUpstream)
        findViewById<TextView>(R.id.upstream_state)?.let { tv ->
            val n = maintainStore.upstreams.size
            tv.text = if (n == 0) getString(R.string.settings_upstream_desc)
            else "$n 个上游清单，点击编辑"
        }

        val rowUpdate = findViewById<View>(R.id.row_update)
        val updateState = findViewById<TextView>(R.id.update_state)
        val updateResult = findViewById<TextView>(R.id.update_result)
        // 「当前版本」和「检查结果」分两行，版本号不再被当成检查结果
        // 1.9.4 为在线更新验证版：版本行加可见标记，便于一眼确认装的是新包
        updateState.text = "当前版本 v" + UpdateChecker.currentName(this) + "（在线更新验证版）"
        TvFocus.attach(rowUpdate)
        val doCheck = {
            updateResult.setTextColor(resources.getColor(R.color.text_secondary))
            updateResult.text = "检查中…（最多等 12 秒）"
            checkUpdate { text, ok ->
                updateResult.setTextColor(
                    resources.getColor(if (ok) R.color.accent else R.color.text_secondary)
                )
                updateResult.text = text
            }
        }
        rowUpdate.setOnClickListener { doCheck() }

        // 独立的「重新检查」入口：不必重开电视，也不用把整张卡片当按钮
        val rowRecheck = findViewById<View>(R.id.row_recheck)
        if (rowRecheck != null) {
            TvFocus.attach(rowRecheck)
            rowRecheck.setOnClickListener { doCheck() }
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
            UpdateChecker.fetchDetailed { out ->
                val info = out.info
                val result = findViewById<TextView>(R.id.update_result) ?: return@fetchDetailed
                runOnUiThread {
                    when {
                        info == null -> {
                            // 自动检查失败也如实写在设置页，但不用弹窗打扰
                            result.text = "自动检查失败：${out.describe()}"
                            result.setTextColor(resources.getColor(R.color.text_secondary))
                        }
                        info.versionCode > UpdateChecker.currentCode(this) -> {
                            result.text = "发现 v${info.versionName}（来源 ${out.source}），正在后台下载…"
                            result.setTextColor(resources.getColor(R.color.accent))
                            startDownload(info)
                        }
                        else -> {
                            result.text = "已是最新（检查到 v${info.versionName}，来源 ${out.source}）"
                            result.setTextColor(resources.getColor(R.color.text_secondary))
                        }
                    }
                }
            }
        }, 2500)
    }

    private fun startDownload(info: UpdateChecker.Info) {
        toast("发现新版本 v${info.versionName}，正在下载…")
        setUpdateTitle("下载更新包")
        val result = runCatching { findViewById<TextView>(R.id.update_result) }.getOrNull()
        UpdateChecker.download(
            this,
            info,
            { p ->
                // 下载进度百分比直接写在设置页那一行
                if (p >= 0 && p % 5 == 0) runOnUiThread {
                    toast("更新下载中…$p%")
                }
                runOnUiThread {
                    runCatching {
                        result?.text = if (p >= 0) "正在下载更新 $p%" else "正在下载更新…"
                        result?.setTextColor(resources.getColor(R.color.accent))
                    }
                }
            }
        ) { apk, error ->
            runOnUiThread {
                if (apk == null) {
                    val msg = "下载失败：${error ?: "未知原因"}"
                    toast("更新下载失败，稍后可在设置里重试")
                    runCatching {
                        result?.text = msg
                        result?.setTextColor(resources.getColor(R.color.text_secondary))
                    }
                    return@runOnUiThread
                }
                runCatching {
                    result?.text = "安装包已下载到 ${apk.displayPath}"
                    result?.setTextColor(resources.getColor(R.color.accent))
                }
                ApkInstaller.install(
                    this,
                    apk,
                    onState = { msg ->
                        updateInstallState(msg)
                        runCatching {
                            result?.text = msg
                            result?.setTextColor(resources.getColor(R.color.text_secondary))
                        }
                    },
                    onManual = { path, fileName, reason -> showManualInstall(path, fileName, reason) }
                )
            }
        }
    }

    /** 检测/下载到新版本时，把入口标题改成「下载更新包」，不再承诺自动安装 */
    private fun setUpdateTitle(text: String) {
        runCatching {
            findViewById<TextView>(R.id.row_update_title)?.text = text
        }
    }

    /**
     * 手动安装指引：这台 ROM 把本包拉黑、且不一定有安装界面可用，
     * 所以必须把「包在哪、怎么装」用大字摊在屏幕上，而不是一个一闪而过的 Toast。
     */
    private fun showManualInstall(path: String, fileName: String, reason: String) {
        if (isFinishing || isDestroyed) return
        runCatching { findViewById<TextView>(R.id.update_result)?.text = "安装包已下载到 $path" }
        val view = layoutInflater.inflate(R.layout.dialog_manual_install, null)
        view.findViewById<TextView>(R.id.manual_path).text = path
        view.findViewById<TextView>(R.id.manual_hint).text =
            "请打开电视的「文件管理」，进入 Download 文件夹，点 $fileName 安装。"
        view.findViewById<TextView>(R.id.manual_reason).text =
            if (reason.isBlank()) "" else "（系统未弹出安装界面：$reason）"
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("知道了", null)
            .create()
        dialog.setOnShowListener {
            runCatching {
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    ?.setTextColor(resources.getColor(R.color.accent_cyan))
            }
        }
        dialog.show()
        runCatching {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
    }

    /** 手动检查：有新版本直接下载安装，没有则回显"已是最新"，失败则给具体原因 */
    private fun checkUpdate(state: (String, Boolean) -> Unit) {
        UpdateChecker.fetchDetailed { out ->
            runOnUiThread {
                val info = out.info
                if (info == null) {
                    // 检查失败必须说清楚原因，不能只显示当前版本号让人以为没新版本
                    state(out.describe(), false)
                    return@runOnUiThread
                }
                if (info.versionCode > UpdateChecker.currentCode(this)) {
                    state("发现 v${info.versionName}（来源 ${out.source}），开始下载…", true)
                    startDownload(info)
                } else {
                    state("已是最新（检查到 v${info.versionName}，来源 ${out.source}）", true)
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

    private fun withBuiltinStarRotations(base: List<Channel>): List<Channel> {
        // 明星轮播是应用内置入口，不依赖订阅源是否包含这些频道。
        // 同一明星的多个入口合并成一个频道的多地址；播放器主地址失败后自动切换。
        // 同名频道已存在时保留源内地址，避免覆盖订阅源。
        val grouped = LinkedHashMap<String, MutableList<Triple<String, String, String>>>()
        ChannelNames.STAR_ROTATION_CHANNELS.forEach { item ->
            grouped.getOrPut(item.first.removeSuffix("备用").removeSuffix("备用2")) { mutableListOf() }.add(item)
        }
        val existingNames = base.map { it.name }.toHashSet()
        val builtinStars = grouped.entries.mapNotNull { (baseName, entries) ->
            if (baseName in existingNames) return@mapNotNull null
            val primary = entries.first()
            Channel(
                name = baseName,
                url = primary.second,
                urls = entries.drop(1).map { it.second },
                urlLabels = entries.map { it.first },
                group = ChannelNames.SEC_STAR_MOVIES,
                sourceName = "影匣内置明星轮播"
            )
        }
        return base + builtinStars
    }

    private fun onSourceLoaded(
        source: Source,
        result: PlaylistRepository.FetchResult,
        takeFocus: Boolean
    ) {
        currentSource = source
        // 过一遍自动维护：合并自动抓到的频道、按健康度重排地址、标记暂不可用
        channels = withBuiltinStarRotations(MaintainService.decorate(this, result.channels))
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
        android.util.Log.i(
            "CineBoxSection",
            "source loaded source=${source.name} raw=${result.channels.size} " +
                "decorated=${channels.size} selected=$selectedSection"
        )
        // 渲染失败不能连累整个 App：记下堆栈并把异常摊在界面上，方便定位
        try {
            renderChannels()
            if (result.channels.isNotEmpty() && takeFocus && currentPage == PAGE_LIBRARY) {
                grid.requestFocus()
            }
            refreshSourcesPage()
            autoPlayEntryChannel()
        } catch (t: Throwable) {
            CrashLog.save(application as android.app.Application, Thread.currentThread(), t)
            libraryStatus.text = "显示频道列表出错：${t.javaClass.simpleName}: ${t.message}"
            showErrorDialog("显示频道列表出错", t)
        }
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
            libraryStatus.text = "${source.name} · ${channels.size} 个条目 · 本地缓存"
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
                        channels = withBuiltinStarRotations(
                            MaintainService.decorate(this@MainActivity, result.channels)
                        )
                        renderChannels()
                        libraryStatus.text = buildString {
                            append(source.name)
                            append(" · ")
                            append(result.channels.size)
                            append(" 个条目")
                            if (result.error != null) append("  ·  ").append(result.error)
                        }
                        // 冷启动走自动刷新这条路时，就绪后同样直接进播放，不先停在媒体库
                        autoPlayEntryChannel()
                    }
                    refreshSourcesPage()
                }
            }
        }
    }

    private fun openChannel(channel: Channel) {
        android.util.Log.i(
            "CineBoxSection",
            "channel clicked name=${channel.name} section=${ChannelNames.section(channel)} " +
                "selected=$selectedSection url=${channel.url}"
        )
        val uri = channel.url
        if (!uri.startsWith("http://") && !uri.startsWith("https://") &&
            !uri.startsWith("rtsp://") && !uri.startsWith("rtmp://") &&
            !uri.startsWith("file://") && !uri.startsWith("content://") && !uri.startsWith("/")
        ) {
            toast("这个条目不是可播放的地址")
            return
        }
        // 播放器选单与切台按完整清单分组，避免只带当前分区导致分类栏缺失
        enterPlayer(channel, channels)
    }

    private fun enterPlayer(channel: Channel, list: List<Channel>) {
        val index = list.indexOfFirst { it.url == channel.url && it.name == channel.name }
            .let { if (it < 0) 0 else it }
        lastPlayedUrl = channel.url
        PlayerActivity.start(this, channel, list, index)
    }

    /** 冷启动自动进播放态：优先续播上次频道，否则挑第一个卫视台；只触发一次 */
    private fun autoPlayEntryChannel() {
        if (autoplayStarted || autoPlaySuppressed) return
        if (channels.isEmpty()) return
        autoplayStarted = true
        val historyUrl = historyStore.recent(1).firstOrNull()?.url
        val target = channels.firstOrNull { it.url == historyUrl && it.url.isNotBlank() && !it.unavailable }
            ?: channels.firstOrNull {
                ChannelNames.section(it) == ChannelNames.SEC_SAT && it.url.isNotBlank() && !it.unavailable
            }
            ?: channels.firstOrNull { it.url.isNotBlank() && !it.unavailable }
        if (target == null) return
        android.util.Log.i(
            "CineBoxSection",
            "autoplay target=${target.name} section=${ChannelNames.section(target)} selected=$selectedSection"
        )
        window.decorView.post {
            if (!isFinishing && !isDestroyed) enterPlayer(target, channels)
        }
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

    // ---------------- 源自动维护 ----------------

    private fun refreshMaintainUi(state: TextView, info: TextView) {
        val on = maintainStore.enabled
        state.text = if (on) "开启" else "关闭"
        state.setTextColor(resources.getColor(if (on) R.color.accent else R.color.text_secondary))
        info.text = MaintainService.statusText(this)
        findViewById<TextView>(R.id.upstream_state)?.let { tv ->
            val n = maintainStore.upstreams.size
            tv.text = if (n == 0) getString(R.string.settings_upstream_desc) else "$n 个上游清单，点击编辑"
        }
    }

    /** 上游清单地址编辑：一行一个，保存后立即生效 */
    private fun showUpstreamDialog(info: TextView) {
        val density = resources.displayMetrics.density
        val edit = android.widget.EditText(this).apply {
            setText(maintainStore.upstreams.joinToString("\n"))
            setTextColor(resources.getColor(R.color.text_primary))
            setHint("https://…/playlist.m3u")
            setHintTextColor(resources.getColor(R.color.text_secondary))
            setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (12 * density).toInt())
            minLines = 5
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val wrapper = android.widget.FrameLayout(this).apply {
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
            addView(
                edit,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.settings_upstream))
            .setView(wrapper)
            .setPositiveButton("保存") { _, _ ->
                val list = edit.text.toString()
                    .split('\n', ',', ' ')
                    .map { it.trim() }
                    .filter { it.startsWith("http") }
                maintainStore.upstreams = list
                maintainStore.upstreamSeeded = true
                toast("已保存 ${list.size} 个上游清单，下次维护时生效")
                refreshMaintainUi(findViewById(R.id.maintain_state), info)
            }
            .setNegativeButton("取消", null)
            .setNeutralButton("清空") { _, _ ->
                maintainStore.upstreams = emptyList()
                maintainStore.upstreamSeeded = true
                refreshMaintainUi(findViewById(R.id.maintain_state), info)
            }
            .show()
    }

    /** 首次启用时把当前订阅地址带进上游清单，用户可再增删 */
    private fun seedUpstreamIfNeeded() {
        if (maintainStore.upstreamSeeded) return
        // 还没有可用订阅地址时先不落标记，等真正有源了再带入
        val url = currentSource?.url?.takeIf { it.isNotBlank() } ?: return
        maintainStore.upstreamSeeded = true
        if (maintainStore.upstreams.isEmpty()) maintainStore.upstreams = listOf(url)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /** 出错时把异常摊在屏幕上（电视上拿不到 logcat，只能靠这个） */
    private fun showErrorDialog(title: String, error: Throwable) {
        val sw = java.io.StringWriter()
        error.printStackTrace(java.io.PrintWriter(sw))
        val detail = buildString {
            append(error.javaClass.name).append(": ").append(error.message).append("\n\n")
            append(sw.toString().lineSequence().take(18).joinToString("\n"))
            append("\n\n记录文件：\n").append(CrashLog.location(application as android.app.Application))
        }
        runCatching {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(detail)
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    /**
     * 覆盖安装或版本号变化时，在读取崩溃日志之前主动清掉旧 crash-last.txt。
     * 否则 1.9.4 那次被 ROM 拉黑的残留堆栈会一直挂着，每次启动都被旧日志误导成"又崩了"。
     * 同一版本内再次启动则保留日志，真实崩溃仍然能在下次启动时看到。
     */
    private fun clearCrashIfVersionChanged() {
        runCatching {
            val app = application as android.app.Application
            val prefs = getSharedPreferences("cinebox_crash", MODE_PRIVATE)
            val lastCode = prefs.getInt("last_version_code", -1)
            val nowCode = UpdateChecker.currentCode(this)
            if (lastCode != nowCode) {
                CrashLog.clear(app)
                prefs.edit().putInt("last_version_code", nowCode).apply()
            }
        }
    }

    /** 上次运行崩过的话，启动时把堆栈直接显示出来 */
    private fun showLastCrashIfAny() {
        val app = application as android.app.Application
        val text = CrashLog.read(app) ?: return
        CrashLog.clear(app)
        val detail = buildString {
            append(text.lineSequence().take(20).joinToString("\n"))
            append("\n\n记录文件：\n").append(CrashLog.location(app))
        }
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("上次运行出错了")
                .setMessage(detail)
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    companion object {
        /** 播放器主页面板跳转主界面时携带的目标页 extra */
        const val EXTRA_TARGET_PAGE = "extra_target_page"
        const val PAGE_LIBRARY = 0
        const val PAGE_SOURCES = 1
        const val PAGE_SETTINGS = 2

        /** 自动刷新订阅的间隔：1 天 */
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        /** 10 分钟内重复启动不重复拉取 */
        private const val AUTO_REFRESH_MIN_GAP_MS = 10L * 60L * 1000L

        /** 右侧导航卡片 5 秒无操作自动收回 */
        private const val NAV_IDLE_MS = 5_000L
    }
}
