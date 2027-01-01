package com.github.kr328.clash.design.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.kr328.clash.design.R

/** 主页上可调整顺序的卡片；key 用于持久化顺序，默认顺序与 design_main.xml 中一致 */
enum class HomeCard(
    val key: String,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
) {
    Speed("speed", R.string.home_show_speed, R.drawable.ic_dashboard_speed),
    Node("node", R.string.home_show_node, R.drawable.ic_dashboard_node),
    ModeTraffic("mode_traffic", R.string.home_show_mode_traffic, R.drawable.ic_dashboard_route),
    Subscription("subscription", R.string.home_show_subscription, R.drawable.ic_dashboard_subscription),
    Entry("entry", R.string.home_card_entry, R.drawable.ic_baseline_apps),
    More("more", R.string.home_card_more, R.drawable.ic_baseline_settings),
    Ip("ip", R.string.home_show_ip, R.drawable.ic_dashboard_ip),
    Latency("latency", R.string.home_show_latency, R.drawable.ic_dashboard_globe);

    companion object {
        val DEFAULT_ORDER: List<HomeCard> = listOf(
            Speed, Node, ModeTraffic, Subscription, Entry, More, Ip, Latency
        )

        /** 解析存储的顺序字符串，缺失的卡片按默认顺序补齐 */
        fun parse(raw: String): List<HomeCard> {
            val result = ArrayList<HomeCard>(entries.size)

            raw.split(',').forEach { key ->
                entries.firstOrNull { it.key == key.trim() }?.let {
                    if (it !in result) result.add(it)
                }
            }

            DEFAULT_ORDER.forEach { if (it !in result) result.add(it) }
            entries.forEach { if (it !in result) result.add(it) }

            return result
        }

        fun encode(order: List<HomeCard>): String = order.joinToString(",") { it.key }
    }
}
