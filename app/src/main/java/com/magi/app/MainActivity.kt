package com.magi.app

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import com.magi.app.ui.MagiApp
import com.magi.app.ui.CornerMetrics

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // [3.552.0 起動診断] 前回が画面未到達／例外記録ありなら、Compose の前に素の View で診断を出す。
        MagiStartupGuard.installExceptionHandler(this)
        val prev = MagiStartupGuard.readPrevious(this)
        if (savedInstanceState == null && prev.needsDiagnostic) {
            showStartupDiagnostic(prev)
            return
        }
        startCompose()
    }

    private fun showStartupDiagnostic(prev: MagiStartupGuard.Previous) {
        val pad = (16 * resources.displayMetrics.density).toInt()
        // ローカル名を text にすると Button.apply 内の `text =` がこの変数を指す（CI run 1075 で踏んだ）。
        val message = TextView(this).apply {
            text = MagiStartupGuard.diagnosticText(this@MainActivity, prev)
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        val button = Button(this).apply {
            text = "そのまま起動"
            setOnClickListener {
                MagiStartupGuard.clear(this@MainActivity)
                startCompose()
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(message)
            addView(button)
        }
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun startCompose() {
        MagiStartupGuard.markStage(this, MagiStartupGuard.STAGE_ACTIVITY)
        setContent {
            // [3.552.0 起動診断] 最初の合成で composition、MagiApp が組み上がった後で ui を記録する。
            SideEffect { MagiStartupGuard.markStage(this@MainActivity, MagiStartupGuard.STAGE_COMPOSITION) }
            LaunchedEffect(Unit) { MagiStartupGuard.markStage(this@MainActivity, MagiStartupGuard.STAGE_UI) }
            // [リデザイン B段 手順15] 配色は明 1 つ（2026-12-22 利用者決定で D8 の UD 固定を解除）。自動/明/暗の選択は無い。
            //   明るい地＝ステータスバー/ナビバーは暗アイコン。
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = true
                controller.isAppearanceLightNavigationBars = true
            }
            MagiTheme(3) {
                Surface(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .consumeWindowInsets(WindowInsets.safeDrawing),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    MagiApp()
                }
            }
        }
    }
}

/**
 * [3.386.0] `private` → `internal`。会話バブルの展開先（`BubbleActivity`）が素の `MaterialTheme` を
 * 使っており、本体の配色から**バブルだけ外れて** M3 既定の
 * mauve/pink が出ていた。同じテーマを共有するため可視性を上げる（呼出は本アプリ内の2箇所のみ）。
 */
@Composable
internal fun MagiTheme(mode: Int = 0, content: @Composable () -> Unit) {
    // [リデザイン B段 手順15 / 2026-12-22 利用者決定で D8（UD 固定）を解除] 配色は「しずかな紙面」の明 1 つ。
    //   紙色の地（background）に白いカード（surface・surfaceContainer）を置き、主色はディープティール、文字は純黒でない濃インク。
    //   mode は呼び出しの形を保つためだけに残す（呼び出しは 3 の 2 箇所。3 も 0・1 も明）。端末の暗い設定には追従しない。
    //   暗は値の定義だけ＝mode=2 を渡す呼び出しは無い（暗の配線は別の決定）。
    //   検算（ui/A11y.kt の式）: 明は on* と地・onSurface/onSurfaceVariant/primary/error/tertiary/secondary と全ての面が 4.5:1 以上
    //   （最小 primary/surfaceContainerHighest 4.88）、outline と全ての面が 3:1 以上（最小 3.57）。
    //   outlineVariant は装飾の区切りだけ（白地 1.29:1）＝意味のある枠・印には outline を使う。
    val light = lightColorScheme(
        primary = Color(0xFF0E6E63), onPrimary = Color(0xFFFFFFFF),           // 主操作: ディープティール
        primaryContainer = Color(0xFFD6EEEA), onPrimaryContainer = Color(0xFF00201C),
        secondary = Color(0xFF4A6360), onSecondary = Color(0xFFFFFFFF),       // 補助: スレートティール
        secondaryContainer = Color(0xFFE3EEEB), onSecondaryContainer = Color(0xFF05201C),
        tertiary = Color(0xFF2F6B3F), onTertiary = Color(0xFFFFFFFF),         // 成功: リーフグリーン
        tertiaryContainer = Color(0xFFD3EFD0), onTertiaryContainer = Color(0xFF002200),
        error = Color(0xFFB3261E), onError = Color(0xFFFFFFFF),               // 注意: 濃赤
        errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFF4F7F7), onBackground = Color(0xFF171D1C),     // 紙色の地＋濃インク（純黒不使用）
        surface = Color(0xFFFFFFFF), onSurface = Color(0xFF171D1C),
        surfaceVariant = Color(0xFFE8EEEC), onSurfaceVariant = Color(0xFF4A5553),
        surfaceTint = Color(0xFF0E6E63), scrim = Color(0xFF000000),
        surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFE0E7E4),
        surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF1F5F4),
        surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE8EEEC),
        surfaceContainerHighest = Color(0xFFE0E7E4),
        inverseSurface = Color(0xFF2B3231), inverseOnSurface = Color(0xFFECF2F0), inversePrimary = Color(0xFF86D6C9),
        outline = Color(0xFF6F7977), outlineVariant = Color(0xFFDDE4E2),
    )
    // 暗（定義のみ・未配線）。outline は仕様の #899391 が surfaceVariant と 2.95:1 だったため、3:1 を満たす最も近い #8B9593（3.02:1）にした。
    val colors = if (mode == 2) darkColorScheme(
        primary = Color(0xFF86D6C9), onPrimary = Color(0xFF00382F),
        primaryContainer = Color(0xFF005046), onPrimaryContainer = Color(0xFFA7F2E6),
        secondary = Color(0xFFB1CCC7), onSecondary = Color(0xFF1C3531),
        secondaryContainer = Color(0xFF334B47), onSecondaryContainer = Color(0xFFCDE8E3),
        tertiary = Color(0xFFA3D397), onTertiary = Color(0xFF10380D),
        tertiaryContainer = Color(0xFF26501F), onTertiaryContainer = Color(0xFFBFF0AF),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF0E1514), onBackground = Color(0xFFDDE4E1),
        surface = Color(0xFF161D1B), onSurface = Color(0xFFDDE4E1),
        surfaceVariant = Color(0xFF3F4947), onSurfaceVariant = Color(0xFFBEC9C6),
        surfaceTint = Color(0xFF86D6C9), scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF343B39), surfaceDim = Color(0xFF0E1514),
        surfaceContainerLowest = Color(0xFF161D1B), surfaceContainerLow = Color(0xFF161D1B),
        surfaceContainer = Color(0xFF1A211F), surfaceContainerHigh = Color(0xFF252B2A),
        surfaceContainerHighest = Color(0xFF2F3634),
        inverseSurface = Color(0xFFDDE4E1), inverseOnSurface = Color(0xFF2B3231), inversePrimary = Color(0xFF0E6E63),
        outline = Color(0xFF8B9593), outlineVariant = Color(0xFF3F4947),
    ) else light
    // 見出し大・本文静か・数値最大（添付テイスト）。spはシステム文字サイズ設定に追従。
    val t = Typography(
        // [リデザイン A段] 数値ヒーロー=displaySmall 40・画面名=headlineMedium 28（新設）・ダイアログ/シートの題=titleLarge 22。
        //   数値を担う 2 役（displaySmall・headlineSmall）は等幅数字（tnum）＝桁が変わっても幅が揺れない。
        displaySmall = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Bold, lineHeight = 46.sp, fontFeatureSettings = "tnum"),
        headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp),
        headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp, fontFeatureSettings = "tnum"),
        titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
        titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
        titleSmall = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp),
        // [判読性・全画面底上げ] 実機で「文字が小さい」との指摘を受け本文/ラベル層を +1sp 底上げ（最小tier=14sp）。
        //   密な表の折返しを避けるためこのとき見出し層は据え置いた（のちリデザイン A段で display・titleLarge・titleMedium 17→18 を上げた。titleSmall 以下は据え置き）。1箇所で全画面横断。
        bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
        bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
        bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        // labelSmall はチップ/凡例/補足/違反内訳の下限。11sp(Material既定)→13→14sp へ継続底上げ。
        labelSmall = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    )
    // [MAGI 角丸] 同心の角（CornerMetrics）: 入力・カードの中の面=10dp、カード・一覧の入れ物=26dp（=10+余白16）、シート=28dp。
    //   melta-ui: 角丸は tier で一貫（任意値禁止）。
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(CornerMetrics.INNER_DP.dp),
        small = RoundedCornerShape(CornerMetrics.INNER_DP.dp),
        medium = RoundedCornerShape(CornerMetrics.CARD_DP.dp),
        large = RoundedCornerShape(18.dp),
        extraLarge = RoundedCornerShape(CornerMetrics.SHEET_DP.dp),
    )
    MaterialTheme(colorScheme = colors, typography = t, shapes = shapes, content = content)
}
