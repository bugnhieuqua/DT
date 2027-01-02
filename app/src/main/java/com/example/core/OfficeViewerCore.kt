package com.example.core

import java.util.Locale

enum class OfficeViewMode {
    PDF,
    DOCX,
    SPREADSHEET,
    PPTX,
    TXT,
    LEGACY_EXTERNAL
}

/**
 * Pure Kotlin routing & security helper for the offline in-app Office viewer.
 * Zero extra dependencies; blocks all non-local hosts and path traversal sequences.
 */
object OfficeViewerCore {

    const val LOCAL_HOST = "office.dt.local"
    const val LOCAL_ORIGIN = "https://$LOCAL_HOST"
    const val LOCAL_DOC_PATH = "/doc"
    const val MAX_RECOMMENDED_BYTES = 25L * 1024L * 1024L

    fun classifyViewMode(fileName: String, mimeType: String = ""): OfficeViewMode {
        val ext = UrlParser.extensionOf(fileName).lowercase(Locale.ROOT)
        return when (ext) {
            "pdf" -> OfficeViewMode.PDF
            "docx" -> OfficeViewMode.DOCX
            "xlsx", "xls", "csv", "ods" -> OfficeViewMode.SPREADSHEET
            "pptx" -> OfficeViewMode.PPTX
            "txt", "md", "log", "json", "xml" -> OfficeViewMode.TXT
            "doc", "ppt", "rtf", "odt", "odp" -> OfficeViewMode.LEGACY_EXTERNAL
            else -> {
                val m = mimeType.lowercase(Locale.ROOT)
                when {
                    m == "application/pdf" -> OfficeViewMode.PDF
                    m.contains("wordprocessingml") -> OfficeViewMode.DOCX
                    m.contains("spreadsheetml") || m == "application/vnd.ms-excel" || m == "text/csv" -> OfficeViewMode.SPREADSHEET
                    m.contains("presentationml") -> OfficeViewMode.PPTX
                    m.startsWith("text/") || m == "application/json" -> OfficeViewMode.TXT
                    else -> OfficeViewMode.LEGACY_EXTERNAL
                }
            }
        }
    }

    /**
     * Resolves a virtual request path under https://office.dt.local/assets/... to an APK asset path.
     * Returns null for disallowed hosts, traversal attempts, or unknown paths.
     */
    fun resolveSafeAssetPath(host: String?, path: String?): String? {
        if (!host.equals(LOCAL_HOST, ignoreCase = true)) return null
        val clean = path?.trim().orEmpty()
        if (!clean.startsWith("/assets/")) return null
        if (clean.contains("..") || clean.contains('\\') || clean.contains('\u0000')) return null
        val rel = clean.removePrefix("/assets/")
        if (rel.isEmpty() || rel.startsWith("/") || !ALLOWED_ASSETS.contains(rel)) return null
        return "office/$rel"
    }

    fun isLocalDocRequest(host: String?, path: String?): Boolean {
        return host.equals(LOCAL_HOST, ignoreCase = true) && path == LOCAL_DOC_PATH
    }

    fun isAllowedLocalHost(host: String?): Boolean {
        return host.equals(LOCAL_HOST, ignoreCase = true)
    }

    fun mimeForAsset(assetPath: String): String {
        return when (assetPath.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "html" -> "text/html"
            "css" -> "text/css"
            "js" -> "application/javascript"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun buildViewerUrl(mode: OfficeViewMode, fileName: String, isDark: Boolean): String {
        val ext = UrlParser.extensionOf(fileName).lowercase(Locale.ROOT)
        val theme = if (isDark) "dark" else "light"
        return "$LOCAL_ORIGIN/assets/viewer.html?mode=${mode.name}&ext=$ext&theme=$theme"
    }

    fun isOversized(sizeBytes: Long): Boolean = sizeBytes > MAX_RECOMMENDED_BYTES

    private val ALLOWED_ASSETS = setOf(
        "viewer.html",
        "viewer.css",
        "viewer.js",
        "jszip.min.js",
        "docx-preview.min.js",
        "xlsx.mini.min.js",
        "pptx-viewer.js"
    )
}
