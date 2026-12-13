package cn.roomcast.mirror

import org.json.JSONObject

internal class LivePosition {
    private data class Reading(val seconds: Double, val timeMs: Long, val start: Double, val end: Double, val seekable: Boolean)
    @Volatile private var last: Reading? = null
    fun reportedLag(nowMs: Long): Double? = last?.takeIf { nowMs - it.timeMs in 0..12000 }?.seconds

    fun seekTarget(nowMs: Long, margin: Double): Double? {
        val reading = last ?: return null
        if (!reading.seekable || nowMs - reading.timeMs !in 0..6000 || reading.seconds <= margin + 2.0) return null
        return (reading.end - margin).coerceAtLeast(reading.start)
    }

    fun update(status: JSONObject, nowMs: Long) {
        val range = status.optJSONObject("liveSeekableRange")
        val start = range?.optDouble("start") ?: Double.NaN
        val end = range?.optDouble("end") ?: Double.NaN
        val current = status.optDouble("currentTime")
        if (!start.isFinite() || !end.isFinite() || !current.isFinite() ||
            start < 0 || current < 0 || end <= start || current > end || range?.optBoolean("isLiveDone") == true) {
            last = null
            return
        }
        last = Reading(end - current, nowMs, start, end,
            status.optString("playerState") == "PLAYING" && status.optInt("supportedMediaCommands") and 2 != 0)
    }
}
