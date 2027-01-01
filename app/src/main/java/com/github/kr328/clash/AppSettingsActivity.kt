package com.github.kr328.clash

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import com.github.kr328.clash.backup.BackupManager
import com.github.kr328.clash.common.util.componentName
import com.github.kr328.clash.design.AppSettingsDesign
import com.github.kr328.clash.design.model.Behavior
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.ApplicationObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.github.kr328.clash.design.R as DesignR

class AppSettingsActivity : BaseActivity<AppSettingsDesign>(), Behavior {
    override suspend fun main() {
        val design = AppSettingsDesign(
            this,
            uiStore,
            ServiceStore(this),
            this,
            clashRunning,
        )

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ClashStart, Event.ClashStop, Event.ServiceRecreated ->
                            recreate()
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        AppSettingsDesign.Request.ReCreateAllActivities ->
                            ApplicationObserver.createdActivities.forEach { activity ->
                                activity.recreate()
                            }
                        AppSettingsDesign.Request.ExportBackup ->
                            exportBackup()
                        AppSettingsDesign.Request.ImportBackup ->
                            importBackup()
                    }
                }
            }
        }
    }

    private suspend fun exportBackup() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val uri = startActivityForResult(
                ActivityResultContracts.CreateDocument("application/zip"),
                "ClashMetaForColorOS-backup-$stamp.zip"
            ) ?: return

            val ok = withContext(Dispatchers.IO) {
                BackupManager.export(this@AppSettingsActivity, uri)
            }

            Toast.makeText(
                this,
                if (ok) DesignR.string.backup_exported else DesignR.string.backup_export_failed,
                Toast.LENGTH_SHORT
            ).show()
        } catch (_: Throwable) {
            // 用户取消或写入失败
        }
    }

    private suspend fun importBackup() {
        if (clashRunning) {
            Toast.makeText(this, DesignR.string.backup_need_stop, Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val uri = startActivityForResult(
                ActivityResultContracts.OpenDocument(),
                arrayOf("*/*")
            ) ?: return

            val ok = withContext(Dispatchers.IO) {
                // 先结束后台服务进程，释放配置数据库，避免恢复后旧进程回写
                try {
                    getSystemService<ActivityManager>()?.killBackgroundProcesses(packageName)
                    Thread.sleep(300)
                } catch (_: Throwable) {
                }

                BackupManager.restore(this@AppSettingsActivity, uri)
            }

            if (!ok) {
                Toast.makeText(this, DesignR.string.backup_import_failed, Toast.LENGTH_LONG).show()
                return
            }

            AlertDialog.Builder(this)
                .setTitle(DesignR.string.backup_imported_title)
                .setMessage(DesignR.string.backup_imported_message)
                .setCancelable(false)
                .setPositiveButton(DesignR.string.backup_restart) { _, _ -> restartApplication() }
                .show()
        } catch (_: Throwable) {
            // 用户取消或恢复失败
        }
    }

    private fun restartApplication() {
        try {
            finishAffinity()
        } catch (_: Throwable) {
        }
        try {
            getSystemService<ActivityManager>()?.killBackgroundProcesses(packageName)
        } catch (_: Throwable) {
        }
        Process.killProcess(Process.myPid())
    }

    override var autoRestart: Boolean
        get() {
            val status = packageManager.getComponentEnabledSetting(
                RestartReceiver::class.componentName
            )

            return status == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        set(value) {
            val status = if (value)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED

            packageManager.setComponentEnabledSetting(
                RestartReceiver::class.componentName,
                status,
                PackageManager.DONT_KILL_APP,
            )
        }

}
