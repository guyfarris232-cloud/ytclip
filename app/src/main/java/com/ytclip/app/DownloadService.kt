package com.ytclip.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.UUID

/** Foreground service: keeps downloads running when the app is closed or in the background. */
class DownloadService : Service() {

    companion object {
        const val ACTION_CANCEL = "com.ytclip.app.CANCEL"
        const val CH_PROGRESS = "progress"
        const val CH_DONE = "done"
        const val ID_FG = 1
        private var doneId = 100
    }

    private val lock = Any()
    private var worker: Thread? = null
    private var wl: PowerManager.WakeLock? = null
    private var lastStartId = 0
    private var lastNotif = 0L
    private lateinit var nm: NotificationManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        L.load(this)
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_DONE, "Download finished", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        startFg(buildProgress())
        if (intent?.action == ACTION_CANCEL) {
            Engine.cancelAll()
            if (worker == null) {
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        synchronized(lock) {
            if (worker == null) {
                worker = Thread { runQueue() }.also { it.start() }
            }
        }
        return START_NOT_STICKY
    }

    private fun startFg(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID_FG, n)
        }
    }

    // ---------- notifications ----------
    @Suppress("DEPRECATION")
    private fun builder(ch: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else Notification.Builder(this)

    private fun openIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    @Suppress("DEPRECATION")
    private fun buildProgress(): Notification {
        val q = Engine.queue.size
        val title = if (q > 0) L.t("YT Clip - downloading (+$q queued)", "YT Clip - در حال دانلود (+$q در صف)")
        else L.t("YT Clip - downloading", "YT Clip - در حال دانلود")
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val p = Engine.progress
        return builder(CH_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(Engine.status.take(80))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
            .setProgress(100, p, p <= 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, L.t("Cancel", "لغو"), cancel)
            .build()
    }

    private fun updateNotif() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotif < 800) return
        lastNotif = now
        nm.notify(ID_FG, buildProgress())
    }

    private fun notifyDone(text: String, ok: Boolean) {
        val n = builder(CH_DONE)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle("YT Clip")
            .setContentText(text.take(120))
            .setStyle(Notification.BigTextStyle().bigText(text.take(400)))
            .setAutoCancel(true)
            .setContentIntent(openIntent())
            .build()
        nm.notify(doneId++, n)
    }

    // ---------- queue worker ----------
    private fun runQueue() {
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytclip:dl").also {
                it.acquire(6L * 60 * 60 * 1000)
            }
        } catch (_: Throwable) {
        }
        try {
            // wait for yt-dlp to finish initialising (and updating)
            var waited = 0
            while (!Engine.ready && waited < 1200) {
                Engine.init(application)
                Thread.sleep(500)
                waited++
            }
            while (true) {
                var job: Job? = null
                synchronized(lock) {
                    job = Engine.queue.poll()
                    if (job == null) worker = null
                }
                val j = job ?: break
                if (!Engine.ready) {
                    Engine.log("yt-dlp is not ready; check your connection and restart the app.")
                    Engine.queue.clear()
                    notifyDone("yt-dlp is not ready", false)
                    break
                }
                Engine.busy = true
                Engine.cancelled = false
                Engine.progress = 0
                Engine.status = j.url
                Engine.changed()
                nm.notify(ID_FG, buildProgress())
                runJob(j)
                Engine.busy = false
                Engine.changed()
            }
        } finally {
            synchronized(lock) { worker = null }
            Engine.busy = false
            Engine.changed()
            try {
                wl?.let { if (it.isHeld) it.release() }
            } catch (_: Throwable) {
            }
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelfResult(lastStartId)
        }
    }

    private fun commonOpts(req: YoutubeDLRequest) {
        req.addOption("--no-playlist")
        val ck = Engine.cookiesFile(this)
        if (ck.exists()) req.addOption("--cookies", ck.absolutePath)
        req.addOption("--cache-dir", File(cacheDir, "ytdlp").absolutePath)
        // JS runtime for YouTube; only after yt-dlp has been updated (older versions lack these options)
        val qjs = File(applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjs.exists() && Engine.lastUpdate(this) > 0L) {
            req.addOption("--js-runtimes", "quickjs:" + qjs.absolutePath)
            req.addOption("--remote-components", "ejs:github")
        }
    }

    private fun onProgress(p: Float, line: String) {
        if (p >= 0) Engine.progress = p.toInt()
        val l = line.trim()
        if (l.isNotEmpty()) {
            if (l.startsWith("[download]") && l.contains("%")) Engine.status = l else Engine.log(l)
        }
        Engine.changed()
        updateNotif()
    }

    private fun runJob(j: Job) {
        val tmp = File(filesDir, "tmp")
        val saved = ArrayList<String>()
        try {
            tmp.deleteRecursively()
            tmp.mkdirs()
            Engine.refreshWebCookies(this)

            if (!j.trOnly) {
                val id = UUID.randomUUID().toString()
                Engine.procId = id
                val req = YoutubeDLRequest(j.url)
                commonOpts(req)
                if (j.s.isNotEmpty() || j.e.isNotEmpty()) {
                    req.addOption(
                        "--download-sections",
                        "*${if (j.s.isEmpty()) "0" else j.s}-${if (j.e.isEmpty()) "inf" else j.e}"
                    )
                    req.addOption("--force-keyframes-at-cuts")
                }
                req.addOption("-o", tmp.absolutePath + "/%(title).60B.%(ext)s")

                if (j.audio) {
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
                    val fmt = if (j.h.isEmpty()) "bv*+ba/b" else "bv*[height<=${j.h}]+ba/b[height<=${j.h}]"
                    req.addOption("-f", fmt)
                    req.addOption("--merge-output-format", "mp4")
                }

                if (j.extra.isNotEmpty()) {
                    val parts = j.extra.split(Regex("\\s+")).filter { it.isNotEmpty() }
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

                Engine.log("Downloading: ${j.url}")
                YoutubeDL.getInstance().execute(req, id) { progress, _, line -> onProgress(progress, line) }

                val keep = setOf("mp4", "m4a", "mkv", "webm", "opus", "mp3")
                val files = tmp.listFiles()?.filter { it.isFile && it.extension.lowercase() in keep } ?: emptyList()
                if (files.isEmpty()) throw RuntimeException("No output file was produced")
                for (f in files) {
                    saveToDownloads(f)
                    saved.add(f.name)
                    Engine.log("OK: saved to Downloads: ${f.name}")
                }
            }

            if (j.wantTr && !Engine.cancelled) {
                try {
                    saved.addAll(saveTranscript(j, tmp))
                } catch (t: Throwable) {
                    if (!Engine.cancelled) Engine.log("Transcript failed: ${t.message ?: t.toString()}")
                }
            }

            if (Engine.cancelled) throw RuntimeException("cancelled")
            Engine.progress = 100
            val msg = if (saved.isEmpty()) L.t("Nothing was saved", "چیزی ذخیره نشد")
            else L.t("Saved: ", "ذخیره شد: ") + saved.joinToString(", ")
            notifyDone(msg, saved.isNotEmpty())
        } catch (t: Throwable) {
            if (Engine.cancelled) {
                Engine.log("Cancelled.")
                notifyDone(L.t("Cancelled", "لغو شد"), false)
            } else {
                val m = t.message ?: t.toString()
                Engine.log("FAIL: $m")
                notifyDone(L.t("Failed: ", "ناموفق: ") + m, false)
            }
        } finally {
            Engine.procId = null
            tmp.deleteRecursively()
        }
    }

    // ---------- saving ----------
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
    private fun saveTranscript(j: Job, tmp: File): List<String> {
        Engine.log("Fetching transcript (${j.tLang})...")
        val subDir = File(tmp, "sub")
        subDir.mkdirs()
        val id = UUID.randomUUID().toString()
        Engine.procId = id
        val req = YoutubeDLRequest(j.url)
        commonOpts(req)
        req.addOption("--skip-download")
        req.addOption("--write-subs")
        req.addOption("--write-auto-subs")
        req.addOption("--sub-langs", j.tLang)
        req.addOption("--sub-format", "vtt/best")
        req.addOption("--convert-subs", "vtt")
        req.addOption("-o", subDir.absolutePath + "/%(title).60B.%(ext)s")
        YoutubeDL.getInstance().execute(req, id) { _, _, _ -> }

        val lo = parseSecs(j.s) ?: 0.0
        val hi = parseSecs(j.e) ?: Double.POSITIVE_INFINITY
        val vtts = subDir.listFiles()?.filter { it.isFile && it.extension.lowercase() == "vtt" } ?: emptyList()
        val names = ArrayList<String>()
        if (vtts.isEmpty()) {
            Engine.log("No subtitles available for '${j.tLang}'.")
            return names
        }
        for (v in vtts) {
            val text = vttToTxt(v.readText(), lo, hi)
            if (text.isBlank()) {
                Engine.log("Transcript is empty for the chosen section.")
                continue
            }
            val out = File(subDir, v.nameWithoutExtension + ".txt")
            out.writeText(text + "\n")
            saveToDownloads(out)
            names.add(out.name)
            Engine.log("OK: saved transcript: ${out.name}")
        }
        return names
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
}
