package com.dopdop.bopdop.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.dopdop.bopdop.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime

/**
 * Crash reporting that stays on the phone, and "Report a problem" (F56).
 *
 * - App crashes are written down the moment they happen (the handler goes in first thing at launch).
 * - Freezes ("isn't responding") and crashes in native code can't be caught in the app; Android
 *   keeps a record of them (Android 11+), which is read at the next launch.
 * - The last few of all three are kept, with the app version and phone they happened on.
 * - After one, Home asks once whether to send a report. Nothing leaves the phone unless you share
 *   it yourself, and sign-ins are never written down.
 *
 * The report bundles Laya's own recent log (Android allows no more), the crashes, and the phone
 * and app versions into one text file for the share sheet.
 */
object ProblemReport {
    private const val KEEP = 5
    private fun dir(ctx: Context) = File(ctx.filesDir, "crashes").apply { mkdirs() }
    private fun legacyFile(ctx: Context) = File(ctx.filesDir, "last_crash.txt")
    private fun seenFile(ctx: Context) = File(dir(ctx), ".seen")

    /** A crash Home hasn't asked about yet: its one-line summary, or null. */
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    private fun header(kind: String) =
        "$kind · ${LocalDateTime.now()} · Laya ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    private fun write(ctx: Context, kind: String, body: String, at: Long = System.currentTimeMillis()) {
        val d = dir(ctx)
        File(d, "$at-$kind.txt").writeText(header(kind) + "\n" + body)
        // Only the newest few.
        d.listFiles { f -> f.name.endsWith(".txt") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    /** First thing at launch: catch crashes from here on, and pick up what happened last time. */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { write(app, "crash", "on ${thread.name}\n${e.stackTraceToString()}") }
            previous?.uncaughtException(thread, e)
        }
        runCatching { legacyFile(app).takeIf { it.exists() }?.let { write(app, "crash", it.readText()); it.delete() } }
        Thread { runCatching { readExitReasons(app); refreshPending(app) } }.start()
    }

    /** Freezes and native crashes since the last look, from Android's own record of how the app ended. */
    private fun readExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return
        val prefs = ctx.getSharedPreferences("crashes", Context.MODE_PRIVATE)
        val since = prefs.getLong("exitSeen", 0L)
        val exits = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            .filter { it.timestamp > since && (it.reason == ApplicationExitInfo.REASON_ANR || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) }
        for (e in exits) {
            val kind = if (e.reason == ApplicationExitInfo.REASON_ANR) "freeze" else "native-crash"
            // The trace Android kept (for a freeze: what every thread was doing), cut to a readable size.
            val trace = runCatching { e.traceInputStream?.bufferedReader()?.use { it.readText().take(60_000) } }.getOrNull()
            write(ctx, kind, "${e.description.orEmpty()}\n${trace ?: "(no trace kept)"}", e.timestamp)
        }
        exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("exitSeen", it).apply() }
    }

    private fun refreshPending(ctx: Context) {
        val seen = seenFile(ctx).takeIf { it.exists() }?.readText()?.trim().orEmpty()
        val newest = dir(ctx).listFiles { f -> f.name.endsWith(".txt") }?.maxByOrNull { it.name }
        _pending.value = newest?.takeIf { it.name > seen }?.let { f ->
            when { "-freeze" in f.name -> "Laya froze and was closed"; "-native" in f.name -> "Laya closed unexpectedly"; else -> "Laya crashed" } + " last time"
        }
    }

    /** Home asked (sent or dismissed): don't ask again for these. */
    fun markSeen(ctx: Context) {
        dir(ctx).listFiles { f -> f.name.endsWith(".txt") }?.maxByOrNull { it.name }?.let { seenFile(ctx).writeText(it.name) }
        _pending.value = null
    }

    suspend fun build(ctx: Context, note: String): File = withContext(Dispatchers.IO) {
        val s = LibraryStore.settings
        val log = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}", "-t", "3000").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText()
        }.getOrElse { "(log unavailable: ${it.message})" }
        val crashes = dir(ctx).listFiles { f -> f.name.endsWith(".txt") }?.sortedByDescending { it.name }.orEmpty()
        val text = buildString {
            appendLine("Laya problem report · ${LocalDateTime.now()}")
            appendLine()
            if (note.isNotBlank()) { appendLine("What happened:"); appendLine(note.trim()); appendLine() }
            appendLine("App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Phone ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.firstOrNull()}")
            appendLine("Settings: quality ${s.audioWifi}/${s.audioMobile} · sources ${s.sources().filter(s::sourceOn).joinToString(">") { if (it.startsWith("http")) "addon" else it }} · add-ons ${s.addons.size} · mascot ${s.mascot} · reduce motion ${s.reduceMotion} · spotify ${com.dopdop.bopdop.data.spotify.SpotifyAccount.signedIn}")
            if (crashes.isNotEmpty()) {
                appendLine(); appendLine("Recent crashes and freezes (newest first):")
                crashes.forEach { appendLine(); appendLine(it.readText()) }
            }
            appendLine(); appendLine("Log:"); append(log)
        }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        File(dir, "Laya-report.txt").apply { writeText(text) }
    }

    fun share(ctx: Context, file: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Laya problem report")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
