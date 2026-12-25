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
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import com.cinebox.tv.data.MaintainService
import com.cinebox.tv.data.PlaybackGuard
import com.cinebox.tv.data.SettingsStore
import com.cinebox.tv.ui.TvFocus

class PlayerActivity : Activity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var historyStore: HistoryStore
    private lateinit var settings: SettingsStore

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
    private var subtitlesEnabled = true
    private var aspectMode = 0
    private var pendingResumeMs = 0L
    private var url = ""
    private var retryCount = 0
    private var title = ""
    /** 同一频道的全部地址，按顺序自动尝试 */
    private val urls = ArrayList<String>()
    private var urlIndex = 0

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
    private var navDiag: TextView? = null

    private val hideRunnable = Runnable { if (seekBar.hasFocus().not()) hideControls() }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (::player.isInitialized) updateProgressUi()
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

        @Suppress("DEPRECATION")
        playlist.addAll(intent.getSerializableExtra(EXTRA_CHANNELS) as? ArrayList<Channel> ?: arrayListOf())
        currentIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, (playlist.size - 1).coerceAtLeast(0))

        if (playlist.isEmpty()) {
            // 兜底：老调用方式只给单个地址
            intent.getStringArrayListExtra(EXTRA_URLS)
                ?.filter { it.isNotBlank() }
                ?.let { urls.addAll(it) }
            if (urls.isEmpty()) {
                intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }?.let { urls.add(it) }
            }
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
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
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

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
                if (ioProblem && retryCount < 1) {
                    retryCount++
                    errorView.visibility = View.VISIBLE
                    errorView.text = if (behindLive) "直播源窗口已移动，正在回到直播边缘重试…" else "连接不稳定，正在重试…"
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            errorView.visibility = View.GONE
                            player.setMediaItem(MediaItem.fromUri(url))
                            player.prepare()
                            player.playWhenReady = true
                        }
                    }, 2500)
                    return
                }
                // 这个地址彻底不行了，换下一个备用地址
                if (urlIndex < urls.size - 1) {
                    urlIndex++
                    url = urls[urlIndex]
                    errorView.visibility = View.VISIBLE
                    errorView.text = "这个地址放不出来，正在切换备用源 ${urlIndex + 1}/${urls.size}…"
                    showControls(autoHide = false)
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            playCurrent()
                            showControls()
                        }
                    }, 1500)
                    return
                }
                // 这个台的所有备用源都失败：先记账，再看自动维护池里有没有新地址可切
                MaintainService.reportChannelFailure(this@PlayerActivity, title, urls)
                val alt = MaintainService.alternateFor(this@PlayerActivity, title, urls)
                if (alt != null) {
                    urls.add(alt)
                    urlIndex = urls.size - 1
                    url = alt
                    errorView.visibility = View.VISIBLE
                    errorView.text = "地址都失效了，已自动换用自动维护补充的新地址，正在重试…"
                    showControls(autoHide = false)
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            playCurrent()
                            showControls()
                        }
                    }, 1500)
                    return
                }
                errorView.visibility = View.VISIBLE
                errorView.text = buildString {
                    append("播放失败\n")
                    append(error.errorCodeName)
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
        hideQuickNav()
        if (::player.isInitialized) player.release()
    }

    // ---------------- 频道 / 切台 ----------------

    private fun loadChannel(channel: Channel) {
        urls.clear()
        urls.addAll(channel.allUrls)
        urlIndex = 0
        title = ChannelNames.display(channel.name)
        url = urls.firstOrNull().orEmpty()
    }

    private fun switchTo(index: Int) {
        if (playlist.isEmpty()) return
        currentIndex = ((index % playlist.size) + playlist.size) % playlist.size
        loadChannel(playlist[currentIndex])
        retryCount = 0
        errorView.visibility = View.GONE
        pendingResumeMs = 0L
        playCurrent()
        showControls(autoHide = false)
    }

    private fun nextChannel() = switchTo(currentIndex + 1)

    private fun prevChannel() = switchTo(currentIndex - 1)

    private fun openChannelMenu() {
        hideQuickNav()
        if (playlist.isEmpty()) {
            toast("清单为空")
            return
        }
        // 分组：收藏（最近播放里仍在清单中的台）按历史顺序排第一，其余按固定分组顺序
        val fav = historyStore.recent(30).mapNotNull { rec ->
            playlist.firstOrNull { it.url == rec.url }
        }
        val grouped = LinkedHashMap<String, List<Channel>>()
        if (fav.isNotEmpty()) grouped[ChannelNames.SEC_FAV] = fav
        playlist.groupBy { ChannelNames.section(it) }
            .entries.sortedBy { ChannelNames.sectionRank(it.key) }
            .forEach { (k, v) -> grouped[k] = v }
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
                menuDialog = null
                channelAdapter = null
                menuRail = null
                menuList = null
                sectionLabels.clear()
            }
            window?.apply {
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
            label.text = key
            label.setOnClickListener { switchMenuSection(key) }
            label.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> renderSectionStates() }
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

    private fun switchMenuSection(key: String) {
        menuSection = key
        renderSectionStates()
        channelAdapter?.submit(key, menuChannels(key))
        sizeMenuPanels(key)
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
        navDiag?.apply {
            text = "ABC 123 ｜ 媒体库"
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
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
        // 对照行：复用频道选单行布局 item_menu_channel，渲染「设置」
        findViewById<TextView>(R.id.menu_channel_number)?.text = ""
        findViewById<TextView>(R.id.menu_channel_name)?.text = "设置"
    }

    /** 回到主界面并直达指定页面：CLEAR_TOP 复用已有的主界面实例，不另起新栈 */
    private fun goToMain(page: Int) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_TARGET_PAGE, page)
        }
        startActivity(intent)
        finish()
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
        navDiag = findViewById(R.id.nav_diag)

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
        errorView.visibility = View.GONE
        updateTitleWithSource()
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }

    private fun updateTitleWithSource() {
        val text = if (urls.size > 1) "$title（源 ${urlIndex + 1}/${urls.size}）" else title
        findViewById<TextView>(R.id.title_text).text = text
    }

    private fun togglePlay() {
        if (!::player.isInitialized) return
        if (player.isPlaying) player.pause() else player.play()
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
        topBar.visibility = View.VISIBLE
        controlBar.visibility = View.VISIBLE
        updateProgressUi()
        if (autoHide) scheduleHide() else handler.removeCallbacks(hideRunnable)
    }

    private fun hideControls() {
        controlsVisible = false
        topBar.visibility = View.INVISIBLE
        controlBar.visibility = View.GONE
        handler.removeCallbacks(hideRunnable)
        playerView.requestFocus()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 5_000L)
    }

    // ---------------- 遥控器 ----------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuDialog?.isShowing == true) {
            // 菜单打开时：返回键关闭菜单，其余方向/确认交给菜单列表处理
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                menuDialog?.dismiss()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        if (navOverlay?.visibility == View.VISIBLE) {
            // 主页面板打开时：返回键关闭面板，其余按键交给面板内条目处理
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                hideQuickNav()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        if (!::player.isInitialized) return super.onKeyDown(keyCode, event)
        val focus = currentFocus
        val focusId = focus?.id ?: 0
        val onActionButton = focusId != 0 &&
            focusId != R.id.player_view &&
            focusId != R.id.seek_bar

        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (controlsVisible) {
                    hideControls()
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (onActionButton) return super.onKeyDown(keyCode, event)
                // 核心交互：播放中按确认键弹出节目/频道清单，直接选台
                openChannelMenu()
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (onActionButton || focusId == R.id.seek_bar) {
                    return super.onKeyDown(keyCode, event)
                }
                seekBy(-SEEK_STEP_MS)
                showControls()
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (onActionButton || focusId == R.id.seek_bar) {
                    return super.onKeyDown(keyCode, event)
                }
                seekBy(SEEK_STEP_MS)
                showControls()
                return true
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!controlsVisible) {
                    showControls()
                    return true
                }
                if (focusId == R.id.player_view || focus == null) {
                    playButton.requestFocus()
                    return true
                }
                if (focusId == R.id.seek_bar) {
                    playButton.requestFocus()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                if (onActionButton || focusId == R.id.seek_bar) {
                    playerView.requestFocus()
                    return true
                }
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

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_URLS = "extra_urls"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CHANNELS = "extra_channels"
        private const val EXTRA_INDEX = "extra_index"
        private const val SEEK_STEP_MS = 10_000L
        private const val UA =
            "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

        fun start(context: Context, channel: Channel, playlist: List<Channel>, index: Int) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_URL, channel.url)
                putStringArrayListExtra(EXTRA_URLS, ArrayList(channel.allUrls))
                putExtra(EXTRA_TITLE, ChannelNames.display(channel.name))
                putExtra(EXTRA_CHANNELS, ArrayList(playlist))
                putExtra(EXTRA_INDEX, index)
            }
            context.startActivity(intent)
        }
    }
}
