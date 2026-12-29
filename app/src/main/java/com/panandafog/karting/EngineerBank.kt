package com.panandafog.karting

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.ByteOrder

// Decode just the requested clips. A full voice is up to seven minutes of AAC.
// One decoder handles an utterance, with a short pre-roll before each clip.
internal class EngineerBank(
    private val regions: Map<String, Region>,
    private val read: suspend (List<Region>) -> List<ShortArray>
) {
    internal data class Region(val start: Int, val length: Int)
    internal data class Fragment(val key: String, val pause: Int)

    suspend fun assemble(text: String): ShortArray? {
        val parts = fragments(text, regions.keys) ?: return null
        val count = parts.sumOf { it.pause + regions.getValue(it.key).length }
        // A detailed lap with four gaps in thousandths can exceed 30 seconds.
        // Bound the assembled mono buffer to one minute (2.88 MB) before decoding.
        if (count !in 1..60 * SAMPLE_RATE) return null
        val clips = parts.map { regions.getValue(it.key) }.distinct()
        val decoded = clips.zip(read(clips)).toMap()
        val result = ShortArray(count)
        var cursor = 0
        for ((key, pause) in parts) {
            val clip = regions.getValue(key)
            cursor += pause
            val sound = decoded.getValue(clip)
            check(sound.size == clip.length)
            sound.copyInto(result, cursor)
            cursor += clip.length
        }
        return result
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        private const val AAC_FRAME = 1_024

        suspend fun load(context: Context, id: String): EngineerBank = withContext(Dispatchers.IO) {
            require(id in setOf("GigaEdge-ru-1", "GigaEdge-ru-2", "Kokoro-en-1", "Kokoro-en-2"))
            val assets = context.assets
            val index = parseIndex(assets.open("engineer/$id.json").bufferedReader().use { it.readText() })
            EngineerBank(index) { clips ->
                withContext(Dispatchers.IO) { readClips(assets, id, clips) }
            }
        }

        // The delay/padding constants are inlined string keys for the codec, including
        // on Android 9 and 10 where the SDK did not yet expose their names.
        @Suppress("InlinedApi")
        private suspend fun readClips(
            assets: android.content.res.AssetManager, id: String, clips: List<Region>
        ): List<ShortArray> {
            val extractor = MediaExtractor()
            try {
                assets.openFd("engineer/$id.m4a").use {
                    extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                extractor.selectTrack(0)
                val format = extractor.getTrackFormat(0)
                check(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC)
                checkFormat(format)
                // All four bundled AAC tracks begin with a 19-byte priming packet
                // and 4-byte silence. Android versions differ in applying the MP4 edit list.
                // Use the time of the first frame after priming as the index origin.
                if (extractor.sampleSize == 19L) check(extractor.advance())
                check(extractor.sampleSize == 4L)
                val origin = extractor.sampleTime
                format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
                format.setInteger(MediaFormat.KEY_ENCODER_PADDING, 0)
                val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                try {
                    decoder.configure(format, null, null, 0)
                    decoder.start()
                    return decode(extractor, decoder, origin, clips)
                } finally {
                    decoder.release()
                }
            } finally {
                extractor.release()
            }
        }

        internal fun parseIndex(json: String): Map<String, Region> {
            val data = JSONObject(json)
            val regions = data.keys().asSequence().associateWith { key ->
                val entry = data.getJSONArray(key)
                require(key.isNotBlank() && entry.length() == 2)
                val start = entry.getLong(0)
                val count = entry.getLong(1)
                require(start in 0L..480L * SAMPLE_RATE && count in 1L..5L * SAMPLE_RATE)
                Region(start.toInt(), count.toInt())
            }
            require(regions.isNotEmpty())
            var cursor = 0
            for ((start, count) in regions.values.sortedBy { it.start }) {
                require(start >= cursor)
                cursor = start + count
            }
            return regions
        }

        private fun checkFormat(format: MediaFormat) {
            check(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == SAMPLE_RATE &&
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1)
            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                check(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
            }
        }

        private suspend fun decode(
            source: MediaExtractor, codec: MediaCodec, origin: Long, clips: List<Region>
        ): List<ShortArray> {
            // Include two leading frames for AAC overlap and room for seek rounding.
            val pcm = ShortArray(clips.sumOf { it.length + 6 * AAC_FRAME })
            val offsets = mutableListOf<Int>()
            var framesLeft = 0
            var queued = 0
            val info = MediaCodec.BufferInfo()
            var queuedEnd = false
            var written = 0
            var lastOutput = SystemClock.elapsedRealtime()
            while (true) {
                currentCoroutineContext().ensureActive()
                check(SystemClock.elapsedRealtime() - lastOutput < 5_000)
                val input = if (queuedEnd) -1 else codec.dequeueInputBuffer(0)
                if (input >= 0) {
                    if (framesLeft == 0 && offsets.size < clips.size) {
                        val clip = clips[offsets.size]
                        val frame = (clip.start / AAC_FRAME - 2).coerceAtLeast(0)
                        source.seekTo(origin + frame * AAC_FRAME * 1_000_000L / SAMPLE_RATE, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        val startFrame = ((source.sampleTime - origin) * SAMPLE_RATE + 500_000L) / 1_000_000L
                        val skip = clip.start - startFrame.toInt()
                        check(skip in 0..4 * AAC_FRAME)
                        offsets += queued + skip
                        framesLeft = (skip + clip.length + AAC_FRAME - 1) / AAC_FRAME
                    }
                    val timestamp = queued * 1_000_000L / SAMPLE_RATE
                    if (framesLeft == 0) {
                        codec.queueInputBuffer(input, 0, 0, timestamp, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        queuedEnd = true
                    } else {
                        val buffer = checkNotNull(codec.getInputBuffer(input))
                        val size = source.readSampleData(buffer, 0)
                        check(size > 0)
                        codec.queueInputBuffer(input, 0, size, timestamp, 0)
                        framesLeft--
                        queued += AAC_FRAME
                        if (framesLeft > 0) check(source.advance())
                    }
                }
                val output = codec.dequeueOutputBuffer(info, if (input >= 0) 0L else 10_000L)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) checkFormat(codec.outputFormat)
                if (output < 0) continue
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = checkNotNull(codec.getOutputBuffer(output))
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val count = info.size / 2
                        check(info.size % 2 == 0 && written + count <= pcm.size)
                        buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm, written, count)
                        written += count
                        lastOutput = SystemClock.elapsedRealtime()
                    }
                } finally {
                    codec.releaseOutputBuffer(output, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            check(written == queued && offsets.size == clips.size)
            return clips.mapIndexed { i, clip -> pcm.copyOfRange(offsets[i], offsets[i] + clip.length) }
        }

        // Same longest-phrase preference and pauses as EngineerClipAssembly on iOS.
        internal fun fragments(text: String, available: Set<String>): List<Fragment>? {
            if (text.isBlank() || text.length > 2_048) return null
            val parts = mutableListOf<Fragment>()
            val longest = available.maxOfOrNull { key -> key.count { it == ' ' } + 1 } ?: return null
            // iOS truncates the floating-point duration to an integral frame count.
            var pause = 0
            for (sentence in text.split('.')) {
                for (clause in sentence.split(',')) {
                    val words = clause.split(' ').filter(String::isNotBlank)
                    var start = 0
                    while (start < words.size) {
                        var end = minOf(words.size, start + longest)
                        while (end > start) {
                            val phrase = words.subList(start, end).joinToString(" ")
                            val key = if (phrase in available) phrase else phrase.lowercase()
                            if (key in available) {
                                parts += Fragment(key, pause)
                                pause = (0.018 * SAMPLE_RATE).toInt()
                                break
                            }
                            end--
                        }
                        if (end == start) {
                            for (digit in words[start]) {
                                if (!digit.isDigit() || digit.toString() !in available) return null
                                parts += Fragment(digit.toString(), pause)
                                pause = (0.045 * SAMPLE_RATE).toInt()
                            }
                            end++
                        }
                        start = end
                    }
                    pause = (0.042 * SAMPLE_RATE).toInt()
                }
                pause = (0.138 * SAMPLE_RATE).toInt()
            }
            return parts.ifEmpty { null }
        }
    }
}
