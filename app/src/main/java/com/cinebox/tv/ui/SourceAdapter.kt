package com.cinebox.tv.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.cinebox.tv.R
import com.cinebox.tv.data.Source

/** 订阅源列表 */
class SourceAdapter(
    private val onClick: (Source) -> Unit,
    private val onDelete: (Source) -> Unit
) : BaseAdapter() {

    private var items: List<Source> = emptyList()
    private var counts: Map<String, Int> = emptyMap()

    fun submit(list: List<Source>, counts: Map<String, Int>) {
        items = list
        this.counts = counts
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Source = items[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(parent.context).inflate(R.layout.item_source, parent, false)

        val source = items[position]
        view.findViewById<TextView>(R.id.source_name).text = source.name
        view.findViewById<TextView>(R.id.source_url).text = source.url

        val count = counts[source.id]
        view.findViewById<TextView>(R.id.source_count).text =
            if (count == null) "" else "$count 条"

        view.setOnClickListener { onClick(source) }
        view.findViewById<View>(R.id.source_delete).setOnClickListener { onDelete(source) }

        TvFocus.attach(view)
        return view
    }
}
