package com.github.kr328.clash.service.clash.fluid

import android.content.Context
import android.os.Bundle
import com.github.kr328.clash.common.log.Log
import org.json.JSONObject
import java.util.UUID

/**
 * ColorOS 流体云（泛在服务 / 意图共享）端侧桥接。
 *
 * 协议依据 OPPO 开放平台《意图共享(端侧)》：
 *   authority = "IntelligentIntent"
 *   method    = "shareIntent"
 *   extras    = Bundle("intentData" -> IntelligentIntent JSON)
 *   result    = Bundle("result" -> ShareResult JSON { code, message })
 *
 * 说明：
 * - actionStatus: 0 创建 / 1 更新 / 2 结束卡片
 * - `intentName`、`entityName`、`serviceId` 正式值须向 OPPO 申请并完成包名白名单，
 *   否则通常会返回 10101001（应用无该意图共享权限）。
 * - 默认使用 OPPO 文档公开的调测样例标识（Example.Progress / TAXI / 999800001 / 999900001）。
 * - 进度状态（milestone）只在使用样例意图时附带样例值（打车的 vehicle_coming）；
 *   换成自己申请的意图 / 实体后不再发送，需要时在 [FluidCloudIntentBuilder.build] 传入。
 * - 在非 OPPO 设备、无该 Provider 或未授权时安全失败（返回 null 或非 0 code），
 *   由标准通知通道兜底，不影响代理本身。
 */
class OplusFluidCloudBridge(private val context: Context) {

    data class ShareResult(val code: Int, val message: String)

    /** 卡片进度状态：code 与 text 由意图在 OPPO 侧注册时约定 */
    data class Milestone(val code: Int, val text: String)

    private val isOplusDevice: Boolean by lazy {
        val identity = listOf(
            android.os.Build.MANUFACTURER,
            android.os.Build.BRAND,
            android.os.Build.DISPLAY,
        ).joinToString(" ").lowercase()

        identity.contains("oppo") ||
                identity.contains("oplus") ||
                identity.contains("oneplus") ||
                identity.contains("realme") ||
                identity.contains("coloros")
    }

    /** 是否值得尝试调用（仅 OPPO 系设备） */
    fun isAvailable(): Boolean = isOplusDevice

    fun share(intent: JSONObject): ShareResult? {
        if (!isOplusDevice) return null

        return try {
            val client = context.contentResolver.acquireUnstableContentProviderClient(AUTHORITY) ?: return null

            try {
                val extras = Bundle().apply {
                    putString(EXTRA_INTENT_DATA, intent.toString())
                }

                val result = client.call(METHOD_SHARE, null, extras) ?: return null
                val raw = result.getString(EXTRA_RESULT) ?: return null
                val json = JSONObject(raw)

                val shareResult = ShareResult(json.optInt("code", -1), json.optString("message"))

                if (shareResult.code != 0) {
                    Log.w("FluidCloud share rejected: code=${shareResult.code} message=${shareResult.message}")
                }

                shareResult
            } finally {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    runCatching { client.close() }
                }
            }
        } catch (e: Throwable) {
            Log.w("FluidCloud share failed: ${e.message}")
            null
        }
    }

    companion object {
        const val AUTHORITY = "IntelligentIntent"
        const val METHOD_SHARE = "shareIntent"
        const val EXTRA_INTENT_DATA = "intentData"
        const val EXTRA_RESULT = "result"

        const val ACTION_CREATE = 0
        const val ACTION_UPDATE = 1
        const val ACTION_END = 2

        // OPPO 公开文档中的调测样例标识（正式接入须替换为 OPPO 下发的值）
        const val SAMPLE_INTENT_NAME = "Example.Progress"
        const val SAMPLE_ENTITY_NAME = "TAXI"
        const val SAMPLE_FLUID_CLOUD_SERVICE_ID = "999900001"
        const val SAMPLE_LAUNCHER_SERVICE_ID = "999800001"

        /** 样例意图（Example.Progress / TAXI）对应的进度状态 */
        val SAMPLE_MILESTONE = Milestone(code = 30, text = "vehicle_coming")
    }
}

/**
 * IntelligentIntent 载荷构造器。
 * 字段结构参考《意图共享数据结构》与阿里云 EMAS《OPPO 流体云推送指南》。
 */
object FluidCloudIntentBuilder {
    fun build(
        intentName: String,
        entityName: String,
        entityId: String,
        fluidCloudServiceId: String,
        launcherServiceId: String,
        actionStatus: Int,
        title: String,
        content: String,
        milestone: OplusFluidCloudBridge.Milestone? = null,
        timestamp: Long = System.currentTimeMillis(),
        identifier: String = UUID.randomUUID().toString(),
    ): JSONObject {
        val root = JSONObject()

        root.put("intentName", intentName)
        root.put("identifier", identifier)
        root.put("timestamp", timestamp)

        root.put("serviceId", JSONObject().apply {
            put("launcher", launcherServiceId)
            put("fluidCloud", fluidCloudServiceId)
        })

        root.put("intentAction", JSONObject().apply {
            put("actionStatus", actionStatus)
        })

        root.put("intentEntity", JSONObject().apply {
            put("entityName", entityName)
            put("entityId", entityId)

            if (milestone != null) {
                put("milestone", JSONObject().apply {
                    put("code", milestone.code)
                    put("text", milestone.text)
                })
            }

            // 胶囊态文本（状态栏 / 通知中心胶囊）
            put("capsule", JSONObject().apply {
                put("legacyText", content)
                put("rightText", title)
            })

            // 展开态主要信息
            put("primary", JSONObject().apply {
                put("title", org.json.JSONArray().put(JSONObject().apply {
                    put("text", title)
                    put("color", "#FF10151F")
                    put("darkColor", "#FFF4F6FB")
                }))
                put("content", content)
            })
        })

        return root
    }
}
