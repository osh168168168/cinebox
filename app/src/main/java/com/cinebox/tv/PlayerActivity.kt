package com.cinebox.tv

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.util.TypedValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.HistoryStore
import com.cinebox.tv.data.Quality
import com.cinebox.tv.data.MaintainService
import com.cinebox.tv.data.PlaybackGuard
import com.cinebox.tv.data.PlaylistRepository
import com.cinebox.tv.data.SourceStore
import com.cinebox.tv.data.SettingsStore
import com.cinebox.tv.ui.TvFocus

class PlayerActivity : Activity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var historyStore: HistoryStore
    private lateinit var settings: SettingsStore
    /** 由桌面图标直启（不是在媒体库里点台进播放） */
    private var bootMode = false
    private var goingToMain = false

    private lateinit var topBar: View
    private lateinit var controlBar: View
    private lateinit var seekBar: SeekBar
    private lateinit var timeCurrent: TextView
    private lateinit var timeTotal: TextView
    private lateinit var playButton: TextView
    private lateinit var ccButton: TextView
    private lateinit var aspectButton: TextView
    private lateinit var errorView: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var controlsVisible = true
    private var lastControlsInteraction = 0L
    private var lastMenuInteraction = 0L
    private var subtitlesEnabled = true
    private var aspectMode = 0
    private var pendingResumeMs = 0L
    private var url = ""
    private var retryCount = 0
    private var title = ""
    /** 同一频道的全部地址，按画质从高到低排序后自动尝试 */
    private val urls = ArrayList<String>()
    /** 与 [urls] 一一对应的地址原始名称（可能带画质标记） */
    private val urlLabels = ArrayList<String>()
    private var urlIndex = 0

    /** 每次真正开始一次播放尝试 +1，用于让上一轮延迟回调失效（手动切源/换台/重试后不再误触发） */
    private var playGeneration = 0L
    /** 一次失败处理（重试/切源/补源）进行中，避免错误回调与卡顿看门狗重复触发 */
    private var failureHandling = false
    /** 用户主动暂停时不做卡顿判定 */
    private var userPaused = false
    /** 是否曾经真正播放起来过：起播阶段给更宽松的判定时间，避免误杀慢加载 */
    private var hasPlayed = false
    private var lastPosMs = -1L
    private var lastBufMs = -1L
    private var stallSinceMs = 0L
    private var stallHandled = false

    private var sourceButton: TextView? = null

    /** 底部控制栏按钮集合：焦点落在这些按钮上时，方向键只在栏内移动，不切台、不拖动进度 */
    private val controlButtonIds = setOf(
        R.id.btn_play, R.id.btn_back10, R.id.btn_fwd10, R.id.btn_cc, R.id.btn_aspect,
        R.id.btn_switch_source, R.id.btn_prev_channel, R.id.btn_next_channel,
        R.id.btn_channel_list, R.id.btn_home
    )
    private var sourceDialog: Dialog? = null

    /** 当前可切台的清单（与媒体库当前分区/全部列表一致），跨频道切台按此顺序 */
    private val playlist = ArrayList<Channel>()
    private var currentIndex = 0

    private var menuDialog: Dialog? = null
    private var channelAdapter: ChannelAdapter? = null
    private var menuSections: List<Pair<String, List<Channel>>> = emptyList()
    /** 再次呼出时记住上次所在分类，不回到顶部或央视 */
    private var menuSection: String? = null
    private var menuRail: LinearLayout? = null
    private var menuList: RecyclerView? = null
    private var sectionLabels = mutableListOf<TextView>()

    /** 主页快捷面板 overlay：常驻根布局的 View，默认 GONE，按 MENU / 主页按钮显隐 */
    private var navOverlay: View? = null

    private val hideRunnable = Runnable {
        if (seekBar.hasFocus()) return@Runnable
        // 节目菜单是独立窗口；菜单显示期间不要让底层控制条抢收。
        if (menuDialog?.isShowing == true) {
            scheduleHide()
            return@Runnable
        }
        val idleMs = SystemClock.elapsedRealtime() - lastControlsInteraction
        if (idleMs >= CONTROLS_AUTO_HIDE_MS) {
            hideControls()
        } else {
            scheduleHide()
        }
    }
    private val titleHideRunnable = Runnable { topBar.visibility = View.INVISIBLE }
    private val menuIdleRunnable = Runnable {
        val dialog = menuDialog?.takeIf { it.isShowing } ?: return@Runnable
        val idleMs = SystemClock.elapsedRealtime() - lastMenuInteraction
        if (idleMs >= MENU_IDLE_MS) {
            dialog.dismiss()
        } else {
            scheduleMenuIdle()
        }
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (::player.isInitialized) {
                updateProgressUi()
                detectStall()
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

        // 桌面图标直启：launcher 的 ACTION_MAIN 不带任何播放参数，等同于「直接进播放」。
        // 从本地清单解析出要播的台，跳过媒体库列表直接出画面。
        val hasPlayExtras = intent.hasExtra(EXTRA_CHANNELS) ||
            intent.hasExtra(EXTRA_URL) || intent.hasExtra(EXTRA_URLS)
        val fromLauncher = intent.action == Intent.ACTION_MAIN || !hasPlayExtras
        bootMode = intent.getBooleanExtra(EXTRA_BOOT, false) || fromLauncher
        if (bootMode && !hasPlayExtras) {
            if (!resolveBootPlaylist()) {
                goToMain(MainActivity.PAGE_LIBRARY)
                return
            }
        }

        @Suppress("DEPRECATION")
        playlist.addAll(intent.getSerializableExtra(EXTRA_CHANNELS) as? ArrayList<Channel> ?: arrayListOf())
        currentIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, (playlist.size - 1).coerceAtLeast(0))

        if (playlist.isEmpty()) {
            // 兜底：老调用方式只给单个地址
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            val rawUrls = intent.getStringArrayListExtra(EXTRA_URLS)?.filter { it.isNotBlank() }
            if (!rawUrls.isNullOrEmpty()) {
                urls.addAll(rawUrls)
                val labels = intent.getStringArrayListExtra(EXTRA_URL_LABELS)
                rawUrls.forEachIndexed { i, _ ->
                    urlLabels.add(
                        labels?.getOrNull(i)?.takeIf { it.isNotBlank() }
                            ?: if (i == 0) title else ""
                    )
                }
            }
            if (urls.isEmpty()) {
                intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }?.let {
                    urls.add(it)
                    urlLabels.add(title)
                }
            }
            applyQualityOrder()
            urlIndex = 0
            url = urls.firstOrNull().orEmpty()
            if (url.isEmpty()) { finish(); return }
        } else {
            loadChannel(playlist[currentIndex])
        }

        setContentView(R.layout.activity_player)
        bindViews()

        historyStore = HistoryStore(this)
        settings = SettingsStore(this)

        findViewById<TextView>(R.id.title_text).text = title

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        // 1.9.18：彻底移除应用内 PCM 增益处理器，音轨交给系统原生解码和音量通路。
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setSeekBackIncrementMs(SEEK_STEP_MS)
            .setSeekForwardIncrementMs(SEEK_STEP_MS)
            .build()

        playerView.player = player
        playerView.useController = false
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

        if (settings.autoResume) {
            pendingResumeMs = historyStore.recordOf(url)?.positionMs ?: 0L
        }

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        errorView.visibility = View.GONE
                        applyPendingResume()
                        updateProgressUi()
                    }
                    Player.STATE_ENDED -> {
                        historyStore.save(url, title, 0L, 0L)
                        toast("播放结束")
                    }
                }
                updatePlayButton()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlayButton()
                if (isPlaying) {
                    // 真正播起来了：解除失败/卡顿状态，重置看门狗基线
                    hasPlayed = true
                    failureHandling = false
                    stallHandled = false
                    stallSinceMs = 0L
                    lastPosMs = player.currentPosition
                    lastBufMs = player.bufferedPosition
                    // 能正常播放就清掉失败计数，解除「暂不可用」
                    MaintainService.reportChannelOk(this@PlayerActivity, title, url)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val behindLive = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                val ioProblem = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    behindLive
                // 直播源滚动窗口已越过（behind live window）：旧续播位置是诱因，清空续播位置，
                // 回到直播边缘重试，不再按旧位置 seek；随后照旧走备用地址 / 自动维护补充源切换。
                if (behindLive) pendingResumeMs = 0L
                val message = when {
                    behindLive -> "直播源窗口已移动，正在回到直播边缘重试…"
                    ioProblem -> "连接不稳定，正在快速重试…"
                    else -> "播放出错，正在切换备用源…"
                }
                handlePlaybackFailure(message, canRetry = ioProblem, errorCodeName = error.errorCodeName)
            }
        })

        playCurrent()

        playerView.requestFocus()
        showControls()
        handler.post(progressTicker)
    }

    override fun onResume() {
        super.onResume()
        PlaybackGuard.playing = true
    }

    override fun onStop() {
        super.onStop()
        PlaybackGuard.playing = false
        saveProgress()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        menuDialog?.dismiss()
        sourceDialog?.dismiss()
        hideQuickNav()
        if (::player.isInitialized) player.release()
    }

    // ---------------- 频道 / 切台 ----------------

    private fun loadChannel(channel: Channel) {
        urls.clear()
        urlLabels.clear()

        // 旧缓存/旧清单可能把同一频道拆成不同名称或不同分组。播放时再按规范键
        // 从当前完整清单里归并一次，确保“切换源”能显示全部真实备用地址。
        val canonical = ChannelNames.canonicalKey(channel.name)
        val merged = LinkedHashMap<String, String>()
        fun addChannelSources(source: Channel) {
            source.allUrls.zip(source.allLabels).forEach { (u, label) ->
                if (u.isNotBlank() && !merged.containsKey(u)) {
                    merged[u] = label.ifBlank { source.name }
                }
            }
        }
        addChannelSources(channel)
        playlist.forEach { other ->
            if (other !== channel && ChannelNames.canonicalKey(other.name) == canonical) {
                addChannelSources(other)
            }
        }

        urls.addAll(merged.keys)
        urlLabels.addAll(merged.values)
        // 按画质从高到低稳定排序，默认从最高可用画质开始；无分辨率标记的地址保持原顺序
        applyQualityOrder()
        urlIndex = 0
        title = ChannelNames.display(channel.name)
        url = urls.firstOrNull().orEmpty()
    }

    private fun switchTo(index: Int, showPanel: Boolean = true) {
        if (playlist.isEmpty()) return
        currentIndex = ((index % playlist.size) + playlist.size) % playlist.size
        loadChannel(playlist[currentIndex])
        retryCount = 0
        errorView.visibility = View.GONE
        pendingResumeMs = 0L
        playCurrent()
        if (showPanel) {
            showControls(autoHide = false)
        } else {
            showChannelTitleBriefly()
        }
    }

    private fun nextChannel() = switchTo(currentIndex + 1, showPanel = false)

    private fun prevChannel() = switchTo(currentIndex - 1, showPanel = false)

    private fun openChannelMenu() {
        hideQuickNav()
        if (playlist.isEmpty()) {
            toast("清单为空")
            return
        }
        // 菜单是独立 Dialog 窗口，必须在显示前初始化闲置时间，避免沿用旧时间戳立即关闭。
        lastMenuInteraction = SystemClock.elapsedRealtime()
        // 收藏分类已按用户要求移除；播放菜单只保留实际频道分区。
        val grouped = LinkedHashMap<String, List<Channel>>()
        playlist.groupBy { ChannelNames.section(it) }
            .entries.sortedBy { ChannelNames.sectionRank(it.key) }
            .forEach { (k, v) ->
                grouped[k] = v.sortedWith(
                    compareBy<Channel> { ChannelNames.channelOrder(it).first }
                        .thenBy { ChannelNames.channelOrder(it).second }
                        .thenByDescending { Quality.of(it).rank }
                )
            }
        menuSections = grouped.toList()

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_channel_menu, null)
        val rail = view.findViewById<LinearLayout>(R.id.menu_sections)
        val list = view.findViewById<RecyclerView>(R.id.menu_list)
        menuRail = rail
        menuList = list
        list.layoutManager = LinearLayoutManager(this)

        // 当前台所在分类作为默认；再次呼出时沿用上次记下的分类
        val currentSection = menuSection
            ?: ChannelNames.section(playlist[currentIndex])
        val startSection = if (menuSections.any { it.first == currentSection }) currentSection
            else menuSections.first().first
        menuSection = startSection

        channelAdapter = ChannelAdapter(startSection, playlist, currentIndex) { idx ->
            switchTo(idx)
            menuDialog?.dismiss()
        }
        list.adapter = channelAdapter
        channelAdapter?.submit(startSection, menuChannels(startSection))
        buildSectionBar()
        sizeMenuPanels(startSection)

        menuDialog = Dialog(this, R.style.Theme_CineBox_Dialog).apply {
            setContentView(view)
            setOnDismissListener {
                handler.removeCallbacks(menuIdleRunnable)
                menuDialog = null
                channelAdapter = null
                menuRail = null
                menuList = null
                sectionLabels.clear()
            }
            // Dialog 有独立窗口，Activity.dispatchKeyEvent 收不到它的按键；
            // 在这里直接重置闲置计时，长按重复、方向键移动、分类联动都算操作。
            setOnKeyListener { _, _, _ ->
                resetMenuIdle()
                false
            }
            window?.apply {
                decorView.setOnTouchListener { _, _ ->
                    resetMenuIdle()
                    false
                }
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                decorView.setPadding(0, 0, 0, 0)
                setGravity(android.view.Gravity.START or android.view.Gravity.TOP)
                val lp = attributes
                lp.x = 0
                lp.y = 24
                lp.width = WindowManager.LayoutParams.WRAP_CONTENT
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                // 背后画面保持可见：只压很淡的一层暗，选单面板本身半透明
                setDimAmount(0.15f)
                attributes = lp
            }
            setOnShowListener {
                scheduleMenuIdle()
                // 焦点停在当前台所在行：分类选中当前组，频道列表滚到当前台
                val startPos = channelAdapter?.rowPositionOf(currentIndex) ?: 0
                list.post {
                    sizeMenuPanels(startSection)
                    list.scrollToPosition(startPos)
                    list.findViewHolderForAdapterPosition(startPos)?.itemView?.requestFocus()
                        ?: rail.post { sectionLabels.firstOrNull()?.requestFocus() }
                }
            }
        }
        menuDialog?.show()
    }

    private fun menuChannels(section: String): List<Channel> =
        menuSections.firstOrNull { it.first == section }?.second ?: emptyList()

    /** 左侧分类栏：纯 LinearLayout + weight=1 均分面板高度，12 项从顶到底铺满 */
    private fun buildSectionBar() {
        val bar = menuRail ?: return
        bar.removeAllViews()
        sectionLabels.clear()
        val inflater = LayoutInflater.from(this)
        menuSections.forEach { (key, _) ->
            val label = inflater.inflate(R.layout.item_menu_section, bar, false) as TextView
            label.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            label.text = ChannelNames.sectionLabel(key)
            label.setOnClickListener { switchMenuSection(key, true) }
            label.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                renderSectionStates()
                // 焦点在左侧分类间移动时，右侧频道列表立即联动；焦点不跳到列表
                if (hasFocus) switchMenuSection(key, false)
            }
            bar.addView(label)
            sectionLabels.add(label)
        }
        renderSectionStates()
    }

    private fun renderSectionStates() {
        menuSections.forEachIndexed { i, (key, _) ->
            val label = sectionLabels.getOrNull(i) ?: return@forEachIndexed
            val active = key == menuSection
            when {
                active -> {
                    label.background = resources.getDrawable(R.drawable.bg_menu_section_selected)
                    label.setTextColor(resources.getColor(R.color.text_on_accent))
                }
                label.isFocused -> {
                    label.background = resources.getDrawable(R.drawable.bg_menu_section_focused)
                    label.setTextColor(resources.getColor(R.color.accent_cyan))
                }
                else -> {
                    label.background = resources.getDrawable(R.drawable.bg_section)
                    label.setTextColor(resources.getColor(R.color.text_primary))
                }
            }
        }
    }

    /** 按当前分组文字实测两栏宽度：右边缘贴频道名末尾，长名截断不加宽 */
    private fun sizeMenuPanels(activeSection: String) {
        val rail = menuRail ?: return
        val list = menuList ?: return
        val secPaint = Paint().apply { textSize = sp(16f) }
        val numPaint = Paint().apply { textSize = sp(15f) }
        val namePaint = Paint().apply { textSize = sp(16f) }
        // 长名按 5 个汉字宽度封顶，超出部分省略，不把列撑宽
        val nameCap = 5f * namePaint.textSize

        var secW = 0
        for ((key, _) in menuSections) secW = maxOf(secW, secPaint.measureText(key).toInt())
        val railLp = rail.layoutParams
        railLp.width = (secW + dp(16f)).coerceAtMost(dp(84f))
        rail.layoutParams = railLp

        var chanW = 0
        menuChannels(activeSection).forEachIndexed { i, ch ->
            val num = ChannelNames.channelNumber(activeSection, i).toString()
            val name = ChannelNames.display(ch.name)
            val nameW = namePaint.measureText(name).coerceAtMost(nameCap)
            val row = dp(12f) + numPaint.measureText(num).toInt() + dp(6f) +
                nameW.toInt() + dp(16f)
            chanW = maxOf(chanW, row)
        }
        val listLp = list.layoutParams
        listLp.width = chanW.coerceAtMost(dp(144f))
        list.layoutParams = listLp
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private fun switchMenuSection(key: String, moveFocus: Boolean = true) {
        val target = key.takeIf { it in ChannelNames.KNOWN_SECTIONS }
            ?: ChannelNames.SEC_SAT
        val changed = menuSection != target
        android.util.Log.i(
            "CineBoxSection",
            "player menu select target=$target moveFocus=$moveFocus changed=$changed before=$menuSection " +
                "input=${menuChannels(target).size} adapter=${channelAdapter?.itemCount}"
        )
        menuSection = target
        renderSectionStates()
        channelAdapter?.submit(target, menuChannels(target))
        sizeMenuPanels(target)
        menuList?.scrollToPosition(0)
        if (moveFocus) {
            menuList?.post {
                menuList?.scrollToPosition(0)
                menuList?.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    ?: sectionLabels.firstOrNull { it.text.startsWith(ChannelNames.sectionLabel(target)) }
                        ?.requestFocus()
            }
        } else {
            // 焦点联动时保留在左侧分类栏，避免用户按上下键浏览分类时被抢焦点
            menuRail?.post {
                sectionLabels.firstOrNull { it.text.startsWith(ChannelNames.sectionLabel(target)) }
                    ?.requestFocus()
            }
        }
        resetMenuIdle()
    }

    // ---------------- 主页快捷面板 ----------------

    /**
     * 播放中呼出的主页面板：不用先退出播放，即可直达 媒体库 / 订阅源 / 设置。
     * 选中条目后回到主界面对应页；频道列表选单与本面板互斥，不同时叠着。
     */
    private fun openQuickNav() {
        menuDialog?.dismiss()
        val overlay = navOverlay ?: return
        if (overlay.visibility == View.VISIBLE) return
        bindQuickNav()
        overlay.visibility = View.VISIBLE
        // 视图 attach 且可见后，在 post 里再显式设置一次文字/颜色/字体/字号，排除时序导致的空文字
        overlay.post {
            bindQuickNav()
            findViewById<TextView>(R.id.quick_nav_library)?.requestFocus()
        }
    }

    private fun hideQuickNav() {
        navOverlay?.visibility = View.GONE
    }

    /** 绑定主页快捷面板：标签用代码硬编码字面量（不查资源 id），颜色/字体/字号显式指定，避免被主题继承成不可见 */
    private fun bindQuickNav() {
        val entries = listOf(
            Triple(R.id.quick_nav_library, "媒体库", MainActivity.PAGE_LIBRARY),
            Triple(R.id.quick_nav_sources, "订阅源", MainActivity.PAGE_SOURCES),
            Triple(R.id.quick_nav_settings, "设置", MainActivity.PAGE_SETTINGS)
        )
        entries.forEach { (id, label, page) ->
            val row = findViewById<TextView>(id) ?: return@forEach
            row.text = label
            row.setTextColor(0xFFFFFFFF.toInt())
            row.typeface = Typeface.DEFAULT
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            row.setOnClickListener { goToMain(page) }
            TvFocus.attach(row)
        }
    }

    /**
     * 桌面图标冷启动：用本地缓存清单 + 上次播放记录解析出要播的台，写回 intent，
     * 后面的正常初始化流程照旧走。拿不到清单就返回 false，交给媒体库页面。
     */
    private fun resolveBootPlaylist(): Boolean {
        return runCatching {
            val sourceStore = SourceStore(this)
            val settingsStore = SettingsStore(this)
            val sources = sourceStore.all()
            if (sources.isEmpty()) return false
            val source = sources.firstOrNull { it.id == settingsStore.lastSourceId } ?: sources.first()
            val cached = PlaylistRepository.cached(source.id)
                ?: PlaylistRepository.cachedForWork(this, source).takeIf { it.isNotEmpty() }
                ?: return false
            if (cached.isEmpty()) return false
            // 冷启动优先出画面：不走 decorate 的合并/健康过滤这类重活，直接用缓存清单起播
            val channels = cached
            val historyUrl = HistoryStore(this).recent(1).firstOrNull()?.url
            val idx = channels.indexOfFirst { it.url.isNotBlank() && it.url == historyUrl }
                .let { if (it >= 0) it else channels.indexOfFirst { ChannelNames.section(it) == ChannelNames.SEC_SAT && it.url.isNotBlank() } }
                .let { if (it >= 0) it else channels.indexOfFirst { it.url.isNotBlank() } }
            if (idx < 0) return false
            intent.putExtra(EXTRA_CHANNELS, ArrayList(channels))
            intent.putExtra(EXTRA_INDEX, idx)
            true
        }.getOrDefault(false)
    }

    /** 回到主界面并直达指定页面：CLEAR_TOP 复用已有的主界面实例，不另起新栈 */
    private fun goToMain(page: Int) {
        if (goingToMain) return
        goingToMain = true
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_TARGET_PAGE, page)
        }
        startActivity(intent)
        overridePendingTransition(0, 0)
        // 本页是桌面入口（任务根 Activity），起完媒体库立刻 finish() 会被部分国产 ROM
        // 当成“整个任务被关掉”，直接掉回电视主页。这里等媒体库真正起来后再收掉自己。
        handler.postDelayed({
            runCatching { if (!isFinishing) finish() }
        }, 400L)
    }

    // ---------------- 控件 ----------------

    private fun bindViews() {
        playerView = findViewById(R.id.player_view)
        topBar = findViewById(R.id.top_bar)
        controlBar = findViewById(R.id.control_bar)
        seekBar = findViewById(R.id.seek_bar)
        timeCurrent = findViewById(R.id.time_current)
        timeTotal = findViewById(R.id.time_total)
        playButton = findViewById(R.id.btn_play)
        ccButton = findViewById(R.id.btn_cc)
        aspectButton = findViewById(R.id.btn_aspect)
        errorView = findViewById(R.id.error_view)
        navOverlay = findViewById(R.id.nav_overlay)

        playButton.setOnClickListener {
            togglePlay()
            showControls()
        }
        findViewById<View>(R.id.btn_back10).setOnClickListener {
            seekBy(-SEEK_STEP_MS)
            showControls()
        }
        findViewById<View>(R.id.btn_fwd10).setOnClickListener {
            seekBy(SEEK_STEP_MS)
            showControls()
        }
        ccButton.setOnClickListener {
            toggleSubtitles()
            showControls()
        }
        aspectButton.setOnClickListener {
            cycleAspect()
            showControls()
        }
        sourceButton = findViewById(R.id.btn_switch_source)
        sourceButton?.setOnClickListener {
            lastControlsInteraction = SystemClock.elapsedRealtime()
            openSourcePicker()
            showControls()
        }
        findViewById<View>(R.id.btn_prev_channel).setOnClickListener {
            prevChannel()
            showControls()
        }
        findViewById<View>(R.id.btn_next_channel).setOnClickListener {
            nextChannel()
            showControls()
        }
        findViewById<View>(R.id.btn_channel_list).setOnClickListener {
            openChannelMenu()
            showControls()
        }
        findViewById<View>(R.id.btn_home).setOnClickListener {
            openQuickNav()
            showControls()
        }

        // 控制栏按钮统一挂焦点放大动画；可聚焦性已在布局里声明
        listOf<View?>(
            findViewById(R.id.btn_play),
            findViewById(R.id.btn_back10),
            findViewById(R.id.btn_fwd10),
            findViewById(R.id.btn_cc),
            findViewById(R.id.btn_aspect),
            sourceButton,
            findViewById(R.id.btn_prev_channel),
            findViewById(R.id.btn_next_channel),
            findViewById(R.id.btn_channel_list),
            findViewById(R.id.btn_home)
        ).forEach { v -> v?.let { TvFocus.attach(it) } }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && ::player.isInitialized) {
                    player.seekTo(progress * 1000L)
                    timeCurrent.text = TvFocus.formatDuration(progress * 1000L)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                handler.removeCallbacks(hideRunnable)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                scheduleHide()
            }
        })

    }

    // ---------------- 播放控制 ----------------

    /** 播放当前选中的地址（失败会自动切到下一个） */
    private fun playCurrent() {
        if (!::player.isInitialized) return
        retryCount = 0
        pendingResumeMs = 0L
        playGeneration++
        failureHandling = false
        userPaused = false
        hasPlayed = false
        stallHandled = false
        stallSinceMs = 0L
        lastPosMs = -1L
        lastBufMs = -1L
        errorView.visibility = View.GONE
        updateTitleWithSource()
        updateSourceButton()
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }

    private fun updateTitleWithSource() {
        val text = if (urls.size > 1) "$title（源 ${urlIndex + 1}/${urls.size}）" else title
        findViewById<TextView>(R.id.title_text).text = text
    }

    /** 多地址时显示「切换源 x/y」；单地址也保留按钮，便于后续补源后手动刷新。 */
    private fun updateSourceButton() {
        val btn = sourceButton ?: return
        btn.visibility = View.VISIBLE
        btn.text = if (urls.size > 1) {
            "切换源 ${urlIndex + 1}/${urls.size}"
        } else {
            "切换源 1/1"
        }
    }

    /** 在当前频道的多路地址中选定一路并起播 */
    private fun switchToSource(index: Int) {
        if (index !in urls.indices) return
        urlIndex = index
        url = urls[index]
        errorView.visibility = View.GONE
        playCurrent()
        showControls()
    }

    private fun sourceLabel(i: Int): String {
        val label = urlLabels.getOrNull(i).orEmpty()
        val q = Quality.ofAddress(label, urls.getOrNull(i)).label
        return buildString {
            append("源 ").append(i + 1)
            if (q.isNotBlank()) append(" · ").append(q)
            if (label.isNotBlank()) append(" · ").append(label)
        }
    }

    /** 画面上按确认：调出底部控制栏，焦点落在最左侧第一项（播放按钮） */
    private fun enterControlBar() {
        showControls(autoHide = true)
        controlBar.post {
            findViewById<TextView>(R.id.btn_play)?.requestFocus()
        }
    }

    /** 多路源选择列表：列出当前频道全部地址，当前高亮，选定后切换 */
    private fun openSourcePicker() {
        if (urls.size <= 1) {
            toast("当前频道只有一路地址")
            return
        }
        sourceDialog?.dismiss()
        lastControlsInteraction = SystemClock.elapsedRealtime()

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_source_picker, null)
        val title = view.findViewById<TextView>(R.id.source_dialog_title)
        val list = view.findViewById<RecyclerView>(R.id.source_list)
        title.text = "$title · 选择源"
        list.layoutManager = LinearLayoutManager(this)

        val adapter = SourcePickerAdapter(urls.indices.map { sourceLabel(it) }, urlIndex) { index ->
            switchToSource(index)
            sourceDialog?.dismiss()
        }
        list.adapter = adapter

        sourceDialog = Dialog(this, R.style.Theme_CineBox_Dialog).apply {
            setContentView(view)
            setOnDismissListener {
                sourceDialog = null
                resetMenuIdle()
            }
            setOnKeyListener { _, _, _ ->
                lastControlsInteraction = SystemClock.elapsedRealtime()
                false
            }
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                val lp = attributes
                lp.gravity = Gravity.CENTER
                attributes = lp
                setDimAmount(0.15f)
            }
            setOnShowListener {
                list.post {
                    list.findViewHolderForAdapterPosition(urlIndex)?.itemView?.requestFocus()
                }
            }
        }
        sourceDialog?.show()
    }

    /**
     * 按画质对 urls / urlLabels 做稳定排序：
     * 4K/8K/2160 → 1080/720/HD → 标清/未知；同档或都识别不出时保持原顺序。
     * 标签缺失时，主地址回退用频道名推断，其余只看 URL 路径。
     */
    private fun applyQualityOrder() {
        if (urls.size <= 1) return
        data class Item(val index: Int, val u: String, val label: String)
        val items = urls.indices.map { i ->
            Item(i, urls[i], urlLabels.getOrNull(i).orEmpty())
        }
        val sorted = items.sortedWith(
            compareByDescending<Item> { Quality.ofAddress(it.label, it.u).rank }
                .thenBy { it.index }
        )
        val newUrls = ArrayList<String>(sorted.size)
        val newLabels = ArrayList<String>(sorted.size)
        for (item in sorted) {
            newUrls.add(item.u)
            newLabels.add(item.label)
        }
        urls.clear()
        urls.addAll(newUrls)
        urlLabels.clear()
        urlLabels.addAll(newLabels)
    }

    /** 一次播放失败的统一处理：先快速原地重试一次，再切下一路，最后走自动维护补源 */
    private fun handlePlaybackFailure(message: String, canRetry: Boolean, errorCodeName: String) {
        if (failureHandling) return
        failureHandling = true
        val gen = playGeneration

        // 直播地址失败后不再原地等 1.5 秒：只要还有备用地址，立即切下一路；
        // 只有单地址且属于网络抖动时，才做一次短重试。
        if (canRetry && retryCount < 1 && urls.size <= 1) {
            retryCount++
            errorView.visibility = View.VISIBLE
            errorView.text = message
            showControls(autoHide = false)
            handler.postDelayed({
                if (isFinishing || isDestroyed || gen != playGeneration) return@postDelayed
                // 这是同一次尝试的原地重试：开启新一轮，允许后续再次失败/卡住被处理
                playGeneration++
                failureHandling = false
                stallHandled = false
                stallSinceMs = 0L
                lastPosMs = -1L
                lastBufMs = -1L
                errorView.visibility = View.GONE
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                player.playWhenReady = true
            }, RETRY_DELAY_MS)
            return
        }

        // 当前地址彻底不行：切到下一个备用地址
        if (urlIndex < urls.size - 1) {
            switchToNextSource(message, gen)
            return
        }

        // 这个台的所有备用源都失败：先记账，再看自动维护池里有没有新地址可切
        MaintainService.reportChannelFailure(this@PlayerActivity, title, urls)
        val alt = MaintainService.alternateFor(this@PlayerActivity, title, urls)
        if (alt != null) {
            urls.add(alt)
            urlLabels.add("")
            urlIndex = urls.size - 1
            url = alt
            updateSourceButton()
            errorView.visibility = View.VISIBLE
            errorView.text = "地址都失效了，已自动换用自动维护补充的新地址，正在重试…"
            showControls(autoHide = false)
            handler.postDelayed({
                if (isFinishing || isDestroyed || gen != playGeneration) return@postDelayed
                playCurrent()
                showControls()
            }, FAST_SWITCH_DELAY_MS)
            return
        }

        // 全部失败：展示最终提示
        errorView.visibility = View.VISIBLE
        errorView.text = buildString {
            append("播放失败\n")
            append(errorCodeName)
            if (urls.size > 1) {
                append("\n\n这个频道的 ")
                append(urls.size)
                append(" 个地址都试过了，暂时都放不出来。")
            } else {
                append("\n\n这类公开直播源经常改地址或只对某些地区开放，换个台试试；\n如果经常失败，说明该源已经失效。")
            }
            append("\n\n已记为「暂不可用」，等自动维护探测到可用地址会自动恢复。")
        }
        showControls(autoHide = false)
    }

    private fun switchToNextSource(message: String, gen: Long) {
        urlIndex++
        url = urls[urlIndex]
        updateSourceButton()
        updateTitleWithSource()
        errorView.visibility = View.VISIBLE
        errorView.text = "$message ${urlIndex + 1}/${urls.size}…"
        showControls(autoHide = false)
        handler.postDelayed({
            if (isFinishing || isDestroyed || gen != playGeneration) return@postDelayed
            playCurrent()
            showControls()
        }, FAST_SWITCH_DELAY_MS)
    }

    /** 500ms 轮询：起播阶段给宽限，已播放后位置/缓冲长时间不动则快速重试或切源 */
    private fun detectStall() {
        if (userPaused || failureHandling || !::player.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        val pos = player.currentPosition
        val buf = player.bufferedPosition

        // 位置或缓冲在前进，说明还在正常加载/播放，重置计时
        if (pos != lastPosMs || buf != lastBufMs) {
            lastPosMs = pos
            lastBufMs = buf
            stallSinceMs = 0L
            stallHandled = false
            return
        }

        val noData = buf <= 0L && pos <= 0L
        // 起播阶段只有在完全没有缓冲时才计时，避免把正常的慢加载误判成卡死
        if (!hasPlayed && !noData) return

        if (stallSinceMs == 0L) {
            stallSinceMs = now
            return
        }
        val threshold = if (hasPlayed) STALL_MID_MS else STALL_STARTUP_MS
        // 有多地址时，起播卡住只给 1 秒快速判定，避免长时间停在第一个坏源上。
        val effectiveThreshold = if (urls.size > 1 && !hasPlayed) {
            FAST_SWITCH_DELAY_MS
        } else {
            threshold
        }
        if (now - stallSinceMs >= effectiveThreshold && !stallHandled) {
            stallHandled = true
            onStallDetected()
        }
    }

    private fun onStallDetected() {
        // 卡住：先快速原地重试一次；已经重试过则直接切下一路
        handlePlaybackFailure(
            "画面卡住了，正在快速切换备用源…",
            canRetry = retryCount < 1 && urls.size <= 1,
            errorCodeName = "STALL"
        )
    }

    private fun togglePlay() {
        if (!::player.isInitialized) return
        if (player.isPlaying) {
            userPaused = true
            player.pause()
        } else {
            userPaused = false
            player.play()
        }
        updatePlayButton()
    }

    private fun seekBy(deltaMs: Long) {
        if (!::player.isInitialized) return
        val duration = player.duration
        val target = (player.currentPosition + deltaMs)
            .coerceAtLeast(0L)
            .let { if (duration > 0) it.coerceAtMost(duration) else it }
        player.seekTo(target)
        updateProgressUi()
    }

    private fun toggleSubtitles() {
        subtitlesEnabled = !subtitlesEnabled
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
            .build()
        ccButton.text = if (subtitlesEnabled) "字幕：开" else "字幕：关"
    }

    private fun cycleAspect() {
        aspectMode = (aspectMode + 1) % 3
        when (aspectMode) {
            0 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                aspectButton.text = "画面：适应"
            }
            1 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                aspectButton.text = "画面：裁边"
            }
            else -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                aspectButton.text = "画面：拉伸"
            }
        }
    }

    private fun applyPendingResume() {
        if (pendingResumeMs <= 0) return
        val duration = player.duration
        val resume = pendingResumeMs
        pendingResumeMs = 0L
        if (duration > 0 && resume > duration - 15_000L) return
        player.seekTo(resume)
        toast("已从上次位置继续：${TvFocus.formatDuration(resume)}")
    }

    private fun saveProgress() {
        if (!::player.isInitialized) return
        val duration = player.duration.let { if (it > 0) it else 0L }
        val position = player.currentPosition
        if (player.playbackState == Player.STATE_ENDED) {
            historyStore.save(url, title, 0L, duration)
        } else if (position > 5_000L) {
            historyStore.save(url, title, position, duration)
        }
    }

    private fun updateProgressUi() {
        if (!::player.isInitialized) return
        val duration = player.duration.let { if (it > 0) it else 0L }
        val position = player.currentPosition

        if (duration > 0) {
            seekBar.max = (duration / 1000).toInt()
        }
        if (!seekBar.hasFocus()) {
            seekBar.progress = (position / 1000).toInt()
        }
        timeCurrent.text = TvFocus.formatDuration(position)
        timeTotal.text = if (duration > 0) TvFocus.formatDuration(duration) else "直播 / 未知"
        updatePlayButton()
    }

    private fun updatePlayButton() {
        if (!::player.isInitialized) return
        playButton.text = if (player.isPlaying) "暂停" else "播放"
    }

    // ---------------- 控制条显隐 ----------------

    private fun showControls(autoHide: Boolean = true) {
        controlsVisible = true
        lastControlsInteraction = SystemClock.elapsedRealtime()
        topBar.visibility = View.VISIBLE
        controlBar.visibility = View.VISIBLE
        handler.removeCallbacks(titleHideRunnable)
        updateProgressUi()
        if (autoHide) scheduleHide() else handler.removeCallbacks(hideRunnable)
    }

    /** 遥控器上下切台时只短暂显示频道名，不弹出底部控制栏。 */
    private fun showChannelTitleBriefly() {
        controlsVisible = false
        topBar.visibility = View.VISIBLE
        controlBar.visibility = View.GONE
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(titleHideRunnable)
        handler.postDelayed(titleHideRunnable, 1_200L)
        playerView.requestFocus()
    }

    private fun hideControls() {
        controlsVisible = false
        topBar.visibility = View.INVISIBLE
        controlBar.visibility = View.GONE
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(titleHideRunnable)
        playerView.requestFocus()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        val elapsed = SystemClock.elapsedRealtime() - lastControlsInteraction
        val delay = (CONTROLS_AUTO_HIDE_MS - elapsed).coerceAtLeast(0L)
        handler.postDelayed(hideRunnable, delay)
    }

    private fun noteControlsInteraction() {
        lastControlsInteraction = SystemClock.elapsedRealtime()
        if (controlsVisible) scheduleHide()
    }

    private fun scheduleMenuIdle() {
        handler.removeCallbacks(menuIdleRunnable)
        val elapsed = SystemClock.elapsedRealtime() - lastMenuInteraction
        val delay = (MENU_IDLE_MS - elapsed).coerceAtLeast(0L)
        handler.postDelayed(menuIdleRunnable, delay)
    }

    private fun resetMenuIdle() {
        if (menuDialog?.isShowing == true) {
            lastMenuInteraction = SystemClock.elapsedRealtime()
            scheduleMenuIdle()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // DOWN / UP / 长按重复都算操作；只有连续完全无操作满 5 秒才收回菜单或控制条。
        resetMenuIdle()
        noteControlsInteraction()
        return super.dispatchKeyEvent(event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        resetMenuIdle()
    }

    // ---------------- 遥控器 ----------------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 返回层级固定两步：播放中 → 影匣媒体库；媒体库再返回 → 退出影匣回电视主页。
        // 不管是桌面直启还是从列表点进来的，都不允许直接掉出 App。
        goToMain(MainActivity.PAGE_LIBRARY)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // 返回键：先关掉已展开的源列表 / 频道菜单 / 主页面板；都没有时才回媒体库。
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (sourceDialog?.isShowing == true) {
                sourceDialog?.dismiss()
                return true
            }
            if (menuDialog?.isShowing == true) menuDialog?.dismiss()
            if (navOverlay?.visibility == View.VISIBLE) hideQuickNav()
            goToMain(MainActivity.PAGE_LIBRARY)
            return true
        }
        if (sourceDialog?.isShowing == true) {
            return super.onKeyDown(keyCode, event)
        }
        if (menuDialog?.isShowing == true) {
            return super.onKeyDown(keyCode, event)
        }
        if (navOverlay?.visibility == View.VISIBLE) {
            return super.onKeyDown(keyCode, event)
        }
        if (!::player.isInitialized) return super.onKeyDown(keyCode, event)
        val focus = currentFocus
        val focusId = focus?.id ?: 0
        val isSeekControl = focusId == R.id.seek_bar
        val onControl = focusId != 0 && focusId in controlButtonIds

        when (keyCode) {

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // 焦点在控制按钮上：显式触发该按钮自己的点击（切换源 / 频道列表 / 播放等）。
                // 不依赖 ROM 对 TextView 确认键的默认处理，避免按确认无反应。
                if (onControl) {
                    focus?.performClick()
                    return true
                }
                // 画面上按确认：恢复原有用途，打开频道节目菜单。
                openChannelMenu()
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (onControl || isSeekControl) {
                    return super.onKeyDown(keyCode, event)
                }
                seekBy(-SEEK_STEP_MS)
                showControls()
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (onControl || isSeekControl) {
                    return super.onKeyDown(keyCode, event)
                }
                // 画面上按右键 = 调出底部控制栏，焦点落在最左边第一项，之后用左右键在栏内选。
                // 不再顺手快进 10 秒，避免用户只想选源却把节目跳走了。
                enterControlBar()
                return true
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                // 焦点在控制栏/进度条：方向键只在栏内移动，不切台；回到画面后才切下一台
                if (onControl || isSeekControl) return super.onKeyDown(keyCode, event)
                if (event.repeatCount == 0) nextChannel()
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                // 焦点在控制栏：上键离开控制栏回到画面焦点，不切上一台
                if (onControl || isSeekControl) {
                    playerView.requestFocus()
                    return true
                }
                if (event.repeatCount == 0) prevChannel()
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                openQuickNav()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlay()
                showControls()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(SEEK_STEP_MS * 3)
                showControls()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(-SEEK_STEP_MS * 3)
                showControls()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /** 右侧频道列表：严格按当前分组过滤，行内带分段频道号 */
    private class ChannelAdapter(
        private var section: String,
        private val all: List<Channel>,
        private val current: Int,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<ChannelAdapter.Holder>() {

        private var rows: List<Channel> = emptyList()

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val dot: View? = view.findViewById(R.id.menu_current_dot)
            val number: TextView = view.findViewById(R.id.menu_channel_number)
            val name: TextView = view.findViewById(R.id.menu_channel_name)
        }

        fun submit(key: String, channels: List<Channel>) {
            section = key
            rows = channels
            notifyDataSetChanged()
        }

        fun rowPositionOf(playlistIndex: Int): Int {
            rows.forEachIndexed { i, ch ->
                if (all.indexOfFirst { it.url == ch.url && it.name == ch.name } == playlistIndex) return i
            }
            return 0
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_menu_channel, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val ch = rows[position]
            val playlistIndex = all.indexOfFirst { it.url == ch.url && it.name == ch.name }
            val isCurrent = playlistIndex == current
            holder.number.text = ChannelNames.channelNumber(section, position).toString()
            holder.name.text = ChannelNames.display(ch.name)
            holder.dot?.visibility = if (isCurrent) View.VISIBLE else View.GONE
            holder.itemView.isSelected = isCurrent
            holder.itemView.setOnClickListener { onClick(playlistIndex) }
        }
    }

    /** 多路源选择列表：每一路地址一行，当前正在播放的源高亮 */
    private class SourcePickerAdapter(
        private val labels: List<String>,
        private val current: Int,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<SourcePickerAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val dot: View? = view.findViewById(R.id.menu_current_dot)
            val number: TextView = view.findViewById(R.id.menu_channel_number)
            val name: TextView = view.findViewById(R.id.menu_channel_name)
        }

        override fun getItemCount(): Int = labels.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_menu_channel, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val isCurrent = position == current
            holder.number.text = (position + 1).toString()
            holder.name.text = labels[position]
            holder.dot?.visibility = if (isCurrent) View.VISIBLE else View.GONE
            holder.itemView.isSelected = isCurrent
            holder.itemView.setOnClickListener { onClick(position) }
        }
    }

    companion object {
        const val EXTRA_BOOT = "extra_boot"
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_URLS = "extra_urls"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CHANNELS = "extra_channels"
        private const val EXTRA_INDEX = "extra_index"
        private const val EXTRA_URL_LABELS = "extra_url_labels"
        private const val SEEK_STEP_MS = 10_000L
        /** 同一地址原地重试的等待（原 2500ms，缩短以更快恢复） */
        private const val RETRY_DELAY_MS = 1_500L
        /** 切到下一路地址的等待：失败后立即尝试，约 1 秒内完成切换 */
        private const val FAST_SWITCH_DELAY_MS = 1_000L
        private const val MENU_IDLE_MS = 5_000L
        private const val CONTROLS_AUTO_HIDE_MS = 5_000L
        /** 起播阶段缓冲/无数据的宽限时间，避免误杀正常慢加载 */
        private const val STALL_STARTUP_MS = 12_000L
        /** 已播放后画面/位置/缓冲长时间不动的判定时间 */
        private const val STALL_MID_MS = 6_000L
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 8_000
        private const val UA =
            "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

        fun start(context: Context, channel: Channel, playlist: List<Channel>, index: Int) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_URL, channel.url)
                putStringArrayListExtra(EXTRA_URLS, ArrayList(channel.allUrls))
                putStringArrayListExtra(EXTRA_URL_LABELS, ArrayList(channel.allLabels))
                putExtra(EXTRA_TITLE, ChannelNames.display(channel.name))
                putExtra(EXTRA_CHANNELS, ArrayList(playlist))
                putExtra(EXTRA_INDEX, index)
            }
            context.startActivity(intent)
        }
    }
}
