package com.jpsubs.app

import android.content.Context
import java.io.File

/** Where the speech audio comes from. */
enum class Source { SYSTEM, MIC }

/** User settings. */
object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun source(c: Context) = runCatching { Source.valueOf(p(c).getString("source", "SYSTEM")!!) }.getOrDefault(Source.SYSTEM)
    fun setSource(c: Context, v: Source) = p(c).edit().putString("source", v.name).apply()

    fun accurate(c: Context) = p(c).getBoolean("accurate", false)
    fun setAccurate(c: Context, v: Boolean) = p(c).edit().putBoolean("accurate", v).apply()

    fun japanese(c: Context) = p(c).getBoolean("japanese", false)
    fun setJapanese(c: Context, v: Boolean) = p(c).edit().putBoolean("japanese", v).apply()

    fun showDelay(c: Context) = p(c).getBoolean("showDelay", false)
    fun setShowDelay(c: Context, v: Boolean) = p(c).edit().putBoolean("showDelay", v).apply()

    fun textSize(c: Context) = p(c).getFloat("textSize", 18f)
    fun setTextSize(c: Context, v: Float) = p(c).edit().putFloat("textSize", v).apply()

    fun overlayY(c: Context) = p(c).getInt("overlayY", 220)
    fun setOverlayY(c: Context, v: Int) = p(c).edit().putInt("overlayY", v).apply()

    fun explainerSeen(c: Context) = p(c).getBoolean("explainerSeen", false)
    fun setExplainerSeen(c: Context) = p(c).edit().putBoolean("explainerSeen", true).apply()
}

/**
 * The speech models ship inside the app (no internet permission at all).
 * Native code needs real files, so they are copied out of the APK once.
 */
object Models {
    const val WHISPER = "ggml-small-q8_0.bin"
    const val VAD = "ggml-silero-v5.1.2.bin"

    fun file(c: Context, name: String) = File(c.filesDir, name)

    fun ready(c: Context) = listOf(WHISPER, VAD).all { name ->
        val f = file(c, name)
        f.exists() && f.length() == assetSize(c, name)
    }

    private fun assetSize(c: Context, name: String): Long =
        runCatching { c.assets.openFd(name).use { it.length } }.getOrDefault(-1L)

    /** Copy models out of the app package. Blocking; ~2–4 s the first time only. */
    fun install(c: Context) {
        // Remove models from older versions of the app.
        c.filesDir.listFiles()?.filter { it.name.startsWith("ggml-") && it.name !in listOf(WHISPER, VAD) }
            ?.forEach { it.delete() }
        for (name in listOf(VAD, WHISPER)) {
            val target = file(c, name)
            if (target.exists() && target.length() == assetSize(c, name)) continue
            val tmp = File(target.path + ".tmp")
            c.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
            tmp.renameTo(target)
        }
    }
}
