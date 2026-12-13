// SPDX-License-Identifier: Apache-2.0
// Upstream copyright 2026 Dmitry Dagunts.
// Adapted and modified for RoomCast (2026), Apache-2.0.
// https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/media/VideoEncoder.kt
package cn.roomcast.mirror

object AvcUnits {
    fun unpack(data: ByteArray): List<ByteArray> {
        val sized = lengthPrefixed(data)
        if (sized.isNotEmpty()) return sized
        val out = ArrayList<ByteArray>()
        val positions = ArrayList<Int>()
        var i = 0
        while (i < data.size - 3) {
            val sc3 = data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 1.toByte()
            val sc4 = data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 0.toByte() && i + 3 < data.size && data[i + 3] == 1.toByte()
            if (sc4) { positions.add(i); i += 4; continue }
            if (sc3) { positions.add(i); i += 3; continue }
            i++
        }
        if (positions.firstOrNull() != 0) return emptyList()
        for (j in positions.indices) {
            val startSc = positions[j]
            val scLen = if (startSc + 3 < data.size && data[startSc + 2] == 0.toByte()) 4 else 3
            val begin = startSc + scLen
            val end = if (j + 1 < positions.size) positions[j + 1] else data.size
            if (end > begin) out.add(data.copyOfRange(begin, end))
        }
        return out
    }
    private fun lengthPrefixed(data: ByteArray): List<ByteArray> {
        val nals = mutableListOf<ByteArray>()
        val input = java.nio.ByteBuffer.wrap(data)
        while (input.remaining() >= 4) {
            val size = input.int
            if (size !in 1..input.remaining()) return emptyList()
            val header = data[input.position()].toInt()
            if (header < 0 || header and 31 !in 1..23) return emptyList()
            nals.add(ByteArray(size).also { input.get(it) })
        }
        return if (input.hasRemaining()) emptyList() else nals
    }

    fun parameters(data: ByteArray): List<ByteArray> {
        if (data.size >= 7 && data[0].toInt() == 1) {
            val input = java.nio.ByteBuffer.wrap(data)
            input.position(5)
            val sets = mutableListOf<ByteArray>()
            for (type in 7..8) {
                if (!input.hasRemaining()) return emptyList()
                val count = input.get().toInt() and (if (type == 7) 31 else 255)
                repeat(count) {
                    if (input.remaining() < 2) return emptyList()
                    val length = input.short.toInt() and 65535
                    if (length !in 1..input.remaining() || data[input.position()].toInt() and 31 != type) return emptyList()
                    sets.add(ByteArray(length).also { input.get(it) })
                }
            }
            return sets
        }
        return unpack(data).ifEmpty {
            if (data.isNotEmpty() && data[0].toInt() and 31 in 7..8) listOf(data) else emptyList()
        }
    }
}
