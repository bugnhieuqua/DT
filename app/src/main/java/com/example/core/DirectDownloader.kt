package com.example.core

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object DirectDownloader {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun createHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun downloadToFile(
        client: OkHttpClient,
        url: String,
        targetFile: File,
        referer: String? = null,
        onCallCreated: (Call) -> Unit,
        onProgress: (percent: Float, speedText: String) -> Unit
    ): File {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
        if (!referer.isNullOrBlank()) {
            requestBuilder.header("Referer", referer)
        }

        val call = client.newCall(requestBuilder.build())
        onCallCreated(call)

        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Máy chủ trả về mã lỗi HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Phản hồi tải về rỗng")
            val totalBytes = body.contentLength()
            var downloadedBytes = 0L
            val startTimeMs = System.currentTimeMillis()
            var lastReportMs = 0L

            targetFile.parentFile?.mkdirs()
            val buffer = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(targetFile).use { output ->
                    while (true) {
                        if (call.isCanceled()) {
                            throw IOException("Đã hủy tải")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 150L || (totalBytes > 0 && downloadedBytes == totalBytes)) {
                            lastReportMs = now
                            val elapsedSec = ((now - startTimeMs).coerceAtLeast(1L)) / 1000.0
                            val speedText = UrlParser.formatSpeedBytesPerSec(downloadedBytes / elapsedSec)
                            val percent = if (totalBytes > 0L) {
                                ((downloadedBytes.toFloat() / totalBytes.toFloat()) * 100f).coerceIn(0f, 100f)
                            } else {
                                -1f
                            }
                            onProgress(percent, speedText)
                        }
                    }
                    output.flush()
                }
            }
        }
        return targetFile
    }
}
