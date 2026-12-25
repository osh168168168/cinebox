package com.cinebox.tv.ui

import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cinebox.tv.R
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.ChannelNames
import com.cinebox.tv.data.Quality

/**
 * 分区式文字清单：按「央视 / 卫视 / 地方台 / 海南 / 港澳台 / 海外 / 其它」分组，
 * 每组一条标题，下面是单列纵向频道行。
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

    /** 找到某频道在清单里的行号，找不到返回 -1 */
    fun positionOf(channel: Channel): Int {
        rows.forEachIndexed { i, row ->
            if (row.channel != null &&
                row.channel.url == channel.url &&
                row.channel.name == channel.name
            ) return i
        }
        return -1
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int =
        if (rows[position].channel == null) TYPE_HEADER else TYPE_POSTER

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inflater.inflate(R.layout.item_section_header, parent, false))
        } else {
            ChannelHolder(inflater.inflate(R.layout.item_channel, parent, false))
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
                val channel = row.channel ?: return
                holder.bind(channel, row.section)
            }
        }
    }

    inner class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.section_title)
        val count: TextView = view.findViewById(R.id.section_count)
    }

    inner class ChannelHolder(view: View) : RecyclerView.ViewHolder(view) {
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

            PosterLoader.load(logo, channel.logo, 120)
            itemView.setOnClickListener { onClick(channel) }
        }
    }

    /** 给列表用的间距：纵向每行留缝，头部上下留白 */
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
            outRect.left = 0
            outRect.right = 0
            outRect.bottom = vertical
            if (type == TYPE_HEADER) outRect.top = vertical
        }
    }
}
