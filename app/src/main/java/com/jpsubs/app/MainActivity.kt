package com.jpsubs.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Palette.Violet, background = Palette.Ink)) {
                HomeScreen()
            }
        }
    }
}

private enum class Sheet { NONE, PRIVACY, OVERLAY }

@OptIn(ExperimentalTextApi::class)
@Composable
private fun HomeScreen() {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val scope = rememberCoroutineScope()

    var running by remember { mutableStateOf(CaptionService.isRunning) }
    var modelsReady by remember { mutableStateOf(Models.ready(ctx)) }
    var source by remember { mutableStateOf(Prefs.source(ctx)) }
    var accurate by remember { mutableStateOf(Prefs.accurate(ctx)) }
    var quality by remember { mutableStateOf(Prefs.quality(ctx)) }
    var japanese by remember { mutableStateOf(Prefs.japanese(ctx)) }
    var showDelay by remember { mutableStateOf(Prefs.showDelay(ctx)) }
    var textSize by remember { mutableFloatStateOf(Prefs.textSize(ctx)) }
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var message by remember { mutableStateOf("") }

    // Keep the UI in sync with the background service.
    LaunchedEffect(Unit) {
        while (true) { running = CaptionService.isRunning; delay(400) }
    }
    // First launch: unpack the bundled speech models (a few seconds, once).
    LaunchedEffect(Unit) {
        if (!modelsReady) {
            withContext(Dispatchers.IO) { runCatching { Models.install(ctx) } }
            modelsReady = Models.ready(ctx)
            if (!modelsReady) message = "Could not unpack the speech model. Free some storage and reopen the app."
        }
    }

    fun startService(code: Int = 0, data: Intent? = null) {
        val i = Intent(ctx, CaptionService::class.java).putExtra(CaptionService.EXTRA_SOURCE, source.name)
        if (data != null) i.putExtra(CaptionService.EXTRA_CODE, code).putExtra(CaptionService.EXTRA_DATA, data)
        ctx.startForegroundService(i)
        message = if (source == Source.SYSTEM) "Listening. Open your video – subtitles float on top."
                  else "Listening through the microphone. Play the video out loud."
        scope.launch { delay(600); running = CaptionService.isRunning }
    }

    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) startService(r.resultCode, r.data)
        else message = "Cancelled. You can also use Microphone mode, which needs no sharing prompt."
    }

    fun launchCapture() {
        message = "On Android's prompt, choose “Entire screen” – only the sound is used."
        val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
        captureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    fun proceed() {
        if (source == Source.SYSTEM) {
            if (!Prefs.explainerSeen(ctx)) sheet = Sheet.PRIVACY else launchCapture()
        } else startService()
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) proceed()
        else message = "Audio access is needed to hear the video. JP Subs never stores or sends audio."
    }

    fun onOrb() {
        if (running) {
            ctx.startService(Intent(ctx, CaptionService::class.java).setAction(CaptionService.ACTION_STOP))
            message = ""
            scope.launch { delay(500); running = CaptionService.isRunning }
            return
        }
        if (!Settings.canDrawOverlays(ctx)) { sheet = Sheet.OVERLAY; return }
        val need = mutableListOf<String>()
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) permLauncher.launch(need.toTypedArray()) else proceed()
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(active = running)

        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                "JP Subs",
                style = TextStyle(brush = Brush.linearGradient(listOf(Color.White, Palette.Pink, Palette.Violet))),
                fontSize = 40.sp, fontWeight = FontWeight.Bold
            )
            Text("Live English subtitles for Japanese audio", color = Palette.SubText, fontSize = 15.sp)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("On-device AI"); Chip("No internet"); Chip("Free")
            }

            Spacer(Modifier.height(18.dp))
            PowerOrb(on = running, enabled = modelsReady, onClick = { onOrb() })
            Text(
                when {
                    !modelsReady -> "Preparing speech model…"
                    running -> "Listening"
                    else -> "Tap to start"
                },
                color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold
            )
            if (!modelsReady) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(0.5f), color = Palette.Pink, trackColor = Color.White.copy(alpha = 0.1f))
            }
            AnimatedVisibility(message.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                Text(message, color = Palette.SubText, fontSize = 13.5.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp, start = 12.dp, end = 12.dp))
            }

            Spacer(Modifier.height(24.dp))
            GlassCard {
                SectionTitle("Listen to")
                Segmented(listOf("Phone audio", "Microphone"), if (source == Source.SYSTEM) 0 else 1, enabled = !running) {
                    source = if (it == 0) Source.SYSTEM else Source.MIC
                    Prefs.setSource(ctx, source)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (source == Source.SYSTEM)
                        "Best quality. Works with earphones. Android will show a one-time sharing prompt – only the sound is used."
                    else
                        "No sharing prompt. Hears the video through the mic, so play it out loud (not with earphones).",
                    color = Palette.SubText, fontSize = 12.5.sp, lineHeight = 17.sp
                )
            }

            Spacer(Modifier.height(14.dp))
            GlassCard {
                SectionTitle("Subtitles")
                Segmented(listOf("Accurate", "Fastest"), if (quality == Quality.ACCURATE) 0 else 1, enabled = !running) {
                    quality = if (it == 0) Quality.ACCURATE else Quality.FAST
                    Prefs.setQuality(ctx, quality)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (quality == Quality.ACCURATE)
                        "Larger AI model: much better translations, about 1–2 s more delay. Takes a few seconds to load."
                    else
                        "Smaller AI model: subtitles in about a second, but more mistakes.",
                    color = Palette.SubText, fontSize = 12.5.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(14.dp))
                SubtitlePreview(textSize)
                Spacer(Modifier.height(12.dp))
                Text("Text size", color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = textSize, onValueChange = { textSize = it }, valueRange = 14f..28f,
                    onValueChangeFinished = { Prefs.setTextSize(ctx, textSize) },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Palette.Pink,
                        inactiveTrackColor = Color.White.copy(alpha = 0.15f))
                )
                ToggleRow("Accuracy boost", "Slightly better wording on final lines, a little more battery.", accurate) {
                    accurate = it; Prefs.setAccurate(ctx, it)
                }
                ToggleRow("Show Japanese text", "Japanese transcript instead of English – great for learning.", japanese) {
                    japanese = it; Prefs.setJapanese(ctx, it)
                }
                ToggleRow("Show delay", "Displays how many seconds each line arrived after speech.", showDelay) {
                    showDelay = it; Prefs.setShowDelay(ctx, it)
                }
                if (running) Text("Changes apply next time you start.", color = Palette.Faint, fontSize = 12.sp)
            }

            Spacer(Modifier.height(14.dp))
            GlassCard {
                SectionTitle("Your privacy")
                Bullet("JP Subs has no internet permission – it physically cannot send anything anywhere.")
                Bullet("It never captures your screen. Android calls it “sharing” because that is the only way apps may hear other apps' sound.")
                Bullet("Audio is translated in memory and thrown away instantly. Nothing is saved.")
                Bullet("Fully open source: github.com/NectarScript/jp-subs")
            }
            Spacer(Modifier.height(32.dp))
        }

        // ------------------------------------------------ bottom sheets
        AnimatedVisibility(sheet != Sheet.NONE, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                    .clickable(remember { MutableInteractionSource() }, null) { sheet = Sheet.NONE },
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp).fillMaxWidth()
                        .glass(strength = 1.4f).background(Palette.Ink.copy(alpha = 0.55f))
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .padding(22.dp)
                ) {
                    if (sheet == Sheet.PRIVACY) {
                        Text("Before Android asks…", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Android will show a “start recording or casting” prompt. That wording is Android's – " +
                            "it is the only permission that lets an app hear sound from other apps.",
                            color = Palette.SubText, fontSize = 14.sp, lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Bullet("Choose “Entire screen”. JP Subs only takes the sound from it.")
                        Bullet("No screen image is ever taken, and the app has no internet access.")
                        Bullet("You can stop anytime from the notification.")
                        Spacer(Modifier.height(16.dp))
                        GradientButton("Continue", Modifier.fillMaxWidth()) {
                            Prefs.setExplainerSeen(ctx); sheet = Sheet.NONE; launchCapture()
                        }
                        Spacer(Modifier.height(10.dp))
                        GhostButton("Use microphone instead", Modifier.fillMaxWidth()) {
                            sheet = Sheet.NONE; source = Source.MIC; Prefs.setSource(ctx, Source.MIC); startService()
                        }
                    } else if (sheet == Sheet.OVERLAY) {
                        Text("Allow floating subtitles", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "To show subtitles on top of Chrome, YouTube and other apps, turn on " +
                            "“Display over other apps” for JP Subs on the next screen, then come back.",
                            color = Palette.SubText, fontSize = 14.sp, lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(16.dp))
                        GradientButton("Open setting", Modifier.fillMaxWidth()) {
                            sheet = Sheet.NONE
                            activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                        }
                    }
                }
            }
        }
    }
}
