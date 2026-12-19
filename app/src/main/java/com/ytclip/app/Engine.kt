package com.ytclip.app

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue

data class Job(
    val url: String,
    val audio: Boolean,
    val trOnly: Boolean,
    val wantTr: Boolean,
    val tLang: String,
    val s: String,
    val e: String,
    val h: String,
    val extra: String
)

/** Process-wide state shared by the screen and the download service. */
object Engine {
    interface Listener {
        fun onChanged()
    }

    @Volatile var ready = false
    @Volatile var busy = false
    @Volatile var updating = false
    @Volatile var progress = 0
    @Volatile var status = ""
    @Volatile var procId: String? = null
    @Volatile var cancelled = false

    val queue = LinkedBlockingQueue<Job>()

    private val logBuf = StringBuilder()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())
    private var initStarted = false

    fun addListener(l: Listener) { listeners.add(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }
    fun changed() { main.post { for (l in listeners) l.onChanged() } }

    fun logText(): String = synchronized(this) { logBuf.toString() }

    fun log(line: String) {
        synchronized(this) {
            logBuf.append(line).append('\n')
            if (logBuf.length > 12000) logBuf.delete(0, logBuf.length - 9000)
        }
        changed()
    }

    fun cookiesFile(ctx: Context) = File(ctx.filesDir, "cookies.txt")

    fun lastUpdate(ctx: Context): Long =
        ctx.getSharedPreferences("ytclip", Context.MODE_PRIVATE).getLong("lastUpdate", 0L)

    fun init(app: Application) {
        synchronized(this) {
            if (initStarted) return
            initStarted = true
        }
        log("Preparing yt-dlp and ffmpeg (first launch takes a moment)...")
        Thread {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                val age = System.currentTimeMillis() - lastUpdate(app)
                if (age > 3L * 24 * 3600 * 1000) {
                    updating = true
                    changed()
                    log("Updating yt-dlp (needed for current YouTube)...")
                    doUpdate(app)
                    updating = false
                }
                ready = true
                log("Ready.")
            } catch (t: Throwable) {
                synchronized(Engine) { initStarted = false }
                updating = false
                log("Init failed: ${t.message}")
            }
        }.start()
    }

    private fun doUpdate(ctx: Context) {
        try {
            val st = YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext)
            ctx.getSharedPreferences("ytclip", Context.MODE_PRIVATE)
                .edit().putLong("lastUpdate", System.currentTimeMillis()).apply()
            log("yt-dlp update: $st")
        } catch (t: Throwable) {
            log("yt-dlp update failed: ${t.message}")
        }
    }

    fun updateAsync(ctx: Context) {
        if (!ready || busy || updating) return
        updating = true
        changed()
        log("Updating yt-dlp...")
        Thread {
            doUpdate(ctx)
            updating = false
            changed()
        }.start()
    }

    /** When signed in through the app, re-export the WebView's cookies so each download uses fresh ones. */
    fun refreshWebCookies(ctx: Context): Int {
        if (!ctx.getSharedPreferences("ytclip", Context.MODE_PRIVATE).getBoolean("signedIn", false)) return 0
        var n = 0
        val latch = CountDownLatch(1)
        main.post {
            try {
                n = Cookies.export(ctx)
            } catch (_: Throwable) {
            }
            latch.countDown()
        }
        latch.await(4, TimeUnit.SECONDS)
        return n
    }

    fun cancelAll() {
        cancelled = true
        queue.clear()
        procId?.let {
            try {
                YoutubeDL.getInstance().destroyProcessById(it)
            } catch (_: Throwable) {
            }
        }
        log("Cancelling...")
    }
}

/** Converts the cookies held by the WebView (after sign-in) into a Netscape cookies.txt for yt-dlp. */
object Cookies {
    fun export(ctx: Context): Int {
        val cm = CookieManager.getInstance()
        val exp = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        var n = 0
        var hasAuth = false
        val sources = listOf(
            "https://www.youtube.com" to ".youtube.com",
            "https://www.google.com" to ".google.com"
        )
        for ((url, domain) in sources) {
            val raw = cm.getCookie(url) ?: continue
            for (part in raw.split(";")) {
                val kv = part.trim()
                val i = kv.indexOf('=')
                if (i <= 0) continue
                val name = kv.substring(0, i)
                val value = kv.substring(i + 1)
                if (name == "SAPISID" || name == "__Secure-3PSID") hasAuth = true
                sb.append(domain).append("\tTRUE\t/\tTRUE\t").append(exp).append('\t')
                    .append(name).append('\t').append(value).append('\n')
                n++
            }
        }
        if (n > 0 && hasAuth) {
            Engine.cookiesFile(ctx).writeText(sb.toString())
            return n
        }
        return 0
    }
}
