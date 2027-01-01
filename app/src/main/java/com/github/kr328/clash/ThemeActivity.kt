package com.github.kr328.clash

import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.design.ThemeDesign
import com.github.kr328.clash.design.theme.HomeTheme
import com.github.kr328.clash.util.ApplicationObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import com.github.kr328.clash.design.R as DesignR

class ThemeActivity : BaseActivity<ThemeDesign>() {
    override suspend fun main() {
        val design = ThemeDesign(this, uiStore)

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                design.requests.onReceive {
                    when (it) {
                        ThemeDesign.Request.ReCreateAllActivities ->
                            ApplicationObserver.createdActivities.forEach { activity ->
                                activity.recreate()
                            }
                        ThemeDesign.Request.PickWallpaper ->
                            pickWallpaper()
                        ThemeDesign.Request.RemoveWallpaper ->
                            removeWallpaper()
                    }
                }
            }
        }
    }

    private suspend fun pickWallpaper() {
        try {
            val uri = startActivityForResult(
                ActivityResultContracts.OpenDocument(),
                arrayOf("image/*")
            ) ?: return

            val ok = withContext(Dispatchers.IO) {
                try {
                    val file = HomeTheme.wallpaperFile(this@ThemeActivity)
                    file.parentFile?.mkdirs()

                    val tmp = File(file.parentFile, "wallpaper.tmp")
                    tmp.delete()

                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output) }
                    } ?: return@withContext false

                    file.delete()

                    tmp.renameTo(file) && file.length() > 0L
                } catch (_: Throwable) {
                    false
                }
            }

            if (ok) {
                uiStore.homeWallpaperEnabled = true
                recreate()
            } else {
                Toast.makeText(this, DesignR.string.home_wallpaper_pick_failed, Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
        }
    }

    private suspend fun removeWallpaper() {
        withContext(Dispatchers.IO) {
            try {
                HomeTheme.wallpaperFile(this@ThemeActivity).delete()
            } catch (_: Throwable) {
            }
        }

        uiStore.homeWallpaperEnabled = false
        recreate()
    }
}
