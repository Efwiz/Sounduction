package com.efwiz.sounduction

import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.TextUnit
import com.efwiz.sounduction.audio.AudioDocument
import com.efwiz.sounduction.audio.AudioEditState
import com.efwiz.sounduction.audio.AudioEffects
import com.efwiz.sounduction.audio.AudioExporter
import com.efwiz.sounduction.audio.AudioImporter
import com.efwiz.sounduction.audio.FrameRange
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.PrismalGlassSurface
import com.styropyr0.prismal.components.PrismalGlassBottomTab
import com.styropyr0.prismal.components.PrismalGlassBottomTabs
import com.styropyr0.prismal.components.PrismalGlassButton
import com.styropyr0.prismal.components.PrismalGlassSlider
import com.styropyr0.prismal.components.PrismalGlassToggle
import com.styropyr0.prismal.shapes.PrismalRoundedRectangle
import com.styropyr0.prismal.sources.prismalGlassLayer
import com.styropyr0.prismal.sources.rememberPrismalGlassLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

private val Night = Color(0xFF090B14)
private val Accent = Color(0xFF9B8CFF)
private val Cyan = Color(0xFF7DE6DB)
private val Muted = Color(0xFF9CA5BB)
private val Bright = Color(0xFFF3F4FC)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent { SounductionApp() }
    }
}

@Composable
private fun SounductionApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backdrop = rememberPrismalGlassLayer()
    var tab by remember { mutableIntStateOf(0) }
    var document by remember { mutableStateOf<AudioDocument?>(null) }
    var edit by remember { mutableStateOf(AudioEditState()) }
    var previousEdit by remember { mutableStateOf<AudioEditState?>(null) }
    var effects by remember { mutableStateOf(AudioEffects()) }
    var selectionStart by remember { mutableFloatStateOf(0.08f) }
    var selectionEnd by remember { mutableFloatStateOf(0.92f) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("Ready when you are") }
    var playing by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var bitrate by remember { mutableIntStateOf(192000) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = "Reading audio…"
                try {
                    val destination = File(context.cacheDir, "sounduction_import_\${System.currentTimeMillis()}.wav")
                    val imported = AudioImporter.importAudio(context, uri, destination)
                    document = imported
                    edit = AudioEditState(0L, imported.frameCount)
                    previousEdit = null
                    selectionStart = 0f
                    selectionEnd = 1f
                    status = "Imported \${imported.displayName}"
                    tab = 0
                } catch (error: Exception) {
                    status = error.message ?: "Could not import this audio"
                } finally {
                    busy = false
                }
            }
        }
    }

    val wavLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val current = document
        if (uri != null && current != null) {
            scope.launch {
                busy = true
                progress = 0f
                status = "Rendering WAV…"
                try {
                    val temp = File(context.cacheDir, "sounduction_export.wav")
                    AudioExporter.exportWav(current, edit, effects, temp) { progress = it }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            temp.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("Could not open export destination")
                    }
                    status = "WAV export complete"
                } catch (error: Exception) {
                    status = error.message ?: "Export failed"
                } finally {
                    busy = false
                }
            }
        }
    }

    val m4aLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        val current = document
        if (uri != null && current != null) {
            scope.launch {
                busy = true
                progress = 0f
                status = "Encoding AAC…"
                try {
                    val temp = File(context.cacheDir, "sounduction_export.m4a")
                    AudioExporter.exportM4a(current, edit, effects, temp, bitrate) { progress = it }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            temp.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("Could not open export destination")
                    }
                    status = "M4A export complete"
                } catch (error: Exception) {
                    status = error.message ?: "AAC export failed"
                } finally {
                    busy = false
                }
            }
        }
    }

    DisposableEffect(document) {
        onDispose {
            try { mediaPlayer?.stop() } catch (_: Exception) { }
            mediaPlayer?.release()
            mediaPlayer = null
            playing = false
        }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF11182A), Night, Color(0xFF19132B), Color(0xFF080D17)))
        )
    ) {
        Box(
            Modifier.fillMaxSize()
                .prismalGlassLayer(backdrop)
                .drawBehind {
                    drawCircle(
                        Brush.radialGradient(listOf(Accent.copy(alpha = 0.22f), Color.Transparent)),
                        radius = size.minDimension * 0.72f,
                        center = Offset(size.width * 0.86f, size.height * 0.14f)
                    )
                    drawCircle(
                        Brush.radialGradient(listOf(Cyan.copy(alpha = 0.11f), Color.Transparent)),
                        radius = size.minDimension * 0.56f,
                        center = Offset(size.width * 0.08f, size.height * 0.78f)
                    )
                }
        )

        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 18.dp)
        ) {
            TopBar(backdrop, busy) { importLauncher.launch(arrayOf("audio/*")) }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextLabel(status, 11.sp, Muted, Modifier.weight(1f), maxLines = 1)
                if (busy) TextLabel("\${(progress * 100).toInt()}%", 11.sp, Cyan)
            }
            Spacer(Modifier.height(8.dp))
            AnimatedContent(targetState = tab, label = "main tabs") { currentTab ->
                when (currentTab) {
                    0 -> EditorScreen(
                        backdrop, document, edit, selectionStart, selectionEnd,
                        onSelectionStart = { selectionStart = it.coerceIn(0f, selectionEnd - 0.01f) },
                        onSelectionEnd = { selectionEnd = it.coerceIn(selectionStart + 0.01f, 1f) },
                        onImport = { importLauncher.launch(arrayOf("audio/*")) },
                        onTrim = {
                            document?.let { doc ->
                                previousEdit = edit
                                val start = (selectionStart * doc.frameCount).toLong().coerceIn(0L, doc.frameCount - 1L)
                                val end = (selectionEnd * doc.frameCount).toLong().coerceIn(start + 1L, doc.frameCount)
                                edit = edit.copy(startFrame = start, endFrame = end, removed = emptyList(), splitMarkers = emptyList())
                                selectionStart = start.toFloat() / doc.frameCount
                                selectionEnd = end.toFloat() / doc.frameCount
                                status = "Trim applied"
                            }
                        },
                        onCut = {
                            document?.let { doc ->
                                val start = (selectionStart * doc.frameCount).toLong()
                                val end = (selectionEnd * doc.frameCount).toLong()
                                if (end > start) {
                                    previousEdit = edit
                                    edit = edit.copy(removed = edit.removed + FrameRange(start, end))
                                    status = "Selection removed on export"
                                }
                            }
                        },
                        onSplit = {
                            document?.let { doc ->
                                previousEdit = edit
                                val marker = (selectionStart * doc.frameCount).toLong()
                                edit = edit.copy(splitMarkers = (edit.splitMarkers + marker).distinct().sorted())
                                status = "Split marker added"
                            }
                        },
                        onUndo = {
                            previousEdit?.let { edit = it; previousEdit = null; status = "Undo complete" }
                        },
                        onReset = {
                            document?.let {
                                previousEdit = edit
                                edit = AudioEditState(0L, it.frameCount)
                                selectionStart = 0f
                                selectionEnd = 1f
                                status = "Edits reset"
                            }
                        },
                        playing = playing,
                        onPlay = {
                            val current = document
                            if (current != null) {
                                try {
                                    if (playing) {
                                        mediaPlayer?.pause()
                                        playing = false
                                    } else {
                                        if (mediaPlayer == null) {
                                            mediaPlayer = MediaPlayer().apply {
                                                setDataSource(current.file.absolutePath)
                                                prepare()
                                                setOnCompletionListener { playing = false }
                                            }
                                        }
                                        val player = mediaPlayer!!
                                        val seekMs = (selectionStart * current.durationSeconds * 1000.0).toInt()
                                        player.seekTo(seekMs)
                                        player.start()
                                        playing = true
                                    }
                                } catch (error: Exception) {
                                    status = error.message ?: "Playback unavailable"
                                }
                            }
                        }
                    )
                    1 -> EffectsScreen(backdrop, effects) { effects = it }
                    2 -> SpaceScreen(backdrop, effects) { effects = it }
                    else -> ExportScreen(
                        backdrop, document, edit, bitrate,
                        onBitrate = { bitrate = it },
                        onWav = { wavLauncher.launch("Sounduction-master.wav") },
                        onM4a = { m4aLauncher.launch("Sounduction-master.m4a") },
                        onImport = { importLauncher.launch(arrayOf("audio/*")) },
                        busy = busy
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            PrismalGlassBottomTabs(
                selectedTabIndex = { tab },
                onTabSelected = { tab = it },
                backdrop = backdrop,
                tabsCount = 4,
                modifier = Modifier.fillMaxWidth()
            ) {
                val titles = listOf("Edit", "Effects", "3D Space", "Export")
                val symbols = listOf("◫", "✧", "◉", "⇧")
                titles.forEachIndexed { index, title ->
                    PrismalGlassBottomTab(onClick = { tab = index }) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            TextLabel(symbols[index], 19.sp, if (tab == index) Color(0xFF111522) else Muted)
                            TextLabel(title, 9.sp, if (tab == index) Color(0xFF111522) else Muted, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TopBar(backdrop: PrismalBackdrop, busy: Boolean, onImport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            TextLabel("SOUNDUCTION", 19.sp, Bright, weight = FontWeight.Bold)
            TextLabel("AUDIO WORKSPACE", 8.sp, Muted, weight = FontWeight.SemiBold)
        }
        PrismalGlassButton(onClick = onImport, backdrop = backdrop) {
            TextLabel(if (busy) "Working…" else "＋  Import", 12.sp, Bright, weight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun EditorScreen(
    backdrop: PrismalBackdrop,
    document: AudioDocument?,
    edit: AudioEditState,
    selectionStart: Float,
    selectionEnd: Float,
    onSelectionStart: (Float) -> Unit,
    onSelectionEnd: (Float) -> Unit,
    onImport: () -> Unit,
    onTrim: () -> Unit,
    onCut: () -> Unit,
    onSplit: () -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit,
    playing: Boolean,
    onPlay: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (document == null) {
            GlassPanel(backdrop, Modifier.fillMaxWidth().padding(top = 26.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier.size(76.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Accent.copy(.34f), Cyan.copy(.2f))))
                            .border(1.dp, Color.White.copy(alpha = .22f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) { TextLabel("♫", 34.sp, Bright) }
                    TextLabel("Your sound, shaped.", 21.sp, Bright, weight = FontWeight.Bold)
                    TextLabel("Import a recording or track to start editing.", 12.sp, Muted, textAlign = TextAlign.Center)
                    GlassAction(backdrop, "Choose audio", onImport)
                    TextLabel("MP3 · WAV · FLAC · M4A · OGG · AAC", 9.sp, Muted)
                }
            }
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextLabel("A mobile audio studio", 14.sp, Bright, weight = FontWeight.SemiBold)
                    TextLabel("Non-destructive editing, stereo shaping, spatial ambience and clean exports — in one vertical workspace.", 11.sp, Muted)
                }
            }
        } else {
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            TextLabel(document.displayName, 13.sp, Bright, weight = FontWeight.SemiBold, maxLines = 1)
                            val channelLabel = if (document.channels == 1) "Mono" else "Stereo"
                            TextLabel("\${formatTime(document.durationSeconds)}  ·  \${document.sampleRate} Hz  ·  $channelLabel", 9.sp, Muted)
                        }
                        Box(Modifier.clip(CircleShape).background(Cyan.copy(alpha = .14f)).padding(horizontal = 9.dp, vertical = 5.dp)) {
                            TextLabel("PCM", 9.sp, Cyan, weight = FontWeight.Bold)
                        }
                    }
                    Waveform(
                        document, selectionStart, selectionEnd,
                        edit.splitMarkers.map { it.toFloat() / document.frameCount.coerceAtLeast(1L) },
                        Modifier.fillMaxWidth().height(146.dp)
                    )
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        TextLabel(formatTime(selectionStart * document.durationSeconds), 10.sp, Cyan)
                        TextLabel("SELECTED REGION", 8.sp, Muted)
                        TextLabel(formatTime(selectionEnd * document.durationSeconds), 10.sp, Cyan)
                    }
                    TextLabel("Selection start", 10.sp, Muted)
                    PrismalGlassSlider(
                        value = { selectionStart },
                        onValueChange = onSelectionStart,
                        valueRange = 0f..0.99f,
                        visibilityThreshold = 0.002f,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth().height(30.dp)
                    )
                    TextLabel("Selection end", 10.sp, Muted)
                    PrismalGlassSlider(
                        value = { selectionEnd },
                        onValueChange = onSelectionEnd,
                        valueRange = 0.01f..1f,
                        visibilityThreshold = 0.002f,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth().height(30.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                GlassAction(backdrop, if (playing) "Ⅱ  Pause" else "▶  Preview", onPlay, Modifier.weight(1f))
                GlassAction(backdrop, "Trim", onTrim, Modifier.weight(1f))
                GlassAction(backdrop, "Cut", onCut, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                MiniAction(backdrop, "Split marker", onSplit, Modifier.weight(1f))
                MiniAction(backdrop, "Undo", onUndo, Modifier.weight(1f))
                MiniAction(backdrop, "Reset", onReset, Modifier.weight(1f))
            }
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    TextLabel("Edit history", 12.sp, Bright, weight = FontWeight.SemiBold)
                    TextLabel("\${edit.removed.size} cut region(s)  ·  \${edit.splitMarkers.size} split marker(s)", 10.sp, Muted)
                    TextLabel("Trim and cuts are applied to the rendered export. Split markers are kept as edit points.", 9.sp, Muted)
                }
            }
        }
    }
}

@Composable
private fun Waveform(
    document: AudioDocument,
    selectionStart: Float,
    selectionEnd: Float,
    markers: List<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier
            .clip(PrismalRoundedRectangle(18.dp))
            .background(Color(0xFF0B1020).copy(alpha = .7f))
            .pointerInput(document) { detectTapGestures { } }
    ) {
        val w = size.width
        val h = size.height
        val startX = selectionStart * w
        val endX = selectionEnd * w
        drawRect(Color(0xFF9B8CFF).copy(alpha = .08f), size = Size(w, h))
        drawRect(Color(0xFF7DE6DB).copy(alpha = .09f), topLeft = Offset(startX, 0f), size = Size((endX - startX).coerceAtLeast(0f), h))
        val center = h / 2f
        val step = w / document.peaks.size.coerceAtLeast(1)
        document.peaks.forEachIndexed { index, peak ->
            val x = index * step + step / 2f
            val amp = (peak.coerceIn(.025f, 1f) * h * .42f).coerceAtLeast(2.dp.toPx())
            val selected = x >= startX && x <= endX
            drawLine(
                color = if (selected) Cyan.copy(alpha = .92f) else Accent.copy(alpha = .65f),
                start = Offset(x, center - amp),
                end = Offset(x, center + amp),
                strokeWidth = maxOf(1.dp.toPx(), step * .58f),
                cap = StrokeCap.Round
            )
        }
        markers.forEach { fraction ->
            val x = fraction * w
            drawLine(Color.White.copy(alpha = .9f), Offset(x, 0f), Offset(x, h), strokeWidth = 1.dp.toPx())
            drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(x, 7.dp.toPx()))
        }
        drawLine(Color.White.copy(alpha = .16f), Offset(0f, center), Offset(w, center), strokeWidth = 1.dp.toPx())
        drawLine(Cyan, Offset(startX, 0f), Offset(startX, h), strokeWidth = 1.5.dp.toPx())
        drawLine(Cyan, Offset(endX, 0f), Offset(endX, h), strokeWidth = 1.5.dp.toPx())
    }
}

@Composable
private fun EffectsScreen(backdrop: PrismalBackdrop, effects: AudioEffects, onEffects: (AudioEffects) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Header("Sound shaping", "Change the character of your recording.")
        SliderCard(backdrop, "Playback speed", "\${effects.speed.format(2)}×", effects.speed, .5f..2f) { onEffects(effects.copy(speed = it)) }
        SliderCard(backdrop, "Pitch shift", "\${effects.pitchSemitones.toInt()} st", effects.pitchSemitones, -12f..12f) { onEffects(effects.copy(pitchSemitones = it)) }
        SliderCard(backdrop, "Output volume", "\${(effects.volume * 100).toInt()}%", effects.volume, 0f..2f) { onEffects(effects.copy(volume = it)) }
        SliderCard(backdrop, "Gain", "\${effects.gainDb.toInt()} dB", effects.gainDb, -24f..24f) { onEffects(effects.copy(gainDb = it)) }
        SliderCard(backdrop, "Echo", "\${(effects.echo * 100).toInt()}%", effects.echo, 0f..1f) { onEffects(effects.copy(echo = it)) }
        SliderCard(backdrop, "Reverb", "\${(effects.reverb * 100).toInt()}%", effects.reverb, 0f..1f) { onEffects(effects.copy(reverb = it)) }
        Header("Recording repair", "A practical cleanup chain for rough takes.")
        ToggleCard(backdrop, "Noise reduction", "Soft adaptive gate for quiet background noise.", effects.denoise) { onEffects(effects.copy(denoise = it)) }
        ToggleCard(backdrop, "Low rumble filter", "High-pass filter around 75 Hz.", effects.highPass) { onEffects(effects.copy(highPass = it)) }
        ToggleCard(backdrop, "Voice compressor", "Tames loud peaks and lifts perceived consistency.", effects.compressor) { onEffects(effects.copy(compressor = it)) }
        TextLabel("Noise reduction here is a light gate, not studio-grade spectral denoising.", 9.sp, Muted)
    }
}

@Composable
private fun SpaceScreen(backdrop: PrismalBackdrop, effects: AudioEffects, onEffects: (AudioEffects) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Header("3D Sound Space", "Shape the room, then place the source.")
        GlassPanel(backdrop, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextLabel("Room visualizer", 13.sp, Bright, weight = FontWeight.SemiBold)
                Canvas(
                    Modifier.fillMaxWidth().height(224.dp)
                        .clip(PrismalRoundedRectangle(20.dp))
                        .background(Color(0xFF0A1020))
                        .pointerInput(effects.sourceX, effects.sourceY) {
                            detectTapGestures { point ->
                                val x = ((point.x / size.width) * 2f - 1f).coerceIn(-1f, 1f)
                                val y = (point.y / size.height).coerceIn(0f, 1f)
                                onEffects(effects.copy(sourceX = x, sourceY = y))
                            }
                        }
                ) {
                    val room = Size(size.width * .76f, size.height * .68f)
                    val left = (size.width - room.width) / 2f
                    val top = (size.height - room.height) / 2f
                    drawRoundRect(
                        Brush.linearGradient(listOf(Color(0xFF243451), Color(0xFF12192A))),
                        Offset(left, top), room,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx())
                    )
                    for (i in 1..4) {
                        val x = left + room.width * i / 5f
                        drawLine(Color.White.copy(alpha = .10f), Offset(x, top), Offset(x, top + room.height), 1.dp.toPx())
                        val y = top + room.height * i / 5f
                        drawLine(Color.White.copy(alpha = .10f), Offset(left, y), Offset(left + room.width, y), 1.dp.toPx())
                    }
                    drawOval(
                        Color(0xFF9B8CFF).copy(alpha = .17f + effects.roomFill * .22f),
                        Offset(left + room.width * .12f, top + room.height * .13f),
                        Size(room.width * .76f, room.height * .74f),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    val sourceX = left + room.width * ((effects.sourceX + 1f) / 2f)
                    val sourceY = top + room.height * effects.sourceY
                    drawCircle(Cyan.copy(alpha = .16f), room.width * .17f, Offset(sourceX, sourceY))
                    drawCircle(Cyan, 7.dp.toPx(), Offset(sourceX, sourceY))
                    drawCircle(Color.White.copy(alpha = .9f), 2.dp.toPx(), Offset(sourceX, sourceY))
                }
                TextLabel("Tap inside the room to move the sound source.", 9.sp, Muted)
            }
        }
        SliderCard(backdrop, "Room size", "\${(effects.roomSize * 100).toInt()}%", effects.roomSize, 0f..1f) { onEffects(effects.copy(roomSize = it)) }
        SliderCard(backdrop, "Room fill / density", "\${(effects.roomFill * 100).toInt()}%", effects.roomFill, 0f..1f) { onEffects(effects.copy(roomFill = it)) }
        SliderCard(backdrop, "Stereo width", "\${(effects.stereoWidth * 100).toInt()}%", effects.stereoWidth, 0f..2f) { onEffects(effects.copy(stereoWidth = it)) }
        SliderCard(backdrop, "Source depth", "\${(effects.sourceY * 100).toInt()}%", effects.sourceY, 0f..1f) { onEffects(effects.copy(sourceY = it)) }
        TextLabel("This is a stereo room / pan model, not object-based Dolby Atmos or headphone HRTF rendering.", 9.sp, Muted)
    }
}

@Composable
private fun ExportScreen(
    backdrop: PrismalBackdrop,
    document: AudioDocument?,
    edit: AudioEditState,
    bitrate: Int,
    onBitrate: (Int) -> Unit,
    onWav: () -> Unit,
    onM4a: () -> Unit,
    onImport: () -> Unit,
    busy: Boolean
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header("Export studio", "Choose a clean master or a compact share copy.")
        if (document == null) {
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextLabel("No audio loaded", 15.sp, Bright, weight = FontWeight.SemiBold)
                    GlassAction(backdrop, "Import a track", onImport)
                }
            }
        } else {
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    TextLabel("Current project", 12.sp, Bright, weight = FontWeight.SemiBold)
                    TextLabel(document.displayName, 11.sp, Muted, maxLines = 1)
                    TextLabel("\${document.sampleRate} Hz · \${document.channels}-channel · 16-bit source PCM", 10.sp, Muted)
                    TextLabel("\${edit.startFrame}–\${edit.endFrame} frames · \${edit.removed.size} cut(s)", 9.sp, Cyan)
                }
            }
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextLabel("AAC quality", 13.sp, Bright, weight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(128000, 192000, 256000, 320000).forEach { rate ->
                            FormatChip(backdrop, "\${rate / 1000}k", bitrate == rate) { onBitrate(rate) }
                        }
                    }
                    TextLabel("AAC-LC · \${bitrate / 1000} kbps · M4A container", 10.sp, Muted)
                }
            }
            GlassPanel(backdrop, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextLabel("Available exports", 13.sp, Bright, weight = FontWeight.SemiBold)
                    ExportFormat(backdrop, "WAV", "Lossless · PCM 16-bit · source sample rate", "⇩", onWav)
                    ExportFormat(backdrop, "M4A", "AAC-LC · adjustable bitrate · compact", "♫", onM4a)
                }
            }
            TextLabel("MP3, FLAC and OGG import through Android's installed decoders. This build exports WAV and M4A; more encoders can be added without changing the edit project.", 9.sp, Muted)
        }
        if (busy) TextLabel("Preparing your mix…", 11.sp, Cyan)
    }
}

@Composable
private fun SliderCard(
    backdrop: PrismalBackdrop,
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val normalized = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    GlassPanel(backdrop, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextLabel(title, 11.sp, Bright, Modifier.weight(1f), weight = FontWeight.Medium)
                TextLabel(valueText, 11.sp, Cyan, weight = FontWeight.SemiBold)
            }
            PrismalGlassSlider(
                value = { normalized },
                onValueChange = { fraction -> onChange(range.start + fraction * (range.endInclusive - range.start)) },
                valueRange = 0f..1f,
                visibilityThreshold = 0.001f,
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth().height(30.dp)
            )
        }
    }
}

@Composable
private fun ToggleCard(
    backdrop: PrismalBackdrop,
    title: String,
    subtitle: String,
    selected: Boolean,
    onSelected: (Boolean) -> Unit
) {
    GlassPanel(backdrop, Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                TextLabel(title, 11.sp, Bright, weight = FontWeight.SemiBold)
                TextLabel(subtitle, 9.sp, Muted)
            }
            PrismalGlassToggle(selected = { selected }, onSelect = onSelected, backdrop = backdrop)
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TextLabel(title, 21.sp, Bright, weight = FontWeight.Bold)
        TextLabel(subtitle, 10.sp, Muted)
    }
}

@Composable
private fun GlassPanel(backdrop: PrismalBackdrop, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    PrismalGlassSurface(
        backdrop = backdrop,
        shape = { PrismalRoundedRectangle(23.dp) },
        tint = Color(0xFFB8C8FF),
        tintAlpha = .055f,
        blurRadius = 13.dp,
        adaptiveLuminance = true,
        modifier = modifier
            .border(.5.dp, Color.Black.copy(alpha = .72f), PrismalRoundedRectangle(23.dp))
            .drawBehind {
                drawLine(
                    Brush.horizontalGradient(listOf(Color.White.copy(alpha = .26f), Color.White.copy(alpha = .015f))),
                    Offset(20.dp.toPx(), 1.dp.toPx()),
                    Offset(size.width - 20.dp.toPx(), 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
    ) { content() }
}

@Composable
private fun GlassAction(backdrop: PrismalBackdrop, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PrismalGlassButton(onClick = onClick, backdrop = backdrop, modifier = modifier) {
        TextLabel(label, 11.sp, Bright, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun MiniAction(backdrop: PrismalBackdrop, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PrismalGlassButton(onClick = onClick, backdrop = backdrop, modifier = modifier) {
        TextLabel(label, 10.sp, Bright)
    }
}

@Composable
private fun FormatChip(backdrop: PrismalBackdrop, label: String, selected: Boolean, onClick: () -> Unit) {
    PrismalGlassButton(onClick = onClick, backdrop = backdrop) {
        TextLabel(label, 10.sp, if (selected) Cyan else Bright, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun ExportFormat(
    backdrop: PrismalBackdrop,
    title: String,
    detail: String,
    symbol: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(PrismalRoundedRectangle(16.dp))
            .background(Color.White.copy(alpha = .035f))
            .border(.5.dp, Color.White.copy(alpha = .13f), PrismalRoundedRectangle(16.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(39.dp).clip(CircleShape).background(Accent.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
            TextLabel(symbol, 17.sp, Cyan)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TextLabel(title, 12.sp, Bright, weight = FontWeight.Bold)
            TextLabel(detail, 9.sp, Muted)
        }
        PrismalGlassButton(onClick = onClick, backdrop = backdrop) {
            TextLabel("Export", 10.sp, Bright, weight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun TextLabel(
    text: String,
    size: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 2,
    textAlign: TextAlign = TextAlign.Start
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = textAlign, lineHeight = size * 1.35f),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

private fun formatTime(seconds: Double): String {
    val safe = seconds.coerceAtLeast(0.0)
    val minutes = safe.toInt() / 60
    val remainder = safe - minutes * 60
    return String.format(Locale.US, "%02d:%04.1f", minutes, remainder)
}

private fun Float.format(decimals: Int): String = String.format(Locale.US, "%.\${decimals}f", this)
