package com.magi.app.ui

// つくり終わったあとの自動の試算の、画面も端末も要らない部分（本体は MagiViewModelAutoTrials.kt）。

/** 全部合わせた持ち時間。超えたら、試し終えた分だけを残して止める（電池と発熱）。 */
internal const val AUTO_TRIALS_MAX_MS = 180_000L

/** 自動の試算を始めない・続けない理由。無ければ null。 */
internal fun autoTrialsBlock(powerSave: Boolean, hot: Boolean, visible: Boolean, usedMs: Long): String? = when {
    !visible -> "アプリが画面にない"
    powerSave -> "省電力モード"
    hot -> "端末が熱い"
    usedMs >= AUTO_TRIALS_MAX_MS -> "${AUTO_TRIALS_MAX_MS / 1000}秒たった"
    else -> null
}

/** 終わりの操作ログ 1 行。 */
internal fun autoTrialsLog(seconds: Long, ran: List<String>, why: String?): String =
    "自動の試算 終了 ${seconds}秒: ${ran.joinToString("・").ifEmpty { "なし" }}" + (why?.let { "（途中で止めた: $it）" } ?: "")
