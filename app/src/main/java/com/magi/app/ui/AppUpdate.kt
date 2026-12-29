package com.magi.app.ui

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

enum class UpdateStage { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, INSTALLING, FAILED }

data class AppUpdateState(
    val current: String = "",
    /** 固定の鍵で署名した APK か（デバッグ鍵の APK は、次の版を上書きで入れられない＝更新の対象外）。 */
    val supported: Boolean = false,
    val autoCheck: Boolean = true,
    val stage: UpdateStage = UpdateStage.IDLE,
    val percent: Int = 0,
    val release: AppRelease? = null,
    val text: String = "",
    val dismissed: Boolean = false,
) {
    val working get() = stage == UpdateStage.CHECKING || stage == UpdateStage.DOWNLOADING || stage == UpdateStage.INSTALLING
}

/**
 * アプリの更新。GitHub Releases の最新版を調べ、APK を cacheDir へ落として SHA-256 と署名を照合し、端末の
 * インストールの確認を開く。勤務表などのデータは送らない。
 */
class AppUpdateViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    private val dir = File(app.cacheDir, "updates")
    private val action = "${app.packageName}.UPDATE_STATUS"
    private val _state = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val installStatus = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onInstallStatus(intent)
    }

    init {
        ContextCompat.registerReceiver(app, installStatus, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val own = runCatching { app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
        _state.value = AppUpdateState(
            current = own?.versionName ?: "不明",
            supported = own != null && signers(own).let { it.isNotEmpty() && it.none(::isDebugCert) },
            autoCheck = prefs.getBoolean(KEY_AUTO, true),
        )
        if (_state.value.autoCheck) check()
    }

    override fun onCleared() { ctx.unregisterReceiver(installStatus) }

    fun setAutoCheck(on: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, on).apply()
        _state.update { it.copy(autoCheck = on) }
    }

    fun dismiss() = _state.update { it.copy(dismissed = true) }

    /** 新しい版があるか調べる。閉じた知らせも、見つかればもう一度出す。 */
    fun check() {
        val s = _state.value
        if (!s.supported || s.working) return
        _state.update { it.copy(stage = UpdateStage.CHECKING, text = "新しい版があるか調べています…", dismissed = false) }
        viewModelScope.launch {
            val latest = try {
                withContext(Dispatchers.IO) { parseLatestRelease(fetchText(UPDATE_LATEST_URL)) }
            } catch (e: IOException) {
                Log.w(TAG, "check", e)
                fail("新しい版を調べられませんでした。インターネットにつながっているか確かめてください")
                return@launch
            }
            when {
                latest == null -> { _state.update { it.copy(release = null) }; fail("新しい版の情報を読めませんでした。時間をおいて、もう一度お試しください") }
                isNewerVersion(latest.version, s.current) ->
                    _state.update { it.copy(release = latest, stage = UpdateStage.AVAILABLE, text = "新しい版 ${latest.version} があります") }
                else -> {
                    _state.update { it.copy(release = null, stage = UpdateStage.UP_TO_DATE, text = "最新の版です") }
                    withContext(Dispatchers.IO) { dir.deleteRecursively() }
                }
            }
        }
    }

    /** 落として照合し、[ready]（作成中でなく、今の勤務表を保存できたか）が真のときだけインストールの確認へ進む。 */
    fun update(ready: () -> String?) {
        val r = _state.value.release ?: return
        if (_state.value.working) return
        _state.update { it.copy(stage = UpdateStage.DOWNLOADING, percent = 0, text = "新しい版 ${r.version} をダウンロードしています…") }
        viewModelScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { fetchApk(r) }
                val problem = when {
                    apk == null -> "ダウンロードしたファイルが公開されたものと一致しません。もう一度お試しください"
                    !withContext(Dispatchers.IO) { sameSigner(apk) } -> "新しい版の署名が今のアプリと違うので、更新を止めました。データを保存してから、入れ直しが必要です"
                    else -> ready()
                }
                if (apk == null || problem != null) { fail(problem.orEmpty()); return@launch }
                _state.update { it.copy(stage = UpdateStage.INSTALLING, text = "端末の確認画面で「更新」を押してください") }
                withContext(Dispatchers.IO) { install(apk) }
            } catch (e: DownloadException) {
                Log.w(TAG, "download", e)
                fail("ダウンロードが途中で止まりました。インターネットにつながっているか確かめてください")
            } catch (e: IOException) {
                Log.w(TAG, "save", e)
                fail("新しい版を保存できませんでした。端末の空き容量を確かめてください")
            } catch (e: SecurityException) {
                Log.w(TAG, "install", e)
                fail("端末の設定で、アプリの更新が止められています")
            }
        }
    }

    private fun fail(text: String) = _state.update { it.copy(stage = UpdateStage.FAILED, text = text) }

    private class DownloadException(cause: IOException) : IOException(cause)

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "MagiShiftOptimizer")
    }

    private fun fetchText(url: String): String {
        val c = open(url)
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    /** 大きさと SHA-256 が合った APK。合わなければ null。 */
    private fun fetchApk(r: AppRelease): File? {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("mkdirs $dir")
        val apk = File(dir, r.fileName)
        dir.listFiles()?.forEach { if (it != apk) it.delete() }
        if (apk.exists() && matches(apk, r)) return apk
        val part = File(dir, r.fileName + ".part")
        val c = open(r.url)
        try {
            // 通信の失敗と保存の失敗で直し方が違うので、読む側の例外だけ分ける。
            val src = try { if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}") else c.inputStream } catch (e: IOException) { throw DownloadException(e) }
            src.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(128 * 1024)
                    var total = 0L
                    while (total <= r.size) {
                        val n = try { input.read(buf) } catch (e: IOException) { throw DownloadException(e) }
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        val pct = (100 * total / r.size).toInt().coerceAtMost(100)
                        if (pct > _state.value.percent) _state.update { it.copy(percent = pct) }
                    }
                }
            }
        } finally { c.disconnect() }
        if (!matches(part, r)) { part.delete(); return null }
        apk.delete()
        if (!part.renameTo(apk)) throw IOException("rename $part")
        return apk
    }

    private fun matches(f: File, r: AppRelease): Boolean {
        if (f.length() != r.size) return false
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val buf = ByteArray(128 * 1024); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) } == r.sha256
    }

    private fun signers(p: PackageInfo): List<X509Certificate> {
        val cf = CertificateFactory.getInstance("X.509")
        return p.signingInfo?.apkContentsSigners.orEmpty().map { cf.generateCertificate(ByteArrayInputStream(it.toByteArray())) as X509Certificate }
    }

    private fun isDebugCert(c: X509Certificate) = c.subjectX500Principal.name.contains("CN=Android Debug")

    private fun sameSigner(apk: File): Boolean {
        val pm = ctx.packageManager
        val next = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
        val own = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        return next.packageName == ctx.packageName && signers(next).let { it.isNotEmpty() && it.toSet() == signers(own).toSet() }
    }

    private fun install(apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName); setSize(apk.length()) }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                // 結果と確認画面の Intent を端末が書き込むので、書き換えられる PendingIntent が要る。
                val done = PendingIntent.getBroadcast(ctx, id, Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(done.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun onInstallStatus(intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null || runCatching { ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) fail("端末の確認画面を開けませんでした。もう一度お試しください")
            }
            PackageInstaller.STATUS_SUCCESS -> {}   // 入れ替わるとこのプロセスは終わる
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                _state.update { it.copy(stage = UpdateStage.AVAILABLE, text = "更新を取りやめました。新しい版 ${it.release?.version.orEmpty()} はいつでも入れられます") }
            else -> {
                Log.w(TAG, "status=$status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                fail(when (status) {
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "端末の空き容量が足りないので、更新できませんでした"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "端末の設定で、アプリの更新が止められています"
                    else -> "更新できませんでした。今の版はそのまま使えます"
                })
            }
        }
    }

    private companion object {
        const val TAG = "MagiUpdate"
        const val KEY_AUTO = "auto_check"
    }
}

/** 今月タブの知らせ。新しい版が見つかったときだけ出す。 */
@Composable
internal fun AppUpdateBanner(s: AppUpdateState, busy: Boolean, onUpdate: () -> Unit, onDismiss: () -> Unit) {
    val r = s.release ?: return
    if (s.dismissed) return
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("新しい版 ${r.version}", style = MaterialTheme.typography.titleMedium)
            Text(if (s.stage == UpdateStage.AVAILABLE && busy) "作成が終わると更新できます。" else appUpdateLine(s),
                style = MaterialTheme.typography.bodyMedium, color = if (s.stage == UpdateStage.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MagiOutlinedButton(onClick = onUpdate, enabled = !busy && !s.working, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("更新する") }
                MagiTextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("あとで") }
            }
        }
    }
}

private fun appUpdateLine(s: AppUpdateState) = if (s.stage == UpdateStage.DOWNLOADING) "${s.text} ${s.percent}%" else s.text

/** 設定タブの「アプリの更新」。 */
@Composable
internal fun AppUpdateCard(s: AppUpdateState, busy: Boolean, onCheck: () -> Unit, onUpdate: () -> Unit, onAuto: (Boolean) -> Unit) {
    val footer = if (s.supported) "公開元（GitHub）に最新の版の番号を聞きます。勤務表や職員のデータは送りません。"
        else "このアプリは試し用の署名なので、更新を調べません。固定の署名の版に入れ直すと使えます。"
    MagiGroup("アプリの更新", footer = footer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("今の版 ${s.current}", style = MaterialTheme.typography.bodyLarge)
            if (s.text.isNotEmpty()) Text(appUpdateLine(s), style = MaterialTheme.typography.bodyMedium,
                color = if (s.stage == UpdateStage.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = s.supported && s.autoCheck, enabled = s.supported, role = Role.Switch, onValueChange = onAuto).semantics(mergeDescendants = true) {}) {
                Switch(checked = s.supported && s.autoCheck, onCheckedChange = null, enabled = s.supported)
                Spacer(Modifier.width(8.dp))
                Text("アプリを開いたときに調べる", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (s.release != null) MagiOutlinedButton(onClick = onUpdate, enabled = !busy && !s.working, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("更新する") }
            else MagiOutlinedButton(onClick = onCheck, enabled = s.supported && !s.working, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("新しい版を調べる") }
        }
    }
}
