package com.github.kr328.clash.design.dialog

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.model.HomeCard
import java.util.Collections

/** 主页卡片排序对话框：长按拖动调整上下顺序，确定后回调新顺序 */
fun showCardOrderDialog(
    context: Context,
    current: List<HomeCard>,
    onChanged: (List<HomeCard>) -> Unit,
) {
    val order = current.toMutableList()
    val orderAdapter = CardOrderAdapter(context, order)

    val recycler = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        setAdapter(orderAdapter)
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        clipToPadding = false
        setPadding(0, 12, 0, 12)
    }

    val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
    ) {
        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean {
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition

            if (from < 0 || to < 0) return false

            Collections.swap(orderAdapter.items, from, to)
            orderAdapter.notifyItemMoved(from, to)
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)

            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                viewHolder?.itemView?.alpha = 0.6f
            }
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            viewHolder.itemView.alpha = 1f
        }
    })

    touchHelper.attachToRecyclerView(recycler)

    val dialog = AlertDialog.Builder(context)
        .setTitle(R.string.home_card_order)
        .setMessage(R.string.home_card_order_summary)
        .setView(recycler)
        .setPositiveButton(android.R.string.ok, null)
        .setNeutralButton(R.string.home_card_order_reset, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()

    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            onChanged(order.toList())
            dialog.dismiss()
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            order.clear()
            order.addAll(HomeCard.DEFAULT_ORDER)
            orderAdapter.notifyDataSetChanged()
        }
    }

    dialog.show()
}

private class CardOrderAdapter(
    private val context: Context,
    val items: MutableList<HomeCard>,
) : RecyclerView.Adapter<CardOrderAdapter.Holder>() {
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.card_icon)
        val title: TextView = view.findViewById(R.id.card_title)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(context).inflate(R.layout.item_card_order, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]

        holder.icon.setImageResource(item.iconRes)
        holder.title.text = context.getString(item.titleRes)
    }

    override fun getItemCount(): Int = items.size
}
