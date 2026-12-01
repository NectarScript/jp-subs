package com.jpsubs.app

import android.content.Context
import java.io.File

/** Where the speech audio comes from. */
enum class Source { SYSTEM, MIC }

/** Which Whisper model to use. Both ship inside the app. */
enum class Quality(val asset: String) {
    FAST("ggml-small-q8_0.bin"),        // ~0.7 s per line on a Snapdragon 8 Gen 2
    ACCURATE("ggml-medium-q8_0.bin")    // ~2–3x slower, clearly better Japanese → English
}

/** User settings. */
object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun source(c: Context) = runCatching { Source.valueOf(p(c).getString("source", "SYSTEM")!!) }.getOrDefault(Source.SYSTEM)
    fun setSource(c: Context, v: Source) = p(c).edit().putString("source", v.name).apply()

    fun quality(c: Context) = runCatching { Quality.valueOf(p(c).getString("quality", "ACCURATE")!!) }.getOrDefault(Quality.ACCURATE)
    fun setQuality(c: Context, v: Quality) = p(c).edit().putString("quality", v.name).apply()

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
 * Whisper models are read straight from the APK. Only the tiny voice-detector model is
 * copied to app storage (its loader needs a real file).
 */
object Models {
    const val VAD = "ggml-silero-v5.1.2.bin"

    fun file(c: Context, name: String) = File(c.filesDir, name)

    fun ready(c: Context): Boolean {
        val f = file(c, VAD)
        return f.exists() && f.length() == assetSize(c, VAD)
    }

    private fun assetSize(c: Context, name: String): Long =
        runCatching { c.assets.openFd(name).use { it.length } }.getOrDefault(-1L)

    fun install(c: Context) {
        // Remove model copies left by older versions (they used ~200 MB+ of storage).
        c.filesDir.listFiles()?.filter { it.name.startsWith("ggml-") && it.name != VAD }?.forEach { it.delete() }
        if (ready(c)) return
        val target = file(c, VAD)
        val tmp = File(target.path + ".tmp")
        c.assets.open(VAD).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(target)
    }
}
