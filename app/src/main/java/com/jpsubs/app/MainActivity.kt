package com.jpsubs.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var downloadBtn: Button
    private lateinit var dlProgress: ProgressBar
    private lateinit var startBtn: Button
    private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val pad = (20 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun heading(t: String) = TextView(this).apply {
            text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD)
            setPadding(0, (18 * dp).toInt(), 0, (6 * dp).toInt())
        }.also { root.addView(it) }
        fun para(t: String) = TextView(this).apply { text = t; textSize = 14f }.also { root.addView(it) }

        root.addView(TextView(this).apply {
            text = "JP Subs"; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
        })
        para("Live English subtitles for Japanese audio playing in any app – Chrome, YouTube and more. " +
             "Everything runs on your phone, free and offline.")

        // 1. Model
        heading("1. Speech model")
        val group = RadioGroup(this)
        Model.values().forEach { m ->
            group.addView(RadioButton(this).apply {
                id = View.generateViewId(); text = m.label; tag = m
                isChecked = Settings.model(this@MainActivity) == m
            })
        }
        group.setOnCheckedChangeListener { g, id ->
            val m = g.findViewById<RadioButton>(id).tag as Model
            Settings.setModel(this, m); refresh()
        }
        root.addView(group)
        downloadBtn = Button(this).apply { setOnClickListener { download() } }
        root.addView(downloadBtn)
        dlProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        root.addView(dlProgress)

        // 2. Options
        heading("2. Options")
        root.addView(CheckBox(this).apply {
            text = "Accuracy mode (better subtitles, uses more battery, a bit more delay)"
            isChecked = Settings.accurate(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Settings.setAccurate(this@MainActivity, v) }
        })
        root.addView(CheckBox(this).apply {
            text = "Faster processing (less delay, slightly less accurate – try this with Medium)"
            isChecked = Settings.fast(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Settings.setFast(this@MainActivity, v) }
        })
        root.addView(CheckBox(this).apply {
            text = "Show Japanese text instead of English"
            isChecked = Settings.japaneseOnly(this@MainActivity)
            setOnCheckedChangeListener { _, v -> Settings.setJapaneseOnly(this@MainActivity, v) }
        })
        val sizeLabel = TextView(this).also { root.addView(it) }
        root.addView(SeekBar(this).apply {
            max = 16
            progress = Settings.textSize(this@MainActivity) - 14
            sizeLabel.text = "Subtitle size: ${progress + 14}"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    Settings.setTextSize(this@MainActivity, p + 14); sizeLabel.text = "Subtitle size: ${p + 14}"
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })
        para("Options apply the next time you press Start.")

        // 3. Start
        heading("3. Start")
        para("Android will ask to share your screen. Choose “Entire screen”. " +
             "Only the sound is used – nothing is recorded or sent anywhere.")
        startBtn = Button(this).apply { setOnClickListener { toggle() } }
        root.addView(startBtn)
        status = TextView(this).apply { setPadding(0, (10 * dp).toInt(), 0, 0) }
        root.addView(status)

        heading("Tips")
        para("• Drag the subtitle box up or down to move it.\n" +
             "• Some apps (e.g. Netflix and other protected streaming apps) block audio capture, so no subtitles appear there.\n" +
             "• Works best on clear dialogue. Loud music or several people talking at once lowers accuracy.\n" +
             "• Stop it from the notification or this screen.")

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val m = Settings.model(this)
        downloadBtn.isEnabled = !downloading
        downloadBtn.text = when {
            downloading -> "Downloading…"
            m.isDownloaded(this) -> "Downloaded ✓ (tap to re-download)"
            else -> "Download model (${m.sizeMb} MB, once)"
        }
        startBtn.text = if (CaptionService.isRunning) "Stop subtitles" else "Start subtitles"
    }

    private fun download() {
        val m = Settings.model(this)
        downloading = true; dlProgress.progress = 0; dlProgress.visibility = View.VISIBLE; refresh()
        Thread {
            val err = runCatching {
                Downloader.download(this, m) { p -> runOnUiThread { dlProgress.progress = p } }
            }.exceptionOrNull()
            runOnUiThread {
                downloading = false; dlProgress.visibility = View.GONE; refresh()
                status.text = if (err == null) "Model ready." else "Download failed: ${err.message}. Check your internet and try again."
            }
        }.start()
    }

    private fun toggle() {
        if (CaptionService.isRunning) {
            startService(Intent(this, CaptionService::class.java).setAction(CaptionService.ACTION_STOP))
            startBtn.postDelayed({ refresh() }, 500)
            return
        }
        if (!Settings.model(this).isDownloaded(this)) {
            toast("Download the model first (step 1)."); return
        }
        if (!AndroidSettings.canDrawOverlays(this)) {
            toast("Allow “Display over other apps” for JP Subs, then come back.")
            startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isNotEmpty()) {
            status.text = "Android needs the audio permission to hear what other apps play. " +
                          "JP Subs never uses your microphone."
            requestPermissions(needed.toTypedArray(), REQ_PERMS); return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == REQ_PERMS) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) toggle()
            else status.text = "Audio permission is required to capture video sound."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) { status.text = "Screen-share permission was cancelled."; return }
        val i = Intent(this, CaptionService::class.java)
            .putExtra(CaptionService.EXTRA_CODE, resultCode)
            .putExtra(CaptionService.EXTRA_DATA, data)
        startForegroundService(i)
        status.text = "Running. Open your video app – subtitles will float on top."
        startBtn.postDelayed({ refresh() }, 800)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_PERMS = 1
        private const val REQ_CAPTURE = 2
    }
}
