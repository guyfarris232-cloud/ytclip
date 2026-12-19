package com.ytclip.app

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import java.io.File
import java.util.UUID

class MainActivity : Activity() {

    private lateinit var urlIn: EditText
    private lateinit var startIn: EditText
    private lateinit var endIn: EditText
    private lateinit var extraIn: EditText
    private lateinit var rgKind: RadioGroup
    private lateinit var rbAudio: RadioButton
    private lateinit var rbVideo: RadioButton
    private lateinit var rbTr: RadioButton
    private lateinit var spQuality: Spinner
    private lateinit var cbTranscript: CheckBox
    private lateinit var trLang: EditText
    private lateinit var btnGo: Button
    private lateinit var btnCancel: Button
    private lateinit var btnCookies: Button
    private lateinit var btnUpdate: Button
    private lateinit var cookieStatus: TextView
    private lateinit var logView: TextView
    private lateinit var bar: ProgressBar
    private lateinit var logScroll: ScrollView

    @Volatile private var ready = false
    @Volatile private var busy = false
    @Volatile private var procId: String? = null

    private val reqCookies = 11
    private val reqPerm = 12
    private val logBuf = StringBuilder()
    private val cookiesFile by lazy { File(filesDir, "cookies.txt") }
    private val qualities = listOf("Best", "1080p", "720p", "480p", "360p")
    private val heights = listOf("", "1080", "720", "480", "360")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setPadding(0, dp(12), 0, dp(2))
    }

    private fun edit(hint: String, single: Boolean = true) = EditText(this).apply {
        this.hint = hint
        if (single) {
            setSingleLine(true)
        }
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "YT Clip"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "Save a section of a YouTube / YouTube Music video as mp4 or m4a"
            textSize = 13f
        })

        // --- cookies ---
        root.addView(label("Cookies (JSON export from your browser)"))
        val cookieRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnCookies = Button(this).apply { text = "Choose cookies JSON" }
        cookieStatus = TextView(this).apply {
            textSize = 13f
            setPadding(dp(12), 0, 0, 0)
        }
        cookieRow.addView(btnCookies)
        cookieRow.addView(cookieStatus)
        root.addView(cookieRow)

        // --- link ---
        root.addView(label("YouTube or YouTube Music link"))
        urlIn = edit("https://...")
        root.addView(urlIn)

        // --- section ---
        root.addView(label("Section (h:m:s or m:s, empty = whole video)"))
        val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startIn = edit("Start").apply { inputType = InputType.TYPE_CLASS_TEXT }
        endIn = edit("End").apply { inputType = InputType.TYPE_CLASS_TEXT }
        secRow.addView(startIn, LinearLayout.LayoutParams(0, -2, 1f))
        secRow.addView(endIn, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(secRow)

        // --- format ---
        root.addView(label("Save as"))
        rgKind = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        rbAudio = RadioButton(this).apply { text = "Audio (m4a)"; id = View.generateViewId() }
        rbVideo = RadioButton(this).apply { text = "Video (mp4)"; id = View.generateViewId() }
        rgKind.addView(rbAudio)
        rbTr = RadioButton(this).apply { text = "Transcript (txt)"; id = View.generateViewId() }
        rgKind.addView(rbVideo)
        rgKind.addView(rbTr)
        rgKind.check(rbAudio.id)
        root.addView(rgKind)

        root.addView(label("Video quality"))
        spQuality = Spinner(this)
        spQuality.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, qualities)
        root.addView(spQuality)

        cbTranscript = CheckBox(this).apply { text = "Also save transcript (.txt) with audio/video" }
        root.addView(cbTranscript)
        trLang = edit("Transcript language code").apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText("en")
        }
        root.addView(trLang)

        root.addView(label("Extra yt-dlp options (optional)"))
        extraIn = edit("e.g. --extractor-args youtube:player_client=web_safari")
        root.addView(extraIn)

        // --- buttons ---
        btnGo = Button(this).apply { text = "Download"; isEnabled = false }
        btnCancel = Button(this).apply { text = "Cancel"; isEnabled = false }
        btnUpdate = Button(this).apply { text = "Update yt-dlp"; isEnabled = false }
        root.addView(btnGo)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(btnCancel, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(btnUpdate, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row2)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(bar)

        logView = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this)
        logScroll.addView(logView)
        root.addView(logScroll, LinearLayout.LayoutParams(-1, dp(220)))

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(root)
        })

        btnCookies.setOnClickListener {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(i, reqCookies)
        }
        btnGo.setOnClickListener { startDownload() }
        btnCancel.setOnClickListener {
            procId?.let { YoutubeDL.getInstance().destroyProcessById(it) }
            log("Cancelled.")
        }
        btnUpdate.setOnClickListener { updateYtDlp() }

        refreshCookieStatus()
        handleShare(intent)

        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), reqPerm)
        }

        log("Preparing yt-dlp and ffmpeg (first launch takes a moment)...")
        Thread {
            try {
                YoutubeDL.getInstance().init(application)
                FFmpeg.getInstance().init(application)
                val prefs = getSharedPreferences("ytclip", MODE_PRIVATE)
                val age = System.currentTimeMillis() - prefs.getLong("lastUpdate", 0L)
                if (age > 3L * 24 * 3600 * 1000) {
                    runOnUiThread { log("Updating yt-dlp (needed for current YouTube)...") }
                    try {
                        val st = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                        prefs.edit().putLong("lastUpdate", System.currentTimeMillis()).apply()
                        runOnUiThread { log("yt-dlp update: $st") }
                    } catch (t: Throwable) {
                        runOnUiThread { log("yt-dlp update failed: ${t.message}") }
                    }
                }
                ready = true
                runOnUiThread {
                    log("Ready.")
                    setBusy(false)
                }
            } catch (t: Throwable) {
                runOnUiThread { log("Init failed: ${t.message}") }
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) {
            val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val m = Regex("https?://\\S+").find(t)
            urlIn.setText(m?.value ?: t.trim())
        }
    }

    // ---------- cookies: JSON -> Netscape cookies.txt ----------
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqCookies && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val n = convertCookies(text)
                log("Cookies ready ($n entries).")
            } catch (t: Throwable) {
                log("Could not read cookies: ${t.message}")
            }
            refreshCookieStatus()
        }
    }

    private fun convertCookies(json: String): Int {
        val arr = JSONArray(json)
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val rawDomain = c.getString("domain")
            var domain = rawDomain
            if (c.optBoolean("httpOnly")) domain = "#HttpOnly_$domain"
            val flag = if (rawDomain.startsWith(".")) "TRUE" else "FALSE"
            val secure = if (c.optBoolean("secure")) "TRUE" else "FALSE"
            val exp = if (c.optBoolean("session")) "0" else c.optDouble("expirationDate", 0.0).toLong().toString()
            val path = c.optString("path", "/")
            sb.append("$domain\t$flag\t$path\t$secure\t$exp\t${c.getString("name")}\t${c.getString("value")}\n")
        }
        cookiesFile.writeText(sb.toString())
        return arr.length()
    }

    private fun refreshCookieStatus() {
        cookieStatus.text = if (cookiesFile.exists()) "loaded" else "none"
    }

    // options shared by every yt-dlp call
    private fun commonOpts(req: YoutubeDLRequest) {
        req.addOption("--no-playlist")
        if (cookiesFile.exists()) req.addOption("--cookies", cookiesFile.absolutePath)
        req.addOption("--cache-dir", File(cacheDir, "ytdlp").absolutePath)
        // JS runtime for YouTube; only once yt-dlp has been updated (older versions lack these options)
        val qjs = File(applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjs.exists() && getSharedPreferences("ytclip", MODE_PRIVATE).getLong("lastUpdate", 0L) > 0L) {
            req.addOption("--js-runtimes", "quickjs:" + qjs.absolutePath)
            req.addOption("--remote-components", "ejs:github")
        }
    }

    // ---------- download ----------
    private fun startDownload() {
        if (!ready || busy) return
        val url = urlIn.text.toString().trim()
        if (url.isEmpty()) {
            Toast.makeText(this, "Enter a link", Toast.LENGTH_SHORT).show()
            return
        }
        val audio = rgKind.checkedRadioButtonId == rbAudio.id
        val s = startIn.text.toString().trim()
        val e = endIn.text.toString().trim()
        val h = heights[spQuality.selectedItemPosition]
        val extra = extraIn.text.toString().trim()
        val trOnly = rgKind.checkedRadioButtonId == rbTr.id
        val wantTr = trOnly || cbTranscript.isChecked
        val tLang = trLang.text.toString().trim().ifEmpty { "en" }

        bar.progress = 0
        setBusy(true)
        val tmp = File(filesDir, "tmp")
        Thread {
            try {
                tmp.deleteRecursively()
                tmp.mkdirs()
                val id = UUID.randomUUID().toString()
                procId = id

                if (!trOnly) {
                val req = YoutubeDLRequest(url)
                commonOpts(req)
                if (s.isNotEmpty() || e.isNotEmpty()) {
                    req.addOption("--download-sections", "*${if (s.isEmpty()) "0" else s}-${if (e.isEmpty()) "inf" else e}")
                    req.addOption("--force-keyframes-at-cuts")
                }
                req.addOption("-o", tmp.absolutePath + "/%(title).60B.%(ext)s")

                if (audio) {
                    req.addOption("-f", "ba[ext=m4a]/ba")
                    req.addOption("-x")
                    req.addOption("--audio-format", "m4a")
                    req.addOption("--embed-metadata")
                    req.addOption("--embed-thumbnail")
                    req.addOption("--convert-thumbnails", "jpg")
                    // crop the cover to a centered square
                    req.addOption(
                        "--ppa",
                        "ThumbnailsConvertor+FFmpeg_o:-c:v mjpeg -vf crop=\"'if(gt(ih,iw),iw,ih)':'if(gt(iw,ih),ih,iw)'\""
                    )
                } else {
                    val fmt = if (h.isEmpty()) "bv*+ba/b" else "bv*[height<=$h]+ba/b[height<=$h]"
                    req.addOption("-f", fmt)
                    req.addOption("--merge-output-format", "mp4")
                }

                if (extra.isNotEmpty()) {
                    val parts = extra.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    var i = 0
                    while (i < parts.size) {
                        val p = parts[i]
                        if (p.startsWith("-") && i + 1 < parts.size && !parts[i + 1].startsWith("-")) {
                            req.addOption(p, parts[i + 1])
                            i += 2
                        } else {
                            req.addOption(p)
                            i += 1
                        }
                    }
                }

                runOnUiThread { log("Downloading...") }
                YoutubeDL.getInstance().execute(req, id) { progress, _, line ->
                    runOnUiThread {
                        if (progress >= 0) bar.progress = progress.toInt()
                        if (line.isNotBlank()) log(line.trim())
                    }
                }

                val keep = setOf("mp4", "m4a", "mkv", "webm", "opus", "mp3")
                val files = tmp.listFiles()?.filter { it.isFile && it.extension.lowercase() in keep } ?: emptyList()
                if (files.isEmpty()) throw RuntimeException("No output file was produced")
                for (f in files) {
                    saveToDownloads(f)
                    runOnUiThread { log("OK: saved to Downloads: ${f.name}") }
                }
                }
                if (wantTr) {
                    try {
                        saveTranscript(url, tLang, s, e, tmp)
                    } catch (t: Throwable) {
                        runOnUiThread { log("Transcript failed: ${t.message ?: t.toString()}") }
                    }
                }
                runOnUiThread { bar.progress = 100 }
            } catch (t: Throwable) {
                runOnUiThread { log("FAIL: ${t.message ?: t.toString()}") }
            } finally {
                procId = null
                tmp.deleteRecursively()
                runOnUiThread { setBusy(false) }
            }
        }.start()
    }

    private fun saveToDownloads(f: File) {
        val mime = when (f.extension.lowercase()) {
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "opus" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw RuntimeException("Could not create file in Downloads")
            contentResolver.openOutputStream(uri)!!.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            f.copyTo(File(dir, f.name), overwrite = true)
        }
    }

    // ---------- transcript: subtitles (vtt) -> plain txt ----------
    private fun saveTranscript(url: String, lang: String, s: String, e: String, tmp: File) {
        runOnUiThread { log("Fetching transcript ($lang)...") }
        val subDir = File(tmp, "sub")
        subDir.mkdirs()
        val req = YoutubeDLRequest(url)
        commonOpts(req)
        req.addOption("--skip-download")
        req.addOption("--write-subs")
        req.addOption("--write-auto-subs")
        req.addOption("--sub-langs", lang)
        req.addOption("--sub-format", "vtt/best")
        req.addOption("--convert-subs", "vtt")
        req.addOption("-o", subDir.absolutePath + "/%(title).60B.%(ext)s")
        YoutubeDL.getInstance().execute(req, UUID.randomUUID().toString()) { _, _, _ -> }

        val lo = parseSecs(s) ?: 0.0
        val hi = parseSecs(e) ?: Double.POSITIVE_INFINITY
        val vtts = subDir.listFiles()?.filter { it.isFile && it.extension.lowercase() == "vtt" } ?: emptyList()
        if (vtts.isEmpty()) {
            runOnUiThread { log("No subtitles available for '$lang'.") }
            return
        }
        for (v in vtts) {
            val text = vttToTxt(v.readText(), lo, hi)
            if (text.isBlank()) {
                runOnUiThread { log("Transcript is empty for the chosen section.") }
                continue
            }
            val out = File(subDir, v.nameWithoutExtension + ".txt")
            out.writeText(text + "\n")
            saveToDownloads(out)
            runOnUiThread { log("OK: saved transcript: ${out.name}") }
        }
    }

    private fun parseSecs(x: String): Double? {
        val t = x.trim()
        if (t.isEmpty()) return null
        return try {
            t.split(":").fold(0.0) { acc, p -> acc * 60 + p.toDouble() }
        } catch (ex: Exception) {
            null
        }
    }

    private fun toSec(x: String): Double =
        x.replace(',', '.').split(":").fold(0.0) { acc, p -> acc * 60 + p.toDouble() }

    private fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    private fun vttToTxt(text: String, lo: Double, hi: Double): String {
        val ts = Regex("((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{3})\\s+-->\\s+((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{3})")
        val tag = Regex("<[^>]+>")
        val out = ArrayList<String>()
        var last: String? = null
        var cue = false
        var inRange = false
        for (raw in text.lines()) {
            val m = ts.find(raw)
            if (m != null) {
                val a = toSec(m.groupValues[1])
                val b = toSec(m.groupValues[2])
                inRange = b > lo && a < hi
                cue = true
                continue
            }
            if (raw.isBlank()) {
                cue = false
                continue
            }
            if (!cue || !inRange) continue
            val t = unescape(tag.replace(raw, "")).trim()
            if (t.isNotEmpty() && t != last) {
                out.add(t)
                last = t
            }
        }
        return out.joinToString("\n")
    }

    private fun updateYtDlp() {
        if (!ready || busy) return
        setBusy(true)
        log("Updating yt-dlp...")
        Thread {
            try {
                val st = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                getSharedPreferences("ytclip", MODE_PRIVATE).edit()
                    .putLong("lastUpdate", System.currentTimeMillis()).apply()
                runOnUiThread { log("Update result: $st") }
            } catch (t: Throwable) {
                runOnUiThread { log("Update failed: ${t.message}") }
            } finally {
                runOnUiThread { setBusy(false) }
            }
        }.start()
    }

    private fun setBusy(b: Boolean) {
        busy = b
        btnGo.isEnabled = ready && !b
        btnUpdate.isEnabled = ready && !b
        btnCancel.isEnabled = b
    }

    private fun log(line: String) {
        logBuf.append(line).append('\n')
        if (logBuf.length > 12000) logBuf.delete(0, logBuf.length - 9000)
        logView.text = logBuf.toString()
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }
}
