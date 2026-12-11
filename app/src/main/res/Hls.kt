package com.shashika.securevideo

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Minimal HLS downloader: unencrypted .m3u8 -> single .ts file. */
object Hls {
    private fun open(url: String, headers: Map<String, String>): HttpURLConnection {
        require(url.startsWith("https://") || url.startsWith("http://")) { "Bad URL" }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        return c
    }

    private fun fetch(url: String, headers: Map<String, String>): String =
        open(url, headers).inputStream.bufferedReader().use { it.readText() }

    fun download(
        playlistUrl: String,
        headers: Map<String, String>,
        out: File,
        onProgress: (Int, Int) -> Unit
    ) {
        var url = playlistUrl
        var text = fetch(url, headers)

        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines()
            var best = -1L
            var bestUri: String? = null
            for (i in lines.indices) {
                if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue
                val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLong() ?: 0L
                val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (uri != null && bw > best) { best = bw; bestUri = uri.trim() }
            }
            val chosen = bestUri ?: throw IllegalStateException("No stream found")
            url = URL(URL(url), chosen).toString()
            text = fetch(url, headers)
        }

        if (Regex("#EXT-X-KEY:(?!METHOD=NONE)").containsMatchIn(text))
            throw IllegalStateException("Encrypted/DRM stream - not supported")
        if (text.contains("#EXT-X-MAP"))
            throw IllegalStateException("fMP4 stream - not supported")

        val segs = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { URL(URL(url), it).toString() }
        if (segs.isEmpty()) throw IllegalStateException("Empty playlist")

        out.parentFile?.mkdirs()
        out.outputStream().buffered().use { os ->
            segs.forEachIndexed { i, s ->
                open(s, headers).inputStream.use { it.copyTo(os) }
                onProgress(i + 1, segs.size)
            }
        }
    }
}
