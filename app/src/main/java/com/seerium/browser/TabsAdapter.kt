package com.seerium.browser

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.seerium.browser.databinding.ItemTabBinding

class TabsAdapter(
    private val onSelect: (Tab) -> Unit,
    private val onClose: (Tab) -> Unit
) : RecyclerView.Adapter<TabsAdapter.VH>() {

    private var items: List<Tab> = emptyList()
    private var selectedId: Int = -1

    class VH(val b: ItemTabBinding) : RecyclerView.ViewHolder(b.root)

    fun submit(list: List<Tab>, selected: Tab?) {
        items = list.toList()
        selectedId = selected?.id ?: -1
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemTabBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val tab = items[position]
        val title = when {
            tab.isStart -> "Новая вкладка"
            tab.title.isNotBlank() -> tab.title
            tab.url.isNotBlank() -> tab.url
            else -> "Загрузка…"
        }
        holder.b.tabItemTitle.text = (if (tab.incognito) "🕶 " else "") + title
        holder.b.tabItemUrl.text = if (tab.isStart) "Стартовый экран Марата" else tab.url
        holder.b.tabItemRoot.setBackgroundResource(
            if (tab.id == selectedId) R.drawable.bg_item_selected else R.drawable.bg_item
        )
        holder.b.tabItemRoot.setOnClickListener { onSelect(tab) }
        holder.b.tabItemClose.setOnClickListener { onClose(tab) }
    }
}
