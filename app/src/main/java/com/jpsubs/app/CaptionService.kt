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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.concurrent.LinkedBlockingDeque
import kotlin.math.sqrt

/**
 * Runs in the background: listens to the audio other apps are playing,
 * cuts it into spoken phrases, runs Whisper on each one and shows the result.
 */
class CaptionService : Service() {

    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var whisper: Whisper? = null
    private lateinit var overlay: SubtitleOverlay
    @Volatile private var running = false
    private val queue = LinkedBlockingDeque<FloatArray>()
    private var captureThread: Thread? = null
    private var workerThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY

        // Android requires the foreground notification BEFORE using the capture permission.
        startForegroundCompat()

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)?.also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
        }
        if (projection == null) { stopSelf(); return START_NOT_STICKY }

        running = true
        isRunning = true
        overlay = SubtitleOverlay(this).also { it.show() }
        overlay.status("Loading speech model…")
        startWorker()
        startCapture()
        return START_NOT_STICKY
    }

    // ---------- Speech recognition worker ----------
    private fun startWorker() {
        workerThread = Thread({
            val model = Settings.model(this)
            whisper = Whisper.load(model.file(this).absolutePath)
            if (whisper == null) {
                overlay.status("Could not load the model. Re-download it in the app.")
                Handler(Looper.getMainLooper()).postDelayed({ stopSelf() }, 3000)
                return@Thread
            }
            overlay.status("Ready – play a video")
            val accurate = Settings.accurate(this)
            val fast = Settings.fast(this)
            val jaOnly = Settings.japaneseOnly(this)
            while (running) {
                val chunk = try { queue.takeFirst() } catch (e: InterruptedException) { break }
                if (!running) break
                val t0 = System.currentTimeMillis()
                val text = cleanUp(whisper?.transcribe(chunk, accurate, jaOnly, fast) ?: "")
                Log.i(TAG, "${chunk.size / 16} ms audio -> ${System.currentTimeMillis() - t0} ms: $text")
                if (text.isNotEmpty()) overlay.add(text)
            }
        }, "whisper-worker").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    // ---------- Audio capture + phrase detection ----------
    @SuppressLint("MissingPermission") // checked in MainActivity before starting
    private fun startCapture() {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection!!)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf, SAMPLE_RATE * 2))
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (e: Exception) {
            overlay.status("Audio capture not available: ${e.message}")
            stopSelf(); return
        }
        recorder = rec

        captureThread = Thread({
            rec.startRecording()
            val frame = ShortArray(FRAME)
            val preRoll = ArrayDeque<FloatArray>()      // audio just before speech starts
            val phrase = ArrayList<FloatArray>()        // current phrase being collected
            var inSpeech = false
            var silentFrames = 0
            var noiseFloor = 0.002f

            fun flush() {
                val total = phrase.sumOf { it.size }
                if (total >= SAMPLE_RATE * MIN_PHRASE_MS / 1000) {
                    // Whisper needs at least 1 s; pad short phrases with silence.
                    val out = FloatArray(maxOf(total, SAMPLE_RATE + SAMPLE_RATE / 10))
                    var pos = 0
                    for (f in phrase) { System.arraycopy(f, 0, out, pos, f.size); pos += f.size }
                    // Stay real-time: if recognition falls behind, drop the oldest waiting phrase.
                    while (queue.size >= 2) queue.pollFirst()
                    queue.offerLast(out)
                }
                phrase.clear(); inSpeech = false; silentFrames = 0
            }

            while (running) {
                var read = 0
                while (read < FRAME && running) {
                    val n = rec.read(frame, read, FRAME - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < FRAME) continue
                val f = FloatArray(FRAME) { frame[it] / 32768f }
                var sum = 0.0
                for (s in f) sum += s * s
                val rms = sqrt(sum / FRAME).toFloat()

                // Track background level so quiet scenes and loud scenes both work.
                noiseFloor = if (rms < noiseFloor) rms * 0.5f + noiseFloor * 0.5f
                             else noiseFloor * 1.002f
                noiseFloor = noiseFloor.coerceIn(0.0005f, 0.05f)
                val loud = rms > maxOf(0.006f, noiseFloor * 2.5f)

                if (!inSpeech) {
                    preRoll.addLast(f)
                    while (preRoll.size > PREROLL_FRAMES) preRoll.removeFirst()
                    if (loud) { inSpeech = true; phrase.addAll(preRoll); preRoll.clear() }
                } else {
                    phrase.add(f)
                    silentFrames = if (loud) 0 else silentFrames + 1
                    val lengthMs = phrase.size * FRAME_MS
                    if (silentFrames >= END_SILENCE_FRAMES || lengthMs >= MAX_PHRASE_MS) flush()
                }
            }
            runCatching { rec.stop() }
        }, "audio-capture").apply { start() }
    }

    /** Remove Whisper's well-known "phantom" lines that appear on music or silence. */
    private fun cleanUp(raw: String): String {
        val t = raw.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return ""
        val bare = t.lowercase().trim('.', '!', '?', ' ', '♪', '-')
        if (bare.isEmpty()) return ""
        if (HALLUCINATIONS.any { bare == it || bare.startsWith("$it ") && bare.length < it.length + 12 }) return ""
        if (t.startsWith("(") && t.endsWith(")")) return ""
        if (t.startsWith("[") && t.endsWith("]")) return ""
        return t
    }

    // ---------- Notification ----------
    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Live subtitles", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, CaptionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("JP Subs is running")
            .setContentText("Showing English subtitles for audio on your phone")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIF_ID, n)
    }

    override fun onDestroy() {
        running = false
        isRunning = false
        workerThread?.interrupt()
        runCatching { captureThread?.join(500) }
        runCatching { recorder?.release() }
        runCatching { projection?.stop() }
        runCatching { workerThread?.join(3000) }
        whisper?.close()
        if (::overlay.isInitialized) overlay.remove()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.jpsubs.app.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        @Volatile var isRunning = false

        private const val TAG = "JpSubs"
        private const val CHANNEL = "captions"
        private const val NOTIF_ID = 42
        private const val SAMPLE_RATE = 16000
        private const val FRAME_MS = 100
        private const val FRAME = SAMPLE_RATE * FRAME_MS / 1000      // 1600 samples
        private const val PREROLL_FRAMES = 3                          // keep 0.3 s before speech
        private const val END_SILENCE_FRAMES = 5                      // 0.5 s pause ends a phrase
        private const val MIN_PHRASE_MS = 400
        private const val MAX_PHRASE_MS = 8000                        // cut long speech every 8 s

        private val HALLUCINATIONS = listOf(
            "thank you for watching", "thanks for watching", "thank you very much for watching",
            "please subscribe", "subscribe to my channel", "see you next time",
            "i'll see you next time", "subtitles by", "you",
            "ご視聴ありがとうございました", "チャンネル登録"
        )
    }
}
