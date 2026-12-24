package com.example.iptvpro

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL

class AdultPlaylistDiscoveryWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    private fun readPage(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        }
        return try {
            if (connection.responseCode !in 200..299) "" else
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    override fun doWork(): Result {
        return try {
            val home = readPage("https://www.adultm3u.website/")
            if (home.isBlank()) return Result.retry()

            val postLinks = Regex("""href=[\"'](https?://www\.adultm3u\.website/[^\\"']+)[\"']""", RegexOption.IGNORE_CASE)
                .findAll(home).map { it.groupValues[1].replace("&amp;", "&") }
                .filter { it.contains("/20") || it.contains("m3u", true) }
                .distinct().take(30).toList()

            val pages = listOf(home) + postLinks.mapNotNull { link ->
                runCatching { readPage(link) }.getOrNull()?.takeIf { it.isNotBlank() }
            }

            val playlistLinks = pages.flatMap { html ->
                Regex("""https?://[^\s\"'<>]+?\.m3u(?:\?[^\s\"'<>]*)?""", RegexOption.IGNORE_CASE)
                    .findAll(html).map { it.value.replace("&amp;", "&").trimEnd('.', ',', ')') }.toList()
            }.filter { it.startsWith("https://", true) }
                .distinct().toSet()

            if (playlistLinks.isNotEmpty()) {
                applicationContext.getSharedPreferences("iptv_sources", Context.MODE_PRIVATE)
                    .edit().putStringSet("adultm3u_discovered", playlistLinks).apply()
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
