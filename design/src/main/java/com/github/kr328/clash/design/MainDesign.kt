package com.github.kr328.clash.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.core.util.downloadBytes
import com.github.kr328.clash.core.util.trafficDownload
import com.github.kr328.clash.core.util.trafficTotal
import com.github.kr328.clash.core.util.trafficUpload
import com.github.kr328.clash.core.util.uploadBytes
import com.github.kr328.clash.design.databinding.DesignAboutBinding
import com.github.kr328.clash.design.databinding.DesignMainBinding
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainDesign(context: Context) : Design<MainDesign.Request>(context) {
    enum class Request {
        ToggleStatus,
        OpenProxy,
        OpenProfiles,
        OpenProviders,
        OpenLogs,
        OpenSettings,
        OpenHelp,
        OpenAbout,
        SwitchRuleMode,
        SwitchGlobalMode,
        SwitchDirectMode,
    }

    private val binding = DesignMainBinding
        .inflate(context.layoutInflater, context.root, false)

    private val colorPrimary =
        context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)

    // 「已停止」的配色就是布局里写的那一套，切回去时直接还原
    private val stoppedTitleColors = binding.statusTitle.textColors
    private val stoppedSummaryColors = binding.statusSummary.textColors
    private val stoppedPowerTint = ImageViewCompat.getImageTintList(binding.statusPower)

    private var statusStyle: Boolean? = null

    override val root: View
        get() = binding.root

    suspend fun setProfileName(name: String?) {
        withContext(Dispatchers.Main) {
            binding.profileName = name
        }
    }

    suspend fun setClashRunning(running: Boolean) {
        withContext(Dispatchers.Main) {
            if (!running) {
                binding.speedChart.clear()
            }

            binding.clashRunning = running

            applyStatusStyle(running)
        }
    }

    /** @param now 当前速率（上传/下载打包的 Traffic） @param total 已转发总量 */
    suspend fun setTraffic(now: Long, total: Long) {
        withContext(Dispatchers.Main) {
            binding.uploadSpeed = context.getString(R.string.format_traffic_speed, now.trafficUpload())
            binding.downloadSpeed = context.getString(R.string.format_traffic_speed, now.trafficDownload())
            binding.forwarded = total.trafficTotal()
            binding.uploadTotal = context.getString(R.string.format_traffic_upload, total.trafficUpload())
            binding.downloadTotal = context.getString(R.string.format_traffic_download, total.trafficDownload())

            binding.speedChart.push(now.uploadBytes(), now.downloadBytes())
            binding.trafficRatio.setValues(total.uploadBytes(), total.downloadBytes())
        }
    }

    suspend fun setMode(mode: TunnelState.Mode) {
        withContext(Dispatchers.Main) {
            binding.tunnelMode = mode
            binding.mode = when (mode) {
                TunnelState.Mode.Direct -> context.getString(R.string.direct_mode)
                TunnelState.Mode.Global -> context.getString(R.string.global_mode)
                TunnelState.Mode.Rule -> context.getString(R.string.rule_mode)
                else -> context.getString(R.string.rule_mode)
            }
        }
    }

    suspend fun setHasProviders(has: Boolean) {
        withContext(Dispatchers.Main) {
            binding.hasProviders = has
        }
    }

    suspend fun showAbout(versionName: String) {
        withContext(Dispatchers.Main) {
            val binding = DesignAboutBinding.inflate(context.layoutInflater).apply {
                this.versionName = versionName
            }

            AlertDialog.Builder(context)
                .setView(binding.root)
                .show()
        }
    }

    private fun applyStatusStyle(running: Boolean) {
        if (statusStyle == running)
            return

        statusStyle = running

        if (running) {
            val white = ColorStateList.valueOf(Color.WHITE)

            binding.statusCard.background = createRunningBackground()
            binding.statusTitle.setTextColor(white)
            binding.statusSummary.setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0xD9))
            binding.statusPower.setBackgroundResource(R.drawable.bg_dashboard_chip)
            ImageViewCompat.setImageTintList(binding.statusPower, white)
        } else {
            binding.statusCard.background =
                ContextCompat.getDrawable(context, R.drawable.bg_dashboard_card_clickable)
            binding.statusTitle.setTextColor(stoppedTitleColors)
            binding.statusSummary.setTextColor(stoppedSummaryColors)
            binding.statusPower.setBackgroundResource(R.drawable.bg_dashboard_icon)
            ImageViewCompat.setImageTintList(binding.statusPower, stoppedPowerTint)
        }
    }

    // 运行中的状态卡：主题色斜向渐变，右上角叠一团柔和高光，按压水波纹按卡片圆角裁切
    private fun createRunningBackground(): Drawable {
        val radius = context.resources.getDimension(R.dimen.dashboard_card_radius)
        val density = context.resources.displayMetrics.density

        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(colorPrimary, ColorUtils.blendARGB(colorPrimary, Color.WHITE, 0.24f)),
        )
        base.cornerRadius = radius

        val glow = GradientDrawable()
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT)
        glow.setGradientRadius(220f * density)
        glow.setGradientCenter(0.92f, 0.08f)
        glow.setColors(intArrayOf(0x47FFFFFF, 0x00FFFFFF))
        glow.cornerRadius = radius

        return RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            LayerDrawable(arrayOf<Drawable>(base, glow)),
            null,
        )
    }

    init {
        binding.self = this

        // 卡片里的行用的是直角水波纹，统一按卡片圆角裁掉
        listOf(
            binding.statusCard,
            binding.speedCard,
            binding.modeCard,
            binding.trafficCard,
            binding.entryCard,
            binding.moreCard,
        ).forEach { it.clipToOutline = true }

        binding.uploadSpeed = context.getString(R.string.format_traffic_speed, 0L.trafficUpload())
        binding.downloadSpeed = context.getString(R.string.format_traffic_speed, 0L.trafficDownload())
        binding.forwarded = 0L.trafficTotal()
        binding.uploadTotal = context.getString(R.string.format_traffic_upload, 0L.trafficUpload())
        binding.downloadTotal = context.getString(R.string.format_traffic_download, 0L.trafficDownload())

        applyStatusStyle(false)
    }

    fun request(request: Request) {
        requests.trySend(request)
    }
}
