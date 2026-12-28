package com.acoustix
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.*

class MainActivity : Activity() {
    private var secret: ByteArray? = null
    private var wifi: WifiLink? = null
    private var server: java.net.ServerSocket? = null
    private lateinit var distance: EditText
    private lateinit var room: EditText
    private var total = 0
    private var ok = 0
    private var bad = 0
    private var tx = 0
    private var rttSum = 0L
    private var began = 0L

    private fun say(s: String) = runOnUiThread { output.append("$s\n") }
    private fun record(row: String) = openFileOutput("tests.csv", MODE_APPEND).use { it.write("${System.currentTimeMillis()},${distance.text},${room.text.toString().replace(',', ' ')},$row\n".toByteArray()) }

    private fun tally(line: String) {
        if (total == 0) return
        val m = Regex("rtt=(\\d+)ms retries=(\\d+)").find(line)
        if (line.startsWith("Delivered") && m != null) { ok++; rttSum += m.groupValues[1].toLong(); tx += m.groupValues[2].toInt() + 1 }
        else if (line.startsWith("FAILED")) { bad++; tx += 3 }
        else return
        if (ok + bad < total) return
        val secs = (android.os.SystemClock.elapsedRealtime() - began) / 1000.0
        val result = "acoustic,sent=$total,ok=$ok,transmissions=$tx,retries=${tx - total},loss%=${100 - 100 * ok / tx},rttMs=${if (ok > 0) rttSum / ok else -1},Bps=${"%.2f".format(ok * 32 / secs)}"
        total = 0; record(result); say(result)
    }

    private fun rangeTest(protocol: Int) {
        if (link.secret() == null) return say("Pair and confirm first")
        total = 20; ok = 0; bad = 0; tx = 0; rttSum = 0
        began = android.os.SystemClock.elapsedRealtime()
        record("start,protocol=$protocol")
        repeat(20) { link.send("x".repeat(32), protocol) }
    }

    private fun allowed(): Boolean {
        val p = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(p), 2); return false
    }

    private fun progress(): (Long, Long) -> Unit {
        var last = -1L
        return { done, size -> val pc = done * 10 / maxOf(size, 1); if (pc != last) { last = pc; runOnUiThread { bar.progress = (pc * 10).toInt() } } }
    }

    private fun transfer(job: () -> String) { busy = true; bar.progress = 0; kotlin.concurrent.thread {
        val start = System.nanoTime()
        val result = try { job() } catch (e: Exception) { "failed: ${e.message}" }
        runOnUiThread { busy = false; record("file,$result,seconds=${(System.nanoTime() - start) / 1e9}"); say(result); wifi?.close() }
    } }

    private fun receiveFile() {
        val key = secret ?: return say("Pair and confirm first")
        if (!allowed()) return
        link.stop(); server?.close(); status.text = "File mode (sound off)"
        wifi = WifiLink(this, key, ::say).also { w -> w.host {
            say("Waiting for sender")
            transfer {
                java.net.ServerSocket(WifiLink.PORT).use { ss ->
                    server = ss; ss.soTimeout = 120000
                    ss.accept().use { s ->
                        s.soTimeout = 20000
                        val (file, name) = FileTransfer(key, s).receive(filesDir, progress())
                        val saved = java.io.File(filesDir, "received.bin")
                        check(file.renameTo(saved)) { "Save failed" }
                        getPreferences(MODE_PRIVATE).edit().putString("name", name).apply()
                        "received ok bytes=${saved.length()} (tap Export)"
                    }
                }
            }
        } }
    }

    private fun pickFile() {
        if (secret == null) return say("Pair and confirm first")
        if (!allowed()) return
        startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), 3)
    }

    private fun export() {
        val name = getPreferences(MODE_PRIVATE).getString("name", null) ?: return say("Nothing received")
        startActivityForResult(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).setType("*/*").putExtra(android.content.Intent.EXTRA_TITLE, name), 4)
    }

    override fun onActivityResult(request: Int, code: Int, data: android.content.Intent?) {
        val uri = data?.data ?: return
        if (request == 4) {
            kotlin.concurrent.thread {
                try { contentResolver.openOutputStream(uri)!!.use { out -> java.io.File(filesDir, "received.bin").inputStream().use { it.copyTo(out) } }; say("Exported") }
                catch (e: Exception) { say("Export failed: ${e.message}") }
            }
            return
        }
        val key = secret ?: return say("Pair again, then send the file")
        val name = contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow("_display_name")) else null } ?: "file"
        link.stop(); status.text = "File mode (sound off)"
        wifi = WifiLink(this, key, ::say).also { w -> w.join {
            transfer {
                val copy = java.io.File(cacheDir, "outgoing")
                contentResolver.openInputStream(uri)!!.use { i -> copy.outputStream().use { i.copyTo(it) } }
                WifiLink.dial().use { s -> check(FileTransfer(key, s).send(copy, name, progress())) { "Rejected" } }
                "sent ok bytes=${copy.length()}"
            }
        } }
    }

    private lateinit var output: TextView
    private val link = AudioLink { line -> runOnUiThread {
        output.append("$line\n")
        tally(line)
        reflect(line)
        // History stays in app-private storage (plain text).
        if (line.startsWith("RX:") || line.startsWith("Delivered")) openFileOutput("history.txt", MODE_APPEND).use { it.write("$line\n".toByteArray()) }
    } }

    private lateinit var status: TextView
    private lateinit var code: TextView
    private lateinit var meter: ProgressBar
    private lateinit var bar: ProgressBar
    private var busy = false
    private val cyan = 0xFF22D3EE.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(color: Int, stroke: Int = 0) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(14).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private val white = 0xFFF1F5F9.toInt()
    private val muted = 0xFF9A9A9A.toInt()
    private val surface = 0xFF0F0F0F.toInt()
    private val line = 0xFF2A2A2A.toInt()
    private fun label(s: String, size: Float, color: Int = white) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }
    private fun heading(title: String, note: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8))
        addView(label(title, 17f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }); addView(label(note, 13f, muted))
    }
    private fun button(s: String, primary: Boolean = false, run: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f; stateListAnimator = null
        setTextColor(if (primary) 0xFF000000.toInt() else white)
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x4022D3EE),
            if (primary) box(cyan) else box(surface, line), null)
        layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) }
        setOnClickListener { run() }
    }
    private fun field(h: String) = EditText(this).apply {
        hint = h; textSize = 15f; setTextColor(white); setHintTextColor(muted); background = box(0xFF000000.toInt(), line)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }
    private fun card(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = box(surface, line)
        setPadding(dp(18), dp(18), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        views.forEach { addView(it) }
    }
    private fun meterBar() = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        progressTintList = android.content.res.ColorStateList.valueOf(cyan)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(line)
    }
    private fun page(vararg cards: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; cards.forEach { addView(it) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = 0xFF000000.toInt()
        window.navigationBarColor = 0xFF000000.toInt()
        status = label("Not listening", 13f, cyan).apply { background = box(0x1A22D3EE); setPadding(dp(12), dp(6), dp(12), dp(6)) }
        status.setCompoundDrawables(android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(cyan); setBounds(0, 0, dp(7), dp(7)) }, null, null, null)
        status.compoundDrawablePadding = dp(7)
        code = label("Not paired", 24f).apply {
            typeface = android.graphics.Typeface.MONOSPACE; gravity = android.view.Gravity.CENTER
            background = box(0xFF000000.toInt(), line); setPadding(dp(8), dp(18), dp(8), dp(18))
        }
        meter = meterBar(); bar = meterBar()
        output = label("", 12f, muted).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }
        link.level = { v -> runOnUiThread { meter.progress = v } }
        val input = field("Type a message")
        val ultra = Switch(this).apply { text = "Near-ultrasonic\n(may be audible)"; textSize = 14f; setTextColor(white)
            minHeight = dp(56); switchPadding = dp(12); setPadding(0, dp(8), dp(6), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        distance = field("Distance in metres"); room = field("Room: quiet or noisy")
        fun mode() = if (ultra.isChecked) 4 else 1
        fun showFile(name: String) { val f = getFileStreamPath(name); say(if (f.exists()) f.readText() else "Nothing yet") }

        val connect = page(
            card(heading("1. Find a device", "Listen on both phones, then Discover on one"), meter,
                button("Listen", true) { listen() }, button("Discover") { link.discover(mode()) }, ultra),
            card(heading("2. Verify", "Confirm only if both codes are equal"), code,
                button("Code matches", true) { link.confirm(); secret = link.secret() },
                button("Stop session") { link.stop(); total = 0; meter.progress = 0; status.text = "Not listening" }))
        val chat = page(card(heading("Message", "Encrypted, sent as sound"), input,
            button("Send", true) { link.send(input.text.toString(), mode()) }, button("History") { showFile("history.txt") }))
        val files = page(card(heading("Files", "Encrypted, sent over Wi-Fi Direct"), bar,
            button("Send file", true) { if (!busy) pickFile() }, button("Receive file") { if (!busy) receiveFile() },
            button("Export received") { export() }))
        val test = page(card(heading("Range test", "Sends 20 messages and records results"), distance, room,
            button("Start test", true) { rangeTest(mode()) }, button("Show report") { showFile("tests.csv") }))

        val pages = listOf("Connect" to connect, "Chat" to chat, "Files" to files, "Test" to test)
        val tabs = LinearLayout(this).apply { setBackgroundColor(surface); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val items = ArrayList<TextView>()
        fun show(i: Int) {
            pages.forEachIndexed { n, p -> p.second.visibility = if (n == i) android.view.View.VISIBLE else android.view.View.GONE }
            items.forEachIndexed { n, t ->
                t.setTextColor(if (n == i) cyan else muted)
                t.background = if (n == i) box(0x1F22D3EE) else null
                t.typeface = if (n == i) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            }
        }
        pages.forEachIndexed { i, p ->
            val t = label(p.first, 14f, muted).apply { gravity = android.view.Gravity.CENTER; setOnClickListener { show(i) } }
            items.add(t); tabs.addView(t, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        show(0)
        val header = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(8))
            addView(page(label("SONIQ-X", 22f).apply { letterSpacing = 0.16f; typeface = android.graphics.Typeface.DEFAULT_BOLD },
                label("Offline sound link", 12f, muted)), LinearLayout.LayoutParams(0, -2, 1f))
            addView(status)
        }
        val content = page(*pages.map { it.second }.toTypedArray(), card(heading("Activity", "Live log"), output, button("Clear log") { output.text = "" }))
        content.setPadding(dp(16), 0, dp(16), dp(16))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF000000.toInt())
            addView(header)
            addView(ScrollView(this@MainActivity).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(android.view.View(this@MainActivity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
            addView(tabs)
            setOnApplyWindowInsetsListener { v, i -> v.setPadding(0, i.systemWindowInsetTop, 0, i.systemWindowInsetBottom); i }
        }
        setContentView(root)
        // Play the opening animation on a fresh launch, not when the screen is recreated.
        if (state == null) addContentView(SplashView(this), android.view.ViewGroup.LayoutParams(-1, -1))
    }

    private fun reflect(line: String) {
        if (line.startsWith("Pairing code: ")) { code.text = line.removePrefix("Pairing code: ").substringBefore('\n'); status.text = "Compare the code on both phones" }
        else if (line == "Listening") { status.text = "Listening"; code.text = "Not paired" }
        else if (line.startsWith("Code confirmed")) status.text = "Paired"
        else if (line.startsWith("Error")) status.text = line
    }

    override fun onDestroy() { server?.close(); wifi?.close(); super.onDestroy() }

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) link.start()
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }
    override fun onRequestPermissionsResult(code: Int, p: Array<String>, results: IntArray) {
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) say("Permission denied")
        else if (code == 1) link.start() else say("Allowed. Tap the button again")
    }
    override fun onStop() { link.stop(); total = 0; status.text = "Not listening"; super.onStop() }
}
