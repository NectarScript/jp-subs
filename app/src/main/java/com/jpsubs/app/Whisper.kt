package com.jpsubs.app

/** Thin Kotlin wrapper around the whisper.cpp native library. */
class Whisper private constructor(private var ctx: Long) {

    /**
     * @param audio 16 kHz mono samples in [-1, 1]
     * @param japaneseOnly true = show the Japanese transcript instead of English
     * @param fast true = shrink the audio window for speed (slightly less accurate)
     */
    fun transcribe(audio: FloatArray, accurate: Boolean, japaneseOnly: Boolean, fast: Boolean): String {
        if (ctx == 0L) return ""
        val audioCtx = if (fast) {
            // Whisper uses 50 audio frames per second; add a margin and cap at the full 1500.
            minOf(1500, (audio.size / 16000.0 * 50).toInt() + 128)
        } else 0
        return nativeTranscribe(
            ctx, audio, THREADS,
            if (accurate) 5 else 1,
            if (japaneseOnly) 1 else 0,
            audioCtx, ""
        )
    }

    fun close() {
        if (ctx != 0L) nativeFree(ctx)
        ctx = 0L
    }

    companion object {
        // S23 Ultra: 1 prime + 4 performance cores. 4 threads is the sweet spot.
        private const val THREADS = 4

        init { System.loadLibrary("jpsubs") }

        fun load(modelPath: String): Whisper? {
            val c = nativeInit(modelPath)
            return if (c == 0L) null else Whisper(c)
        }

        @JvmStatic external fun nativeInit(modelPath: String): Long
        @JvmStatic external fun nativeFree(ctx: Long)
        @JvmStatic external fun nativeTranscribe(
            ctx: Long, samples: FloatArray, threads: Int, beamSize: Int,
            mode: Int, audioCtx: Int, prompt: String
        ): String
    }
}
