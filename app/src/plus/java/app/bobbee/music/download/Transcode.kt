package app.bobbee.music.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Converting a downloaded stream (AAC or Opus) to MP3 or FLAC: Android's own decoder gives 16-bit PCM, which goes to
 * LAME (jump3r, a pure-Java port of it) or to Android's FLAC encoder. [isActive] is checked between chunks, so a
 * cancelled download stops converting.
 */
object Transcode {
    /** Decodes the audio in [src] to 16-bit PCM: [start] gets the rate and channels, then [pcm] gets the samples. */
    private fun decode(src: File, isActive: () -> Boolean, progress: (Float) -> Unit, start: (Int, Int) -> Unit, pcm: (ShortArray, Int) -> Unit) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IOException("The download has no audio in it")
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var started = false
            var shorts = ShortArray(0)
            while (true) {
                if (!isActive()) throw java.util.concurrent.CancellationException()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) != android.media.AudioFormat.ENCODING_PCM_16BIT) {
                        throw IOException("The decoder doesn't give 16-bit sound")
                    }
                    start(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    started = true
                } else if (o >= 0) {
                    if (info.size > 0) {
                        check(started) { "Sound before its format" }
                        val buf = c.getOutputBuffer(o)!!
                        buf.position(info.offset).limit(info.offset + info.size)
                        val n = info.size / 2
                        if (shorts.size < n) shorts = ShortArray(n)
                        buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts, 0, n)
                        pcm(shorts, n)
                        if (durationUs > 0) progress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }

    /** [src]'s audio as a constant-bitrate MP3 at [kbps] (LAME's high quality setting). */
    fun toMp3(src: File, dst: File, kbps: Int, isActive: () -> Boolean, progress: (Float) -> Unit) {
        var lame: Mp3Encoder? = null
        BufferedOutputStream(FileOutputStream(dst)).use { out ->
            decode(src, isActive, progress, start = { rate, channels -> lame = Mp3Encoder(rate, channels, kbps) }) { pcm, n ->
                out.write(lame!!.encode(pcm, n))
            }
            out.write((lame ?: throw IOException("No sound decoded")).finish())
        }
    }

    /**
     * [src]'s audio as FLAC, from Android's own FLAC encoder. Its stream header is completed afterwards with the length
     * and the checksum of the sound, which the encoder can't know as it goes.
     */
    fun toFlac(src: File, dst: File, isActive: () -> Boolean, progress: (Float) -> Unit) {
        var enc: MediaCodec? = null
        var channels = 2
        var rate = 44100
        var frames = 0L
        val md5 = MessageDigest.getInstance("MD5")
        val info = MediaCodec.BufferInfo()
        var header: ByteArray? = null
        val raf = RandomAccessFile(dst, "rw").apply { setLength(0) }
        try {
            fun drain(endOfStream: Boolean) {
                val c = enc ?: return
                // At the end, wait for the encoder's last frames, but not for ever.
                val until = System.nanoTime() + 10_000_000_000L
                while (true) {
                    val o = c.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) return
                        if (System.nanoTime() > until) throw IOException("The FLAC encoder didn't finish")
                        continue
                    }
                    if (o < 0) continue
                    val buf = c.getOutputBuffer(o)!!
                    buf.position(info.offset).limit(info.offset + info.size)
                    val bytes = ByteArray(info.size).also { buf.get(it) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        if (header == null) {
                            header = flacHeader(bytes)
                            raf.write(header!!)
                        }
                    } else if (bytes.isNotEmpty()) {
                        if (header == null) throw IOException("The FLAC encoder gave no stream header")
                        raf.write(bytes)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
            fun feed(pcm: ShortArray, n: Int, end: Boolean) {
                val c = enc!!
                var done = 0
                while (done < n || end) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i < 0) { drain(false); continue }
                    val inBuf = c.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                    val take = minOf(n - done, inBuf.remaining() / 2 / channels * channels)
                    inBuf.asShortBuffer().put(pcm, done, take)
                    val timeUs = frames * 1_000_000L / rate
                    frames += take / channels
                    done += take
                    val last = end && done >= n
                    c.queueInputBuffer(i, 0, take * 2, timeUs, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    drain(false)
                    if (last) break
                }
            }
            decode(src, isActive, progress, start = { r, ch ->
                rate = r
                channels = ch
                val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, r, ch).apply {
                    setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                    setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                }
                enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC).apply {
                    configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            }) { pcm, n ->
                // The checksum FLAC keeps is of the samples as little-endian 16-bit, channels interleaved.
                val bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(pcm, 0, n)
                md5.update(bytes.array())
                feed(pcm, n, end = false)
            }
            feed(ShortArray(0), 0, end = true)
            drain(true)
            // Fill in what the stream header couldn't say yet: how many samples, and their checksum.
            val h = header ?: throw IOException("The FLAC encoder gave no stream header")
            val info34 = 8 // after "fLaC" and the block header
            raf.seek(info34 + 13L)
            val packed = raf.readUnsignedByte()
            raf.seek(info34 + 13L)
            raf.write((packed and 0xF0) or ((frames ushr 32).toInt() and 0x0F))
            raf.writeInt((frames and 0xFFFFFFFFL).toInt())
            raf.write(md5.digest())
            check(h.size >= 42)
        } finally {
            raf.close()
            runCatching { enc?.stop() }
            runCatching { enc?.release() }
        }
    }

    /** "fLaC" and the STREAMINFO block (marked as the last one), from what the encoder gives as its codec config. */
    internal fun flacHeader(config: ByteArray): ByteArray {
        val marker = "fLaC".toByteArray()
        val body = if (config.size >= 4 && config.copyOfRange(0, 4).contentEquals(marker)) config.copyOfRange(4, config.size) else config
        // body: one or more metadata blocks; keep STREAMINFO (type 0, 34 bytes) and mark it last.
        if (body.size < 38 || (body[0].toInt() and 0x7F) != 0) throw IOException("Unexpected FLAC header from the encoder")
        val streamInfo = body.copyOfRange(0, 38)
        streamInfo[0] = 0x80.toByte()
        return marker + streamInfo
    }
}

/**
 * LAME through jump3r's core classes. Its ready-made LameEncoder can't be used on Android: it's built on
 * javax.sound, which Android doesn't have. This sets the parts up the way LameEncoder does, and feeds it 16-bit PCM.
 */
class Mp3Encoder(rate: Int, private val channels: Int, kbps: Int) {
    private val lame = Lame()
    private val flags: LameGlobalFlags
    private var left = IntArray(0)
    private var right = IntArray(0)
    private var out = ByteArray(0)

    init {
        val gaud = GetAudio()
        val ga = GainAnalysis()
        val bs = BitStream()
        val presets = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()
        lame.setModules(ga, bs, presets, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        presets.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, presets)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)
        flags = lame.lame_init()
        flags.num_channels = channels
        flags.in_samplerate = rate
        flags.out_samplerate = rate
        flags.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        flags.VBR = VbrMode.vbr_off
        flags.brate = kbps
        flags.quality = 2
        id3.id3tag_init(flags)
        flags.write_id3tag_automatic = false
        flags.findReplayGain = false
        // No Xing/Info frame: it would have to be written back at the start afterwards; a constant-bitrate file doesn't
        // need it to know its length.
        flags.bWriteVbrTag = false
        if (lame.lame_init_params(flags) < 0) throw IOException("LAME couldn't start at $kbps kbps for $rate Hz")
    }

    /** Encodes [n] interleaved samples of [pcm]. */
    fun encode(pcm: ShortArray, n: Int): ByteArray {
        val frames = n / channels
        if (left.size < frames) { left = IntArray(frames); right = IntArray(frames) }
        for (i in 0 until frames) {
            left[i] = pcm[i * channels].toInt() shl 16
            right[i] = if (channels > 1) pcm[i * channels + 1].toInt() shl 16 else left[i]
        }
        val need = (1.25 * frames + 7200).toInt()
        if (out.size < need) out = ByteArray(need)
        val written = lame.lame_encode_buffer_int(flags, left, right, frames, out, 0, out.size)
        if (written < 0) throw IOException("LAME failed ($written)")
        return out.copyOf(written)
    }

    fun finish(): ByteArray {
        val buf = ByteArray(7200)
        val n = lame.lame_encode_flush(flags, buf, 0, buf.size)
        lame.lame_close(flags)
        return buf.copyOf(maxOf(n, 0))
    }
}
