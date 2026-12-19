package com.ytclip.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Google / YouTube sign-in in a WebView. The cookies are captured automatically. */
class LoginActivity : Activity() {

    private lateinit var web: WebView
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L.load(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            layoutDirection = if (L.fa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 12, 24, 12)
        }
        val hint = TextView(this).apply {
            text = L.t(
                "Sign in to YouTube. This closes by itself when you are in.",
                "وارد حساب یوتیوب شوید. پس از ورود، خودکار بسته می‌شود."
            )
            textSize = if (L.fa) 15f else 13f
            L.font(this@LoginActivity)?.let { typeface = it }
        }
        val btn = Button(this).apply {
            text = L.t("Done", "تمام")
            L.font(this@LoginActivity)?.let { typeface = it }
            setOnClickListener { checkLogin(true) }
        }
        bar.addView(hint, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(btn)
        root.addView(bar)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // Google refuses sign-in inside an app WebView, so look like regular Chrome
        web.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Mobile Safari/537.36"
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                checkLogin(false)
            }
        }
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        web.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https://www.youtube.com/")
    }

    private fun checkLogin(manual: Boolean) {
        if (done) return
        val n = Cookies.export(this)
        if (n > 0) {
            done = true
            getSharedPreferences("ytclip", MODE_PRIVATE).edit().putBoolean("signedIn", true).apply()
            CookieManager.getInstance().flush()
            setResult(RESULT_OK, Intent().putExtra("n", n))
            finish()
        } else if (manual) {
            Toast.makeText(
                this,
                L.t("Not signed in yet", "هنوز وارد نشده‌اید"),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        try {
            web.destroy()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
