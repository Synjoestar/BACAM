package id.surya.smartteleprompter.recording

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

internal class MediaProbe(private val file: File) {
    fun read(audio: Boolean): TrackEvidence {
        val source = MediaExtractor()
        try {
            source.setDataSource(file.path)
            val prefix = if (audio) "audio/" else "video/"
            val index = (0 until source.trackCount).single {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
            }
            source.selectTrack(index)
            val format = source.getTrackFormat(index)
            val duration = format.getLong(MediaFormat.KEY_DURATION)
            val first = source.sampleTime
            // AAC encoder priming can precede presentation time zero.
            require(source.sampleTrackIndex >= 0 && duration > 0)
            require(first >= 0 || (audio && first >= -100_000))
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return decode(source, codec, audio, duration, first)
            } finally {
                codec.release()
            }
        } finally {
            source.release()
        }
    }

    private fun decode(
        source: MediaExtractor, codec: MediaCodec, audio: Boolean, duration: Long, first: Long
    ): TrackEvidence {
        val info = MediaCodec.BufferInfo()
        val eos = MediaCodec.BUFFER_FLAG_END_OF_STREAM
        var ended = false
        var decoded = false
        var peak = 0
        var last = Long.MIN_VALUE
        var gap = false
        var idle = 0
        while (true) {
            check(++idle < 500)
            val input = if (ended) -1 else codec.dequeueInputBuffer(5_000)
            if (input >= 0) {
                val time = source.sampleTime
                if (source.sampleTrackIndex < 0) {
                    ended = true
                    codec.queueInputBuffer(input, 0, 0, 0, eos)
                } else {
                    require(time > last && source.sampleSize > 0)
                    if (last >= 0 && time - last > 100_000) gap = true
                    last = time
                    val buffer = codec.getInputBuffer(input)!!
                    val size = source.readSampleData(buffer, 0)
                    require(size > 0)
                    codec.queueInputBuffer(input, 0, size, time - minOf(first, 0L), 0)
                    source.advance()
                }
                idle = 0
            }
            val output = codec.dequeueOutputBuffer(info, if (input >= 0) 0L else 5_000L)
            if (output < 0) continue
            idle = 0
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val bytes = codec.getOutputBuffer(output)!!
                    require(bytes.remaining() >= info.size)
                    if (audio) {
                        val format = codec.getOutputFormat(output)
                        require(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                        require(info.size % 2 == 0)
                        val pcm = bytes.order(ByteOrder.nativeOrder()).asShortBuffer()
                        while (pcm.hasRemaining()) peak = max(peak, abs(pcm.get().toInt()))
                    }
                    decoded = true
                }
            } finally {
                codec.releaseOutputBuffer(output, false)
            }
            if (info.flags and eos != 0) break
        }
        check(ended && decoded)
        return TrackEvidence(duration, max(0L, first), last, peak, gap)
    }
}
