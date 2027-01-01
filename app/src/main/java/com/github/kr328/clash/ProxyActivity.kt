package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.design.ProxyDesign
import com.github.kr328.clash.design.model.ProxyState
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

class ProxyActivity : BaseActivity<ProxyDesign>() {
    override suspend fun main() {
        val mode = withClash { queryOverride(Clash.OverrideSlot.Session).mode }
        val names = withClash { queryProxyGroupNames(uiStore.proxyExcludeNotSelectable) }
        val states = List(names.size) { ProxyState("?") }
        val unorderedStates = names.indices.map { names[it] to states[it] }.toMap()
        val reloadLock = Semaphore(10)

        val design = ProxyDesign(
            this,
            mode,
            names,
            uiStore
        )

        setContentDesign(design)

        design.requests.send(ProxyDesign.Request.ReloadAll)

        suspend fun reloadGroup(index: Int, keepTesting: Boolean) {
            val group = reloadLock.withPermit {
                withClash {
                    queryProxyGroup(names[index], uiStore.proxySort)
                }
            }
            val state = states[index]

            state.now = group.now

            design.updateGroup(
                index,
                group.proxies,
                group.type == "Selector",
                state,
                unorderedStates,
                keepTesting,
            )
        }

        // FlClash 式秒测速：对分组里每个节点单独并发测速，边测边把结果刷进列表
        suspend fun testGroupDelay(index: Int) {
            val group = try {
                withClash {
                    queryProxyGroup(names[index], uiStore.proxySort)
                }
            } catch (_: Throwable) {
                design.requests.trySend(ProxyDesign.Request.Reload(index))

                return
            }

            val targets = group.proxies.filter { it.type.lowercase() !in SPECIAL_TEST_TYPES }

            if (targets.isEmpty()) {
                design.requests.trySend(ProxyDesign.Request.Reload(index))

                return
            }

            val remaining = AtomicInteger(targets.size)
            val limit = Semaphore(PROXY_TEST_CONCURRENCY)

            try {
                coroutineScope {
                    targets.forEach { proxy ->
                        launch(Dispatchers.IO) {
                            try {
                                limit.withPermit {
                                    withClash {
                                        proxyDelay(proxy.name, "", PROXY_TEST_TIMEOUT_MS)
                                    }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                remaining.decrementAndGet()
                            }
                        }
                    }

                    while (remaining.get() > 0 && currentCoroutineContext().isActive) {
                        delay(STREAM_UPDATE_INTERVAL_MS)

                        try {
                            reloadGroup(index, keepTesting = true)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
            }

            try {
                reloadGroup(index, keepTesting = false)
            } catch (_: Throwable) {
                design.requests.trySend(ProxyDesign.Request.Reload(index))
            }
        }

        // 长按单个节点：只测这一个节点，结果写回延迟历史后刷新该分组
        suspend fun testSingleProxy(index: Int, name: String) {
            try {
                withClash {
                    proxyDelay(name, "", SINGLE_TEST_TIMEOUT_MS)
                }
            } catch (_: Throwable) {
            }

            try {
                reloadGroup(index, keepTesting = true)
            } catch (_: Throwable) {
                design.requests.trySend(ProxyDesign.Request.Reload(index))
            }
        }

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ProfileLoaded -> {
                            val newNames = withClash {
                                queryProxyGroupNames(uiStore.proxyExcludeNotSelectable)
                            }

                            if (newNames != names) {
                                startActivity(ProxyActivity::class.intent)

                                finish()
                            }
                        }
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        ProxyDesign.Request.ReLaunch -> {
                            startActivity(ProxyActivity::class.intent)

                            finish()
                        }
                        ProxyDesign.Request.ReloadAll -> {
                            names.indices.forEach { idx ->
                                design.requests.trySend(ProxyDesign.Request.Reload(idx))
                            }
                        }
                        is ProxyDesign.Request.Reload -> {
                            launch {
                                val group = reloadLock.withPermit {
                                    withClash {
                                        queryProxyGroup(names[it.index], uiStore.proxySort)
                                    }
                                }
                                val state = states[it.index]

                                state.now = group.now

                                design.updateGroup(
                                    it.index,
                                    group.proxies,
                                    group.type == "Selector",
                                    state,
                                    unorderedStates
                                )
                            }
                        }
                        is ProxyDesign.Request.Select -> {
                            withClash {
                                patchSelector(names[it.index], it.name)

                                states[it.index].now = it.name
                            }

                            design.requestRedrawVisible()
                        }
                        is ProxyDesign.Request.UrlTest -> {
                            launch {
                                testGroupDelay(it.index)
                            }
                        }
                        is ProxyDesign.Request.UrlTestSingle -> {
                            launch {
                                testSingleProxy(it.index, it.name)
                            }
                        }
                        is ProxyDesign.Request.PatchMode -> {
                            design.showModeSwitchTips()

                            withClash {
                                val o = queryOverride(Clash.OverrideSlot.Session)

                                o.mode = it.mode

                                patchOverride(Clash.OverrideSlot.Session, o)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** 单个节点测速超时（毫秒） */
        private const val PROXY_TEST_TIMEOUT_MS = 2000

        /** 长按单节点测速的超时（毫秒） */
        private const val SINGLE_TEST_TIMEOUT_MS = 2000

        /** 同时测速的节点数上限 */
        private const val PROXY_TEST_CONCURRENCY = 12

        /** 测速过程中列表刷新间隔 */
        private const val STREAM_UPDATE_INTERVAL_MS = 220L

        /** 不参与测速的特殊出站 */
        private val SPECIAL_TEST_TYPES = setOf("direct", "reject", "rejectdrop", "pass", "compatible", "dns")
    }
}
