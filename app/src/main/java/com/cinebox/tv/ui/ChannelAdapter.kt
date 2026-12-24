package com.cinebox.tv.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import com.cinebox.tv.R
import com.cinebox.tv.data.Channel
import com.cinebox.tv.data.Quality

/** 媒体库海报墙 */
class ChannelAdapter(
    private val onClick: (Channel) -> Unit
) : BaseAdapter() {

    private var items: List<Channel> = emptyList()
    private var cardWidth = 0
    private var cardHeight = 0

    fun submit(list: List<Channel>) {
        items = list
        notifyDataSetChanged()
    }

    /** 由 MainActivity 按屏幕宽度算出列宽与 3:2 高度后传入 */
    fun setCardSize(width: Int, height: Int) {
        if (width == cardWidth && height == cardHeight) return
        cardWidth = width
        cardHeight = height
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Channel = items[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)

        if (cardHeight > 0) {
            val lp = view.layoutParams
            if (lp != null && lp.height != cardHeight) {
                lp.height = cardHeight
                view.layoutParams = lp
            }
        }

        val channel = items[position]

        val nameView = view.findViewById<TextView>(R.id.channel_name)
        nameView.text = channel.name
        val subtitle = channel.group?.takeIf { it.isNotBlank() } ?: channel.sourceName
        view.findViewById<TextView>(R.id.channel_group).text = subtitle

        val badge = view.findViewById<TextView>(R.id.channel_badge)
        val level = Quality.of(channel)
        if (level == Quality.Level.UNKNOWN) {
            badge.visibility = View.GONE
        } else {
            badge.visibility = View.VISIBLE
            badge.text = level.label
        }

        PosterLoader.load(
            view.findViewById<ImageView>(R.id.channel_logo),
            channel.logo,
            if (cardWidth > 0) cardWidth else 240
        )

        view.setOnClickListener { onClick(channel) }
        TvFocus.attach(view)
        return view
    }
}
