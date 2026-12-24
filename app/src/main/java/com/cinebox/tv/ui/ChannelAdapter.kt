package com.cinebox.tv.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.cinebox.tv.R
import com.cinebox.tv.data.Channel

/** 媒体库网格 */
class ChannelAdapter(
    private val onClick: (Channel) -> Unit
) : BaseAdapter() {

    private var items: List<Channel> = emptyList()

    fun submit(list: List<Channel>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Channel = items[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)

        val channel = items[position]
        view.findViewById<TextView>(R.id.channel_name).text = channel.name
        val subtitle = channel.group?.takeIf { it.isNotBlank() } ?: channel.sourceName
        view.findViewById<TextView>(R.id.channel_group).text = subtitle

        view.setOnClickListener { onClick(channel) }
        TvFocus.attach(view)
        return view
    }
}
