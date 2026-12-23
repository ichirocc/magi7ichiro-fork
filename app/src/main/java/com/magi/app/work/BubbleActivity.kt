package com.magi.app.work

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
// isLaunchedFromBubble: Activity API 31+ (minSdk 36)
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magi.app.MagiTheme

/**
 * 会話バブル展開ビュー。
 * OptimizationRepository の進捗／結果を購読する表示専用画面。
 */
class BubbleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // [3.386.0] 素の MaterialTheme だと M3 既定色が出て、このバブル画面だけ本体の配色から外れる。
            //   MainActivity と同じ MagiTheme(3) を共有する（リデザイン B段 手順15 以降は明の配色）。
            MagiTheme(3) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    BubbleContent(
                        fromBubble = isLaunchedFromBubble,
                        onDismissBubble = {
                            BubbleSupport.clear(this)
                            finish()
                        },
                    )
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun BubbleContent(
    fromBubble: Boolean,
    onDismissBubble: () -> Unit,
) {
    val running by OptimizationRepository.running.collectAsStateWithLifecycle()
    val progress by OptimizationRepository.progress.collectAsStateWithLifecycle()
    val result by OptimizationRepository.result.collectAsStateWithLifecycle()
    val failure by OptimizationRepository.failure.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("勤務表づくり", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        if (fromBubble) {
            Text("バブル表示中", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val r = result
        val p = progress
        when (bubbleStage(running, p != null, r != null, failure != null)) {
            BubbleStage.Done -> if (r != null) {
                Text(
                    if (r.report.hard == 0) "設定した必須条件を満たしています。配布前の確認に進んでください"
                    else "必須違反 ${r.report.hard}件",
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text("違反の合計 ${r.report.total}件")
                TextButton(onClick = onDismissBubble) { Text("閉じる") }
            }
            BubbleStage.Running -> if (p != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("勤務表をつくっています ・ 経過 ${fmtElapsed(p.elapsedMs)}")
                Text("違反 ${p.total}（必須 ${p.hard}）")
            }
            BubbleStage.Starting -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("勤務表をつくり始めています…")
            }
            BubbleStage.Failed -> {
                Text("勤務表をつくれませんでした", fontSize = 16.sp)
                failure?.second?.let { Text(it) }
                TextButton(onClick = onDismissBubble) { Text("閉じる") }
            }
            BubbleStage.Ended -> {
                Text("勤務表づくりは終わりました。結果はアプリの画面で見られます")
                TextButton(onClick = onDismissBubble) { Text("閉じる") }
            }
            BubbleStage.Idle -> Text("待機中…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fmtElapsed(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
