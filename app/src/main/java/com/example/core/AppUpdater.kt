package com.example.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val changelog: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long
)

/**
 * Lightweight GitHub Releases auto-updater (+0 MB extra deps).
 * Checks https://api.github.com/repos/bugnhieuqua/DT/releases/latest and installs in-place via FileProvider.
 */
object AppUpdater {

    const val GITHUB_OWNER = "bugnhieuqua"
    const val GITHUB_REPO = "DT"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    private val client: OkHttpClient by lazy { DirectDownloader.createHttpClient() }

    suspend fun checkForUpdate(
        currentVersionName: String,
        supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList()
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DT-Studio-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                // No published release yet on the repository
                if (resp.code == 404) return@runCatching null
                if (!resp.isSuccessful) throw IOException("GitHub trả lỗi HTTP ${resp.code}")
                val json = resp.body?.string().orEmpty()
                parseLatestRelease(json, currentVersionName, supportedAbis)
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val outFile = File(dir, UrlParser.sanitizeFileName(info.apkName.substringBeforeLast(".apk"), 48) + ".apk")
        val req = Request.Builder()
            .url(info.apkUrl)
            .header("User-Agent", "DT-Studio-Android")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Tải APK lỗi HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Tệp APK rỗng")
            val total = body.contentLength().takeIf { it > 0L } ?: info.apkSizeBytes
            var got = 0L
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                        got += n
                        if (total > 0L) onProgress((got.toFloat() / total * 100f).coerceIn(0f, 100f))
                    }
                    output.flush()
                }
            }
        }
        if (!outFile.exists() || outFile.length() == 0L) {
            throw IOException("Không tải được tệp APK cập nhật")
        }
        outFile
    }

    /**
     * Launches Android's system package installer for an in-place update.
     * Returns false if user must grant "Install unknown apps" first (Settings opened automatically).
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    fun parseLatestRelease(
        jsonText: String,
        currentVersionName: String,
        supportedAbis: List<String>
    ): AppUpdateInfo? {
        val root = JSONObject(jsonText)
        val tagName = root.optString("tag_name").trim()
        if (tagName.isEmpty()) return null
        val remoteVersion = tagName.removePrefix("v").removePrefix("V").trim()
        if (compareVersions(remoteVersion, currentVersionName) <= 0) return null

        val assets = root.optJSONArray("assets") ?: return null
        data class ApkAsset(val name: String, val url: String, val size: Long)
        val apkAssets = mutableListOf<ApkAsset>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim()
            val url = obj.optString("browser_download_url").trim()
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                apkAssets.add(ApkAsset(name, url, obj.optLong("size", 0L)))
            }
        }
        if (apkAssets.isEmpty()) return null

        // Prefer matching device ABI, fallback to universal/first APK
        val picked = supportedAbis.firstNotNullOfOrNull { abi ->
            apkAssets.firstOrNull { it.name.contains(abi, ignoreCase = true) }
        } ?: apkAssets.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: apkAssets.first()

        val body = root.optString("body").trim().take(600)
        return AppUpdateInfo(
            versionName = remoteVersion,
            tagName = tagName,
            changelog = body,
            apkName = picked.name,
            apkUrl = picked.url,
            apkSizeBytes = picked.size
        )
    }

    fun compareVersions(a: String, b: String): Int {
        val partsA = a.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val partsB = b.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
