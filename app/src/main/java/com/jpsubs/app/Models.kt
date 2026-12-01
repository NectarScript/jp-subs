package com.jpsubs.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The free, open Whisper models the app can use. Downloaded once, then everything runs offline. */
enum class Model(val label: String, val fileName: String, val sizeMb: Int) {
    SMALL("Small – fast, good accuracy (≈190 MB)", "ggml-small-q5_1.bin", 190),
    MEDIUM("Medium – best accuracy, slower (≈540 MB)", "ggml-medium-q5_0.bin", 540);

    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"
    fun file(ctx: Context) = File(ctx.filesDir, fileName)
    fun isDownloaded(ctx: Context) = file(ctx).let { it.exists() && it.length() > 1_000_000 }
}

object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun model(c: Context): Model =
        runCatching { Model.valueOf(prefs(c).getString("model", Model.SMALL.name)!!) }.getOrDefault(Model.SMALL)
    fun setModel(c: Context, m: Model) = prefs(c).edit().putString("model", m.name).apply()

    fun accurate(c: Context) = prefs(c).getBoolean("accurate", false)
    fun setAccurate(c: Context, v: Boolean) = prefs(c).edit().putBoolean("accurate", v).apply()

    fun fast(c: Context) = prefs(c).getBoolean("fast", false)
    fun setFast(c: Context, v: Boolean) = prefs(c).edit().putBoolean("fast", v).apply()

    fun japaneseOnly(c: Context) = prefs(c).getBoolean("japanese", false)
    fun setJapaneseOnly(c: Context, v: Boolean) = prefs(c).edit().putBoolean("japanese", v).apply()

    fun textSize(c: Context) = prefs(c).getInt("textSize", 18)
    fun setTextSize(c: Context, v: Int) = prefs(c).edit().putInt("textSize", v).apply()

    fun overlayY(c: Context) = prefs(c).getInt("overlayY", 220)
    fun setOverlayY(c: Context, v: Int) = prefs(c).edit().putInt("overlayY", v).apply()
}

object Downloader {
    /** Blocking download with progress (0..100). Call from a background thread. */
    fun download(ctx: Context, model: Model, onProgress: (Int) -> Unit) {
        val target = model.file(ctx)
        val part = File(target.path + ".part")
        val conn = URL(model.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        conn.connect()
        if (conn.responseCode !in 200..299) throw RuntimeException("Server replied ${conn.responseCode}")
        val total = conn.contentLengthLong
        var done = 0L
        var last = -1
        conn.inputStream.use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; onProgress(pct) }
                }
            }
        }
        conn.disconnect()
        if (total > 0 && done != total) throw RuntimeException("Download incomplete")
        if (!part.renameTo(target)) throw RuntimeException("Could not save model")
    }
}
