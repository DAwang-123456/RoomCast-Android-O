package cn.roomcast.mirror

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Locale

/** ISO BMFF for AVC without B frames and AAC-LC stereo. */
internal class Mp4Media(private val width: Int, private val height: Int, val sps: ByteArray, val pps: ByteArray) {
    data class Sample(val data: ByteArray, val time: Long, val sync: Boolean)
    data class Run(val samples: List<Sample>, val durations: List<Int>) {
        val duration get() = durations.sum()
    }
    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun DataOutputStream.box(type: String, body: DataOutputStream.() -> Unit) {
        val payload = bytes(body)
        writeInt(payload.size + 8)
        writeBytes(type)
        write(payload)
    }
    private fun DataOutputStream.full(type: String, flags: Int = 0, body: DataOutputStream.() -> Unit) =
        box(type) { writeInt(flags); body() }
    private fun DataOutputStream.matrix() {
        for (v in intArrayOf(65536, 0, 0, 0, 65536, 0, 0, 0, 1 shl 30)) writeInt(v)
    }

    val codec = "avc1." + sps.slice(1..3).joinToString("") { "%02X".format(Locale.US, it) }

    fun videoSample(nals: List<ByteArray>, time: Long, sync: Boolean) = Sample(bytes {
        for (nal in nals) if ((nal[0].toInt() and 31) !in 7..9) { writeInt(nal.size); write(nal) }
    }, time, sync)

    private fun DataOutputStream.entry(audio: Boolean) {
        if (audio) box("mp4a") {
            write(ByteArray(6)); writeShort(1); writeLong(0); writeShort(2); writeShort(16)
            writeInt(0); writeInt(48000 shl 16)
            full("esds") {
                write(byteArrayOf(3, 25, 0, 2, 0, 4, 17, 0x40, 0x15, 0, 0, 0))
                writeInt(128000); writeInt(128000)
                write(byteArrayOf(5, 2, 0x11, 0x90.toByte(), 6, 1, 2))
            }
        } else box("avc1") {
            write(ByteArray(6)); writeShort(1); write(ByteArray(16)); writeShort(width); writeShort(height)
            writeInt(72 shl 16); writeInt(72 shl 16); writeInt(0); writeShort(1)
            write(ByteArray(32)); writeShort(24); writeShort(-1)
            box("avcC") {
                writeByte(1); write(sps, 1, 3); writeByte(255); writeByte(225)
                writeShort(sps.size); write(sps); writeByte(1); writeShort(pps.size); write(pps)
            }
        }
    }

    private fun DataOutputStream.tables(audio: Boolean, run: Run?, offset: Int) = box("stbl") {
        full("stsd") { writeInt(1); entry(audio) }
        full("stts") {
            val durations = run?.durations.orEmpty()
            writeInt(durations.size)
            for (d in durations) { writeInt(1); writeInt(d) }
        }
        full("stsc") {
            writeInt(if (run == null) 0 else 1)
            if (run != null) { writeInt(1); writeInt(run.samples.size); writeInt(1) }
        }
        full("stsz") {
            writeInt(0); writeInt(run?.samples?.size ?: 0)
            run?.samples?.forEach { writeInt(it.data.size) }
        }
        full("stco") { writeInt(if (run == null) 0 else 1); if (run != null) writeInt(offset) }
        if (run != null) full("stss") {
            val sync = run.samples.indices.filter { run.samples[it].sync }
            writeInt(sync.size); sync.forEach { writeInt(it + 1) }
        }
    }

    private fun header(audio: Boolean, run: Run?, chunkOffset: Int) = bytes {
        val scale = if (audio) 48000 else 1_000_000
        val duration = run?.duration ?: 0
        box("ftyp") { writeBytes("iso6"); writeInt(1); writeBytes("iso6isommp41") }
        box("moov") {
            full("mvhd") {
                writeLong(0); writeInt(scale); writeInt(duration); writeInt(65536); writeShort(256)
                write(ByteArray(10)); matrix(); write(ByteArray(24)); writeInt(2)
            }
            box("trak") {
                full("tkhd", 7) {
                    writeLong(0); writeInt(1); writeInt(0); writeInt(duration); writeLong(0)
                    writeInt(0); writeShort(if (audio) 256 else 0); writeShort(0); matrix()
                    writeInt(if (audio) 0 else width shl 16); writeInt(if (audio) 0 else height shl 16)
                }
                box("mdia") {
                    full("mdhd") { writeLong(0); writeInt(scale); writeInt(duration); writeShort(0x55c4); writeShort(0) }
                    full("hdlr") {
                        writeInt(0); writeBytes(if (audio) "soun" else "vide"); write(ByteArray(12)); writeByte(0)
                    }
                    box("minf") {
                        if (audio) full("smhd") { writeInt(0) } else full("vmhd", 1) { writeLong(0) }
                        box("dinf") { full("dref") { writeInt(1); full("url ", 1) {} } }
                        tables(audio, run, chunkOffset)
                    }
                }
            }
            if (run == null) box("mvex") {
                full("trex") { writeInt(1); writeInt(1); writeInt(0); writeInt(0); writeInt(0) }
            }
        }
    }

    val videoInit by lazy { header(false, null, 0) }
    val audioInit by lazy { header(true, null, 0) }

    fun fragment(number: Long, run: Run): ByteArray {
        fun moof(offset: Int) = bytes {
            box("moof") {
                full("mfhd") { writeInt((number + 1).toInt()) }
                box("traf") {
                    full("tfhd", 0x020000) { writeInt(1) }
                    full("tfdt", 0x01000000) { writeLong(run.samples.first().time) }
                    full("trun", 0x701) {
                        writeInt(run.samples.size); writeInt(offset)
                        run.samples.forEachIndexed { index, sample ->
                            writeInt(run.durations[index]); writeInt(sample.data.size)
                            writeInt(if (sample.sync) 0x02000000 else 0x01010000)
                        }
                    }
                }
            }
        }
        return withPayload(moof(moof(0).size + 8), run)
    }

    fun clip(run: Run) = withPayload(header(false, run, header(false, run, 0).size + 8), run)

    private fun withPayload(prefix: ByteArray, run: Run): ByteArray {
        val length = run.samples.sumOf { it.data.size }
        val out = ByteArrayOutputStream(prefix.size + length + 8)
        DataOutputStream(out).apply {
            write(prefix); writeInt(length + 8); writeBytes("mdat"); run.samples.forEach { write(it.data) }
        }
        return out.toByteArray()
    }
}
