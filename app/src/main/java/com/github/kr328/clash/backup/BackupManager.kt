package com.github.kr328.clash.backup

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 本地备份 / 恢复：把配置（profiles 数据库 + imported/pending/processing 文件）、
 * 覆写（files/clash 下除 Geo 数据外的文件）以及全部 SharedPreferences 打成 zip。
 *
 * 恢复时要求 VPN 已停止，写入磁盘后由界面提示重启应用生效（避免旧内存缓存覆盖新数据）。
 */
object BackupManager {
    private const val META_ENTRY = "meta.json"
    private const val META_APP = "ClashMetaForColorOS"
    private const val MAX_FILE_BYTES = 64L * 1024 * 1024

    private val GEO_FILES = setOf("geoip.metadb", "geosite.dat", "ASN.mmdb", "BundleMRS.7z")
    private val ALLOWED_PREFIXES = listOf("shared_prefs/", "databases/", "files/")

    fun export(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { raw ->
                ZipOutputStream(BufferedOutputStream(raw)).use { zip ->
                    writeMeta(zip, context)

                    val dataDir = context.dataDir

                    // 1) 所有 SharedPreferences
                    File(dataDir, "shared_prefs").listFiles()?.forEach { f ->
                        if (f.isFile && f.name.endsWith(".xml")) {
                            addFile(zip, dataDir, f)
                        }
                    }

                    // 2) 配置数据库（含 WAL / SHM）
                    File(dataDir, "databases").listFiles()?.forEach { f ->
                        if (f.isFile && f.name.startsWith("profiles")) {
                            addFile(zip, dataDir, f)
                        }
                    }

                    // 3) 配置文件目录（导入 / 待导入 / 处理中）
                    listOf("imported", "pending", "processing").forEach { dir ->
                        File(File(dataDir, "files"), dir).walkTopDown().forEach { f ->
                            if (f.isFile) addFile(zip, dataDir, f)
                        }
                    }

                    // 4) files/clash 下的覆写与脚本（排除 Geo 数据，避免备份几十 MB）
                    File(File(dataDir, "files"), "clash").walkTopDown().forEach { f ->
                        if (f.isFile && f.name !in GEO_FILES && f.length() in 0..(2 * 1024 * 1024)) {
                            addFile(zip, dataDir, f)
                        }
                    }

                    zip.finish()
                }
            } ?: return false
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun restore(context: Context, uri: Uri): Boolean {
        val dataDir = context.dataDir
        val staging = File(context.cacheDir, "backup-restore").apply {
            deleteRecursively()
            mkdirs()
        }

        try {
            // 1) 先解压到暂存目录并校验
            var metaOk = false

            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break

                        if (entry.isDirectory) continue

                        val name = entry.name.replace('\\', '/')

                        if (name == META_ENTRY) {
                            val text = zip.readBytes().toString(Charsets.UTF_8)
                            metaOk = JSONObject(text).optString("app") == META_APP
                            continue
                        }

                        if (!isSafeEntry(name)) {
                            if (name.startsWith("shared_prefs/") || name.startsWith("databases/") || name.startsWith("files/")) {
                                // 目录穿越等非法路径：整包拒绝
                                return false
                            }
                            continue
                        }

                        val outFile = File(staging, name)
                        val parent = outFile.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) return false

                        FileOutputStream(outFile).use { out ->
                            copyLimited(zip, out)
                        }
                    }
                }
            } ?: return false

            if (!metaOk) return false

            // 2) 清掉现有受管数据
            listOf("imported", "pending", "processing").forEach { dir ->
                File(File(dataDir, "files"), dir).deleteRecursively()
            }
            File(dataDir, "databases").listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("profiles")) f.delete()
            }
            File(File(dataDir, "files"), "clash").listFiles()?.forEach { f ->
                if (f.isFile && f.name !in GEO_FILES) f.delete()
            }

            val stagingPrefs = File(staging, "shared_prefs")
            stagingPrefs.listFiles()?.forEach { f ->
                if (f.isFile) File(File(dataDir, "shared_prefs"), f.name).delete()
            }

            // 3) 写回
            staging.walkTopDown().forEach { src ->
                if (!src.isFile) return@forEach
                val rel = src.relativeTo(staging).path.replace('\\', '/')
                if (rel == META_ENTRY) return@forEach

                val dst = File(dataDir, rel)
                dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
                src.inputStream().use { input ->
                    FileOutputStream(dst).use { output -> input.copyTo(output) }
                }
            }

            return true
        } catch (_: Throwable) {
            return false
        } finally {
            try {
                staging.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }

    private fun writeMeta(zip: ZipOutputStream, context: Context) {
        val json = JSONObject().apply {
            put("app", META_APP)
            put("format", 1)
            put("package", context.packageName)
            put("version", try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
            } catch (_: Throwable) {
                ""
            })
            put("time", System.currentTimeMillis())
        }

        zip.putNextEntry(ZipEntry(META_ENTRY))
        zip.write(json.toString().toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun addFile(zip: ZipOutputStream, base: File, file: File) {
        val rel = file.relativeTo(base).path.replace('\\', '/')
        if (!isSafeEntry(rel)) return
        if (file.length() > MAX_FILE_BYTES) return

        zip.putNextEntry(ZipEntry(rel))
        FileInputStream(file).use { input ->
            input.copyTo(zip)
        }
        zip.closeEntry()
    }

    private fun isSafeEntry(name: String): Boolean {
        if (name.isEmpty() || name.startsWith("/") || name.contains("..") || name.contains(':')) return false

        return ALLOWED_PREFIXES.any { name.startsWith(it) }
    }

    private fun copyLimited(input: ZipInputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(16 * 1024)
        var total = 0L

        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_FILE_BYTES) throw IllegalStateException("entry too large")
            output.write(buffer, 0, read)
        }
    }
}
