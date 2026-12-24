package com.sriram.bikemileagepro

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val repo = "sriramv18/BikeMileagePro-main"
private const val asset = "MotorPulse-testing.apk"
private data class Release(val code: Int, val notes: String, val digest: String)
internal fun canUpdate(context: Context) = context.packageName == "com.sriram.bikemileagepro.testing"
internal var updateRequest by mutableIntStateOf(0)

private fun connection(url: String) = (URL(url).openConnection() as HttpsURLConnection).apply {
    connectTimeout = 12000
    readTimeout = 30000
    setRequestProperty("User-Agent", "MotorPulse-Android")
}

@Suppress("DEPRECATION")
private fun latest(context: Context): Release? {
    val c = connection("https://api.github.com/repos/$repo/releases/latest")
    val data = try {
        check(c.responseCode == 200)
        JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    } finally { c.disconnect() }
    val code = data.getString("tag_name").removePrefix("mp-testing-").toInt()
    require(data.getString("tag_name") == "mp-testing-$code")
    if (code <= context.packageManager.getPackageInfo(context.packageName, 0).versionCode) return null
    val body = data.getString("body")
    val hash = body.substringAfterLast("SHA256: ").trim()
    require(hash.matches(Regex("[0-9a-f]{64}")))
    return Release(code, body.substringBeforeLast("SHA256: ").trim().take(600), hash)
}

@Suppress("DEPRECATION")
private suspend fun download(context: Context, release: Release, progress: (Float) -> Unit): File {
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    val file = File.createTempFile("update-", ".apk", dir)
    val c = connection("https://github.com/$repo/releases/download/mp-testing-${release.code}/$asset")
    try {
        check(c.responseCode == 200 && c.url.protocol == "https")
        val hash = MessageDigest.getInstance("SHA-256")
        val size = c.contentLengthLong
        var total = 0L
        c.inputStream.use { input ->
            file.outputStream().use { output ->
                val bytes = ByteArray(65536)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    total += n
                    require(total <= 200L * 1024 * 1024)
                    output.write(bytes, 0, n)
                    hash.update(bytes, 0, n)
                    if (size > 0) progress((total.toFloat() / size).coerceIn(0f, 1f))
                }
            }
        }
        require(hash.digest().joinToString("") { "%02x".format(it) } == release.digest)
        val pm = context.packageManager
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        val apk = requireNotNull(pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES))
        require(apk.packageName == installed.packageName && apk.versionCode == release.code &&
            apk.versionCode > installed.versionCode && !apk.signatures.isNullOrEmpty() &&
            apk.signatures.contentEquals(installed.signatures))
        return file
    } catch (e: Exception) {
        file.delete()
        throw e
    } finally { c.disconnect() }
}

@Composable
internal fun MotorPulseUpdates(busy: Boolean) {
    val context = LocalContext.current
    if (!canUpdate(context)) return
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<Release?>(null) }
    var status by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<File?>(null) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var job by remember { mutableStateOf<Job?>(null) }
    val request = updateRequest
    LaunchedEffect(request) {
        val manual = request != 0
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong("checked", 0) in 0L until 3600000L) return@LaunchedEffect
        if (manual) status = "Checking for updates…"
        try {
            val found = withContext(Dispatchers.IO) {
                File(context.cacheDir, "updates").listFiles()?.filter { now - it.lastModified() > 86400000L }?.forEach { it.delete() }
                latest(context)
            }
            prefs.edit().putLong("checked", now).apply()
            release = found
            status = if (found == null && manual) "MotorPulse is up to date." else ""
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = if (manual) "Update check failed. Try again when online." else "" }
    }
    val item = release
    if (busy || (item == null && status.isEmpty())) return
    fun close() {
        job?.cancel()
        running = false
        release = null
        status = ""
        file = null
    }
    fun install(apk: File) {
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                status = "Allow installs from MotorPulse, then return and tap Install."
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Exception) { status = "Could not open the Android installer." }
    }
    AlertDialog(onDismissRequest = { if (!running) close() },
        title = { Text(if (item == null) "MotorPulse updates" else "MotorPulse update available") },
        text = {
            androidx.compose.foundation.layout.Column {
                if (item != null) Text(item.notes)
                if (status.isNotEmpty()) Text(status)
                if (running) {
                    if (progress < 0) LinearProgressIndicator()
                    else LinearProgressIndicator(progress = { progress })
                }
            }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text(if (running) "Cancel" else if (item == null) "Close" else "Update later") } },
        confirmButton = {
            if (item != null && !running) Button(onClick = {
                val ready = file
                if (ready != null && ready.exists()) install(ready)
                else {
                    running = true
                    progress = -1f
                    status = "Downloading and verifying…"
                    job = scope.launch {
                        try {
                            val apk = withContext(Dispatchers.IO) { download(context, item) { progress = it } }
                            file = apk
                            status = "Verified. Tap Install to continue."
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "Download or verification failed. Update blocked. Try again." }
                        finally { running = false }
                    }
                }
            }) { Text(if (file == null) "Update now" else "Install") }
        })
}

@Composable
internal fun MotorPulseIntro(dark: Boolean) {
    Surface(modifier = Modifier.fillMaxSize(), color = if (dark) Color(0xFF081827) else Color(0xFFF3FAF7)) {
        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
            Icon(androidx.compose.ui.res.painterResource(R.drawable.motorpulse_mark), null,
                modifier = Modifier.size(216.dp), tint = if (dark) Color(0xFF20E6D5) else Color(0xFF006A55))
            Text("MotorPulse", modifier = Modifier.offset(y = 66.dp),
                color = if (dark) Color.White else Color(0xFF006A55),
                fontSize = 30.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}
