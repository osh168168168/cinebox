package com.cinebox.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.HistoryStore
import com.cinebox.tv.data.MaintainService
import com.cinebox.tv.data.Quality
import com.cinebox.tv.data.SettingsStore
import com.cinebox.tv.ui.ChannelAdapter
import com.cinebox.tv.ui.TvFocus

class PlayerActivity : Activity() {

    private lateinit var playerView: PlayerView
    private lateinit var loading: ProgressBar
    private lateinit var errorView: View
    private lateinit var errorText: TextView
    private lateinit var btnRetry: TextView
    private lateinit var btnNext: TextView
    private lateinit var btnPrev: TextView
    private lateinit var btnMenu: TextView
    private lateinit var btnBack: TextView
    private lateinit var btnSwitchSource: TextView
    private lateinit var controls: View
    private lateinit var titleBar: View
    private lateinit var titleText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var timeText: TextView
    private lateinit var menuPanel: View
    private lateinit var menuList: ListView
    private lateinit var menuSections: LinearLayout
    private lateinit var menuTitle: TextView
    private lateinit var menuCount: TextView
    private lateinit var menuClose: TextView
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var historyStore: HistoryStore
    private lateinit var settings: SettingsStore

    private var player: ExoPlayer? = null
    private var channels: List<Channel> = emptyList()
    private var index = 0
    private var currentUrl: String = ""
    private var currentLabel: String = ""
    private var retryCount = 0
    private var sourceIndex = 0
    private var allUrls: List<String> = emptyList()
    private var allLabels: List<String> = emptyList()
    private var sourceOrder: List<Int> = emptyList()
    private var switching = false
    private var menuOpen = false
    private var menuSection: String? = null
    private var lastProgressSave = 0L
    private var controlsVisible = true
    private var controlsHideRunnable: Runnable? = null
    private var lastPositionMs = 0L
    private var lastBufferedMs = 0L
    private var stallSince = 0L
    private var playbackStarted = false
    private var stallHandled = false
    private var bufferingSince = 0L
    private var isBuffering = false
    private var startedAt = 0L
    private var retryRunnable: Runnable? = null
    private var switchRunnable: Runnable? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player_view)
        loading = findViewById(R.id.loading)
        errorView = findViewById(R.id.error_view)
        errorText = findViewById(R.id.error_text)
        btnRetry = findViewById(R.id.btn_retry)
        btnNext = findViewById(R.id.btn_next)
        btnPrev = findViewById(R.id.btn_prev)
        btnMenu = findViewById(R.id.btn_menu)
        btnBack = findViewById(R.id.btn_back)
        btnSwitchSource = findViewById(R.id.btn_switch_source)
        controls = findViewById(R.id.controls)
        titleBar = findViewById(R.id.title_bar)
        titleText = findViewById(R.id.player_title)
        progressBar = findViewById(R.id.progress_bar)
        timeText = findViewById(R.id.time_text)
        menuPanel = findViewById(R.id.channel_menu)
        menuList = findViewById(R.id.menu_list)
        menuSections = findViewById(R.id.menu_sections)
        menuTitle = findViewById(R.id.menu_title)
        menuCount = findViewById(R.id.menu_count)
        menuClose = findViewById(R.id.menu_close)

        historyStore = HistoryStore(this)
        settings = SettingsStore(this)

        channels = intent.getStringArrayListExtra(EXTRA_CHANNELS)?.mapNotNull {
            Channel.fromJson(it)
        }?.takeIf { it.isNotEmpty() } ?: emptyList()
        index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, (channels.size - 1).coerceAtLeast(0))

        channelAdapter = ChannelAdapter { channel ->
            val pos = channels.indexOfFirst { it.url == channel.url && it.name == channel.name }
            if (pos >= 0) {
                index = pos
                closeMenu()
                playCurrent()
            }
        }
        menuList.adapter = channelAdapter
        menuList.setOnItemClickListener { _, _, position, _ ->
            val channel = channelAdapter.getItem(position) as? Channel ?: return@setOnItemClickListener
            val pos = channels.indexOfFirst { it.url == channel.url && it.name == channel.name }
            if (pos >= 0) {
                index = pos
                closeMenu()
                playCurrent()
            }
        }
        menuClose.setOnClickListener { closeMenu() }

        btnRetry.setOnClickListener { playCurrent() }
        btnNext.setOnClickListener { nextChannel() }
        btnPrev.setOnClickListener { prevChannel() }
        btnMenu.setOnClickListener { toggleMenu() }
        btnBack.setOnClickListener { finish() }
        btnSwitchSource.setOnClickListener { manualSwitchSource() }
        TvFocus.attach(btnRetry, btnNext, btnPrev, btnMenu, btnBack, btnSwitchSource)
        TvFocus.attach(menuClose)

        progressBar.max = 1000
        progressBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) player?.seekTo((progress.toLong() / 1000.0 * (player?.duration ?: 0L)).toLong())
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })

        if (channels.isEmpty()) {
            showError("没有可播放的频道")
            return
        }
        playCurrent()
        scheduleHideControls()
    }

    override fun onResume() {
        super.onResume()
        // 从后台回来时恢复播放；如果已经失败，不自动重试，避免和用户手动操作打架
        if (::playerView.isInitialized && player == null && currentUrl.isNotBlank() && !errorView.isShown) {
            playCurrent()
        } else {
            player?.play()
        }
        scheduleHideControls()
    }

    override fun onPause() {
        super.onPause()
        saveProgress()
        player?.pause()
        handler.removeCallbacks(controlsHideRunnable)
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        releasePlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (menuOpen) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_MENU) {
                closeMenu()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                prevChannel()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                nextChannel()
                return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CHANNEL_UP -> {
                toggleMenu()
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                finish()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                toggleControls()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun playCurrent() {
        val channel = channels.getOrNull(index) ?: return
        // 切换频道时先取消上一轮的延迟切源/重试，避免旧任务在新频道上误触发
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(switchRunnable)
        retryRunnable = null
        switchRunnable = null
        switching = false
        retryCount = 0
        sourceIndex = 0
        stallSince = 0L
        stallHandled = false
        playbackStarted = false
        bufferingSince = 0L
        isBuffering = false
        startedAt = System.currentTimeMillis()

        allUrls = channel.allUrls()
        allLabels = channel.allLabels()
        sourceOrder = applyQualityOrder(allUrls, allLabels)
        if (sourceOrder.isEmpty()) {
            showError("这个频道没有可用地址")
            return
        }
        currentUrl = allUrls[sourceOrder[0]]
        currentLabel = allLabels.getOrNull(sourceOrder[0]).orEmpty()
        titleText.text = ChannelNames.display(channel.name)
        updateSourceButton()
        loading.visibility = View.VISIBLE
        errorView.visibility = View.GONE
        showControls()

        releasePlayer()
        val dataSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(okhttpFactory())
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(dataSourceFactory)
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        loading.visibility = View.VISIBLE
                        isBuffering = true
                        if (bufferingSince == 0L) bufferingSince = System.currentTimeMillis()
                    }
                    Player.STATE_READY -> {
                        loading.visibility = View.GONE
                        isBuffering = false
                        bufferingSince = 0L
                        if (exo.playWhenReady) playbackStarted = true
                        hideError()
                    }
                    Player.STATE_ENDED -> {
                        // 直播流一般不会 ended；如果是点播，自动尝试下一个
                        nextChannel()
                    }
                    Player.STATE_IDLE -> {
                        // 错误后会进入 idle，具体错误在 onPlayerError 里处理
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlaybackFailure(error)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    loading.visibility = View.GONE
                    isBuffering = false
                    bufferingSince = 0L
                    stallSince = 0L
                    stallHandled = false
                    playbackStarted = true
                    saveProgress()
                }
            }
        })
        val mediaItem = MediaItem.Builder()
            .setUri(currentUrl)
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(1000L)
                    .setMinOffsetMs(500L)
                    .setMaxOffsetMs(8000L)
                    .build()
            )
            .build()
        exo.setMediaItem(mediaItem)
        exo.prepare()
        exo.play()
        scheduleHideControls()
    }

    private fun okhttpFactory(): androidx.media3.datasource.DataSource.Factory {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
        return androidx.media3.datasource.okhttp.OkHttpDataSource.Factory()
            .setOkHttpClient(client)
            .setUserAgent("Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
    }

    private fun releasePlayer() {
        playerView.player = null
        player?.release()
        player = null
    }

    private fun nextChannel() {
        if (channels.isEmpty()) return
        index = (index + 1) % channels.size
        playCurrent()
    }

    private fun prevChannel() {
        if (channels.isEmpty()) return
        index = if (index <= 0) channels.size - 1 else index - 1
        playCurrent()
    }

    /** 播放失败：有备用地址时立即切下一路，单地址才原地短重试；全部失败后走自动维护补源 */
    private fun handlePlaybackFailure(error: PlaybackException) {
        if (switching) return
        val channel = channels.getOrNull(index) ?: return
        val hasAlternate = sourceOrder.size > 1
        val canRetry = retryCount < 1 && allUrls.size <= 1 && isRetryable(error)
        if (canRetry) {
            retryCount++
            loading.visibility = View.VISIBLE
            errorText.text = "正在重试…（${error.errorCodeName}）"
            retryRunnable = Runnable { playCurrent() }
            handler.postDelayed(retryRunnable!!, RETRY_DELAY_MS)
            return
        }

        if (hasAlternate) {
            switchToNextSource()
            return
        }

        // 没有备用地址：先让自动维护去抓新地址，抓到就重新播放；抓不到再显示错误
        loading.visibility = View.VISIBLE
        errorText.text = "当前地址无法播放，正在尝试自动补源…"
        val candidate = MaintainService.autoMaintain(this, channel) {
            runOnUiThread {
                if (it != null && it.url.isNotBlank()) {
                    channels = MaintainService.decorate(this, channels)
                    val pos = channels.indexOfFirst { c -> c.name == channel.name }
                    if (pos >= 0) {
                        index = pos
                        playCurrent()
                    } else {
                        showError("当前地址无法播放，且未找到可用替代源")
                    }
                } else {
                    showError("当前地址无法播放，且未找到可用替代源")
                }
            }
        }
        if (candidate == null) {
            showError("当前地址无法播放：${error.errorCodeName}")
        }
    }

    private fun isRetryable(error: PlaybackException): Boolean {
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> true
            else -> false
        }
    }

    private fun switchToNextSource() {
        if (switching) return
        if (sourceOrder.size <= 1) {
            showError("当前地址无法播放")
            return
        }
        switching = true
        sourceIndex = (sourceIndex + 1) % sourceOrder.size
        val next = sourceOrder[sourceIndex]
        currentUrl = allUrls[next]
        currentLabel = allLabels.getOrNull(next).orEmpty()
        updateSourceButton()
        loading.visibility = View.VISIBLE
        errorView.visibility = View.GONE
        errorText.text = "正在切换备用源 ${sourceIndex + 1}/${sourceOrder.size}…"
        switchRunnable = Runnable {
            switching = false
            playCurrent()
        }
        handler.postDelayed(switchRunnable!!, FAST_SWITCH_DELAY_MS)
    }

    /** 起播阶段缓冲卡住：有备用地址就快速切源；已播放后仍给 6 秒缓冲，避免误切慢源 */
    private fun detectStall() {
        val p = player ?: return
        if (p.playbackState != Player.STATE_BUFFERING) {
            stallSince = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (stallSince == 0L) stallSince = now
        val threshold = if (!playbackStarted && sourceOrder.size > 1) {
            STALL_STARTUP_MS
        } else {
            STALL_MID_MS
        }
        if (now - stallSince >= threshold && !stallHandled) {
            stallHandled = true
            if (sourceOrder.size > 1) {
                switchToNextSource()
            } else {
                // 单地址卡住：交给错误/重试流程；这里只做一次状态提示
                errorText.text = "缓冲时间较长，正在等待网络…"
            }
        }
    }

    private fun showError(message: String) {
        loading.visibility = View.GONE
        errorView.visibility = View.VISIBLE
        errorText.text = message
        btnRetry.requestFocus()
    }

    private fun hideError() {
        errorView.visibility = View.GONE
    }

    private fun updateSourceButton() {
        val total = sourceOrder.size.coerceAtLeast(1)
        val current = (sourceIndex + 1).coerceIn(1, total)
        btnSwitchSource.text = "切换源 $current/$total"
        btnSwitchSource.visibility = View.VISIBLE
    }

    private fun manualSwitchSource() {
        if (sourceOrder.size <= 1) {
            // 单地址也允许手动重试，避免按钮看起来像失效
            playCurrent()
            return
        }
        switchToNextSource()
    }

    /** 按地址标签/URL 中的 4K、2160、HD、1080 等信息排序，高画质优先；同档保持原顺序 */
    private fun applyQualityOrder(urls: List<String>, labels: List<String>): List<Int> {
        return urls.indices.sortedWith(
            compareByDescending<Int> { Quality.ofAddress(labels.getOrNull(it).orEmpty(), urls[it]).rank }
                .thenBy { it }
        )
    }

    private fun saveProgress() {
        val p = player ?: return
        if (currentUrl.isBlank() || p.duration <= 0L) return
        val now = System.currentTimeMillis()
        if (now - lastProgressSave < 2000L) return
        lastProgressSave = now
        val channel = channels.getOrNull(index) ?: return
        historyStore.save(channel, p.currentPosition, p.duration)
    }

    private fun toggleControls() {
        if (controlsVisible) hideControls() else showControls()
    }

    private fun showControls() {
        controlsVisible = true
        controls.visibility = View.VISIBLE
        titleBar.visibility = View.VISIBLE
        scheduleHideControls()
    }

    private fun hideControls() {
        controlsVisible = false
        controls.visibility = View.GONE
        titleBar.visibility = View.GONE
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(controlsHideRunnable)
        controlsHideRunnable = Runnable { hideControls() }
        handler.postDelayed(controlsHideRunnable!!, 4500L)
    }

    // ---------------- 频道菜单 ----------------

    private fun toggleMenu() {
        if (menuOpen) closeMenu() else openMenu()
    }

    private fun openMenu() {
        menuOpen = true
        menuPanel.visibility = View.VISIBLE
        renderMenuSections()
        // 默认打开当前频道所在分区；若当前分区异常则回退到央视
        val current = channels.getOrNull(index)
        menuSection = current?.let { ChannelNames.section(it) } ?: ChannelNames.SEC_CCTV
        if (menuSection !in ChannelNames.KNOWN_SECTIONS) menuSection = ChannelNames.SEC_CCTV
        switchMenuSection(menuSection!!, focusFirst = true)
        menuClose.requestFocus()
    }

    private fun closeMenu() {
        menuOpen = false
        menuPanel.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun renderMenuSections() {
        menuSections.removeAllViews()
        val counts = LinkedHashMap<String, Int>()
        channels.forEach { c ->
            val sec = ChannelNames.section(c)
            counts[sec] = (counts[sec] ?: 0) + 1
        }
        val ordered = ChannelNames.KNOWN_SECTIONS
            .filter { it != ChannelNames.SEC_FAV }
            .plus(counts.keys.filter { it !in ChannelNames.KNOWN_SECTIONS })
            .distinct()
            .sortedBy { ChannelNames.sectionRank(it) }
        val density = resources.displayMetrics.density
        ordered.forEach { sec ->
            val tv = TextView(this)
            tv.text = ChannelNames.sectionLabel(sec)
            tv.textSize = 14f
            tv.gravity = android.view.Gravity.CENTER
            tv.setPadding(
                (10 * density).toInt(), (10 * density).toInt(),
                (10 * density).toInt(), (10 * density).toInt()
            )
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = (6 * density).toInt()
            tv.layoutParams = lp
            tv.isFocusable = true
            tv.isClickable = true
            tv.setOnClickListener { switchMenuSection(sec, focusFirst = true) }
            TvFocus.attach(tv)
            menuSections.addView(tv)
        }
        paintMenuSectionSelection()
    }

    private fun paintMenuSectionSelection() {
        for (i in 0 until menuSections.childCount) {
            val v = menuSections.getChildAt(i) as? TextView ?: continue
            val active = v.text.toString() == ChannelNames.sectionLabel(menuSection.orEmpty())
            v.setBackgroundResource(if (active) R.drawable.bg_section_selected else R.drawable.bg_section)
            v.setTextColor(
                resources.getColor(
                    if (active) R.color.text_on_accent else R.color.text_primary
                )
            )
        }
    }

    private fun switchMenuSection(section: String, focusFirst: Boolean) {
        if (section !in ChannelNames.KNOWN_SECTIONS) {
            android.util.Log.w("CineBoxSection", "player unknown section: $section")
            menuSection = ChannelNames.SEC_SAT
        } else {
            menuSection = section
        }
        val list = channels.filter { ChannelNames.section(it) == menuSection }
            .sortedWith(
                compareBy<Channel> { ChannelNames.sectionRank(ChannelNames.section(it)) }
                    .thenBy { ChannelNames.channelOrder(it).first }
                    .thenBy { ChannelNames.channelOrder(it).second }
                    .thenByDescending { Quality.of(it).rank }
            )
        channelAdapter.submit(list)
        menuTitle.text = ChannelNames.sectionLabel(menuSection!!)
        menuCount.text = "${list.size} 个频道"
        paintMenuSectionSelection()
        menuList.scrollToPosition(0)
        if (focusFirst) {
            menuList.post {
                menuList.scrollToPosition(0)
                val first = channelAdapter.firstPosition()
                if (first >= 0) {
                    val view = menuList.getChildAt(0)
                    view?.requestFocus()
                } else {
                    menuSections.getChildAt(0)?.requestFocus()
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    companion object {
        const val EXTRA_CHANNELS = "extra_channels"
        const val EXTRA_INDEX = "extra_index"

        private const val RETRY_DELAY_MS = 1_500L
        private const val FAST_SWITCH_DELAY_MS = 1_000L
        private const val STALL_STARTUP_MS = 12_000L
        private const val STALL_MID_MS = 6_000L
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 8_000

        fun start(context: Context, channel: Channel, channels: List<Channel>, index: Int) {
            val intent = Intent(context, PlayerActivity::class.java)
            intent.putStringArrayListExtra(
                EXTRA_CHANNELS,
                ArrayList(channels.map { it.toJson() })
            )
            intent.putExtra(EXTRA_INDEX, index)
            context.startActivity(intent)
        }
    }
}