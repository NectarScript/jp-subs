package com.jpsubs.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Background engine:
 *  1. listens to the sound other apps play (or the microphone),
 *  2. a voice detector finds where each spoken line starts and ends,
 *  3. Whisper turns the line into English while it is still being spoken (live preview)
 *     and again, final, ~0.3 s after the speaker stops.
 */
class CaptionService : Service() {

    private class Job(val id: Int, val audio: FloatArray, val final: Boolean, val endedAt: Long)

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var whisper = 0L
    private var vad = 0L
    private lateinit var overlay: SubtitleOverlay
    @Volatile private var running = false

    private val finals = LinkedBlockingDeque<Job>()
    private val partial = AtomicReference<Job?>(null)
    private val busy = AtomicBoolean(false)
    @Volatile private var lastFinalId = -1
    private var engineThread: Thread? = null
    private var captureThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY

        val source = if (intent?.getStringExtra(EXTRA_SOURCE) == Source.MIC.name) Source.MIC else Source.SYSTEM
        // Android requires the foreground notification before audio capture starts.
        startForegroundCompat(source)

        if (source == Source.SYSTEM) {
            val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra<Intent>(EXTRA_DATA)
            if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            // Note: we never create a virtual display, so no screen image is ever captured.
            projection = mpm.getMediaProjection(code, data)?.also {
                it.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { stopSelf() }
                }, main)
            }
            if (projection == null) { stopSelf(); return START_NOT_STICKY }
        }

        running = true
        isRunning = true
        overlay = SubtitleOverlay(this).also { it.show() }
        overlay.status("Warming up…")
        startEngine(source)
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------ engine
    private fun startEngine(source: Source) {
        engineThread = Thread({
            Models.install(this)
            whisper = Native.whisperInit(Models.file(this, Models.WHISPER).absolutePath)
            vad = Native.vadInit(Models.file(this, Models.VAD).absolutePath)
            if (whisper == 0L || vad == 0L) {
                overlay.status("Could not load the speech model")
                main.postDelayed({ stopSelf() }, 3000)
                return@Thread
            }
            // Warm-up run so the first real line isn't slow.
            Native.whisperRun(whisper, FloatArray(SAMPLE_RATE + 1600), THREADS, 1, 0, 96, "")
            if (!startCapture(source)) return@Thread
            overlay.status("Listening")

            val accurate = Prefs.accurate(this)
            val mode = if (Prefs.japanese(this)) 1 else 0
            val showDelay = Prefs.showDelay(this)
            var prevLine = ""

            while (running) {
                val job = try {
                    finals.pollFirst(40, TimeUnit.MILLISECONDS) ?: partial.getAndSet(null)
                } catch (e: InterruptedException) { break } ?: continue
                if (!job.final && job.id <= lastFinalId) continue

                busy.set(true)
                val t0 = SystemClock.elapsedRealtime()
                val audioCtx = minOf(1500, (job.audio.size * 50 / SAMPLE_RATE) + 64)
                val raw = Native.whisperRun(
                    whisper, job.audio, THREADS,
                    if (accurate && job.final) 3 else 1,
                    mode, audioCtx, if (mode == 0) prevLine.takeLast(120) else ""
                )
                busy.set(false)
                if (!running) break
                val text = cleanUp(raw)
                val now = SystemClock.elapsedRealtime()
                Log.i(TAG, "${if (job.final) "FINAL" else "live "} ${job.audio.size / 16} ms audio, " +
                           "${now - t0} ms compute: $text")

                if (job.final) {
                    lastFinalId = job.id
                    if (text.isNotEmpty() && !text.equals(prevLine, ignoreCase = true)) {
                        prevLine = text
                        overlay.commit(text, if (showDelay) now - job.endedAt else -1)
                    } else overlay.clearLive()
                } else if (job.id > lastFinalId && text.isNotEmpty()) {
                    overlay.live(text)
                }
            }
        }, "speech-engine").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    // ------------------------------------------------------------------ capture
    @SuppressLint("MissingPermission") // granted in MainActivity before starting
    private fun startCapture(source: Source): Boolean {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            val b = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf, SAMPLE_RATE * 2))
            if (source == Source.SYSTEM) {
                b.setAudioPlaybackCaptureConfig(
                    AudioPlaybackCaptureConfiguration.Builder(projection!!)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                )
            } else {
                b.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            }
            b.build()
        } catch (e: Exception) {
            overlay.status("Audio capture not available")
            main.postDelayed({ stopSelf() }, 3000)
            return false
        }
        recorder = rec

        captureThread = Thread({ captureLoop(rec) }, "audio-capture").apply {
            priority = Thread.MAX_PRIORITY; start()
        }
        return true
    }

    private fun captureLoop(rec: AudioRecord) {
        rec.startRecording()
        val pcm = ShortArray(BLOCK)
        val preRoll = ArrayDeque<FloatArray>()
        val phrase = ArrayList<FloatArray>()
        var speaking = false
        var silentBlocks = 0
        var nextId = 0
        var lastPartialBlocks = 0

        fun snapshot(blocks: List<FloatArray>): FloatArray {
            val total = blocks.size * BLOCK
            val out = FloatArray(maxOf(total, MIN_SAMPLES))   // Whisper needs ≥ 1 s; pad with silence
            var pos = 0
            for (b in blocks) { System.arraycopy(b, 0, out, pos, BLOCK); pos += BLOCK }
            return out
        }

        fun finish(now: Long) {
            // Drop the trailing silence (keep one block for natural word endings).
            val keep = (phrase.size - silentBlocks + 1).coerceIn(1, phrase.size)
            val blocks = phrase.subList(0, keep)
            if (blocks.size >= MIN_SPEECH_BLOCKS) {
                // Stay real-time: if Whisper falls behind, drop the oldest waiting line.
                while (finals.size >= 2) finals.pollFirst()
                finals.offerLast(Job(nextId, snapshot(blocks), true, now - silentBlocks * BLOCK_MS))
                partial.set(null)
            }
            nextId++
            phrase.clear(); speaking = false; silentBlocks = 0; lastPartialBlocks = 0
        }

        while (running) {
            var read = 0
            while (read < BLOCK && running) {
                val n = rec.read(pcm, read, BLOCK - read)
                if (n <= 0) break
                read += n
            }
            if (read < BLOCK) continue
            val block = FloatArray(BLOCK) { pcm[it] / 32768f }
            val prob = Native.vadProb(vad, block)
            val now = SystemClock.elapsedRealtime()

            if (!speaking) {
                preRoll.addLast(block)
                while (preRoll.size > PREROLL_BLOCKS) preRoll.removeFirst()
                if (prob >= START_PROB) {
                    speaking = true
                    phrase.addAll(preRoll); preRoll.clear()
                }
                continue
            }

            phrase.add(block)
            silentBlocks = if (prob < KEEP_PROB) silentBlocks + 1 else 0

            when {
                silentBlocks >= END_SILENCE_BLOCKS -> finish(now)
                phrase.size >= MAX_PHRASE_BLOCKS -> { silentBlocks = 0; finish(now) }
                // Live preview: while the line is still going, re-translate what we have so far
                // whenever ~1 s more speech arrived and the engine is free.
                phrase.size - lastPartialBlocks >= PARTIAL_EVERY_BLOCKS && !busy.get() && finals.isEmpty() -> {
                    lastPartialBlocks = phrase.size
                    partial.set(Job(nextId, snapshot(phrase), false, now))
                }
            }
        }
        runCatching { rec.stop() }
    }

    /** Remove Whisper's well-known "phantom" lines that appear on music, breathing or silence. */
    private fun cleanUp(raw: String): String {
        val t = raw.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return ""
        val bare = t.lowercase().trim('.', '!', '?', ' ', '♪', '-', '…', ',')
        if (bare.isEmpty()) return ""
        if (HALLUCINATIONS.any { bare == it || (bare.startsWith(it) && bare.length < it.length + 12) }) return ""
        if (t.startsWith("(") && t.endsWith(")")) return ""
        if (t.startsWith("[") && t.endsWith("]")) return ""
        if (t.startsWith("*") && t.endsWith("*")) return ""
        return t
    }

    // ------------------------------------------------------------------ notification
    private fun startForegroundCompat(source: Source) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Live subtitles", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("JP Subs is listening")
            .setContentText("Live English subtitles · audio only, nothing leaves your phone")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        val type = when {
            source == Source.SYSTEM -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> 0
        }
        startForeground(NOTIF_ID, n, type)
    }

    override fun onDestroy() {
        running = false
        isRunning = false
        runCatching { captureThread?.join(500) }
        runCatching { recorder?.release() }
        runCatching { projection?.stop() }
        engineThread?.interrupt()
        runCatching { engineThread?.join(4000) }
        if (whisper != 0L) Native.whisperFree(whisper)
        if (vad != 0L) Native.vadFree(vad)
        whisper = 0L; vad = 0L
        if (::overlay.isInitialized) overlay.remove()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.jpsubs.app.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_SOURCE = "source"
        @Volatile var isRunning = false

        private const val TAG = "JpSubs"
        private const val CHANNEL = "captions"
        private const val NOTIF_ID = 42
        private const val THREADS = 4

        private const val SAMPLE_RATE = 16000
        private const val BLOCK = 1536                       // 96 ms (3 voice-detector windows)
        private const val BLOCK_MS = 96
        private const val MIN_SAMPLES = SAMPLE_RATE + 800    // 1.05 s
        private const val PREROLL_BLOCKS = 3                 // keep ~0.3 s before speech starts
        private const val END_SILENCE_BLOCKS = 3             // ~0.3 s pause ends a line
        private const val MIN_SPEECH_BLOCKS = 3              // ignore blips shorter than ~0.3 s
        private const val MAX_PHRASE_BLOCKS = 63             // force a cut every ~6 s
        private const val PARTIAL_EVERY_BLOCKS = 11          // live preview every ~1 s
        private const val START_PROB = 0.5f
        private const val KEEP_PROB = 0.35f

        private val HALLUCINATIONS = listOf(
            "thank you for watching", "thanks for watching", "thank you very much for watching",
            "please subscribe", "subscribe to my channel", "see you next time",
            "i'll see you next time", "subtitles by", "you",
            "ご視聴ありがとうございました", "チャンネル登録"
        )
    }
}
