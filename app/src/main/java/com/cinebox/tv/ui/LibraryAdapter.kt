package com.cinebox.tv.ui

import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.R
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.Quality

/**
 * 分区式海报墙：按「央视 / 卫视 / 地方台 / 港澳台 / 海外 / 其它」分组，
 * 每组一条标题，下面跟 5 列海报卡。
 */
class LibraryAdapter(
    private val onClick: (Channel) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_POSTER = 1
    }

    private class Row(val section: String, val channel: Channel?)

    private val rows = ArrayList<Row>()
    private var cardHeight = 0

    fun submit(list: List<Channel>, withHeader: Boolean = true) {
        rows.clear()
        list.groupBy { ChannelNames.section(it) }
            .entries
            .sortedBy { ChannelNames.sectionRank(it.key) }
            .forEach { (section, channels) ->
                if (withHeader) rows.add(Row(section, null))
                channels
                    .sortedWith(
                        compareByDescending<Channel> { Quality.of(it).rank }
                            .thenBy { ChannelNames.display(it.name) }
                    )
                    .forEach { rows.add(Row(section, it)) }
            }
        notifyDataSetChanged()
    }

    /** 由 Activity 按实际列宽算好 3:2 的卡片高度 */
    fun setCardHeight(height: Int) {
        if (height == cardHeight) return
        cardHeight = height
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int =
        if (rows[position].channel == null) TYPE_HEADER else TYPE_POSTER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inflater.inflate(R.layout.item_section_header, parent, false))
        } else {
            PosterHolder(inflater.inflate(R.layout.item_channel, parent, false))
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
            is PosterHolder -> {
                val channel = row.channel ?: return
                holder.bind(channel, row.section)
            }
        }
    }

    inner class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.section_title)
        val count: TextView = view.findViewById(R.id.section_count)
    }

    inner class PosterHolder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.channel_name)
        val group: TextView = view.findViewById(R.id.channel_group)
        val badge: TextView = view.findViewById(R.id.channel_badge)
        val logo: ImageView = view.findViewById(R.id.channel_logo)

        init {
            TvFocus.attach(view)
        }

        fun bind(channel: Channel, section: String) {
            name.text = ChannelNames.display(channel.name)
            group.text = section

            val level = Quality.of(channel)
            if (level == Quality.Level.UNKNOWN) {
                badge.visibility = View.GONE
            } else {
                badge.visibility = View.VISIBLE
                badge.text = level.label
            }

            if (cardHeight > 0) {
                val lp = itemView.layoutParams
                if (lp.height != cardHeight) {
                    lp.height = cardHeight
                    itemView.layoutParams = lp
                }
            }
            val width = itemView.layoutParams?.width ?: 0
            PosterLoader.load(logo, channel.logo, if (width > 0) width else 240)
            itemView.setOnClickListener { onClick(channel) }
        }
    }

    /** 给 GridLayoutManager 用的间距：中间留缝，最左最右贴边，标题行上下留白 */
    class Spacing(
        private val columns: Int,
        private val horizontal: Int,
        private val vertical: Int
    ) : RecyclerView.ItemDecoration() {

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val position = parent.getChildAdapterPosition(view)
            if (position == RecyclerView.NO_POSITION) return
            val type = parent.adapter?.getItemViewType(position)
            val lp = view.layoutParams as? GridLayoutManager.LayoutParams

            if (type == TYPE_HEADER) {
                outRect.set(0, vertical * 2, 0, vertical / 2)
                return
            }
            val column = lp?.spanIndex ?: 0
            outRect.left = column * horizontal / columns
            outRect.right = horizontal - (column + 1) * horizontal / columns
            outRect.bottom = vertical
        }
    }
}
