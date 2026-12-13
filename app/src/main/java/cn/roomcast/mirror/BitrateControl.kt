package cn.roomcast.mirror

/** Adapt only on measured transfer pressure. A receiver can buffer while the link is fast. */
class BitrateControl(private val ceiling: Int) {
    private var slowTransfers = 0
    private var lastChange = 0L
    fun sample(now: Long, current: Int, ratio: Double, player: String): Int {
        slowTransfers = if (ratio > 0.75) slowTransfers + 1 else 0
        if (now - lastChange < 6000) return current
        val target = when {
            slowTransfers >= 2 || (player == "BUFFERING" && ratio > 0.5) -> maxOf(600000, current * 3 / 4)
            player == "PLAYING" && ratio < 0.3 && now - lastChange >= 20000 -> minOf(ceiling, current + 250000)
            else -> current
        }
        if (target != current) lastChange = now
        return target
    }
}
