package com.jpsubs.app

/** Native speech engine (whisper.cpp + Silero voice detector). */
object Native {
    init { System.loadLibrary("jpsubs") }

    @JvmStatic external fun whisperInit(modelPath: String): Long
    @JvmStatic external fun whisperFree(ctx: Long)
    @JvmStatic external fun whisperRun(
        ctx: Long, samples: FloatArray, threads: Int, beamSize: Int,
        mode: Int, audioCtx: Int, prompt: String
    ): String

    @JvmStatic external fun vadInit(modelPath: String): Long
    @JvmStatic external fun vadProb(vad: Long, samples: FloatArray): Float
    @JvmStatic external fun vadReset(vad: Long)
    @JvmStatic external fun vadFree(vad: Long)
}
