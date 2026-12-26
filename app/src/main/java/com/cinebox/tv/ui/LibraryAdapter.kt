package com.cinebox.tv.ui

import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.R
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.Quality

/**
 * 分区式文字清单：按「央视 / 卫视 / 地方台 / 海南 / 港澳台 / 海外 / 其它」分组，
 * 每组一条标题，下面是单列纵向频道行。
 *
 * 这里刻意做得很保守：
 *  - rows 是一次性构建好的不可变快照，替换完再 notifyDataSetChanged，绝不让列表处于半成品状态
 *  - getItemViewType / onBindViewHolder 全部带越界保护，RecyclerView 在预取、复用、
 *    notify 之后仍可能拿旧 position 来问，越界不能让整个 App 崩掉
 *  - 行内的 View 都用可空查找 + 安全调用，布局改了 id 也不会 NPE
 */
class LibraryAdapter(
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_POSTER = 1
        const val TYPE_MOVIE_CARD = 2
    }

    class Row(val section: String, val channel: Channel?)

    private var rows: List<Row> = emptyList()

    /** 电影分区使用方块卡片网格；其它分区仍用单列文字行 */
    private var cardMode = false

    fun setCardMode(enabled: Boolean) {
        if (cardMode == enabled) return
        cardMode = enabled
        notifyDataSetChanged()
    }

    fun submit(list: List<Channel>, withHeader: Boolean = true) {
        val built = ArrayList<Row>(list.size + 8)
        list.groupBy { ChannelNames.section(it) }
            .entries
            .sortedBy { ChannelNames.sectionRank(it.key) }
            .forEach { (section, channels) ->
                if (withHeader) built.add(Row(section, null))
                channels
                    .sortedWith(
                        compareByDescending<Channel> { Quality.of(it).rank }
                            .thenBy { ChannelNames.display(it.name) }
                    )
                    .forEach { built.add(Row(section, it)) }
            }
        rows = built
        notifyDataSetChanged()
    }

    /** 找到某频道在清单里的行号，找不到返回 -1 */
    fun positionOf(channel: Channel): Int = rows.indexOfFirst { row ->
        row.channel != null && row.channel.url == channel.url && row.channel.name == channel.name
    }

    /** 第一个真实频道行的位置（用于切换分区后归零滚动/移焦），没有则 -1 */
    fun firstChannelPosition(): Int = rows.indexOfFirst { it.channel != null }

    override fun getItemCount(): Int = rows.size

    private fun rowAt(position: Int): Row? = rows.getOrNull(position)

    override fun getItemViewType(position: Int): Int {
        val row = rowAt(position) ?: return TYPE_POSTER
        if (row.channel == null) return TYPE_HEADER
        return if (cardMode) TYPE_MOVIE_CARD else TYPE_POSTER
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderHolder(inflater.inflate(R.layout.item_section_header, parent, false))
            TYPE_MOVIE_CARD -> MovieCardHolder(inflater.inflate(R.layout.item_movie_card, parent, false))
            else -> ChannelHolder(inflater.inflate(R.layout.item_channel, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rowAt(position) ?: return
        when (holder) {
            is HeaderHolder -> {
                val title = row.section
                holder.title?.text = title
                holder.count?.text = "${rows.count { it.channel != null && it.section == title }} 个频道"
            }
            is ChannelHolder -> {
                val channel = row.channel ?: return
                holder.bind(channel)
            }
            is MovieCardHolder -> {
                val channel = row.channel ?: return
                holder.bind(channel)
            }
        }
    }

    inner class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView? = view.findViewById(R.id.section_title)
        val count: TextView? = view.findViewById(R.id.section_count)
    }

    inner class ChannelHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView? = view.findViewById(R.id.channel_name)
        private val badge: TextView? = view.findViewById(R.id.channel_badge)
        private val logo: ImageView? = view.findViewById(R.id.channel_logo)

        init {
            TvFocus.attach(view)
        }

        fun bind(channel: Channel) {
            name?.text = ChannelNames.display(channel.name)
            // 失效直播地址整行标灰；健康巡检标记的不可用频道显示状态。
            name?.alpha = if (channel.unavailable) 0.45f else 1f

            val level = Quality.of(channel)
            when {
                channel.unavailable -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = "暂不可用"
                }
                channel.isNew -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = "新"
                }
                level == Quality.Level.UNKNOWN -> badge?.visibility = View.GONE
                else -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = level.label
                }
            }

            logo?.let { PosterLoader.load(it, channel.logo, 120) }
            itemView.setOnClickListener { onClick(channel) }
        }
    }

    /** 电影方块卡片：海报位 16:9，无台标时显示首字占位，角标显示清晰度/状态 */
    inner class MovieCardHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView? = view.findViewById(R.id.movie_name)
        private val badge: TextView? = view.findViewById(R.id.movie_badge)
        private val logo: ImageView? = view.findViewById(R.id.movie_logo)
        private val initial: TextView? = view.findViewById(R.id.movie_initial)
        private val poster: View? = view.findViewById(R.id.movie_poster)

        init {
            TvFocus.attach(view)
        }

        fun bind(channel: Channel) {
            val display = ChannelNames.display(channel.name)
            name?.text = display
            name?.alpha = if (channel.unavailable) 0.45f else 1f

            val level = Quality.of(channel)
            when {
                channel.unavailable -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = "暂不可用"
                }
                channel.isNew -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = "新"
                }
                level == Quality.Level.UNKNOWN -> badge?.visibility = View.GONE
                else -> {
                    badge?.visibility = View.VISIBLE
                    badge?.text = level.label
                }
            }

            if (!channel.logo.isNullOrBlank()) {
                logo?.visibility = View.VISIBLE
                initial?.visibility = View.GONE
                logo?.let { PosterLoader.load(it, channel.logo, 240) }
            } else {
                logo?.visibility = View.GONE
                initial?.visibility = View.VISIBLE
                initial?.text = display.take(1)
            }

            // 海报宽度随列数变化，按 16:9 校正高度，避免固定高度在不同密度下比例失调
            poster?.post {
                val w = poster.width
                if (w > 0) {
                    val target = (w * 9f / 16f).toInt()
                    val lp = poster.layoutParams
                    if (lp.height != target) {
                        lp.height = target
                        poster.layoutParams = lp
                    }
                }
            }

            itemView.setOnClickListener { onClick(channel) }
        }
    }

    /** 给列表用的间距：纵向每行留缝，头部上下留白 */
    class Spacing(
        @Suppress("unused") private val columns: Int,
        @Suppress("unused") private val horizontal: Int,
        private val vertical: Int
    ) : RecyclerView.ItemDecoration() {

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            outRect.left = 0
            outRect.right = 0
            outRect.bottom = vertical
            // 直接问这个 View 自己的类型，不再用 position 反查 adapter 数据：
            // layout / 预取过程中 position 可能已经过期，反查会越界
            val type = runCatching { parent.getChildViewHolder(view).itemViewType }
                .getOrNull() ?: TYPE_POSTER
            if (type == TYPE_HEADER) outRect.top = vertical
        }
    }
}
