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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Background engine:
 *  1. listens to the sound other apps play (or the microphone),
 *  2. a voice detector finds where each spoken line starts and ends,
 *  3. Whisper shows a live preview while the line is spoken, and the final line
 *     ~0.3 s after the speaker stops. A preview in progress is cancelled the moment
 *     a finished line is waiting, so finals never queue behind previews.
 */
class CaptionService : Service() {

    private class Job(val phrase: Int, val audio: FloatArray, val final: Boolean, val endedAt: Long)

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var overlay: SubtitleOverlay? = null
    @Volatile private var running = false

    private val finals = LinkedBlockingDeque<Job>()
    private val partial = AtomicReference<Job?>(null)
    /** Sequence number of the Whisper run in progress (-1 = idle) and whether it is a preview. */
    private val currentSeq = AtomicInteger(-1)
    @Volatile private var currentIsPreview = false
    @Volatile private var lastFinalPhrase = -1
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
            // We never create a virtual display, so no screen image is ever captured.
            projection = runCatching { mpm.getMediaProjection(code, data) }.getOrNull()?.also {
                it.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { if (running) stopSelf() }
                }, main)
            }
            if (projection == null) { stopSelf(); return START_NOT_STICKY }
        }

        running = true
        state = State.RUNNING
        finals.clear(); partial.set(null); lastFinalPhrase = -1
        overlay = SubtitleOverlay(this).also { it.show(); it.status("Warming up…") }
        val previous = shutdownThread
        engineThread = Thread({
            // If the last session is still finishing its shutdown, wait for it first.
            runCatching { previous?.join(8000) }
            runEngine(source)
        }, "speech-engine").apply { priority = Thread.MAX_PRIORITY; start() }
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------ engine
    private fun runEngine(source: Source) {
        val quality = Prefs.quality(this)
        if (quality == Quality.ACCURATE && Engine.loadedQuality != quality) overlay?.status("Loading accurate model…")
        if (!Engine.ensureLoaded(this, quality)) {
            overlay?.status("Could not load the speech model")
            main.postDelayed({ stopSelf() }, 3000)
            return
        }
        if (!running) return
        Native.vadReset(Engine.vad)
        if (!startCapture(source)) return
        overlay?.status("Listening")

        val accurate = Prefs.accurate(this)
        val mode = if (Prefs.japanese(this)) 1 else 0
        val showDelay = Prefs.showDelay(this)
        var prevLine = ""
        val audioMargin = if (quality == Quality.ACCURATE) 128 else 160

        while (running) {
            val job = try {
                finals.pollFirst(40, TimeUnit.MILLISECONDS) ?: partial.getAndSet(null)
            } catch (e: InterruptedException) { break } ?: continue
            if (!job.final && job.phrase <= lastFinalPhrase) continue

            val seq = Engine.seq.incrementAndGet()
            val t0 = SystemClock.elapsedRealtime()
            // Encoder window: the line's length plus a margin (too tight a window hurts accuracy).
            val audioCtx = minOf(1500, (job.audio.size * 50 / SAMPLE_RATE) + audioMargin)
            // Roughly 6 tokens per second of speech is plenty; a cap stops repeat loops.
            val maxTokens = (8 + job.audio.size * 6 / SAMPLE_RATE).coerceIn(12, 64)
            val raw = synchronized(Engine.runLock) {
                currentIsPreview = !job.final
                currentSeq.set(seq)
                val r = Native.whisperRun(
                    Engine.whisper, job.audio, THREADS,
                    if (accurate && job.final) 3 else 1,
                    // No previous-line prompt: Whisper tends to copy it into the output and loop.
                    mode, audioCtx, "", seq, maxTokens
                )
                currentSeq.set(-1)
                r
            }
            if (!running) break
            val text = cleanUp(raw)
            val now = SystemClock.elapsedRealtime()
            Log.i(TAG, "${if (job.final) "FINAL" else "live "} ${job.audio.size / 16} ms audio, " +
                       "${now - t0} ms compute: $text")

            if (job.final) {
                lastFinalPhrase = job.phrase
                if (text.isNotEmpty() && !text.equals(prevLine, ignoreCase = true)) {
                    prevLine = text
                    overlay?.commit(text, if (showDelay) now - job.endedAt else -1, now - t0)
                } else overlay?.clearLive()
            } else if (job.phrase > lastFinalPhrase && text.isNotEmpty()) {
                overlay?.live(text)
            }
        }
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
            b.build().also {
                if (it.state != AudioRecord.STATE_INITIALIZED) { it.release(); throw IllegalStateException("init") }
            }
        } catch (e: Exception) {
            overlay?.status("Audio capture not available. Stop and start again.")
            main.postDelayed({ stopSelf() }, 3000)
            return false
        }
        recorder = rec
        captureThread = Thread({ captureLoop(rec, source) }, "audio-capture").apply {
            priority = Thread.MAX_PRIORITY; start()
        }
        return true
    }

    private fun captureLoop(rec: AudioRecord, source: Source) {
        runCatching { rec.startRecording() }
        val pcm = ShortArray(BLOCK)
        val preRoll = ArrayDeque<FloatArray>()
        val phrase = ArrayList<FloatArray>()
        var speaking = false
        var silentBlocks = 0
        var phraseId = 0
        var lastPartialBlocks = 0
        val startedAt = SystemClock.elapsedRealtime()
        var heardSound = false
        var hinted = false

        fun snapshot(blocks: List<FloatArray>): FloatArray {
            val out = FloatArray(maxOf(blocks.size * BLOCK, MIN_SAMPLES))   // Whisper needs ≥ 1 s
            var pos = 0
            for (b in blocks) { System.arraycopy(b, 0, out, pos, BLOCK); pos += BLOCK }
            return out
        }

        fun finish(now: Long) {
            val keep = (phrase.size - silentBlocks + 1).coerceIn(1, phrase.size)
            val blocks = phrase.subList(0, keep)
            if (blocks.size >= MIN_SPEECH_BLOCKS) {
                while (finals.size >= 2) finals.pollFirst()      // stay real-time
                finals.offerLast(Job(phraseId, snapshot(blocks), true, now - silentBlocks * BLOCK_MS))
                partial.set(null)
                // A finished line is waiting: cancel the live preview so the final goes first.
                val s = currentSeq.get()
                if (s >= 0 && currentIsPreview) Native.abortRun(s)
            }
            phraseId++
            phrase.clear(); speaking = false; silentBlocks = 0; lastPartialBlocks = 0
        }

        while (running) {
            var read = 0
            while (read < BLOCK && running) {
                val n = rec.read(pcm, read, BLOCK - read)
                if (n <= 0) break
                read += n
            }
            if (!running) break
            if (read < BLOCK) { SystemClock.sleep(20); continue }

            var peak = 0
            val block = FloatArray(BLOCK) {
                val v = pcm[it].toInt()
                if (abs(v) > peak) peak = abs(v)
                v / 32768f
            }
            val now = SystemClock.elapsedRealtime()
            if (peak > 30) heardSound = true
            if (!heardSound && !hinted && now - startedAt > 9000) {
                hinted = true
                overlay?.status(
                    if (source == Source.SYSTEM) "No sound reaching JP Subs. Stop, start again and pick “Entire screen”."
                    else "The microphone hears nothing. Turn the video volume up."
                )
            }

            val prob = Native.vadProb(Engine.vad, block)
            if (!speaking) {
                preRoll.addLast(block)
                while (preRoll.size > PREROLL_BLOCKS) preRoll.removeFirst()
                if (prob >= START_PROB) { speaking = true; phrase.addAll(preRoll); preRoll.clear() }
                continue
            }

            phrase.add(block)
            silentBlocks = if (prob < KEEP_PROB) silentBlocks + 1 else 0
            when {
                silentBlocks >= END_SILENCE_BLOCKS -> finish(now)
                phrase.size >= MAX_PHRASE_BLOCKS -> { silentBlocks = 0; finish(now) }
                // Live preview every ~1 s of new speech, only when the engine is idle.
                phrase.size - lastPartialBlocks >= PARTIAL_EVERY_BLOCKS && currentSeq.get() < 0 && finals.isEmpty() -> {
                    lastPartialBlocks = phrase.size
                    partial.set(Job(phraseId, snapshot(phrase), false, now))
                }
            }
        }
    }

    /**
     * Remove Whisper's failure modes: phantom lines on music/breathing/silence,
     * and repeat loops ("I do not know. I do not know. I do not know…").
     */
    private fun cleanUp(raw: String): String {
        var t = raw.trim().replace(Regex("\\s+"), " ")
        t = collapseRepeats(t)
        if (t.isEmpty()) return ""
        val bare = t.lowercase().trim('.', '!', '?', ' ', '♪', '-', '…', ',')
        if (bare.isEmpty()) return ""
        if (HALLUCINATIONS.any { bare == it || (bare.startsWith(it) && bare.length < it.length + 12) }) return ""
        if (t.startsWith("(") && t.endsWith(")")) return ""
        if (t.startsWith("[") && t.endsWith("]")) return ""
        if (t.startsWith("*") && t.endsWith("*")) return ""
        // Still mostly the same few words over and over → unreliable, skip it.
        val words = bare.split(' ').filter { it.isNotBlank() }
        if (words.size >= 8 && words.toSet().size * 10 < words.size * 4) return ""
        return t
    }

    private fun collapseRepeats(text: String): String {
        // 1) identical sentences in a row → keep one
        val sentences = Regex("[^.!?。！？]+[.!?。！？]*").findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val kept = ArrayList<String>()
        for (s in sentences) {
            val key = s.lowercase().trim('.', '!', '?', ' ', ',')
            if (kept.none { it.lowercase().trim('.', '!', '?', ' ', ',') == key }) kept.add(s)
        }
        var t = kept.joinToString(" ")
        // 2) a phrase repeated back-to-back inside a sentence → keep one
        t = REPEAT_PHRASE.replace(t) { it.groupValues[1] }
        return t.trim()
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

    /**
     * Clean shutdown, off the main thread: stop capture, cancel the Whisper run in progress,
     * wait for both threads to really finish, then release. Models stay loaded (see Engine),
     * and the next session waits for this to complete before it starts.
     */
    override fun onDestroy() {
        running = false
        overlay?.remove(); overlay = null
        val rec = recorder; recorder = null
        val proj = projection; projection = null
        val cap = captureThread; val eng = engineThread
        captureThread = null; engineThread = null
        runCatching { rec?.stop() }                          // unblocks a waiting read()
        currentSeq.get().let { if (it >= 0) Native.abortRun(it) }
        state = State.IDLE
        shutdownThread = Thread({
            eng?.interrupt()
            runCatching { cap?.join(3000) }
            runCatching { eng?.join(5000) }
            runCatching { rec?.release() }
            runCatching { proj?.stop() }
        }, "jpsubs-shutdown").apply { start() }
        super.onDestroy()
    }

    enum class State { IDLE, RUNNING }

    companion object {
        const val ACTION_STOP = "com.jpsubs.app.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_SOURCE = "source"
        @Volatile var state = State.IDLE
        val isRunning get() = state == State.RUNNING
        @Volatile private var shutdownThread: Thread? = null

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

        private val REPEAT_PHRASE = Regex("(\\b.{4,}?)(?:[\\s,.]+\\1\\b)+", RegexOption.IGNORE_CASE)

        private val HALLUCINATIONS = listOf(
            "thank you for watching", "thanks for watching", "thank you very much for watching",
            "please subscribe", "subscribe to my channel", "see you next time",
            "i'll see you next time", "subtitles by", "you",
            "ご視聴ありがとうございました", "チャンネル登録"
        )
    }
}
