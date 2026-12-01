package com.jpsubs.app

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speech models loaded once and kept for the life of the app process.
 * Stopping and starting subtitles never reloads or frees them, so a restart is instant
 * and can't race with a half-finished shutdown.
 */
object Engine {
    @Volatile var whisper = 0L; private set
    @Volatile var loadedQuality: Quality? = null; private set
    @Volatile var vad = 0L; private set
    private val loadLock = Any()
    /** Only one Whisper run at a time, across sessions. */
    val runLock = Any()
    /** Ever-increasing id per Whisper run (used to cancel exactly one run). */
    val seq = AtomicInteger(0)

    fun ensureLoaded(c: Context, quality: Quality): Boolean = synchronized(loadLock) {
        if (whisper != 0L && vad != 0L && loadedQuality == quality) return true
        Models.install(c)
        Native.loadBackends(c.applicationInfo.nativeLibraryDir)
        if (whisper != 0L && loadedQuality != quality) synchronized(runLock) {
            Native.whisperFree(whisper); whisper = 0L; loadedQuality = null
        }
        if (whisper == 0L) {
            whisper = Native.whisperInitAsset(c.assets, quality.asset)
            if (whisper != 0L) loadedQuality = quality
        }
        if (vad == 0L) vad = Native.vadInit(Models.file(c, Models.VAD).absolutePath)
        if (whisper != 0L) synchronized(runLock) {
            // Warm-up so the first real line isn't slow.
            Native.whisperRun(whisper, FloatArray(17_600), 4, 1, 0, 96, "", -1, 8)
        }
        whisper != 0L && vad != 0L
    }
}
