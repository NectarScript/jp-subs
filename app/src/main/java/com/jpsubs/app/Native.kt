package com.jpsubs.app

/** Native speech engine (whisper.cpp + Silero voice detector). */
object Native {
    init { System.loadLibrary("jpsubs") }

    /** Picks the fastest CPU code path this phone supports. Call once before whisperInit. */
    @JvmStatic external fun loadBackends(nativeLibDir: String)
    /** Cancels the Whisper run with this sequence number, if it is still running. */
    @JvmStatic external fun abortRun(seq: Int)

    @JvmStatic external fun whisperInit(modelPath: String): Long
    @JvmStatic external fun whisperFree(ctx: Long)
    @JvmStatic external fun whisperRun(
        ctx: Long, samples: FloatArray, threads: Int, beamSize: Int,
        mode: Int, audioCtx: Int, prompt: String, seq: Int
    ): String

    @JvmStatic external fun vadInit(modelPath: String): Long
    @JvmStatic external fun vadProb(vad: Long, samples: FloatArray): Float
    @JvmStatic external fun vadReset(vad: Long)
    @JvmStatic external fun vadFree(vad: Long)
}
