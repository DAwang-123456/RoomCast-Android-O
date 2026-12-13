package cn.roomcast.mirror

import android.content.Context

enum class PlaybackMode(val label: String, val segmentMs: Int) {
    SHORT_DASH("短缓冲 DASH（0.5 秒）", 500),
    DASH("较低延迟 DASH（1 秒）", 1000),
    HLS("酒店兼容 HLS（2 秒）", 2000),
    QUICK_TS("旧版 TS（1 秒）", 1000),
    STABLE_TS("旧版 TS（2 秒）", 2000);

    val classic get() = this == QUICK_TS || this == STABLE_TS
    val dash get() = this == SHORT_DASH || this == DASH

    companion object {
        fun restore(saved: String?, quick: Boolean, classic: Boolean) =
            entries.firstOrNull { it.name == saved } ?: when {
                quick && classic -> QUICK_TS
                classic -> STABLE_TS
                quick -> DASH
                else -> HLS
            }
    }
}

data class Settings(val height: Int, val fps: Int, val mbps: Int, val auto: Boolean, val sound: Boolean, val mode: PlaybackMode) {
    val width get() = when (height) { 480 -> 848; 1080 -> 1920; else -> 1280 }
    val startBits get() = (if (!auto) mbps else when (height) { 480 -> 2; 1080 -> 6; else -> 3 } *
        (if (fps == 60) 2 else 1)) * 1_000_000
    fun save(context: Context) {
        context.getSharedPreferences("quality", 0).edit().putInt("height", height).putInt("fps", fps)
            .putInt("mbps", mbps).putBoolean("auto", auto).putBoolean("sound", sound)
            .putString("playbackMode", mode.name).apply()
    }
    companion object {
        fun read(context: Context): Settings = context.getSharedPreferences("quality", 0).run {
            Settings(getInt("height", 720), getInt("fps", 30), getInt("mbps", 3),
                getBoolean("auto", true), getBoolean("sound", true), PlaybackMode.restore(
                    getString("playbackMode", null), getBoolean("shortSegmentsV12", false), getBoolean("classicTransport", false)))
        }
    }
}

data class SampleClip(val name: String, val bytes: ByteArray)

object SessionInfo {
    @Volatile var clip: SampleClip? = null
    @Volatile var sampleAvailable = false
    @Volatile var showingSample = false
    @Volatile var ticket: Ticket? = null
    @Volatile var active = false
    @Volatile var status = ""
    @Volatile var details = ""
    @Volatile var canReload = false
}
