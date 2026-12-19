package com.ytclip.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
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
import org.json.JSONArray

class MainActivity : Activity() {

    private lateinit var urlIn: EditText
    private lateinit var startIn: EditText
    private lateinit var endIn: EditText
    private lateinit var extraIn: EditText
    private lateinit var trLang: EditText
    private lateinit var rgKind: RadioGroup
    private lateinit var rbAudio: RadioButton
    private lateinit var rbVideo: RadioButton
    private lateinit var rbTr: RadioButton
    private lateinit var spQuality: Spinner
    private lateinit var cbTranscript: CheckBox
    private lateinit var btnGo: Button
    private lateinit var btnCancel: Button
    private lateinit var btnUpdate: Button
    private lateinit var btnSignIn: Button
    private lateinit var btnSignOut: Button
    private lateinit var btnJson: Button
    private lateinit var btnBattery: Button
    private lateinit var cookieStatus: TextView
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var bar: ProgressBar

    private val ui = Handler(Looper.getMainLooper())
    private var pending = false
    private var built = false

    private val reqJson = 11
    private val reqPerm = 12
    private val reqLogin = 21
    private val heights = listOf("", "1080", "720", "480", "360")

    private val listener = object : Engine.Listener {
        override fun onChanged() {
            if (!built || pending) return
            pending = true
            ui.postDelayed({
                pending = false
                render()
            }, 250)
        }
    }

    private fun sz(v: Float) = if (L.fa) v + 3f else v
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences("ytclip", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L.load(this)
        if (!L.has(this)) {
            AlertDialog.Builder(this)
                .setTitle("زبان / Language")
                .setCancelable(false)
                .setItems(arrayOf("فارسی", "English")) { _, which ->
                    L.set(this, if (which == 0) "fa" else "en")
                    startApp()
                }
                .show()
        } else {
            startApp()
        }
    }

    private fun startApp() {
        buildUi()
        built = true
        Engine.init(application)

        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), reqPerm)

        handleShare(intent)
        render()
    }

    override fun onStart() {
        super.onStart()
        Engine.addListener(listener)
        if (built) render()
    }

    override fun onStop() {
        Engine.removeListener(listener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (built) render()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (built) handleShare(intent)
    }

    // ---------- UI ----------
    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = sz(13f)
        setPadding(0, dp(12), 0, dp(2))
    }

    private fun edit(hint: String) = EditText(this).apply {
        this.hint = hint
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        textSize = sz(15f)
    }

    private fun applyFont(v: View, tf: Typeface) {
        if (v === logView) return
        if (v is TextView) v.typeface = tf
        if (v is ViewGroup) for (i in 0 until v.childCount) applyFont(v.getChildAt(i), tf)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            layoutDirection = if (L.fa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // title row + language switch
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        titleRow.addView(TextView(this).apply {
            text = "YT Clip"
            textSize = 24f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val btnLang = Button(this).apply {
            text = L.t("فارسی", "English")
            setOnClickListener {
                L.set(this@MainActivity, if (L.fa) "en" else "fa")
                recreate()
            }
        }
        titleRow.addView(btnLang)
        root.addView(titleRow)
        root.addView(TextView(this).apply {
            text = L.t(
                "Save a section of a YouTube / YouTube Music video as mp4, m4a or a text transcript",
                "ذخیره بخشی از ویدیوی یوتیوب یا یوتیوب موزیک به صورت mp4، m4a یا متن گفتار"
            )
            textSize = sz(13f)
        })

        // --- account / cookies ---
        root.addView(label(L.t("YouTube account (cookies)", "حساب یوتیوب (کوکی‌ها)")))
        val signRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnSignIn = Button(this).apply { text = L.t("Sign in to YouTube", "ورود به یوتیوب") }
        btnSignOut = Button(this).apply { text = L.t("Sign out", "خروج") }
        signRow.addView(btnSignIn, LinearLayout.LayoutParams(0, -2, 1f))
        signRow.addView(btnSignOut, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(signRow)
        btnJson = Button(this).apply { text = L.t("Import cookies JSON instead", "وارد کردن فایل کوکی (JSON)") }
        root.addView(btnJson)
        cookieStatus = TextView(this).apply { textSize = sz(13f) }
        root.addView(cookieStatus)

        // --- link ---
        root.addView(label(L.t("YouTube or YouTube Music link", "لینک یوتیوب یا یوتیوب موزیک")))
        urlIn = edit("https://...")
        urlIn.textDirection = View.TEXT_DIRECTION_LTR
        root.addView(urlIn)

        // --- section ---
        root.addView(label(L.t(
            "Section (h:m:s or m:s, empty = whole video)",
            "بازه (ساعت:دقیقه:ثانیه یا دقیقه:ثانیه، خالی = کل ویدیو)"
        )))
        val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startIn = edit(L.t("Start", "شروع")).apply { inputType = InputType.TYPE_CLASS_TEXT }
        endIn = edit(L.t("End", "پایان")).apply { inputType = InputType.TYPE_CLASS_TEXT }
        startIn.textDirection = View.TEXT_DIRECTION_LTR
        endIn.textDirection = View.TEXT_DIRECTION_LTR
        secRow.addView(startIn, LinearLayout.LayoutParams(0, -2, 1f))
        secRow.addView(endIn, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(secRow)

        // --- format ---
        root.addView(label(L.t("Save as", "ذخیره به صورت")))
        rgKind = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        rbAudio = RadioButton(this).apply { text = L.t("Audio (m4a)", "صوت (m4a)"); id = View.generateViewId(); textSize = sz(15f) }
        rbVideo = RadioButton(this).apply { text = L.t("Video (mp4)", "ویدیو (mp4)"); id = View.generateViewId(); textSize = sz(15f) }
        rbTr = RadioButton(this).apply { text = L.t("Transcript (txt)", "متن گفتار (txt)"); id = View.generateViewId(); textSize = sz(15f) }
        rgKind.addView(rbAudio)
        rgKind.addView(rbVideo)
        rgKind.addView(rbTr)
        rgKind.check(rbAudio.id)
        root.addView(rgKind)

        root.addView(label(L.t("Video quality", "کیفیت ویدیو")))
        spQuality = Spinner(this)
        val tf = L.font(this)
        val labels = if (L.fa) listOf("بهترین", "1080p", "720p", "480p", "360p")
        else listOf("Best", "1080p", "720p", "480p", "360p")
        spQuality.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).also { if (tf != null) (it as? TextView)?.typeface = tf }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getDropDownView(position, convertView, parent).also { if (tf != null) (it as? TextView)?.typeface = tf }
        }
        root.addView(spQuality)

        cbTranscript = CheckBox(this).apply {
            text = L.t("Also save transcript (.txt) with audio/video", "ذخیره متن گفتار (txt) همراه با صوت/ویدیو")
            textSize = sz(15f)
        }
        root.addView(cbTranscript)
        trLang = edit(L.t("Transcript language code", "کد زبان متن گفتار")).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText("en")
            textDirection = View.TEXT_DIRECTION_LTR
        }
        root.addView(trLang)

        root.addView(label(L.t("Extra yt-dlp options (optional)", "گزینه‌های اضافی yt-dlp (اختیاری)")))
        extraIn = edit("--extractor-args youtube:player_client=web_safari")
        extraIn.textDirection = View.TEXT_DIRECTION_LTR
        root.addView(extraIn)

        // --- buttons ---
        btnGo = Button(this).apply { isEnabled = false }
        root.addView(btnGo)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnCancel = Button(this).apply { text = L.t("Cancel", "لغو"); isEnabled = false }
        btnUpdate = Button(this).apply { text = L.t("Update yt-dlp", "به‌روزرسانی yt-dlp"); isEnabled = false }
        row2.addView(btnCancel, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(btnUpdate, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row2)
        btnBattery = Button(this).apply {
            text = L.t("Allow unrestricted background use", "اجازه کار بدون محدودیت در پس‌زمینه")
        }
        root.addView(btnBattery)

        statusView = TextView(this).apply {
            textSize = sz(13f)
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(statusView)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(bar)

        // fixed-height, non-scrolling log: constant size means no layout jumps while it updates
        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setLines(14)
            isFocusable = false
            textDirection = View.TEXT_DIRECTION_LTR
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        root.addView(logView)

        val scroll = ScrollView(this).apply {
            fitsSystemWindows = true
            isFocusable = false
            addView(root)
        }
        setContentView(scroll)
        L.font(this)?.let { applyFont(scroll, it) }

        // --- actions ---
        btnSignIn.setOnClickListener { startActivityForResult(Intent(this, LoginActivity::class.java), reqLogin) }
        btnSignOut.setOnClickListener {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
            Engine.cookiesFile(this).delete()
            prefs().edit().putBoolean("signedIn", false).apply()
            Engine.log("Signed out.")
            render()
        }
        btnJson.setOnClickListener {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(i, reqJson)
        }
        btnGo.setOnClickListener { startDownload() }
        btnCancel.setOnClickListener { Engine.cancelAll() }
        btnUpdate.setOnClickListener { Engine.updateAsync(applicationContext) }
        btnBattery.setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        logView.setOnLongClickListener {
            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("log", Engine.logText()))
            Toast.makeText(this, L.t("Log copied", "گزارش کپی شد"), Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun render() {
        val busy = Engine.busy
        val q = Engine.queue.size
        bar.progress = Engine.progress
        val lines = Engine.logText().trimEnd().split('\n').takeLast(14)
            .map { if (it.length > 100) it.take(100) + "…" else it }
        logView.text = lines.joinToString("\n")

        btnGo.isEnabled = Engine.ready
        btnGo.text = if (busy || q > 0) L.t("Add to queue", "افزودن به صف") else L.t("Download", "دانلود")
        btnCancel.isEnabled = busy || q > 0
        btnUpdate.isEnabled = Engine.ready && !busy && !Engine.updating

        statusView.text = when {
            busy -> "${Engine.progress}%  " + Engine.status.take(60) +
                (if (q > 0) L.t("  (+$q queued)", "  (+$q در صف)") else "")
            Engine.updating -> L.t("Updating yt-dlp...", "در حال به‌روزرسانی yt-dlp...")
            !Engine.ready -> L.t("Preparing...", "در حال آماده‌سازی...")
            else -> ""
        }

        val signed = prefs().getBoolean("signedIn", false)
        btnSignOut.visibility = if (signed) View.VISIBLE else View.GONE
        cookieStatus.text = when {
            signed -> L.t("Signed in. Cookies refresh automatically before each download.",
                "وارد شده‌اید. کوکی‌ها پیش از هر دانلود خودکار به‌روز می‌شوند.")
            Engine.cookiesFile(this).exists() -> L.t("Cookies loaded from JSON file.", "کوکی از فایل JSON بارگذاری شد.")
            else -> L.t("No cookies yet.", "هنوز کوکی‌ای وجود ندارد.")
        }

        var ignoring = true
        if (Build.VERSION.SDK_INT >= 23) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            ignoring = pm.isIgnoringBatteryOptimizations(packageName)
        }
        btnBattery.visibility = if (ignoring) View.GONE else View.VISIBLE
    }

    private fun handleShare(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) {
            val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val m = Regex("https?://\\S+").find(t)
            urlIn.setText(m?.value ?: t.trim())
        }
    }

    // ---------- cookies JSON import (fallback) ----------
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqJson && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val n = convertCookies(text)
                prefs().edit().putBoolean("signedIn", false).apply()
                Engine.log("Cookies ready ($n entries).")
            } catch (t: Throwable) {
                Engine.log("Could not read cookies: ${t.message}")
            }
            render()
        } else if (requestCode == reqLogin) {
            if (resultCode == RESULT_OK) {
                Engine.log("Signed in; cookies captured (${data?.getIntExtra("n", 0) ?: 0}).")
            }
            render()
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
        Engine.cookiesFile(this).writeText(sb.toString())
        return arr.length()
    }

    // ---------- start a download (runs in DownloadService) ----------
    private fun startDownload() {
        if (!Engine.ready) return
        val url = urlIn.text.toString().trim()
        if (url.isEmpty()) {
            Toast.makeText(this, L.t("Enter a link", "لینک را وارد کنید"), Toast.LENGTH_SHORT).show()
            return
        }
        val trOnly = rgKind.checkedRadioButtonId == rbTr.id
        val job = Job(
            url = url,
            audio = rgKind.checkedRadioButtonId == rbAudio.id,
            trOnly = trOnly,
            wantTr = trOnly || cbTranscript.isChecked,
            tLang = trLang.text.toString().trim().ifEmpty { "en" },
            s = startIn.text.toString().trim(),
            e = endIn.text.toString().trim(),
            h = heights[spQuality.selectedItemPosition],
            extra = extraIn.text.toString().trim()
        )
        Engine.queue.add(job)
        Engine.log("Queued: $url")
        val i = Intent(this, DownloadService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        urlIn.setText("")
    }
}
