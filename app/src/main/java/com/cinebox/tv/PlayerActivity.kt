package com.cinebox.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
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

    private var menuDialog: AlertDialog? = null
    private var menuAdapter: MenuAdapter? = null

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
            }

            override fun onPlayerError(error: PlaybackException) {
                val ioProblem = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                if (ioProblem && retryCount < 1) {
                    retryCount++
                    errorView.visibility = View.VISIBLE
                    errorView.text = "连接不稳定，正在重试…"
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
                // 这个台的所有备用源都失败：提示但不阻塞，仍可从菜单/下一个台选别的台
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
                    append("\n\n可从「频道列表」换一个台，或按「下一个台」继续切。")
                }
                showControls(autoHide = false)
            }
        })

        playCurrent()

        playerView.requestFocus()
        showControls()
        handler.post(progressTicker)
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        menuDialog?.dismiss()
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

    private fun openChannelMenu() {
        if (playlist.isEmpty()) {
            toast("清单为空")
            return
        }
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_channel_menu, null)
        val list = view.findViewById<RecyclerView>(R.id.menu_list)
        list.layoutManager = LinearLayoutManager(this)
        menuAdapter = MenuAdapter(playlist, currentIndex) { idx ->
            switchTo(idx)
            menuDialog?.dismiss()
        }
        list.adapter = menuAdapter
        val startPos = menuAdapter?.rowPositionOf(currentIndex) ?: 0

        menuDialog = AlertDialog.Builder(this)
            .setTitle(R.string.player_menu_title)
            .setView(view)
            .setOnDismissListener { menuDialog = null; menuAdapter = null }
            .create()
        menuDialog?.setOnShowListener {
            list.post {
                list.scrollToPosition(startPos)
                list.findViewHolderForAdapterPosition(startPos)?.itemView?.requestFocus()
            }
        }
        menuDialog?.show()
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
        findViewById<View>(R.id.btn_next_channel).setOnClickListener {
            nextChannel()
            showControls()
        }
        findViewById<View>(R.id.btn_channel_list).setOnClickListener {
            openChannelMenu()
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

    /** 节目菜单列表：按分区分组，头部 + 频道行，当前台高亮 */
    private class MenuAdapter(
        private val channels: List<Channel>,
        private val current: Int,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        companion object {
            const val TYPE_HEADER = 0
            const val TYPE_CHANNEL = 1
        }

        private class Row(val section: String?, val channel: Channel?, val playlistIndex: Int)

        private class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.section_title)
            val count: TextView = view.findViewById(R.id.section_count)
        }

        private class ChannelHolder(view: View) : RecyclerView.ViewHolder(view) {
            val dot: View = view.findViewById(R.id.menu_current_dot)
            val name: TextView = view.findViewById(R.id.menu_channel_name)
            val group: TextView = view.findViewById(R.id.menu_channel_group)
            val badge: TextView = view.findViewById(R.id.menu_channel_badge)
        }

        private val rows = ArrayList<Row>()

        init {
            channels.groupBy { ChannelNames.section(it) }
                .entries
                .sortedBy { ChannelNames.sectionRank(it.key) }
                .forEach { (section, items) ->
                    rows.add(Row(section, null, -1))
                    items.sortedWith(
                        compareByDescending<Channel> { Quality.of(it).rank }
                            .thenBy { ChannelNames.display(it.name) }
                    ).forEach { ch ->
                        val idx = channels.indexOf(ch)
                        rows.add(Row(section, ch, idx))
                    }
                }
        }

        override fun getItemCount(): Int = rows.size

        /** 清单序号 -> 列表行号（含分区标题行） */
        fun rowPositionOf(playlistIndex: Int): Int {
            rows.forEachIndexed { i, r -> if (r.playlistIndex == playlistIndex) return i }
            return 0
        }

        override fun getItemViewType(position: Int): Int =
            if (rows[position].channel == null) TYPE_HEADER else TYPE_CHANNEL

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                HeaderHolder(inflater.inflate(R.layout.item_section_header, parent, false))
            } else {
                ChannelHolder(inflater.inflate(R.layout.item_menu_channel, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            when (holder) {
                is HeaderHolder -> {
                    holder.title.text = row.section
                    val count = rows.count { it.channel != null && it.section == row.section }
                    holder.count.text = "$count 个频道"
                }
                is ChannelHolder -> {
                    val ch = row.channel ?: return
                    val isCurrent = row.playlistIndex == current
                    holder.name.text = ChannelNames.display(ch.name)
                    holder.group.text = ChannelNames.section(ch)
                    val level = Quality.of(ch)
                    if (level == Quality.Level.UNKNOWN) {
                        holder.badge.visibility = View.GONE
                    } else {
                        holder.badge.visibility = View.VISIBLE
                        holder.badge.text = level.label
                    }
                    holder.dot.visibility = if (isCurrent) View.VISIBLE else View.GONE
                    holder.itemView.isSelected = isCurrent
                    holder.itemView.setOnClickListener { onClick(row.playlistIndex) }
                }
            }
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
