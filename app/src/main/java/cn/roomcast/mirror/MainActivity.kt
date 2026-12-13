package cn.roomcast.mirror

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.*
import android.os.*
import android.view.*
import android.widget.*
import java.net.Inet4Address
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var screen: LinearLayout
    private lateinit var devices: LinearLayout
    private lateinit var discovery: NsdBrowser<Device>
    private lateinit var state: TextView
    private lateinit var diagnostics: TextView
    private lateinit var action: Button
    private lateinit var catchUp: Button
    private lateinit var disconnect: Button
    private lateinit var sampleButton: Button
    private lateinit var clockButton: Button
    private lateinit var quality: Button
    private lateinit var search: Button
    private lateinit var manual: Button
    private var displayed: List<Device>? = null
    private var selected: Device? = null
    private var probing = false
    private var version = 0
    private var host: LocalMedia? = null
    private var control: CastControl? = null
    private var link: Link? = null
    private var pendingGrant = false
    private var pendingStartUntil = 0L
    private var hint = ""
    private var searchTime = 0L
    private var probeTime = 0L
    private var waitingForSample = false
    private var sampleRequestMs = 0L
    private var previousClipName: String? = null
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5).toInt()
    private fun text(label: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = label
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(5), 0, dp(5))
    }
    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { click() }
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun section(name: String) {
        screen.addView(text(name, 19f, true).apply { setPadding(0, dp(22), 0, dp(5)) })
    }
    private fun command(action: String) = startService(Intent(this, MirrorService::class.java).setAction(action))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        discovery = NsdBrowser(this, "_googlecast._tcp", { it.name }) { info ->
            @Suppress("DEPRECATION")
            val addr = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()
                else info.host as? Inet4Address
            addr?.takeIf(::isLocalEndpoint)?.let { Device(info.attributes["fn"]?.toString(Charsets.UTF_8) ?: info.serviceName, it, info.port) }
        }
        selected = SessionInfo.ticket?.device
        screen = column()
        val scroll = ScrollView(this).apply { addView(screen); isFillViewport = true }
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val system = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            screen.setPadding(system.left + dp(22), system.top + dp(16), system.right + dp(22), system.bottom + dp(24))
            insets
        }
        setContentView(scroll)
        screen.addView(text(getString(R.string.app_name), 32f, true))
        state = text("", 17f)
        state.setTextColor(if (dark) Color.rgb(131,220,199) else Color.rgb(0,96,81))
        screen.addView(state)
        action = button("开始镜像") { primary() }
        catchUp = button("追到直播点") { command(MirrorService.LIVE) }
        disconnect = button("断开设备") { clearSelection() }
        screen.addView(action)
        screen.addView(catchUp)
        screen.addView(disconnect)
        section("房间设备")
        search = button("重新搜索") {
            discovery.stop()
            discovery.start()
            searchTime = SystemClock.elapsedRealtime()
            displayed = null
        }
        screen.addView(search)
        devices = column()
        screen.addView(devices)
        manual = button("输入酒店提供的地址") { manualDialog() }
        screen.addView(manual)
        section("镜像设置")
        quality = button("") { settingsDialog() }
        screen.addView(quality)
        section("会话诊断")
        diagnostics = text("", 14f).apply { setTextIsSelectable(true) }
        screen.addView(diagnostics)
        clockButton = button("测量手机与电视的延迟") { showClock() }
        sampleButton = button("对比最近画面") {
            previousClipName = SessionInfo.clip?.name
            waitingForSample = true
            sampleRequestMs = SystemClock.elapsedRealtime()
            command(MirrorService.FREEZE)
        }
        screen.addView(clockButton)
        screen.addView(sampleButton)
        render()
    }

    override fun onStart() {
        super.onStart()
        discovery.start()
        searchTime = SystemClock.elapsedRealtime()
        ui.post(poll)
    }
    override fun onStop() {
        discovery.stop()
        ui.removeCallbacks(poll)
        if (probing) { cancelProbe(); hint = "测试已结束，请重新选择电视" }
        super.onStop()
    }

    private val poll = object : Runnable {
        override fun run() { render(); ui.postDelayed(this, 750) }
    }
    private fun TextView.showLabel(value: String) {
        if (text.toString() != value) text = value
    }
    private fun render() {
        val active = SessionInfo.active
        val preparing = SystemClock.elapsedRealtime() < pendingStartUntil && !active
        if (active) pendingStartUntil = 0
        val ticket = SessionInfo.ticket
        if (probing && host?.multipleReaders == true) {
            hint = "检测到多个地址读取测试片，已取消。请核对酒店配对后重试。"
            cancelProbe()
        }
        val fetched = host?.lastReader != null
        val busy = active || preparing || pendingGrant
        // Hide room names and LAN addresses before the system starts capturing frames.
        devices.visibility = if (busy) View.GONE else View.VISIBLE
        val list = if (busy) emptyList() else discovery.list
        val emptyLabel = discovery.error.ifEmpty {
            if (SystemClock.elapsedRealtime() - searchTime < 7000) "正在搜索酒店 Wi-Fi 上的电视…" else "还没发现设备，请核对房间配对或输入酒店提供的地址。"
        }
        if (displayed != list || devices.isEnabled == busy ||
            (list.isEmpty() && (devices.getChildAt(0) as? TextView)?.text != emptyLabel)) {
            devices.isEnabled = !busy
            devices.removeAllViews()
            if (list.isEmpty()) devices.addView(text(emptyLabel, 15f))
            list.forEach { d -> devices.addView(button("${d.name}　${d.address.hostAddress}") { probe(d) }.apply { isEnabled = !busy }) }
            displayed = list
        }
        state.showLabel(when {
            active || preparing -> SessionInfo.status
            pendingGrant -> "正在等待系统授权"
            probing && fetched -> "已收到测试分片请求。请确认本房间电视显示了彩条。"
            probing -> hint
            SessionInfo.status.isNotEmpty() -> SessionInfo.status
            hint.isNotEmpty() -> hint
            ticket != null -> "已核对电视 · ${ticket.device.name}"
            else -> "请连接酒店 Wi-Fi，选择已配对的电视"
        })
        action.showLabel(when {
            active -> "停止镜像"
            probing && fetched -> "已在本房间电视上看到彩条"
            probing -> "正在测试回连…"
            else -> "开始镜像"
        })
        action.isEnabled = !pendingGrant && !preparing && (active || (probing && fetched) || ticket != null)
        catchUp.isEnabled = SessionInfo.canReload
        catchUp.visibility = if (active) View.VISIBLE else View.GONE
        catchUp.showLabel(if (SessionInfo.showingSample) "返回直播" else "追到直播点")
        sampleButton.visibility = if (SessionInfo.sampleAvailable) View.VISIBLE else View.GONE
        clockButton.visibility = if (active && !SessionInfo.showingSample) View.VISIBLE else View.GONE
        sampleButton.isEnabled = !waitingForSample
        if (waitingForSample) {
            val clip = SessionInfo.clip
            if (active && clip != null && clip.name != previousClipName) {
                waitingForSample = false
                preview(clip)
            } else if (!active || SystemClock.elapsedRealtime() - sampleRequestMs > 5000) {
                waitingForSample = false
                Toast.makeText(this, "尚无可对比的完整分片", Toast.LENGTH_SHORT).show()
            }
        }
        disconnect.visibility = if (selected == null && !active) View.GONE else View.VISIBLE
        disconnect.isEnabled = !pendingGrant && !preparing
        search.isEnabled = !busy
        manual.isEnabled = !busy
        quality.isEnabled = !busy
        val cfg = Settings.read(this)
        quality.showLabel("${cfg.height}p · ${cfg.fps} FPS · ${if (cfg.auto) "自动码率" else "${cfg.mbps} Mbps"}\n${cfg.mode.label} · 内部音频${if (cfg.sound) "开" else "关"}")
        diagnostics.showLabel(when {
            probing -> "目标 ${selected?.address?.hostAddress}:${selected?.port}\n测试清单读取 ${host?.playlists?.get() ?: 0} 次 · 分片读取 ${host?.segments?.get() ?: 0} 次\n本阶段仅传输内置彩条与测试音。"
            SessionInfo.details.isNotEmpty() -> SessionInfo.details
            else -> "开始镜像前会测试电视能否回读手机。镜像时这里显示实测编码帧率、码率和分片请求。"
        })
        if (probing && SystemClock.elapsedRealtime() - probeTime > (if (fetched) 120000 else 30000)) {
            hint = if (fetched) "彩条确认超时，请重试" else "回连测试超时，请检查酒店网络和配对。"
            cancelProbe()
        }
    }

    private fun showClock() {
        val label = text("", 44f, true).apply { gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE }
        val panel = column().apply {
            addView(label)
            addView(text("等电视也显示秒表后，同时看两个数字。手机读数减去电视读数，就是这次画面的实际延迟。", 16f))
        }
        val origin = SystemClock.elapsedRealtime()
        val tick = object : Runnable {
            override fun run() {
                val tenths = (SystemClock.elapsedRealtime() - origin) / 100
                label.showLabel("${tenths / 10}.${tenths % 10} 秒")
                ui.postDelayed(this, 100)
            }
        }
        AlertDialog.Builder(this).setTitle("端到端画面延迟").setView(panel).setPositiveButton("关闭", null)
            .create().apply { setOnDismissListener { ui.removeCallbacks(tick) }; show() }
        tick.run()
    }

    private fun preview(clip: SampleClip) {
        thread(name = "RoomCast-Preview") {
            val frame = runCatching { clipThumbnail(clip.bytes) }.getOrNull()
            ui.post {
                if (isFinishing || isDestroyed || !SessionInfo.active || SessionInfo.clip !== clip) return@post
                val panel = column().apply {
                    if (frame != null) addView(ImageView(this@MainActivity).apply {
                        adjustViewBounds = true
                        setImageBitmap(frame)
                    })
                    addView(text(if (frame == null) "手机解码器未返回预览帧。仍可让电视尝试播放。"
                        else "这是手机从最近几个完整分片解出的画面。可让电视单独播放同一段无声样片。", 15f))
                }
                AlertDialog.Builder(this).setTitle("最近画面").setView(panel)
                    .setNegativeButton("关闭", null).setPositiveButton("电视播放样片") { _, _ ->
                        if (SessionInfo.active) startService(Intent(this, MirrorService::class.java)
                            .setAction(MirrorService.SAMPLE).putExtra("clipName", clip.name))
                    }.show()
            }
        }
    }

    private fun manualDialog() {
        val field = EditText(this).apply { hint = "192.168.1.20:8009"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("酒店提供的 Cast 地址").setMessage("仅连接已配对房间的内网 IPv4，可省略端口。")
            .setView(field).setNegativeButton("取消", null).setPositiveButton("测试连接") { _, _ ->
                runCatching { manualDevice(field.text.toString()) }.onSuccess { probe(it) }
                    .onFailure { Toast.makeText(this, "请输入有效的内网 IPv4 和端口", Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun cancelProbe() {
        version++
        probing = false
        control?.stopPlayback()
        control = null
        host?.close()
        host = null
        link = null
    }

    private fun clearSelection() {
        if (SessionInfo.active) command(MirrorService.STOP)
        cancelProbe()
        selected = null
        SessionInfo.ticket = null
        SessionInfo.status = ""
        SessionInfo.details = ""
        hint = ""
        render()
    }

    private fun probe(device: Device) {
        clearSelection()
        selected = device
        probing = true
        probeTime = SystemClock.elapsedRealtime()
        hint = "正在测试回连…"
        val gen = version
        val bars = resources.openRawResource(R.raw.colour_bars).use { it.readBytes() }
        val playlist = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n")
            repeat(5) {
                if (it > 0) append("#EXT-X-DISCONTINUITY\n")
                append("#EXTINF:2.000,\ncard$it.ts\n")
            }
            append("#EXT-X-ENDLIST\n")
        }.toByteArray()
        thread(name = "RoomCast-Probe") {
            try {
                val route = wifiLink(this, device.address)
                val server = LocalMedia(route.address, null) { name ->
                    when {
                        name == "live.m3u8" -> LocalMedia.Body(playlist, LocalMedia.HLS)
                        name.matches(Regex("card[0-4]\\.ts")) -> LocalMedia.Body(bars, "video/mp2t", 2_000_000)
                        else -> null
                    }
                }
                ui.post {
                    if (version != gen) { server.close(); return@post }
                    host = server
                    link = route
                    control = CastControl(device, route.network::bindSocket, null, server.url, true,
                        { msg -> ui.post { if (version == gen) hint = msg } },
                        { reason, _ -> ui.post { if (version == gen) { hint = reason; cancelProbe() } } }
                    ).also { it.start() }
                }
            } catch (e: Exception) {
                ui.post { if (version == gen) { hint = "测试失败：${e.message}"; cancelProbe() } }
            }
        }
        render()
    }

    private fun primary() {
        if (SessionInfo.active) { command(MirrorService.STOP); return }
        if (probing) {
            val reader = host?.confirmedReader() ?: return
            SessionInfo.ticket = Ticket(selected ?: return, link ?: return, control?.pin ?: return, reader)
            cancelProbe()
            hint = ""
            render()
            return
        }
        if (SessionInfo.ticket == null || pendingGrant) return
        val privacy = getSharedPreferences("privacy", MODE_PRIVATE)
        if (!privacy.getBoolean("local_http_v1", false)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.privacy_title)
                .setMessage(R.string.privacy_info)
                .setNegativeButton(R.string.privacy_cancel, null)
                .setPositiveButton(R.string.privacy_continue) { _, _ ->
                    privacy.edit().putBoolean("local_http_v1", true).apply()
                    requestCapture()
                }.show()
            return
        }
        requestCapture()
    }

    private fun requestCapture() {
        if (SessionInfo.ticket == null || pendingGrant || SessionInfo.active) return
        pendingGrant = true
        render()
        val permissions = mutableListOf<String>()
        if (Settings.read(this).sound) permissions.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) share() else requestPermissions(missing.toTypedArray(), 11)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 11) share()
    }

    private fun share() {
        if (Settings.read(this).sound && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingGrant = false
            SessionInfo.status = "内部音频需要录音权限。可在镜像设置中关闭音频，或在系统设置中授权。"
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        val request = if (Build.VERSION.SDK_INT >= 34)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        startActivityForResult(request, 12)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 12) return
        pendingGrant = false
        if (resultCode != RESULT_OK || data == null || SessionInfo.ticket == null) {
            SessionInfo.status = "未开始分享，请核对设备并授予屏幕录制权限"
            return
        }
        try {
            SessionInfo.status = "正在启动镜像服务"
            pendingStartUntil = SystemClock.elapsedRealtime() + 1800
            startForegroundService(Intent(this, MirrorService::class.java).setAction(MirrorService.START).putExtra("grant", data))
        } catch (e: Exception) { SessionInfo.status = "无法启动：${e.message}" }
    }

    private fun settingsDialog() {
        val cfg = Settings.read(this)
        val fields = column().apply { setPadding(dp(20), 0, dp(20), dp(12)) }
        fun pick(label: String, values: List<String>, index: Int): Spinner {
            fields.addView(text(label, 15f))
            return Spinner(this).also {
                it.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, values)
                it.setSelection(index)
                fields.addView(it)
            }
        }
        val heights = listOf(480, 720, 1080)
        val rates = listOf(24, 30, 60)
        val res = pick("画面分辨率", heights.map { "${it}p" }, heights.indexOf(cfg.height))
        val fps = pick("帧率（受硬件和电视限制）", rates.map { "$it FPS" }, rates.indexOf(cfg.fps))
        val modes = PlaybackMode.entries
        val mode = pick("播放模式", modes.map { it.label }, modes.indexOf(cfg.mode))
        val auto = CheckBox(this).apply { text = "根据缓冲情况自动调整码率"; isChecked = cfg.auto; fields.addView(this) }
        val bitrate = pick("手动视频码率", (1..16).map { "$it Mbps" }, cfg.mbps - 1)
        bitrate.isEnabled = !auto.isChecked
        auto.setOnCheckedChangeListener { _, checked -> bitrate.isEnabled = !checked }
        val sound = CheckBox(this).apply { text = "采集内部媒体声音"; isChecked = cfg.sound; fields.addView(this) }
        fields.addView(text("应用可禁止采集音频或画面。录音权限用于内部播放采集，麦克风始终关闭。", 14f))
        AlertDialog.Builder(this).setTitle("镜像设置").setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                Settings(heights[res.selectedItemPosition], rates[fps.selectedItemPosition], bitrate.selectedItemPosition + 1,
                    auto.isChecked, sound.isChecked, modes[mode.selectedItemPosition]).save(this)
                render()
            }.show()
    }
}
