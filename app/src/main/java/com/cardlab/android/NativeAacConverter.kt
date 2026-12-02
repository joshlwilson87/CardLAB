package com.cardlab.android

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Converts supported mono/stereo inputs to AAC-LC in an MPEG-4 container.
 * No resampling or downmixing; unsupported PCM layouts fail explicitly.
 */
class NativeAacConverter(private val bitrate: Int = 96000) : AudioConverter {
    init { require(bitrate in 32000..256000) }

    override suspend fun convert(input: File, destination: File, format: AudioFormatInfo) {
        withContext(Dispatchers.IO) {
            require(input.canonicalFile != destination.canonicalFile)
            check(destination.createNewFile())
            var success = false
            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxStarted = false
            try {
                extractor.setDataSource(input.absolutePath)
                val index = (0 until extractor.trackCount).first {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
                extractor.selectTrack(index)
                val source = extractor.getTrackFormat(index)
                val rate = source.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = source.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                require(channels in 1..2 && rate > 0)
                val dec = MediaCodec.createDecoderByType(requireNotNull(source.getString(MediaFormat.KEY_MIME)))
                decoder = dec
                dec.configure(source, null, null, 0)
                dec.start()
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                encoder = enc
                val target = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
                target.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                target.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                enc.configure(target, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                enc.start()
                val mux = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux
                val decoded = MediaCodec.BufferInfo()
                val encoded = MediaCodec.BufferInfo()
                var sourceEnded = false
                var encoderEnded = false
                var outputEnded = false
                var pending = -1
                var pcm: java.nio.ByteBuffer? = null
                var frames = 0L
                var muxTrack = -1
                var lastActivity = android.os.SystemClock.elapsedRealtime()
                while (!outputEnded) {
                    coroutineContext.ensureActive()
                    var active = false
                    if (!sourceEnded) {
                        val slot = dec.dequeueInputBuffer(0)
                        if (slot >= 0) {
                            val buffer = requireNotNull(dec.getInputBuffer(slot))
                            buffer.clear()
                            val count = extractor.readSampleData(buffer, 0)
                            if (count < 0) {
                                dec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sourceEnded = true
                            } else {
                                dec.queueInputBuffer(slot, 0, count, extractor.sampleTime.coerceAtLeast(0), 0)
                                extractor.advance()
                            }
                            active = true
                        }
                    }
                    if (!encoderEnded && pending < 0) {
                        val slot = dec.dequeueOutputBuffer(decoded, 0)
                        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val actual = dec.outputFormat
                            check(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate)
                            check(actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels)
                            check(!actual.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                                actual.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                            active = true
                        } else if (slot >= 0) {
                            pending = slot
                            pcm = requireNotNull(dec.getOutputBuffer(slot)).apply {
                                position(decoded.offset)
                                limit(decoded.offset + decoded.size)
                            }
                            check(decoded.size % (channels * 2) == 0)
                            active = true
                        }
                    }
                    if (pending >= 0) {
                        val slot = enc.dequeueInputBuffer(0)
                        if (slot >= 0) {
                            val buffer = requireNotNull(enc.getInputBuffer(slot))
                            buffer.clear()
                            val data = requireNotNull(pcm)
                            val frameBytes = channels * 2
                            val count = minOf(data.remaining(), buffer.remaining() / frameBytes * frameBytes)
                            check(count > 0 || !data.hasRemaining())
                            val oldLimit = data.limit()
                            data.limit(data.position() + count)
                            buffer.put(data)
                            data.limit(oldLimit)
                            val finished = !data.hasRemaining()
                            val eos = finished && decoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            enc.queueInputBuffer(slot, 0, count, frames * 1000000L / rate,
                                if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            frames += count / frameBytes
                            if (finished) {
                                dec.releaseOutputBuffer(pending, false)
                                pending = -1
                                pcm = null
                            }
                            if (eos) encoderEnded = true
                            active = true
                        }
                    }
                    val slot = enc.dequeueOutputBuffer(encoded, 1000)
                    if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxStarted)
                        muxTrack = mux.addTrack(enc.outputFormat)
                        mux.start()
                        muxStarted = true
                        active = true
                    } else if (slot >= 0) {
                        if (encoded.size > 0 && encoded.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(muxStarted)
                            val buffer = requireNotNull(enc.getOutputBuffer(slot))
                            buffer.position(encoded.offset)
                            buffer.limit(encoded.offset + encoded.size)
                            mux.writeSampleData(muxTrack, buffer, encoded)
                        }
                        outputEnded = encoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        enc.releaseOutputBuffer(slot, false)
                        active = true
                    }
                    if (active) lastActivity = android.os.SystemClock.elapsedRealtime()
                    check(android.os.SystemClock.elapsedRealtime() - lastActivity < 30000) { "Audio codec stalled." }
                }
                check(frames > 0 && muxStarted)
                mux.stop()
                muxStarted = false
                success = true
            } finally {
                if (muxStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { encoder?.release() }
                runCatching { decoder?.release() }
                runCatching { extractor.release() }
                if (!success) destination.delete()
            }
        }
    }
}
