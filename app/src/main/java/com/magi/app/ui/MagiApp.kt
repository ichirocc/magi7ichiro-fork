package com.magi.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import java.time.LocalDate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.magi.app.v6.toIntArray2D
import com.magi.app.v6.cachedProblem
import com.magi.app.v6.V6PortReport
import com.magi.app.v6.V6Algorithm
import com.magi.app.v6.CoverageVerdict
import com.magi.app.v6.MirrorKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/**
 * CSVのバイト列を文字列へ復号する。妥当な UTF-8 ならそれを採用し、そうでなければ日本の Excel CSV で
 * 一般的な CP932(Shift-JIS) とみなす。先頭の BOM は除去する。これにより Shift-JIS の勤務表CSVが
 * 文字化けせず取り込める（UTF-8 として bytes を読むと壊れていた）。
 */

/**
 * [3.410.0/UI-01] SAF で選ばれたファイルを**上限つき**で読む。
 *
 * 旧: `openInputStream(uri).use { it.readBytes() }` は上限が無く、大きなファイルを選ばれると
 * その場でヒープを食い尽くしてプロセスが落ちた（利用者から見れば「開いたら落ちた」で理由が出ない）。
 * このアプリが扱うのは職員30名×31日ぶんの JSON/CSV で、実データは数十KB。32MiB は桁で余裕がある。
 * 超えたら**読み切らずに**中断して理由を返す（読み切ってから判定すると OOM を防げない）。
 */
private const val MAX_IMPORT_BYTES = 32L * 1024 * 1024

private fun java.io.InputStream.readAtMost(limit: Long = MAX_IMPORT_BYTES): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = read(buf)
        if (n < 0) break
        total += n
        if (total > limit) throw java.io.IOException("ファイルが大きすぎます（${limit / 1024 / 1024}MB まで）")
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

internal fun decodeCsvBytes(bytes: ByteArray): String {
    val utf8 = runCatching {
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()
    val text = utf8 ?: runCatching { String(bytes, charset("MS932")) }.getOrElse { String(bytes, Charsets.UTF_8) }
    return text.removePrefix("﻿")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MagiApp(vm: MagiViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    // [3.481.0 勤務表タブ再設計] 週送り/違反ナビの共有状態（Scaffold 下部バー ⇄ ScheduleGrid）と、
    //   日ヘッダ固定に使う縦スクロールのビューポート上端（root座標px。未測定=-1）。
    val schedNav = rememberScheduleNavState()
    var viewportTopPx by remember { mutableFloatStateOf(-1f) }
    // [保存] バックグラウンド遷移(ON_STOP/ON_PAUSE)で保留中の編集を即時永続化する。
    //   制約編集などはデバウンス保存のため、即背景化→プロセス破棄だと失われ得る。その保険。
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, vm) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP ||
                event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                vm.saveNow()
            }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) vm.onAppBackgrounded(activity?.isChangingConfigurations == true)   // [#34]
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) vm.onAppForegrounded()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // [Web反映/Wake Lock] 最適化(前景)中は画面を消灯させない＝計算の中断・ライブ表示の停止を防ぐ。
    val rootView = androidx.compose.ui.platform.LocalView.current
    // 勤務表の画像を端末内の AI で読む間も消さない（AI は前面にいる間だけ使える）。書くのはここだけ（2 か所で書くと、画面を回したときに後から配られる方が消してしまう）。
    val runAwake = ui.keepScreenOn
    LaunchedEffect(runAwake) { vm.aiImage.collect { rootView.keepScreenOn = runAwake || it?.progress != null } }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val magiHaptic = rememberMagiHaptics()
    var editingCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var tourActive by remember { mutableStateOf(false) }   // 「必須違反を順に見る」の巡回中
    var tourAt by remember { mutableIntStateOf(0) }         // 巡回の何件目か（違反単位、`hardViolationItems`）。[tourBase] での添字
    var tourBase by remember { mutableStateOf<List<TourItem>>(emptyList()) }   // tourAt を決めたときの一覧（作り直しへの追従は tourCursor）
    val tourItems = remember(ui.violationCellFamilies, ui.schedule, ui.display) {
        val st = vm.state
        ui.display?.takeIf { it.freshFor(ui) }?.tourItems
            ?: if (st == null || ui.schedule.isEmpty()) emptyList() else hardViolationItems(st, cachedProblem(st), ui.schedule.toIntArray2D(), ui.violationCellFamilies)
    }
    val tour = remember(tourBase, tourAt, tourItems) { tourCursor(tourBase, tourAt, tourItems) }
    var sheetMode by remember { mutableIntStateOf(0) }      // セル編集シートの 割当(0)／希望(1)。ぶつかっている希望の行からは希望で開く
    var sheetPx by remember { mutableFloatStateOf(0f) }
    var gridTopInContent by remember { mutableIntStateOf(-1) }   // 勤務表グリッドの上端（タブ本体のスクロール内容座標 px）
    var gridHInContent by remember { mutableIntStateOf(0) }      // 勤務表グリッドの高さ（px）。週送りで画面外のグリッドへ戻す判定に使う
    var prevTab by remember { mutableIntStateOf(-1) }
    // [3.718.0] 下のパネルの問題一覧（セルを開いていれば編集が優先＝`panelModeOf`）と、一覧の行で選んだセル（表をそのセルへ送って強調する）。
    var problemList by remember { mutableStateOf(false) }
    var listFocus by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var listPick by remember { mutableStateOf<Int?>(null) }   // [3.720.0] 問題一覧で押した行（同じマスの別の行と分ける）
    var listPickFamily by remember { mutableStateOf<String?>(null) }   // [3.721.1] その行の族（作り直し後の行番号ずれを補う）
    var sheetExpanded by remember { mutableStateOf(false) }   // セル編集シートの全体表示（既定＝ちら見。希望の説明はちら見に出ないので、希望の行からは全体で開く）
    var oneHand by rememberSaveable { mutableStateOf(false) }
    var proMode by rememberSaveable { mutableStateOf(false) }   // [プロ編集] 表示モード（false=かんたん / true=プロ）
    // [通常セルの枠線] 違反の無いセルにも「分離」用の1dp輪郭を付けていた(3.397.0)が、常時表示は格子が
    //   線で埋まって見づらいという声を受け選択式に。既定は非表示＝違反枠（実線/破線/角マーク）だけが目立つ。
    var plainCellBorder by rememberSaveable { mutableStateOf(false) }
    var leftHand by rememberSaveable { mutableStateOf(false) }   // セル編集シートの左右（既定＝右手）
    var editScope by rememberSaveable { mutableStateOf(0) }   // [入口4分割] 編集タブ: 0=月次条件 / 1=職員管理 / 2=年間マスター
    // [下流→上流ディープリンク] 要確認一覧「設定で直す」→ 該当職員/シフトを事前選択して開く（-1=無し・消費で戻す）。
    var deepLinkWishStaff by rememberSaveable { mutableStateOf(-1) }
    var deepLinkNeedShift by rememberSaveable { mutableStateOf(-1) }
    // [UX監査#1] 年間マスターの節（CollapsibleSection）への誘導先。C1頭打ち/ピン影響カードは
    //   「個人の回数を見直す」導線なので③(yr_count)を対象に強制展開する。
    var deepLinkEditSection by rememberSaveable { mutableStateOf<String?>(null) }
    // CountsCard(③回数)のセルタップシート開閉。カード側でなく Root が持つ＝編集のたびに閉じない。
    var countsSheetCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // [3.646.0 L01] 診断が指した日。希望（職員）か必要人数（シフト）の着地と一緒に使い、カレンダーでその日を選んだ状態で開く。
    var deepLinkDay by rememberSaveable { mutableIntStateOf(-1) }
    // [3.646.0 U02] 希望・必要人数の入力途中（職員／シフトと選択日）はタブを離れても残す（保存済みのデータとは別）。
    //   [3.650.0] 職員・シフトは名前（記号）でも持ち、並び替え・削除・月の移動のあとは引き直すか消す（resolvePick）。
    val editPickSaver = listSaver<EditPick, Any>(
        save = { listOf(it.index, it.key ?: "", ArrayList(it.days.sorted()), it.period, it.roster) },
        restore = { l -> @Suppress("UNCHECKED_CAST") EditPick(l[0] as Int, (l[1] as String).ifEmpty { null }, (l[2] as List<Int>).toSet(), l[3] as String, l[4] as Int) },
    )
    var wishPick by rememberSaveable(stateSaver = editPickSaver) { mutableStateOf(EditPick()) }
    var needPick by rememberSaveable(stateSaver = editPickSaver) { mutableStateOf(EditPick()) }
    // [3.646.0 L03] 編集タブへ着地した呼出元（元の確認へ戻る）。自分でタブを替えたら消える。
    var editReturn by remember { mutableStateOf<EditReturn?>(null) }
    var wishConfirm by remember { mutableStateOf(0) } // >0: 担当外件数の確認ダイアログ表示
    var rosterCsvChoice by remember { mutableStateOf<String?>(null) } // !=null: 勤務表/希望 取込選択ダイアログ
    var pendingCsvImport by remember { mutableStateOf<String?>(null) } // !=null: 取込種別の選択ダイアログ
    // [UX監査#3] 「データ全体（新規）」取込直後は担当可否が全ON・必要人数/制約が空のまま＝すぐ最適化すると
    //   本番と違う性質の解になる。ホームへ次の一手を1枚出す（InterruptedBannerと同型の使い捨て案内）。
    var showImportGuidance by rememberSaveable { mutableStateOf(false) }
    var pendingExportKind by remember { mutableStateOf<String?>(null) } // staff/wishes/cons: コンポーネント別出力
    var guidedFix by remember { mutableStateOf(false) }              // [operator_ux §5] 「なおし方を見る」対話
    var relaxFrom by remember { mutableStateOf<Pair<Int, Int>?>(null) } // [S6] セルから開いたとき、確定後に選び直すセル
    var preDist by remember { mutableStateOf(false) }                // [仕様 §10] 配布前確認
    var wishConflicts by remember { mutableStateOf(false) }          // [思考誘導S3] ぶつかっている希望の一覧
    // [3.707.0 3a-4] 月次条件の見出しから希望・必要人数のカードへ寄せるだけの鍵（deepLink と違い選んだ日を消さない＝U02）。
    var wishScrollKey by remember { mutableStateOf(0) }
    var needScrollKey by remember { mutableStateOf(0) }
    // [3.707.0 3a-3] 結果のあとに編集タブで条件を変えたか（セッションの中だけ。作成を始めたら戻す）。
    var condEdited by remember { mutableStateOf(false) }

    // [Root] 画面から上がってきた操作の入口。可否は MagiArbiter が決め、通ったものだけが鎖へ流れる。
    //   配下の Composable は vm を知らず、この onEvent へ MagiEvent を渡すだけ。
    var exportRequest by remember { mutableStateOf<MagiEvent.ExportKind?>(null) }
    val mediator = remember(vm) {
        MagiMediator(
            phaseOf = { vm.currentPhase() },
            handlers = magiHandlers(vm) { kind -> exportRequest = kind },
            onReject = { _, r -> vm.rejectFromMediator(r) },
        )
    }
    val onEvent: (MagiEvent) -> Unit = { mediator.dispatch(it) }
    val onEditEvent: (MagiEvent) -> Unit = { e -> if (e is MagiEvent.Condition || e is MagiEvent.Structure) condEdited = true; onEvent(e) }
    LaunchedEffect(ui.running) { if (ui.running) condEdited = false }
    // 代行役（AX）: 作成の直後に必須違反が残っていれば、勤務の変更だけを自動で当てる（条件と未見の盤面かは VM が判定）。
    LaunchedEffect(ui.running, ui.engineRan, ui.bestHard, ui.checkRev, ui.agentCue) { vm.maybeRunAgent() }
    // 制約エディタが描くのに要るものを Root で 1 度だけ組み立てる（画面から vm への問い合わせを無くす）。
    val constraintsView = remember(ui) { constraintsViewOf(vm.state) }
    val ws1View = remember(ui) { vm.ws1() }
    val conditionsView = remember(ui) { vm.conditionsView() }
    // conditionsView ごとに作る＝勤務表の希望バッジがこれをキーに作り直される（担当可否の Undo でも）。
    val canDoShift = remember(conditionsView) { { i: Int, k: Int -> k in conditionsView.allowedShiftsFor(i) } }

    val openJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                // [3.400.0] 旧: `.getOrNull()` で失敗を握り潰し `if (text != null)` に else が無かった＝
                //   読めなくても画面もログも無反応で、押せていないのか読めなかったのか区別できなかった。
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use {
                            it.readAtMost().toString(Charsets.UTF_8)
                        }
                    }
                }
                val text = r.getOrNull()
                if (text != null) vm.load(text)
                else vm.notifyOpenFailure(r, "ファイル")
            }
        }
    }

    val openCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use { decodeCsvBytes(it.readAtMost()) }
                    }
                }
                val text = r.getOrNull()
                if (text != null) {
                    // 取込種別はオペレーターが選択する（自動判定しない）。
                    pendingCsvImport = text
                } else vm.notifyOpenFailure(r, "CSV")
            }
        }
    }

    val saveJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                // 盤面と設定は main で固定し、文字列化だけを別スレッドへ（編集・読込と重なっても同じ世代を書く）。
                val export = vm.exportJsonDeferred()
                val json = export?.let { withContext(Dispatchers.Default) { it() } }
                if (json != null) {
                    // [3.400.0] 旧: runCatching の戻り値を捨てていた＝成功も失敗も画面に何も出ない。
                    //   CreateDocument は callback の前に SAF がファイルを実体化するので、書き込みが落ちると
                    //   **0バイトのファイルだけが残る**＝保存できたと信じて元データを捨てうる。
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                                ?: throw java.io.FileNotFoundException("書き込み先を開けません")
                        }
                    }
                    vm.notifySave(r, "データ")
                } else vm.notify("保存するデータがありません。データを開くか新しくつくると保存できます", "W")
            }
        }
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val build = vm.exportCsvDeferred()
                val csv = build?.let { withContext(Dispatchers.Default) { it() } }
                if (csv != null) {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(uri)?.use {
                                // UTF-8 BOM を付与。日本の Excel は BOM 無し UTF-8 を CP932 と誤読し文字化けするため、
                                // BOM(EF BB BF) を先頭に書いて Unicode(UTF-8) と認識させる。取込側は removePrefix で BOM 除去済。
                                it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                                it.write(csv.toByteArray(Charsets.UTF_8))
                            } ?: throw java.io.FileNotFoundException("書き込み先を開けません")
                        }
                    }
                    vm.notifySave(r, "勤務表CSV")
                    if (csvExportReopensPreDist(r.isSuccess)) preDist = true
                } else vm.notify("書き出す勤務表がありません。データを開いて勤務表をつくると書き出せます", "W")
            }
        }
    }

    val saveComponentCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val kind = pendingExportKind; pendingExportKind = null
        if (uri != null && kind != null) {
            scope.launch {
                val csv = withContext(Dispatchers.Default) {
                    when (kind) {
                        "staff" -> vm.exportStaffCsv()
                        "wishes" -> vm.exportWishesCsv()
                        "cons" -> vm.exportConstraintsCsv()
                        "colors" -> vm.exportShiftColorsCsv()
                        else -> null
                    }
                }
                val label = when (kind) { "staff" -> "職員CSV"; "wishes" -> "希望CSV"; "colors" -> "シフト色CSV"; else -> "制約CSV" }
                if (csv != null) {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(uri)?.use {
                                it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                                it.write(csv.toByteArray(Charsets.UTF_8))
                            } ?: throw java.io.FileNotFoundException("書き込み先を開けません")
                        }
                    }
                    vm.notifySave(r, label)
                } else vm.notify("${label}に書き出す内容がありません。データを開くと書き出せます", "W")
            }
        }
    }

    val saveLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.Default) { vm.exportLogs() }
                if (text != null) {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                                ?: throw java.io.FileNotFoundException("書き込み先を開けません")
                        }
                    }
                    vm.notifySave(r, "ログ")
                } else vm.notify("書き出すログがありません。勤務表をつくるなどの操作をするとログが残ります", "W")
            }
        }
    }

    val saveLogJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.Default) { vm.exportLogsJson() }
                if (text != null) {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                                ?: throw java.io.FileNotFoundException("書き込み先を開けません")
                        }
                    }
                    vm.notifySave(r, "ログ(JSON)")
                } else vm.notify("書き出すログがありません。勤務表をつくるなどの操作をするとログが残ります", "W")
            }
        }
    }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* [監査A10] 権限ダイアログの解決後に開始（許可有無に関わらず計算は継続。許可時のみ前景・完了
           通知が見える）。既許可なら即時に結果が返るため遅延なし。 */
        vm.runInBackground()
    }
    val onBgOptimize: () -> Unit = {
        notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    // [Root] 書き出しだけは端末の保存先ダイアログが要るので、鎖の最後を Root が受ける。
    //   ハンドラ側は「どの種類か」を置くだけで、どう保存するかは知らない。
    LaunchedEffect(exportRequest) {
        val kind = exportRequest ?: return@LaunchedEffect
        exportRequest = null
        val stamp = System.currentTimeMillis()
        when (kind) {
            MagiEvent.ExportKind.Json -> saveJsonLauncher.launch("magi_state_$stamp.json")
            MagiEvent.ExportKind.Csv -> saveCsvLauncher.launch("magi_schedule_$stamp.csv")
            MagiEvent.ExportKind.StaffCsv -> { pendingExportKind = "staff"; saveComponentCsvLauncher.launch("magi_staff_$stamp.csv") }
            MagiEvent.ExportKind.WishesCsv -> { pendingExportKind = "wishes"; saveComponentCsvLauncher.launch("magi_wishes_$stamp.csv") }
            MagiEvent.ExportKind.ConstraintsCsv -> { pendingExportKind = "cons"; saveComponentCsvLauncher.launch("magi_constraints_$stamp.csv") }
            MagiEvent.ExportKind.ShiftColorsCsv -> { pendingExportKind = "colors"; saveComponentCsvLauncher.launch("magi_shift_colors_$stamp.csv") }
            MagiEvent.ExportKind.Logs -> saveLogLauncher.launch("magi_log_$stamp.txt")
            MagiEvent.ExportKind.LogsJson -> saveLogJsonLauncher.launch("magi_log_$stamp.json")
        }
    }

    var tab by rememberSaveable { mutableStateOf(0) }
    // セルのシートから来たときの戻り先（開いていたセル）。
    fun cellReturn(): EditReturn? = editingCell?.let { c ->
        EditReturn("${ui.staffNames.getOrNull(c.first) ?: "#${c.first}"} ${DayText.short(ui.startDate, c.second)} のセル", EditReturn.CELL, c)
    }
    // 印・セルのシートで手が見つからなかったときの次の一歩（希望＝月次条件の該当職員・日／設定＝年間マスターの節／必要人数＝月次条件のその日）。
    var tourRequest by remember { mutableStateOf(false) }
    var consultOpen by remember { mutableStateOf(false) }   // [3.714.0] 作成中に相談の行の「開く」で相談の一覧を出す
    LaunchedEffect(ui.running) { if (!ui.running) consultOpen = false }   // 作成が終わったら畳む（次の作成中はまた 1 行から）
    var dayJump by remember { mutableStateOf<Int?>(null) }   // 日の人員のシートの「その日の勤務を見る」（勤務表タブのその日の列へ）   // 変更を反映したあとの「残っている問題を見る」（巡回は下で定義する goTourItem で始める）
    val fixNav = remember(tourItems.size) { FixNav(
        onWishes = { s, d -> editReturn = cellReturn(); editingCell = null; if (s != null) deepLinkWishStaff = s; if (d != null) deepLinkDay = d; editScope = 0; tab = 2 },
        onSettings = { sec -> editReturn = cellReturn(); editingCell = null; editScope = 2; deepLinkEditSection = sec; tab = 2 },
        onNeed = { k, d -> editReturn = cellReturn()?.copy(problem = editReturnProblem(ui.coverageDiag?.shortfalls.orEmpty(), k, d)); editingCell = null; deepLinkNeedShift = k; deepLinkDay = d; editScope = 0; tab = 2 },
        onCell = { i, j -> tab = 1; editingCell = i to j; sheetMode = 0 },
        onTour = { tourRequest = true },
        tourCount = tourItems.size,   // 反映の帯の「（Nか所）」＝上部の札と同じ巡回の数（3.693.0、INV-07）
        onDay = { j -> dayJump = j },
    ) }
    // 設定の見直し（ホーム・分析タブ共通）の「設定へ」: 希望は月次条件、それ以外は年間マスターの該当節へ。種類が無いときも月次条件の先頭（前回の区分のままにしない）。
    val goEditForIssue: (com.magi.app.v6.IssueKind?) -> Unit = { kind ->
        tab = 2
        val sec = yearSectionForIssueKind(kind)
        if (sec != null) { editScope = 2; deepLinkEditSection = sec } else editScope = 0
    }
    // 縦スクロールはタブごと（別のタブの縦位置のまま開かない）。編集タブは区分ごと（区分を切り替えても途中から出ない）。
    val tabScrolls = List(5) { rememberScrollState() }
    // [3.648.0] 週送り・違反の日ナビはグリッドの操作。集計を読んでいる途中などグリッドが画面の外なら、押したときにグリッドの上端へ
    //   戻す（押しても何も変わらないように見える状態をなくす）。見えていれば縦は動かさない。
    fun revealGrid() {
        val top = gridTopInContent
        if (top < 0) return
        val sc = tabScrolls[1]
        val visible = top < sc.value + sc.viewportSize && top + gridHInContent > sc.value
        if (!visible) scope.launch { sc.animateScrollTo(top) }
    }
    val editScrolls = List(3) { rememberScrollState() }
    // 下部のタブは下へ送ると縮み、上へ戻すか先頭で広がる（iOS 26 のタブバーと同じ動き。ガラスは使わない＝UD の不透明）。
    var navCollapsed by remember { mutableStateOf(false) }
    // 読み上げ（TalkBack）を使っているときは縮めない（タブが見えなくなり、探す手間が増えるため。視覚弱点者対応 2026-10-24）。
    val navCtx = androidx.compose.ui.platform.LocalContext.current
    val touchExploring = remember(navCtx) {
        (navCtx.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true
    }
    val pageScroll = if (tab == 2) editScrolls[editScope.coerceIn(0, 2)] else tabScrolls[tab.coerceIn(0, 4)]
    LaunchedEffect(pageScroll) {
        var last = pageScroll.value
        snapshotFlow { pageScroll.value }.collect { v ->
            navCollapsed = !touchExploring && navCollapseNext(navCollapsed, last, v)
            last = v
        }
    }
    // [UX監査 中4] 「データを見直す」は診断の原因に対応する区分・節へ着地する。原因が分からない（null）ときは月次条件の先頭。
    val openEditLanding: (EditLanding?) -> Unit = { l ->
        tab = 2
        editingCell = null
        if (l != null) {
            editScope = l.scope
            l.section?.let { deepLinkEditSection = it }
            l.wishStaff?.let { deepLinkWishStaff = it }
            // [3.644.0] つくる前の確認から: 必要人数のシフトを先に選ぶ／回数のマス（職員×シフト）のシートを開いて着地する。
            l.needShift?.let { deepLinkNeedShift = it }
            l.countCell?.let { countsSheetCell = it }
            l.day?.let { deepLinkDay = it }
        } else {
            // 原因が分からないときの着地先は決め打ち＝月次条件の先頭（旧: 前回の区分・縦位置のまま。3.646.0 L04）。
            editScope = 0
            scope.launch { editScrolls[0].scrollTo(0) }
        }
    }
    /** 呼出元を覚えて着地する（編集タブの先頭に「元の確認へ戻る」を出す）。 */
    val openEditLandingFrom: (EditLanding?, EditReturn?) -> Unit = { l, r ->
        editReturn = r?.copy(problem = r.problem ?: editReturnProblem(ui.coverageDiag?.shortfalls.orEmpty(), l?.needShift, l?.day)); openEditLanding(l)
    }
    LaunchedEffect(tab) { if (tab != 2) editReturn = null; vm.logUi(OpLogText.UiOp.Tab(tab)) }   // [3.697.0] 画面の遷移を操作ログへ（同じタブの連続は VM が捨てる）
    // [3.697.0] 巡回の立ち上がり・立ち下がり（前・次ごとには出さない）。初回の false は開始が無いので VM が捨てる。
    LaunchedEffect(tourActive) { vm.logUi(if (tourActive) OpLogText.UiOp.TourStart(tourItems.size) else OpLogText.UiOp.TourEnd(tourAt)) }
    // [ジャンプ/Web試作の移植] 要確認一覧→勤務表タブの注目セル(i,j)。表示後に自動クリア（一時ハイライト）。
    var focusCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // [窓ハイライト③] 編集シートを開いている間、c1/c3/c3m の違反窓・連の範囲を薄枠で示す(閉じたら消す)。
    var focusRange by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    // 巡回の 1 件へ移る: 見出しの何件目か・セル・関連セルの強調をまとめて更新する（違反単位）。
    val goTourItem: (Int) -> Unit = { at ->
        tourItems.getOrNull(at)?.let { it ->
            tab = 1; tourActive = true; tourBase = tourItems; tourAt = at; editingCell = it.cell
            focusRange = Triple(it.staff, it.days.first(), it.days.last())
        }
    }
    // 問題一覧を開く（上部の札・「必須 N ▼」）。セルのシートは閉じ、パネルは一覧に（`nextPanelMode(OPEN_LIST)`）。
    val openProblemList: () -> Unit = { tab = 1; editingCell = null; tourActive = false; focusRange = null; sheetExpanded = false; problemList = true }
    val panelMode = panelModeOf(problemList, editingCell != null)
    val panelOpen = panelMode != PanelMode.CLOSED
    LaunchedEffect(dayJump) {
        val j = dayJump ?: return@LaunchedEffect
        dayJump = null; tab = 1; revealGrid()
        schedNav.navFlash = -1 to j
        schedNav.hScroll.animateScrollTo((j * schedNav.cellWpx).coerceAtLeast(0))
    }
    LaunchedEffect(tourRequest) { if (tourRequest) { tourRequest = false; if (tourItems.isNotEmpty()) goTourItem(0) else tab = 3 } }
    // [E7/3.459.0] 違反 種別フィルタ。旧: 勤務表タブ(1)のブロック内だけの局所状態だったが、分析タブの
    //   [3.471.0] 分析タブの統合カードは撤去したので、いまの共有先は勤務表タブのグリッド/集計のみ。初期=全ON。
    //   bitmask(Int)で rememberSaveable 保存（回転/プロセス復元で保持）。表示のみ・スコアリング不変。
    //   ビット i = vioBuckets[i] のON/OFF。
    var vioMask by rememberSaveable { mutableIntStateOf((1 shl vioBuckets.size) - 1) }
    val vioEnabled = remember(vioMask) {
        vioBuckets.filterIndexed { i, _ -> (vioMask shr i) and 1 == 1 }.map { it.key }.toSet()
    }
    // 勤務表タブの派生描画値。画面ごとに作り直さず、Root が 1 つ持って配る（違反フィルタに依存するので
    //   vioEnabled の後に置く）。
    val viewState = remember(ui, vioEnabled) { MagiViewState(ui, vioEnabled) }
    val onToggleVioBucket: (String) -> Unit = { key ->
        val i = vioBuckets.indexOfFirst { it.key == key }
        if (i >= 0) vioMask = vioMask xor (1 shl i)
    }
    val loadSample: () -> Unit = {
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val asset = runCatching { ctx.assets.open("sample_state_v6.json") }.getOrElse { ctx.assets.open("sample_state.json") }
                    asset.use { it.readBytes().toString(Charsets.UTF_8) }
                }
            }
            val text = r.getOrNull()
            if (text != null) vm.load(text) else vm.notifyOpenFailure(r, "見本データ")
        }
    }
    val openJson: () -> Unit = { openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }

    // [3.399.0] 操作の結果は Snackbar で出す。旧: `ui.message` を**スクロール内容の最下端**に置いた
    //   MessageBar 1枚だけで、①押した場所から遠く（長いカード列の下＝画面外のことが多い）
    //   ②`clearMessage()` は定義があるだけで呼び出しゼロ＝**一度出たら次の操作まで消えない**ので、
    //   下まで行くと無関係な古い結果が残っていた。Snackbar は押した場所の近く（下部バーの上）へ出て
    //   数秒で消える＝**イベントはSnackbar・状態は上部バッジと進捗行**、という役割分担になる。
    //   消えたあとも操作ログ（詳細設定＞ログ）に残るので読み返せる。
    val snackbarHostState = remember { SnackbarHostState() }
    var wasRunning by remember { mutableStateOf(ui.running) }
    LaunchedEffect(ui.running) {
        hapticForRunEnd(wasRunning, ui.running, failed = ui.messageIsError)?.let(magiHaptic)
        wasRunning = ui.running
    }
    // 操作の通知（「元に戻す」付き）は検査の進み具合と別のイベント。出ている間は通常の文言で置き換えない。
    var noticeShowingId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(ui.opNotice?.id) {
        val n = ui.opNotice ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        noticeShowingId = n.id
        try {
            val r = snackbarHostState.showSnackbar(n.text, actionLabel = if (n.undoable) "元に戻す" else null, duration = SnackbarDuration.Short)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.undoNotice(n)
        } finally {
            if (noticeShowingId == n.id) noticeShowingId = null
            vm.clearOpNotice(n.id)
        }
    }
    LaunchedEffect(ui.message) {
        val m = ui.message ?: return@LaunchedEffect
        if (!messageMayReplaceNotice(noticeShowingId != null, ui.messageIsError)) { vm.clearMessage(m); return@LaunchedEffect }
        snackbarHostState.currentSnackbarData?.dismiss()
        hapticForMessage(ui.messageIsError)?.let(magiHaptic)
        // [3.400.0] 失敗・拒否は長め（4秒だと120字級の失敗文を読み切る前に消える）。
        snackbarHostState.showSnackbar(m, duration = if (ui.messageIsError || ui.keptPrevious) SnackbarDuration.Long else SnackbarDuration.Short)
        vm.clearMessage(m)
    }

    // [勤務表の縦寸法] 下部バーの種別（勤務表タブは週送り＋元に戻す＋つくるを 1 本に、シートを開いている間は隠す）。
    val analysis = analysisSummary(ui, analysisFixResolved(ui))
    val editWish = remember(ui.wishes, ui.extBanned, ui.staffNames.size) { wishEntryCounts(ui.staffNames.size, ui.wishes.keys, ui.extBanned.keys) }
    val editHasConflicts = remember(ui) { !wishTrialCandidates(ui).isEmpty }
    val editPeriodNow = editPeriod(ui.startDate, ui.days)
    val editPlan = editHeaderPlan(editScope, EditHeaderCounts(
        month = runCatching { java.time.LocalDate.parse(ui.startDate).let { "${it.year}年${it.monthValue}月" } }.getOrDefault(""),
        staff = ui.staffNames.size, shifts = ui.shiftSymbols.size, wish = editWish,
        needStdOk = ws1View?.shifts?.any { it.need1.isNotBlank() } == true, needExceptions = conditionsView.needDayOverrides.size,
        issues = com.magi.app.v6.fixItems(ui.settingIssues).size, wishConflicts = editHasConflicts,
        rules = conditionsView.setupCounts.constraints, ranges = conditionsView.setupCounts.ranges,
        shortShifts = remember(ui, conditionsView) { shortShiftCount(ui, conditionsView) }),
        panelOpen = resolvePick(wishPick, ui.staffNames, editPeriodNow).days.isNotEmpty() || resolvePick(needPick, ui.shiftSymbols, editPeriodNow).days.isNotEmpty(),
        ranBeforeEdit = ui.hasResult && (ui.ranBeforeEdit || condEdited), running = ui.running)
    val barMode = bottomBarMode(ui.loaded, tab == 1, panelOpen, ui.running || ui.fixSearching || ui.agentRunning)
    // [リデザイン A段 手順3] 画面名は本文の先頭（MagiScreenTitle）。上部バーは薄い帯に縮んだときだけ同じ名前を出す（本文の画面名が流れて見えなくなるため）。
    val tabName = when (tab) { 0 -> "ホーム"; 1 -> "勤務表"; 2 -> "編集"; 3 -> "分析"; else -> "設定" }
    // タブを替えたら本文を 150ms でフェードイン（初回は動かさない。端末の「アニメーションを削除」では即時）。
    //   替えた直後の 1 コマは、動かす仕事がまだ始まっていない＝そのまま描くと「見える → 消える → 現れる」とちらつくので、始まるまで描かない（3.727.168）。
    val tabFade = remember { Animatable(1f) }
    var fadedTab by remember { mutableIntStateOf(tab) }
    val fadeOn = android.animation.ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(tab) {
        if (fadedTab != tab) { fadedTab = tab; tabFade.snapTo(0f); tabFade.animateTo(1f, tween(150)) }
    }
    Scaffold(
        // 巡回できるセルが無い（人員不足だけ）ときは押せない札のまま（押しても何も起きないため）。
        topBar = { MagiTopBar(ui, tabName,
            onHardTour = if (tourItems.isNotEmpty()) openProblemList else null, onPreDist = { preDist = true }, tourCount = tourItems.size,
            onSaveWord = { vm.showSaveFailDialog() }, compact = navCollapsed) },
        bottomBar = {
            Column {
                when (barMode) {
                    BottomBarMode.COMMAND -> BottomCommandBar(ui, vm, secondary = tab == 0 || tab == 4 || (tab == 2 && editBarSecondary(editPlan)), onShowList = openProblemList,
                        hideMake = tab == 0 && homeCardShowsMake(ui.running, ui.fixSearching, ui.hasResult, ui.draftStage && ui.engineRan, ui.coverageDiag?.allInfeasible == true))
                    BottomBarMode.MERGED_WEEK ->
                        ScheduleCommandBar(ui, vm, schedNav, onRevealGrid = { revealGrid() }, onShowList = openProblemList)
                    BottomBarMode.HIDDEN, BottomBarMode.NONE -> {}
                }
                MagiBottomNav(tab, collapsed = navCollapsed, onExpand = { navCollapsed = false }) { tab = it; navCollapsed = false }
            }
        },
        // [3.400.0] 成功と失敗を同じ見た目で出さない（失敗はエラー色）。色は既に SettingIssuesCard 等が
        //   使っている errorContainer と同じ＝アプリの中で「これは失敗」を表す色が1つに揃う。
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                MagiNoticeCapsule(data, isError = ui.messageIsError)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
        // [3.707.0 3a-6] 着地の呼出元へ戻る帯はスクロールの外に固定（2 行まで）。理由の 1 文を先に言う。
        val ret = editReturn
        if (tab == 2 && ret != null) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        editReturnLines(ret).take(2).forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = a11yMaxLines(LocalDensity.current.fontScale), overflow = TextOverflow.Ellipsis)
                        }
                    }
                    MagiTextButton(onClick = {
                        editReturn = null
                        when (ret.origin) {
                            EditReturn.PRE_RUN -> { tab = 0; vm.reopenPreRun() }
                            EditReturn.GUIDED -> { tab = 0; guidedFix = true }
                            EditReturn.ANALYSIS -> tab = 3
                            else -> { tab = 1; ret.cell?.let { c -> editingCell = c; sheetMode = 0 } }
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp), contentColor = MaterialTheme.colorScheme.onSecondaryContainer) { Text(EDIT_RETURN_BUTTON) }
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .graphicsLayer { alpha = if (fadeOn && fadedTab != tab) 0f else tabFade.value }
                .padding(horizontal = 16.dp)
                .padding(top = if (oneHand) 120.dp else 0.dp) // 片手モード: 内容を親指の届く下方へ
                // [3.481.0] verticalScroll より外側（＝スクロールで動かないビューポート側）の座標を測る。
                //   勤務表グリッドの日ヘッダは、この上端より上へ出る分だけ下へ平行移動して画面に留まる。
                .onGloballyPositioned { viewportTopPx = it.positionInRoot().y }
                // セル編集シートを開いている間、何も押していない所のタップはシートを閉じる（セル・ボタンのタップは各自が消費する）。
                .then(if (panelOpen && tab == 1) Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation(PointerEventPass.Final)
                        if (up != null && !up.isConsumed) { editingCell = null; focusRange = null; tourActive = false; sheetExpanded = false; problemList = false; listFocus = null }
                    }
                } else Modifier)
                .verticalScroll(if (tab == 2) editScrolls[editScope.coerceIn(0, 2)] else tabScrolls[tab.coerceIn(0, 4)]),
            verticalArrangement = Arrangement.spacedBy(MagiSpacing.section),
        ) {
            Spacer(Modifier.height(4.dp))
            MagiScreenTitle(tabName)
            if (!ui.loaded && tab != 4) {
                // [⛏6] 「新規に作る」→ 最小データで開始し、編集タブ(年次マスター)へ誘導。
                //   そこで E6 の折りたたみ節＋⛏12 の一括追加でシフト/グループ/スタッフを育てる。
                EmptyStateCard(onOpen = openJson, onSample = loadSample, onNew = { vm.initBlankState(); tab = 2; editScope = 2; deepLinkEditSection = "yr_ws1" }, loading = ui.running)
            } else when (tab) {
                0 -> {
                    InterruptedBanner(ui, onRerun = { vm.resumeInterruptedRun() }, onDismiss = { vm.dismissInterrupted() })
                    if (showImportGuidance) {
                        ImportGuidanceBanner(
                            staff = ui.staff, days = ui.days,
                            // [UX監査#3] 必要人数の既定はシフト編集(①、既定展開)・群単位の上書きは④・並びの制約は⑤と
                            //   複数節にまたがるため、節を決め打ちせず年間マスターの入口(①)までで留める。
                            onGoEdit = { tab = 2; editScope = 2; deepLinkEditSection = "yr_ws1"; showImportGuidance = false },
                            onDismiss = { showImportGuidance = false },
                        )
                    }
                    // 自動作成の結果は主カードの上端。次に確認する問題は段の対象（`creationNextTarget`）＝ここは巡回の先頭だけ渡す。
                    val tourNext = tourItems.firstOrNull()?.let { creationNextProblem(ui.staffNames.getOrNull(it.staff), it.heading) }
                    val creationTop = if (ui.hasResult && ui.engineRan && !ui.running) {
                        CreationTop(kept = ui.keptPrevious, next = tourNext, onOthers = { tab = 3 }, onRetrySave = { vm.retrySave() })
                    } else null
                    val homeSelfKeys = remember(ui.wishSelfConflicts) { ui.wishSelfConflicts.flatMapTo(HashSet()) { it.wishKeys } }
                    val nextItems = remember(tourItems, ui.staffNames, homeSelfKeys, ui.fixSearched, ui.fixSuggestions, ui.fixResolvedUnion, ui.schedule) {
                        homeNextItems(hardViolationRows(tourItems, ui.staffNames, homeSelfKeys), tourItems, fixableHardKeys(ui))
                    }
                    // [operator_ux §3] 思考誘導ホーム：いまの状態に応じて「次にやること」を1枚＋大ボタン1つで提示。
                    // 代行の記録は主カードの先頭（別のカードにしない＝ホームのカードを 1 枚減らす）。
                    OperatorNextActionCard(
                        inner = { AgentCard(ui, relaxFound = vm.relaxTrialFor() != null, onUndo = { vm.undoAgent() }, bare = true) },
                        stateOf = { vm.state },
                        onRetrySave = { vm.retrySave() },
                        ui = ui,
                        onMake = { vm.runV6FullOptimize() },
                        onSmartInitial = { vm.generateSmartInitial() },
                        onStop = { vm.stop() },
                        onExport = { saveCsvLauncher.launch("magi_schedule_${System.currentTimeMillis()}.csv") },
                        onSchedule = { tab = 1 },
                        onPreDist = { preDist = true },
                        // [監査#1] 人手不足が無い必須違反(希望/禁止連続/群)では GuidedFix(不足専用)が空回りする
                        //   → 不足なし時は分析タブの修復フローへ。
                        onFix = { if (ui.coverageDiag?.shortfalls.isNullOrEmpty()) { tab = 3; vm.findFixSuggestions() } else guidedFix = true },
                        onSetup = { openEditLanding(null) },
                        onLanding = { l -> openEditLandingFrom(l, EditReturn("直し方", EditReturn.GUIDED)) },
                        onShowMove = { tab = 3 },
                        onApplyMove = { s -> vm.previewFixSuggestion(s, globalPolish = true) },
                        onAutoSearch = { onEvent(MagiEvent.Session.FindFixSuggestions(null, null, auto = true)) },
                        onShowWishes = { wishConflicts = true },
                        onShowList = { tab = 3 },
                        outcomeLine = vm.fixOutcomeLine() ?: vm.wishCancelOutcomeLine() ?: vm.relaxDoneLine(),
                        savedLine = vm.csvSavedLine(),
                        consultLine = consultLine(ui.consults),
                        relax = vm.relaxTrialFor(),
                        onShowRelax = { relaxFrom = null; vm.openRelaxFlow() },
                        onStopRelax = { vm.cancelRelaxTrial() },
                        relaxStopped = vm.relaxStopped(),
                        relaxFailed = vm.relaxFailed(),
                        onRetryRelax = { vm.retryRelaxTrial() },
                        creation = creationTop,
                        tourNext = tourNext,
                        onOpenConsults = { consultOpen = true },
                        nextItems = nextItems,
                        nextTotal = tourItems.size,
                        onOpenNext = goTourItem,
                        onOpenAll = openProblemList,
                    )
                    // iOS の天気にならった日ごとの印（作成のあと）。押すとその日の勤務表の列へ。
                    if (!ui.running) ui.preDraftNotice?.let { PreDraftNoticeCard(it, onRestore = { vm.restorePreDraft() }) }
                    if (ui.hasResult && !ui.running) ui.runDelta?.let { RunDeltaHighlight(it) }
                    if (ui.hasResult && !ui.running) HomeDayStrip(ui) { j -> dayJump = j }
                    // [3.645.0/仕様 5.3] 相談してから決める判断の一覧＝主カードの「未確認事項 N 件」の中身。
                    // [3.712.0] 実行中は主カードの状態・相談の 1 行・止めるだけ（一覧と他の案は終わってから）。
                    if (!ui.running || consultOpen) ConsultCard(ui, onOpenCell = { i, j -> tab = 1; editingCell = i to j; sheetMode = 0 }, onRemove = { onEvent(MagiEvent.Session.RemoveConsult(it)) }, onToggleHold = { vm.toggleConsultHold(it) },
                        onResumeChain = { vm.resumeConsultChain(it) }, answerOf = { vm.consultAnswer(it) }, onCycleAnswer = { vm.cycleConsultAnswer(it) })
                    // [3.480.0 ホームAIリデザイン] 進捗カードの直下＝「結論」の次に来る「処方箋」として最有力の
                    // 1手を先に見せる（grilling決定#2）。
                    // [3.480.0] 旧: 画面最下部にボタン列で配置していたが、比較検討は「処方箋」の一部として
                    // 完成度バーの近くで即決できるほうが良い（grilling決定#4）。セグメントタブへ差替え済み。
                    if (!ui.running) AlternativesCard(ui, onApply = { vm.applyAlternative(it) })
                    LiveScheduleCard(ui)
                    // [冗長性削減] StatusHero(状態三重表示) / SummaryCard(統計は「ようす」と重複＋開発用語) /
                    //   QuickActionGrid(下部ナビと4/6重複) は home から除外。詳細統計は「ようす」タブへ集約。
                    // [3.696.0] 診断の束は実行中は出さない＝いま置き換えている前の盤面の説明で、途中経過の下に 5 画面分伸びていた
                    //   （端末報告「縦に長すぎる」）。終われば新しい盤面の診断として戻る。
                    if (!ui.running) {
                    // 原因の診断 5 枚は 1 つに畳む（縦に長すぎた）。操作の要る設定ミスは外に残す。
                    val diagCount = homeDiagnosisCount(ui)
                    var diagOpen by rememberSaveable { mutableStateOf(false) }
                    if (diagCount > 0) MagiTextButton(onClick = { diagOpen = !diagOpen }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        DisclosureText(if (diagOpen) "原因の診断" else "原因の診断（${diagCount}件）", diagOpen)
                    }
                    if (diagOpen) {
                    CopilotCard(ui, onGoEdit = { openEditLanding(null) }, onSoftPolish = { vm.runSoftPolish() },
                        onEditWishes = { tab = 2; editScope = 0 })
                    CoverageDiagnosisCard(ui, onCancelWish = { i, j -> vm.removeWish(i, j) })
                    // [3.280.0] 禁止連続(c3n)の「なぜ崩せないか」診断（CoverageDiag の c3n 版・c3n=0 なら非表示）。
                    ForbiddenRunDiagnosisCard(ui, onRelaxRule = { vm.relaxForbiddenRule(it) })
                    // [3.322.0] 窓の要件(c1)が直せなかった理由（直近の最適化での却下記録。残存なしなら非表示）。
                    // 誘導先は年間マスター③「回数（1人あたり）」＝個人の下限/上限がある場所（3.286.0 で一本化済み）。
                    C1PlateauCard(ui, onGoEdit = { tab = 2; editScope = 2; deepLinkEditSection = "yr_count" })
                    // [3.325.0] 回数固定の横断集計は c1 固有でないので独立カードへ分離（c1=0 でも出る）。
                    PinFixedImpactCard(ui, onGoEdit = { tab = 2; editScope = 2; deepLinkEditSection = "yr_count" },
                        onRelax = { i, k, loD, hiD -> vm.relaxStaffRangePin(i, k, loD, hiD) })
                    }
                    SettingIssuesCard(ui, onFix = { vm.applySettingFix(it) },
                        onGoEdit = goEditForIssue,
                        onClearWishes = { vm.clearOutOfScopeWishes() }, wishClearCount = vm.wishOutOfScopeCount())
                    }
                    // [スクショ指摘/撤去] 「ほかの作り方」カード（速くつくる/かんたんに/閉じても大丈夫）は
                    //   主導線（思考誘導カード＋下部バー）と重複し、実行中は全ボタン無効の死に領域だった
                    //   （ユーザー赤囲い指示）。唯一固有のバックグラウンド実行は設定タブ「最適化設定」へ移設。
                }
                1 -> {
                    val openEditor: (Int, Int) -> Unit = { i, j ->
                        // [3.405.0] 変えられない状態ならシートを開かない。旧: いつでも開き、シートが
                        //   「タップで割当を即変更。」と言い切ってから拒否していた＝形が約束したことを
                        //   守れていなかった。判定と文言は VM 側の1箇所（setCell 等と同じ）に置く。
                        if (!vm.editBlockedNow()) {
                            magiHaptic(MagiHaptic.CONFIRM)
                            editingCell = i to j
                            // [窓ハイライト③] c1/c3/c3m はどの範囲の違反かをグリッド上でも示す（シート表示中のみ）。
                            focusRange = vm.violationRange(i, j)?.let { Triple(i, it.first, it.second) }
                        }
                    }
                    // [D7] 読取(結果)モードはユーザー判断で撤去（「下書き（直す）モードだけで大丈夫」）。
                    //   勤務表は常に直接編集の1本＝タップで即編集シート。最適化が終わればその結果が
                    //   そのまま編集中の盤面になるので結果は見えている。誤編集は「元に戻す」が担保。
                    var wishBulkOpen by rememberSaveable { mutableStateOf(false) }
                    // [集中モード] 違反・未反映希望以外のセルを淡色化するトグル（既定OFF・回転/復元で保持）。
                    var focusMode by rememberSaveable { mutableStateOf(false) }
                    // [画面修正版 ②] 検索・凡例（折りたたみ）。検索=職員名で該当グリッド行を強調（回転/復元で保持）。
                    var searchQuery by rememberSaveable { mutableStateOf("") }
                    // [3.483.0 S-2] 「希望シフトを反映」カードはグリッドの上からグリッドの下（希望の一括操作の隣）へ。
                    //   タブを開いた瞬間に表が見えるように（希望まわりの2操作を1か所に）。
                    // [E7] 種別フィルタ行（違反があるときだけ表示）。グリッド/カレンダー/集計を1つのフィルタで絞る。
                    // [画面修正版 ③] 要確認件数＝違反ロケーション数（セル+日+回数の各マップの実箇所数）。
                    val vioLocCount = ui.violationCells.size + ui.needViolations.size + ui.countViolations.size
                    // [3.648.0 配置見直し] 必須チップ・種別フィルタ・凡例の短い一覧＋検索を道具カード 1 枚に（旧: 必須チップ＋フィルタのカード＋
                    //   「検索・凡例」のカードの 3 段）。凡例の詳細はシート、集計は折りたたみ＝タブを開いた直後に表がより多く見える。
                    val hardChip: (@Composable () -> Unit)? = if (!ui.running && ui.hasResult && ui.bestHard > 0L) {
                        { HardListChip(displayHardText(ui), onOpen = openProblemList) }
                    } else null
                    // 状態の 1 行。必須違反があれば押すと巡回の先頭を開く。
                    val stateLine = scheduleStateLine(ui.hasResult, ui.running, ui.bestHard, displayHardText(ui),
                        ui.display?.takeIf { it.freshFor(ui) }?.softText ?: (unitTotals(ui.breakdown, MirrorKeys.soft) ?: "なし"),
                        tourItems.firstOrNull()?.let { "${dayMD(ui.startDate, it.days.first())} ${ui.staffNames.getOrNull(it.staff) ?: "職員${it.staff + 1}"}" },
                        equalizing = ui.equalizing)
                    ScheduleStateRow(stateLine, onTour = { goTourItem(0) })
                    ScheduleToolsCard(ui, vioBucketLocCounts(ui), vioEnabled, onToggle = onToggleVioBucket, locCount = vioLocCount,
                        focusMode = focusMode, onFocusMode = { focusMode = it },
                        query = searchQuery, onQuery = { searchQuery = it }, hardChip = hardChip)
                    Box(Modifier.onGloballyPositioned {
                        if (viewportTopPx >= 0f) gridTopInContent = (it.positionInRoot().y - viewportTopPx + tabScrolls[1].value).toInt()
                        gridHInContent = it.size.height
                    }) {
                    ScheduleGrid(ui, viewState, onCellClick = openEditor, proMode = proMode, vioEnabled = vioEnabled, nameQuery = searchQuery,
                        onBulkSet = { cells, k -> vm.setCells(cells, k) },
                        focusCell = focusCell, onFocusShown = { focusCell = null }, focusRange = focusRange, focusMode = focusMode,
                        canDo = canDoShift, plainCellBorder = plainCellBorder, cv = conditionsView, onEvent = onEvent, fixNav = fixNav,
                        nav = schedNav, stickyTopPx = viewportTopPx, vScroll = tabScrolls[1], editCell = editingCell ?: listFocus, sheetPx = sheetPx, barKey = barMode.ordinal)
                    }
                    // [3.483.0 S-2] 希望まわりの2操作（反映／一括）をグリッド下の1か所に。[3.648.0] 1 枚の行に（説明＋ボタン 2 つ）。
                    //   [3.650.0] 集計は既定で開く（3.514.0）ので、長い集計の下まで探させないよう集計の上＝グリッドの直下に置く。
                    WishActionsRow(ui, onApply = {
                        val oos = vm.wishOutOfScopeCount()
                        if (oos > 0) wishConfirm = oos else vm.applyWishes(false)
                    }, onBulk = { wishBulkOpen = true })
                    // remember＝画面の再生成（回転など）でシートごと閉じる。旧: rememberSaveable で、シートは開いたまま中の選択（remember）だけ全選択へ黙って戻っていた。
                    var equalizeOpen by remember { mutableStateOf(false) }
                    GroupEqualizeRow(ui, onEqualize = { equalizeOpen = true })
                    // 1 つのボタン＝そろえたあと回数を固定して日を組み直す。CP-SAT が使えないビルドはそろえるだけ。
                    val canResolve = com.magi.app.v6.CpsatBridge.available
                    if (equalizeOpen) GroupEqualizeDialog(ui, onConfirm = { sel ->
                        equalizeOpen = false
                        val picked = sel.takeIf { it.size < ui.shiftSymbols.size }
                        // [3.727.164] ブーストは常時オン（チェックを撤去）＝あとの組み直しが約 1 分なので数秒の差は目立たない。
                        if (canResolve) vm.equalizeAndResolve(picked, boost = true) else vm.equalizeGroupCounts(picked, boost = true)
                    }, onDismiss = { equalizeOpen = false }, resolves = canResolve)
                    // [3.193.0 シンプル化] 「職員別カレンダー」（StaffCalendarCard）を撤去。既存コメントが
                    //   自認していたとおり全職員グリッドと同じ盤面の二重表示＝密度/冗長の主因だった。撤去。
                    TallyCard(ui, conditionsView, onEvent, viewState, onFix = { staff, shift -> tab = 3; onEvent(MagiEvent.Session.FindFixSuggestions(staff, shift)) }, vioEnabled = vioEnabled, nav = fixNav, stickyTopPx = viewportTopPx)
                    // [3.194.0 情報の冗長性検証] 「不一致だけ抽出」（MismatchExtractCard）を撤去。
                    //   TallyCard(職員別/日別)の▼▲バッジ・ScheduleGridの人員不足バナー/桃バッジと
                    //   内容が重複しており、しかも apt(適切回数)由来の違反を含まず新しい表示より不完全だった。
                    //   [3.479.0] TallyCardの職員別モードは3.477.0でStaffShiftMatrixCard（編集タブ）へ
                    //   一本化する形で一度撤去したが、勤務表タブから編集タブへ往復せず確認したいという
                    //   実機要望を受け、シフト集計カード内トグルとして復活させた（両者は併存。
                    //   StaffShiftMatrixCardは目標(apt)編集も兼ねる分、役割が広い）。
                    if (wishBulkOpen) {
                        WishBulkSheet(ui, conditionsView, onEvent, presetWeekday = 0, onDismiss = { wishBulkOpen = false })
                    }
                }
                2 -> {
                    // [3.720.0 3c-1] SetupGuideCard はどの区分でも出さない（区分ごとの見出しカードが同じ点を持つ）。
                    // [入口4分割] 入力場所を「いつ触るか」で分ける: 月次条件(毎月)/職員管理(随時)/年間マスター(制度変更時)。
                    //   4か所目の勤務表グリッドは勤務表タブが担当（作成後の例外・違反修正）。
                    // [3.714.0] タブの見出し＋1 行（区分ごとの説明は見出しカードの副題）。
                    Text(EDIT_TAB_LINE, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MagiSegmentedControl(options = listOf("月次条件", "職員管理", "年間マスター"), selected = editScope, onSelect = { editScope = it })
                    when (editScope) {
                        0 -> {
                            // [月次条件] チェックリスト→月えらび→希望→日別例外。入力順序＝作成前の安全な流れ。
                            // [3.482.0 導線重複] 作成ボタンは固定フッター（BottomCommandBar）に一本化＝カードは確認だけ。
                            EditHeaderCard(ui, editPlan, editWish.noInput, onOpenWish = { wishScrollKey++ }, onOpenNeed = { needScrollKey++ },
                                onWishConflicts = { wishConflicts = true },
                                inner = { MonthPickerCard(ui, onEvent, bare = true) })
                            // [UI-S5] よく使う 3 つ目の「回数の目標」は入口だけ（中身は年間マスター③＝制度の設定。月次と混ぜない）。
                            MagiGroup(null, footer = EDIT_COUNT_FOOTER) { MagiGroupRow(EDIT_COUNT_ROW, divider = false) { openEditLanding(EditLanding(2, "yr_count")) } }
                            val period = editPeriodNow
                            val wishNow = resolvePick(wishPick, ui.staffNames, period)
                            val needNow = resolvePick(needPick, ui.shiftSymbols, period)
                            WishCard(ui, conditionsView, onEditEvent, scrollKey = wishScrollKey,
                                onShowConflicts = { wishConflicts = true }.takeIf { editPlan.secondary != EditHeaderSecondary.WISH_CONFLICTS },   // 見出しカードが同じ行き先を出す段では置かない
                                staffSel = wishNow.index, onStaffSel = { wishPick = pickAt(wishPick, ui.staffNames, period, it) },
                                daysSel = wishNow.days, onDaysSel = { wishPick = pickDays(wishPick, ui.staffNames, period, it) },
                                initialStaff = deepLinkWishStaff.takeIf { it >= 0 }, initialDay = deepLinkDay.takeIf { it >= 0 && deepLinkWishStaff >= 0 },
                                onInitialConsumed = { deepLinkWishStaff = -1; deepLinkDay = -1 })
                            AiTextInputRow(AI_WISH_BUTTON, AI_WISH_HINT, enabled = !ui.running && ui.staffNames.isNotEmpty(),
                                read = { vm.aiReadWishes(it) }, reparse = { l, h -> vm.aiRereadWishes(l, h) }, edits = { x -> vm.state?.let { AiInput.wishEdits(it, x) }.orEmpty() },
                                describe = { w -> vm.state?.let { st -> AiInput.describe(st, w) } ?: w.line },
                                apply = { vm.applyAiWishes(it) }, vocabulary = { vm.state?.let { AiInput.vocabulary(it) }.orEmpty() },
                                preselect = { w -> vm.state?.let { st -> AiInput.preselect(st, w) } ?: true }, nothingRead = AI_WISH_NOTHING)
                            val imageNow by vm.aiImage.collectAsStateWithLifecycle()
                            AiImageImportRow(enabled = !ui.running && ui.staffNames.isNotEmpty(),
                                now = imageNow, start = { vm.startAiImage(it) }, close = { vm.closeAiImage() },
                                summary = { r -> vm.state?.let { AiImage.summaryParts(it, r) } },
                                apply = { r, withWishes -> vm.applyAiImage(r, withWishes) })
                            AiAskRow(AI_ASK_BUTTON, AI_ASK_HINT, enabled = !ui.running && ui.staffNames.isNotEmpty(),
                                read = { vm.aiReadQuery(it) }, reparse = { l, h -> vm.aiRereadQuery(l, h) },
                                find = { vm.aiFindDays(it) }, vocabulary = { vm.state?.let { AiInput.vocabulary(it) }.orEmpty() })
                            ws1View?.let { NeedCalendarCard(ui, it, conditionsView, onEditEvent, scrollKey = needScrollKey,
                                shiftSel = needNow.index, onShiftSel = { s -> needPick = pickAt(needPick, ui.shiftSymbols, period, s) },
                                daysSel = needNow.days, onDaysSel = { d -> needPick = pickDays(needPick, ui.shiftSymbols, period, d) },
                                initialShift = deepLinkNeedShift.takeIf { s -> s >= 0 }, initialDay = deepLinkDay.takeIf { d -> d >= 0 && deepLinkNeedShift >= 0 },
                                onInitialConsumed = { deepLinkNeedShift = -1; deepLinkDay = -1 },
                                inner = { NeedDayCard(ui, conditionsView, onEditEvent, bare = true) }) }
                        }
                        1 -> {
                            // [職員管理] 入退職・所属・スキルの随時変更（人の属性管理に純化。個人の回数上下限は
                            //   年間マスター「③ 回数（1人あたり）」の StaffRangeCard へ=3.286.0 冗長性A）。
                            ScopeHeaderCard(editPlan)
                            ws1View?.let { StaffManageCard(ui, it, onEvent, addFilled = editPlan.primary == EditHeaderPrimary.ADD_STAFF) }
                            // [3.286.0 冗長性A] StaffRangeCard は年間マスター「③ 回数（1人あたり）」へ一本化
                            //   （旧: 職員管理と③の2ドアに同一カード全体が重複＝編集タブ内で唯一のカード丸ごと重複だった。
                            //   回数設定は③が意味的定位置・職員管理は人の属性管理=入職/退職/改名/所属/スキルに純化）。
                        }
                        else -> {
                            // [見直し候補] 月次の修正から送られたルール見直しメモ（あれば先頭に表示）。
                            ReviewMemoCard(ui, onEvent)
                            // [年度始めモード] シフト別の実働体制（担当人数 vs 需要・欠勤耐性）を土台編集の入口で提示。
                            ScopeHeaderCard(editPlan, onPrimary = { deepLinkEditSection = "yr_ws1" }, inner = { StaffingRealityCard(ui, conditionsView, bare = true) })
                            // [E6案A] 長大スクロールを畳んで削減。[3.720.0 3c-3] ①も既定で畳む（見出しカードの「基本設定を開く」で開く）。
                            // 編集画面はデータを引数で受け取るようになったので `key(ui.editRev)` の包みは全廃した
                            //   （3.190.0〜3.515.2 の再構成保証は「生の vm 読取」への対処だった）。editRev 自体は
                            //   Root が派生ビューを作り直す合図として残っている（`remember(ui)`）。
                            // [3.482.0 編集タブ簡素化] 職員の一覧・入退職は「職員管理」ドアへ一本化（Ws1Card の職員節を撤去）。
                            CollapsibleSection("① シフト・グループ", "yr_ws1", forceExpandKey = deepLinkEditSection,
                                onForceExpandConsumed = { deepLinkEditSection = null }) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SectionNote("勤務の種類・グループと、グループごとの担当を決めます。")
                                    ws1View?.let { Ws1Card(ui, it, onEvent) }
                                }
                            }
                            CollapsibleSection("② スキルグループ", "yr_skillg") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SectionNote("資格でまとめる単位です（例：採血できる人）。")
                                    ws1View?.let { SkillGroupCard(ui, it, constraintsView.skillFamilies.sumOf { f -> f.rows.size }, onEvent) }
                                }
                            }
                            // ③ 回数（1人あたり）★統合: 目標(apt) ＋ 個人の下限上限(ws5) ＋ グループ一括。
                            //   [design-review 冗長性] 旧SectionNoteは CountsCard 冒頭の説明文と全文重複していた
                            //   （3枚の別カードだった名残）。CountsCard へ統合したいま、説明はカード内の1回だけ。
                            CollapsibleSection("③ 回数（1人あたり）", "yr_count", forceExpandKey = deepLinkEditSection,
                                onForceExpandConsumed = { deepLinkEditSection = null }) {
                                ws1View?.let { CountsCard(ui, it, viewState.counts, conditionsView, onEvent, sheetCell = countsSheetCell, onSheetCellChange = { c -> countsSheetCell = c }) }
                            }
                            // ④ 人数と組み合わせ ★統合: グループ(C41/C42) ＋ スキルグループ(C41s/C42s)
                            CollapsibleSection("④ 人数と組み合わせ", "yr_headcount", forceExpandKey = deepLinkEditSection,
                                onForceExpandConsumed = { deepLinkEditSection = null }) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    // [3.427.0] 旧 SectionNote（群のレンジ／群ペア禁止の列挙）は撤去:
                                    //   直下のカード見出し・族見出しの完全な重複だった（3.129.0 の方針）。
                                    ConstraintsCard(ui, constraintsView, onEvent, title = "グループ単位",
                                        keys = setOf("cons41", "cons42", "consFreeDay", "consAllHands"))
                                    SkillConstraintsCard(ui, constraintsView, onEvent)
                                }
                            }
                            CollapsibleSection("⑤ 並び・期間の制約", "yr_cons", forceExpandKey = deepLinkEditSection,
                                onForceExpandConsumed = { deepLinkEditSection = null }) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    // [3.427.0] 旧 SectionNote（窓の要件／個人の合計／並び4種の列挙）は撤去:
                                    //   ④と同じく直下のカード・族見出しの完全な重複だった。
                                    ConstraintsCard(ui, constraintsView, onEvent, title = "",
                                        keys = setOf("cons1", "consGap", "cons2", "cons3", "cons3n", "cons3m", "cons3mn", "cons3w"))
                                    AiTextInputRow(AI_RULE_BUTTON, AI_RULE_HINT, enabled = !ui.running && ui.staffNames.isNotEmpty(),
                                        read = { vm.aiReadRules(it) }, reparse = { l, h -> vm.aiRereadRules(l, h) }, edits = { x -> vm.state?.let { AiInput.ruleEdits(it, x) }.orEmpty() },
                                        describe = { r -> vm.state?.let { st -> AiInput.describe(st, r) } ?: r.line },
                                        apply = { vm.applyAiRules(it) }, vocabulary = { vm.state?.let { AiInput.vocabulary(it) }.orEmpty() },
                                        preselect = { r -> vm.state?.let { st -> AiInput.preselect(st, r) } ?: true }, nothingRead = AI_RULE_NOTHING)
                                }
                            }
                        }
                    }
                }
                3 -> {
                    // [3.727.152] ①何が起きているか → ②なぜ起きているか → ③どう直すか の 3 段（利用者「段階の流れに作り直す」）。
                    //   分類は族の名前でなく診断の結論（[analysisTriage]）。一般/プロ トグルは設定タブ→外観に、族フィルタは勤務表タブに残す。
                    val guideView = remember(ui.checkRev, ui.hasResult, ui.running) { if (ui.hasResult && !ui.running) vm.guideView() else null }
                    AnalysisStage(1, STAGE_WHAT, STAGE_WHAT_LEAD)
                    AnalysisStateCard(ui, summary = analysis)
                    // [プロ編集] プロ表示（設定タブ→外観で切替）のときだけ数値診断（V6 1ヶ月俯瞰・生指標）を出す。
                    if (proMode) V6DashboardCard(ui.v6, ui.breakdown)
                    AnalysisStage(2, STAGE_WHY, STAGE_WHY_LEAD)
                    AnalysisCauseCard(
                        ui,
                        onFocusStaff = { vm.findFixSuggestions(it) },
                        onGoEdit = { kind -> editReturn = EditReturn("問題の一覧", EditReturn.ANALYSIS); goEditForIssue(kind) },
                        onShowCell = { i, j -> focusCell = i to j; tab = 1; editingCell = i to j; sheetMode = 0 },
                        onShowDay = { j -> focusCell = -1 to j; tab = 1 },
                        onFixWish = { s, d -> openEditLandingFrom(EditLanding(0, null, wishStaff = s, day = d), EditReturn("問題の一覧", EditReturn.ANALYSIS)) },
                        onFixNeed = { k, d -> openEditLandingFrom(EditLanding(0, null, needShift = k, day = d), EditReturn("問題の一覧", EditReturn.ANALYSIS)) },
                    )
                    HardCauseCard(ui) { c, to, title ->
                        // 条件を変えると札は消えるので、戻り先は札の名でなくタブの名で言う。
                        if (to != null) openEditLandingFrom(to, EditReturn("分析", EditReturn.ANALYSIS, problem = title))
                        else { focusCell = c.staff to c.day; tab = 1; editingCell = c.staff to c.day; sheetMode = 0 }
                    }
                    OversightCard(guideView)
                    AnalysisStage(3, STAGE_HOW, STAGE_HOW_LEAD)
                    AiGuideCard(guideView, enabled = !ui.running, ask = { vm.aiGuide(it) }, go = { a ->
                        when (a) {
                            AiInput.NextAction.FindFix -> vm.findFixSuggestions(null)
                            is AiInput.NextAction.OpenSetting -> { editReturn = EditReturn("問題の一覧", EditReturn.ANALYSIS); goEditForIssue(a.kind) }
                            is AiInput.NextAction.ShowDay -> { focusCell = -1 to a.day; tab = 1 }
                            is AiInput.NextAction.ShowStaff -> { focusCell = a.staff to a.day; tab = 1 }
                            AiInput.NextAction.ViewTable -> tab = 1
                        }
                    })
                    FixSuggestionCard(ui, onSearch = { vm.findFixSuggestions(null) }, onApply = { vm.previewFixSuggestion(it, globalPolish = true) }, proMode = proMode,
                        onConsult = { vm.addConsult(consultFix(it)) }, onCancelConsult = { vm.cancelConsult(it) })
                }
                else -> {
                    // 作成の時間は設定タブの先頭（再作成の前にいちばん触る設定）。
                    // 保存に失敗している間は、時間のカードの上で直す（3.706.0 S4: この間は塗りをここだけにする）。
                    if (ui.saveState == SaveState.Failed) SettingsSaveFailedBanner(onRetry = { vm.retrySave() })
                    SettingsCard(ui, onEvent, onBgOptimize = onBgOptimize)
                    AppearanceCard(oneHand, { oneHand = it }, proMode, { proMode = it },
                        plainCellBorder = plainCellBorder, onPlainCellBorder = { plainCellBorder = it },
                        leftHand = leftHand, onLeftHand = { leftHand = it })
                    // [UI-S7] 色（シフトの表示色・違反種別の色）は表示の下で畳む＝めったに触らない設定。違反の色は ColorSettingsView に一本化（3.132系）。
                    CollapsibleSection(SETTINGS_COLORS_HEADING, "settings_colors") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ShiftColorCard(ui, vm.shiftColorList(), onEvent)
                            ColorSettingsView(ui, onEvent)
                        }
                    }
                    DataActionsCard(
                        ui = ui,
                        onOpenJson = openJson,
                        onSample = loadSample,
                        onSaveJson = { saveJsonLauncher.launch("magi_state_${System.currentTimeMillis()}.json") },
                        onOpenCsv = { openCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) },
                        onSaveCsv = { saveCsvLauncher.launch("magi_schedule_${System.currentTimeMillis()}.csv") },
                        onCheck = { vm.refreshCheck() },
                        onSaveStaffCsv = { pendingExportKind = "staff"; saveComponentCsvLauncher.launch("magi_staff_${System.currentTimeMillis()}.csv") },
                        onSaveWishesCsv = { pendingExportKind = "wishes"; saveComponentCsvLauncher.launch("magi_wishes_${System.currentTimeMillis()}.csv") },
                        onSaveConstraintsCsv = { pendingExportKind = "cons"; saveComponentCsvLauncher.launch("magi_constraints_${System.currentTimeMillis()}.csv") },
                        onSaveShiftColorsCsv = { pendingExportKind = "colors"; saveComponentCsvLauncher.launch("magi_shift_colors_${System.currentTimeMillis()}.csv") },
                        onRestorePrev = { vm.restorePreviousData() },
                        onRetrySave = { vm.retrySave() },
                    )
                    // [実機指摘/移動] 重み表＝最適化の優先順位の根拠。実行条件（最適化設定）の隣が定位置。
                    // [3.532.0/設定タブ静音化] 常時展開の19件表は毎回の初見コストが高いため既定で閉じる
                    // （ColorSettingsViewの族別チップが3.483.0で同じ理由・同じ形で先行済み）。
                    CollapsibleSection("直す優先順位", "settings_weighttable") { WeightTableCard(ui.objectiveMethod) }
                    // [冗長性] 旧 OperatorLogView（見出し「操作ログ」だが中身は診断ログ＝誤ラベルで、
                    //   詳細設定の LogsCard と重複）を撤去。ログは詳細設定>ログ(操作+診断)に一本化。
                    AdvancedSettingsSection(
                        ui = ui,
                        onEvent = onEvent,
                        onExportLog = { saveLogLauncher.launch("magi_log_${System.currentTimeMillis()}.txt") },
                        onExportJson = { saveLogJsonLauncher.launch("magi_log_${System.currentTimeMillis()}.json") },
                    )
                }
            }
            // 下部コマンドバー分の余白。セル編集シートを開いている間は、最後の行もシートの上へ出せるだけ足す。
            Spacer(Modifier.height(if (panelOpen && tab == 1) with(LocalDensity.current) { sheetPx.toDp() } else 12.dp))
        }
        }
        LaunchedEffect(tab) { if (tab != 1) { editingCell = null; tourActive = false; sheetExpanded = false; problemList = false; listFocus = null } }
        // [勤務表の縦寸法] 勤務表タブを開いたときだけ、縦スクロールをグリッドの上端へ（フィルタ・検索は上へスクロールで届く）。
        //   シートを開いて入る（巡回）・要確認一覧からの注目セルは各自の位置決めがあるので動かさない。
        LaunchedEffect(tab) {
            val prev = prevTab; prevTab = tab
            if (!shouldScrollToGridTop(prev, tab, ui.loaded, panelOpen, focusCell != null)) return@LaunchedEffect
            withFrameNanos { }; withFrameNanos { }   // 開いた直後の配置が確定してから測る
            val top = snapshotFlow { gridTopInContent }.first { it >= 0 }
            tabScrolls[1].scrollTo(top)
        }
        val cell = editingCell
        // [3.718.0] 勤務表の前に出すのは下 1/3 のパネル 1 つ（セルの編集／問題一覧）。背面の表はそのまま押せる（モードレス）、閉じ方は従来どおり。
        val maxH = panelMaxHeightDp(LocalConfiguration.current.screenHeightDp).dp
        if (cell == null && panelMode == PanelMode.LIST && tab == 1) {
            val closePanel = { problemList = false; listFocus = null; focusRange = null }
            BackHandler(onBack = closePanel)
            val selfKeys = remember(ui.wishSelfConflicts) { ui.wishSelfConflicts.flatMapTo(HashSet()) { it.wishKeys } }
            val rows = remember(tourItems, ui.staffNames, selfKeys, ui.violationCellFamilies, ui.schedule) {
                problemRows(hardViolationRows(tourItems, ui.staffNames, selfKeys), tourItems, ui.violationCellFamilies, ui.staffNames, ui.shiftSymbols, ui.schedule, ui.startDate)
            }
            val picked = listResumeIndex(rows, listPick, listFocus, listPickFamily)
            // 見ていた問題を直して戻ったら、繰り上がった次の問題を選び、表もそのセルへ送る。
            LaunchedEffect(picked, rows) {
                val r = picked?.let { rows.getOrNull(it) } ?: return@LaunchedEffect
                if (r.cell != listFocus || r.family != listPickFamily) {
                    listPick = picked; listPickFamily = r.family; listFocus = r.cell; focusCell = r.cell
                    focusRange = if (r.hard) Triple(r.staff, r.days.first(), r.days.last()) else null
                }
            }
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.BottomCenter) {
                ProblemListPanel(
                    count = problemListCount(displayHardText(ui)), rows = rows, staffNames = ui.staffNames, picked = picked,
                    covULine = hardListCovULine(rows.none { it.hard }, ui.breakdown["covU"] ?: 0),
                    onStart = { rows.firstOrNull { it.hard }?.tourAt?.let(goTourItem) },
                    onRow = { idx, r -> listPick = idx; listPickFamily = r.family; listFocus = r.cell; focusCell = r.cell; focusRange = if (r.hard) Triple(r.staff, r.days.first(), r.days.last()) else null },
                    onOpen = { r -> r.tourAt?.let(goTourItem) ?: run { editingCell = r.cell; focusRange = null } },
                    onClose = closePanel,
                    modifier = Modifier.fillMaxWidth().heightIn(max = maxH).onSizeChanged { sheetPx = it.height.toFloat() },
                )
            }
        }
        if (cell != null && tab == 1) {
            val closeSheet = { editingCell = null; focusRange = null; tourActive = false; sheetExpanded = false; problemList = false; listFocus = null }
            BackHandler(onBack = closeSheet)
            val moveTo: (Pair<Int, Int>) -> Unit = { c ->
                if (c.first in 0 until ui.staff && c.second in 0 until ui.days) {
                    editingCell = c
                    focusRange = vm.violationRange(c.first, c.second)?.let { Triple(c.first, it.first, it.second) }
                }
            }
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.BottomCenter) {
                CellEditSheet(
                    ui = ui,
                    cv = conditionsView,
                    onEvent = onEvent,
                    cell = cell,
                    stateOf = { vm.state },
                    onPick = { k ->
                        magiHaptic(MagiHaptic.CONFIRM)
                        onEvent(MagiEvent.Board.SetCell(cell.first, cell.second, k))
                    },
                    onMove = { c ->
                        val to = if (!tourActive) null else listOfNotNull(tour.next, tour.prev).firstOrNull { tourItems[it].cell == c }
                        if (to != null) goTourItem(to) else moveTo(c)
                    },
                    onDismiss = closeSheet,
                    modifier = Modifier.fillMaxWidth().heightIn(max = cellSheetMaxHeightDp(LocalConfiguration.current.screenHeightDp, sheetExpanded).dp)
                        .onSizeChanged { sheetPx = it.height.toFloat() },
                    fixNav = fixNav,
                    tourNext = if (tourActive) tour.next?.let { to -> { goTourItem(to) } } else null,
                    tourHeading = if (tourActive) tour.at?.let { tourHeading(tourItems, it) } else null,
                    tourPos = if (tourActive) tour.at?.let { it to tourItems.size } else null,
                    tourCovULine = if (tourActive) tourCovULine(ui.breakdown["covU"] ?: 0) else null,
                    leftHand = leftHand,
                    relax = vm.relaxTrialFor(),
                    relaxNoWall = vm.relaxNoWall(),
                    relaxStopped = vm.relaxStopped(),
                    relaxUnavailable = vm.relaxUnavailable(),
                    relaxFailed = vm.relaxFailed(),
                    onShowRelax = { relaxFrom = cell; vm.openRelaxFlow() },
                    onRetryRelax = { vm.retryRelaxTrial() },
                    mode = sheetMode,
                    // 希望はシフトの一覧から選ぶ＝ちら見（4 つまで）では選べないので広げて開く。
                    onMode = { sheetMode = it; if (it == 1) sheetExpanded = true },
                    expanded = sheetExpanded,
                    onToggleExpand = { sheetExpanded = !sheetExpanded },
                    tourPrev = if (tourActive) tour.prev?.let { to -> { goTourItem(to) } } else null,
                    canUndo = ui.canUndo && !ui.running,
                    onUndo = { vm.undo() },
                    onList = if (ui.hasResult && !ui.running) { { editingCell = null; tourActive = false; focusRange = null; sheetExpanded = false; listFocus = cell; problemList = true } } else null,
                )
            }
        }
        if (guidedFix) {
            GuidedFixDialog(ui, vm, onEvent, onDismiss = { vm.logUi(OpLogText.UiOp.GuidedClose); guidedFix = false }, onGoEdit = { l -> openEditLandingFrom(l, EditReturn("なおし方（人員不足）", EditReturn.GUIDED)) },
                onTour = if (tourItems.isNotEmpty()) { { guidedFix = false; goTourItem(0) } } else null, tourCount = tourItems.size)
        }
        ui.chainPreview?.let { p ->
            ChainFixPreviewDialog(p, onApply = { vm.applyChainPreview() }, onDismiss = { vm.dismissChainPreview() },
                consulted = isConsulted(ui.consults, consultChain(p)), onConsult = { vm.addConsult(consultChain(p)); vm.dismissChainPreview(afterConsult = true) })
        }
        ui.monthMovePrompt?.let { MonthMoveConfirmDialog(it, onEvent) }
        ui.relaxFlow?.let { f ->
            RelaxTrialDialog(ui, f, vm.relaxTrialFor(), onNext = { vm.relaxFlowNext() }, onDecline = { vm.relaxFlowDecline() },
                onApprove = { reason -> vm.approveRelax(reason) },
                onDismiss = {
                    val applied = f.step == RelaxApproval.Step.R5
                    vm.closeRelaxFlow()
                    if (applied) relaxFrom?.let { c -> tab = 1; editingCell = c; sheetMode = 0; sheetExpanded = false }
                    relaxFrom = null
                })
        }
        ui.preRunCheck?.let { sum ->
            PreRunCheckSheet(sum, ui,
                onOpenCell = { i, j, wish -> vm.dismissPreRun(); tab = 1; editingCell = i to j; sheetMode = if (wish) 1 else 0; sheetExpanded = wish },
                onOpenLanding = { l -> vm.dismissPreRun(OpLogText.UiOp.PreRunCheckConditions); openEditLandingFrom(l, EditReturn(PRE_RUN_TITLE, EditReturn.PRE_RUN)) },
                onConsult = { r -> vm.addConsult(consultPreRun(r, r.staff?.let { ui.staffNames.getOrNull(it) }, r.day?.let { isoDate(ui.startDate, it) })) },
                onCancelConsult = { vm.cancelConsult(it) },
                onShowWishes = if (wishTrialCandidates(ui).isEmpty) null else ({ vm.dismissPreRun(); wishConflicts = true }),
                onFixData = { vm.dismissPreRun(OpLogText.UiOp.PreRunCheckConditions); openEditLandingFrom(null, EditReturn(PRE_RUN_TITLE, EditReturn.PRE_RUN)) },
                onProceed = { vm.proceedPreRun() },
                onDismiss = { vm.dismissPreRun() })
        }
        LaunchedEffect(preDist) { if (preDist) vm.logUi(OpLogText.UiOp.PreDistOpen) }
        if (preDist) {
            PreDistributionDialog(preDistributionRows(ui, vm.csvSavedLine()), preDistributionPeriodLine(ui),
                onExport = { vm.logUi(OpLogText.UiOp.PreDistExport); saveCsvLauncher.launch("magi_schedule_${System.currentTimeMillis()}.csv") },
                onDismiss = { vm.logUi(OpLogText.UiOp.PreDistBack); preDist = false })
        }
        // 保存が失敗に変わった瞬間に 1 回だけ（F-2）。主はやり直し、副は閉じる。
        ui.saveFailDialog?.let { d ->
            ConfirmDialog(saveFailDialogTitle(d), listOf(SAVE_FAIL_DIALOG_BODY), SAVE_RETRY_BUTTON, { vm.retrySave() }, "閉じる", { vm.dismissSaveFailDialog() })
        }
        ui.draftConfirm?.let { msg ->
            ConfirmDialog("下書きで置き換えますか？", listOf(msg), "置き換える", { vm.generateSmartInitial(confirmed = true) }, "置き換えない", { vm.dismissDraftConfirm() })
        }
        if (wishConflicts) {
            WishConflictDialog(ui, vm, onDismiss = { wishConflicts = false }, onOpenCell = { i, j ->
                wishConflicts = false; tab = 1; editingCell = i to j; sheetMode = 1; sheetExpanded = true
            }, onConfirm = { token ->
                wishConflicts = false; vm.cancelWishAndRebuild(token)
            }, onRebuild = {
                wishConflicts = false; onEvent(MagiEvent.Run.Optimize)
            }, relaxFound = vm.relaxTrialFor() != null, onShowRelax = { wishConflicts = false; relaxFrom = null; vm.openRelaxFlow() })
        }
        pendingCsvImport?.let { csvText ->
            MagiAlertDialog(
                onDismissRequest = { pendingCsvImport = null },
                title = { DialogHeader("何として取り込みますか？", { pendingCsvImport = null }) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "・データ全体（新規）：病院の勤務表の書式（テンプレート）を新しいデータとして取り込み\n" +
                                "・勤務表（重ね合わせ）：氏名,1日,2日… の表を現在の割り当てに重ねる\n" +
                                "・職員一覧：氏名,グループ,スキル（所属グループ/スキルを更新）\n" +
                                "・希望シフト：氏名,日,希望シフト（希望を置換）\n" +
                                "・各制約：種別タグ付き（制約一式・個人の回数の下限・上限を置換）\n" +
                                "・シフト色：記号,色（掲載された記号だけ更新、他は現状維持）",
                        )
                    }
                },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogOptionButton("データ全体（新規）", onClick = {
                            if (com.magi.app.v6.RosterCsvImport.detect(csvText)) { rosterCsvChoice = csvText } else { vm.importCsvSmart(csvText) { showImportGuidance = true } }
                            pendingCsvImport = null
                        })
                        DialogOptionButton("勤務表（重ね合わせ）", onClick = { vm.importCsv(csvText); pendingCsvImport = null })
                        DialogOptionButton("職員一覧", onClick = { vm.importStaffCsv(csvText); pendingCsvImport = null })
                        DialogOptionButton("希望シフト", onClick = { vm.importWishesCsv(csvText); pendingCsvImport = null })
                        DialogOptionButton("各制約", onClick = { vm.importConstraintsCsv(csvText); pendingCsvImport = null })
                        DialogOptionButton("シフト色", onClick = { vm.importShiftColorsCsv(csvText); pendingCsvImport = null })
                        // キャンセルも同じ列の最後に（dismiss の枠に分けると、縦に積んだ列と横に並べられて重なる）。
                        DialogDismissButton(onClick = { pendingCsvImport = null }, text = "取り込まない")
                    }
                },
            )
        }
        ui.csvImportPrompt?.let { lines ->
            ConfirmDialog(CSV_PREVIEW_TITLE, lines, CSV_PREVIEW_CONFIRM, { vm.confirmCsvImport() }, CSV_PREVIEW_CANCEL, { vm.cancelCsvImport() })
        }
        ui.csvPartialPrompt?.let { prompt ->
            ConfirmDialog("読める部分だけ取り込みますか？", listOf(prompt), com.magi.app.v6.CsvPartialImport.CONFIRM_LABEL, { vm.confirmCsvPartialImport() },
                com.magi.app.v6.CsvPartialImport.CANCEL_LABEL, { vm.cancelCsvPartialImport() })
        }
        rosterCsvChoice?.let { csvText ->
            MagiAlertDialog(
                onDismissRequest = { rosterCsvChoice = null },
                title = { DialogHeader("どちらとして取り込みますか？", { rosterCsvChoice = null }) },
                text = {
                    Text(
                        "・勤務表：表のとおり、いまの割り当てとして取り込みます。\n" +
                            "・希望シフト：表を職員の希望として取り込み、勤務表は空から作成して最適化で希望を尊重します。",
                    )
                },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogOptionButton("勤務表として取り込む", onClick = { vm.importRosterAs(csvText, false) { showImportGuidance = true }; rosterCsvChoice = null })
                        DialogOptionButton("希望シフトとして取り込む", onClick = { vm.importRosterAs(csvText, true) { showImportGuidance = true }; rosterCsvChoice = null })
                        DialogDismissButton(onClick = { rosterCsvChoice = null }, text = "取り込まない")
                    }
                },
            )
        }
        if (wishConfirm > 0) {
            MagiAlertDialog(
                onDismissRequest = { wishConfirm = 0 },
                title = { DialogHeader("担当外の希望を含めますか？", { wishConfirm = 0 }) },
                text = { Text("担当外の希望が ${wishConfirm} 件あります。\n含めると担当外の勤務として入り、必須違反になります。「担当内だけ反映する」なら入れません。どちらも元に戻せます。") },
                // [3.398.0] 旧版は「含めて反映」「担当内のみ反映」の2つで、**どちらを押しても勤務表が変わる**のに
                //   取消のボタンが1つも無かった（外側タップ/戻るでしか抜けられない）。しかも取消の位置
                //   (dismissButton) に反映が置かれ、押し間違いがそのまま変更になる。すぐ上のCSVダイアログは
                //   既に「選択肢は confirm 側の列にまとめ、dismiss はキャンセル」の形をとっており、ここだけ
                //   取り残されていた＝同じ形へ揃える。
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogOptionButton("担当内だけ反映する", onClick = { vm.applyWishes(false); wishConfirm = 0 }, recommended = true)
                        DialogOptionButton("含めて反映する", onClick = { vm.applyWishes(true); wishConfirm = 0 })
                        DialogDismissButton(onClick = { wishConfirm = 0 }, text = "反映しない")
                    }
                },
            )
        }
    }
}

/**
 * [DefragLiveView 移植] 計算中の最良盤面ライブ表示。実行中のみ・折りたたみ。前回スナップショットと比較し
 * 変化セルを赤枠でハイライト（操作不可の読取専用。オペレーターに「組んでいる様子」を見せて安心させる）。
 */

@Composable
internal fun MagiTopBar(ui: UiState, sectionTitle: String = "勤務表", onHardTour: (() -> Unit)? = null, onPreDist: (() -> Unit)? = null, tourCount: Int = 0,
                        onSaveWord: () -> Unit = {}, compact: Boolean = false) {
    // [リデザイン A段 手順3] 影なし・地は画面の地と同じ面（本文と地続き）。状態の札の 4 色はそのまま。
    Surface(color = MaterialTheme.colorScheme.background, tonalElevation = 0.dp, shadowElevation = 0.dp) {
      BoxWithConstraints {
        // 396dp 未満（3.657.0 と同じ境界）では札の数が切れないよう、自動作成の状態と保存の語を札の下の行へ畳む。
        val wrap = topBarStatusWrapped(maxWidth.value.toInt())
        // 下へ送ると薄い帯（iOS の大きな見出しが縮む動き）。MAGI の文字と自動作成の状態の行を隠し、画面名（帯のときだけ出す）・状態の札・保存の語は残す。
        val statusLine = if (ui.loaded && !ui.running && !compact) boardStatusLines(ui.engineRan, ui.hasResult, ui.checkRev > 0, ui.bestHard, ui.bestSoft, ui.breakdown, ui.ranBeforeEdit).first else null
        val saveWord = if (ui.loaded) topBarSaveWord(ui.saveState) else null
        val saveWordView: @Composable () -> Unit = {
            if (saveWord != null) MagiTextButton(onClick = onSaveWord, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(saveWord, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
      Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 「MAGI」は文字だけ（塗りの札をやめた）。縦 6dp の余白は残す＝バーの高さは変えない。
            if (!compact) Text(
                "MAGI",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            // 画面名は本文の先頭（MagiScreenTitle）。薄い帯のときだけここに出す。
            if (compact) Text(sectionTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (ui.loaded) {
                val ok = ui.hasResult && ui.bestHard == 0L
                val label: String; val fg: Color; val bg: Color
                when {
                    ui.running -> { label = runningBadgeLabel(ui.breakdown, ui.bestHard, ui.equalizing); fg = MaterialTheme.colorScheme.onPrimaryContainer; bg = MaterialTheme.colorScheme.primaryContainer }
                    ok -> { label = readyBadgeLabel(ui.bestSoft, ui.breakdown); fg = MaterialTheme.colorScheme.onTertiaryContainer; bg = MaterialTheme.colorScheme.tertiaryContainer }
                    ui.hasResult -> { label = "必須違反 ${displayHardText(ui)}"; fg = MaterialTheme.colorScheme.onErrorContainer; bg = MaterialTheme.colorScheme.errorContainer }
                    else -> { label = boardStatusLines(ui.engineRan, ui.hasResult, ui.checkRev > 0, ui.bestHard, ui.bestSoft, ui.breakdown, ui.ranBeforeEdit).second; fg = MaterialTheme.colorScheme.onSurfaceVariant; bg = MaterialTheme.colorScheme.surfaceVariant }
                }
                // 札の前に自動作成の状態（2026-10-14 利用者レビュー: 「未計算」では、警告が今の勤務表の評価か分からなかった）。
                if (!wrap) {
                    saveWordView()
                    if (statusLine != null) Text(statusLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        modifier = Modifier.padding(end = 6.dp).widthIn(max = 96.dp))
                }
                // 必須違反が残るときは「順に見る」巡回の入口（勤務表のセルを必須から順に開く）。
                val tourable = !ui.running && ui.hasResult && ui.bestHard > 0L && onHardTour != null
                if (tourable) {
                    Surface(onClick = { onHardTour?.invoke() }, color = bg, shape = MagiCorners.capsule,
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(topBarTourLabel(tourCount, ui.breakdown["covU"] ?: 0), color = fg, style = MaterialTheme.typography.labelLarge, maxLines = a11yMaxLines(LocalDensity.current.fontScale, base = 2),
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
                        }
                    }
                } else if (ok && !ui.running && onPreDist != null) {
                    // 必須 0 でも要調整が残る＝「配布可」と言い切らず、配布前の確認へ案内する（2026-10-14 利用者レビュー）。
                    Surface(onClick = onPreDist, color = bg, shape = MagiCorners.capsule, modifier = Modifier.heightIn(min = 48.dp)) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = a11yMaxLines(LocalDensity.current.fontScale, base = 2),
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
                        }
                    }
                } else Surface(color = bg, shape = MagiCorners.capsule) {
                    Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = a11yMaxLines(LocalDensity.current.fontScale, base = 2),
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
        if (wrap && (statusLine != null || saveWord != null)) Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End,
        ) {
            if (statusLine != null) Text(statusLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = a11yMaxLines(LocalDensity.current.fontScale),
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            saveWordView()
        }
      }
      }
    }
}


/** 停止/作成/もう一度の主ボタン（勤務表タブの統合バーと BottomCommandBar で同じ規則）。 */
@Composable
internal fun PrimaryCommandButton(ui: UiState, vm: MagiViewModel, modifier: Modifier, showIcon: Boolean = true, compact: Boolean = false, secondary: Boolean = false, onShowList: () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    // 勤務表タブの統合バーは前後・元に戻す等と並んで残り幅が 90dp まで縮む（390dp 幅）。余白を詰め、ラベルは切らずに 2 行まで折り返す
    //   （下のバーも、元に戻すと 2 つの主ボタンが並ぶと 1 つ 110dp ほど＝「問題一覧」「変更案を探す」が 1 行に入らない）。
    val pad = if (compact) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding
    val lines = 2
    when {
        // [3.402.0] 「直し方を探す」の最中も「やめる」を出す。`stop()` は元から
        //   `running || fixSearching` を見て両方を戻す（3.284.0）のに、**このボタンのゲートだけ
        //   `ui.running` に限定**されており、探索中は止める手段が画面上に一つも無かった。
        ui.running || ui.fixSearching || ui.agentRunning -> {
            val stopContent: @Composable RowScope.() -> Unit = {
                if (showIcon) { Icon(Icons.Filled.Stop, contentDescription = null); Spacer(Modifier.width(8.dp)) }
                Text(stopButtonLabel(ui.running, ui.fixSearching, ui.agentRunning), style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            val m = modifier.heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp)
            // 作成直後の自動探索（fixSearching）を止めるのはここだけ（ホームのカードに同じボタンを置かない）。塗りは主カードに譲る（INV-09）。
            if (secondary && !ui.running) MagiOutlinedButton(onClick = { vm.stop() }, modifier = m, contentPadding = pad, content = stopContent)
            else Button(onClick = { vm.stop() }, modifier = m, contentPadding = pad,
                colors = ButtonDefaults.buttonColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer), content = stopContent)
        }
        else -> {
            // [統一] ラベル「勤務表をつくる」＝本最適化（思考誘導カードの大ボタンと同一動作）。
            //   [3.126.0] 「下書きをつくる」補助はユーザー判断で撤去済み＝作成導線はこの1本。
            // ホームでは思考誘導カードの大ボタンが主操作＝下部バーは外枠に落とす（主操作は画面に 1 つ、統合仕様 INV-09）。
            val label = if (!ui.hasResult) "勤務表をつくる" else "再作成"
            val content: @Composable RowScope.() -> Unit = {
                if (showIcon) { Icon(Icons.Filled.PlayArrow, contentDescription = null); Spacer(Modifier.width(8.dp)) }
                Text(label, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            val m = modifier.heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp)
            val same = ui.sameResult
            val demoted = ui.hasResult && same != null && rerunDemoted(same.hard, same.floor, sameResultVisible(same, ui.stateKey, ui.schedule))
            when (val mode = rerunFooter(demoted, secondary, ui.fixSearched && ui.fixSuggestions.none { it.deltaHard < 0 })) {
                RerunFooter.OUTLINED -> MagiOutlinedButton(onClick = { vm.runV6FullOptimize() }, modifier = m, contentPadding = pad, content = content)
                RerunFooter.FILLED -> MagiPrimaryButton(onClick = { vm.runV6FullOptimize() }, modifier = m, contentPadding = pad, content = content)
                // [3.721.0] 再作成しても同じ結果になる間は、塗りの主を変更案（案が無ければ問題一覧）へ譲る。
                RerunFooter.FIX_SEARCH, RerunFooter.PROBLEM_LIST -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pad = PaddingValues(horizontal = 12.dp)
                    MagiOutlinedButton(onClick = { vm.runV6FullOptimize() }, modifier = Modifier.weight(1f).heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp), contentPadding = pad) {
                        Text(label, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                    val fix = mode == RerunFooter.FIX_SEARCH
                    MagiPrimaryButton(onClick = { if (fix) vm.findFixSuggestions() else onShowList() }, modifier = Modifier.weight(1f).heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp), contentPadding = pad) {
                        Text(if (fix) PEEK_SEARCH_BUTTON else NO_FIX_LIST_BUTTON, style = MaterialTheme.typography.titleMedium, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BottomCommandBar(ui: UiState, vm: MagiViewModel, secondary: Boolean = false, onShowList: () -> Unit = {}, hideMake: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    // 一本指: 主要操作を画面下部に全幅・大ボタン(60dp)で常設。指の届く範囲で押し外しにくい。文脈で 停止/作成/最適化。
    // [DESIGN.md P3] 重い影(8dp)を廃し、surfaceContainer トーン＋軽い影(2dp)で本文から分離（melta-ui: 影より境界/トーン）。
    Surface(color = cs.surfaceContainer, tonalElevation = 2.dp, shadowElevation = 2.dp) {
        BoxWithConstraints {
        // [3.497.0/360dp 帯] 幅 390dp 未満で「元に戻す」「やり直し」が両方出ると主ボタンが 116dp まで潰れて
        //   ラベルが省略されるため、狭い端末と、2 つとも出ているときは補助2ボタンをアイコンだけにする（読み上げは従来どおり）。
        val narrow = this.maxWidth < 390.dp || (ui.canUndo && ui.canRedo && !ui.running)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = ScheduleLayoutMetrics.COMMAND_BAR_PAD_V_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ui.canUndo && !ui.running) {
                MagiOutlinedButton(
                    onClick = { vm.undo() },
                    modifier = Modifier.heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp).semantics { contentDescription = "直前の操作を元に戻す" },
                    contentPadding = if (narrow) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding,
                ) { if (narrow) Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null) else Text("元に戻す") }
                Spacer(Modifier.width(8.dp))
            }
            // [Web反映] やり直し（手動修正ループ）。元に戻した直後だけ出す。
            if (ui.canRedo && !ui.running) {
                MagiOutlinedButton(
                    onClick = { vm.redo() },
                    modifier = Modifier.heightIn(min = ScheduleLayoutMetrics.COMMAND_BUTTON_DP.dp).semantics { contentDescription = "元に戻した操作をやり直す" },
                    contentPadding = if (narrow) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding,
                ) { if (narrow) Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = null) else Text("やり直し") }
                Spacer(Modifier.width(8.dp))
            }
            if (hideMake) Spacer(Modifier.weight(1f)) else PrimaryCommandButton(ui, vm, Modifier.weight(1f), secondary = secondary, onShowList = onShowList)
        }
        }
    }
}


@Composable
internal fun MagiBottomNav(selected: Int, collapsed: Boolean = false, onExpand: () -> Unit = {}, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val items = listOf(
        Triple("ホーム", Icons.Filled.Home, "ホーム"),
        Triple("勤務表", Icons.Filled.DateRange, "勤務表"),
        Triple("編集", Icons.Filled.Edit, "初期設定と制約の編集"),
        Triple("分析", Icons.Filled.Assessment, "分析と違反"),
        Triple("設定", Icons.Filled.Settings, "設定とデータ"),
    )
    // 既定の選択色（secondaryContainer）はバーの地と見分けられず、いまどのタブかが見えない。
    // [リデザイン B段 手順15] 淡い primaryContainer もバーの地（surfaceContainerHigh）と 1.03:1 で同じく見えない。
    //   選択＝primary のカプセル＋onPrimary のアイコン（バーの地と 5.21:1）、非選択＝onSurfaceVariant（既定と同じ値を明示）。
    val itemColors = NavigationBarItemDefaults.colors(
        indicatorColor = cs.primary, selectedIconColor = cs.onPrimary, selectedTextColor = cs.primary,
        unselectedIconColor = cs.onSurfaceVariant, unselectedTextColor = cs.onSurfaceVariant,
    )
    // 画面の端から浮かせた角丸の帯（不透明・境界線で分ける＝影を使わない）。縮むと今のタブだけの小さな帯になり、押すと広がる。
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge, border = BorderStroke(1.dp, cs.outline),
            modifier = if (collapsed) Modifier else Modifier.fillMaxWidth()) {
            if (collapsed) {
                val item = items[selected.coerceIn(0, items.lastIndex)]
                Row(Modifier.clickable(onClickLabel = "タブを広げる", onClick = onExpand).heightIn(min = 48.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(item.second, contentDescription = null, tint = cs.primary)
                    Text(item.first, style = MaterialTheme.typography.labelLarge, color = cs.primary)
                }
            } else NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp, windowInsets = WindowInsets(0, 0, 0, 0)) {
                items.forEachIndexed { i, item ->
                    NavigationBarItem(
                        selected = selected == i,
                        onClick = { onSelect(i) },
                        icon = { Icon(item.second, contentDescription = null) }, // [a11y] ラベル常時表示のためアイコンCDは重複回避で null
                        label = { Text(item.first, style = MaterialTheme.typography.labelMedium) },
                        alwaysShowLabel = true,
                        colors = itemColors,
                    )
                }
            }
        }
    }
}

/** 前回の計算が中断（プロセスkill等）された場合の復帰バナー。入力は復元済みで、ワンタップ再実行できる。 */

@Composable
internal fun InterruptedBanner(ui: UiState, onRerun: () -> Unit, onDismiss: () -> Unit) {
    if (!ui.interruptedRun || ui.running) return
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(INTERRUPTED_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(ui.interruptedInfo ?: "入力は自動保存済みです。再作成できます。",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            // 帯のボタンは外枠＝塗りの主ボタンは主カードの 1 つだけ（INV-09）。
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MagiOutlinedButton(onClick = onRerun, enabled = ui.loaded,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("再作成") }
                MagiTextButton(onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("閉じる") }
            }
        }
    }
}


/** [UX監査#3] CSV「データ全体（新規）」取込直後の次の一手。担当可否は全ON・必要人数と制約は空で
 *  始まる（意図的、3.320.0系）ため、そのまま最適化すると実運用と違う自由度になる。 */
@Composable
internal fun ImportGuidanceBanner(staff: Int, days: Int, onGoEdit: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = magiCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("取込が完了しました（職員 ${staff}名・${days}日）", style = MaterialTheme.typography.titleMedium)
            Text("担当はすべて可、必要人数と制約は未設定で取り込みました。年間マスターで決めてください。",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MagiOutlinedButton(onClick = onGoEdit, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("年間マスターを開く") }
                MagiTextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("閉じる") }
            }
        }
    }
}

@Composable
internal fun EmptyStateCard(onOpen: () -> Unit, onSample: () -> Unit, onNew: () -> Unit, loading: Boolean = false) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
            Text(EMPTY_STATE_TITLE, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            // 読込中は補足を 1 文で言い、3 つのボタンを押せなくする（二重に開かない）。
            Text(emptyStateSubtitle(loading),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            MagiPrimaryButton(onClick = onOpen, enabled = !loading, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text("データを開く", style = MaterialTheme.typography.labelLarge)
            }
            MagiOutlinedButton(onClick = onSample, enabled = !loading, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text("サンプルで試す", style = MaterialTheme.typography.labelLarge)
            }
            // [⛏6] ゼロから作る起点。最小データで開始し、編集タブ(年次マスター)へ誘導する。
            MagiOutlinedButton(onClick = onNew, enabled = !loading, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text("新規につくる（空から）", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}




/** 勤務表タブの状態の 1 行（G2-1）。必須違反は error 色、巡回の先頭へ行けるときだけ押せる。 */
@Composable
internal fun ScheduleStateRow(line: ScheduleStateLine, onTour: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val color = if (line.hard) cs.error else cs.onSurfaceVariant
    val mod = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Box(if (line.tourFirst) mod.clickable(onClick = onTour) else mod, contentAlignment = Alignment.CenterStart) {
        Text(line.text, color = color, style = MaterialTheme.typography.bodyMedium, maxLines = a11yMaxLines(LocalDensity.current.fontScale), overflow = TextOverflow.Ellipsis)
    }
}

/** 必須違反の一覧の人員不足の 1 行。巡回できる行が 1 つも無いときは「ほかに」と言わず、開く場所を添える。 */
internal fun hardListCovULine(noRows: Boolean, covU: Int): String? =
    if (noRows && covU > 0) "人員不足 ${covU}人（日の印から開けます）" else tourCovULine(covU)

/** 勤務表タブ上部の「必須 N ▼」。押すと下のパネルを問題一覧で開く（[ProblemListPanel]。旧: ModalBottomSheet、3.718.0）。 */
@Composable
internal fun HardListChip(hard: String, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onOpen, color = cs.errorContainer, shape = MagiCorners.capsule,
        modifier = Modifier.heightIn(min = 48.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("必須 $hard ▼", color = cs.onErrorContainer, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

/**
 * [3.718.0] 下 1/3 のパネルの問題一覧（2026-10-18 ユーザー指示「制約違反を見ながら勤務表を修正したい」）。必須 1 件 1 行に続けて要調整。
 * 行を押すとパネルは閉じずに表をそのセルへ送って強調し、選んだ行の 1 行をパネルの先頭に出す（目線を動かさない）。主は「直し方を見る」1 つ（INV-09）。
 * 形（2026-10-29 画面案）: 大きな題「問題」＋件数、行は印・名前・理由の 2 段＋「開く」（そのセルのシート）、要調整は畳む。
 */
@Composable
internal fun ProblemListPanel(count: String, rows: List<ProblemRow>, staffNames: List<String>, picked: Int?, covULine: String?, onStart: () -> Unit,
                              onRow: (Int, ProblemRow) -> Unit, onOpen: (ProblemRow) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val topCorner = MaterialTheme.shapes.extraLarge
    Surface(modifier = modifier, color = cs.surfaceContainerLow, shape = topCorner.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)), tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val pickedRow = picked?.let { rows.getOrNull(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pickedRow != null) Text(pickedRow.line, style = MaterialTheme.typography.titleSmall, maxLines = a11yMaxLines(LocalDensity.current.fontScale), overflow = TextOverflow.Ellipsis,
                    color = if (pickedRow.hard) cs.error else cs.onSurface, modifier = Modifier.weight(1f))
                else Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(PROBLEM_LIST_TITLE, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                    Text(count, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "閉じる") }
            }
            if (rows.any { it.hard }) MagiPrimaryButton(onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(HARD_LIST_START_BUTTON) }
            val hardCount = rows.count { it.hard }
            val softCount = rows.size - hardCount
            var softOpen by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(picked) { if (picked != null && picked >= hardCount) softOpen = true }
            val listState = rememberLazyListState()
            // 戻ったら見ていた行（または次の問題）まで送る。要調整の行は畳みの行の 1 つ後ろから。
            LaunchedEffect(picked, softOpen) { picked?.let { listState.animateScrollToItem(if (it < hardCount) it else it + 1) } }
            fun parts(r: ProblemRow) = problemRowParts(r.line, if (r.family == "covU") null else staffNames.getOrNull(r.staff))
            @Composable fun openButton(r: ProblemRow) = OutlinedButton(onClick = { onOpen(r) }, shape = MagiCorners.capsule,
                modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text(PROBLEM_OPEN_BUTTON) }
            LazyColumn(Modifier.weight(1f, fill = false), state = listState) {
                itemsIndexed(rows.take(hardCount)) { idx, r ->
                    val (name, reason) = parts(r)
                    ProblemItemRow(name, reason, if (r.wishOnly) WISH_ONLY_TAG else null, magiWarnColors().second, selected = idx == picked,
                        lead = { HardMark() }, trailing = { openButton(r) }) { onRow(idx, r) }
                }
                if (softCount > 0) item {
                    MagiGroupRow(softFoldLabel(softCount), trailing = if (softOpen) "▾" else "▸", divider = softOpen, color = cs.onSurface, open = softOpen) { softOpen = !softOpen }
                }
                if (softOpen) itemsIndexed(rows.drop(hardCount)) { k, r ->
                    val idx = hardCount + k
                    val (name, reason) = parts(r)
                    ProblemItemRow(name, reason, selected = idx == picked, divider = k < softCount - 1,
                        lead = { HardMark(MagiAccent.orange) }, trailing = { openButton(r) }) { onRow(idx, r) }
                }
                covULine?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) } }
            }
        }
    }
}
