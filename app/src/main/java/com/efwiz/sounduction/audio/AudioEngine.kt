package com.efwiz.sounduction.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class AudioDocument(
    val file: File,
    val displayName: String,
    val sampleRate: Int,
    val channels: Int,
    val frameCount: Long,
    val peaks: FloatArray
) {
    val durationSeconds: Double get() = frameCount.toDouble() / sampleRate.coerceAtLeast(1)
}

data class FrameRange(val start: Long, val end: Long) {
    fun clipped(minFrame: Long, maxFrame: Long) =
        FrameRange(start.coerceIn(minFrame, maxFrame), end.coerceIn(minFrame, maxFrame))
}

data class AudioEditState(
    val startFrame: Long = 0L,
    val endFrame: Long = 0L,
    val removed: List<FrameRange> = emptyList(),
    val splitMarkers: List<Long> = emptyList()
)

data class AudioEffects(
    val speed: Float = 1f,
    val pitchSemitones: Float = 0f,
    val volume: Float = 1f,
    val gainDb: Float = 0f,
    val echo: Float = 0f,
    val reverb: Float = 0f,
    val roomSize: Float = 0.45f,
    val roomFill: Float = 0.4f,
    val sourceX: Float = 0f,
    val sourceY: Float = 0.5f,
    val stereoWidth: Float = 1f,
    val denoise: Boolean = false,
    val highPass: Boolean = false,
    val compressor: Boolean = false
) {
    val rate: Float
        get() = (speed * 2.0.pow(pitchSemitones / 12.0).toFloat()).coerceIn(0.25f, 4f)
}

object AudioImporter {
    suspend fun importAudio(context: Context, uri: Uri, outputFile: File): AudioDocument =
        withContext(Dispatchers.IO) {
            outputFile.parentFile?.mkdirs()
            val displayName = queryName(context, uri)
            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            var sampleRate = 44100
            var channels = 2
            val info = MediaCodec.BufferInfo()
            val random = RandomAccessFile(outputFile, "rw")
            random.setLength(0)
            random.write(ByteArray(44))
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r").use { descriptor ->
                    requireNotNull(descriptor) { "Не удалось открыть выбранный аудиофайл." }
                    if (descriptor.length >= 0L) {
                        extractor.setDataSource(descriptor.fileDescriptor, descriptor.startOffset, descriptor.length)
                    } else {
                        extractor.setDataSource(descriptor.fileDescriptor)
                    }
                    var audioTrack = -1
                    var sourceFormat: MediaFormat? = null
                    for (track in 0 until extractor.trackCount) {
                        val candidate = extractor.getTrackFormat(track)
                        if (candidate.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                            audioTrack = track
                            sourceFormat = candidate
                            break
                        }
                    }
                    require(audioTrack >= 0 && sourceFormat != null) { "В файле не найдена аудиодорожка." }
                    val audioFormat = requireNotNull(sourceFormat)
                    extractor.selectTrack(audioTrack)
                    val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
                    val activeDecoder = MediaCodec.createDecoderByType(mime)
                    decoder = activeDecoder
                    activeDecoder.configure(audioFormat, null, null, 0)
                    activeDecoder.start()
                    var inputDone = false
                    var outputDone = false
                    var outputFormat: MediaFormat = audioFormat
                    while (!outputDone) {
                        if (!inputDone) {
                            val inputIndex = activeDecoder.dequeueInputBuffer(10_000)
                            if (inputIndex >= 0) {
                                val input = activeDecoder.getInputBuffer(inputIndex)!!
                                input.clear()
                                val size = extractor.readSampleData(input, 0)
                                if (size < 0) {
                                    activeDecoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    activeDecoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val outputIndex = activeDecoder.dequeueOutputBuffer(info, 10_000)
                        when {
                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                outputFormat = activeDecoder.outputFormat
                                sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                            }
                            outputIndex >= 0 -> {
                                if (info.size > 0) {
                                    val pcm = activeDecoder.getOutputBuffer(outputIndex)!!
                                    pcm.position(info.offset)
                                    pcm.limit(info.offset + info.size)
                                    val encoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                        outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                    } else AudioFormat.ENCODING_PCM_16BIT
                                    when (encoding) {
                                        AudioFormat.ENCODING_PCM_FLOAT -> {
                                            val view = pcm.slice().order(ByteOrder.LITTLE_ENDIAN)
                                            val converted = ByteArray((view.remaining() / 4) * 2)
                                            val result = ByteBuffer.wrap(converted).order(ByteOrder.LITTLE_ENDIAN)
                                            while (view.remaining() >= 4) {
                                                result.putShort((view.float.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                            }
                                            random.write(converted)
                                        }
                                        AudioFormat.ENCODING_PCM_8BIT -> {
                                            val converted = ByteArray(pcm.remaining() * 2)
                                            val result = ByteBuffer.wrap(converted).order(ByteOrder.LITTLE_ENDIAN)
                                            while (pcm.hasRemaining()) {
                                                val unsigned = pcm.get().toInt() and 0xff
                                                result.putShort(((unsigned - 128) shl 8).toShort())
                                            }
                                            random.write(converted)
                                        }
                                        else -> {
                                            val bytes = ByteArray(pcm.remaining())
                                            pcm.get(bytes)
                                            random.write(bytes)
                                        }
                                    }
                                }
                                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                activeDecoder.releaseOutputBuffer(outputIndex, false)
                                if (eos) outputDone = true
                            }
                        }
                    }
                }
            } finally {
                try { decoder?.stop() } catch (_: Exception) { }
                try { decoder?.release() } catch (_: Exception) { }
                extractor.release()
                random.close()
            }
            require(outputFile.length() > 44L) { "Не удалось декодировать аудио. Попробуй другой файл." }
            val frames = (outputFile.length() - 44L) / (channels * 2L)
            RandomAccessFile(outputFile, "rw").use { writeWavHeader(it, sampleRate, channels, frames) }
            val peaks = buildWaveform(outputFile, channels, frames)
            AudioDocument(outputFile, displayName, sampleRate, channels, frames, peaks)
        }

    private fun queryName(context: Context, uri: Uri): String =
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio"
        } catch (_: Exception) { "Audio" }

    private fun buildWaveform(file: File, channels: Int, frames: Long): FloatArray {
        val bars = min(1100L, frames).toInt().coerceAtLeast(1)
        val result = FloatArray(bars)
        val framesPerBar = max(1L, ceil(frames.toDouble() / bars).toLong())
        val frameBytes = channels * 2
        val frameBuffer = ByteArray(frameBytes)
        RandomAccessFile(file, "r").use { input ->
            for (bar in result.indices) {
                val start = bar * framesPerBar
                val count = min(framesPerBar, frames - start).coerceAtLeast(0L)
                if (count == 0L) break
                input.seek(44L + start * frameBytes)
                val step = max(1L, count / 256L)
                var cursor = 0L
                var peak = 0f
                while (cursor < count) {
                    input.readFully(frameBuffer)
                    val view = ByteBuffer.wrap(frameBuffer).order(ByteOrder.LITTLE_ENDIAN)
                    repeat(channels) { peak = max(peak, abs(view.short.toFloat() / 32768f)) }
                    val skipped = min(step - 1L, count - cursor - 1L)
                    if (skipped > 0L) input.skipBytes((skipped * frameBytes).toInt())
                    cursor += skipped + 1L
                }
                result[bar] = peak
            }
        }
        return result
    }
}

object AudioExporter {
    suspend fun exportWav(
        document: AudioDocument,
        edit: AudioEditState,
        effects: AudioEffects,
        output: File,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        renderPcmWav(document, edit, effects, output, onProgress)
    }

    suspend fun exportM4a(
        document: AudioDocument,
        edit: AudioEditState,
        effects: AudioEffects,
        output: File,
        bitrate: Int,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val temporaryWav = File(output.parentFile ?: output.absoluteFile.parentFile, "sounduction_render.wav")
        try {
            renderPcmWav(document, edit, effects, temporaryWav, onProgress)
            encodeAac(temporaryWav, output, bitrate)
        } finally {
            temporaryWav.delete()
        }
    }

    private fun renderPcmWav(
        document: AudioDocument,
        edit: AudioEditState,
        effects: AudioEffects,
        output: File,
        onProgress: (Float) -> Unit
    ) {
        val start = edit.startFrame.coerceIn(0L, document.frameCount)
        val end = edit.endFrame.coerceIn(start, document.frameCount)
        require(end > start) { "Выделенный фрагмент пуст." }
        val cuts = edit.removed.map { it.clipped(start, end) }
            .filter { it.end > it.start }
            .sortedBy { it.start }
        val segments = mutableListOf<FrameRange>()
        var cursor = start
        cuts.forEach { cut ->
            if (cut.start > cursor) segments += FrameRange(cursor, cut.start)
            cursor = max(cursor, cut.end)
        }
        if (cursor < end) segments += FrameRange(cursor, end)
        require(segments.isNotEmpty()) { "Весь выбранный фрагмент удалён." }

        val sampleRate = document.sampleRate
        val channels = document.channels
        val frameBytes = channels * 2
        val processor = DspProcessor(sampleRate, channels, effects)
        val rate = effects.rate.toDouble()
        val totalSourceFrames = segments.sumOf { it.end - it.start }.coerceAtLeast(1L)
        var completedSourceFrames = 0L
        var writtenFrames = 0L
        output.parentFile?.mkdirs()
        RandomAccessFile(document.file, "r").use { source ->
            RandomAccessFile(output, "rw").use { target ->
                target.setLength(0)
                target.write(ByteArray(44))
                segments.forEach { segment ->
                    var sourcePosition = segment.start.toDouble()
                    while (sourcePosition < segment.end) {
                        val blockStart = floor(sourcePosition).toLong()
                        val frames = min(4096L, segment.end - blockStart).toInt().coerceAtLeast(1)
                        val raw = ByteArray(frames * frameBytes)
                        source.seek(44L + blockStart * frameBytes)
                        source.readFully(raw)
                        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                        val chunk = ByteArrayOutputStream(frames * frameBytes)
                        var localPosition = sourcePosition - blockStart
                        while (localPosition < frames && blockStart + localPosition < segment.end) {
                            val index = localPosition.toInt().coerceIn(0, frames - 1)
                            val next = (index + 1).coerceAtMost(frames - 1)
                            val fraction = (localPosition - index).toFloat()
                            val l0 = input.getShort(index * frameBytes).toFloat() / 32768f
                            val l1 = input.getShort(next * frameBytes).toFloat() / 32768f
                            val left = l0 + (l1 - l0) * fraction
                            val right = if (channels > 1) {
                                val r0 = input.getShort(index * frameBytes + 2).toFloat() / 32768f
                                val r1 = input.getShort(next * frameBytes + 2).toFloat() / 32768f
                                r0 + (r1 - r0) * fraction
                            } else left
                            processor.process(left, right, channels == 1)
                            chunk.writeShortLE((processor.output[0] * 32767f).toInt())
                            if (channels > 1) chunk.writeShortLE((processor.output[1] * 32767f).toInt())
                            writtenFrames++
                            localPosition += rate
                        }
                        target.write(chunk.toByteArray())
                        sourcePosition = blockStart + localPosition
                        completedSourceFrames += frames
                        onProgress((completedSourceFrames.toFloat() / totalSourceFrames).coerceIn(0f, 1f))
                    }
                }
                target.seek(0L)
                writeWavHeader(target, sampleRate, channels, writtenFrames)
            }
        }
        onProgress(1f)
    }

    private fun encodeAac(wav: File, output: File, bitrate: Int) {
        val (channels, sampleRate) = RandomAccessFile(wav, "r").use {
            it.seek(22L)
            val ch = readUnsignedShortLE(it)
            val rate = readIntLE(it)
            ch to rate
        }
        require(channels in 1..2) { "AAC экспорт поддерживает mono и stereo." }
        output.parentFile?.mkdirs()
        output.delete()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate.coerceIn(64000, 320000))
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        var trackIndex = -1
        var muxerStarted = false
        var inputDone = false
        var outputDone = false
        var frameCursor = 0L
        val frameBytes = channels * 2
        RandomAccessFile(wav, "r").use { source ->
            source.seek(44L)
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                while (!outputDone) {
                    if (!inputDone) {
                        val inputIndex = encoder.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val input = encoder.getInputBuffer(inputIndex)!!
                            input.clear()
                            val remaining = (source.length() - source.filePointer).coerceAtLeast(0L)
                            val alignedCapacity = input.remaining() - (input.remaining() % frameBytes)
                            val amount = min(remaining, alignedCapacity.toLong()).toInt()
                            if (amount <= 0) {
                                encoder.queueInputBuffer(
                                    inputIndex, 0, 0, frameCursor * 1_000_000L / sampleRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val bytes = ByteArray(amount - amount % frameBytes)
                                source.readFully(bytes)
                                input.put(bytes)
                                encoder.queueInputBuffer(
                                    inputIndex, 0, bytes.size,
                                    frameCursor * 1_000_000L / sampleRate, 0
                                )
                                frameCursor += bytes.size / frameBytes
                            }
                        }
                    }
                    val outputIndex = encoder.dequeueOutputBuffer(info, 10_000)
                    when {
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outputIndex >= 0 -> {
                            val buffer = encoder.getOutputBuffer(outputIndex)!!
                            if (info.size > 0 && muxerStarted) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, buffer, info)
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder.releaseOutputBuffer(outputIndex, false)
                            if (eos) outputDone = true
                        }
                    }
                }
            } finally {
                try { encoder.stop() } catch (_: Exception) { }
                encoder.release()
                if (muxerStarted) {
                    try { muxer.stop() } catch (_: Exception) { }
                }
                muxer.release()
            }
        }
    }
}

private class DspProcessor(
    sampleRate: Int,
    private val channels: Int,
    private val fx: AudioEffects
) {
    private val size = (sampleRate * 2).coerceAtLeast(2048)
    private val echoL = FloatArray(size)
    private val echoR = FloatArray(size)
    private val roomL = FloatArray(size)
    private val roomR = FloatArray(size)
    private val echoDelay = (sampleRate * (0.12f + fx.roomSize * 0.34f)).toInt().coerceIn(1, size - 1)
    private val roomDelay = (sampleRate * (0.025f + fx.roomSize * 0.16f)).toInt().coerceIn(1, size - 1)
    private val hpAlpha = expAlpha(sampleRate, 75f)
    private var previousInputL = 0f
    private var previousInputR = 0f
    private var previousOutputL = 0f
    private var previousOutputR = 0f
    private var index = 0
    val output = FloatArray(2)

    fun process(inputLeft: Float, inputRight: Float, mono: Boolean) {
        var l = inputLeft
        var r = inputRight
        if (fx.denoise) {
            val threshold = 0.0105f
            if (abs(l) < threshold) l *= 0.12f
            if (abs(r) < threshold) r *= 0.12f
        }
        if (fx.highPass) {
            val nextL = hpAlpha * (previousOutputL + l - previousInputL)
            val nextR = hpAlpha * (previousOutputR + r - previousInputR)
            previousInputL = l
            previousInputR = r
            previousOutputL = nextL
            previousOutputR = nextR
            l = nextL
            r = nextR
        }
        if (fx.compressor) {
            l = compress(l)
            r = compress(r)
        }
        val echoIndex = (index - echoDelay + size) % size
        val roomIndex = (index - roomDelay + size) % size
        val delayedEchoL = echoL[echoIndex]
        val delayedEchoR = echoR[echoIndex]
        val delayedRoomL = roomL[roomIndex]
        val delayedRoomR = roomR[roomIndex]
        val roomFeedback = 0.18f + fx.roomFill * 0.66f
        echoL[index] = l + delayedEchoL * 0.30f
        echoR[index] = r + delayedEchoR * 0.30f
        roomL[index] = l + delayedRoomL * roomFeedback + delayedRoomR * 0.08f
        roomR[index] = r + delayedRoomR * roomFeedback + delayedRoomL * 0.08f
        val depthWet = 0.45f + fx.sourceY * 0.55f
        l += delayedEchoL * fx.echo + delayedRoomL * fx.reverb * depthWet
        r += delayedEchoR * fx.echo + delayedRoomR * fx.reverb * depthWet
        if (!mono && channels > 1) {
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f * fx.stereoWidth
            l = mid + side
            r = mid - side
            val pan = fx.sourceX.coerceIn(-1f, 1f)
            val leftGain = cos((pan + 1f) * PI.toFloat() / 4f) * 1.4142f
            val rightGain = sin((pan + 1f) * PI.toFloat() / 4f) * 1.4142f
            l *= leftGain
            r *= rightGain
        }
        val gain = fx.volume.coerceIn(0f, 2f) * 10f.pow(fx.gainDb.coerceIn(-24f, 24f) / 20f)
        output[0] = (l * gain).coerceIn(-1f, 1f)
        output[1] = (if (channels == 1) output[0] else r * gain).coerceIn(-1f, 1f)
        index = (index + 1) % size
    }

    private fun compress(sample: Float): Float {
        val magnitude = abs(sample)
        if (magnitude <= 0.58f) return sample
        val compressed = 0.58f + (magnitude - 0.58f) / 3.2f
        return (if (sample < 0f) -1f else 1f) * compressed
    }

    private fun expAlpha(rate: Int, cutoff: Float): Float {
        val rc = 1f / (2f * PI.toFloat() * cutoff)
        val dt = 1f / rate.coerceAtLeast(1)
        return rc / (rc + dt)
    }
}

private fun ByteArrayOutputStream.writeShortLE(value: Int) {
    write(value and 0xff)
    write((value ushr 8) and 0xff)
}

private fun writeWavHeader(file: RandomAccessFile, sampleRate: Int, channels: Int, frames: Long) {
    val dataSize = (frames * channels * 2L).coerceAtMost(0xfffffff0L)
    file.seek(0L)
    file.writeBytes("RIFF")
    writeIntLE(file, (36L + dataSize).toInt())
    file.writeBytes("WAVE")
    file.writeBytes("fmt ")
    writeIntLE(file, 16)
    writeShortLE(file, 1)
    writeShortLE(file, channels)
    writeIntLE(file, sampleRate)
    writeIntLE(file, sampleRate * channels * 2)
    writeShortLE(file, channels * 2)
    writeShortLE(file, 16)
    file.writeBytes("data")
    writeIntLE(file, dataSize.toInt())
}

private fun writeIntLE(file: RandomAccessFile, value: Int) {
    file.write(value and 0xff)
    file.write((value ushr 8) and 0xff)
    file.write((value ushr 16) and 0xff)
    file.write((value ushr 24) and 0xff)
}

private fun writeShortLE(file: RandomAccessFile, value: Int) {
    file.write(value and 0xff)
    file.write((value ushr 8) and 0xff)
}

private fun readUnsignedShortLE(file: RandomAccessFile): Int {
    val low = file.read()
    val high = file.read()
    return (high shl 8) or low
}

private fun readIntLE(file: RandomAccessFile): Int {
    val b0 = file.read()
    val b1 = file.read()
    val b2 = file.read()
    val b3 = file.read()
    return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
}
