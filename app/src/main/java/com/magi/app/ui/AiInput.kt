package com.magi.app.ui

import com.magi.app.model.AllHandsRow
import com.magi.app.model.C1Row
import com.magi.app.model.C3Row
import com.magi.app.model.FreeDayRow
import com.magi.app.model.GapRow
import com.magi.app.model.MagiState
import com.magi.app.model.Range
import com.magi.app.model.ShiftRole
import com.magi.app.v6.MirrorKeys
import java.text.Normalizer

internal const val AI_UNAVAILABLE = "この端末では端末内の AI（Gemini Nano）を使えません（対応機種・AICore が必要です）"
internal const val AI_PREPARING = "AI の準備中です（端末が AI のモデルを取得しています）。しばらくしてからもう一度押してください"
internal const val AI_FAILED = "AI の読み取りに失敗しました。もう一度押すか、文を短くしてください"
internal const val AI_UNGROUNDED = "AI の答えが分析の結果と合いませんでした。もう一度押してください"
internal const val AI_NO_ANSWER = "AI が答えを返しませんでした。言い方を変えてもう一度押してください"

/**
 * 端末内の生成 AI（AICore の Gemini Nano）で、利用者が書いた文を希望・ルールに直す（3.727.141）。
 * AI には「1 行 1 件・縦棒区切り」の単純な形だけを書かせ、名前・記号・日付の照合と検査はここで決まった手順どおりに行う
 * （AI の出力は信用しない＝実在しない職員・シフト・日、範囲外の数は捨てて理由を返す。登録の前に必ず画面で確かめる）。
 * 最適化の計算には使わない（論文の評価で LLM は組合せの制約を守り切れず、1 回に秒単位かかる）。Android に依存しない＝ホストで試験できる。
 */
object AiInput {
    /** 端末内の窓（約 4,000 トークン）に収めるための入力の上限（文字数）。 */
    const val MAX_INPUT_CHARS = 1_200
    /** 要約に渡すログの上限（日本語は 1 文字 1 トークン以上になり得る＝指示と出力を足して窓に収まる量）。 */
    const val MAX_LOG_CHARS = 1_500

    /** ML Kit の GenAiException.ErrorCode（1.0.0-beta5）のうち言い方を分けるもの。ここは Android に依存しないので値を写す。 */
    internal object GenAiCode {
        const val REQUEST_POLICY = 4
        const val NOT_AVAILABLE = 8
        const val BUSY = 9
        const val RESPONSE_POLICY = 11
        const val REQUEST_TOO_LARGE = 12
        const val GENERATION_POLICY = 15
        const val NOT_SUPPORTED = 16
        const val BATTERY_QUOTA = 27
        const val BACKGROUND_BLOCKED = 30
        const val NO_DISK_SPACE = 501
        const val NEEDS_SYSTEM_UPDATE = 604
        const val AICORE_INCOMPATIBLE = -101
        const val INVALID_IMAGE = -102
    }

    /** その 1 回の入力だけの失敗か（入力・答えが AI の方針検査を通らなかった）。そうなら、ほかの入力は続けて試せる。 */
    fun failsThisInputOnly(code: Int): Boolean = code == GenAiCode.REQUEST_POLICY || code == GenAiCode.RESPONSE_POLICY || code == GenAiCode.GENERATION_POLICY

    /** 生成の失敗 [code]（[GenAiCode]）を、何が起きて次に何をすればよいかの文に。[retryAfterMs] は端末が示した待ち時間。[image]＝画像の読み取り（押し直すボタンも短くする文も無い）。 */
    fun failMessage(code: Int, retryAfterMs: Long? = null, image: Boolean = false): String {
        val again = if (image) "もう一度画像を選んでください" else "もう一度押してください"
        return when (code) {
            GenAiCode.BUSY -> "AI が混み合っていて答えを返せませんでした。数秒おいてから$again"
            GenAiCode.BATTERY_QUOTA -> "このアプリが AI を使える量（電池の割り当て。1 日あたりなど長い期間で決まる）が上限に達しました。${waitText(retryAfterMs)}$again"
            GenAiCode.BACKGROUND_BLOCKED -> "アプリが前面に無かったため AI を使えませんでした。画面を開いたまま$again"
            GenAiCode.REQUEST_TOO_LARGE -> if (image) "AI に渡す内容（画像とシフトの一覧）が端末の上限を超えたため、読み取れませんでした。$AI_IMAGE_USE_CSV"
                else "AI に渡す内容（職員・シフトの一覧を含む）が端末の上限を超えました。文を短くしてください"
            GenAiCode.NO_DISK_SPACE -> "端末の空き容量が足りず、AI を使えません"
            GenAiCode.NEEDS_SYSTEM_UPDATE, GenAiCode.AICORE_INCOMPATIBLE -> "AI を使うには端末のシステム（AICore）の更新が必要です"
            GenAiCode.NOT_AVAILABLE, GenAiCode.NOT_SUPPORTED -> AI_UNAVAILABLE
            GenAiCode.INVALID_IMAGE -> "AI がこの画像を読めませんでした（コード $code）。別の写真を選んでください"
            else -> "AI の読み取りに失敗しました（コード $code）。" + if (image) again else "もう一度押すか、文を短くしてください"
        }
    }

    private fun waitText(ms: Long?): String = when {
        ms == null || ms <= 0 -> "しばらくおいてから"
        ms < 60_000 -> "約 ${(ms + 999) / 1_000} 秒おいてから"
        else -> "約 ${(ms + 59_999) / 60_000} 分おいてから"
    }

    data class WishDraft(val staff: Int, val day: Int, val shift: Int, val line: String)
    sealed interface RuleDraft {
        val line: String
        /** 並びの行と、その入れ先の族。 */
        sealed interface Sequence : RuleDraft { val kigou: List<String>; val family: String }
        /** 入れない並び: 禁止の並び（cons3n）。[weak]＝できるだけ守る（回避の並び cons3mn）。 */
        data class Forbidden(override val kigou: List<String>, override val line: String, val weak: Boolean = false) : Sequence { override val family get() = if (weak) "cons3mn" else "cons3n" }
        /** 守るとよい並び（cons3）: 先頭のシフトを入れたら、続きもこの順。 */
        data class Wanted(override val kigou: List<String>, override val line: String) : Sequence { override val family get() = "cons3" }
        /** シフトの間隔（consGap）: [kigou] は、次に入れるまで [days] 日以上空ける（1 日に入れたら、次は 1＋[days] 日から）。 */
        data class Gap(val kigou: String, val days: Int, override val line: String) : RuleDraft
        /** 期間の制約（c1）: [days] 日の中に [kigou] を [min] 回以上。 */
        data class Period(val days: Int, val kigou: String, val min: Int, override val line: String) : RuleDraft
        /** 個人の回数の下限・上限。[lo]・[hi]＝読み取ったときの設定で埋めた値（確認の一覧に出す）、[saidLo]・[saidHi]＝文で言った側だけ（空欄＝決めない。登録のときにその時点の設定へ重ねる＝先の行の下限を次の行が消さない）。 */
        data class StaffRange(val staff: Int, val shift: Int, val lo: String, val hi: String, override val line: String,
            val saidLo: String = lo, val saidHi: String = hi) : RuleDraft
        /** 指定シフト以外の日（consFreeDay）: [period] ごとにグループ [group] の各職員を [kigou] 以外に [min] 日以上。 */
        data class FreeDay(val group: Int, val period: String, val kigou: List<String>, val min: Int, override val line: String) : RuleDraft
        /** 全員がそろう日（consAllHands）: [period] ごとにグループ [group] の全員が同じ日に [kigou] 以外へ就く日を [days] 日以上。 */
        data class AllHands(val group: Int, val period: String, val kigou: List<String>, val days: Int, override val line: String) : RuleDraft
    }
    /** 読めなかった行。[ask] があれば 1 問で聞き返せる（答えを [cells] の欄へ入れて読み直す＝[fill]）。[confirmed]＝利用者が確かめ済みの行（向き・強さをもう一度は聞かない）。 */
    data class Rejected(val line: String, val reason: String, val cells: List<String>? = null, val ask: Ask? = null, val confirmed: Boolean = false)
    enum class AskType { CHOICE, MULTI, NUMBER }
    /** 数の問いが聞いているもの: 回数・日数／日付／数える幅。文に出た数のうち、その種類の数だけを札にする。 */
    enum class NumberOf { COUNT, DAY, WINDOW }
    data class Option(val label: String, val value: String)
    /**
     * 聞き返しの 1 問: 欄 [slot] を札（[options]、CHOICE は 1 つ・MULTI は複数）か [min]〜[max] の数で埋める（NUMBER の [options] は文に出た数の札）。
     * 先頭の [lead] 枚は聞き取った文に近い札（[guide]）。[unit] は数の札に添える単位。[slot] が [WHOLE] の札は行そのもの（向き・強さの問い）。
     * [bare]＝文の数を札にしない（文の日をもう全部使った日の問い）。
     */
    data class Ask(
        val slot: Int, val question: String, val type: AskType, val options: List<Option> = emptyList(), val min: Int = 0, val max: Int = 0,
        val unit: String = "", val lead: Int = 0, val of: NumberOf = NumberOf.COUNT, val bare: Boolean = false,
    )
    data class Parsed<T>(val items: List<T>, val rejected: List<Rejected>)
    /** 札の値が行そのもの（1 欄ではない）の問いの [Ask.slot]。 */
    const val WHOLE = -1
    /** 確かめ済みの行の先頭の印（「確|禁止|…」）。向き・強さの確かめを繰り返さない。 */
    internal const val CONFIRMED = "確"
    /** 確かめ済みの印（「確|」）と、済んだ確かめだけを持つ印（「確ns|」＝残りの確かめを続けて聞く）。 */
    private val MARK = Regex("^確([a-z]*)\\|")
    // 「どこかで休み」＝並びから選ぶ話。後ろが場所・理由（「どこかへ出かけるので」「どこか調子が悪いので」）なら違う
    private const val PLACE = "[^、。]*(?:ので|から|ため|けど|行|出か|出掛|旅|遊|悪|痛|調子)"
    internal val SOMEWHERE = Regex("どこか(?!$PLACE)")
    /** 「のうちN日」で選んでもらう日の札の上限（土日は 1 か月に 10 日まで）。 */
    internal const val POOL_DAYS = 10
    /** 希望の行の印: 「どちらか」の日・シフトを札で選んだ。 */
    internal const val EITHER_DONE = "e"
    /** 「どちらか」の人・シフトの札で選んだ行（日はまだ選んでいない）。 */
    internal const val WHO_DONE = "s"
    /** 日を選び、ほかの言い方も確かめた行。 */
    internal const val ALL_DONE = "ex"
    /** 案内の行の先頭の印（「案内|見出し|文」）。登録せず、理由つきの一覧に出す。 */
    internal const val NOTE = "案内"

    fun wishPrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表の希望を読み取る係です。次の文に書かれた希望を、1行に1件「職員名|日|シフト記号」の形だけで出力してください。")
        append("日は数字だけ（例: 3）。複数の日はそれぞれ1行にします。職員・日・シフトのうち文に無いものは ? と書きます。希望が読み取れなければ何も出力しません。説明や前置きは書かないでください。\n")
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("期間: ").append(st.startDate).append("〜").append(st.endDate).append('\n')
        // 「3日から5日まで」を日ごとに開いた文が上限を超えるなら、開く前の文を渡す（後ろの希望を切り落とさない）
        append("文: ").append(resolveDays(st, text, expandRanges = true).let { if (it.length > MAX_INPUT_CHARS) resolveDays(st, text) else it }.take(MAX_INPUT_CHARS)).append('\n')
    }

    fun rulePrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表のルールを読み取る係です。次の文に書かれたルールを、1行に1件、次の7つの形のどれかだけで出力してください。文に無い欄は ? と書きます。説明や前置きは書かないでください。\n")
        // 欄の名前だけを見本にすると小さいモデルは「禁止|シフト記号|シフト記号」と書き写す（3.727.151 の音声検証）＝言い方と書き方の対で示す
        append("・並びの禁止（この順に続けて入れない）。「できれば」が付いていても同じ形で書く。例: 「夜勤の次の日に日勤は入れない」→ 禁止|夜勤|日勤（3日の並びならシフトを3つ）\n")
        append("・続けたい並び（先のシフトの次の日は、このシフトにする）。例: 「夜勤の次の日は休みにする」→ 守る|夜勤|休み\n")
        append("・同じシフトの間隔（次に入れるまで何日以上空けるか）。例: 「遅番は次の遅番まで5日以上空ける」→ 間隔|遅番|5\n")
        append("・期間の最低回数（何日の中に何回以上）。例: 「7日の中に休みを2回以上」→ 期間|7|休み|2\n")
        append("・個人の回数（1か月の下限と上限。決めない側は空欄）。例: 「Aさんの夜勤は月に3回まで」→ 回数|A|夜勤||3\n")
        append("・グループの各職員を期間ごとに指定シフト以外にする日数（期間は 毎週・第3週・12/14〜12/20）。例: 「新人は毎週、夜勤以外を2日以上」→ 以外|新人|毎週|夜勤|2\n")
        append("・グループの全員が同じ日にそろって出勤する日数（期間の書き方は上と同じ。出勤に数えないシフトを書く）。各職員ばらばらの日でよいなら上の「以外」。例: 「新人は毎週、全員そろって出勤する日を1日作る」→ 全員|新人|毎週|休|1\n")
        append("シフトは下のシフト記号か名前で書きます。例の職員・シフト・数は書き写さず、文に書かれたものだけを使います。\n")
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("グループ: ").append(st.groups.joinToString(", ") { if (it.kigou.isNotBlank() && it.kigou != it.name) "${it.name}（${it.kigou}）" else it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("文: ").append(resolveDays(st, text).take(MAX_INPUT_CHARS)).append('\n')
    }

    /** 期間の書き方を規則の形へ（漢数字の「第三週」→「第3週」、「〜」の前後の空白を詰める）。 */
    internal fun normalizePeriod(raw: String): String {
        val kanji = mapOf('一' to '1', '二' to '2', '三' to '3', '四' to '4', '五' to '5', '六' to '6')
        val s = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
        return Regex("第\\s*([一二三四五六0-9])\\s*週").replace(s) { m -> "第${kanji[m.groupValues[1][0]] ?: m.groupValues[1][0]}週" }
            .replace(Regex("\\s*([〜~～-])\\s*"), "$1")
    }

    /** 要約に渡す部分: ログの全文は窓に収まらないので、結果と原因を言う行だけを先頭から拾う。 */
    fun summarySource(log: String): String {
        val keys = listOf("状態:", "UnifiedCheck:", "必須の原因", "残存分析", "StopSummary", "設定ミス", "CoverageDiag", "ForbiddenDiag", "最適化 完了", "HF70")
        val picked = log.lines().map { it.trim() }.filter { l -> keys.any { l.contains(it) } }.distinct()
        val out = StringBuilder()
        for (l in picked) { if (out.length + l.length + 1 > MAX_LOG_CHARS) break; out.append(l).append('\n') }
        return out.toString()
    }

    /**
     * AI による分析に渡す事実（3.727.148）: 分析タブと同じ結論（状態・作成の終わり方・根拠・必須と要調整の内訳と理由・設定の問題・
     * 必須の原因・人員不足の緩和案・違反が集まる職員と日、3.727.149 で見落としやすい点 [oversight]）を日本語の箇条書きにし、残りの字数にログの結果の行（[log]）を足す。上限 [MAX_LOG_CHARS]。
     */
    fun analysisFacts(ui: UiState, log: String = "", oversight: List<String> = emptyList()): String {
        val out = ArrayList<String>()
        out += "状態: " + analysisSummary(ui, null).sentence
        ui.stopSummary?.let { stopExplanationOf(it, ui.breakdown) }?.let { out += "作成の終わり方: ${it.line}" }
        boundLineOf(ui.boundSummary, ui.bestHard.toInt())?.let { out += it }
        val t = analysisTriage(ui)
        for (r in t.blockers) out += "${if (r.family in MirrorKeys.hard) "必須違反" else "設定を変えないと残る"}: ${r.label} ${r.count}${r.unit}" + r.detail.let { if (it.isBlank()) "" else "（$it）" }
        for (r in t.issues) out += "設定の問題: ${r.label} ${r.count}件（${r.detail}）"
        for (l in oversight) out += "見落としやすい点: $l"
        for (r in t.searching.take(6)) out += "要調整: ${r.label} ${r.count}${r.unit}"
        for (b in ui.hardCauses.take(3)) out += "必須の原因: ${b.title}" + b.lines.take(2).joinToString("") { "／$it" }
        ui.coverageDiag?.relaxations?.take(3)?.forEach { out += "人員不足の緩和案: $it" }
        topCounts(ui.violationCells.keys.mapNotNull { VioKey.first(it) } + ui.countViolations.keys.mapNotNull { VioKey.first(it) })
            .mapNotNull { (i, n) -> ui.staffNames.getOrNull(i)?.let { "${it}さん ${n}件" } }
            .takeIf { it.isNotEmpty() }?.let { out += "違反が多い職員: " + it.joinToString("、") }
        topCounts(ui.violationCells.keys.mapNotNull { VioKey.dayOf(it) } + ui.needViolations.keys.mapNotNull { VioKey.dayOf(it) })
            .map { (j, n) -> "${DayText.full(ui.startDate, j)} ${n}件" }
            .takeIf { it.isNotEmpty() }?.let { out += "違反が多い日: " + it.joinToString("、") }
        val sb = StringBuilder()
        for (l in out) { if (sb.length + l.length + 1 > MAX_LOG_CHARS) break; sb.append("・").append(l).append('\n') }
        val rest = summarySource(log).lines().filter { it.isNotBlank() }
        if (rest.isNotEmpty() && sb.length < MAX_LOG_CHARS - 40) {
            sb.append("記録:\n")
            for (l in rest) { if (sb.length + l.length + 1 > MAX_LOG_CHARS) break; sb.append(l).append('\n') }
        }
        return sb.toString()
    }

    /** 次の一手の行き先（3.727.150）。 */
    sealed interface NextAction {
        data object FindFix : NextAction
        data class OpenSetting(val kind: com.magi.app.v6.IssueKind?) : NextAction
        data class ShowDay(val day: Int) : NextAction
        data class ShowStaff(val staff: Int, val day: Int) : NextAction
        data object ViewTable : NextAction
    }
    /** 次の一手の候補: ボタンの文言 [label]、MAGI が言える理由 [why]。 */
    data class NextStep(val label: String, val why: String, val action: NextAction)

    /**
     * 次の一手の候補（3.727.150、思考誘導）: MAGI が決まった順で作り、AI はこの中から選ぶだけ（AI が使えなければ先頭）。
     * 順＝必須違反が集まる日 → 直し方を探す → 設定の問題 → 見落としやすい点 → 違反が集まる日（必須なし） → 表で全体を見る。5 件まで。
     */
    fun nextSteps(ui: UiState, st: MagiState?, found: List<com.magi.app.v6.OversightCheck.Finding>): List<NextStep> {
        val out = ArrayList<NextStep>()
        fun day(j: Int) = DayText.full(ui.startDate, j)
        val hardByDay = (ui.violationCells.filterValues { isHardCellViolation(it) }.keys + ui.needViolations.filterValues { isHardCellViolation(it) }.keys)
            .mapNotNull { VioKey.dayOf(it) }
        val hard = ui.bestHard.toInt()
        if (hard > 0) {
            topCounts(hardByDay, 1).firstOrNull()?.takeIf { it.second >= 2 }?.let { (j, n) ->
                out += NextStep("${day(j)} を勤務表で見る", "必須違反のうち ${n}件がこの日に集まっています", NextAction.ShowDay(j))
            }
            out += NextStep("直し方を探す", "必須違反 ${hardText(ui.breakdown, ui.bestHard)}を減らす手を探します", NextAction.FindFix)
        }
        val t = analysisTriage(ui)
        t.issues.firstOrNull()?.let { r -> out += NextStep(issueSettingsLabel(r.kind), "${r.label} ${r.count}件: ${r.detail}", NextAction.OpenSetting(r.kind)) }
        if (st != null) {
            val lines = oversightLines(st, found)
            found.zip(lines).firstOrNull()?.let { (f, line) ->
                val to = when (f) {
                    is com.magi.app.v6.OversightCheck.Finding.LongRun -> NextAction.ShowStaff(f.staff, f.from) to "${st.staff[f.staff].name}さんの連勤を見る"
                    is com.magi.app.v6.OversightCheck.Finding.ShiftSpread -> NextAction.ShowStaff(f.most, 0) to "${st.staff[f.most].name}さんの勤務を見る"
                    is com.magi.app.v6.OversightCheck.Finding.FewWeekendsOff -> NextAction.ShowStaff(f.staff, 0) to "${st.staff[f.staff].name}さんの勤務を見る"
                    is com.magi.app.v6.OversightCheck.Finding.ScatteredOff -> NextAction.ShowStaff(f.staff, 0) to "${st.staff[f.staff].name}さんの勤務を見る"
                    is com.magi.app.v6.OversightCheck.Finding.ThinDay -> NextAction.ShowDay(f.day) to "${day(f.day)} を勤務表で見る"
                    is com.magi.app.v6.OversightCheck.Finding.SkillGap -> NextAction.ShowDay(f.days.first()) to "${day(f.days.first())} を勤務表で見る"
                }
                out += NextStep(to.second, line, to.first)
            }
        }
        if (hard == 0) {
            val all = (ui.violationCells.keys + ui.needViolations.keys).mapNotNull { VioKey.dayOf(it) }
            topCounts(all, 1).firstOrNull()?.takeIf { it.second >= 2 }?.let { (j, n) ->
                out += NextStep("${day(j)} を勤務表で見る", "要調整 ${n}件がこの日に集まっています", NextAction.ShowDay(j))
            }
        }
        out += NextStep("表で全体を見る", "勤務表の全体を見て確かめます", NextAction.ViewTable)
        return out.distinctBy { it.action }.take(5)
    }

    fun guidePrompt(facts: String, steps: List<NextStep>): String = buildString {
        append("あなたは看護師長の相談役です。次の事実を読み、候補から今いちばん先にすべきことを1つ選んでください。")
        append("出力は次の3行の形だけにします。事実に無い数・人・日、記号や英語は書きません。\n")
        append("番号: 候補の番号\n理由: 1〜2文\n助言: 見落としやすい点があれば1文（無ければこの行は書かない）\n")
        append("候補:\n")
        steps.forEachIndexed { n, s -> append(n + 1).append(". ").append(s.label).append("（").append(s.why).append("）\n") }
        append("事実:\n").append(facts.take(MAX_LOG_CHARS))
    }

    /** AI の答えから選んだ候補（0 始まり）と、理由・助言の文。番号が読めない・範囲外なら null。 */
    fun parseGuide(out: String, count: Int): Pair<Int, String>? {
        val s = Normalizer.normalize(out, Normalizer.Form.NFKC)
        val n = Regex("番号\\s*[:：]\\s*(\\d+)").find(s)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..count } ?: return null
        val text = s.lines().map { it.trim() }.mapNotNull { l ->
            Regex("^(理由|助言)\\s*[:：]\\s*(.+)$").find(l)?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }
        }.joinToString("\n")
        return (n - 1) to text
    }

    /** 見落としやすい点（[com.magi.app.v6.OversightCheck]）を 1 行ずつの日本語に。 */
    fun oversightLines(st: MagiState, found: List<com.magi.app.v6.OversightCheck.Finding>): List<String> = found.mapNotNull { f ->
        val staff = when (f) {
            is com.magi.app.v6.OversightCheck.Finding.LongRun -> listOf(f.staff)
            is com.magi.app.v6.OversightCheck.Finding.ShiftSpread -> listOf(f.most, f.least)
            is com.magi.app.v6.OversightCheck.Finding.FewWeekendsOff -> listOf(f.staff)
            is com.magi.app.v6.OversightCheck.Finding.ScatteredOff -> listOf(f.staff)
            else -> emptyList()
        }
        if (staff.any { it !in st.staff.indices }) return@mapNotNull null
        fun who(i: Int) = st.staff[i].name
        when (f) {
            is com.magi.app.v6.OversightCheck.Finding.LongRun ->
                "最長の連勤: ${who(f.staff)}さん ${f.days}日（${DayText.range(st.startDate, f.from, f.from + f.days - 1)}）。全員の中央値は ${f.median}日"
            is com.magi.app.v6.OversightCheck.Finding.ShiftSpread ->
                "${st.shifts.getOrNull(f.shift)?.kigou ?: return@mapNotNull null} の回数の差: ${who(f.most)}さん ${f.mostCount}回・${who(f.least)}さん ${f.leastCount}回（担当できる人の中で）"
            is com.magi.app.v6.OversightCheck.Finding.FewWeekendsOff -> "土日の休みが少ない: ${who(f.staff)}さん ${f.count}日（全員の中央値 ${f.median}日）"
            is com.magi.app.v6.OversightCheck.Finding.ScatteredOff -> "1日だけの休みが多い: ${who(f.staff)}さん ${f.count}回（全員の中央値 ${f.median}回）"
            is com.magi.app.v6.OversightCheck.Finding.ThinDay -> "勤務の人数が少ない日: ${DayText.full(st.startDate, f.day)} ${f.working}人（日ごとの中央値 ${f.median}人）"
            is com.magi.app.v6.OversightCheck.Finding.SkillGap ->
                "スキルグループ「${st.skillGroups.getOrNull(f.skill)?.name ?: return@mapNotNull null}」が誰も勤務していない日: " +
                    f.days.take(5).joinToString("・") { DayText.short(st.startDate, it) } + (if (f.days.size > 5) " ほか" else "") + "（${f.days.size}日）"
        }
    }

    /** 多い順に 3 つ（同数は番号の小さい順）。 */
    private fun topCounts(keys: List<Int>, top: Int = 3): List<Pair<Int, Int>> =
        keys.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).take(top).map { it.key to it.value }


    /**
     * AI の要約を事実と照らす（3.727.148）: 文（「。」と改行で区切る）に出る数が [facts] に無い、または [staffNames] のうち事実に無い人が出る文は捨てる。
     * 残った文と捨てた文の数を返す（全部捨てたら null）。
     */
    fun groundedSummary(out: String, facts: String, staffNames: List<String>): Pair<String, Int>? {
        val num = Regex("\\d+(?:\\.\\d+)?")
        val known = num.findAll(Normalizer.normalize(facts, Normalizer.Form.NFKC)).map { it.value }.toSet()
        val absent = staffNames.filter { it.isNotBlank() && !facts.contains(it) }
        val kept = ArrayList<String>(); var dropped = 0
        for (line in out.lines()) {
            val parts = Regex("(?<=。)").split(line).filter { it.isNotBlank() }
            val ok = parts.filter { s ->
                val n = Normalizer.normalize(s, Normalizer.Form.NFKC)
                num.findAll(n).all { it.value in known } && absent.none { s.contains(it) }
            }
            dropped += parts.size - ok.size
            if (ok.isNotEmpty()) kept += ok.joinToString("").trim()
        }
        return if (kept.isEmpty()) null else kept.joinToString("\n") to dropped
    }

    /** 音声認識へ「優先して聞き取る語」として渡す一覧（`RecognizerIntent.EXTRA_BIASING_STRINGS`、3.727.143）:
     *  職員のフルネーム・空白で区切った姓と名・シフトの記号と名前・グループ名。重複を除き [MAX_VOCAB] 語まで（職員を先に）。 */
    fun vocabulary(st: MagiState): List<String> {
        val out = LinkedHashSet<String>()
        for (s in st.staff) {
            val n = s.name.trim()
            if (n.isEmpty()) continue
            out += n
            n.split(Regex("[\\s　]+")).filter { it.length >= 2 }.forEach { out += it }
        }
        for (sh in st.shifts) { if (sh.name.isNotBlank()) out += sh.name.trim(); if (sh.kigou.isNotBlank()) out += sh.kigou.trim() }
        for (g in st.groups) { if (g.name.isNotBlank()) out += g.name.trim() }
        return out.take(MAX_VOCAB)
    }
    const val MAX_VOCAB = 100

    /** 全角・半角と前後の空白・中黒の揺れを寄せる（照合用）。 */
    internal fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).replace(Regex("[\\s　・]"), "").lowercase()

    /** 職員名の照合: 名簿の字そのまま（札の値）→ 空白・全角半角を寄せて → 異体字を寄せて（音声の「高」で名簿の「髙」に当てる）→ 部分一致。どの段も 1 人だけのときに決める（同じ名前は [sameNamed]）。 */
    internal fun matchStaff(st: MagiState, raw: String): Int? {
        val plain = raw.trim().removeSuffix("さん")
        if (plain.isNotEmpty()) st.staff.indices.filter { st.staff[it].name.trim() == plain }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        val asWritten = norm(raw).removeSuffix("さん")
        if (asWritten.isNotEmpty()) st.staff.indices.filter { norm(st.staff[it].name) == asWritten }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        val q = fold(raw).removeSuffix("さん")
        if (q.isEmpty()) return null
        val names = st.staff.map { fold(it.name) }
        // 寄せると同じ名前になる人が 2 人いれば決めない＝札で聞く（札の値は名簿の名前そのもの＝名簿どおりの字で決まる）
        names.indices.filter { names[it] == q }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        if (q.length < 2) return null   // 1 文字の部分一致は別人を拾いやすい
        val partial = names.indices.filter { names[it].contains(q) || q.contains(names[it]) }
        if (partial.isNotEmpty()) return partial.singleOrNull()
        // 音声入力の漢字違い（福澤→福沢など）: 3 文字以上で 1 文字違いが 1 人だけなら同じ人とみなす（確認画面で必ず見せる）
        if (q.length < 3) return null
        return names.indices.filter { names[it].length >= 3 && editDistanceAtMostOne(names[it], q) }.singleOrNull()
    }

    /** [raw] に当たる職員が 2 人以上いて、名前がまったく同じか（札の字も同じになり選べない＝聞かずに [SAME_NAME] で知らせる）。 */
    internal fun sameNamed(st: MagiState, raw: String): Boolean {
        val names = st.staff.map { it.name.trim() }.filter { it.isNotEmpty() }
        val plain = raw.trim().removeSuffix("さん"); val q = fold(raw).removeSuffix("さん")
        if (q.isEmpty() || names.count { it == plain } > 1) return q.isNotEmpty()
        if (plain in names) return false
        val hit = names.filter { n -> fold(n).let { it == q || (q.length >= 2 && (it.contains(q) || q.contains(it))) } }
        return hit.size > 1 && hit.distinct().size == 1
    }
    // シフトの名前ではない欄: 勤務そのもの（「夜勤の次の日は勤務を入れないで」は休みの話）・日や数・全員
    private val NOT_SHIFT = Regex("^(?:(?:出勤|勤務|仕事|しごと|シフト|予定|(?:ほか|他|別)(?:の(?:シフト|勤務))?|何か|なにか|何も|なにも|全員|みんな|職員|スタッフ)日?)$|[0-9?]|次|翌|前の日|前日|連|続|以上|以内|まで|^$")
    internal const val SAME_NAME = "$AI_IMAGE_SAME_NAME。編集タブ＞職員管理で名前を区別してから入れてください"

    /** 置き換え・挿入・削除のどれか 1 回以内で同じになるか。 */
    internal fun editDistanceAtMostOne(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var diff = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++diff > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return diff + (a.length - i) + (b.length - j) <= 1
    }

    /** シフトの照合: 記号そのまま（札の値。「D」と「d」、「・」も別の記号）→ 全角・半角・大小を寄せた記号（2 つ以上に当たれば決めない＝聞く）→ 名前。 */
    internal fun matchShift(st: MagiState, raw: String): Int? {
        val plain = raw.trim()
        if (plain.isNotEmpty()) st.shifts.indexOfFirst { it.kigou.trim() == plain }.takeIf { it >= 0 }?.let { return it }
        val q = norm(raw)
        if (q.isEmpty()) return null
        st.shifts.indices.filter { norm(st.shifts[it].kigou) == q }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        st.shifts.indexOfFirst { it.name.isNotBlank() && norm(it.name) == q }.takeIf { it >= 0 }?.let { return it }
        return synonymShift(st, q)
    }

    /** 休みと有給の言い換え（3.727.153）。夜・朝・遅いほうのように複数のシフトに当たり得る語は入れない＝聞き返す。 */
    private val REST_WORDS = listOf("休み", "お休み", "おやすみ", "やすみ", "公休", "休日")
    private val PAID_WORDS = listOf("有給", "有休", "有給休暇", "年休", "年次休暇")
    internal val SHIFT_SYNONYMS = REST_WORDS + PAID_WORDS

    /** 言い換え [q]（[norm] 済み）→ 休みの役割のシフト、または記号「有」か名前に「有給」を含むシフト。 */
    internal fun synonymShift(st: MagiState, q: String): Int? = when (q) {
        in REST_WORDS.map(::norm) -> st.shifts.indexOfFirst { it.role == com.magi.app.model.ShiftRole.Rest }
        in PAID_WORDS.map(::norm) -> st.shifts.indexOfFirst { norm(it.kigou) == norm("有") || it.name.contains("有給") }
        else -> -1
    }.takeIf { it >= 0 }

    /** 日: 「3」「3日」「12/3」「12月3日」（月は期間の月と合うときだけ）→ 0 始まり。 */
    internal fun matchDay(st: MagiState, raw: String): Int? {
        val s = Normalizer.normalize(raw, Normalizer.Form.NFKC).replace(Regex("\\(.*?\\)"), "").trim()   // 「12/24(木)」の曜日を外す
        val md = Regex("^(\\d{1,2})\\s*[/月]\\s*(\\d{1,2})\\s*日?$").find(s)
        val (month, day) = if (md != null) md.groupValues[1].toInt() to md.groupValues[2].toInt()
            else (Regex("^(\\d{1,2})\\s*日?$").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: return null).let { null to it }
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return null
        val t = st.dayCount
        for (j in 0 until t) {
            val d = start.plusDays(j.toLong())
            if (d.dayOfMonth == day && (month == null || d.monthValue == month)) return j
        }
        return null
    }

    /** 音声認識が常用字で返しがちな異体字（福澤→福沢 など）。照合の前に両側を寄せる。 */
    private val ITAIJI = mapOf('澤' to '沢', '邊' to '辺', '邉' to '辺', '齋' to '斎', '齊' to '斉', '髙' to '高', '﨑' to '崎',
        '嶋' to '島', '桒' to '桑', '濱' to '浜', '廣' to '広', '國' to '国', '櫻' to '桜', '眞' to '真', '德' to '徳')
    internal fun variant(c: Char): Char = ITAIJI[c] ?: c
    internal fun fold(s: String): String = norm(s).map(::variant).joinToString("")

    /** [folded]（[fold] 済みの文）に [word] が、[others] のもっと長い名前の一部としてではなく出てくるか（「桐ベテラン」で「ベテラン」を言ったことにしない）。 */
    internal fun saidAlone(folded: String, word: String, others: List<String>): Boolean {
        val w = fold(word)
        if (w.isEmpty()) return false
        var t = folded
        for (o in others.map(::fold).filter { it.length > w.length && it.contains(w) }.sortedByDescending { it.length }) t = t.replace(o, "□".repeat(o.length))
        return t.contains(w)
    }

    /** シフト [k] の名前・記号を文から探すとき（[saidAlone]）に、先に伏せる長い名前: シフトの名前・記号と、ほかのシフトの言い換え（「有休」の「休」は休みではない）。 */
    internal fun others(st: MagiState, k: Int): List<String> = st.shifts.flatMap { listOf(it.kigou, it.name) } + SHIFT_SYNONYMS.filter { w -> synonymShift(st, norm(w))?.let { it != k } == true }

    /** 文に出てくる数（算用数字・漢数字、「N週間」は 7N 日も）。 */
    internal fun numbersIn(text: String): Set<Int> {
        val s = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val out = HashSet<Int>()
        Regex("\\d{1,3}").findAll(s).forEach { out += it.value.toInt() }
        val d = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        Regex("[一二三四五六七八九十]+").findAll(s).forEach { m ->
            val v = m.value
            val n = if ('十' in v) (d[v.substringBefore('十').singleOrNull()] ?: if (v.startsWith('十')) 1 else null)?.let { it * 10 + (d[v.substringAfter('十').singleOrNull()] ?: 0) }
                else v.singleOrNull()?.let { d[it] }
            n?.let { out += it }
        }
        Regex("(\\d{1,2}|[一二三四五六七八九])\\s*週間").findAll(s).forEach { m -> (m.groupValues[1].toIntOrNull() ?: d[m.groupValues[1][0]])?.let { out += it * 7 } }
        return out
    }

    /** 数字・漢数字（一〜三十一）の値。 */
    internal fun numeral(s: String): Int? = s.toIntOrNull() ?: "一二三四五六七八九".let { d ->
        fun digit(x: String, empty: Int) = if (x.isEmpty()) empty else x.singleOrNull()?.let { d.indexOf(it) + 1 }?.takeIf { it > 0 }
        if ('十' !in s) digit(s, 0)?.takeIf { it > 0 } else digit(s.substringBefore('十'), 1)?.let { tens -> digit(s.substringAfter('十'), 0)?.let { tens * 10 + it } }
    }

    /** 決まりの形で読んだ数 1 つ: [at]＝文での位置、[window]＝数える幅か（でなければ回数・日数）、[monthly]＝月の回数の形（「月9日以内」）か、幅の中の日数の形（「6日に1日」＝false）か（null＝どちらにも使う）。 */
    internal class Shape(val at: Int, val value: Int, val window: Boolean, val monthly: Boolean? = false, val win: Int? = null)

    /** ルールの入口だけの数の読み（[Heard.ruleSaid]）: 数える幅・回数（日数）、範囲で言った 2 つの数、「N日働いたらM日休む」の N+M 日。 */
    internal class RuleSaid(val shapes: List<Shape> = emptyList(), val ranges: Set<Pair<Int, Int>> = emptySet(), val cycle: Int? = null) {
        val windows: Set<Int> = shapes.filter { it.window }.map { it.value }.toSet()
        val counts: Set<Int> = shapes.filter { !it.window }.map { it.value }.toSet()
    }

    private const val NUMERAL = "([0-9]{1,2}|[一二三四五六七八九十]{1,3})"
    // 数の途中・記号に付いた数字（「A4」）・月つきの日付の日からは始めない
    private const val NUM_HEAD = "(?<![0-9a-zA-Z/月一二三四五六七八九十])"
    private const val RANGE_LINK = "(?:から|[-‐–−ー－〜~～])"
    // 日付の言い方（「1日から」「1日まで」「1日と2日」「1日だけ」）・順番・幅の「M日」は日数にしない
    private const val DAYS_NOT_DATE = "(?!間|目|以内|ごと|毎|おき|連続|連休|から|まで|より|以降|以前|頃|ごろ|だけ|" +
        // 「7日に2日、14日に4日は入れて」の 14 日は、次の決まりの幅
        "[と、,・や]?[0-9一二三四五六七八九十]+日(?!間?(?:[にで]|の中|のなか|のうち|の内)[にで]?[0-9一二三四五六七八九十]+日))"
    // 「月9日」の月（「12月」「今月」「来月」は日付の月）
    private const val MONTH_HEAD = "(?<![0-9一二三四五六七八九十今来先翌同前毎当])(?<!次の)月に?(?:は|で)?"
    private val N_IN_M = Regex("$NUM_HEAD${NUMERAL}日間?[にで]${NUMERAL}日$DAYS_NOT_DATE")
    private val AFTER_WINDOW = Regex("(?:$NUM_HEAD${NUMERAL}日間?(?:の中|のなか|のうち|の内|の間|のあいだ|以内)(?:に|で|は|には|では)?|$NUM_HEAD${NUMERAL}週間(?:に|で|は|には|では|の中に|のなかに|のうちに?)?" +
        "|毎週|週に|週ごとに|第[1-6一二三四五六]週目?(?:に|は|で|も|には|では|の中に|のうちに?)?)[、,]?${NUMERAL}日$DAYS_NOT_DATE")
    private val PER_DAYS = Regex("$NUM_HEAD${NUMERAL}日につき(?=[^。]*?[0-9一二三四五六七八九十]+(?:回|度|日))")
    private val MONTH_WITHIN = Regex("(?:毎月|$MONTH_HEAD)${NUMERAL}日以内")
    private val MONTH_SPAN = Regex("$MONTH_HEAD${NUMERAL}日?$RANGE_LINK${NUMERAL}日(?:まで)?")
    private val KANJI_SPAN = Regex("(?<![0-9一二三四五六七八九十])([一二三四五六七八九十]{1,3})(?:$RANGE_LINK|[、,・])${NUMERAL}(?:回|度)")
    private val ANY_SPAN = Regex("$NUM_HEAD${NUMERAL}(?:日|回|度)?(?:$RANGE_LINK|[、,・])${NUMERAL}(?:日|回|度)")
    private val WORK_REST = Regex("$NUM_HEAD${NUMERAL}日間?(?:連続で?|連続して|続けて)?(?:働い|勤務し|出勤し)た(?:ら|(?:あと|後)(?:は|に)?|(?=(?:その)?(?:次の日|翌日)))、?(?:(?:その)?(?:次の日|翌日)(?:は|に)?、?(?=お?休)|${NUMERAL}(日|回)(?:は|間は?)?(?:必ず)?(?=お?休))")

    // 幅を言った後ろに「、M日は<シフト>」と続けた形（「5日に1日は休み、2日は夜勤」の 2 日）。後ろにシフトの語が続くものだけ
    private val NEXT_DAYS = Regex("^${NUMERAL}日(?:は|を|が|も)?(?:必ず|かならず)?")

    /** その行の数を探す範囲: 行のシフト・職員・グループの話と、月の回数の欄か（[monthly]。数える幅の中の日数の欄は false、どちらとも決まらない欄は null）。 */
    internal class Scope(val shifts: List<Int> = emptyList(), val staff: Int? = null, val group: Int? = null, val monthly: Boolean? = null)

    /** ルールの入口だけで数に数える形（希望の入口は「6日に」「1日は」を日付と読むので、[AiSentence] の種類分けは変えない）: 「6日に1日は休み」「1週間に2日は」「5日につき」（幅と日数）、
     * 「月9日以内」「月9日から11日まで」「月三〜五回」（回数）、「3日働いたら1日休む」（日数 1・幅 3+1 日）。[text] は [AiSentence.text] の形、[shiftWords] はシフトを指す語。 */
    private fun ruleShapes(st: MagiState, text: String, shiftWords: List<String>): RuleSaid {
        // 名前の中の数字（「A4」「三上」）は数として拾わない（[AiSentence] と同じ）
        val names = (st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) } + st.staff.flatMap { listOf(it.name) + it.name.trim().split(Regex("[\\s　]+")) })
            .map { w -> Normalizer.normalize(w, Normalizer.Form.NFKC).lowercase().filterNot(Char::isWhitespace).map(::variant).joinToString("") }
            .filter { w -> w.length >= 2 && w.any { it.isDigit() || it in "一二三四五六七八九十" } }.distinct().sortedByDescending { it.length }
        val s = names.fold(text) { t, w -> t.replace(w, "□".repeat(w.length)) }
        val shapes = ArrayList<Shape>(); val ranges = HashSet<Pair<Int, Int>>()
        fun v(m: MatchResult, g: Int) = numeral(m.groupValues[g])
        fun at(m: MatchResult, g: Int) = m.groups[g]?.range?.first ?: m.range.first
        // 幅 [most] 日を言った所 [end] の後ろに「、M日は<シフト>」と続けた数も、同じ幅の中の日数。幅 [n] を形で読んだときは、続きの所にもその幅を置く（続きのシフトの話から見える）
        fun more(end: Int, most: Int, n: Int?) {
            var p = end
            while (true) {
                val q = s.indexOfAny(charArrayOf('、', ',', '。', '!', '?'), p)
                if (q < 0 || s[q] !in "、,") return
                val m = NEXT_DAYS.find(s.substring(q + 1)) ?: return
                val c = v(m, 1)?.takeIf { it <= most } ?: return
                p = q + 1 + m.value.length
                if (shiftWords.none { text.startsWith(it, p) }) return
                shapes += Shape(q + 1, c, false, win = most)
                if (n != null) shapes += Shape(q + 1, n, true)
            }
        }
        N_IN_M.findAll(s).forEach { m ->
            val n = v(m, 1); val c = v(m, 2)
            if (n != null && c != null && c <= n) { shapes += Shape(at(m, 1), n, true); shapes += Shape(at(m, 2), c, false, win = n); more(m.range.last + 1, n, n) }
        }
        AFTER_WINDOW.findAll(s).forEach { m -> v(m, 1)?.let { shapes += Shape(at(m, 1), it, true) }; val most = v(m, 1) ?: v(m, 2)?.times(7) ?: 7; v(m, 3)?.takeIf { it <= most }?.let { shapes += Shape(at(m, 3), it, false, win = most); more(m.range.last + 1, most, null) } }
        PER_DAYS.findAll(s).forEach { m -> v(m, 1)?.let { shapes += Shape(at(m, 1), it, true) } }
        MONTH_WITHIN.findAll(s).forEach { m -> v(m, 1)?.let { shapes += Shape(at(m, 1), it, false, monthly = true) } }
        MONTH_SPAN.findAll(s).forEach { m ->
            val a = v(m, 1); val b = v(m, 2)
            if (a != null && b != null && a < b) { shapes += Shape(at(m, 1), a, false, monthly = true); shapes += Shape(at(m, 2), b, false, monthly = true); ranges += a to b }
        }
        KANJI_SPAN.findAll(s).forEach { m -> val a = v(m, 1); val b = v(m, 2); if (a != null && b != null && a < b) shapes += Shape(at(m, 1), a, false, monthly = null) }
        ANY_SPAN.findAll(s).forEach { m -> val a = v(m, 1); val b = v(m, 2); if (a != null && b != null && a < b) ranges += a to b }
        val rest = WORK_REST.find(s)
        val worked = rest?.let { v(it, 1) }; val off = rest?.let { if (it.groupValues[2].isEmpty()) 1 else v(it, 2) }
        if (worked != null && off != null && rest.groupValues[3] != "回") shapes += Shape(rest.range.first, off, false)
        return RuleSaid(shapes, ranges, if (worked != null && off != null) worked + off else null)
    }

    /**
     * 利用者が書いた・話した文 [text]（3.727.151）。AI が欄に書いた値は、文に出てくるものだけを信じる（出てこない職員・日・シフト・数は
     * AI の補い＝「?」に戻して札で聞き返す。音声の検証で、抜けた職員を全員ぶん並べる・日を作るのが見つかった）。
     * [check]=false は聞き返しの答えを読み直すとき（答えは文に無くてよい）＝札を文に近い順に並べるのにだけ使う。
     * [today]＝きょうの日付（「来月の9日」が何月の話かを決める。渡さなければ、今のデータの月かを聞く）。
     */
    class Heard(st: MagiState, written: String, val check: Boolean = true, private val weekdays: Boolean = true, skip: Set<Int> = emptySet(), private val today: java.time.LocalDate? = null) {
        val text: String = joinLines(st, written)
        /** 日の並びに開いた所の印つきの文（[AiSentence] へ渡すだけ。ほかは印を外した [resolved] を使う）。 */
        private val marked = resolveDaysMarked(st, text, expandRanges = true, weekdays = weekdays, today = today)
        private val resolved = unmarked(marked)
        /** ルールと「日を探す」の入口の照合用: 曜日・週の言い方は日ごとに開かない（開くと、AI が書いた日付の範囲が「文にある日」で通る）。 */
        internal fun unexpanded(): Heard = if (weekdays) flat else this
        private val flat: Heard by lazy { Heard(st, text, check, weekdays = false) }
        private val t = fold(text + " " + resolved)
        private val periodText = normalizePeriod(text)
        /** 数の種類（日付・回数・数える幅）と、複数の人を言った文の「誰の話か」。 */
        internal val said = AiSentence(st, marked, skip, wish = weekdays)
        /** 文に名前が出てくるだけの人（[AiSentence.passing]）。話の区切りから外してあり（「10日は佐藤さんの代わりに夜勤」の 10 日は山本の日）、その人の行は本人の希望かを確かめる。 */
        internal val aside: Set<Int> = skip
        internal fun focused(st: MagiState): Heard = if (!check || said.passing.isEmpty()) this else Heard(st, text, check, weekdays, said.passing, today)
        /** 文に出てくる数（種類を問わない）。言い直す前の日（「12日、いや13日」の 12）は数えない＝[resolveDays] の後の文から拾う。 */
        val numbers: Set<Int> get() = said.days + said.dates.map { it.second } + said.counts + said.windows
        /** 「第3週」と言った週の日付の書き方 → 「第3週」。AI が今月の日付で書いても週の言い方で登録する（日付で入れると、月を移した後は黙って効かなくなる）。 */
        internal val weeks: Map<String, String> = Regex("第[1-6]週").findAll(periodText).associate { rangeKey(resolveWeeks(st, it.value)) to it.value }
        fun has(word: String): Boolean = fold(word).let { it.isNotEmpty() && t.contains(it) }
        /** 名前は 2 文字の連なりが 1 つでも出てくれば言及とみなす（姓だけ・名だけ・異体字・敬称つき）。 */
        fun near(name: String): Int { val n = fold(name); return if (n.length < 2) (if (n.isNotEmpty() && t.contains(n)) 1 else 0) else (0..n.length - 2).count { t.contains(n.substring(it, it + 2)) } }
        fun staff(st: MagiState, i: Int) = near(st.staff[i].name) > 0 && !said.onlyInOthers(i)
        /** 文の名前が [i] 1 人に決まらないとき、当てはまる人たち（[AiSentence.namesakes]）。名簿どおりの字で姓名を言っていれば [i] に決まる（空）。 */
        internal fun namesakes(st: MagiState, i: Int): Set<Int> = if (norm(text).contains(norm(st.staff[i].name))) emptySet() else said.namesakes(i)
        /** ルールの入口で職員 [i] の名前を言ったか: [staff] と同じ読みで、シフトの名前・記号の中の字（シフト「山本番」の「山本」）は名前に数えない＝長い語から伏せてから探す。 */
        fun named(st: MagiState, i: Int): Boolean {
            val n = fold(st.staff[i].name)
            if (n.length < 2) return staff(st, i)
            val bare = st.shifts.flatMap { listOf(it.kigou, it.name) }.map(::fold).filter { it.length >= 3 }.distinct().sortedByDescending { it.length }.fold(t) { s, w -> s.replace(w, "□".repeat(w.length)) }
            return (0..n.length - 2).any { bare.contains(n.substring(it, it + 2)) } && !said.onlyInOthers(i)
        }
        fun shift(st: MagiState, k: Int) = others(st, k).let { all -> val t = if (weekdays) t else t.replace(WORK_DAYS, "＿勤務"); saidAlone(t, st.shifts[k].kigou, all) || saidAlone(t, st.shifts[k].name, all) } ||
            SHIFT_SYNONYMS.any { w -> has(w) && synonymShift(st, norm(w)) == k }
        fun group(st: MagiState, g: Int) = saidAlone(t, st.groups[g].name, st.groups.map { it.name } + st.shifts.flatMap { listOf(it.kigou, it.name) }) ||
            (st.groups[g].kigou.length >= 2 && has(st.groups[g].kigou))
        /** [ruleShapes] の数と、範囲を言った形（[AiMeaning.range]）を探す文: 範囲・週を日ごとに開く前の文（[said] は開いた後の文＝「9日から11日まで」の形が残らない）。どのシフト・誰の話で言った数かも、この文の区切りで見る。 */
        internal val raw: AiSentence by lazy { AiSentence(st, text, aside) }
        /** 文で言った、日をまたぐ並びと同じシフトの続け方。 */
        internal val orders: AiOrders by lazy { AiOrders(st, raw) }
        private val groupsIn: (String) -> Set<Int> = { part -> AiMeaning.groupsIn(st, part) }
        internal fun groupsOf(part: String): Set<Int> = groupsIn(part)
        /** ルールの入口（[unexpanded]）だけで足す、決まりの言い方の形の数（[ruleShapes]）。希望の入口の読みは変えない。 */
        internal val ruleSaid: RuleSaid by lazy { if (weekdays) RuleSaid() else ruleShapes(st, raw.text, st.shifts.indices.flatMap { raw.wordsOf(it) }) }
        /** 回数・日数、数える幅として言った数（照合と、数の問いの札）。 */
        internal val counts: Set<Int> get() = said.counts + ruleSaid.counts
        internal val windows: Set<Int> get() = said.windows + ruleSaid.windows
        /** [n] を回数・日数として言ったか（「3回」「2日以上」）。日付の「3日に」や人数の「3人」は数えない。 */
        fun count(n: Int) = n in counts
        /** [n] 日を数える幅として言ったか（「7日の中に」「2週間に」＝14）。 */
        fun window(n: Int) = n in windows
        /** [n] が、[of] の話で言った数か（「6日に1日は休み。山本さんの夜勤は月4回まで」の 1 は夜勤の回数ではない。月の回数と、幅の中の日数も互いに通さない）。 */
        internal fun count(n: Int, of: Scope): Boolean = n in said.counts || shapes(of).any { !it.window && it.value == n && (of.monthly == null || it.monthly == null || it.monthly == of.monthly) }
        internal fun window(n: Int, of: Scope): Boolean = n in said.windows || shapes(of).any { it.window && it.value == n }
        /** 形で読んだ日数 [n] を、[of] の話で何日の中の数として言ったか（「7日に2日、14日に4日」の 2 は 7）。 */
        internal fun windowsOf(n: Int, of: Scope): Set<Int> = shapes(of).filter { !it.window && it.value == n }.mapNotNull { it.win }.toSet()
        /** [n] 日を日付として言ったか（「次の日」から起こした日付は数えない: 「5日勤務した次の日は休み」の 6 日は、言った日付ではない）。 */
        internal fun dated(n: Int): Boolean = n in said.days && n in raw.days
        /** 職員 [staff] の話で、月の回数の形で言った数（「山本さんの休みは月9日から11日まで」の 9 と 11）。 */
        internal fun monthlyOf(staff: Int): Set<Int> = shapes(Scope(staff = staff)).filter { !it.window && it.monthly != false }.map { it.value }.toSet()

        /** [ruleSaid] の数のうち [of] の話のもの: そのシフトの話（職員を渡せばその人の話の中だけ）。シフトの決まらない行は職員の話、それも無ければ文の全体。
         * グループの行では、近い区切りで別のグループを言った数を除く。シフトをどこにも言わない文の数は、その行のシフトの数にもなる（[AiSentence.strays] と同じ見方）。 */
        private fun shapes(of: Scope): List<Shape> {
            val all = ruleSaid.shapes
            if (all.isEmpty()) return all
            val text = raw.text
            fun places(talk: String) = talk.split('。').filter { it.isNotEmpty() }.distinct().flatMap { part ->
                generateSequence(text.indexOf(part).takeIf { it >= 0 }) { p -> text.indexOf(part, p + 1).takeIf { it >= 0 } }.map { it until it + part.length }.toList()
            }
            val at = when { of.shifts.isNotEmpty() -> of.shifts.flatMap { places(raw.aroundShift(it, of.staff)) }; of.staff != null -> places(raw.talkOf(of.staff)); else -> listOf(text.indices) }
            fun owners(r: IntRange, p: Int): Set<Int> {
                val cuts = r.filter { text[it] == '、' || text[it] == ',' }
                val pieces = (listOf(r.first - 1) + cuts).zip(cuts + (r.last + 1)).map { (a, b) -> text.substring(a + 1, b) }
                val n = cuts.count { it < p }
                return ((n downTo 0) + (n + 1 until pieces.size)).firstNotNullOfOrNull { m -> groupsIn(pieces[m]).takeIf { it.isNotEmpty() } }.orEmpty()
            }
            val loose = if (of.shifts.isEmpty()) emptyList() else raw.sentences.filter { raw.shiftsSaid(it).isEmpty() }.flatMap(::places)
            val own = of.staff?.let { places(raw.talkOf(it)) }
            fun fits(r: IntRange, p: Int) = p in r && (of.group == null || owners(r, p).let { it.isEmpty() || of.group in it })
            return all.filter { s -> at.any { fits(it, s.at) } || (loose.any { fits(it, s.at) } && (own == null || own.any { s.at in it })) }
        }
        /** 期間の日 [j] を日付として言ったか（月つきで言った日付は月も合うときだけ）。 */
        fun day(st: MagiState, j: Int) = dateOf(st, j)?.let { it.dayOfMonth in said.days || (it.monthValue to it.dayOfMonth) in said.dates } == true
        fun everyone() = EVERYONE.any { has(it) }
        /** 文で言った日付の範囲の両端（期間の日の番号、0 始まり）: 「12/1〜12/7」「10日から5日間」「第2週」。範囲を書く欄（グループの日数の期間・「日を探す」）はここで照らす
         * （[said] は 1 日ずつに開いて持つので、AI が中の日を両端に書いた 12/2〜12/6 も通ってしまう）。 */
        internal val spans: List<Pair<Int, Int>> by lazy {
            val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return@lazy emptyList()
            val days = (0 until st.dayCount).map { start.plusDays(it.toLong()) }
            fun at(month: Int?, day: Int) = days.indexOfFirst { it.dayOfMonth == day && (month == null || it.monthValue == month) }.takeIf { it >= 0 }
            val out = ArrayList<Pair<Int, Int>>()
            fun add(a: Int?, b: Int?) { if (a != null && b != null && a <= b && (a to b) !in out) out += a to b }
            // 範囲の言い方は [resolveDays] が開くものと同じ（開かずに読んだ文から拾う。週の言い方は [resolveWeeks] が「12/8〜12/14」にしている）
            val to = "(?:から|[-‐–−ー－〜~～])"
            val inMonth = days.indices.filter { days[it].monthValue == start.monthValue }
            Regex("(月末|月初め|月はじめ|月初)の?\\s*(\\d{1,2})日間").findAll(Normalizer.normalize(text, Normalizer.Form.NFKC)).forEach { m ->
                val n = m.groupValues[2].toInt()
                if (n in 1..inMonth.size) (if (m.groupValues[1] == "月末") inMonth.takeLast(n) else inMonth.take(n)).let { add(it.first(), it.last()) }
            }
            var s = resolveDays(st, text, expandRanges = false, weekdays = false)
            fun take(re: Regex, ends: (List<String>) -> Pair<Int?, Int?>) { s = re.replace(s) { m -> ends(m.groupValues).let { add(it.first, it.second) }; "＿" } }
            take(Regex("(\\d{1,2})月\\s*(\\d{1,2})日?\\s*$to\\s*(\\d{1,2})月\\s*(\\d{1,2})日(?:まで)?")) { g -> at(g[1].toInt(), g[2].toInt()) to at(g[3].toInt(), g[4].toInt()) }
            take(Regex("(?<![\\d/])(\\d{1,2})/(\\d{1,2})\\s*$to\\s*(\\d{1,2})/(\\d{1,2})日?(?:まで)?(?![\\d/])")) { g -> at(g[1].toInt(), g[2].toInt()) to at(g[3].toInt(), g[4].toInt()) }
            take(Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ])(\\d{1,2})日\\s*から\\s*(\\d{1,2})\\s*(?:日間|日連続|連休)")) { g -> at(null, g[1].toInt()).let { a -> a to a?.plus(g[2].toInt() - 1)?.takeIf { it in days.indices } } }
            take(Regex("(?:(?<![\\d/])(\\d{1,2})(?:月\\s*|/))?(?<![\\dA-Za-zＡ-Ｚａ-ｚ])(\\d{1,2})日?\\s*$to\\s*(\\d{1,2})日(?:まで)?")) { g -> g[1].toIntOrNull().let { m -> at(m, g[2].toInt()) to at(m, g[3].toInt()) } }
            out
        }
        /** 期間の日 [j] を、文の範囲の外で 1 日ずつ言ったか（「8日と14日」）。 */
        private fun alone(st: MagiState, j: Int) = day(st, j) && spans.none { j in it.first..it.second }
        /** 期間の日 [j] を、範囲の始まり（[first]）・終わりとして言ったか。[from]＝同じ行の開始日（範囲の始まりなら、終わりは同じ範囲の終わり）。範囲を言っていない文では [day] と同じ。 */
        fun edge(st: MagiState, j: Int, first: Boolean, from: Int? = null): Boolean = when {
            spans.isEmpty() -> day(st, j)
            first -> spans.any { it.first == j } || alone(st, j)
            else -> spans.any { it.second == j && (from == null || spans.none { s -> s.first == from } || j in ends(from)) } || alone(st, j)
        }
        /** [from] で始まる範囲の終わり。続けて言った隣りあう範囲（「第1週と第2週」＝12/1〜12/7 と 12/8〜12/14）は、つないだ終わりも数える（離れた範囲はつながない）。 */
        private fun ends(from: Int): Set<Int> {
            val out = HashSet<Int>(); var at = setOf(from)
            while (at.isNotEmpty()) at = spans.filter { it.first in at }.map { it.second }.filter { out.add(it) }.map { it + 1 }.toSet()
            return out
        }
        /** 期間の書き方 [p] を文で言ったか: 「毎週」、「第N週」（並べたら全部）、日付の範囲は両端の日（月つきなら月も。範囲を言った文では、その範囲の両端のときだけ）。 */
        fun period(st: MagiState, p: String): Boolean = when {
            p == "毎週" -> has("毎週") || has("週ごと") || has("1週間ごと")
            p.startsWith("第") -> Regex("第[1-6]週").findAll(p).toList().let { ws -> ws.isNotEmpty() && ws.all { periodText.contains(it.value) } }
            else -> Regex("(?:(\\d{1,2})/)?(\\d{1,2})").findAll(p).toList().let { ds ->
                val cell = ds.map { matchDay(st, it.value) }
                when {
                    ds.isEmpty() -> false
                    // 逆向きに書いた範囲（12/7〜12/1）は、文にある範囲として残す＝「読めません」で聞く
                    ds.size == 2 && spans.isNotEmpty() -> cell.let { (a, b) -> a != null && b != null && (b in ends(a) || (b to a) in spans || (alone(st, a) && alone(st, b))) }
                    else -> ds.all { m -> val d = m.groupValues[2].toInt(); m.groupValues[1].toIntOrNull()?.let { (it to d) in said.dates } == true || d in said.days }
                }
            }
        }
    }

    /** 「5日勤務したら」「連日勤務は避けて」の「日勤」は、シフトの名前ではない（ルールの入口だけ。希望の「5日勤務」は、その日の話）。 */
    internal val WORK_DAYS = Regex("(?<=[0-9一二三四五六七八九十連毎終平休祝当翌前何数曜]|次の)日勤務")
    private val EVERYONE = listOf("全員", "みんな", "皆", "全て", "すべて")
    /** ルールの行の先頭の語（種類）。希望の入口にこの形の行が来たら、ルールの入口へ案内する。 */
    private val RULE_KINDS = setOf("禁止", "回避", "守る", "間隔", "期間", "回数", "連勤")
    /** 種類の欄に、プロンプト・画面の見出しをそのまま書いた行（「続けたい並び|夜勤|休み」）の読み替え。 */
    private val KIND_WORDS = mapOf("並びの禁止" to "禁止", "禁止の並び" to "禁止", "回避の並び" to "回避", "続けたい並び" to "守る", "守るとよい並び" to "守る", "同じシフトの間隔" to "間隔", "シフトの間隔" to "間隔")

    /** 日付の範囲の書き方を 1 つに（「12/14~12/20」「12/14-12/20」→「12/14〜12/20」）。 */
    private fun rangeKey(p: String): String = normalizePeriod(p).replace(Regex("[~-]"), "〜")

    /** AI が期間の欄に書いた日付を規則の形へ（「12月14日〜12月20日」→「12/14〜12/20」、「14日〜20日」→「14〜20」、「から」→「〜」）。 */
    private fun periodCell(raw: String): String = normalizePeriod(raw).replace(Regex("(\\d{1,2})月(\\d{1,2})日?"), "$1/$2").replace(Regex("(\\d)日"), "$1")
        .replace(Regex("(\\d)\\s*(?:から|まで)\\s*(?=\\d)"), "$1〜").removeSuffix("まで")

    /** 期間の日 [j]（0 始まり）の日付。 */
    internal fun dateOf(st: MagiState, j: Int): java.time.LocalDate? = runCatching { java.time.LocalDate.parse(st.startDate).plusDays(j.toLong()) }.getOrNull()

    /** 文に無い値の欄を「?」に戻す（値が読めないときはそのまま＝従来の「見つかりません」で聞く）。 */
    private fun unground(c: MutableList<String>, slot: Int, h: Heard?, known: (String) -> Boolean?) {
        if (h == null || !h.check || slot >= c.size) return
        val v = c[slot]
        if (v.isEmpty() || v == "?") return
        if (known(v) == false) c[slot] = "?"
    }

    private fun missing(what: String, raw: String) = if (raw == "?" || raw.isBlank()) "${what}が文にありません" else "${what}「$raw」が見つかりません"

    /** 思考誘導: 札は文に近いものを先頭へ（[Ask.lead] 枚）、数の問いには文に出た数のうち聞いている種類（[Ask.of]）の数だけを札にする。 */
    private fun guide(r: Rejected, h: Heard?, st: MagiState? = null): Rejected {
        val a = r.ask ?: return r
        if (h == null || a.slot == WHOLE) return r
        val g = when (a.type) {
            AskType.NUMBER -> if (a.options.isNotEmpty() || a.bare) a else {
                // ルールの行（[st] を渡す）: 形で読んだ数は、その行の話で言ったものだけを札にする（別のシフトの「1日」を回数の札に出さない）
                val of = if (st == null) null else r.cells?.let { scopeOf(st, it) }
                val said = when (a.of) {
                    NumberOf.DAY -> h.said.days + h.said.dates.map { it.second }
                    NumberOf.WINDOW -> h.windows.filter { of == null || h.window(it, of) }
                    NumberOf.COUNT -> h.counts.filter { of == null || h.count(it, of) }
                }
                val used = r.cells.orEmpty().filterIndexed { n, _ -> n != a.slot }.mapNotNull { it.toIntOrNull() }   // 同じ行のほかの欄で使った数は出さない
                a.copy(options = said.filter { it in a.min..a.max && it !in used && !(a.of == NumberOf.DAY && it in h.said.excluded) }.sorted().map { Option("$it${a.unit}", "$it") })
            }
            else -> {
                val scored = a.options.map { o -> o to maxOf(h.near(o.label), if (h.has(o.value)) 2 else 0) }
                val near = scored.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
                a.copy(options = near + a.options.filter { it !in near }, lead = near.size)
            }
        }
        return r.copy(ask = g)
    }

    /** 「佐藤さん以外は」と除いた人の札は、聞き取った名前として先頭に出さずに最後へ回す（ルールと「日を探す」の対象の問い）。 */
    private fun excludedLast(r: Rejected, h: Heard?, st: MagiState): Rejected {
        val a = r.ask?.takeIf { it.type == AskType.CHOICE && it.slot != WHOLE } ?: return r
        val out = a.options.filter { o -> st.staff.indices.any { h != null && st.staff[it].name == o.value && h.said.excluded(it) } }
        return if (out.isEmpty()) r else r.copy(ask = a.copy(options = a.options - out.toSet() + out, lead = a.options.take(a.lead).count { it !in out }))
    }

    /** 案内の行（[NOTE]）。括弧を含むので、欄に分ける前に拾う。 */
    private fun noteOf(line: String): Rejected? =
        if (!line.startsWith("$NOTE|")) null else line.split('|', limit = 3).let { Rejected(it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }

    private fun cells(line: String, keep: Set<String> = emptySet(), twins: Set<String> = emptySet()): List<String>? {
        val l = Normalizer.normalize(line, Normalizer.Form.NFKC).trim().trimStart('-', '*', '・', ' ')
        if (!l.contains('|')) return null
        val asIs = if (twins.isEmpty()) emptyList() else line.split('|', '｜').map { it.trim() }
        // AI が見本の注記や記号の名前（「夜勤（3日の並びなら…）」「Dﾃ（夜勤）」）を欄に書き写すことがある＝括弧書きを外す。名前そのものの括弧 [keep] は残す
        return l.split('|').mapIndexed { n, v -> asIs.getOrNull(n)?.takeIf { it in twins } ?: if (norm(v) in keep) v.trim() else v.replace(Regex("\\([^)]*\\)"), "").trim() }
    }

    /** 全角・半角だけが違う名前（記号「Ｄ」と「D」、「佐藤　花子」と「佐藤 花子」）。欄の字を半角に寄せると、押した札がもう片方になる＝書いたまま残す。 */
    private fun twinNames(st: MagiState): Set<String> =
        listOf(st.staff.map { it.name }, st.groups.map { it.name }, st.shifts.map { it.kigou }).flatMap { l -> l.map { it.trim() }.distinct().groupBy(::halfWidth).values.filter { it.size > 1 }.flatten() }.toSet()

    private fun halfWidth(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()

    /** 括弧つきの名前（「山本（パート）」「新人(1年目)」、[norm] の形）。欄の括弧書きを外すと、札で答えても同じ問いに戻る。 */
    private fun parenNames(st: MagiState): Set<String> =
        (st.staff.map { it.name } + st.groups.flatMap { listOf(it.name, it.kigou) } + st.shifts.flatMap { listOf(it.kigou, it.name) }).map(::norm).filter { '(' in it }.toSet()

    private val RELATIVE_DAY = Regex("明日|明後日|あさって|今日|本日|昨日|来週|今週|先週|今度|次の|翌|前の|[月火水木金土日]曜|祝日|祭日|連休|誕生日|記念日")
    /** [resolveDays] が日付に書き換える語。名前にこれを含む職員・シフト・グループは、名前ごと伏せてから読む。 */
    private val DAY_WORD = Regex("曜|平日|土日|週|月末|月初|月はじめ|クリスマス|大晦日|大みそか|おおみそか|元日|元旦|次の日|翌日|前日|前の日")
    /** 名前の全体が日の言い方（記号「土日」「平日」「水曜」）。 */
    private val WHOLE_DAY_WORD = Regex("(?:毎週)?(?:[月火水木金土日]曜日?|平日|土日|週末|月末|月初め?|月はじめ|クリスマス|大晦日|大みそか|おおみそか|元日|元旦|次の日|翌日|前日|前の日)")
    /** [resolveDays] が開かなかった「第5木曜」の「曜」の伏せ字（後ろの段が「木曜」だけを開かないように）。 */
    private const val KEPT_DOW = '\uF8FE'
    /** [resolveDaysMarked] が日の並びに開いた所の印（私用領域の字。[resolveDays] が外す＝画面にも AI に見せる文にも出ない）。並びの始まり: [OPENED_W]＝曜日・週、[OPENED_ALL]＝「毎週」「全部」、
     * [OPENED_R]＝範囲（「3日から5日まで」）、[OPENED_ON]・[OPENED_TO]＝片方の端だけ言った範囲（「28日以降」・「3日まで」）。[OPENED_END]＝並びの終わり、[NARROWED]＝期間で絞った曜日（「第2週の水曜」）のすぐ前。 */
    internal const val OPENED_W = '\uF8FC'
    internal const val OPENED_ALL = '\uF8FA'
    internal const val OPENED_R = '\uF8FB'
    internal const val OPENED_END = '\uF8FD'
    internal const val NARROWED = '\uF8F9'
    internal const val OPENED_ON = '\uF8F8'
    internal const val OPENED_TO = '\uF8F7'
    internal fun opening(c: Char) = c == OPENED_W || c == OPENED_ALL || c == OPENED_R || c == OPENED_ON || c == OPENED_TO
    /** 開いた所の印を外す。 */
    internal fun unmarked(s: String) = s.filterNot { opening(it) || it == OPENED_END || it == NARROWED || it == AiMonths.FAR_END || AiMonths.farMonth(it) != null || AiMonths.doubtMonth(it) != null }
    /** 「前日・翌日・次の日」のすぐ後ろが、その日の説明・理由の言い方（「17日は研修の前日なので」「前日ですが」「前日で、」）。 */
    private val DAY_AS_REASON = Regex("^\\s*(?:なので|なんで|なのに|だから|ですから|ですので|のため|なため|だし|ですし|ですが|ですけ|だけど|だけれど|だが|だった|でした|です|だ(?=\\s*(?:[、,。]|$))|で(?=\\s*[、,]))")
    /** 「前日・翌日・次の日」が理由の中の語（「前日が夜勤なので休み」「翌日から旅行なので休み」「前日に夜勤があるので休み」）: 1 つ目の組＝理由の後ろ（そこにシフトがあれば、シフトは別の日の話）。 */
    private val DAY_IN_REASON = Regex("^\\s*(?:が|から|に)[^。]*?(?:なので|なんで|ので|のため|ため|だから|ですから)([^。]*)")
    /** 理由の形でも、その日のシフトを頼んでいる言い方（「翌日に夜勤をお願いしたいので」）。 */
    private val DAY_ASKED = Regex("たい|ほし|欲し|お願い|希望|くださ|下さ")
    private val EITHER_DAYS = Regex("[\\d一二三四五六七八九十]日?(?:か|または|もしくは|あるいは)[\\d一二三四五六七八九十]|どちらか|どっちか|いずれか|どれか|${SOMEWHERE.pattern}")
    /** 希望の 1 行（[off]＝別の人の話の日・シフトが付いていた行の、聞き返しの理由）。 */
    private class WishRow(val line: String, val raw: List<String>, val c: List<String>, val confirmed: Boolean, val off: String? = null, val picked: Boolean = false, val dayed: Boolean = false)
    /** 日の聞き返し（[stray]＝AI が日の欄に書いた、文で日として言っていない数。[wrote]＝数でなくても、AI が日の欄に書いて文に無かった値）。 */
    private class DayAsk(val first: Rejected, val line: String, val staff: Int, val shift: Int?, val stray: String?, val wrote: String?)

    /** 日の欄に範囲（「15〜21」「12/15〜12/21」）を書いた行を、日ごとの行に開く（範囲でなければそのまま）。 */
    private fun spreadDays(st: MagiState, c: List<String>): List<List<String>> {
        if (matchDay(st, c[1]) != null) return listOf(c)
        val m = Regex("^(?:(\\d{1,2})/)?(\\d{1,2})〜(?:(\\d{1,2})/)?(\\d{1,2})$").find(rangeKey(periodCell(c[1]))) ?: return listOf(c)
        val (m1, a, m2, b) = m.destructured
        val from = a.toInt(); val to = b.toInt()
        if ((m1.isNotEmpty() && m2.isNotEmpty() && m1 != m2) || from >= to || to > 31) return listOf(c)
        val month = m1.ifEmpty { m2 }
        return (from..to).map { d -> listOf(c[0], if (month.isEmpty()) "$d" else "$month/$d") + c.drop(2) }
    }
    /** 日だけが違う同じ聞き返し（[staff]＝シフトを聞く行の職員、職員を聞く行は null）。 */
    private class AskGroup(val first: Rejected, val staff: Int?, val days: LinkedHashSet<Int> = LinkedHashSet(), val expected: Set<Int> = emptySet())

    fun parseWishes(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<WishDraft> = WishReading(st, heard?.focused(st)).run {
        take(read(aiOutput))
        askClashes()
        if (checking) { fillFromText(); askTorn() }
        askDays()
        askGroups()
        finish()
    }

    /** [parseWishes] の段をまたいで持つ、読み取りの途中の状態と各段。 */
    private class WishReading(val st: MagiState, val heard: Heard?) {
        val ok = ArrayList<WishDraft>(); val bad = ArrayList<Rejected>()
        /** 確かめ済みの行（言い方の確かめを繰り返さない）。 */
        val sure = HashSet<WishDraft>()
        /** 「どちらか」の日の札で選んだ行（「どちらか」だけをもう聞かない。打ち消し・取り消しなどは続けて確かめる）。 */
        val picked = HashSet<WishDraft>()
        /** 日の札で選んだ行（どの期間の話かをもう聞かない）。 */
        val dayed = HashSet<WishDraft>()
        val seen = HashSet<Pair<Int, Int>>()
        val checking = heard != null && heard.check
        val parens = parenNames(st); val twins = twinNames(st)
        var ruleLike = false
        // 全員・グループを言った文（「ベテランは全員24日休み」）: 職員の欄が人の名前でない行は、その人たちの分としてまとめて確かめる
        val crowd = if (checking) crowdOf(st, heard!!) else null
        val crowdDays = LinkedHashMap<Pair<Crowd, Int>, LinkedHashSet<Int>>()
        // 職員だけ・シフトだけが読めなかった行は、日をまとめて 1 問にする（同じ問いを日ごとに繰り返さない）
        val groups = LinkedHashMap<String, AskGroup>()
        // 同じ人・同じ日にシフトの違う行（「24日は夜勤か遅番」）
        val clashes = LinkedHashMap<Pair<Int, Int>, LinkedHashSet<Int>>()
        val dayAsks = ArrayList<DayAsk>()

        fun day(j: Int) = DayText.short(st.startDate, j).substringBefore('(')

        /** 職員 [i] の [j] 日を休みにする行か、文が出ると言った日の（[AiSentence.comes]）。 */
        fun atWork(i: Int, j: Int?, k: Int?): Boolean = j != null && k != null && heard!!.said.restful(k) && dateOf(st, j)?.dayOfMonth?.let { heard.said.comes(i, it) } == true

        /** 「8〜14日」「3・17・31日」（3 日以上続く日は範囲に）。 */
        fun spans(js: List<Int>): String {
            val runs = ArrayList<IntRange>()
            for (j in js) if (runs.isNotEmpty() && runs.last().last == j - 1) runs[runs.size - 1] = runs.last().first..j else runs += j..j
            // 月をまたいで並べる日は、月の替わる所にだけ月を付ける（「16・23・30・1/6・13日」）
            var month = js.firstOrNull()?.let { day(it).substringBefore('/') }
            fun d(j: Int) = day(j).let { if (it.substringBefore('/') == month) it.substringAfter('/') else { month = it.substringBefore('/'); it } }
            return runs.joinToString("・") { r -> if (r.last - r.first >= 2) "${d(r.first)}〜${d(r.last)}" else r.joinToString("・", transform = ::d) } + "日"
        }

        /** AI の出力を行に分け、文に無い値（別の人の話の日・シフトも）を「?」にする。案内の行とルールの形の行はここで外す。 */
        fun read(aiOutput: String): List<WishRow> = aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }.flatMap { line0 ->
            // 案内の行・確かめ済みの印は、問いの答えの読み直しでだけ生まれる＝ AI が書いたもの（文と照らす段）は印として受けない
            noteOf(line0)?.let { if (!checking) bad += it; return@flatMap emptyList() }
            val mark = MARK.find(line0)
            val line = if (mark == null) line0 else line0.substring(mark.range.last + 1)
            val done = if (checking) null else mark?.groupValues?.get(1)
            val written = cells(line, parens, twins) ?: return@flatMap emptyList()
            // ルールの形の行（「禁止|夜勤|日勤」）は職員を聞き返さず、ルールの入口へ案内する
            if (checking && (written[0] in RULE_KINDS || (written.size >= 4 && written[0] in setOf("以外", "全員")))) { ruleLike = true; return@flatMap emptyList() }
            val spread = spreadDays(st, pad(written, 3))
            spread.mapNotNull { cells0 ->
                val c = cells0.toMutableList()
                val raw = c.toList()
                unground(c, 0, heard) { v -> matchStaff(st, v)?.let { heard!!.staff(st, it) } }
                unground(c, 1, heard) { v -> matchDay(st, v)?.let { heard!!.day(st, it) } }
                unground(c, 2, heard) { v -> matchShift(st, v)?.let { heard!!.shift(st, it) } }
                // 複数の人を言った文: その人の話に出てくる日・シフトだけを信じる（別の人の日・シフトが付いた行を通さない）
                val mine = if (checking) matchStaff(st, c[0])?.let { heard!!.said.of(it) } else null
                var off: String? = null
                if (mine != null) {
                    // 自分の話に日が無い人（「佐藤さんは9日休み。山本さんは月に夜勤4回まで」の山本）に、別の人だけが言った日が付いた行も通さない
                    val dom = matchDay(st, c[1])?.let { j -> dateOf(st, j) }?.dayOfMonth
                    val dayOff = dom?.let { d -> d !in mine.days && (mine.days.isNotEmpty() || heard!!.said.onlyOthers(matchStaff(st, c[0])!!, d)) } == true
                    val wrote = matchShift(st, c[2])
                    val shiftOff = mine.shifts.isNotEmpty() && wrote?.let { it !in mine.shifts } == true
                    if (dayOff) { off = "日「${c[1]}」は別の人の話の日です"; c[1] = "?" }
                    // 日もシフトも別の人のもの（AI の取り違え）: シフトはその人の話に 1 つならそれにして、日を聞く。
                    // その人の名前のすぐ後ろで行の日とシフトをいっしょに言っているとき（文の並びは行のとおり）は、シフトを書き換えない
                    if (shiftOff && !(dayOff && heard!!.said.follows(matchStaff(st, c[0])!!, dom!!, wrote!!))) c[2] = if (dayOff) mine.shifts.singleOrNull()?.let { st.shifts[it].kigou } ?: "?" else "?"
                }
                WishRow(if (spread.size == 1) line else raw.joinToString("|"), raw, c.toList(), done == "" || done == ALL_DONE, off, done == EITHER_DONE || done == WHO_DONE, done == EITHER_DONE || done == ALL_DONE)
            }
        }

        /** 行を、候補（[ok]）・聞き返しと登録しない行（[bad]）・あとでまとめる問い（[groups]・[clashes]・[dayAsks]・[crowdDays]）に振り分ける。 */
        fun take(rows: List<WishRow>) {
            // 文に名前のある行と同じ日・シフトに、文に無い職員を並べた行＝AI の水増し（全員ぶん並べる）→ 聞かずに捨てる
            val named = rows.filter { it.c[0] != "?" }.map { it.raw[1] to it.raw[2] }.toSet()
            val asked = HashSet<String>()
            val past = if (checking) beyond(st, heard!!).flatten() else emptyList()
            // 期間の端をまたぐ範囲の端（「（1月2日まで）」の 1月2日）は、ほかの行の理由にしない
            val outside = if (checking) heard!!.said.outside.filter { o -> past.none { "${it.monthValue}月${it.dayOfMonth}日" == o.label } } else emptyList()
            val nobody = checking && st.staff.indices.none { heard!!.staff(st, it) }
            val padded = crowd != null && (heard!!.everyone() || nobody || heard.said.allExcluded())
            val noWishIn = nobody && heard!!.said.days.isEmpty() && heard.said.dates.isEmpty()
            // 同じ人・同じ日にシフトの違う行が 2 つある日（どのシフトかは [askClashes] が 2 つの札で聞く）
            val twice = rows.mapNotNull { r -> val i = matchStaff(st, r.c[0]); val j = matchDay(st, r.c[1]); val k = matchShift(st, r.c[2]); if (i == null || j == null || k == null) null else (i to j) to k }
                .groupBy({ it.first }, { it.second }).filterValues { it.distinct().size > 1 }.keys
            for (r in rows) {
                val line = r.line; val raw = r.raw; val c = r.c
                val mark = bad.size
                try {
                    if (crowd != null && matchStaff(st, c[0]) == null) {
                        val j = matchDay(st, c[1]); val k = matchShift(st, c[2])
                        val member = matchStaff(st, raw[0])
                        // その日・シフトを言った話の集まりで聞く（「ベテランは9日は夜勤、研修は10日は休み」の 9 日の夜勤はベテランだけ）。人の話の日・シフト（「山本さんは9日は休み。全員に伝えてあります」）は集まりの希望ではない
                        // 文に名前の無い人で書いた行は、話が決まればその集まりのぶんとして聞く（AI が別のグループの人で書いても、文で言った集まりで聞く）
                        // どの話か決まらないとき、行のグループ（人で書いた行はその人のグループ）が文で言ったグループの 1 つなら、そのグループのぶんとして聞く（文で言ったグループをまとめて 1 問にしない）
                        val at = (if (j != null && k != null) dateOf(st, j)?.let { crowdAt(st, heard!!, crowd, it.dayOfMonth, k) } else null)?.let { a ->
                            if (a.second) a else saidGroup(st, heard!!, member?.let { st.staff[it].groupIdx } ?: matchGroup(st, norm(raw[0])))?.let { it to false } ?: a }
                        if (at != null && (if (member == null) raw[0] == "?" || matchGroup(st, norm(raw[0]).removeSuffix("以外")) != null || EVERYONE.any { norm(it) == norm(raw[0]) } else padded && (member in at.first.who || at.second))) {
                            crowdDays.getOrPut(at.first to k!!) { LinkedHashSet() } += j!!
                            continue
                        }
                    }
                    // 文が除いた人（「山本さん以外は休み」の山本）と、出ると言った日の休み（「27日は全員休み、山本さんは出勤」「ただし9日は出勤」）: 入れない。全員の話なら、残りの人ぶんを聞く
                    val not = if (!checking || r.confirmed) null else matchStaff(st, c[0])?.let { i -> if (heard!!.said.shutOut(i)) "文では、この人を除いています" else if (atWork(i, matchDay(st, c[1]), matchShift(st, c[2]))) "文では、この日は出勤の話です" else null }
                    if (not != null) {
                        val j = matchDay(st, c[1]); val k = matchShift(st, c[2])
                        val at = if (crowd != null && j != null && k != null) dateOf(st, j)?.let { crowdAt(st, heard!!, crowd, it.dayOfMonth, k) }?.takeIf { it.second } else null
                        if (at != null) crowdDays.getOrPut(at.first to k!!) { LinkedHashSet() } += j!!
                        if (at == null || matchStaff(st, c[0]) in at.first.who) bad += Rejected(line, not)
                        continue
                    }
                    if (c[0] == "?" && raw[0] != "?" && (raw[1] to raw[2]) in named) { bad += Rejected(line, "文に名前の無い職員（AI が補った行）"); continue }
                    // 同じ問いは 1 回だけ。AI が書いた日が違う行（文に無い 10・11・12）は別の問い＝ 1 つ答えて残りが消えることが無いように
                    val wrote = raw[1].takeIf { c[1] == "?" && it != "?" && it.isNotBlank() }
                    if (c.any { it == "?" } && !asked.add(c.joinToString("|") + (wrote?.let { "|$it" } ?: ""))) continue
                    val shown = c.joinToString("|")
                    // 職員も日も文に無い行（決まりや雑談を希望の形に書いた行）は聞かない
                    if (checking && matchStaff(st, c[0]) == null && matchDay(st, c[1]) == null && noWishIn) { if (heard!!.said.counts.isNotEmpty()) ruleLike = true; continue }
                    val i = matchStaff(st, c[0]) ?: run {
                        if (sameNamed(st, c[0])) { bad += Rejected(shown, SAME_NAME); return@run null }
                        val q = Rejected(shown, missing("職員", c[0]), c, staffAsk(st, 0, if (c[0] == "?") heard?.text.orEmpty() else c[0]))
                        val j = matchDay(st, c[1]); val k = matchShift(st, c[2])
                        if (checking && !r.confirmed && j != null && k != null) groups.getOrPut("s|${c[0]}|$k") { bad += q; AskGroup(q, null) }.days += j else bad += q
                        null
                    } ?: continue
                    val j = matchDay(st, c[1]) ?: run {
                        // 期間の端をまたぐ範囲の外の日（「30日、31日（1月2日まで）」の 1/1・1/2）を AI が書いた行は聞かない（外の日は下で 1 行にして知らせる）
                        if (Regex("^(?:(\\d{1,2})[/月])?(\\d{1,2})日?$").find(norm(raw[1]))?.let { m -> past.any { it.dayOfMonth == m.groupValues[2].toInt() && (m.groupValues[1].isEmpty() || it.monthValue == m.groupValues[1].toInt()) } } == true) return@run null
                        // 日を言わずに回数（「休みを10日ほしい」「夜勤は月3回まで」）や「夜勤はしたくない」を言った文は決まりの話＝日を聞かずにルールの入口へ案内する
                        if (checking && c[1] == "?" && outside.isEmpty()) {
                            AiMeaning.cancelsAll(st, heard!!, i)?.let { if (asked.add("消|$i")) bad += it; return@run null }
                            if (countOnly(heard, i) || AiMeaning.never(heard, i, matchShift(st, c[2]))) { ruleLike = true; return@run null }
                        }
                        val reason = when {
                            c[1] != "?" -> "日「${c[1]}」が期間にありません"; r.off != null -> r.off; outside.isNotEmpty() -> "「${(outside.firstOrNull { it.owner?.contains(i) == true } ?: outside.first()).label}」は今のデータの期間の外です"
                            wrote != null -> "日「$wrote」が文にありません"; else -> missing("日", c[1])
                        }
                        val q = Rejected(shown, reason, c, ownDays(heard, i, dayAsk(st, 1, "何日ですか？")))
                        bad += q
                        if (checking && !r.confirmed) dayAsks += DayAsk(q, line, i, matchShift(st, c[2]), raw[1].takeIf { c[1] == "?" }?.let { v -> Regex("^(\\d{1,2})日?$").find(v.trim())?.groupValues?.get(1) }, wrote)
                        null
                    } ?: continue
                    val k = matchShift(st, c[2]) ?: run {
                        val note = if (checking) AiMeaning.notAWish(st, heard!!, i, j) else null
                        val q = Rejected(shown, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトですか？"))
                        when {
                            note != null -> bad += note
                            checking && !r.confirmed -> groups.getOrPut("k|$i|${c[2]}") { bad += q; AskGroup(q, i) }.days += j
                            else -> bad += q
                        }
                        null
                    } ?: continue
                    // 「佐藤さんは24日休み」で名簿に佐藤さんが 2 人: AI が姓名で書いても、どちらの人かを選んでもらう（同じ話の日は 1 問にまとめる）
                    val same = if (checking && !r.confirmed) heard!!.namesakes(st, i) else emptySet()
                    if (same.isNotEmpty()) {
                        val q = Rejected("?|${c[1]}|${c[2]}", "文の名前に当てはまる人が ${same.size} 人います（${same.sorted().joinToString("・") { st.staff[it].name }}）", listOf("?", c[1], c[2]), staffAsk(st, 0, heard!!.text))
                        groups.getOrPut("n|${same.sorted()}|$k") { bad += q; AskGroup(q, null, expected = same) }.days += j
                        continue
                    }
                    if (!seen.add(i to j)) {
                        val first = ok.firstOrNull { it.staff == i && it.day == j }
                        // シフトの違う重なりは、先の行を黙って採らずに選んでもらう
                        // （「夜勤ではなく休み」「休み、いや夜勤」は言い方の確かめがどのシフトかを聞く＝ここでは重ねて聞かない）
                        if (checking && first != null && first.shift != k) { if (!AiMeaning.asksShift(st, heard!!, first)) clashes.getOrPut(i to j) { linkedSetOf(first.shift) } += k }
                        else bad += Rejected(line, "同じ人・同じ日の希望が重なっています")
                        continue
                    }
                    // 文のその日の話と違うシフトの行（「水曜は休み、金曜は夜勤」に 3日|夜勤）は、黙って入れずにどのシフトかを聞く（その日のまとまりのほかの日も 1 問にまとめる）
                    //   名前が出てくるだけの人（「10日は佐藤さんの代わりに夜勤」の佐藤）の行は本人の希望かを確かめる側に、同じ日にシフトの違う行が 2 つあれば [askClashes] に任せる
                    //   文の日は日にちの数で照らす＝同じ日にちが 2 回ある期間（月をまたぐデータ）の、後ろの月の日は見ない
                    val told = if (checking && !r.confirmed && i !in heard!!.aside && (i to j) !in twice) dateOf(st, j)?.dayOfMonth?.takeIf { matchDay(st, "$it") == j }?.let { heard.said.otherShift(i, it, k) } else null
                    if (told != null) {
                        val q = Rejected("${c[0]}|${c[1]}|?", "シフト「${c[2]}」が、文でこの日に言ったシフト（${told.sorted().joinToString("・") { st.shifts[it].kigou }}）と違います", listOf(c[0], c[1], "?"), shiftAsk(st, 2, "どのシフトですか？"))
                        groups.getOrPut("m|$i|${told.sorted().joinToString(",")}") { bad += q; AskGroup(q, i, expected = told) }.days += j
                        continue
                    }
                    val w = WishDraft(i, j, k, line)
                    ok += w
                    if (r.confirmed) sure += w
                    if (r.picked) picked += w
                    if (r.dayed) dayed += w
                } finally {
                    if (r.confirmed) for (n in mark until bad.size) bad[n] = bad[n].copy(confirmed = true)
                }
            }
        }

        /** 同じ人・同じ日にシフトの違う行は、どのシフトかを 1 問で聞く。 */
        fun askClashes() {
            for ((cell, ks) in clashes) {
                val (i, j) = cell
                val name = st.staff[i].name
                // 「全員27日は日勤。ただし山本さんは夜勤」は、みんなの話と本人の話のどちらかを聞く
                val told = dateOf(st, j)?.dayOfMonth?.takeIf { matchDay(st, "$it") == j }?.let { d -> heard!!.said.toldShift(i, d)?.takeIf { t -> t in ks && heard.said.excepted(i, d).all { it == t } } }
                val first = ok.indexOfFirst { it.staff == i && it.day == j }
                if (told != null && first >= 0) { ok[first] = WishDraft(i, j, told, "$name|${day(j)}|${st.shifts[told].kigou}"); continue }
                ok.removeAll { it.staff == i && it.day == j }
                bad += Rejected("$name|${day(j)}|${ks.joinToString("・") { st.shifts[it].kigou }}", "同じ人・同じ日にシフトが ${ks.size} つあります", null,
                    // 「全員27日は日勤、山本さんは夜勤」の夜勤を先に
                    Ask(WHOLE, "$name の ${day(j)} はどのシフトの希望ですか？", AskType.CHOICE, ks.sortedBy { k -> if (dateOf(st, j)?.dayOfMonth?.let { d -> k in heard!!.said.excepted(i, d) } == true) 0 else 1 }.map { k -> shiftOptions(st)[k].let { Option(it.label, "$CONFIRMED$EITHER_DONE|$name|${day(j)}|${it.value}") } }))
            }
        }

        /** 文に並べた日・並べた人のうち、AI が書かなかった分を候補に足す。 */
        fun fillFromText() {
            // 行のある日・問いを出した日（シフトの重なり・文の話と違うシフト）には補わない
            val filled = siblingDays(st, ok, heard!!).filter { (it.staff to it.day) !in seen }.toMutableList()
            // 「山本さんと直美さんは24日休み」で AI が 1 人ぶんだけ書いた: 並べたほかの人にも同じ日・シフトを足す
            for (w in ok + filled) for ((who, days, shifts) in heard.said.together) {
                if (w.staff !in who || dateOf(st, w.day)?.dayOfMonth !in days || (shifts.isNotEmpty() && w.shift !in shifts)) continue
                for (o in who) if ((o to w.day) !in seen && filled.none { it.staff == o && it.day == w.day })
                    filled += WishDraft(o, w.day, w.shift, "${st.staff[o].name}|${day(w.day)}|${st.shifts[w.shift].kigou}$FILLED_STAFF")
            }
            if (filled.isNotEmpty()) {
                // 補った行は、その人の行の中へ日付順に並べる（一覧の末尾に離れて出ると見落とす）
                val firstRow = (ok + filled).withIndex().groupBy({ it.value.staff }, { it.index }).mapValues { it.value.first() }
                ok += filled
                ok.sortWith(compareBy({ firstRow[it.staff] }, { it.day }))
                seen += filled.map { it.staff to it.day }
            }
        }

        /** 文が 1 つの日に 2 つのシフトを言った日（「水曜は休み、9日から15日は夜勤」の 10日）は、どちらの話で入れるかを、同じ組の日をまとめて聞く。 */
        fun askTorn() {
            val said = heard!!.said
            val torn = LinkedHashMap<Pair<Int, Set<Int>>, java.util.TreeSet<Int>>()
            for (u in said.dayUnits) for (w in ok) {
                if (dateOf(st, w.day)?.dayOfMonth.let { d -> d == null || d !in u.days || !said.seeds(u, w.staff, d, w.shift) }) continue
                for (d in u.days) said.torn(w.staff, d)?.let { ks -> matchDay(st, "$d")?.takeIf { (w.staff to it) !in clashes }?.let { torn.getOrPut(w.staff to ks) { java.util.TreeSet() } += it } }
            }
            for ((key, js) in torn) {
                val (i, ks) = key; val name = st.staff[i].name; val at = if (js.size == 1) day(js.first()) else "${day(js.first()).substringBefore('/')}/${spans(js.toList())}"
                ok.removeAll { it.staff == i && it.day in js }
                seen += js.map { i to it }
                bad += Rejected("$name|$at|${ks.sorted().joinToString("・") { st.shifts[it].kigou }}", "文がこの日に、シフトを 2 つ言っています", null,
                    Ask(WHOLE, "$name の $at はどのシフトの希望ですか？", AskType.CHOICE, ks.sorted().map { k -> shiftOptions(st)[k].let { o -> Option(o.label, js.joinToString("\n") { j -> "$CONFIRMED$EITHER_DONE|$name|${day(j)}|${o.value}" }) } }))
            }
        }

        /** 日の聞き返しを、その人の話に出てくる日に照らして直す（札・まとめた問い・聞かずに済む行）。 */
        fun askDays() {
            val heard = heard?.takeIf { dayAsks.isNotEmpty() } ?: return
            val askedOnce = HashSet<Pair<Int, Int?>>()
            fun saidBy(i: Int) = (heard.said.of(i)?.days ?: (heard.said.days + heard.said.dates.map { it.second })).filter { it !in heard.said.excluded }.mapNotNull { matchDay(st, "$it") }.sorted()
            fun unusedBy(i: Int) = saidBy(i).filter { (i to it) !in seen }
            // AI が月や回数の数字を日の欄に書いた行（「12月24日」の 12）
            fun strayNumber(d: DayAsk) = d.stray != null && Regex("(?<!\\d)${d.stray}(?!\\d)").containsMatchIn(norm(heard.text))
            // 「28日以降は午後だけ休み」の 29〜31 日の行は、端の日の問い（全部か端の日だけか）が受ける＝重ねて聞かない
            val covered = dayAsks.filter { d -> d.shift != null && d.wrote?.let { matchDay(st, it) }?.let { dateOf(st, it)?.dayOfMonth }?.let { heard.said.edgeOf(it) }?.let { matchDay(st, "$it") }?.let { e -> ok.any { it.staff == d.staff && it.shift == d.shift && it.day == e } } == true }
            bad.removeAll { r -> covered.any { it.first === r } }; dayAsks.removeAll(covered.toSet())
            // 期間の外の日の話の行か: 言った日にちと同じ（「1月9日」の 9）か、日にちの無い言い方（「1月の水曜」）の話をした人で、期間の中の日を言い残していない
            val outs = dayAsks.associateWith { d ->
                val n = d.stray?.toIntOrNull() ?: d.first.cells?.get(1)?.let { Regex("(\\d{1,2})日?$").find(norm(it)) }?.groupValues?.get(1)?.toInt()
                n?.let { x -> heard.said.outside.firstOrNull { x in it.days } }
                    ?: heard.said.outside.firstOrNull { (n == null || it.days.isEmpty()) && it.owner?.contains(d.staff) != false && unusedBy(d.staff).none { j -> dateOf(st, j)?.dayOfMonth !in heard.said.loose } } }
            // 「1月の水曜は休み」に期間のもう 1 つの月の水曜も、「16日以降の水曜は休み」に 2・9 日も並べた行: 文がその曜日の日を絞っている＝聞かずに、登録しないものに出す
            val told = Regex("(\\d{1,2})月(?!曜)|(?<![\\d/])(\\d{1,2})/\\d{1,2}(?![\\d/])").findAll(norm(heard.text)).map { m -> m.groupValues.drop(1).first { it.isNotEmpty() }.toInt() }.toSet()
            for (d in dayAsks.toList()) {
                val on = d.wrote?.let { matchDay(st, it) }?.let { dateOf(st, it) } ?: continue; val of = saidBy(d.staff).mapNotNull { dateOf(st, it) }
                val same = of.filter { it.dayOfWeek == on.dayOfWeek }; if (outs[d] != null || same.isEmpty()) continue
                val only = if (on.monthValue !in told && of.all { it.monthValue in told }) "${of.map { it.monthValue }.distinct().joinToString("・")}月の日" else if (heard.said.narrowedTo(same.map { it.dayOfMonth })) "${same.joinToString("・") { "${it.dayOfMonth}" }}日" else continue
                bad[bad.indexOfFirst { it === d.first }] = Rejected(d.line, "文では ${only}だけを言っています（AI が補った行）"); dayAsks.remove(d)
            }
            // 文に無い日を AI がいくつも書いた（「来週の月曜と火曜」「毎日」「24日から3日間」の 25・26）: 同じ問いを行の数だけ出さず、AI が読んだ日を札にして 1 回で聞く。
            // 言った日がまだ残っている人は、下で文の日を札にする
            val guessed = dayAsks.filter { outs[it] == null && it.wrote != null && it.shift != null && unusedBy(it.staff).isEmpty() && !(saidBy(it.staff).isNotEmpty() && strayNumber(it)) }.groupBy { it.staff to it.shift!! }
                .mapValues { (_, ds) -> ds.filter { matchDay(st, it.wrote!!) != null }.distinctBy { matchDay(st, it.wrote!!) } }.filterValues { it.size >= 2 }
            for ((cell, ds) in guessed) {
                val name = st.staff[cell.first].name; val sym = st.shifts[cell.second].kigou
                val js = ds.map { matchDay(st, it.wrote!!)!! }.sorted()
                fun rows(days: List<Int>) = days.joinToString("\n") { j -> "$name|${day(j)}|$sym" }
                // 1 日ずつの札は 7 日まで（それより多いと札が並びすぎる）
                val each = if (js.size > 7) emptyList() else js.map { j -> Option(DayText.full(st.startDate, j), rows(listOf(j))) }
                bad[bad.indexOfFirst { it === ds.first().first }] = Rejected("$name|${spans(js)}|$sym", "AI が読んだ日が文にありません", null,
                    Ask(WHOLE, "$name の「$sym」は何日ですか？", AskType.CHOICE, listOf(Option("AI が読んだ ${js.size} 日とも（${spans(js)}）", rows(js))) + each))
                bad.removeAll { r -> ds.drop(1).any { it.first === r } }
            }
            val bundled = guessed.values.flatten().toSet()
            for (d in dayAsks) {
                if (d in bundled) continue
                val at = bad.indexOfFirst { it === d.first }
                val name = st.staff[d.staff].name
                val said = saidBy(d.staff)
                val unused = unusedBy(d.staff)
                val out = outs[d]
                when {
                    // 何日ぶんかをまとめて言った形（「1月の水曜」「1月9日から11日」）は、AI が書いた日の数だけ並べず 1 行にする
                    out != null && out.days.size != 1 -> Rejected(d.line.split('|').let { "${it[0]}|${out.label}|${it.getOrElse(2) { "" }}" }, "「${out.label}」は今のデータの期間の外です").let { r -> if (bad.any { it.line == r.line && it.ask == null }) bad.removeAt(at) else bad[at] = r }
                    out != null -> bad[at] = Rejected(d.line, "「${out.label}」は今のデータの期間の外です")
                    // AI が月や回数の数字を日の欄に書いた行（「12月24日」の 12）: 言った日がもう全部入っているなら聞かない
                    said.isNotEmpty() && unused.isEmpty() && strayNumber(d) ->
                        bad[at] = Rejected(d.line, "$name の話に無い日「${d.stray}」の行（AI が補った行）")
                    // まとめられなかった残り（シフトの読めない行など）: 聞くのは 1 回、残りは登録しないものに出す
                    d.wrote != null && !askedOnce.add(d.staff to d.shift) -> bad[at] = Rejected(d.line, "日「${d.wrote}」が文にありません（AI が補った行）")
                    // AI が日を書かなかった行で、言った日はもう同じシフトで全部入っている（「来週」「祝日」などの言い方も無い）＝ AI の重ね書き。聞かないが、登録しないものに出す
                    d.wrote == null && d.first.cells?.get(1) == "?" && said.isNotEmpty() && unused.isEmpty() && d.shift != null &&
                        ok.any { it.staff == d.staff && it.shift == d.shift } && !RELATIVE_DAY.containsMatchIn(norm(heard.text)) ->
                        bad[at] = Rejected(d.line, "日の無い行（$name の話の日は、どれも候補に入っています）")
                    // 日を言ったのに AI が日を書かなかった行（「毎週水曜は休み」）: 言った日をまとめて選べるようにする
                    d.shift != null && unused.size >= 2 -> {
                        val sym = st.shifts[d.shift].kigou
                        // 「3日か4日」はどちらか 1 日の話＝ 1 日ずつの札を先に（選んだ日が答え＝「どちらか」をもう一度聞かない）。並べた日・曜日は全部の札を先に
                        val pool = heard.said.pool(d.staff)
                        val limited = pool == null && unused.any { j -> dateOf(st, j)?.let { heard.said.limited(d.staff, it.dayOfMonth, d.shift) } != null }
                        val either = pool != null || limited || EITHER_DAYS.containsMatchIn(heard.said.talkOf(d.staff))
                        fun rows(js: List<Int>) = js.joinToString("\n") { j -> (if (either) "$CONFIRMED$EITHER_DONE|" else "") + "$name|${day(j)}|$sym" }
                        val each1 = unused.withIndex().joinToString("・") { (n, j) -> day(j).let { if (n > 0 && it.substringBefore('/') != day(unused[n - 1]).substringBefore('/')) it else it.substringAfter('/') } }
                        val all = Option("文の ${unused.size} 日とも（${each1}日）", rows(unused))
                        val each = unused.map { j -> Option(DayText.full(st.startDate, j), rows(listOf(j))) }
                        bad[at] = Rejected("$name|${unused.joinToString("・", transform = ::day)}|$sym", "日が読み取れませんでした", null,
                            // 「土日のうち2日」「9日と10日か、15日と16日」「水曜は休み、ただし15日まで」は日をいくつか選んで決める
                            if (limited || (pool != null && pool.n != 1 && unused.size > pool.n)) Ask(WHOLE, "$name の「$sym」は何日ですか？（${AiMeaning.pickDays(pool?.n ?: 0)}）", AskType.MULTI, each)
                            else Ask(WHOLE, "$name の「$sym」は何日ですか？", AskType.CHOICE, if (either) each + all else listOf(all) + each, lead = if (either) 0 else 1))
                    }
                    said.isNotEmpty() && d.first.ask?.type == AskType.NUMBER ->
                        bad[at] = d.first.copy(ask = d.first.ask.copy(bare = true, options = unused.mapNotNull { dateOf(st, it)?.dayOfMonth }.filter { it !in heard.said.loose }.map { Option("$it${d.first.ask.unit}", "$it") }))
                }
            }
        }

        /** 職員だけ・シフトだけが読めなかった行の問いを、日をまとめた 1 問にする。 */
        fun askGroups() {
            for (g in groups.values) {
                // 文に並べた日（「12日と13日は早番」）のうち AI が書かなかった日も、同じ答えで入れる
                val js = LinkedHashSet(g.days)
                if (g.staff != null) for (u in heard!!.said.dayUnits) {
                    if (u.days.none { matchDay(st, "$it") in g.days } || !(u.owner == null || g.staff in u.owner) || (g.expected.isNotEmpty() && u.shifts.none { it in g.expected })) continue
                    // 開いた並びの日のうち、別に日付で打った日（「水曜は休み、17日だけ夜勤」の 17日）は同じ答えで入れない
                    js += u.days.filter { heard.said.fillable(u, g.staff, it, null) }.mapNotNull { matchDay(st, "$it") }.filter { (g.staff to it) !in seen }
                }
                // 同じ姓の 2 人の話も、並べた日をまとめて（「佐藤さんは24日と25日休み」）
                if (g.staff == null && g.expected.isNotEmpty()) for (u in heard!!.said.dayUnits) if (!u.pool && u.days.any { matchDay(st, "$it") in g.days } && u.owner?.containsAll(g.expected) != false)
                    js += u.days.mapNotNull { matchDay(st, "$it") }
                g.days += js
                val doms = js.mapNotNull { dateOf(st, it)?.dayOfMonth }
                val either = heard!!.said.let { s -> if (g.staff != null) doms.map { d -> s.talk(g.staff, d)?.let { t -> s.orShifts(t.text) }.orEmpty() }.reduceOrNull { a, b -> a intersect b }.orEmpty() else doms.firstNotNullOfOrNull { s.eitherPeople(it)?.who }.orEmpty() }
                if (js.size < 2 && g.expected.isEmpty() && either.isEmpty()) continue   // 1 日だけなら 1 欄の問いのまま
                val at = bad.indexOfFirst { it === g.first }
                // 文の話と違うシフトの行の問いは、文がその日に言ったシフトを 1 枚目に
                val first = g.expected.ifEmpty { either }
                val done = if (either.isEmpty()) "" else "$CONFIRMED$EITHER_DONE|"
                val a = guide(g.first, heard).ask!!.let { a -> if (first.isEmpty()) a else a.copy(options = a.options.sortedBy { o -> if ((if (g.staff == null) matchStaff(st, o.value) else matchShift(st, o.value)) in first) 0 else 1 }, lead = maxOf(a.lead, first.size)) }
                val cell = g.first.cells!!
                val days = js.sorted()
                val shownDays = AiMeaning.dayList(st, days)
                bad[at] = Rejected("${cell[0]}|$shownDays|${cell[2]}", g.first.reason, null, Ask(WHOLE, "${a.question}（$shownDays）", AskType.CHOICE,
                    a.options.map { o -> Option(o.label, days.joinToString("\n") { j -> done + if (g.staff == null) "${o.value}|${day(j)}|${cell[2]}" else "${cell[0]}|${day(j)}|${o.value}" }) }, lead = a.lead))
            }
        }

        /** 全員・グループの行と同じまとまりの日のうち、AI が書かなかった日（「全員土日は休み」の行が 6 日だけ）を足す。日を選ぶ話・期間の決まらない話は足さない。 */
        fun fillCrowds() {
            val said = heard!!.said; val all = crowd ?: return
            for ((at, js) in crowdDays) {
                val of = js.toSet()
                for (u in said.dayUnits) if (!u.pool && u.days.any { matchDay(st, "$it") in of }) for (dom in u.days) {
                    val j = matchDay(st, "$dom") ?: continue
                    val same = crowdAt(st, heard, all, dom, at.second)?.let { it.second && it.first == at.first } == true
                    if (same && !said.choosing(dom) && at.first.who.none { i -> said.limited(i, dom, at.second)?.let { !it.open } == true }) js += j
                }
            }
        }

        /** 文が人・日・シフトをそろえて言い切っているのに、行も問いも無い希望（AI が 1 人ぶん・1 つの話ぶんを書き落とした）。もう同じ希望が入っているマスは数えない。 */
        fun leftOut(): List<WishDraft> = st.staff.indices.filter { it !in heard!!.aside }.flatMap { i -> heard!!.said.stated(i).mapNotNull { (d, k) ->
            val j = matchDay(st, "$d")
            // 日を分ける話（「土日は交代で休み」）は、行のあるほうの問いで日を選んでもらう
            val dealt = heard.said.limited(i, d, k)?.takeIf { it.dealt }?.days.orEmpty().any { x -> matchDay(st, "$x")?.let { (i to it) in seen } == true }
            if (j == null || dealt || (crowd != null && crowdAt(st, heard, crowd, d, k)?.second == true) || heard.said.eitherPeople(d)?.who?.contains(i) == true || (i to j) in seen || (i to j) in clashes || st.wishes["$i,$j"] == k || dayAsks.any { it.staff == i && (it.shift == null || it.shift == k) } ||
                groups.values.any { j in it.days && (it.staff == null || it.staff == i) }) null else WishDraft(i, j, k, "${st.staff[i].name}|${day(j)}|${st.shifts[k].kigou}")
        } }

        /** AI が行を 1 つも書かなかった話の、最初の人・日・シフト。「どれかを選ぶ話」（「9日か10日に休み」「9日は休みか有給」「9日は山本さんか花子さんが夜勤」）の問いを作るのに使う。 */
        fun offered(): List<WishDraft> = heard!!.said.offered().flatMap { (who, ds, k) ->
            val js = ds.mapNotNull { matchDay(st, "$it") }; val cells = who.flatMap { i -> js.map { i to it } }
            if (js.isEmpty() || who.any { it in heard.aside } || cells.any { it in seen || it in clashes } || dayAsks.any { it.staff in who } || groups.values.any { g -> (g.staff == null || g.staff in who) && js.any { it in g.days } }) emptyList()
            // 「11日と12日の夜勤は山本さんか花子さん」は、並べた日をまとめて聞く
            else js.take(if (who.size > 1) js.size else 1).map { j -> WishDraft(who.first(), j, k, "${st.staff[who.first()].name}|${day(j)}|${st.shifts[k].kigou}") }
        }

        /** 言い方の確かめ・全員ぶんの確かめ・行き先の案内を足して、結果にする。 */
        fun finish(): Parsed<WishDraft> {
            if (checking) fillCrowds()
            val read = ok.isNotEmpty() || crowdDays.isNotEmpty()
            if (heard != null) {
                // 取り消し・打ち消し・弱い言い方のある日は、入れるかどうかを確かめる（確かめ済みの行は聞かない）
                val (keep, asks) = AiMeaning.wishes(st, heard, ok.filter { it !in sure || it !in dayed }, picked, dayed, sure)
                ok.retainAll { (it in sure && it in dayed) || it in keep }
                bad += asks
                if (checking) bad += AiMeaning.leftOut(st, heard, leftOut(), offered()).filter { q -> asks.none { it.line == q.line && it.ask?.question == q.ask?.question } }
            }
            for ((at, js) in crowdDays) {
                val cellsToAdd = at.first.who.flatMap { i -> js.sorted().filter { j -> (i to j) !in seen && !(checking && atWork(i, j, at.second)) }.map { j -> i to j } }
                if (cellsToAdd.isNotEmpty()) bad += AiMeaning.crowd(st, at.first.label, cellsToAdd, at.second, heard?.said?.someOf(at.first.label))
            }
            if (checking) {
                fun md(d: java.time.LocalDate) = "${d.monthValue}月${d.dayOfMonth}日"
                val away = "今のデータの期間の外です。別の月の希望は、その月のデータを開いてから入れます"
                val past = beyond(st, heard!!)
                for (out in past) bad += Rejected(md(out.first()) + (if (out.size > 1) "〜" + md(out.last()) else ""), away)
                // AI が行を書かなかった、期間の外の日の希望（「12月9日は休み、1月9日は夜勤」）も知らせる
                for (o in heard.said.outside) if (o.wish && past.flatten().none { md(it) == o.label } && bad.none { "「${o.label}」" in it.reason || it.line == o.label }) bad += Rejected(o.label, away)
                bad += AiMeaning.hints(heard, rules = false, read = read, wrongEntrance = ruleLike, asked = bad)
            }
            return Parsed(ok, bad.map { guide(it, heard) })
        }
    }

    /** 全員・グループの集まり: 呼び名とその人たち。 */
    private data class Crowd(val label: String, val who: List<Int>)

    /** 全員・グループを言った文の、その人たちと呼び名。職員の名前に含まれる名前のグループ（「山本」グループと山本さん）は人の名前として読む＝数えない。 */
    private fun crowdOf(st: MagiState, h: Heard): Crowd? {
        val gs = st.groups.indices.filter { g -> h.group(st, g) && st.staff.none { fold(it.name).contains(fold(st.groups[g].name)) } }
        val who = when {
            gs.isNotEmpty() -> Crowd(gs.joinToString("・") { st.groups[it].name }, st.staff.indices.filter { st.staff[it].groupIdx in gs })
            h.everyone() -> Crowd("全員", st.staff.indices.toList())
            // 「山本さん以外は27日休み」「山本さんを除いて27日は休み」: 残りの人ぜんぶの話
            h.said.allExcluded() -> st.staff.indices.partition { h.said.excluded(it) }.let { (off, rest) -> Crowd(off.joinToString("・") { st.staff[it].name } + "以外", rest) }
            else -> return null
        }
        return who.takeIf { it.who.isNotEmpty() }
    }

    /** グループ [g] を文で言っていれば、その集まり（職員のいないグループ・職員の名前に含まれる名前のグループは null）。 */
    private fun saidGroup(st: MagiState, h: Heard, g: Int?): Crowd? {
        if (g == null || g !in st.groups.indices || !h.group(st, g) || st.staff.any { fold(it.name).contains(fold(st.groups[g].name)) }) return null
        return Crowd(st.groups[g].name, st.staff.indices.filter { st.staff[it].groupIdx == g }).takeIf { it.who.isNotEmpty() }
    }

    private val SAME_DAY = Regex("同じ日|同日|同じく|同様|その日")
    // 並べて言ったグループのつなぎ（「ベテランと研修は」「ベテランも研修も」）
    private val GROUP_LINK = Regex("(グループ|さん|の(人|方|メンバー|みんな|皆|全員)(たち|達)?)?(と|や|・|、|,|及び|および|&|/|も|か)?")
    private val DAY_WORD_AT = Regex("(?:\\d{1,2}[月/])?\\d{1,2}日?")

    /** 日 [dom]・シフト [k] を言った話の集まり（「ベテランは9日は夜勤、研修は10日は休み」の 9 日の夜勤はベテランだけ）と、話が決まったか。人の話の日なら null、どの話か決まらなければ文で言った集まりの全部（[all]）。 */
    private fun crowdAt(st: MagiState, h: Heard, all: Crowd, dom: Int, k: Int): Pair<Crowd, Boolean>? {
        class Talk(val sentence: Int, val who: Crowd?, val person: Boolean) { val days = LinkedHashSet<Int>(); val shifts = LinkedHashSet<Int>(); var same = false; var open = false }
        val others = st.groups.map { it.name } + st.shifts.flatMap { listOf(it.kigou, it.name) }
        // 区切りの主: 「山本さん以外」（残りの人）→ グループ（名前のある人の区切りでは「ベテランの山本さん」の形を数えない）→ 全員の語（名前の無い区切りだけ）
        fun subject(p: AiSentence.Part): Crowd? {
            val f = fold(p.text)
            if (p.own != null && p.except) return Crowd(p.own.sorted().joinToString("・") { st.staff[it].name } + "以外", st.staff.indices.filter { it !in p.own })
            val gs = st.groups.indices.filter { g ->
                val name = fold(st.groups[g].name)
                // 「ベテランの山本さん」（すぐ後ろがその区切りの人の名前）は人の説明。「佐藤さんとベテランのみんな」はグループの話
                val rest = if (p.own == null) f else Regex(Regex.escape(name) + "の(?=(.{2}))").replace(f) { m -> if (p.own.any { fold(st.staff[it].name).contains(m.groupValues[1]) }) "□".repeat(m.value.length) else m.value }
                (saidAlone(rest, st.groups[g].name, others) || (st.groups[g].kigou.length >= 2 && rest.contains(fold(st.groups[g].kigou)))) && st.staff.none { fold(it.name).contains(name) }
            }
            if (gs.isNotEmpty()) {
                val names = gs.joinToString("・") { st.groups[it].name }
                return if (gs.any { g -> Regex(Regex.escape(fold(st.groups[g].name)) + "(グループ|の(人|方|メンバー)(たち|達)?)?以外").containsMatchIn(f) }) Crowd(names + "以外", st.staff.indices.filter { st.staff[it].groupIdx !in gs })
                else Crowd(names, st.staff.indices.filter { st.staff[it].groupIdx in gs })
            }
            return if (p.own == null && EVERYONE.any { f.contains(fold(it)) }) Crowd("全員", st.staff.indices.toList()) else null
        }
        // 読点を打たずにグループを 2 つ言った区切り（「ベテランは9日は夜勤で研修は10日に休み」「9日はベテランが夜勤で10日は研修が休み」）は、後ろのグループの話の手前で分ける。
        //   並べたグループ（「ベテランと研修は9日は休み」）と、前のグループが日もシフトも言っていない形は分けない
        fun split(p: AiSentence.Part): List<AiSentence.Part> {
            if (p.own != null) return listOf(p)
            val f = fold(p.text)
            val names = st.groups.indices.filter { g -> st.staff.none { fold(it.name).contains(fold(st.groups[g].name)) } }.flatMap { g ->
                val w = fold(st.groups[g].name)
                var t = f
                for (o in others.map(::fold).filter { it.length > w.length && it.contains(w) }.sortedByDescending { it.length }) t = t.replace(o, "□".repeat(o.length))
                if (w.isEmpty()) emptyList() else Regex(Regex.escape(w)).findAll(t).map { Triple(it.range.first, it.range.last + 1, g) }.toList()
            }.sortedBy { it.first }
            fun days(s: String) = p.days.filter { d -> Regex("(?<!\\d)$d(?!\\d)").containsMatchIn(s) }.toSet()
            val cuts = arrayListOf(0)
            for ((a, b) in names.zipWithNext()) {
                val gap = f.substring(a.second, b.first)
                val head = f.substring(cuts.last(), b.first)
                if (a.third == b.third || GROUP_LINK.matches(gap) || (days(head).isEmpty() && h.said.shiftsSaid(head).isEmpty())) continue
                // 後ろのグループの手前で言った日（「…夜勤で10日は研修が休み」の 10 日）は、前のグループがもうシフトを言っていれば、後ろの話の日
                val day = DAY_WORD_AT.findAll(gap).lastOrNull()?.let { a.second + it.range.first }?.takeIf { h.said.shiftsSaid(f.substring(cuts.last(), it)).isNotEmpty() }
                cuts += day ?: b.first
            }
            if (cuts.size == 1) return listOf(p)
            return cuts.indices.map { n ->
                val t = f.substring(cuts[n], cuts.getOrNull(n + 1) ?: f.length)
                val ds = days(t); val ks = h.said.shiftsSaid(t)
                AiSentence.Part(p.sentence, t, ds, ks, null, false, if (n == cuts.size - 1) p.open else ds.isNotEmpty() && ks.isEmpty())
            }
        }
        val talks = ArrayList<Talk>()
        // 「研修も」「皆さんも同じ日に」: 前の話の日・シフトを受ける話
        val also = Regex("(" + (st.groups.map { it.name } + EVERYONE).map(::fold).filter { it.isNotEmpty() }.joinToString("|") { Regex.escape(it) } + ")(さん|様|グループ)?も")
        // 並べたグループを読点で切った区切り（「ベテラン、研修は9日は休み」の「ベテラン」）は、後ろの区切りと 1 つの話
        val listed = Regex("((" + st.groups.map { fold(it.name) }.filter { it.isNotEmpty() }.joinToString("|") { Regex.escape(it) } + ")" + GROUP_LINK.pattern + ")+")
        val ps = ArrayList<AiSentence.Part>()
        for (p in h.said.parts.flatMap(::split)) {
            val l = ps.lastOrNull()
            if (l != null && l.sentence == p.sentence && l.own == null && p.own == null && l.days.isEmpty() && l.shifts.isEmpty() && listed.matches(fold(l.text))) ps[ps.size - 1] = AiSentence.Part(p.sentence, l.text + "、" + p.text, p.days, p.shifts, null, p.except, p.open)
            else ps += p
        }
        val subjects = ps.map(::subject)
        fun led(n: Int) = subjects[n] != null || ps[n].own != null
        val lead = ArrayList<AiSentence.Part>()
        for ((n, p) in ps.withIndex()) {
            if (lead.isNotEmpty() && lead[0].sentence != p.sentence) lead.clear()
            // 主の無い区切りは、同じ文の前の話 → 同じ文の後ろの話（「9日は、全員休み」の「9日は」）→ 前の文の話、の順に付ける
            val t = when {
                led(n) -> Talk(p.sentence, subjects[n]?.takeIf { it.who.isNotEmpty() }, p.own != null && !p.except).also { talks += it; for (l in lead) { it.days += l.days; it.shifts += l.shifts }; lead.clear() }
                talks.lastOrNull()?.sentence == p.sentence -> talks.last()
                (n + 1 until ps.size).any { ps[it].sentence == p.sentence && led(it) } -> { lead += p; null }
                else -> talks.lastOrNull()
            }
            if (t != null) { t.days += p.days; t.shifts += p.shifts; t.open = p.open; if (SAME_DAY.containsMatchIn(p.text) || also.containsMatchIn(fold(p.text))) t.same = true }
        }
        for ((n, t) in talks.withIndex()) {
            // 日を言わない話は、同じ文の前の話の日（「ベテランは9日は夜勤、研修は休み」）か、「同じ日に」「研修も」と受けた前の話の日。
            // シフトを言わない話は、日で終わっていれば同じ文の後ろの話のシフト（「ベテランは9日、研修は10日に休み」）か、受けた前の話のシフト（「ほかの皆さんは出勤」は受けていない＝前の人の休みを借りない）
            if (t.days.isEmpty()) talks.subList(0, n).lastOrNull { it.days.isNotEmpty() && (it.sentence == t.sentence || t.same) }?.let { t.days += it.days }
            if (t.shifts.isEmpty()) ((if (t.open) talks.drop(n + 1).firstOrNull { it.sentence == t.sentence && it.shifts.isNotEmpty() } else null) ?: talks.subList(0, n).lastOrNull { t.same && it.shifts.isNotEmpty() })?.let { t.shifts += it.shifts }
        }
        // その日とシフトを言った話 → 片方を言わずにおいた話（「ベテランは9日は夜勤、研修は10日」の 10 日、「ベテランは9日は夜勤。研修は休み」の休み）
        //   → 範囲の途中の日（「9日から11日」の 10 日）は文に無い＝そのシフトを言った話で見る
        val at = talks.filter { dom in it.days && k in it.shifts }.ifEmpty { talks.filter { (dom in it.days && it.shifts.isEmpty()) || (k in it.shifts && it.days.isEmpty()) } }
            .ifEmpty { if (talks.none { dom in it.days }) talks.filter { k in it.shifts } else emptyList() }
        val crowds = at.mapNotNull { it.who }.distinct()
        return when {
            crowds.size == 1 -> crowds[0] to true
            crowds.isNotEmpty() -> Crowd(crowds.joinToString("・") { it.label }, crowds.flatMap { it.who }.distinct().sorted()) to true
            // 人の話と、職員のいないグループの話（入れる人がいない）は、集まりの希望にしない＝行ごとに職員を聞く
            at.isNotEmpty() -> null
            else -> all to false
        }
    }

    /** 期間の端をまたぐ範囲（[resolveDays] が残す「（1月2日まで）」「（11月29日から）」）の、期間の外の日のまとまり。 */
    private fun beyond(st: MagiState, h: Heard): List<List<java.time.LocalDate>> {
        val first = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return emptyList()
        val last = first.plusDays(st.dayCount - 1L)
        fun ends(word: String, year: (Int) -> Int) = Regex("\\((\\d{1,2})月(\\d{1,2})日$word\\)").findAll(h.said.text).mapNotNull { e ->
            val month = e.groupValues[1].toInt(); runCatching { java.time.LocalDate.of(year(month), month, e.groupValues[2].toInt()) }.getOrNull() }.toList()
        val until = ends("まで") { if (it < last.monthValue) last.year + 1 else last.year }.maxOrNull()
        val from = ends("から") { if (it > first.monthValue) first.year - 1 else first.year }.minOrNull()
        return listOf(generateSequence(from) { it.plusDays(1) }.takeWhile { it.isBefore(first) }.take(31).toList(),
            generateSequence(last.plusDays(1)) { it.plusDays(1) }.takeWhile { until != null && !it.isAfter(until) }.take(31).toList()).filter { it.isNotEmpty() }
    }

    private val BOUNDED = Regex("再来週|来週|今週|先週|翌週|第[1-6一二三四五六]週|[1-6一二三四五六]週目|[月火水木金土日]曜|土日|週末|平日|前半|後半|連休|[上中下初]旬|年末|年始|どこか")
    private val SPAN_START = Regex("(?:[月火水木金土日]曜日?|明日|明後日|あさって|今日|本日|[来今]週|日(?:くらい|ぐらい|ごろ|頃))(?:あたり)?から\\s*(?:\\d{1,2}|[一二三四五六七八九十])(?:日間|連休|週間)|[来今翌]週(?:は|に)?\\s*(?:\\d{1,2}|[一二三四五六七八九十])日間")
    private val OF_WEEK = Regex("[来今先翌]週|第[1-6一二三四五六]週|[1-6一二三四五六]週目")
    private val MONTHLY = Regex("[月週]に|毎[月週]|以上|以下|以内|未満|まで|上限|下限|回")
    /** 職員 [i] の話（複数の人を言った文でなければ文の全体）に、日付が無く回数だけがあるか。 */
    private fun countOnly(h: Heard, i: Int): Boolean {
        val mine = h.said.of(i)
        // 週・曜日・前半などの付いた日数（「来週のうち1日は休み」「平日に1日休み」）は、決まりの形では入らない＝日を聞く
        if (h.said.talkOf(i).let { BOUNDED.containsMatchIn(it) && !MONTHLY.containsMatchIn(it) && !(OF_WEEK.containsMatchIn(it) && (mine?.counts ?: h.said.counts).any { n -> n > 1 }) }) return false
        if (h.said.talkOf(i).let { SPAN_START.containsMatchIn(it) && !Regex("[月週]に|毎[月週]|回").containsMatchIn(it) }) return false
        return if (mine != null) mine.days.isEmpty() && mine.counts.isNotEmpty() else h.said.days.isEmpty() && h.said.dates.isEmpty() && h.said.counts.isNotEmpty()
    }

    /** 複数の人を言った文では、日の札をその人の話に出てくる日だけにする。 */
    private fun ownDays(h: Heard?, staff: Int, a: Ask): Ask {
        val mine = h?.takeIf { it.check }?.said?.of(staff)
        return if (mine == null || a.type != AskType.NUMBER) a else a.copy(options = mine.days.filter { it in a.min..a.max && it !in h.said.excluded }.sorted().map { Option("$it${a.unit}", "$it") })
    }

    /** 動かす先の日の後ろ（「休みを10日から13日に移して」）。「9日から12日に振替休日を」「15日から17日に延期になった旅行」は、続く日のまま。 */
    private const val MOVED_TO = "(?:に|へ)(?:移し|移動(?:し|で(?!き)|を|\\s*(?:\$|[。、\\n]))|動かし(?!た)|変更(?:し|で(?!き)|を|お願|希望|\\s*(?:\$|[。、\\n]))|変え|ずらし|振り?替え(?!休)|振替(?:し|で(?!き)|を|希望)|延期(?:し|で(?!き)|を|\\s*(?:\$|[。、\\n])))"

    /** [siblingDays] が足した行の印（確認の一覧にも出す）。 */
    private const val FILLED = "（文から補った日）"
    /** 並べた人のうち、AI が書かなかった人に足した行の印。 */
    private const val FILLED_STAFF = "（文から補った人）"

    /**
     * 「12日と13日に休み」のように日を並べた文で、AI が最初の日だけを書いたとき（3.727.154、音声検証の複数件の取りこぼし）:
     * 並びの中の日を 1 つでも読めた人・シフトで、残りの日も足す（文に並んだ日だけ。足した行も確認の一覧でチェックつきで見せる）。
     * 複数の人を言った文では、その並びを言った人にだけ足す（別の人の行へ日を足さない）。
     */
    private fun siblingDays(st: MagiState, ok: List<WishDraft>, heard: Heard): List<WishDraft> {
        val have = ok.map { it.staff to it.day }.toHashSet()
        val out = ArrayList<WishDraft>()
        val said = heard.said
        for (u in said.dayUnits) {
            if (u.days.size < 2 || u.pool) continue
            val js = u.days.mapNotNull { d -> matchDay(st, "$d") }
            // 種にする行: その並びの話が言うシフトと同じシフトの行だけ（「夜勤は12日、土日は休み」の 12日|夜勤 を土日へ広げない）
            val seeds = ok.filter { w -> w.staff !in heard.aside && w.day in js && (u.owner == null || w.staff in u.owner) && dateOf(st, w.day)?.let { said.seeds(u, w.staff, it.dayOfMonth, w.shift) } != false }
            for (w in seeds.distinctBy { it.staff to it.shift }) {
                for (j in js) {
                    if (dateOf(st, j)?.let { said.fillable(u, w.staff, it.dayOfMonth, w.shift) } == false) continue
                    if (have.add(w.staff to j)) out += WishDraft(w.staff, j, w.shift, "${st.staff[w.staff].name}|${DayText.short(st.startDate, j)}|${st.shifts[w.shift].kigou}$FILLED")
                }
            }
        }
        return out
    }

    /**
     * AI がルールの種類や欄の位置を取り違えた行を、欄の中身から直す（3.727.154、音声検証で見つかった形）。
     * 「期間」なのに: 「以外」の欄かグループ名がある→以外／日数の欄がシフト→日数を「?」にして右へずらす／日数の欄が職員名（数でもシフトでも期間の言葉でもない）→回数。
     * 「以外」の欄が 4 つでシフトの欄が数だけ→最低日数とみなしシフトを「?」に。直せなければそのまま（従来の聞き返しへ）。
     */
    internal fun repairRule(st: MagiState, row: List<String>): List<String> {
        val c = KIND_WORDS[row.getOrNull(0)]?.let { listOf(it) + row.drop(1) } ?: row
        when (c.getOrNull(0)) {
            // 「間隔|夜勤|夜勤|4」「間隔|4|夜勤」「間隔|夜勤|4日以上」: シフト 1 つと日数へ（違うシフトが 2 つある行はそのまま＝[RuleReading.gap] が聞かずに案内へ任せる）
            "間隔" -> {
                val rest = c.drop(1).filter { it.isNotEmpty() }
                val ks = rest.filter { matchShift(st, it) != null }.distinctBy { matchShift(st, it) }
                return listOf("間隔", ks.singleOrNull() ?: if (ks.isEmpty()) rest.firstOrNull { v -> v.none { it.isDigit() } } ?: "?" else ks.joinToString("、"), rest.firstOrNull { v -> matchShift(st, v) == null && v.any { it.isDigit() } } ?: "?")
            }
            "期間" -> {
                val c1 = c.getOrElse(1) { "" }
                if (c.any { it == "以外" } || matchGroup(st, c1) != null) {
                    val rest = c.drop(1).filter { it.isNotEmpty() && it != "以外" }
                    val min = rest.lastOrNull { v -> v.all { it.isDigit() } } ?: "?"
                    val g = rest.firstOrNull { matchGroup(st, it) != null } ?: "?"
                    val period = rest.firstOrNull { it != g && matchShift(st, it) == null && it != min } ?: "?"
                    val shifts = rest.filter { matchShift(st, it) != null }
                    return listOf("以外", g, period, shifts.joinToString("、").ifEmpty { "?" }, min)
                }
                if (c1.isNotEmpty() && c1 != "?" && !c1.any { it.isDigit() }) {
                    if (matchShift(st, c1) != null) return listOf("期間", "?") + c.drop(1)
                    // 日数の欄に「週」「毎月」などの言葉（職員名ではない）: 日数を聞く（職員名として回数に読み替えない）
                    if (matchStaff(st, c1) == null && c1.any { it in "週月日毎間" }) return listOf("期間", "?") + c.drop(2)
                    // 職員の回数を「期間」で書いた: 「2から5」は下限と上限、数 1 つは上限の欄へ（下限か上限かは [AiMeaning.range] が文の言い方と照らして確かめる）
                    val range = c.drop(3).joinToString("|")
                    val m = Regex("(\\d+)\\s*(?:から|〜|~|-)\\s*(\\d+)").find(range)
                    return listOf("回数", c1, c.getOrElse(2) { "?" }, m?.groupValues?.get(1).orEmpty(), m?.groupValues?.get(2) ?: range.filter { it.isDigit() })
                }
            }
            "以外", "全員" -> if (c.size == 4 && c[3].all { it.isDigit() } && c[3].isNotEmpty()) return listOf(c[0], c[1], c[2], "?", c[3])
        }
        return c
    }

    /** ルールの各欄を文と照らす（種類の欄は形なので照らさない）。 */
    private fun groundRule(st: MagiState, c0: List<String>, h: Heard?): List<String> {
        if (h == null || !h.check) return c0
        val c = c0.toMutableList()
        val shift: (String) -> Boolean? = { v -> matchShift(st, v)?.let { h.shift(st, it) } }
        // 数は種類で照らす: 数える幅の欄は「7日の中に」の数、回数・日数の欄は「2回」「1日以上」の数。日付・人数・記号の中の数字では通さない
        // 桁あふれの数字列（「99999999999」）は、文に無い値と同じ扱い
        fun number(v: String, said: (Int) -> Boolean): Boolean? = v.filter { it.isDigit() }.let { d -> if (d.isEmpty()) null else d.takeIf { it.length <= 3 }?.toIntOrNull()?.let(said) ?: false }
        // 形で読んだ数（[Heard.ruleSaid]）は、その行のシフト・職員・グループの話で言ったものだけ（[scopeOf]。シフトなどの欄を照らした後の行で決める）
        val count: (String) -> Boolean? = { v -> scopeOf(st, c).let { of -> number(v) { h.count(it, of) } } }
        val window: (String) -> Boolean? = { v -> scopeOf(st, c).let { of -> number(v) { h.window(it, of) } } }
        when (c.getOrNull(0)) {
            "禁止", "回避", "守る" -> (1 until c.size).forEach { unground(c, it, h, shift) }
            // 日数は、文から読み直す（[AiMeaning.spaces]）
            "間隔" -> unground(c, 1, h, shift)
            "期間" -> { unground(c, 2, h, shift); unground(c, 1, h, window); unground(c, 3, h, count) }
            "回数" -> {
                unground(c, 1, h) { v -> matchStaff(st, v)?.let { h.named(st, it) && !h.said.excluded(it) } }; unground(c, 2, h, shift)
                // 下限・上限は文に無ければ空欄（＝その側は決めない）。両方空なら上限を聞く。上限「0」は「入れない」「NG」の言い方でも通す
                val i = matchStaff(st, c.getOrElse(1) { "" }); val sh = matchShift(st, c.getOrElse(2) { "" })
                for (k in 3..4) if (k < c.size && count(c[k]) == false && !(k == 4 && c[k].trim() == "0" && i != null && sh != null && AiMeaning.zero(st, h, sh, i))) c[k] = ""
            }
            "以外", "全員" -> {
                unground(c, 1, h) { v -> matchGroup(st, v)?.let { h.group(st, it) } }
                unground(c, 2, h) { v -> h.period(st, periodCell(v)) }
                unground(c, 3, h) { v -> splitShifts(st, v).map { matchShift(st, it) }.takeIf { l -> l.isNotEmpty() && l.none { it == null } }?.all { h.shift(st, it!!) } }
                unground(c, 4, h, count)
            }
        }
        return c
    }

    /** ルールの行 [c] の数を探す範囲（[Scope]）。期間の行の回数の欄は、数える幅が読めていれば幅の中の日数、読めていなければどちらの形の数でもよい（月の回数を期間で書いた行＝[monthlyAsCount]）。 */
    private fun scopeOf(st: MagiState, c: List<String>): Scope = when (c.getOrNull(0)) {
        "期間" -> Scope(listOfNotNull(matchShift(st, c.getOrElse(2) { "" })), monthly = if (c.getOrElse(1) { "" }.any { it.isDigit() }) false else null)
        "回数" -> Scope(listOfNotNull(matchShift(st, c.getOrElse(2) { "" })), staff = matchStaff(st, c.getOrElse(1) { "" }), monthly = true)
        "以外", "全員" -> Scope(splitShifts(st, c.getOrElse(3) { "" }).mapNotNull { matchShift(st, it) }, group = matchGroup(st, c.getOrElse(1) { "" }), monthly = false)
        else -> Scope()
    }

    /** 月あたりの回数を「期間」で書いた行（数える日数が無い）: その話に職員が 1 人だけなら個人の回数として読み直す（上限か下限かは言い方の確かめが決める）。 */
    private fun monthlyAsCount(st: MagiState, c: List<String>, h: Heard): List<String> {
        if (c.getOrNull(0) != "期間") return c
        val p = pad(c, 4)
        val k = matchShift(st, p[2])
        if (p[1].any { it.isDigit() } || k == null || !AiMeaning.monthly(h, k)) return c
        val who = st.staff.indices.filter { AiMeaning.named(st, h, h.said.about(listOf(k)), it) }
        return if (who.size == 1) listOf("回数", st.staff[who[0]].name, p[2], "", p[3].filter { it.isDigit() }) else c
    }

    fun parseRules(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<RuleDraft> = RuleReading(st, heard?.unexpanded()).run {
        val lines = aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (checking) { owners = lines.mapNotNull(::owner); told = lines.flatMap(::told).toSet() }
        for (line0 in lines) take(line0)
        finish()
    }

    /** [parseRules] の読み取りの途中の状態と、種類ごとの読み方。 */
    private class RuleReading(val st: MagiState, val heard: Heard?) {
        val ok = ArrayList<RuleDraft>(); val bad = ArrayList<Rejected>()
        val asked = HashSet<String>()
        val checking = heard != null && heard.check
        val parens = parenNames(st); val twins = twinNames(st)
        val rest = st.shifts.firstOrNull { it.role == ShiftRole.Rest }
        var wishLike = false; var everyone = false; var onePerson = false; var removal = false
        /** グループの日数の行（以外・全員）があったか、同じシフトの並びを読んだ・聞いたシフト。 */
        var groupRow = false; val sameRun = HashSet<Int>()
        /** いま読んでいる行（表示する形）、それが確かめ済みの行か、済んだ確かめの印（[AiSequence.forbidden]）。 */
        var line = ""; var confirmed = false; var done = ""
        /** 読んだ行の欄（文と照らした後）。どの行にも出てこない決まりを知らせるのに使う（[AiMeaning.missed]）。 */
        val rows = ArrayList<List<String>>()
        /** いま読んでいる行の、文と照らす前の欄（AI が書いたままの数）。 */
        var written: List<String> = emptyList()
        /** 同じ読み取りの、主語を持つ行（職員の回数・グループの日数）。ほかの行の「全員の決まりか」の確かめで、その主語を数えない（[AiMeaning.Owner]）。 */
        var owners: List<AiMeaning.Owner> = emptyList()
        /** 同じ読み取りのどれかの行で入る、文で言った並び。合わない行の「文のとおり」の札に、もう入る並びを出さない（[AiSequence.forbidden]）。 */
        var told: Set<List<Int>> = emptySet()
        fun told(line0: String): List<List<Int>> {
            if (noteOf(line0) != null) return emptyList()
            val c = cells(MARK.find(line0)?.let { line0.substring(it.range.last + 1) } ?: line0, parens, twins)?.let { repairRule(st, it) }?.takeIf { it[0] in AiSequence.KINDS }?.let { groundRule(st, it, heard) } ?: return emptyList()
            val on = heard!!.orders.orders.map { it.shifts }.toSet()
            return AiSequence.align(heard, c[0], c.drop(1).filter { it.isNotEmpty() }.map { matchShift(st, it) }).orEmpty().map { it.ks }.filter { it in on }
        }
        /** 日を言わない「夜勤なしを希望」（[AiMeaning.monthLong]）の行を聞いたか（希望の入口への案内を重ねない＝あちらでは入らない）。 */
        var askedMonthLong = false
        fun owner(line0: String): AiMeaning.Owner? {
            if (noteOf(line0) != null) return null
            val c = cells(MARK.find(line0)?.let { line0.substring(it.range.last + 1) } ?: line0, parens, twins)?.let { repairRule(st, it) } ?: return null
            fun number(n: Int) = c.getOrNull(n)?.filter { it.isDigit() }?.takeIf { it.length in 1..3 }?.toIntOrNull()
            return when (c[0]) {
                "回数" -> matchStaff(st, c.getOrElse(1) { "" })?.let { i -> matchShift(st, c.getOrElse(2) { "" })?.let { k -> AiMeaning.Owner(i, null, listOf(k), listOfNotNull(number(3), number(4))) } }
                "以外" -> matchGroup(st, c.getOrElse(1) { "" })?.let { g ->
                    splitShifts(st, c.getOrElse(3) { "" }).map { matchShift(st, it) }.takeIf { l -> l.isNotEmpty() && l.none { it == null } }?.let { ks -> AiMeaning.Owner(null, g, ks.filterNotNull(), listOfNotNull(number(4))) }
                }
                else -> null
            }
        }

        // 向き・強さを文の言い方と照らす（確かめ済みの行は聞かない）。問いになった行は、答えてから入る
        // [part] はその決まりを言った文（曜日を言っていれば、曜日が入らないことを先に確かめる）
        fun accept(item: RuleDraft, part: (Heard) -> String, check: (Heard) -> Rejected?) {
            val q = if (heard != null && !confirmed) (AiMeaning.weekday(heard, part(heard), line, done) ?: check(heard)) else null
            if (q != null) bad += q else ok += item
        }
        // 欄の欠けた行の聞き返し。この入口では受けない話（連勤・人数・間隔・同じ日・希望）の文から AI が作った行は聞かない＝専用の問い・案内に任せる
        fun back(r: Rejected, shifts: List<Int?>, staff: Int? = null, groupRow: Boolean = false) {
            val ks = shifts.filterNotNull().distinct()
            if (checking && AiMeaning.elsewhere(heard!!, ks, staff, groupRow)) return
            bad += r
            if (checking && staff != null && AiMeaning.monthLong(heard!!, staff, ks.singleOrNull())) askedMonthLong = true
        }

        fun take(line0: String) {
            // AI が書いた案内・確かめ済みの印は受けない（[WishReading.read] と同じ）
            val note = noteOf(line0)
            if (note != null) { if (!checking) bad += note; return }
            val prefix = MARK.find(line0)
            val lineIn = if (prefix == null) line0 else line0.substring(prefix.range.last + 1)
            done = if (checking) "" else prefix?.groupValues?.get(1).orEmpty()
            confirmed = !checking && prefix != null && done.isEmpty()
            val raw = cells(lineIn, parens, twins)?.let { repairRule(st, it) } ?: return
            written = raw
            val c0 = groundRule(st, raw, heard).let { if (checking) monthlyAsCount(st, it, heard!!) else it }
            line = if (c0 == raw) lineIn else c0.joinToString("|")
            if (c0 != raw && !asked.add(line)) return
            rows += c0
            val mark = bad.size
            // 決まりを消す話（「…の禁止を取り消して」）から AI が作った行は入れない＝消し方を案内する
            if (checking && !confirmed && (c0[0] in RULE_KINDS || c0[0] == "以外" || c0[0] == "全員")) {
                val staff = if (c0[0] == "回数") c0.getOrNull(1)?.let { matchStaff(st, it) } else null
                val shifts = c0.drop(1).flatMap { splitShifts(st, it) }.mapNotNull { matchShift(st, it) }.distinct()
                if (AiMeaning.removes(heard!!, if (c0[0] == "回数") shifts.take(1) else shifts, staff)) { removal = true; return }
            }
            try {
                when (c0[0]) {
                    "禁止", "回避", "守る" -> sequence(c0)
                    "間隔" -> gap(c0)
                    "期間" -> period(c0)
                    "連勤" -> consecutive(c0)
                    "回数" -> staffRange(c0)
                    "以外", "全員" -> groupDays(c0)
                    else -> unknown(c0)
                }
            } finally {
                if (confirmed) for (n in mark until bad.size) bad[n] = bad[n].copy(confirmed = true)
                // 欄を聞く行は、空けた欄のまま覚える（答えで埋まる決まりを、書き落としと知らせない）
                bad.drop(mark).lastOrNull()?.cells?.let { rows[rows.size - 1] = it }
            }
        }

        /** 並びの行（禁止・回避・守る）: 文で言った並び・続け方に合わせてから（[AiSequence.align]）、1 つずつ確かめる。 */
        fun sequence(c0: List<String>) {
            val c = pad(c0, 3); val want = c[0] == "守る"
            val slots = (1 until c.size).filter { c[it].isNotEmpty() }
            val idx = slots.map { matchShift(st, c[it]) }
            val known = idx.filterNotNull().distinct()
            val miss = idx.indexOf(null)
            // 1 つの欄に並べたシフト（「禁止|夜勤|日勤、遅番」）は、1 つずつの行に
            if (checking && miss >= 0) splitShifts(st, c[slots[miss]]).let { ws -> if (ws.size > 1 && ws.all { matchShift(st, it) != null }) { for (w in ws) sequence(c.toMutableList().also { it[slots[miss]] = w }); return } }
            // 文に書いてあるのに登録に無い（1 つに決まらない）シフトの名前は、ほかの並びで埋めずに聞く（読めた欄だけで文の並びになる「禁止|全員|夜勤|日勤」は、そのまま合わせる）
            val strange = checking && miss >= 0 && heard!!.orders.orders.none { known.size > 1 && it.shifts == idx.filterNotNull() } && c[slots[miss]].let { w -> !NOT_SHIFT.containsMatchIn(fold(w)) && fold(w) in heard.raw.text }
            val said = if (checking && !strange) AiSequence.align(heard!!, c[0], idx) else null
            if (checking && known.size == 1) spanOf(known[0])?.let { (d, m) -> windowed(d, st.shifts[known[0]].kigou, "$m"); return }
            when {
                // どのシフトも文に無く、並び・続け方の話も無い文（「特に決まりはないです」）から AI が作った行
                checking && known.isEmpty() && !heard!!.orders.cued(heard.raw.text) -> {}
                said != null -> said.forEach { ordered(it, asIs = it.word == c[0] && it.ks == idx, turned = it.word != c[0] && it.ks.distinct().size > 1 && heard!!.orders.rests(it.ks.last()).let { off -> if (want) off else !off && it.word == "守る" && AiSequence.bare(heard, it.ks) }) }
                slots.size > 5 -> back(Rejected(line, "並びは 2〜5 日で書きます"), idx)
                // 「5日勤務したら次の日は休み」に 守る|日勤|休み と書いた行: 日数で数える決まり（期間の制約）
                checking && want && miss >= 0 && rest != null && heard!!.ruleSaid.cycle != null && known.all { heard.orders.rests(it) } -> listOf("期間", "?", rest.kigou, heard.ruleSaid.counts.singleOrNull()?.toString() ?: "?").let { p -> line = p.joinToString("|"); written = p; period(p) }
                // 職員の名前がある文の、欄の欠けた並び（「佐藤さんは夜勤に入れない」→「禁止|夜勤」）は 1 人だけの話＝聞かずに案内する
                checking && (miss >= 0 || slots.size < 2) && AiMeaning.named(st, heard!!, heard.said.about(known)) -> if (!AiMeaning.elsewhere(heard, known)) onePerson = true
                miss >= 0 -> back(Rejected(line, missing("シフト", c[slots[miss]]), c, shiftAsk(st, slots[miss], "並びの ${miss + 1} 日目のシフトは？")), idx)
                slots.size < 2 -> back(Rejected(line, "並びは 2〜5 日で書きます", c, shiftAsk(st, c.size, "続けて入れ${if (want) "たい" else "ない"}シフトは？（${slots.size + 1} 日目）")), idx)
                checking && known.size == 1 && AiMeaning.sameShiftElsewhere(heard!!, known[0]) -> {}
                else -> ordered(AiSequence.Row(c[0], idx.map { it!! }), asIs = true)
            }
        }

        /** 並びの行 1 つ [r]（[asIs]＝AI の書いたまま）。入れない並びの強さは AI の書いた種類ではなく、文の言い方で決める（[AiSequence.strength]）。 */
        fun ordered(r: AiSequence.Row, asIs: Boolean, turned: Boolean = false) {
            val sym = r.ks.map { st.shifts[it].kigou }
            val want = r.word == "守る"
            // 同じ並びの 2 行目と、もう札に出した並び（「休みか遅番」の 2 行目）
            // 「夜勤と夜勤の間に休みを2日入れて」の 夜勤→休み→休み は、間隔の問いの札で選ぶ
            if (checking && want && heard!!.orders.orders.none { it.shifts == r.ks } && gaps.spaces.any { g -> g.k == r.ks[0] && g.rest != null } && r.ks.drop(1).all { heard.orders.rests(it) }) return
            if (checking && (!sequences.add(want to r.ks) || carded(r.ks) || AiSequence.baseless(heard!!, r))) return
            if (r.ks.distinct().size == 1) sameRun += r.ks[0]
            AiSequence.long(st, r)?.let { bad += it; return }
            val before = line to done
            if (!asIs) line = (listOf(r.word) + sym).joinToString("|")
            val by = if (want || heard == null || confirmed || 's' in done) AiSequence.Weight(r.word, false) else AiSequence.strength(st, heard, r.ks, r.word, line)
            val word = by.word
            if (word != null && word != r.word) line = (listOf(word) + line.split('|').drop(1)).joinToString("|")
            // 決まったら、残りの確かめの札にも持ち回る（済みの印 s）
            if (!want && word != null && 's' !in done) done += 's'
            accept(if (want) RuleDraft.Wanted(sym, line) else RuleDraft.Forbidden(sym, line, weak = (word ?: r.word) == "回避"), { AiSequence.part(it, r.ks) }) { h ->
                if (want && turned) AiSequence.turnedBack(st, h, r.ks, line, done, owners) else if (want) AiSequence.wanted(st, h, r.ks, line, done, owners, taken = told) else if (turned) AiSequence.turned(st, h, r.ks, line, done, owners) else AiSequence.forbidden(st, h, r.ks, line, done, owners, word = word ?: r.word, weigh = by.takeIf { word == null }, taken = told) }
            line = before.first; done = before.second
        }
        val sequences = HashSet<Pair<Boolean, List<Int>>>()
        /** 並び [ks]（シフトの番号）を入れる札が、もう出した問いにあるか。 */
        fun carded(ks: List<Int>): Boolean = bad.any { r -> r.ask?.options?.any { o -> o.value.lines().any { v ->
            v.split('|').let { c -> c.drop(c.indexOfFirst { it in AiSequence.KINDS }.let { if (it < 0) c.size else it + 1 }).map { matchShift(st, it) } } == ks } } == true }

        /** 文で言った、同じシフトの間隔の話。AI の行の数によらず、[finish] が日付の札で聞く。 */
        val gaps by lazy { if (checking) AiMeaning.gaps(st, heard!!) else AiMeaning.Gaps(emptyList(), emptyList(), false) }
        /** AI が間隔の行を書いたシフト。 */
        val gapRows = HashSet<Int>()
        /** 文で言った間隔 [s]。日付の例で日数が決まり、AI も間隔の行を書いていれば、そのまま入れる（誰の話か・取り消しは確かめる）。 */
        fun spaced(s: AiMeaning.Space) {
            val sym = st.shifts[s.k].kigou; val twice = listOf(sym, sym); val n = s.gaps.singleOrNull()
            // 「1日は空けてね、続けてはなしで」: 続けて入れない並びが、もう入る・もう聞いている
            if (s.said == listOf(1) && (ok.any { it is RuleDraft.Forbidden && it.kigou == twice } || carded(listOf(s.k, s.k)))) return
            if (!s.sure || n == null || n > st.dayCount || s.k !in gapRows) { bad += AiMeaning.space(st, s); return }
            line = "間隔|$sym|$n"; done = "v"; confirmed = false
            accept(RuleDraft.Gap(sym, n, line), { it.said.about(listOf(s.k)) }) { h -> AiMeaning.gap(st, h, s.k, n, line, done, owners) }
        }
        /** シフトの間隔の行。文に間隔の話があれば [gaps] に任せる。 */
        fun gap(c0: List<String>) {
            val c = pad(c0, 3); val k = matchShift(st, c[1])
            if (k != null) gapRows += k
            val n = c[2].filter { it.isDigit() }.takeIf { it.length <= 3 }?.toIntOrNull()
            val of = Scope(listOfNotNull(k))
            when {
                checking && (gaps.spaces.any { k == null || it.k == k } || AiMeaning.gapTalk(heard!!) && (k == null || gaps.spaces.isEmpty() || n == null || n !in heard.numbers || gaps.wides.any { it.k == k } || k !in heard.raw.shiftsSaid(heard.raw.text))) -> {}
                checking && k != null && spanOf(k) != null -> spanOf(k)!!.let { (d, m) -> windowed(d, c[1], "$m") }
                // 「夜勤は5日に1回まで」を間隔で書いた行は、期間の行と同じ（上限の札で、間隔と続けて入れない並びの 2 行にする）
                checking && k != null && n != null && heard!!.window(n, of) && heard.count(1, of) -> windowed(n, c[1], "1")
                // 「10日に2回は夜勤を入れて」の 10 日は、数える幅
                checking && k != null && n != null && heard!!.window(n, of) -> windowed(n, c[1], (heard.said.counts + heard.ruleSaid.counts).singleOrNull()?.toString() ?: "?")
                // 月の回数（「夜勤は月4回まで」）・並び・続け方の話を間隔とも書いた行
                checking && k != null && AiMeaning.monthly(heard!!, k) -> {}
                checking && (heard!!.orders.orders.any { k == null || k in it.shifts } || heard.orders.runs.any { k == null || it.k == k }) -> {}
                k == null -> back(Rejected(line, missing("シフト", c[1]), c, shiftAsk(st, 1, "どのシフトの間隔ですか？")), emptyList())
                checking -> back(AiMeaning.space(st, AiMeaning.spaceOf(heard!!, k, n?.takeIf { it in heard.numbers })), listOf(k))
                // 間が 1 日（次は 2 日後から）＝続けて入れない並び
                n == 2 -> { if (!confirmed) done += 'r'; val row = listOf(if (confirmed) "回避" else "禁止", c[1], c[1]); line = row.joinToString("|"); sequence(row) }
                n == null || n !in 3..st.dayCount -> bad += Rejected(line, "間隔の日数は 2〜${st.dayCount} で書きます", c, AiMeaning.gapAsk(st, 2, st.shifts[k].kigou))
                else -> accept(RuleDraft.Gap(st.shifts[k].kigou, n, line), { it.said.about(listOf(k)) }) { h -> AiMeaning.gap(st, h, k, n, line, done, owners) }
            }
        }

        /** 文が「D 日にシフト [k] を M 回」とだけ言っているときの D と M（間隔・並び・続け方の話が無い。「週に2日は休み」に 間隔・回避・守る と書いた行は、この期間の行）。 */
        fun spanOf(k: Int): Pair<Int, Int>? {
            val h = heard!!; val of = Scope(listOf(k))
            if (AiMeaning.gapTalk(h) || h.orders.orders.isNotEmpty() || h.orders.runs.isNotEmpty() || h.orders.cued(h.raw.text)) return null
            val d = h.windows.filter { h.window(it, of) }.singleOrNull() ?: return null
            // 「夜勤は連日にならないようにして、休みは7日に1回以上」の 7 日は、休みの話
            if (h.raw.sentences.flatMap { it.split('、') }.any { p -> d in numbersIn(p) && h.raw.shiftsSaid(p).let { ks -> ks.isNotEmpty() && k !in ks } }) return null
            return (h.said.counts + h.ruleSaid.counts).filter { it != d && it in 1 until d && h.count(it, of) }.distinct().singleOrNull()?.let { d to it }
        }
        /** 間隔・種類の読めない行を、期間の行として読む。 */
        fun windowed(days: Int, shift: String, min: String) = listOf("期間", "$days", shift, min).let { c -> line = c.joinToString("|"); rows[rows.size - 1] = c; written = c; period(c) }
        fun period(c0: List<String>) {
            val c = pad(c0, 4)
            val days = c[1].filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..st.dayCount }
            val k = matchShift(st, c[2])
            val min = c[3].filter { it.isDigit() }.toIntOrNull()
            // AI が書いたままの日数・回数（文と照らせずに空欄になった数）
            val (wroteDays, wroteMin) = listOf(1, 3).map { n -> written.getOrNull(n)?.filter { it.isDigit() }?.takeIf { it.length <= 3 }?.toIntOrNull() }
            // このシフトの話で言った数だけを、この行の幅・日数とみなす（幅と日数を入れ替えて確かめるので、数の形は問わない）
            val of = Scope(listOfNotNull(k))
            fun window(): Ask {
                // 「3日働いたら1日休む」は 4 日の中に 1 回＝その日数を 1 枚目の札にする。幅を言っていない文で両方の欄が空なら、文の数を札にする
                val cards = if (!checking) emptyList() else (listOfNotNull(heard!!.ruleSaid.cycle) + heard.windows.filter { heard.window(it, of) }.sorted()).ifEmpty { if (min == null) heard.numbers.sorted() else emptyList() }
                return Ask(1, "何日の中で数えますか？", AskType.NUMBER, cards.distinct().filter { it in 1..st.dayCount && it != min }.take(4).map { Option("${it}日", "$it") },
                    min = 1, max = st.dayCount, unit = "日", of = NumberOf.WINDOW)
            }
            // そのシフトの決まりの数を文が言っていない: 数える幅がどれも別のシフトの話で、回数もどれも別のシフトの区切りの数（「24日は休み。夜勤は月4回まで」の 4）か、AI が幅に書いた数が文の日付
            fun unsaid(): Boolean {
                val h = heard!!
                val dated = wroteDays != null && h.dated(wroteDays) && wroteDays !in h.counts && wroteDays !in h.windows
                return h.windows.none { h.window(it, of) } && (dated || h.counts.none { n -> h.count(n, of) && !(k != null && h.said.strays(n, k)) })
            }
            when {
                // 数える日数も回数も無い行は聞かない: AI が数を書いていない行（「休みは多めに」）、文の数がどれも日付の行（希望の形の「24日は休み」）、シフトも文に無い行、
                // そのシフトの数を言っていない文の行（[unsaid]）、連勤の問い（[finish]）が代わりに確かめる休みの行（「連勤は5日まで。6日目は休み」）
                checking && days == null && min == null && (k == null || (wroteDays == null && wroteMin == null) || unsaid() ||
                    (rest != null && st.shifts[k] === rest && AiMeaning.consecutive(st, heard!!, rest.kigou) { false } != null)) -> {}
                // 日数の欄の数を回数として、回数の欄の数を幅として言った行（欄の取り違え）: 黙って捨てずに、入れ替えた行を札で確かめる
                checking && days == null && min == null && k != null && wroteDays != null && wroteMin != null && wroteDays in 1..wroteMin && wroteMin <= st.dayCount &&
                    heard!!.count(wroteDays, of) && heard.window(wroteMin, of) -> back(AiMeaning.swappedPeriod(st, k, wroteMin, wroteDays, written.joinToString("|")), listOf(k))
                // 月あたりの回数（「夜勤は月8回まで」）は数える日数を聞かずに、③へ案内する
                checking && days == null && k != null && AiMeaning.monthly(heard!!, k) && !AiMeaning.named(st, heard, heard.said.about(listOf(k))) ->
                    if (!AiMeaning.elsewhere(heard, listOf(k))) everyone = true
                // 「最低でも2連休」を 7 日に 2 回と書いた行: 幅は文に無く、日数は続け方の数
                checking && days == null && k != null && heard!!.windows.isEmpty() && heard.orders.runs.any { it.k == k && (it.floor == min || it.cap == min) } -> {}
                days == null -> back(Rejected(line, "日数「${c[1]}」は 1〜${st.dayCount} で書きます", c, window()), listOf(k))
                k == null -> back(Rejected(line, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトを数えますか？")), emptyList())
                min == null || min !in 1..days -> back(Rejected(line, "最低回数「${c[3]}」は 1〜$days で書きます", c,
                    Ask(3, "$days 日の中に ${st.shifts[k].kigou} を何回以上？", AskType.NUMBER, min = 1, max = days, unit = "回")), listOf(k))
                else -> accept(RuleDraft.Period(days, st.shifts[k].kigou, min, line), { it.said.about(listOf(k)) }) { h -> AiMeaning.period(st, h, days, k, min, line, done, owners) }
            }
        }

        /** 連勤の上限の問い（[AiMeaning.consecutive]）の答え。AI の行としては受けない＝必ず問いで確かめてから入れる。 */
        fun consecutive(c0: List<String>) {
            if (checking || rest == null) return
            val n = c0.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull()
            if (n == null || n !in 1 until st.dayCount) bad += Rejected(line, "連勤の数は 1〜${st.dayCount - 1} で書きます", listOf("連勤", "?"),
                Ask(1, "何連勤までにしますか？", AskType.NUMBER, min = 1, max = st.dayCount - 1, unit = "連勤"))
            else accept(RuleDraft.Period(n + 1, rest.kigou, 1, "期間|${n + 1}|${rest.kigou}|1"), { it.said.sentencesWith(n).joinToString("。").ifEmpty { it.said.text } }) { h -> AiMeaning.consecutiveWho(st, h, n, "${n}連勤まで") }
        }

        fun staffRange(c0: List<String>) {
            val m = pad(c0, 5).toMutableList()
            val i = matchStaff(st, m[1])
            if (i == null) {
                val k = matchShift(st, m[2])
                if (sameNamed(st, m[1])) { back(Rejected(line, SAME_NAME), listOf(k)); return }
                val everyoneWord = m[1] == "?" || m[1].isBlank() || matchGroup(st, m[1]) != null || EVERYONE.any { norm(it) == norm(m[1]) }
                when {
                    // 名簿に無い名前の「夜勤なし」（「山田さんは夜勤なしで」）: 文に 0 という数は無い＝空けた欄を戻して、誰の話かを聞く
                    checking && !everyoneWord && k != null && written.getOrNull(4) == "0" && AiMeaning.noneFor(heard!!, m[1], k) -> { m[4] = "0"; back(Rejected(m.joinToString("|"), missing("職員", m[1]), m.toList(), staffAsk(st, 1, m[1])), listOf(k)) }
                    // 職員も回数も無い行は聞かない（読めた決まりに数えない＝文の「山本さんは夜勤なし」は [AiMeaning.missed] が知らせる。「山本さん以外は夜勤なし」は全員・グループの話）
                    checking && (3..4).none { n -> m[n].any { it.isDigit() } } -> { rows[rows.size - 1] = listOf(""); if (k != null && everyoneWord && AiMeaning.noneAtAll(heard!!, k)) everyone = true }
                    // 職員の名前の無い文（「夜勤は月8回まで」「新人の夜勤は月2回まで」）は全員・グループの話＝職員を聞かずに案内する
                    // 「佐藤さん以外は」と、除いた人の名前しか無い文も
                    checking && everyoneWord && (!heard!!.said.names(heard.said.text) || heard.said.allExcluded()) -> if (!AiMeaning.elsewhere(heard, listOfNotNull(k))) everyone = true
                    else -> back(Rejected(line, missing("職員", m[1]), m.toList(), staffAsk(st, 1, if (m[1] == "?") heard?.text.orEmpty() else m[1])), listOf(k))
                }
                return
            }
            val same = if (checking) heard!!.namesakes(st, i) else emptySet()
            if (same.isNotEmpty()) {
                m[1] = "?"
                back(Rejected(m.joinToString("|"), "文の名前に当てはまる人が ${same.size} 人います（${same.sorted().joinToString("・") { st.staff[it].name }}）", m.toList(), staffAsk(st, 1, heard!!.text)), listOf(matchShift(st, m[2])))
                return
            }
            // 複数の人を言った文: その人の話に出てくるシフト・回数だけを信じる
            val mine = if (checking) heard!!.said.of(i) else null
            if (mine != null) {
                val shiftOff = mine.shifts.isNotEmpty() && matchShift(st, m[2])?.let { it !in mine.shifts } == true
                val nums = (3..4).mapNotNull { m[it].filter { ch -> ch.isDigit() }.toIntOrNull() }
                // 形で読んだ月の回数（「休みは月9日から11日まで」の 9 と 11）も、その人の回数
                val counts = mine.counts + heard!!.monthlyOf(i)
                val numsOff = counts.isNotEmpty() && nums.isNotEmpty() && nums.none { it in counts }
                if (shiftOff && numsOff) { bad += Rejected(line, "文と合わない行（別の人のシフト・回数が付いています）"); return }
                if (shiftOff) m[2] = "?"
                if (counts.isNotEmpty()) for (n in 3..4) if (m[n].filter { ch -> ch.isDigit() }.toIntOrNull()?.let { it !in counts && !(it == 0 && matchShift(st, m[2])?.let { k -> AiMeaning.zero(st, heard, k, i) } == true) } == true) m[n] = ""
            }
            val c = m.toList()
            val k = matchShift(st, c[2])
            val shown = if (c == pad(c0, 5)) line else c.joinToString("|")
            // 4 桁以上の数字列は回数ではない（読めない値を設定に残さない）
            val hiIn = c[4].filter { it.isDigit() }.takeIf { it.length <= 3 }.orEmpty()
            // 上限 0 回は「入れない」＝下限も 0（今の下限を残すと、下限＞上限になって聞き返しが 1 つ増える）
            val loIn = c[3].filter { it.isDigit() }.takeIf { it.length <= 3 }.orEmpty().ifEmpty { if (hiIn.toIntOrNull() == 0) "0" else "" }
            if (k == null) { back(Rejected(shown, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトの回数ですか？")), emptyList(), i); return }
            val who = "${st.staff[i].name} の ${st.shifts[k].kigou}"
            fun count(slot: Int, q: String, min: Int = 0, max: Int = st.dayCount) = Ask(slot, q, AskType.NUMBER, min = min, max = max, unit = "回")
            // AI が範囲で書き、文もその 2 つの数を範囲で言っているのに、片方（両方）が回数として照らせなかった行（「休みは9日から11日」）:
            //   残った片側だけを聞くと、どの札でも文の範囲にならない＝範囲そのものを 1 枚目の札にする
            val span = if (!checking || (loIn.isNotEmpty() && hiIn.isNotEmpty())) null
                else listOf(3, 4).map { n -> written.getOrNull(n)?.filter { it.isDigit() }?.takeIf { it.length <= 3 }?.toIntOrNull() }.let { (a, b) -> if (a != null && b != null) a to b else null }
                    ?.takeIf { it in heard!!.ruleSaid.ranges && it.second <= st.dayCount }
            if (loIn.isEmpty() && hiIn.isEmpty()) {
                // 回数を尋ねる文（「何回入れられますか」）は決まりにしない。それ以外は上限を聞く（問いが側を言うので、答えた後は向きを聞かない）
                if (heard != null && !confirmed && AiMeaning.asksCount(heard, i)) bad += Rejected(shown, AiMeaning.COUNT_QUESTION)
                // 「上限はなしにして」は決まりを外す話＝消し方を案内する
                else if (checking && AiMeaning.unlimits(heard!!, k, i)) removal = true
                else if (span != null) back(AiMeaning.spanOrDates(st, i, k, span, shown), listOf(k), i)
                else back(Rejected(shown, "下限か上限のどちらかを書きます", c, count(4, "$who は月に何回までですか？（上限）"), confirmed = true), listOf(k), i)
                return
            }
            // 変える前と後の範囲を 2 行に書いた読み取り（「2〜3回から4〜6回に」→ 2|3 と 4|6）: 前の範囲の行は聞かずに落とす（後の範囲の行が入る）
            // 文の範囲の端だけの行（「6回から8回に増やして」の 8・8）は、前の範囲の行ではない
            if (checking && !confirmed && AiMeaning.rangeAfter(heard!!, i, k, loIn, hiIn)?.takeIf { (a, b) -> listOf(loIn, hiIn).any { x -> x.toIntOrNull().let { it != a && it != b } } }?.let { (a, b) ->
                    owners.any { o -> o.staff == i && o.shifts == listOf(k) && o.numbers.isNotEmpty() && o.numbers.all { it == a || it == b } } } == true) return
            // 前の数と後の数を 2 行に書いた読み取り（「3回までだったのを5回までに」→ ||5 と ||3）も、前の数の行は聞かずに落とす（「夜勤は月4回まで、佐藤さんだけ6回まで」の 4 も）
            if (checking && !confirmed && (loIn.isEmpty() || hiIn.isEmpty())) (loIn + hiIn).toIntOrNull()?.let { n -> AiMeaning.countAfter(heard!!, i, k, n) ?: heard.said.ownCounts(i, k, n).singleOrNull() }?.let { later ->
                if (owners.any { o -> o.staff == i && o.shifts == listOf(k) && o.numbers == listOf(later) }) return }
            val q = if (heard != null && !confirmed) (AiMeaning.weekday(heard, heard.said.about(listOf(k), i), shown, done) ?: AiMeaning.range(st, heard, i, k, loIn, hiIn, shown, span, done)) else null
            if (q != null) { bad += q; return }
            // 同じ人・同じシフトの行は 1 行にまとめる（「2回以上」「5回まで」を別の行で書かれても、後の行が前の側を消さない）
            val prev = ok.indexOfFirst { it is RuleDraft.StaffRange && it.staff == i && it.shift == k }
            val saidLo = loIn.ifEmpty { (ok.getOrNull(prev) as? RuleDraft.StaffRange)?.saidLo.orEmpty() }
            val saidHi = hiIn.ifEmpty { (ok.getOrNull(prev) as? RuleDraft.StaffRange)?.saidHi.orEmpty() }
            // 書かなかった側は今の設定を残す（確認画面にも登録後の値を出す）
            val now = st.staffRange["$i,$k"]
            val (lo, hi) = mergeRange(now, saidLo, saidHi)
            val l = lo.toIntOrNull(); val u = hi.toIntOrNull()
            val setting = if (now == null || (now.lo.isBlank() && now.hi.isBlank())) "" else "（今の設定は ${now.lo.ifBlank { "－" }}〜${now.hi.ifBlank { "－" }} 回）"
            val conflict = when {
                l != null && l > st.dayCount -> Rejected(shown, "回数は 0〜${st.dayCount} で書きます", c, count(3, "$who は月に何回以上ですか？（下限）"))
                u != null && u > st.dayCount -> Rejected(shown, "回数は 0〜${st.dayCount} で書きます", c, count(4, "$who は月に何回までですか？（上限）"))
                l == null || u == null || l <= u -> null
                // 言わなかった側（今の設定のまま）を聞く。両方言ったときは欄の取り違え＝入れ替えた行を選んでもらう
                saidLo.isNotEmpty() && saidHi.isNotEmpty() -> AiMeaning.swapped(st, i, k, l, u, shown)
                saidHi.isEmpty() -> Rejected(shown, "下限が上限より大きくなります$setting", c, count(4, "$who は月に何回までですか？（上限・下限 $l 回以上）", min = l))
                else -> Rejected(shown, "下限が上限より大きくなります$setting", c, count(3, "$who は月に何回以上ですか？（下限・上限 $u 回以下）", max = u))
            }
            if (conflict != null) { bad += conflict.copy(confirmed = true); return }
            val item = RuleDraft.StaffRange(i, k, lo, hi, shown, saidLo, saidHi)
            if (prev >= 0) ok[prev] = item else ok += item
        }

        fun groupDays(c0: List<String>) {
            val all = c0[0] == "全員"
            val c = pad(c0, 5)
            val g = matchGroup(st, c[1])
            // 「第3週」と言った週を AI が今月の日付で書いた → 週の言い方に戻す（毎月その週に効く）
            val period = periodCell(c[2]).let { heard?.weeks?.get(rangeKey(it)) ?: it }
            val wins = com.magi.app.v6.FreeDayRule.windows(period, st.startDate, st.dayCount)
            val ks = splitShifts(st, c[3])
            val idx = ks.map { matchShift(st, it) }
            val n = c[4].filter { it.isDigit() }.toIntOrNull()
            val longest = wins?.maxOf { it[1] - it[0] + 1 } ?: 0
            val before = bad.size
            // 「全員がそろう日」の話（全員の行、または「そろう・全員」と言った文）は、「同じ日・一緒」と言っていても聞き返す
            val together = all || (checking && AiMeaning.togetherTalk(heard!!))
            when {
                g == null -> back(Rejected(line, missing("グループ", c[1]), c,
                    Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) })), idx, groupRow = together)
                wins.isNullOrEmpty() -> back(Rejected(line, if (c[2] == "?") missing("期間", c[2]) else "期間「${c[2]}」が読めません（毎週・第3週・12/14〜12/20）", c, periodAsk(st, 2, heard)), idx, groupRow = together)
                ks.isEmpty() || idx.any { it == null } -> back(Rejected(line, missing("シフト", ks.getOrNull(idx.indexOf(null)) ?: c[3]), c,
                    shiftsAsk(st, 3, if (all) "出勤に数えないシフトは？（複数可）" else "どのシフト以外にしますか？（複数可）")), idx, groupRow = together)
                n == null || n !in 1..longest -> back(Rejected(line, "${if (all) "日数" else "最低日数"}「${c[4]}」は 1〜$longest で書きます", c,
                    Ask(4, if (all) "$period に全員がそろう日を何日以上？" else "$period ごとに何日以上？", AskType.NUMBER, min = 1, max = longest, unit = "日")), idx, groupRow = together)
                else -> {
                    // 除くシフトはシフトの一覧の順（[inShiftOrder] と同じ＝順だけ違う同じ決まりを 2 行にしない）
                    val kigou = idx.map { it!! }.distinct().sorted().map { st.shifts[it].kigou }
                    accept(if (all) RuleDraft.AllHands(g, period, kigou, n, line) else RuleDraft.FreeDay(g, period, kigou, n, line), { h -> h.said.about(idx.map { it!! }.distinct()) }) { h ->
                        AiMeaning.groupDays(st, h, all, g, period, kigou, n, line, done)
                    }
                }
            }
            if (bad.size > before || ok.any { it is RuleDraft.AllHands || it is RuleDraft.FreeDay }) groupRow = true
        }

        /** 種類の語が読めない行（「制限|山本さん|遅番|2|4」「最低|休み|14|4」）を、欄の中身で決めた行。職員とシフト 1 つと数＝個人の回数、シフト 1 つと数 2 つ＝期間（大きいほうが日数）。ほかは null。 */
        fun kindOf(c0: List<String>): List<String>? {
            val rest = c0.drop(1).filter { it.isNotBlank() && it != "?" }
            val who = rest.filter { matchStaff(st, it) != null }; val on = rest.filter { matchShift(st, it) != null }.distinctBy { matchShift(st, it) }
            val ns = (rest - who.toSet() - on.toSet()).mapNotNull { v -> v.filter { it.isDigit() }.takeIf { it.length in 1..3 } }
            val k = on.singleOrNull() ?: return null
            return when {
                rest.size != who.size + ns.size + rest.count { it == k } || ns.size !in 1..2 -> null
                who.size == 1 -> listOf("回数", who[0], k) + if (ns.size == 2) ns else if (AiMeaning.exactly(heard!!, matchStaff(st, who[0])!!)) listOf(ns[0], ns[0]) else listOf("", ns[0])
                who.isEmpty() && ns.size == 2 -> ns.sortedByDescending { it.toInt() }.let { (a, b) -> listOf("期間", a, k, b) }
                else -> null
            }
        }
        /** 種類の分からない行。希望の形の行（先頭が職員の名前）は種類を聞かず、希望の入口へ案内する。 */
        fun unknown(c0: List<String>) {
            if (checking && matchStaff(st, c0[0]) != null) wishLike = true
            else if (checking && c0.all { it == "?" || it.isBlank() }) {}   // 何も読めていない行は聞かない
            else if (checking && kindOf(c0)?.let { row -> groundRule(st, row, heard).let { c -> line = c.joinToString("|"); rows[rows.size - 1] = c; written = row; if (c[0] == "回数") staffRange(c) else period(c) } } != null) {}
            // 種類の読めない行も、文が並び・続け方を言っていれば並びの行（文に合わない行は捨てる＝言った並びは [finish] が聞く）
            else if (checking && (heard!!.orders.orders.isNotEmpty() || heard.orders.runs.isNotEmpty())) c0.flatMap { splitShifts(st, it) }.mapNotNull { matchShift(st, it) }.let { ks -> if (ks.isNotEmpty()) AiSequence.align(heard, "禁止", ks)?.forEach { ordered(it, asIs = false) } }
            else back(Rejected(line, "ルールの種類が分かりません", c0, Ask(0, "どの種類のルールですか？", AskType.CHOICE, listOf(
                Option("並びの禁止", "禁止"), Option("続けたい並び（できるだけ守る）", "守る"), Option("シフトの間隔", "間隔"), Option("期間の最低回数", "期間"), Option("個人の回数", "回数"), Option("指定シフト以外の日", "以外"), Option("全員がそろう日", "全員")))),
                c0.drop(1).map { matchShift(st, it) }.filter { it != null })
        }

        /** 連勤の問い・行き先の案内を足して、結果にする。 */
        fun finish(): Parsed<RuleDraft> {
            if (checking) {
                // 文で言った並び・続け方のうち、AI の行に出てこなかったもの
                bad += AiSequence.left(st, heard!!, owners, { ks -> ks.map { st.shifts[it].kigou }.let { sym -> carded(ks) || ok.any { it is RuleDraft.Forbidden && it.kigou == sym || it is RuleDraft.Wanted && it.kigou == sym } } }) { it in sameRun }
                // 出勤のシフトを 1 つだけ言った連勤（「夜勤は2連勤まで」）は、同じシフトの並びとして続けてよい日数を聞く
                for (k in AiMeaning.sameShiftRuns(st, heard)) if (heard.orders.runs.none { it.k == k } && sameRun.add(k)) st.shifts[k].kigou.let { sym -> AiSequence.forbidden(st, heard, listOf(k, k), "禁止|$sym|$sym", written = false)?.let { bad += it } }
                // 連勤の上限は「休みを数える期間の制約」に直して入れる。同じ決まりがもう読めていれば聞かない
                if (rest != null) AiMeaning.consecutive(st, heard, rest.kigou) { n ->
                    ok.any { it is RuleDraft.Period && it.kigou == rest.kigou && (n == null || (it.min == 1 && it.days == n + 1)) }
                }?.let { bad += it }
                // 間隔の決まりは、AI の行によらず文から聞く
                gaps.spaces.forEach { if (AiMeaning.removes(heard, listOf(it.k))) removal = true else spaced(it) }; gaps.wides.forEach { bad += AiMeaning.wide(st, it) }
                AiMeaning.missed(st, heard, rows, onePerson)?.let { bad += it }
                if (everyone || AiMeaning.everyoneToo(st, heard, rows)) bad += AiMeaning.EVERYONE_COUNT
                if (onePerson) bad += AiMeaning.ONE_PERSON
                if (removal || rows.isEmpty() && (heard.orders.orders.map { it.shifts.distinct() } + heard.orders.runs.map { listOf(it.k) }).any { AiMeaning.removes(heard, it) }) bad += AiMeaning.REMOVAL
                bad += AiMeaning.hints(heard, rules = true, read = ok.isNotEmpty(), wrongEntrance = wishLike, asked = bad, groupRow = groupRow, askedMonthLong = askedMonthLong, spaced = gaps.any || gaps.spaces.isNotEmpty() || gaps.wides.isNotEmpty())
            }
            // 札が行そのものの問いは、札が同じなら 1 つに。欄だけを聞く問い（「どの職員ですか？」）は、行が違えば別の問い
            return Parsed(ok.distinctBy { describe(st, it) }, bad.distinctBy { r -> r.ask?.takeIf { it.options.isNotEmpty() }?.let { a -> Triple(a.question, a.options.map { it.value }, r.cells.takeIf { a.options.none { '|' in it.value } }) } ?: (r.line to r.reason) }.map { excludedLast(guide(it, heard, st), heard, st) })
        }
    }

    /** 「日を探す」の条件（3.727.145）: [staff] を [days] の中で [exclude] 以外にできる日を探す。 */
    data class DayQuery(val label: String, val staff: List<Int>, val days: IntRange, val exclude: Set<Int>)

    /** 箇条書きの番号に使う 1 字（①・⑴・⒈・❶・㈠ など）。「⑤日」「②回」は数。 */
    private val BULLET = Regex("[①-⒛⓪⓫-⓿❶-➓㈠-㈩㉑-㉟㊀-㊉㊱-㊿](?!日(?![曜勤直帰])|回(?!数))")
    /** 数字の番号（「1、」「1.」「1)」「(1)」、空白だけの「1 」。文の頭か、空白・句読点の後ろ）。 */
    private val NUMBERING = listOf(Regex("(?:^|(?<=[\\s　。]))[0-9０-９]{1,2}[、,，]"), Regex("(?:^|(?<=[\\s　。、,，]))[0-9０-９]{1,2}[.．]"), Regex("(?:^|(?<=[\\s　。、,，]))[(（]?[0-9０-９]{1,2}[)）]"), Regex("(?:^|(?<=[\\s　。]))[0-9０-９]{1,2}[ \\t　]+"))
    /** 箇条書きの 1 項目が日付だけ（「12/9」「9日（水）、」）。 */
    private val ONLY_DATE = Regex("[\\s　]*(?:[0-9０-９]{1,2}[/／月][\\s　]*)?[0-9０-９]{1,2}日?[\\s　]*(?:[(（][月火水木金土日](?:曜日?)?[)）])?[\\s　]*[、,，]?[\\s　]*")

    /**
     * 箇条書きの番号（「① 9日休み ② 10日夜勤」「1. … 2. …」）を文の区切りへ（日付だけを並べた項目は「、」でつなぐ）。NFKC と空白を捨てる前に通す＝「① 9日」を「19日」と読まない。
     * 名前に使っている字と、1 から順に並ばない数字（「9、10日は夜勤」）は番号とみなさない。
     */
    internal fun numbered(st: MagiState, text: String, wish: Boolean): String {
        val used = st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) } + st.staff.map { it.name }
        fun digit(c: Char) = c in '0'..'9' || c in '０'..'９'
        val marks = (BULLET.findAll(text).filter { m -> used.none { m.value in it } }.map { it.range }.toList() + NUMBERING.flatMap { style ->
            val all = style.findAll(text).toList()
            var n = 0
            val run = all.filter { m -> (m.value.map { if (it in '０'..'９') '0' + (it - '０') else it }.filter(::digit).joinToString("").toInt() == n + 1).also { if (it) n++ } }.map { it.range }
            val said = run.mapIndexed { i, r -> text.substring(r.last + 1, run.getOrNull(i + 1)?.first ?: text.length).trim() }
            // 「1、2日は休み」は日付の並び。「1.9 休み」のように番号とも日付とも読める形も、番号とみなさない
            run.takeIf { it.size > 1 && said.all { s -> s.isNotEmpty() && (!digit(s[0]) || Regex("^[0-9０-９]{1,2}[日月/／]").containsMatchIn(s)) } && ((style !== NUMBERING[0] && style !== NUMBERING[3]) || said.any { s -> !digit(s[0]) }) &&
                // 空白だけの番号（「1 夜勤の次の日は休み 2 5日の中に…」）は、ルールの文の頭からで、後ろの日付とつながる項目があるときだけ（希望の「1 休み 2 夜勤」は日付）
                (style !== NUMBERING[3] || (!wish && text.substring(0, it[0].first).isBlank() && said.any { s -> digit(s[0]) } && said.none { s -> Regex("^(?:日(?![曜勤直帰])|[人回名週])").containsMatchIn(s) })) }.orEmpty()
        }).sortedBy { it.first }
        // 番号のほかに数字が無い文は、番号が日付かもしれない（「夜勤 ①山本 ②佐藤」）
        if (marks.isEmpty() || text.indices.none { i -> digit(text[i]) && marks.none { i in it } }) return text
        val said = marks.mapIndexed { i, r -> text.substring(r.last + 1, marks.getOrNull(i + 1)?.first ?: text.length) }
        val sb = StringBuilder(text.substring(0, marks[0].first))
        said.forEachIndexed { i, s ->
            val before = sb.trimEnd().lastOrNull()
            sb.append(if (before == null || before in "。、,，" || sb.last() == '\n') "" else if (i > 0 && ONLY_DATE.matches(said[i - 1])) "、" else if (ONLY_DATE.matches(s)) " " else "。").append(s)
        }
        return sb.toString()
    }

    /**
     * 日の言い方を AI に渡す前に日付へ（3.727.153、音声の検証で AI が日付にできなかった言い方）: 言い直し（「12日、いや13日」「6日じゃなくて7日」→ 後の日）、
     * 呼び名（クリスマスイブ・クリスマス・大晦日・元日・月末・月初め）、「第N週のX曜日」→ その日、[expandRanges] なら「3日から5日まで」→「3日、4日、5日」。
     * [weekdays]（希望の入口だけ）なら曜日・週の言い方もその日すべてへ。最後に [resolveWeeks]。期間に無い日は置き換えない。
     */
    fun resolveDays(st: MagiState, text: String, expandRanges: Boolean = false, weekdays: Boolean = expandRanges): String =
        unmarked(resolveDaysMarked(st, text, expandRanges, weekdays))

    private const val DOW = "[月火水木金土日]"
    private const val DOW_HEAD = "(?:^|(?<=[\\s　、,，。.!！?？「『（(【：:・/／はがもをにでとや]|の|毎週|から|まで|[0-9０-９]月))"
    private const val DOW_SEP = "[ 　]*(?:[、,，・/／&＆]|と|や)?[ 　]*"
    /**
     * 1 字で並べた曜日（「水・金」「月水金」「水・金曜」「月〜金」）を「水曜・金曜」に直す＝AI に渡す文・照合・期間の絞り込みが、どれも同じ曜日と読む。「7日の内に」は「7日のうちに」。
     * 2 字以上で、前後が区切り・助詞・シフトの語のときだけ。区切りの無い並びは曜日の順だけ（「月日」「土木」は違う）。「土日」と、名前の中の字はそのまま。
     */
    private fun spelled(st: MagiState, written: String): String {
        val text = Regex("の内(?=[にでのは、,，\\s　0-9０-９一二三四五六]|から|どちら|いずれ|どれ|$)").replace(written, "のうち")
        if (text.count { it in "月火水木金土日" } < 2) return text
        val names = (st.staff.map { it.name } + st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) }).map(::norm)
        val words = (st.shifts.flatMap { listOf(it.kigou, it.name) } + SHIFT_SYNONYMS).filter { it.isNotBlank() && it !in "月火水木金土日" }.distinct().sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        val tail = "(?=$|[\\s　、,，・。.!！?？）)」』】：:はがもをにでのとや]|だけ|のみ|以外|お?休|全部|すべて|両方|なら|祝|$words)"
        fun named(s: String) = norm(s).let { x -> names.any { x in it } }
        fun inOrder(ds: List<Int>, first: Int) = ds.map { (it - first + 7) % 7 }.zipWithNext().all { (a, b) -> a < b }
        var s = Regex("$DOW_HEAD($DOW)([ 　]*(?:から|[-‐–−ー－〜~～])[ 　]*)($DOW)(?:(?=曜)|(?=まで)|$tail)").replace(text) { m ->
            val (a, to, b) = m.destructured
            if (a == b || named(a + b) || (a == "日" && text.substring(0, m.range.first).endsWith("の"))) m.value else "${a}曜$to$b" + if (text.startsWith("曜", m.range.last + 1)) "" else "曜"
        }
        s = Regex("$DOW_HEAD$DOW(?:$DOW_SEP$DOW)+(?:(曜日?)(?!勤)|$tail)").replace(s) { m ->
            val body = m.value.removeSuffix(m.groupValues[1]); val at = body.indices.filter { body[it] in "月火水木金土日" }
            val ds = at.map { "月火水木金土日".indexOf(body[it]) }; val close = at.zipWithNext().any { (a, b) -> b == a + 1 }
            val same = ds.zipWithNext().all { (a, b) -> b == (a + 1) % 7 }
            if (ds.toSet().size < ds.size || body == "土日" || (ds == listOf(0, 6) && body.none { it in "、,，とや" }) || named(body) || (body[0] == '日' && s.substring(0, m.range.first).endsWith("の")) ||
                (close && !inOrder(ds, 0) && !inOrder(ds, 6) && !same)) m.value
            else at.withIndex().joinToString("") { (n, p) -> body[p] + (if (n < at.size - 1) "曜" + body.substring(p + 1, at[n + 1]).ifEmpty { "・" } else m.groupValues[1].ifEmpty { "曜" }) }
        }
        // 「月曜と水は休み」の水
        return Regex("(?<=曜[、,，・/／とや]|曜日[、,，・/／とや])($DOW)$tail").replace(s) { it.value + "曜" }
    }

    /** 文の途中で行を変えた所（「9日と（改行）11日は休み」「9日は休みで、（改行）11日は夜勤」）を 1 行につなぐ。次の行が箇条書きの記号・番号で始まる所と、下に 2 行以上続く見出し（「休みは」「9日は」）はつながない。 */
    internal fun joinLines(st: MagiState, written: String): String {
        val text = spelled(st, written)
        if ('\n' !in text) return text
        val shifts = (st.shifts.flatMap { listOf(it.kigou, it.name) } + SHIFT_SYNONYMS).map(::fold).filter { it.isNotEmpty() }
        val names = (st.staff.map { it.name } + st.shifts.map { it.name } + st.groups.map { it.name }).map(::fold).filter { it.length >= 2 }
        // 日で終わる行の次に、日だけの行（「休み希望（改行）9日（改行）11日」）か、まだシフトを言っていないときの日で始まる行（「山本さんは9日（改行）11日は休み」）が来れば、並べた日
        fun dates(a: String, b: String): Boolean {
            val last = DATE_END.find(a)?.value ?: return false; val next = DATE_HEAD.find(b)?.value ?: return false
            return "/／月".all { (it in last.substringBefore('日')) == (it in next.substringBefore('日')) } && (DATE_LINE.matches(b) || fold(a).let { l -> shifts.none { it in l } })
        }
        // 前の行が無ければ始まらない行（「から11日まで休み」「の水曜は夜勤」「→日勤」）と、日で終わる行の次の、その日の曜日（「9日（改行）水曜日は休み」）
        fun attached(a: String, b: String): Boolean {
            if (b.isNotEmpty() && b[0] in ARROWS) return a.trimStart()[0] !in ARROWS && ONE_DAY.containsMatchIn(a) && fold(a).let { l -> shifts.any { it in l } } && (ONE_DAY.containsMatchIn(b) || fold(b).let { l -> shifts.any { it in l } })
            if (CONTINUED.containsMatchIn(b)) return a.last() !in "。!！?？" && (b[0] !in "〜～~" || DATE_END.containsMatchIn(a)) && fold(b).let { n -> names.none { n.startsWith(it) } }
            val d = LAST_DAY.find(a)?.groupValues?.drop(1)?.first { it.isNotEmpty() }?.toInt() ?: return false; val w = WEEKDAY_HEAD.find(b) ?: return false
            if (w.value.length == b.length) return true
            val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return false
            return (0 until st.dayCount).map { start.plusDays(it.toLong()) }.any { it.dayOfMonth == d && "月火水木金土日"[it.dayOfWeek.value - 1] == w.groupValues[1][0] } && fold(a.substring(a.indexOfLast { it in "、。，,!！?？" } + 1)).let { l -> shifts.none { it in l } }
        }
        // 名前で終わり、日を言っていない行の次に、日だけを並べて別の人とその日が続けば（「夜勤希望は、直美（改行）6日と8日、山本 9日」）、前の日は行の終わりの人のもの
        fun theirs(a: String, b: String): Boolean {
            val rest = DATES_THEN.matchEntire(b)?.groupValues?.get(1) ?: return false
            fun person(two: String) = two.length == 2 && st.staff.any { two in fold(it.name) }
            return !ONE_DAY.containsMatchIn(a) && person(fold(a.replace(HONORED, "")).takeLast(2)) && person(fold(rest).take(2)) && ONE_DAY.containsMatchIn(rest.substringBefore('、'))
        }
        fun goesOn(a: String, b: String, below: Int): Boolean {
            if (dates(a, b) || attached(a, b) || theirs(a, b)) return true
            // 「9日から11日まで（改行）休み」。「夜勤は20日まで（改行）休みは…」は言い切り
            if (a.endsWith("まで")) return fold(b).let { n -> shifts.any { n.startsWith(it) && !SHIFT_TOPIC.containsMatchIn(n.substring(it.length)) } }
            if (!WRAP_HEAD.containsMatchIn(b) || WRAPS.none { (tail, head) -> tail.containsMatchIn(a) && head.containsMatchIn(b) }) return false
            val line = fold(a)
            if (names.any { line.endsWith(it) }) return false
            return below < 2 || line.last() !in "はがの" || listOf(line.any { it.isDigit() } || WEEKDAY.containsMatchIn(line), st.staff.any { p -> fold(p.name).let { n -> n.length >= 2 && line.contains(n.take(2)) } }, shifts.any { it in line }).count { it } >= 2
        }
        var now = text.split('\n')
        while (true) {
            val out = ArrayDeque<String>()
            for (i in now.indices.reversed()) {
                val a = now[i].trimEnd(); val b = out.firstOrNull()?.trimStart()
                if (b != null && a.isNotEmpty() && goesOn(a, b, out.takeWhile { it.isNotBlank() }.size)) out[0] = when {
                    dates(a, b) -> a.trimEnd('、', ',', '，') + "、" + b.trimStart(*DATE_BULLETS)
                    attached(a, b) || theirs(a, b) -> a + b
                    (a.endsWith('で') && !a.endsWith("ので")) || THOUGH.containsMatchIn(a) || (a.endsWith('に') && b[0].isDigit()) -> "$a、$b"
                    else -> a + b
                } else out.addFirst(now[i])
            }
            if (out.size == now.size) return out.joinToString("\n")
            now = out
        }
    }
    /** 文が続く行の終わりと、次の行の頭の組。言い切りの「とのこと」「20日まで」と、あいさつの「こんにちは」は違う。 */
    private val WRAPS = listOf(
        Regex("(?:[、，がをにの]|(?<!ま)で|(?<!こ)と|(?<!こんにち|こんばん)は|(?<=日|さん)か)$") to Regex("^."),
        Regex("第[0-9０-９一二三四五]?$") to Regex("^(?:[0-9０-９一二三四五]|[月火水木金土日]曜)"),
        Regex("[^0-9０-９ 　][ 　]*[0-9０-９]{1,2}月$") to Regex("^[0-9０-９]{1,2}日"),
        Regex("(?:[0-9０-９日曜)）])(?:から|[〜～~])$") to Regex("^(?:[0-9０-９]|[月火水木金土日]曜)"),
        Regex("(?:から|より)も?$") to Regex("^(?:お|ご)?(?:電話|連絡|相談|メール|LINE|ＬＩＮＥ|伝言|話|申請|要望|依頼)"),
        Regex("(?:さん|様|さま|君|くん|ちゃん|氏)も$") to Regex("^(?:[0-9０-９]|[^0-9０-９。、,]{1,10}も)"))
    /** つなげる次の行の頭（記号・番号・見出しでない）。 */
    private val WRAP_HEAD = Regex("^(?![0-9０-９]{1,2}[.．)）])[\\p{L}0-9０-９「『]")
    private val CONTINUED = Regex("^(?:から(?!だ(?!け))|まで|より|以降|以外|以前|だけ|のみ|または|もしくは|あるいは|では?なく|じゃなく|[のはがをにもとやかへで](?=お?[^ぁ-ん \\t　])|[〜～~](?=[0-9０-９]))")
    private const val ARROWS = "→⇒➡"
    private val ONE_DAY = Regex("[0-9０-９]日|[0-9０-９][/／][0-9０-９]")
    private val LAST_DAY = Regex("(?:(?<![0-9０-９/／])[0-9０-９]{1,2}[/／]([0-9０-９]{1,2})|(?<![0-9０-９])([0-9０-９]{1,2})日)$")
    private val WEEKDAY_HEAD = Regex("^の?[(（]?([月火水木金土日])(?:曜日?|(?=[)）]))[)）]?")
    private val DATE_BULLETS = "・･●○■□◆◇▪*＊- 　".toCharArray()
    private const val ONE_DATE = "(?:(?<![0-9０-９/／])[0-9０-９]{1,2}[/／][0-9０-９]{1,2}|(?:[0-9０-９]{1,2}月)?(?<![0-9０-９])[0-9０-９]{1,2}日)[ \\t　]*(?:[(（][月火水木金土日](?:曜日?)?[)）]|[月火水木金土日]曜日?)?[ \\t　]*"
    private val DATE_LINE = Regex("[ \\t　]*[・･●○■□◆◇▪*＊-]?[ \\t　]*$ONE_DATE(?:[、,，・と]$ONE_DATE)*[、,，]?")
    private val DATE_END = Regex("$ONE_DATE[、,，]?$")
    private val DATE_HEAD = Regex("^[・･●○■□◆◇▪*＊-]?[ \\t　]*$ONE_DATE")
    private val DATES_THEN = Regex("$ONE_DATE(?:[、,，・と]$ONE_DATE)*[、,，][ 　]*(.+)")
    private val HONORED = Regex("(?:さん|様|さま|君|くん|ちゃん|氏)[:：]?$")
    private val SHIFT_TOPIC = Regex("^(?:の?希望|の日)?[はが:]")
    private val THOUGH = Regex("(?:です|ます|せん|した|だった|んだ)が$")
    private val WEEKDAY = Regex("[月火水木金土日]曜")

    /** [resolveDays] の、日の並びに開いた所へ印（[OPENED_W] ほか）を付けたままの形。印は [AiSentence] が、利用者の打った日付と開いた並びを見分けるのに使う。 */
    internal fun resolveDaysMarked(st: MagiState, text: String, expandRanges: Boolean = false, weekdays: Boolean = expandRanges, today: java.time.LocalDate? = null): String {
        // この中の式の「\\s」は、行をまたがない空白（端末の正規表現の \\s は全角空白も含む＝JVM と同じ結果にもなる）
        fun Regex(pattern: String) = kotlin.text.Regex(pattern.replace("\\s", "[ \\t　]"))
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return unmarked(text)
        val days = (0 until st.dayCount).map { start.plusDays(it.toLong()) }
        val oneMonth = days.all { it.monthValue == start.monthValue }
        fun label(j: Int) = if (oneMonth) "${days[j].dayOfMonth}日" else DayText.short(st.startDate, j).substringBefore('(')
        fun at(month: Int?, day: Int) = days.indexOfFirst { it.dayOfMonth == day && (month == null || it.monthValue == month) }.takeIf { it >= 0 }
        /** 開いた日の並び（2 日以上なら [mark] の印で囲む）。 */
        fun listed(js: List<Int>, mark: Char) = js.joinToString("、") { label(it) }.let { if (js.size < 2) it else mark + it + OPENED_END }
        val kan = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6)
        var s = numbered(st, joinLines(st, unmarked(text)), weekdays).map { if (it in '０'..'９') '0' + (it - '０') else it }.joinToString("").replace("迄", "まで").replace(Regex("(?<=\\d)[ \\t　]+(?=\\d)"), "、").let { if (weekdays) it.replace(Regex("(?<=\\d)／(?=\\d)"), "/") else it }
        // 「十二日の金曜日」「二十日（土）」: 漢数字の日に添えた曜日も、算用数字の日に添えたのと同じに読む（毎週の金曜に開かない）
        if (weekdays) s = Regex("(?<![一二三四五六七八九十第])([一二三四五六七八九十]{1,3})日(?=\\s*の?\\s*[(（]?\\s*(?:[月火水木金土日](?:曜|\\s*[)）])|土日))").replace(s) { m -> numeral(m.groupValues[1])?.let { "${it}日" } ?: m.value }
        if (weekdays) s = Regex("(?<![一二三四五六七八九十])([一二三四五六七八九十]{1,3})日(\\s*(?:から|[〜~])\\s*)([一二三四五六七八九十]{1,3})日(?!間)").replace(s) { m ->
            val a = numeral(m.groupValues[1]); val b = numeral(m.groupValues[3])
            if (a == null || b == null) m.value else "${a}日${m.groupValues[2]}${b}日"
        }
        val shiftWords = (st.shifts.flatMap { listOf(it.kigou, it.name) } + SHIFT_SYNONYMS).filter { it.isNotEmpty() }
        // 「9日より11日まで」「9日より3日間」「9日より休み」の「より」は「から」（「9日より10日がいい」は比べる話＝そのまま）
        if (weekdays) s = Regex("(\\d日)\\s*より\\s*(?=(?:\\d{1,2}[月/])?\\d{1,2}日(?:\\s*まで|間)|[おご]?(?:${shiftWords.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)}))").replace(s) { it.groupValues[1] + "から" }
        // 「9日(水)より12日(土)まで」「12/9より12/12まで」も同じ
        if (weekdays) s = Regex("(\\d{1,2}日?(?:\\s*[(（]\\s*[月火水木金土日]\\s*[)）])?)\\s*より\\s*(?=(?:\\d{1,2}[月/])?\\d{1,2}日?(?:\\s*[(（]\\s*[月火水木金土日]\\s*[)）])?\\s*まで(?!に))").replace(s) { it.groupValues[1] + "から" }
        // 名前の中の語（シフト「平日日勤」の平日、「週末遅番」の週末）は日付に開かない＝名前を 1 字の伏せ字に替えて読み、最後に戻す
        val guarded = (st.shifts.flatMap { listOf(it.kigou, it.name) } + st.groups.flatMap { listOf(it.kigou, it.name) } + st.staff.flatMap { listOf(it.name) + it.name.trim().split(Regex("[\\s　]+")) })
            .filter { it.length >= 2 && DAY_WORD.containsMatchIn(it) }.distinct().sortedByDescending { it.length }.take(0x1000)
        fun unguard(x: String) = guarded.foldIndexed(x) { n, acc, w -> acc.replace(('\uE000' + n).toString(), w) }
        guarded.forEachIndexed { n, w ->
            // 名前が日の言い方そのもの（記号「土日」）なら、日付のすぐ後ろ（「24日は土日」）だけを名前と読む。ほかは日の話（「土日は休み」）
            s = if (!WHOLE_DAY_WORD.matches(w)) s.replace(w, ('\uE000' + n).toString())
            else Regex("((?:\\d{1,2}日|\\d{1,2}/\\d{1,2})\\s*(?:は|に|が|も|を)?\\s*[、,]?\\s*)" + Regex.escape(w)).replace(s) { m -> m.groupValues[1] + ('\uE000' + n) }
        }
        s = s.replace(Regex("(\\d{1,2})日?\\s*[、,]?\\s*(?:いや|いえ|じゃなくて|ではなくて?|でなくて)\\s*(\\d{1,2})日"), "$2日")
        // 希望を言ってから日を言い直した形（「9日休み、いや10日」「9日は休み。訂正、10日です」）も後の日へ
        if (weekdays) s = Regex("(\\d{1,2})日([^。、,\\d]{0,12})[、,。]\\s*(?:いや|いえ|やっぱり|やはり|訂正|間違(?:えました|えた|い)(?:です)?)[、,]?\\s*((?:\\d{1,2}日?(?:と|、|・|や))*\\d{1,2}日)(?:\\2)?(?:です|でした|にして(?:ください)?|でお願いします|に変更)?(?=\\s*(?:$|[。、,]))")
            // 後の日を先にも言っていれば、日ではなくその日のシフトの言い直し（「24日休みで25日は夜勤、間違えました24日は夜勤です」）＝書き換えない
            .replace(s) { m ->
                val said = Regex("\\d{1,2}").findAll(m.groupValues[3]).any { d -> Regex("(?<!\\d)${d.value}日").containsMatchIn(s.substring(0, m.range.first)) }
                if (said) m.value else m.groupValues[3] + m.groupValues[2]
            }
        // 「9日休み。ごめんなさい、10日でした」: 謝ってから言い直した日（「すみません、10日も」は足す話）
        if (weekdays) s = Regex("(\\d{1,2})日([^。、,\\d]{0,12})[、,。]\\s*(?:ごめん(?:なさい|ね)?|すみません|すいません|申し訳[^。、,\\d]{0,10}|失礼(?:(?:いた)?しました)?)[、,。]?\\s*(\\d{1,2}日)(?:\\2)?(?:です|でした|の(?:間違い|まちがい|誤り)(?:です|でした)?|に(?:して(?:ください|下さい)|変更(?:してください|お願いします|で)?|訂正(?:します)?))(?=\\s*(?:$|[。、,]))").replace(s) { m ->
            if (Regex("(?<!\\d)${m.groupValues[3]}").containsMatchIn(s.substring(0, m.range.first))) m.value else m.groupValues[3] + m.groupValues[2]
        }
        // 「27日と言いましたが30日の間違いでした」「28日休み→17日休みに変更」も後の日へ
        if (weekdays) {
            val d = "(?:\\d{1,2}/\\d{1,2}|(?:\\d{1,2}月)?\\d{1,2}日)(?:[ \\t　]*[(（][月火水木金土日][)）]|[月火水木金土日]曜日?)?"
            val was = "(?<![\\d/月])$d([^。、,\\n\\d→⇒➡]{0,12}?)"
            s = Regex("${was}と(?:言|お?伝え|申|書|お願い|連絡)[^。、,\\n\\d]{0,12}?(?:が|けど|けれども?)[、,]?[ \\t　]*(?:(?:正しくは|本当は|実は)?($d)(?:の(?:間違い|まちがい|誤り)(?:でした|です)?|(?:に|へ)変更(?:でお願いします|をお願いします|お願いします|してください|して下さい|します|です)?)|間違い(?:でした|で)[、。]?[ \\t　]*($d)(?:です|でした)?)")
                .replace(s) { m -> m.groupValues[2] + m.groupValues[3] + m.groupValues[1] + "です" }
            s = Regex("$was[ \\t　]*[→⇒➡][ \\t　]*($d)(?:の?\\1)?(?:に|へ)変更").replace(s) { m -> m.groupValues[2] + m.groupValues[1] }
        }
        // 開かずに残す言い方（月をまたぐ期間の「最終金曜」）は 1 字の伏せ字に替えておき、最後に戻す
        val held = ArrayList<String>()
        fun hold(v: String) = ('\uF000' + held.size).toString().also { held += v }
        val dow = mapOf('月' to 1, '火' to 2, '水' to 3, '木' to 4, '金' to 5, '土' to 6, '日' to 7)
        val one = "[月火水木金土日]曜(?:日(?!勤))?"
        // 「1月の水曜」「1月の希望です。9日休み」: どの月の日かを、日・曜日を開く前に決める（別の月の日を今の月に開かない）。「来月」は、データが今月か来月の表なら月の名前にしておく（ほかの月の表では、どの月の話かを聞く）
        if (weekdays && today != null) {
            fun on(n: Long) = today.withDayOfMonth(1).plusMonths(n).let { t -> days.any { it.year == t.year && it.month == t.month } }
            if (on(0) || on(1)) {
                // 来月の表で言った「28日から来月3日まで」は、今月 28 日からか表の 28 日からかが決まらない＝入れてよいかを聞く
                if (!on(0)) s = Regex("(?<![\\d月/])\\d{1,2}日?\\s*(?:から|[〜~-])\\s*来月").replace(s) { "${AiMonths.doubt(today.monthValue)}${it.value}" }
                s = Regex("再来月|(?<!再)(?<!から)(?<![〜~-])来月(?!曜)|先月" + (if (!oneMonth && on(0)) "|今月" else "")).replace(s) { m -> "${today.withDayOfMonth(1).plusMonths(when (m.value) { "今月" -> 0L; "来月" -> 1L; "先月" -> -1L; else -> 2L }).monthValue}月" }
            }
        }
        // 「15日を過ぎたら水曜は」「10日過ぎの水曜」「20日より前の土日」: 境の日の次の日から（前の日まで）の曜日。「15日の後の水曜」は 1 日だけの話にも読める＝開かずに日を聞く（[AiSentence.limited]）
        if (weekdays) s = Regex("(?<![\\d月/])(?:(\\d{1,2})(?:月\\s*|/))?(?<!\\d)(\\d{1,2})日\\s*(?:[をが]?\\s*(?:(?:過ぎ|すぎ)(?:たら|てから|て|以降)?|(になっ)(?:たら|てから|て))|より(?:も)?\\s*(?:後|あと|(前)))\\s*(?:の|は|に|、|,|\\s)*(?=(?:毎週\\s*の?\\s*|毎)?(?:$one|土日|平日|週末))").replace(s) { m ->
            val j = at(m.groupValues[1].toIntOrNull(), m.groupValues[2].toInt()); val before = m.groupValues[4].isNotEmpty()
            val to = j?.let { if (before) it - 1 else if (m.groupValues[3].isNotEmpty()) it else it + 1 }
            if (to == null || to !in days.indices) m.value else label(to) + (if (before) "まで" else "以降") + "の"
        }
        if (weekdays) s = AiMonths(days, ::label, ::hold, st.shifts.flatMap { listOf(it.kigou, it.name) }.filter { it.isNotBlank() } + SHIFT_SYNONYMS,
            st.staff.flatMap { x -> x.name.trim().split(Regex("[\\s　]+")).let { ps -> (ps + x.name.trim()).flatMap { n -> (2..n.length).flatMap { listOf(n.take(it), n.takeLast(it)) } } } } + st.groups.flatMap { listOf(it.name, it.kigou) }.filter { it.length >= 2 }).mark(s)
        // 続けて並べた曜日（「最終金曜と土曜」の土曜）: どの週かが決まらない＝毎週には開かない
        val more = "((?:\\s*(?:と|、|・|や)\\s*$one)*)"
        val named = listOf("クリスマスイブ" to (12 to 24), "クリスマス・イブ" to (12 to 24), "クリスマス" to (12 to 25), "大晦日" to (12 to 31), "大みそか" to (12 to 31),
            "おおみそか" to (12 to 31), "元日" to (1 to 1), "元旦" to (1 to 1))
        for ((w, md) in named) at(md.first, md.second)?.let { j -> s = s.replace(w, label(j)) }
        val lastOfMonth = days.indices.last { days[it].monthValue == start.monthValue }
        // 「最終金曜」「月末の金曜」「最初の月曜」＝その月の最後・最初のその曜日（月をまたぐ期間では決めずに日を聞く）
        if (weekdays) s = Regex("(最終|最後|月末|最初|月初め|月はじめ|月初)の?\\s*([月火水木金土日])曜(?:日(?!勤))?$more").replace(s) { m ->
            val on = days.indices.filter { days[it].dayOfWeek.value == dow[m.groupValues[2][0]] }
            val j = if (m.groupValues[1] in setOf("最終", "最後", "月末")) on.lastOrNull() else on.firstOrNull()
            if (j == null || !oneMonth) hold(m.value) else label(j) + m.groupValues[3].replace('曜', KEPT_DOW)
        }
        // 「最後の土日」「最初の週末」「月末の土日」＝その月の最後・最初の土日（土曜と日曜が続く 1 組に決まるときだけ。決まらなければ開かずに日を聞く）、「最後の平日」＝その 1 日。
        //   毎週の土日には開かない（「土日は最後まで休み」「最後に、土日は休み」はこの形ではない＝下で全部の土日に開く）
        if (weekdays) s = Regex("(最終|最後|月末|最初|月初め|月はじめ|月初)の?\\s*(土日|週末|平日)").replace(s) { m ->
            val last = m.groupValues[1] in setOf("最終", "最後", "月末")
            val inMonth = days.indices.filter { days[it].monthValue == start.monthValue }
            fun edge(dows: IntRange) = inMonth.filter { days[it].dayOfWeek.value in dows }.let { if (last) it.lastOrNull() else it.firstOrNull() }
            val js = if (m.groupValues[2] == "平日") listOfNotNull(edge(1..5))
                else edge(6..6)?.let { sat -> edge(7..7)?.takeIf { it == sat + 1 }?.let { listOf(sat, it) } }.orEmpty()
            if (js.isEmpty() || !oneMonth) hold(m.value) else listed(js, OPENED_W)
        }
        // 「月末の3日間」「月初めの3日間」＝月の終わり・始まりの N 日（「月末」を先に 1 日へ直すと残りの日が落ちる）
        if (expandRanges) s = Regex("(月末|月初め|月はじめ|月初)の?\\s*(\\d{1,2})日間").replace(s) { m ->
            val n = m.groupValues[2].toInt()
            val inMonth = days.indices.filter { days[it].monthValue == start.monthValue }
            (if (m.groupValues[1] == "月末") inMonth.takeLast(n) else inMonth.take(n)).takeIf { n in 1..inMonth.size }?.let { listed(it, OPENED_W) } ?: m.value
        }
        s = s.replace(Regex(if (weekdays) "月末(?!(?:に|で|は)?、?\\s*\\d{1,2}日)" else "月末"), label(lastOfMonth)).replace(Regex("月初め|月はじめ|月初"), label(0))
        // 「日」の無い数の並び・範囲のすぐ後ろの曜日（「12、13の土日」「9・23の水曜」「9〜20の土日」「9の水曜」）は、その日付の説明か、その範囲の中の曜日＝毎週には開かない。
        //   並べた数がその曜日の日付でなければ、第何週か（「2・4土曜」）か、決まらない（日を聞く）
        if (weekdays) s = Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ月週第/.．])((?:\\d{1,2}/)?\\d{1,2}日?(?:\\s*(?:と|、|,|・|や|[-‐–−ー－〜~～]|から)\\s*(?:\\d{1,2}/)?\\d{1,2}日?)*)(?<!日)(\\s*の?\\s*)((?:毎週)?(?:$one(?:\\s*(?:と|、|・|や)\\s*$one)*|土日|週末|平日))").replace(s) { m ->
            val (list, gap, word) = m.destructured
            val ds = Regex("(?:(\\d{1,2})/)?(\\d{1,2})日?").findAll(list).map { at(it.groupValues[1].toIntOrNull(), it.groupValues[2].toInt()) }.toList()
            val dows = Regex("([月火水木金土日])曜").findAll(word).map { dow.getValue(it.groupValues[1][0]) }.toList().ifEmpty { if (word.endsWith("平日")) listOf(1, 2, 3, 4, 5) else listOf(6, 7) }
            val ranged = Regex("[-‐–−ー－〜~～]|から").containsMatchIn(list)
            when {
                word.startsWith("毎") -> m.value
                ranged -> if (!Regex("/\\d+日?$").containsMatchIn(list) && ds.size == 2 && ds[0] != null && ds[1] != null && ds[0]!! < ds[1]!!) "${list}日$gap$word" else m.value
                ds.all { j -> j != null && days[j].dayOfWeek.value in dows } && (ds.size > 1 || (dows.size == 1 && '曜' in word)) -> list.trimEnd('日') + if (Regex("/\\d+日?$").containsMatchIn(list)) "" else "日"
                ds.size > 1 && '/' !in list && Regex("\\d+").findAll(list).all { it.value.toInt() in 1..5 } -> "第$list$gap$word"
                ds.size > 1 -> list + gap + if ('曜' in word) word.replace('曜', KEPT_DOW) else hold(word)
                else -> m.value
            }
        }
        // 「9日・水曜日」「9/水曜」: 日付と、その日の曜日を印で区切った書き方は 1 つの日付
        if (weekdays) s = Regex("(?<![\\d/月週第])((?:\\d{1,2}[/月]\\s*)?)(\\d{1,2})(日?)\\s*([・/／:：=＝])\\s*(?=([月火水木金土日])曜)").replace(s) { m ->
            val (month, d, unit, mark, w) = m.destructured
            val j = at(month.trim().dropLast(1).toIntOrNull(), d.toInt())
            if (j == null || days[j].dayOfWeek.value != dow[w[0]] || (unit.isEmpty() && (mark !in "/／" || month.isNotEmpty()))) m.value else "$month${d}日"
        }
        // 範囲の端の日付に添えた曜日（「15日（月）から19日（金）まで」「12/15(月)〜12/19(金)」「15(月)〜19(金)」）は添え書き＝外してから範囲を読む
        if (expandRanges) {
            val tag = "\\s*[(（]\\s*[月火水木金土日](?:曜日?)?\\s*[)）]"; val link = "\\s*(?:から|[-‐–−ー－〜~～])\\s*"
            s = Regex("(?<![\\d/])((?:\\d{1,2}(?:/|月\\s*))?\\d{1,2})(日?)$tag(?=$link(?:\\d|[月火水木金土日]曜))").replace(s) { m -> m.groupValues[1] + if ('/' in m.groupValues[1]) m.groupValues[2] else "日" }
            s = Regex("(\\d日?$link)((?:\\d{1,2}(?:/|月\\s*))?\\d{1,2})(日?)$tag").replace(s) { m -> m.groupValues[1] + m.groupValues[2] + if ('/' in m.groupValues[2]) m.groupValues[3] else "日" }
        }
        if (weekdays) {
            // 曜日を添えた日付から曜日まで（「17日水曜から金曜は」「17日（水）から金曜は」）は、「まで」が無くても範囲。添えた曜日を落とすと裸の「17日から金曜は」（下で範囲にしない）と見分けられない＝先に「〜」の形へ
            s = Regex("(?<![\\d/週])(\\d{1,2}日)\\s*の?\\s*(?:[(（]?\\s*$one\\s*[)）]?|[(（]\\s*[月火水木金土日]\\s*[)）])\\s*から(?=\\s*[月火水木金土日]曜)").replace(s) { m -> m.groupValues[1] + "〜" }
            // 日付に添えた曜日（「24日水曜日」「24日（水曜）」「水曜日の24日」）はその日の説明＝曜日としては開かない。続けて並べた曜日（「24日水曜と金曜」の金曜）も毎週には開かない
            s = Regex("(?<![\\d/週])(\\d{1,2}日|\\d{1,2}/\\d{1,2})\\s*の?\\s*[(（]?\\s*$one\\s*[)）]?$more").replace(s) { m ->
                // 「9日から15日の水曜は休み」は範囲で絞った曜日（下の [cut]）。「17日の水曜から」「9日から17日の水曜まで」は日付の説明
                val ranged = Regex("\\d日?\\s*(?:から|[-‐–−ー－〜~～])\\s*(?:\\d{1,2}月\\s*)?$").containsMatchIn(s.substring(0, m.range.first)) && !s.startsWith("まで", m.range.last + 1) &&
                    ('の' in m.value || Regex("(\\d{1,2})日?\\s*[(（]?\\s*([月火水木金土日])曜").find(m.value)?.let { w -> at(null, w.groupValues[1].toInt())?.let { days[it].dayOfWeek.value != dow[w.groupValues[2][0]] } } == true)
                if (ranged) m.value else m.groupValues[1] + m.groupValues[2].replace('曜', KEPT_DOW)
            }
            // 理由として言った曜日（「24日は水曜なので休み」）も開かない
            s = Regex("$one(?=\\s*(?:なので|なんで|だから|ですから|ですので|だし|のため))").replace(s) { m -> m.value.replace('曜', KEPT_DOW) }
            s = Regex("(?:第\\s*[1-6一二三四五六]\\s*)?$one\\s*の\\s*(?=(?:\\d{1,2}月\\s*)?\\d{1,2}日(?!間|目|以上|以内|連続|ごと)|\\d{1,2}/\\d{1,2})").replace(s, "")
            s = Regex("(?:第\\s*[1-6一二三四五六]\\s*)?([月火水木金土日])曜日?(?=(\\d{1,2})日(?!間|目|以上|以内|連続|ごと))").replace(s) { m -> if (at(null, m.groupValues[2].toInt())?.let { days[it].dayOfWeek.value } == dow[m.groupValues[1][0]]) "" else m.value }
            // 「2週目の水曜」は「第2週の水曜」、「2〜4週目」は「第2週から第4週」、「2・3週目」「第2・3週」は「第2週と第3週」（「2〜3週間」「2、3日」と、その週のどの日かが決まらない「3週目に休み」はそのまま）
            val nthWeek = "(?:第\\s*)?[1-6一二三四五六]\\s*"; val toWeek = "(?:から|[-‐–−ー－〜~～])"
            s = Regex("(?<![\\d/第十])(?:$nthWeek(?:週目?\\s*)?(?:$toWeek|と|、|,|・|や)\\s*)*$nthWeek(?:週目|週(?!目))(?!間|\\s*に(?![はも]|[^。、]*(?:[月火水木金土日]曜|土日|週末|平日)))").replace(s) { m ->
                if ('第' !in m.value && '目' !in m.value) m.value
                else Regex("($toWeek)?[^1-6一二三四五六から]*([1-6一二三四五六])").findAll(m.value).joinToString("") { (if (it.range.first == 0) "" else if (it.groupValues[1].isEmpty()) "と" else "から") + "第${it.groupValues[2]}週" }
            }
        }
        val narrow = if (weekdays) "$NARROWED" else ""
        // 「第3週の水曜」＝その週のその曜日（希望の入口では、下の「期間で絞った曜日」で読む）
        if (!weekdays) s = Regex("第\\s*([1-6一二三四五六])\\s*週目?の?\\s*([月火水木金土日])曜日?").replace(s) { m ->
            val n = kan[m.groupValues[1][0]] ?: m.groupValues[1].toInt()
            days.indices.firstOrNull { weekOf(start, it) == n && days[it].dayOfWeek.value == dow[m.groupValues[2][0]] }?.let(::label) ?: m.value
        }
        // 「2週間に1回」の 2 は日数でない＝先に 14 日間へ（AI が 2 日と読み、文に 2 があるので照合も通っていた）
        s = Regex("(?<!第)(\\d{1,2}|[一二三四五六])\\s*週間").replace(s) { m -> "${(kan[m.groupValues[1][0]] ?: m.groupValues[1].toInt()) * 7}日間" }
        val to = "(?:から|[-‐–−ー－〜~～])"
        fun span(a: Int?, b: Int?, keep: String) = if (a == null || b == null || b < a) keep else listed((a..b).toList(), OPENED_R)
        // 期間の終わり・始まりをまたぐ範囲（希望の入口。「30日から2日まで」「12月30日から1月3日まで」「30日から3日間」）は、期間の中の日だけを開き、
        //   外の端は月を付けた日付で残す（「30日、31日（1月2日まで）」）＝「2日」を今月の 2 日と読まない
        fun past(a: Int, until: java.time.LocalDate) = listed((a..days.lastIndex).toList(), OPENED_R) + "（${until.monthValue}月${until.dayOfMonth}日まで）"
        fun dated(year: Int, month: Int, day: Int) = runCatching { java.time.LocalDate.of(year, month, day) }.getOrNull()
        fun across(m1: Int?, d1: Int, m2: Int, d2: Int, keep: String): String {
            val a = at(m1, d1); val b = at(m2, d2); val first = days.first(); val last = days.last()
            if (!weekdays || (a == null) == (b == null)) return span(a, b, keep)
            if (a != null) return dated(if (m2 < last.monthValue) last.year + 1 else last.year, m2, d2)?.takeIf { it.isAfter(last) && !it.isAfter(last.plusDays(31)) }?.let { past(a, it) } ?: keep
            return m1?.let { dated(if (it > first.monthValue) first.year - 1 else first.year, it, d1) }?.takeIf { it.isBefore(first) && !it.isBefore(first.minusDays(31)) }
                ?.let { "（${m1}月${d1}日から）" + listed((0..b!!).toList(), OPENED_R) } ?: keep
        }
        // 両端に月を付けた範囲（「12月9日から12月11日まで」「12/9〜12/13」）
        if (expandRanges) {
            s = Regex("(\\d{1,2})月\\s*(\\d{1,2})日?\\s*$to\\s*(\\d{1,2})月\\s*(\\d{1,2})日(?:まで)?").replace(s) { m ->
                val (m1, d1, m2, d2) = m.destructured; across(m1.toInt(), d1.toInt(), m2.toInt(), d2.toInt(), m.value)
            }
            s = Regex("(?<![\\d/])(\\d{1,2})/(\\d{1,2})\\s*$to\\s*(\\d{1,2})/(\\d{1,2})日?(?:まで)?(?![\\d/])").replace(s) { m ->
                val (m1, d1, m2, d2) = m.destructured; across(m1.toInt(), d1.toInt(), m2.toInt(), d2.toInt(), m.value)
            }
            // 終わりにだけ月を付けた範囲（「30日から1月3日まで」「30日から来月3日まで」）
            s = Regex("(?<![\\d月/A-Za-zＡ-Ｚａ-ｚ])(\\d{1,2})日\\s*$to\\s*(?:(\\d{1,2})月|来月の?|翌月の?)\\s*(\\d{1,2})日(?:まで)?").replace(s) { m ->
                val (d1, m2, d2) = m.destructured; across(null, d1.toInt(), m2.toIntOrNull() ?: days.last().plusMonths(1).monthValue, d2.toInt(), m.value)
            }
        }
        // 「休みを10日から13日に移して」は、10 日の休みを 13 日へ動かす話（続く日ではない）
        if (weekdays) s = Regex("(\\d{1,2}日)から\\s*(?=\\d{1,2}日\\s*$MOVED_TO)").replace(s) { "${it.groupValues[1]}を" }
        // 「休みを12日からに変更」は、「12日に変更」と同じ（始まりの日を動かす話）
        if (weekdays) s = Regex("(\\d{1,2}日)(?:から|以降)(?=\\s*$MOVED_TO)").replace(s) { it.groupValues[1] }
        if (weekdays) s = Regex("(\\d{1,2}日[^。、,]{0,12}を\\s*\\d{1,2}日)(?:から|以降)(?=\\s*に(?:して|したい|ずらし|し(?:ます|てほしい)))").replace(s) { it.groupValues[1] }
        // 「24日から3日間」「24日から3連休」＝その日から続く N 日（下の範囲の読みより先に。「3日から5日間」を 3〜5 日と読まない）
        //   「8日から3日間隔で」は間をあける話＝続く N 日ではない。「9日から3日休み」（間の無い形）は、来月の 3 日までとも、並べた日から選ぶ日数（「9日10日11日から1日休み」）とも読めないときだけ
        if (expandRanges) s = Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ/])" + (if (weekdays) "(?:(\\d{1,2})[月/])?(\\d{1,2})(?:日|(?<=/\\d{1,2}))" else "()(\\d{1,2})日") + "\\s*から\\s*(\\d{1,2})\\s*(日間(?!隔)|日連続|連休" + (if (weekdays) "|日(?:ほど|くらい|ぐらい|程度|続けて|ずっと)|日(?=\\s*(?:[のは、,]\\s*)?(?:[^。、,\\d]{1,10}(?:ので|ため)、?\\s*)?(?:希望休|[おご]?(?:${shiftWords.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)})))" else "") + ")").replace(s) { m ->
            val a = at(m.groupValues[1].toIntOrNull(), m.groupValues[2].toInt()); val n = m.groupValues[3].toInt(); val b = at(null, n)
            val tail = when (m.groupValues[4]) { "連休" -> "は連休"; "日連続" -> "は連続"; else -> "" }
            // 終わりの日とも読める「M日」: 同じ月の後の日か、すぐ近くの来月の日
            val near = b != null && a != null && b >= a && (days[b].monthValue == days[a].monthValue || b - a < 7)
            when {
                m.groupValues[4].startsWith("日") && m.groupValues[4] != "日間" && m.groupValues[4] != "日連続" && (a == null || b == null || near || n > 10 || Regex("\\d日?\\s*(?:と|、|,|・|や|か)?\\s*$").containsMatchIn(s.substring(0, m.range.first)) || (oneMonth && (days.lastIndex - a + 1) + n <= 7)) -> m.value
                // 「9日から11日連続で休み」は 9〜11 日（11 日間とは読みにくい）
                m.groupValues[4] == "日連続" && near && n >= 8 -> m.value
                a == null || n < 1 -> m.value
                a + n - 1 in days.indices -> listed((a until a + n).toList(), OPENED_R) + tail
                weekdays && n <= 31 -> past(a, days[a].plusDays(n - 1L)) + tail
                else -> m.value
            }
        }
        // 「3-5日」のハイフンも範囲。記号の数字（「A4から5日」の 4）からは始めない。希望の入口は「12/20から24まで」「9〜11休み」の「日」の無い終わりも（「9日は9から17まで」の時刻・「月8〜10回」は除く）
        val bareEnd = if (weekdays) "|(?<!(?:日[はにの、]|[月週])\\d{0,2}\\s?日?\\s?$to\\s?\\d{1,2})(?:\\s*まで(?!に)|(?!\\d|日)(?=\\s*[はがを]?\\s*[おご]?(?:${shiftWords.filter { it[0] != '日' && it != "連休" }.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)})))" else ""
        if (expandRanges) s = Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ])(\\d{1,2})日?\\s*$to\\s*(\\d{1,2})(?:日(?!間|\\s*$MOVED_TO)(?:まで)?$bareEnd)").replace(s) { m ->
            // 「2〜3休みたい」は、2 日か 3 日か（日数かもしれない）
            if ('日' !in m.value && 'ま' !in m.value && m.groupValues[2].toInt() - m.groupValues[1].toInt() == 1 && m.groupValues[2].toInt() <= 7) return@replace m.value
            val a = at(null, m.groupValues[1].toInt()); val d2 = m.groupValues[2].toInt(); val b = at(null, d2)
            // 「30日から2日まで」は来月の 2 日まで（逆に読んだ 2〜30 日より短いときだけ。「5日から3日まで」は書き間違いかもしれない＝開かない）
            val next = days.last().plusMonths(1)
            // 「29日と30日と31日から1日休み」は、並べた日から選ぶ日数（[AiSentence] の [AiSentence.Pool]）。くり返しの中は読み方を 1 通りにする（端末の正規表現は、日の表を貼った長い並びで止まる）
            val run = if (weekdays && 'ま' !in m.value) Regex("(?:\\d{1,2}(?!\\d)日?\\s*(?:(?:と|、|,|・|や)\\s*)?)+$").find(s.substring(0, m.range.first))?.value.orEmpty() else ""
            if (b != null && b < (a ?: 0) && d2 <= Regex("\\d+").findAll(run).count()) m.value
            else if (weekdays && oneMonth && a != null && b != null && b < a && (days.lastIndex - a + 1) + d2 < a - b + 1) dated(next.year, next.monthValue, d2)?.let { past(a, it) } ?: m.value
            else span(a, b, m.value)
        }
        // 月をまたぐ表の「20日から22日まで3日間」（「12/22」のすぐ後ろの数を、1 つの数にしない）
        if (weekdays && !oneMonth) s = Regex("$OPENED_END(?=\\d)").replace(s) { "${it.value}、" }
        // 「24日休みで、その次の日も休み」＝ 25 日（同じ文の中の、直前に言った日付から数える。「7日の中に」などの日数からは数えない）
        if (weekdays) {
            // 数だけを並べてシフトに直に付けた形（「9、12、15休み」）と、人の名前のすぐ後ろの数（「佐藤 15 有休」）は日付。「2、3休みたい」（2〜3 日とも読める）と「週2、3」はそのまま
            // 「9.12.15 休み」の点も区切り（年.月.日「8.12.15」「26.12.15」は除く）
            s = Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ./月週第．])\\d{1,2}(?:[.．]\\d{1,2}){2,}(?![\\d./．日月])").replace(s) { m ->
                val ns = m.value.split('.', '．').map(String::toInt)
                if (ns.zipWithNext().any { (a, b) -> a >= b } || ns.any { at(null, it) == null } || ns[0] in listOf(start.year % 100, start.year - 2018)) m.value else ns.joinToString("、")
            }
            val bare = Regex("(?<![\\dA-Za-zＡ-Ｚａ-ｚ/月週第.．])(?:\\d{1,2}日?\\s*(?:と|、|,|・|や)\\s*)*\\d{1,2}(?=[\\s　]*(?:${shiftWords.filter { it[0] != '日' }.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)}))")
            fun numbers(m: MatchResult) = Regex("\\d+").findAll(m.value).map { it.value.toInt() }.toList()
            fun afterName(p: Int) = s.substring(0, p).trimEnd().removeSuffix("は").removeSuffix("さん").let { x -> st.staff.any { w -> (w.name.trim().split(Regex("[\\s　]+")) + w.name).any { n -> (2..n.length).any { x.endsWith(n.take(it)) } } } }
            // 「1、9休み 2、12夜勤」の 1・2 は箇条書きの番号かもしれない＝そのまま
            val heads = bare.findAll(s).map(::numbers).filter { it.size > 1 }.map { it[0] }.toList()
            if (heads.size < 2 || heads != (1..heads.size).toList()) s = bare.replace(s) { m ->
                val ns = numbers(m)
                if (ns.any { at(null, it) == null } || (if (ns.size == 1) !afterName(m.range.first) else ns.size == 2 && ns[1] == ns[0] + 1 && ns[1] <= 5)) m.value else m.value + "日"
            }
            // 「30日、31日、1日と休み」の 1日は来月（期間の外の日として知らせる）。「31日、1日休みたい」「31日、1日だけ」は日数かもしれない＝そのまま
            val then = days.last().plusDays(1)
            if (oneMonth && then.dayOfMonth == 1) s = Regex("(?<![\\d/])((?:${days.last().monthValue}[月/])?${days.lastIndex + start.dayOfMonth}日?(?:\\s*[(（][月火水木金土日][)）])?)((?:\\s*(?:と|、|,|・|や)\\s*\\d{1,2}日)+|(?<=\\d日${days.lastIndex + start.dayOfMonth}日)(?:\\d{1,2}日)+)(?!\\s*(?:だけ|勤|間|目|以|ずつ|[とや、,・]\\s*\\d|の(?:うち|中|どちら|どれ|いずれ)))").replace(s) { m ->
                val ns = Regex("\\d+").findAll(m.groupValues[2]).map { it.value.toInt() }.toList()
                val list = ns.size > 1 || m.groupValues[2].trim()[0] !in "、," || Regex("^\\s*(?:[とはもにがのをで。、]|$)").containsMatchIn(s.substring(m.range.last + 1))
                if (ns != (1..ns.size).toList() || !list) m.value else "${m.groupValues[1]}（${then.monthValue}月${ns.size}日まで）"
            }
            // 「毎週水曜と、あと9日も」は「毎週水曜と9日も」
            s = Regex("と[、,\\s　]*(?:あと|それと|それに|それから)[、,\\s　]*(?=\\d{1,2}(?:日|/\\d)|毎週|[月火水木金土日]曜|土日|週末|平日)").replace(s, "と")
        }
        // 「次の日曜」「午前日勤」の中の語は数えない
        if (expandRanges) s = Regex("((?<![\\d/])\\d{1,2}/\\d{1,2}(?![\\d/日])|\\d{1,2}日(?!の中|のうち|間|以内|ごと|連続|以上|以下|まで|目))([^。\\d]{0,20}?)(?:その)?(翌日\\s*[と、・]\\s*翌々日|次の日(?!曜)|翌々日|翌日|前の日(?!曜)|(?<!午)前日)").replace(s) { m ->
            val gap = unmarked(unguard(m.groupValues[2]))
            val j = m.groupValues[1].removeSuffix("日").split('/').map(String::toInt).let { at(if (it.size > 1) it[0] else null, it.last()) }?.plus(when (m.groupValues[3]) { "翌々日" -> 2; "前の日", "前日" -> -1; else -> 1 })
            // 次の日のすぐ前の区切り（最後の読点の後ろ）で最後に言ったシフト（名前の伏せ字は戻して照らす）。後ろで終わるものを取り、同じ終わりなら長い名前
            val cut = gap.lastIndexOfAny(charArrayOf('、', ','))
            val last = gap.substring(cut + 1)
            val of = shiftWords.flatMap { w -> Regex(Regex.escape(w)).findAll(last).map { it.range } }.maxWithOrNull(compareBy({ it.last }, { it.last - it.first }))
            // 読点の前に日付の話があるか（「10日は、」の助詞だけなら同じ区切り）
            val before = gap.substring(0, cut + 1).filterNot { it == '、' || it == ',' || it.isWhitespace() }.takeUnless { Regex("(の|は|が|に|も)?").matches(it) }
            val rest = unguard(s.substring(m.range.last + 1).takeWhile { it != '。' && it != '、' && it != ',' })
            // 日にするのは、その語が自分のシフトを言う話の主題のとき（「翌日は休み」「夜勤は次の日に」「翌日の10日」）だけ。その日の説明・理由として言った形は書き換えない:
            //   後ろが「なので・だから・のため・ですが・です・で、」（「17日は研修の前日なので休み」）と、「が・から・に … ので・ため ＋ シフト」（「16日は前日が夜勤なので休み」「19日、翌日から旅行なので休み」）
            val tail = unguard(s.substring(m.range.last + 1).takeWhile { it != '。' && it != '\n' })
            val told = DAY_AS_REASON.containsMatchIn(tail) || (tail.startsWith("で") && shiftWords.any { tail.substring(1).trimStart().startsWith(it) })
            val reason = DAY_IN_REASON.find(tail)
            val because = reason != null && shiftWords.any { it in reason.groupValues[1] }
            // 希望を言い切った後ろに足した理由（「10日は休み、前日が夜勤なので」「10日は休み（前日が夜勤のため）」）も書き換えない: 理由の後ろにシフトが無く、
            //   理由が頼む言い方（「翌日に夜勤をお願いしたいので」）でもない
            val aside = reason != null && !because && !DAY_ASKED.containsMatchIn(reason.value.dropLast(reason.groupValues[1].length))
            // 読点の前で日付が自分のシフトを言い切っていて（「10日は夜勤、翌日に通院があるので休み」「17日は夜勤、次の日ですが休みを」）、後ろにもシフトがあれば、
            //   後ろのシフトはその語の日の話＝理由の形でも日にする
            val wished = before != null && shiftWords.any { it in before } && shiftWords.any { it in tail }
            // シフトを先に言った形（「夜勤は次の日です」）は、その語がシフトの日＝書き換える
            val shiftFirst = of != null && Regex("(は|を|が|も)\\s*").matches(last.substring(of.last + 1))
            val open = if (of == null) true else {
                val word = last.substring(of.first, of.last + 1); val after = last.substring(of.last + 1)
                when {
                    // 「夜勤明けの次の日」は、その日から数えた次の日ではない
                    after.startsWith("明け") -> false
                    // 日付と別の区切り（「10日休み、夜勤の次の日は」「夜勤をした翌日は」「夜勤なら次の日は」）は決まりの言い方＝日にしない。日にするのは、
                    // その日がそのシフトだと言っているとき（「10日が夜勤で、夜勤の次の日」）と、次の日のシフトを先に言った形（「10日休み、夜勤は次の日に」）
                    before != null -> word in before || (Regex("(は|を|が)?\\s*").matches(after) && shiftWords.none { it in rest })
                    // 日付と同じ区切り: 「10日は夜勤の次の日だから」「10日、夜勤の次の日は」（10 日がその次の日）だけ日にしない。「10日の夜勤の次の日」「10日は夜勤なので次の日」は日にする
                    else -> !(after == "の" && (cut >= 0 || !Regex("の?").matches(last.substring(0, of.first))))
                }
            }
            if (j == null || j !in days.indices || !open || (!shiftFirst && (aside || (!wished && (told || because))))) m.value else "${m.groupValues[1]}${m.groupValues[2]}${label(j)}" + if (m.groupValues[3].length > 3 && j + 1 in days.indices) "と" + label(j + 1) else ""
        }
        if (weekdays) {
            // 曜日の言い方も日ごとに開く: 「第2水曜」＝その月の 2 回目、「毎週水曜」「水曜」「土日」「週末」「平日」＝期間の中のその曜日すべて。
            // 「来週の水曜」「今週末」は 1 日だけの話で、どの週かをここでは決められない＝開かずに日を聞く
            fun every(dows: Collection<Int>) = days.indices.filter { days[it].dayOfWeek.value in dows }
            // 「第2週から第4週」は並べた週に、「第3週以降」「第2週まで」は始まり・終わりの日にする
            val week = "第\\s*([1-6一二三四五六])\\s*週目?"
            fun inWeek(n: String) = (kan[n[0]] ?: n.toInt()).let { w -> days.indices.filter { weekOf(start, it) == w } }
            s = Regex("$week\\s*(?:から|[-‐–−ー－〜~～])\\s*第?\\s*([1-6一二三四五六])\\s*週目?(?:\\s*まで)?").replace(s) { m ->
                val (a, b) = m.groupValues.drop(1).map { kan[it[0]] ?: it.toInt() }; if (a < b) (a..b).joinToString("と") { "第${it}週" } else m.value
            }
            s = Regex("$week\\s*の?\\s*(以降|以後|から|まで(?!に)|以前)").replace(s) { m ->
                val js = inWeek(m.groupValues[1]); val upTo = m.groupValues[2] == "まで" || m.groupValues[2] == "以前"
                if (js.isEmpty()) m.value else label(if (upTo) js.last() else js.first()) + m.groupValues[2]
            }
            // 「第1・第3水曜」「第2・4水曜」は並べた回の全部、「第2土日」は第2土曜の次の日が第2日曜ならその 2 日。その月に無い回（第5木曜）と、1 日が日曜の月の「第2土日」（どの土日かが決まらない）は開かずに日を聞く（中の「木曜」「土日」も開かない）
            val nth = "[1-5一二三四五]"
            s = Regex("第\\s*($nth)((?:\\s*(?:・|と|、|,|や)\\s*第?\\s*$nth)*)\\s*の?\\s*(?:([月火水木金土日])曜(?:日(?!勤))?|土日|週末|平日)$more").replace(s) { m ->
                val ns = (listOf(m.groupValues[1]) + Regex(nth).findAll(m.groupValues[2]).map { it.value }).map { kan[it[0]] ?: it.toInt() }
                fun on(n: Int, w: Int) = days.indices.filter { days[it].dayOfWeek.value == w && (days[it].dayOfMonth - 1) / 7 + 1 == n }
                val w = m.groupValues[3].firstOrNull() ?: return@replace (if ("平日" in m.value) null else ns.distinct().map { n -> on(n, 6).singleOrNull()?.takeIf { it + 1 in on(n, 7) } }).let { sats ->
                    if (sats == null || sats.any { it == null }) hold(m.value) else listed(sats.flatMap { listOf(it!!, it + 1) }.sorted(), OPENED_W) + m.groupValues[4].replace('曜', KEPT_DOW)
                }
                // 暦の N 回目（12/16〜1/15 の表の「第3水曜」は 12/16、「第1日曜」は 1/3）
                val nth = ns.distinct().associateWith { n -> on(n, dow.getValue(w)) }
                if (nth.values.any { it.isEmpty() }) hold(m.value) else listed(nth.values.flatten().sorted(), OPENED_W) + m.groupValues[4].replace('曜', KEPT_DOW)
            }
            val relative = "(?<!真ん中の|まんなかの|来週の|今週の|先週の|次の|前の|今度の|来週|今週|先週|翌週|隔週の|隔週|週の|週目の)"
            // 同じ文で先に「来週」「今週」と言っていれば、後ろの曜日（「来週の月曜は休みで火曜は夜勤」の火曜）もその週の話＝毎週には開かない（「毎週」と言えば開く）
            val oneWeek = Regex("再来週|来週|今週|先週|翌週|次の週|今度の|隔週")

            // ── 曜日・週の語を日付に開くのは、その語が自分のシフトを言う話の主題のときだけ（[opens]）。開かない語は元のまま残す＝その日の行は「日が文にありません」と聞く ──
            val ends = charArrayOf('。', '！', '？', '!', '?', '\n')
            /** [p] を含む文の範囲（終わりは含まない）。 */
            fun sentence(p: Int, q: Int = p): Pair<Int, Int> = (if (p <= 0) 0 else s.lastIndexOfAny(ends, p - 1) + 1) to s.indexOfAny(ends, q).let { if (it < 0) s.length else it }
            /** [a] から始まる文の、すぐ前の文（無ければ null）。 */
            fun before(a: Int): Pair<Int, Int>? { var q = a - 1; while (q >= 0 && (s[q] in ends || s[q].isWhitespace())) q--; return if (q < 0) null else sentence(q) }
            /** 開いた並びの中を伏せた文（長さは [s] と同じ）。[typed]＝範囲から開いた並び（端は利用者が打った日付）は見せる。 */
            fun veiled(typed: Boolean): String {
                val sb = StringBuilder(s.length); var depth = 0; var show = false
                for (c in s) when {
                    opening(c) -> { if (depth++ == 0) show = typed && c == OPENED_R; sb.append('□') }
                    c == OPENED_END -> { if (depth > 0) depth--; sb.append('□') }
                    c == NARROWED -> sb.append(' ')
                    depth > 0 && !show -> sb.append('□')
                    else -> sb.append(c)
                }
                return sb.toString()
            }
            val longShift = shiftWords.filter { it.length >= 2 }
            // 1 文字の記号（「休」）は、ほかの漢字・英数字に続かないときだけ（「定休」「連休」の「休」はシフトの語に数えない）。日の言い方と同じ字（記号「日」）は見分けられない＝数えない
            val loneShift = shiftWords.filter { it.length == 1 && it[0] !in "月火水木金土日曜週年" }.distinct().map { w ->
                when {
                    w[0] in '\u4E00'..'\u9FFF' -> Regex("(?<![\\u4E00-\\u9FFF])" + Regex.escape(w) + "(?![\\u4E00-\\u9FFF])")
                    w[0] < '\u0080' && w[0].isLetterOrDigit() -> Regex("(?<![A-Za-z0-9])" + Regex.escape(w) + "(?![A-Za-z0-9])")
                    else -> Regex(Regex.escape(w))
                }
            }
            /** [x] がシフトを言っているか。 */
            fun says(x: String): Boolean = unguard(x).let { u -> longShift.any { it in u } || loneShift.any { it.containsMatchIn(u) } }
            /** [pre]（語の手前まで）が、シフトを先に言った形（「休みは」「夜勤を」）で終わるか。 */
            fun shiftFirst(pre: String): Boolean {
                val u = unguard(pre).trimEnd()
                if (u.isEmpty() || u.last() !in "はをがも") return false
                val t = u.dropLast(1).trimEnd().removeSuffix("希望").removeSuffix("の")
                return shiftWords.any { t.endsWith(it) }
            }
            // 利用者が打った日付（「17日」「12月17日」「12/17」）。日数・回数の言い方（3日間・2日とも・1日中）は日付に数えない
            val dateTok = Regex("(?<![\\d/])(?:(\\d{1,2})月\\s*)?(\\d{1,2})日(?!間|目|中|とも|以上|以内|以下|未満|連続|連休|連勤|ごと|おき|ほど|くらい|ぐらい|ずつ|分|前|後)|(?<![\\d/])(\\d{1,2})/(\\d{1,2})(?![\\d/])")
            fun dayOf(t: MatchResult): Int? = if (t.groupValues[3].isNotEmpty()) at(t.groupValues[3].toInt(), t.groupValues[4].toInt()) else at(t.groupValues[1].toIntOrNull(), t.groupValues[2].toInt())
            /** [view] の [a] から [b] の手前までの、打った日付（始まり・終わり・日）。 */
            fun dates(view: String, a: Int, b: Int): List<Triple<Int, Int, Int>> =
                dateTok.findAll(view.substring(a, b)).mapNotNull { t -> dayOf(t)?.let { Triple(a + t.range.first, a + t.range.last + 1, it) } }.toList()
            val dayWord = "[月火水木金土日][曜$KEPT_DOW]日?|土日|週末|平日|毎週|[\\uF000-\\uF8F0]|□"
            // 並べた形のつなぎ（と・や・も・読点）と、並びの仲間（ほかの曜日・開いた並び）だけ
            val glue = Regex("(?:$dayWord|[\\s　()（）「」]|と|や|も|・|、|,)*")
            val strong = Regex("と|や|も|・")
            val particle = Regex("[\\s　()（）「」]*(?:は|に|で|の|も|が|なら|では|には|のうち|の中|のなか|のうちの|の中の|の中で|のなかで|のうちで)?[\\s　()（）「」]*")
            val listGap = Regex("[\\s　]*(?:と|、|,|・|や)?[\\s　]*")
            // つなぎの前に読点を打った形（「水曜、または木曜」）も同じ
            val either = "[、,\\s　]*(?:か|または|もしくは|あるいは)[、,\\s　]*"
            val eitherBefore = Regex("(?:[月火水木金土日][曜$KEPT_DOW]日?|土日|週末|平日|[\\uF000-\\uF8F0])$either$")
            val eitherAfter = Regex("^$either(?:毎週)?(?:[月火水木金土日]曜|土日|週末|平日)")
            // 回数・日数の言い方（「2回まで」「月に1回」「1日もらう」「あと1日」「隔週で」「1回おき」「どれか1日」）。「2回とも」「2日とも」「2日間とも」は全部の日。
            //   並べた形の「あと」（「水曜とあと18日は休み」「土日、あと24日も」）は日付を足す言い方＝日数に数えない
            val counted = Regex("[\\d一二三四五六七八九十]+\\s*(?:回|度)(?!とも)|(?:(?<![とや、,・][\\s　]{0,2})あと|最低|最大|少なくとも|せめて|合計|(?<![\\d一二三四五六七八九十今来先翌同前当])月に?|毎月|(?<![\\d一二三四五六七八九十今来先翌同隔第])週に?)\\s*\\d{1,2}\\s*日(?!とも|中)" +
                "|\\d{1,2}\\s*日\\s*(?:間(?!とも)|以上|以内|以下|未満|ほど|くらい|ぐらい|ずつ|もら|くださ|下さ|ほし|欲し|は欲し|はほし|必要|取り|とり|取る|とる|取れ)|隔週|(?:日|週|回|つ)おき|前半|後半|半分|どこか(?=$PLACE)|何(?:日|回)か|(?:(?<![\\d一二三四五六七八九十])[二三四五六]日|[にをで]\\s*一日|一日(?=だけ|ずつ))(?!とも|中|目|間)|(?:を|は)\\s*\\d{1,2}日\\s*(?:$|で(?:い|よ|お願)|お願|に(?:して|し、)|だけ|入)|(?:どちらか|どっちか|いずれか|どれか|どこか)\\s*(?:の|で|に|を)?\\s*[\\d一二三四五六七八九十]+\\s*日")
            // 「どちらか」と言い添えた区切りは開く（どの日にするかは「どちらか」の問いが日の札で聞く）
            val eitherSaid = Regex("どちらか|どっちか|いずれか|どれか|${SOMEWHERE.pattern}")
            val everyWord = Regex("毎週|毎回|全部(?!で)|すべて|全て|[\\d一二三四五六七八九十]+\\s*(?:回|日間?)とも|いずれも|どれも|両方|どちらも")
            val weeklyOnce = Regex("(?:毎週|週に?)\\s*[1一]\\s*(?:回|日|度)")
            // 「土日に1日は休みがほしい」「水曜は4日休みたい」: 日付ではない「N日」は、その曜日から選ぶ日数＝「のうちN日」と同じに読む（「毎週」は決まりの話。「は」の後ろの、その曜日の日付は日付のまま）
            s = Regex("$relative(?:毎週\\s*の?\\s*|毎)?($one(?:\\s*(?:と|、|・|や|か、?|または|もしくは|あるいは)\\s*$one)*|土日|(?<![今来])週末)\\s*(に|で|には|では|は|も|のうち)\\s*(\\d{1,2})日(?=\\s*(?:は|だけ|くらい|ぐらい|ほど|お休|休|ほし|欲し|もら|取|とり|とる|${shiftWords.joinToString("|") { Regex.escape(it) }}))").replace(s) { m ->
                val js = every(Regex("([月火水木金土日])曜").findAll(m.groupValues[1]).map { dow.getValue(it.groupValues[1][0]) }.toList().ifEmpty { listOf(6, 7) })
                val n = m.groupValues[3].toInt()
                if (m.value.startsWith("毎")) return@replace if (js.size > POOL_DAYS || js.map { days[it].dayOfWeek }.distinct().size <= n) m.value else "${m.groupValues[1].replace(Regex("か、?|または|もしくは|あるいは"), "と")}のうち週${n}日"
                if (n >= js.size || js.size > POOL_DAYS || (m.groupValues[2] in setOf("は", "も") && js.any { days[it].dayOfMonth == n })) m.value else "${m.groupValues[1].replace(Regex("か、?|または|もしくは|あるいは"), "と")}のうち${n}日"
            }
            // すぐ後ろで日数を選ぶ形（「土日のうち1日」「第2週の中で3日」「金曜のどれか1日」）: 開いた並びから日の札で選んでもらう。並びの日（「水曜のうち17日」）・多すぎる並び（平日）は開かない
            val inEach = Regex("^[\\s　]*(?:に|で|のうち|の中で)[\\s　]*(?:\\d|[一二三四五六])日(?!\\s*(?:とも|と|、|や|か|から))")
            val poolAhead = Regex("^[\\s　]*(?:の(?:うち|中|なか)(?:の|で|に|から)?|(?:の|、)?(?:どちらか|どっちか|いずれか|どれか|どこか)(?:の|で|に)?)[、,\\s　]*(?:毎?週に?)?(\\d{1,2}|[一二三四五六])\\s*(?:日|回|度)(?!\\s*(?:とも|と|、|,|・|や|か|から|〜|~))")
            // 理由の節の終わり（読点より前の「ので・ため」）。1 つ目の組＝そこまでの話。回数を限る言い方（「1回だけ出勤できるので」）は理由の中でも希望の回数
            val reasonEnd = Regex("^(?!\\s*(?:だけ|のみ|しか|まで|以上|以内|以下|未満|くらい|ぐらい|ほど|程度))([^、,]*?)(?:ので|なんで|のため|ため|だから|ですから)")
            // 日付つきの理由で終わる（「13日が出勤なので」「14日に出勤するので、翌」）
            val datedReason = Regex("(?<![\\d/])(\\d{1,2})日(?!\\s*から)[^。、,\\d□]*?(?:ので|なんで|から|ため|だし|ですし)[、,\\s　]*翌?$")
            // 曜日に付けた、始まり・終わりの日の言い方（「15日以降の」「15日からは」「15日から」「15日までの」「12/15以降の」「15日（月）以降の」）。組＝月・日・月/日・言い方
            val sinceDate = "(?<![\\d/])(?:(?:(\\d{1,2})月\\s*)?(\\d{1,2})日|(\\d{1,2})/(\\d{1,2}))(?:[ \\t　]*[(（]\\s*[月火水木金土日]\\s*[)）])?[ \\t　]*"
            val sinceHead = "$sinceDate(以降|以後|から|まで|以前)\\s*(?:は|の|も)?\\s*[、,]?\\s*"
            val since = Regex("$sinceHead$")
            // 同じ文の前の曜日（開いた並び・開かずに残した語も）に付けたもの
            val sinceEarlier = Regex("$sinceHead(?=(?:毎週\\s*の?\\s*|毎)?(?:[月火水木金土日][曜$KEPT_DOW]|土日|週末|平日|$NARROWED?[$OPENED_W$OPENED_ALL\\uF000-\\uF8F0]))")
            // 曜日から離れた言い方（「15日以降ずっと水曜は」「15日までの間、水曜は」「15日より後の水曜は」）と、曜日のすぐ後ろに言った形（「毎週水曜は15日以降休み」）
            val sinceLoose = Regex("$sinceDate(?:以降|以後|から|まで|以前|より\\s*(?:後|あと|前|まえ|先))")
            val sinceAfter = Regex("^[\\s　]*(?:は|も|を|に|で|なら)?[、,\\s　]*$sinceDate(?:以降|以後|から|まで|以前)")
            // 前に言った日を受けた始まり・終わり（「15日までは水曜は休み、それ以降は金曜が休み」の「それ以降は」）
            val resumed = Regex("(?:それ(?:まで|以前|以降|以後|より\\s*(?:前|後|あと|まえ|先))\\s*(?:は|の|も|なら)?|その(?:後|前|あと|まえ)\\s*(?:は|の|も))\\s*[、,]?\\s*")
            /** [h]（[sinceHead]）の言う範囲に入る日。 */
            fun within(h: MatchResult, js: List<Int>): List<Int> {
                val g = h.groupValues
                val d = (if (g[3].isNotEmpty()) at(g[3].toInt(), g[4].toInt()) else at(g[1].toIntOrNull(), g[2].toInt())) ?: return emptyList()
                return if (g[5] in setOf("まで", "以前")) js.filter { it <= d } else js.filter { it >= d }
            }
            /** 始まり・終わりの日の言い方（[s] の [from] から [rest] の手前、[gap]＝そこから曜日までの字）が曜日に掛からないか: 日数（「夜勤は月2日まで、水曜は休み」）と、先のシフトの話を言い切ったもの（「夜勤は20日まで、水曜は休み」）。 */
            fun apart(from: Int, gap: String, rest: Int): Boolean {
                val (a, b) = sentence(from)
                if (counted.findAll(s.substring(a, b)).any { a + it.range.first < rest && a + it.range.last >= from }) return true
                val clause = maxOf(a, s.lastIndexOfAny(charArrayOf('、', ','), from) + 1)
                val said = s.substring(clause, from)
                return (shiftFirst(said) || (gap.any { it == '、' || it == ',' } && says(said))) && (rest > b || says(s.substring(rest, b)))
            }
            /**
             * 語 [m] を、日の並び [js] に開くときの印（開かないなら null）。[single]＝1 つの曜日（週に 1 日）、[skip]＝始まりの日の言い方（「17日以降の水曜」の 17日。(a) の日付に数えない）。開かない形:
             *  (a) 同じ文に [js] の日付があり、間にシフトの語が無い＝日付の説明（「13日は土曜で…休み」「水曜は3日と17日だけ休み」）。並べた形（「3日と水曜は休み」）と「水曜は休み、17日だけ夜勤」は開く。
             *  (a′) 後ろにシフトが無く、前に [js] の日付がある（「24日は休み（水曜）」「12日は休み。金曜は子どもの迎えがあります」）。「休みは水曜」は開く。
             *  (b) 同じ区切りに回数・日数がある（「土日に1日は休みがほしい」「水曜の夜勤は2回まで」）。
             *  (d) [js] に無い日付の理由に続けた（「13日が出勤なので月曜は代休」）。
             * 「毎週」は「毎週土日に1日は休み」のほかはいつでも、「全部」「両方」は日付の説明でなければ開く（[OPENED_ALL]）。
             */
            fun opens(m: MatchResult, js: List<Int>, single: Boolean = false, skip: Int = -1): Char? {
                val from = m.range.first; val to = m.range.last + 1
                val (a, b) = sentence(from, to)
                // 「毎週土日に1日は休み」は週に 1 日の話＝全部には開かない
                if (m.value.startsWith("毎") && !single && inEach.containsMatchIn(s.substring(to, b))) return null
                poolAhead.find(s.substring(to, b))?.let { x -> if ((kan[x.groupValues[1][0]] ?: x.groupValues[1].toInt()) < js.size && js.size <= POOL_DAYS) return OPENED_W }
                // (b) 語の区切り（読点まで。後ろはシフトが出るまで、前はシフトの無い区切りを足す）
                val all = veiled(false)
                fun comma(c: Char) = c == '、' || c == ','
                var right = (to until b).firstOrNull { comma(all[it]) } ?: b
                while (right < b && !says(all.substring(to, right))) right = (right + 1 until b).firstOrNull { comma(all[it]) } ?: b
                var left = (from - 1 downTo a).firstOrNull { comma(all[it]) }?.plus(1) ?: a
                while (left > a) {
                    val p = (left - 2 downTo a).firstOrNull { comma(all[it]) }?.plus(1) ?: a
                    if (says(all.substring(p, left - 1))) break
                    left = p
                }
                val clause = unguard(all.substring(left, right)).replace("□", "")
                if (m.value.startsWith("毎")) return OPENED_ALL
                if (single && weeklyOnce.containsMatchIn(clause)) return OPENED_ALL
                // 理由の節の中の回数（「土日は習い事が週2回あるので休み」「水曜は月1回の通院なので休み」）は、希望の回数ではない＝数えない
                if (counted.findAll(clause).any { c ->
                        val why = reasonEnd.find(clause.substring(c.range.last + 1))
                        !(c.value.last() in "回度日" && why != null && !says(why.groupValues[1]))
                    }) return null
                // (a) いちばん近い打った日付（間にシフトの語が無いもの）との関係: 0＝関係なし、1＝並べた形、2＝語は日付の説明（か、日付の形の日数）
                val view = veiled(true)
                val toks = dates(view, a, b).filter { it.first != skip }
                fun relation(stretch: String, d: Int, list: List<Int>): Int = when {
                    says(stretch) -> 0
                    glue.matches(stretch) -> when {
                        strong.containsMatchIn(stretch) -> 1
                        // 読点だけでつないだ形: 並べた日付が全部 [js] の中なら日付の説明（「水曜、17日は休み」）、外の日があれば並べた形（「12日、13日、土日は休み」）
                        stretch.any(::comma) -> if (list.any { it !in js }) 1 else 2
                        else -> 2   // すき間なし（「水曜17日」「土曜日（13日）」）
                    }
                    d in js -> 2
                    // [js] に入らない日付がすぐ後ろ・すぐ前に続く（「土日に1日は」「水曜は2日休みたい」「16日は水曜で」）は、日数の話か曜日の言い違い＝開かない
                    particle.matches(stretch) -> 2
                    else -> 0
                }
                val next = toks.firstOrNull { it.first >= to }
                val prev = toks.lastOrNull { it.second <= from }
                var also = false   // 後ろの日付を「も」で受けた（「水曜は17日も含めて全部夜勤」）
                val r = next?.let { t ->
                    val chain = ArrayList<Int>(); var end = -1
                    for (x in toks.filter { it.first >= t.first }) { if (end >= 0 && !listGap.matches(view.substring(end, x.first))) break; chain += x.third; end = x.second }
                    also = view.startsWith("も", end)
                    relation(view.substring(to, t.first), t.third, chain)
                } ?: 0
                val l = prev?.let { t ->
                    val chain = ArrayList<Int>(); var start = -1
                    for (x in toks.filter { it.second <= t.second }.asReversed()) { if (start >= 0 && !listGap.matches(view.substring(x.second, start))) break; chain += x.third; start = x.first }
                    relation(view.substring(t.second, from), t.third, chain)
                } ?: 0
                // 「全部」「両方」と言っても、語が前の日付の説明なら開かない。後ろの日付は「も」で受けた形だけ全部に開く
                val every = everyWord.containsMatchIn(clause)
                if (l == 2 || (r == 2 && !(every && also))) return null
                if (every) return OPENED_ALL
                // (d)
                datedReason.find(all.substring(a, from))?.let { d -> if (at(null, d.groupValues[1].toInt()).let { it != null && it !in js }) return null }
                if (r == 1 || l == 1) return OPENED_W
                // (a′)
                val after = view.substring(to, b)
                if (!says(after) && !after.trimStart().startsWith("も") && !shiftFirst(view.substring(a, from))) {
                    if (toks.any { it.second <= from && it.third in js }) return null
                    before(a)?.let { (pa, pb) -> if (dates(view, pa, pb).any { it.third in js }) return null }
                }
                return OPENED_W
            }
            // 人の呼び方（姓・名＝名前の頭か終わりの 2 文字以上。姓と名の間の空白を詰めた書き方も）
            val staffWords = st.staff.flatMap { listOf(it.name.trim(), it.name.replace(Regex("[\\s　]+"), "")) + it.name.trim().split(Regex("[\\s　]+")) }.filter { it.length >= 2 }
                .flatMap { n -> (2..n.length).flatMap { listOf(n.take(it), n.takeLast(it)) } }.distinct()
            /** [a] から [b] の文が「来週／今週…」の日の希望か。前の文がそうで、この文が曜日だけで続けた形（「毎」も日付も、別の人の名前も無い）も同じ週の話。 */
            fun oneWeekTalk(a: Int, b: Int, depth: Int = 0): Boolean {
                val x = unguard(s.substring(a, b))
                if (oneWeek.containsMatchIn(x)) return says(x)
                if (depth >= 4 || '毎' in x || dates(veiled(true), a, b).isNotEmpty()) return false
                val (pa, pb) = before(a) ?: return false
                if (staffWords.any { it in x && it !in unguard(s.substring(pa, pb)) }) return false
                return oneWeekTalk(pa, pb, depth + 1)
            }
            // すぐ前の文が「来週の月曜は休み」で、次の文の曜日に「毎週」も日付も無い（「来週の月曜は休み。火曜は夜勤」の火曜）も、その週の話＝毎週には開かない
            fun thatWeek(m: MatchResult): Boolean {
                if (m.value.startsWith("毎")) return false
                val (a, b) = sentence(m.range.first)
                if (oneWeek.containsMatchIn(s.substring(a, m.range.first))) return true
                return !oneWeek.containsMatchIn(s.substring(a, b)) && oneWeekTalk(a, b)
            }
            fun kept(m: MatchResult) = if ('曜' in m.value) m.value.replace('曜', KEPT_DOW) else hold(m.value)
            fun opened(m: MatchResult, js: List<Int>, single: Boolean = false): String {
                if (js.isEmpty()) return m.value
                if (thatWeek(m)) return kept(m)
                // 始まり・終わりの日を言った形（「15日以降の水曜」「15日からは土日」「15日から毎週水曜」「15日までの水曜」）は、その日から・その日までの曜日だけに開く。
                //   同じ文の前の曜日に付けたもの（「15日からは水曜は休み、金曜は夜勤」の金曜）も掛かる。間に別の日付がある形は掛からない
                val (a, b) = sentence(m.range.first, m.range.last + 1)
                val pre = s.substring(a, m.range.first)
                // 後ろに言った形（「毎週水曜は15日以降休み」）は、開かずに日を聞く
                if (sinceAfter.containsMatchIn(s.substring(m.range.last + 1, b))) return kept(m)
                // 「それ以降は」「それまでは」で受けた曜日（並べた曜日も）は、どの日からかをここでは決めない＝開かずに日を聞く
                if (resumed.findAll(pre).lastOrNull()?.let { glue.matches(veiled(false).substring(a + it.range.last + 1, m.range.first)) } == true) return kept(m)
                fun tail(h: MatchResult) = h.value.trimEnd { it == '、' || it == ',' || it.isWhitespace() }
                val direct = since.find(pre)?.takeUnless { apart(a + it.range.first, it.value, a + it.range.last + 1) }
                // 「の」で付けた形は、並べた曜日（「15日以降の水曜、土日は」）にだけ掛かる。間に別の人の名前があれば、その人の曜日には掛からない
                val head = direct ?: sinceEarlier.findAll(pre).lastOrNull()?.takeIf { h ->
                    val x = a + h.range.last + 1
                    !apart(a + h.range.first, h.value, x) && (!tail(h).endsWith("の") || glue.matches(veiled(false).substring(x, m.range.first))) &&
                        dates(veiled(true), x, m.range.first).isEmpty() && staffWords.none { it in unguard(s.substring(x, m.range.first)) }
                }
                if (head == null) {
                    // 離れた言い方（「15日以降ずっと水曜は」）は、間にシフトも別の日付も別の人も無ければ曜日に掛かるかもしれない＝開かずに日を聞く
                    val loose = sinceLoose.findAll(pre).lastOrNull()?.let { h ->
                        val x = a + h.range.last + 1; val gap = s.substring(x, m.range.first)
                        !apart(a + h.range.first, gap, x) && !says(gap) && staffWords.none { it in unguard(gap) } && dates(veiled(true), x, m.range.first).isEmpty()
                    } == true
                    return if (loose) kept(m) else opens(m, js, single)?.let { listed(js, it) } ?: kept(m)
                }
                val on = within(head, js)
                // 「から」だけの形（「15日から水曜は」「15日から土日は」）は範囲とも読める＝「毎週」を付けた語（「15日から毎週水曜」）のほかは開かずに日を聞く
                val word = if (direct != null) m.value else pre.substring(head.range.last + 1).trimStart(NARROWED)
                val bare = tail(head).endsWith("から") && !(word.startsWith("毎") || word.firstOrNull()?.let(::opening) == true)
                if (on.isEmpty() || bare) return kept(m)
                // 1 日だけでも印を付ける（始まり・終わりの日の言い方を下で消すときの目印。消したあとで外す）
                val mark = opens(m, on, single, skip = a + head.range.first) ?: return kept(m)
                return narrow + mark + on.joinToString("、") { label(it) } + OPENED_END
            }
            // 「来週の月曜と火曜」の火曜（並びの途中）、「来週の月曜から金曜」の金曜からも始めない
            val midList = "(?<!曜(?:と|、|・|や|から|[-‐–−ー－〜~～])|曜日(?:と|、|・|や|から|[-‐–−ー－〜~～]))"
            // 期間で絞った曜日（「9日から15日の水曜」「第2週と第3週の平日」「12/9-12/20 水曜」「上旬の水曜」）は、その期間の中のその曜日だけ（日付 1 つの境＝「15日以降の土日」は [opened]）。
            //   その期間に無い曜日・回数の話（「9日から20日の水曜の夜勤は2回まで」）は、期間も開かずに日を聞く。日数（「第2週の平日に1日」）はその中から選ぶ日数、「か」で並べた曜日（「第2週の水曜か木曜」）はその中のどれか。
            //   「9日から15日は土日も休み」は期間ぜんぶの話＝曜日は開かない
            val orLink = "か(?!ら)[、,]?|または|もしくは|あるいは"
            val dowText = "[月火水木金土日]曜日?\\s*$to\\s*[月火水木金土日]曜(?:日(?!勤))?(?:まで)?|$one(?:\\s*(?:と|、|・|や|$orLink)\\s*$one)*|土日|(?<![今来])週末|平日"
            val weekText = "第\\s*(?:[1-6一二三四五六]\\s*(?:週目?)?\\s*(?:と|、|・|や)\\s*第?\\s*)*[1-6一二三四五六]\\s*週目?"
            fun dowsOf(w: String): List<Int> {
                val ds = Regex("([月火水木金土日])曜").findAll(w).map { dow.getValue(it.groupValues[1][0]) }.toList()
                return when {
                    ds.isEmpty() -> if (w == "平日") listOf(1, 2, 3, 4, 5) else listOf(6, 7)
                    Regex("^[^曜]曜日?\\s*$to").containsMatchIn(w) -> if (ds[0] <= ds[1]) (ds[0]..ds[1]).toList() else (ds[0]..7) + (1..ds[1])
                    else -> ds
                }
            }
            fun daysOf(range: String) = Regex("(?:(\\d{1,2})/)?(\\d{1,2})日?").findAll(range).mapNotNull { at(it.groupValues[1].toIntOrNull(), it.groupValues[2].toInt()) }.toSet()
            fun weeksOf(w: String) = Regex("[1-6一二三四五六]").findAll(w).map { kan[it.value[0]] ?: it.value.toInt() }.toSet().let { ns -> days.indices.filter { weekOf(start, it) in ns }.toSet() }
            // 「か」で並べた曜日は 1 つの並びとして開く（1 つずつ開くと、「土曜か日曜のどちらか1日」「15日以降の水曜か木曜」で片方だけが札・候補に残る）
            val orDow = "(?:毎週\\s*の?\\s*|毎)?($one(?:\\s*(?:$orLink)\\s*$one)+)"
            val oneOf = "\\s*(?:の(?:うち|中|なか)|(?:の|、)?(?:どちらか|どっちか|いずれか|どれか|どこか))[のでには、]{0,2}\\s*(?:\\d|[一二三四五六])"
            fun byDow(js: List<Int>, w: String) = dowsOf(w).map { d -> js.filter { days[it].dayOfWeek.value == d } }.filter { it.isNotEmpty() }.joinToString("か") { js -> if (js.size == 1) label(js[0]) else listed(js, OPENED_W) }
            s = Regex("$sinceHead$orDow(?=($oneOf)?)").replace(s) { m ->
                val word = m.groupValues[6]; val js = within(m, every(dowsOf(word)))
                if (js.isEmpty() || apart(m.range.first, m.value.substringBefore(word), m.range.last + 1)) m.value
                else if (m.groupValues[7].isNotEmpty()) narrow + listed(js, OPENED_W) else narrow + byDow(js, word)
            }
            s = Regex("$relative$orDow(?=$oneOf)").replace(s) { m ->
                val js = every(dowsOf(m.groupValues[1])); opens(m, js)?.let { it + js.joinToString("、", transform = ::label) + OPENED_END } ?: m.value
            }
            val among = "(\\s*(?:の(?:うち|中|なか|間|あいだ|期間)?(?:の|で|に|は|では|には)?|は|で|に|では|には)\\s*[、,]?\\s*|\\s*[、,]\\s*(?=毎)|\\s*)"
            s = Regex("(?:$OPENED_R([^$OPENED_END]*)$OPENED_END(（[^（）]*まで）)?|($weekText)|(上旬|初旬|中旬|下旬))$among(?:毎週\\s*の?\\s*|毎)?($dowText)(?!\\s*(?:以外|を?除|のほか|を?含|[、,]?\\s*(?:$orLink)))").replace(s) { m ->
                val g = m.groupValues; val word = g[6]; val tail = s.substring(m.range.last + 1)
                val kept = if ('曜' in word) word.replace('曜', KEPT_DOW) else hold(word)
                if (g[4].isEmpty() && tail.trimStart().startsWith("も")) return@replace m.value.removeSuffix(word) + kept
                val inside = when {
                    g[1].isNotEmpty() -> daysOf(g[1])
                    g[3].isNotEmpty() -> weeksOf(g[3])
                    else -> if (!oneMonth) emptySet() else days.indices.filter { days[it].dayOfMonth in when (g[4]) { "中旬" -> 11..20; "下旬" -> 21..31; else -> 1..10 } }.toSet()
                }
                val js = every(dowsOf(word)).filter { it in inside }
                // すき間なく続けた、範囲の終わりの日の曜日（「9日から17日水曜は休み」）は、終わりの日の説明
                if (g[1].isNotEmpty() && g[5].isEmpty() && js.lastOrNull() == inside.maxOrNull()) return@replace m.value.removeSuffix(word) + kept
                val some = Regex("^[\\s　]*(は)?(?:に|で|のうち|の中で)?[\\s　]*(\\d{1,2}|[一二三四五六])\\s*日(?!\\s*(?:とも|と|、|,|・|や|か|から|まで|〜|~))").find(tail)
                val n = some?.let { kan[it.groupValues[2][0]] ?: it.groupValues[2].toInt() }
                when {
                    js.isEmpty() -> kept + g[2]
                    n != null && n < js.size && (some.groupValues[1].isEmpty() || js.none { days[it].dayOfMonth == n }) -> narrow + listed(js, OPENED_W) + "のうち"
                    counted.containsMatchIn(tail.takeWhile { it !in "、,。！？!?\n" }) && !poolAhead.containsMatchIn(tail) -> kept + g[2]
                    Regex(orLink).containsMatchIn(word) -> byDow(js, word)
                    else -> narrow + listed(js, OPENED_W) + g[2]
                }
            }
            // 期間を後ろに言った形（「平日は9日から15日まで日勤」「水曜は第2週だけ休み」）も同じ。1 日しか残らないのは、短い範囲・端の日の説明かもしれない（「水曜は10日から12日まで休み」）＝そのまま
            s = Regex("$relative$midList(?:毎週\\s*の?\\s*|毎)?($dowText)\\s*(?:は|だけは?)\\s*[、,]?\\s*(?:$OPENED_R([^$OPENED_END]*)$OPENED_END(（[^（）]*まで）)?|($weekText)(?!\\s*の))(?!\\s*(?:を|は|も)?\\s*(?:除|のぞ|以外|抜き))(?:まで|の間)?\\s*(?:だけ|のみ)?").replace(s) { m ->
                val g = m.groupValues; val inside = if (g[2].isNotEmpty()) daysOf(g[2]) else weeksOf(g[4])
                val js = every(dowsOf(g[1])).filter { it in inside }
                if (js.isEmpty() || Regex(orLink).containsMatchIn(g[1]) || (js.size < 2 && (inside.size < 7 || (g[2].isNotEmpty() && js[0] == inside.min())))) m.value
                else narrow + listed(js, OPENED_W) + "は" + g[3]
            }
            val less = "(?:を|は|も)?\\s*(?:除いて|除く|除き|のぞく|のぞいて|以外|抜き)"
            val whole = "(?:$OPENED_R([^$OPENED_END]*)$OPENED_END|($weekText))"; val talk = "([^。！？!?\\d$OPENED_W$OPENED_R$OPENED_ALL]{0,20}?)"
            /** 範囲・週の日を、曜日 [w] の日とほかの日に分ける。どちらも無ければ null。 */
            fun split(range: String, week: String, w: String): Pair<List<Int>, List<Int>>? =
                (if (range.isNotEmpty()) daysOf(range) else weeksOf(week)).sorted().partition { days[it].dayOfWeek.value in dowsOf(w) }.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }
            s = Regex("$whole$talk\\s*[（(、,]?\\s*(?:ただし|但し)?[、,]?\\s*($dowText)$less(?:です)?[)）]?").replace(s) { m ->
                split(m.groupValues[1], m.groupValues[2], m.groupValues[4])?.let { narrow + listed(it.second, OPENED_W) + m.groupValues[3] } ?: m.value
            }
            s = Regex("($dowText)$less(?:は|の|、|,)?\\s*$whole").replace(s) { m -> split(m.groupValues[2], m.groupValues[3], m.groupValues[1])?.let { narrow + listed(it.second, OPENED_W) } ?: m.value }
            // 「水曜を除く平日は日勤」「平日は日勤、ただし水曜は除く」「平日は日勤（水曜以外）」: 曜日から曜日を外す（「平日は日勤、水曜以外は夜勤でも」は別の話）
            fun minus(m: MatchResult, of: String, off: String): String? {
                val js = every(dowsOf(of)); val rest = js.filter { days[it].dayOfWeek.value !in dowsOf(off) }
                return if (rest.isEmpty() || rest.size == js.size || !dowsOf(of).containsAll(dowsOf(off)) || thatWeek(m)) null else narrow + listed(rest, OPENED_W)
            }
            val each = "(?:毎週\\s*の?\\s*|毎)?($dowText)"
            s = Regex("$relative$midList$each$less(?:の|は|、|,)?\\s*$each").replace(s) { m -> minus(m, m.groupValues[2], m.groupValues[1]) ?: m.value }
            s = Regex("$relative$midList$each$talk\\s*[（(、,。]?\\s*(?:ただし|但し)?[、,]?\\s*$each$less(?:です|ます|きます|ください|下さい|で(?!す))?[)）]?").replace(s) { m ->
                val on = says(m.groupValues[2]) && says(s.substring(m.range.last + 1).takeWhile { it !in "。！？!?\n" })
                if (on) m.value else minus(m, m.groupValues[1], m.groupValues[3])?.plus(m.groupValues[2]) ?: m.value
            }
            // 「水曜は休み、ただし第3週は除く」「水曜は休み（9日から15日以外）」「第3週以外の水曜は休み」「土日は第2土日を除いて休み」: その期間の中の曜日だけを外す
            val some = "(?:[$OPENED_R$OPENED_W]([^$OPENED_END]*)$OPENED_END|($weekText))"
            fun butFor(m: MatchResult, w: String, range: String, week: String): String? {
                val out = if (range.isNotEmpty()) daysOf(range) else weeksOf(week); val js = every(dowsOf(w)); val rest = js.filter { it !in out }
                return if (rest.isEmpty() || rest.size == js.size || thatWeek(m)) null else narrow + listed(rest, OPENED_W)
            }
            s = Regex("$relative$midList(?:毎週\\s*の?\\s*|毎)?($dowText)$talk\\s*[（(、,。]?\\s*(?:ただし|但し)?[、,]?\\s*$some$less(?:です|ます|きます|ください|下さい)?[)）]?").replace(s) { m -> m.groupValues.let { g -> butFor(m, g[1], g[3], g[4])?.plus(g[2]) } ?: m.value }
            s = Regex("$some$less(?:の|は|、|,)?\\s*(?:毎週\\s*の?\\s*|毎)?($dowText)").replace(s) { m -> m.groupValues.let { g -> butFor(m, g[3], g[1], g[2]) } ?: m.value }
            // 「水曜は休み、ただし第3週は夜勤」「水曜は休みですが、第3週は夜勤」: 後ろの週は、その週の水曜の話（週まるごとの夜勤にしない）
            s = Regex("$relative$midList(?:毎週\\s*の?\\s*|毎)?($dowText)$talk((?:[、,。]\\s*(?:ただし|但し|でも|だけど)|(?:です|ます|だ)が|(?:です|だ)?けれ?ど)も?[、,]?)\\s*($weekText)(?=\\s*(?:だけ)?(?:は|が)\\s*[^\\n\\s、。])").replace(s) { m ->
                val g = m.groupValues; val inside = weeksOf(g[4]); val (on, off) = every(dowsOf(g[1])).partition { it in inside }
                if (on.isEmpty() || off.isEmpty() || !says(g[2]) || thatWeek(m)) m.value else narrow + listed(off, OPENED_W) + g[2] + g[3] + narrow + listed(on, OPENED_W)
            }
            // 「9日から20日は日勤、ただし土日は休み」「…、そのうち水曜は休み」: 後ろの曜日はその範囲の中だけの話で、前のシフトはほかの日
            s = Regex("$whole$talk([、,。]\\s*(?:ただし|但し|そのうち|その間|うち)、?)\\s*(?:の|は)?($dowText)(?=\\s*(?:は|が|だけ|のみ)\\s*[^\\n\\s、。])").replace(s) { m ->
                val g = m.groupValues
                split(g[1], g[2], g[5])?.takeIf { says(g[3]) }?.let { narrow + listed(it.second, OPENED_W) + g[3] + g[4] + narrow + listed(it.first, OPENED_W) } ?: m.value
            }
            // 片方が日付の範囲（「15日から金曜まで」「17日水曜から金曜は」「火曜から19日まで」）は毎週に開かない: その日付から次のその曜日まで・その日付の前のその曜日からの、続く日。
            //   その週に決まらない（同じ曜日どうし・期間の外へ出る）ときは開かずに日を聞く。
            //   終わりを言わない「から」だけの形（「4日から水曜は夜勤」）は「4日からの毎週水曜」とも読める＝範囲にしない（[opened] が開かずに残して日を聞く）
            s = Regex("(?<![\\d/])(\\d{1,2})日\\s*(?:から\\s*([月火水木金土日])曜(?:日(?!勤))?\\s*(?:まで|(?=にかけて))|[-‐–−ー－〜~～]\\s*([月火水木金土日])曜(?:日(?!勤))?(?:まで)?)").replace(s) { m ->
                val a = at(null, m.groupValues[1].toInt()); val w = dow.getValue(m.groupValues[2].ifEmpty { m.groupValues[3] }[0])
                val b = a?.let { (it + 1..minOf(it + 6, days.lastIndex)).firstOrNull { j -> days[j].dayOfWeek.value == w } }
                if (a == null || b == null) m.value.replace('曜', KEPT_DOW) else listed((a..b).toList(), OPENED_R)
            }
            s = Regex("$relative$midList([月火水木金土日])曜(?:日(?!勤))?\\s*(?:から\\s*(\\d{1,2})日\\s*まで|[-‐–−－〜~～]\\s*(\\d{1,2})日(?!間)(?:まで)?)").replace(s) { m ->
                val b = at(null, m.groupValues[2].ifEmpty { m.groupValues[3] }.toInt()); val w = dow.getValue(m.groupValues[1][0])
                val a = b?.let { (it - 1 downTo maxOf(it - 6, 0)).firstOrNull { j -> days[j].dayOfWeek.value == w } }
                if (a == null || b == null || thatWeek(m)) m.value.replace('曜', KEPT_DOW) else listed((a..b).toList(), OPENED_R)
            }
            // 「月曜から金曜まで」＝その間の曜日すべて
            s = Regex("$relative$midList(?:毎週\\s*の?\\s*)?([月火水木金土日])曜日?\\s*$to\\s*([月火水木金土日])曜(?:日(?!勤))?(?:まで)?").replace(s) { m ->
                val a = dow.getValue(m.groupValues[1][0]); val b = dow.getValue(m.groupValues[2][0])
                // 週をまたぐ範囲（「金曜から月曜まで休み」）は、1 回の続いた休みとも読める＝毎週と言わなければ日を聞く
                if (a > b && a != 7 && !m.value.startsWith("毎")) kept(m) else opened(m, every(if (a <= b) (a..b).toList() else (a..7) + (1..b)))
            }
            // 「土曜から夜勤」「水曜まで休み」は、どの週かが決まらない＝毎週には開かずに日を聞く
            s = Regex("([月火水木金土日])曜(?=日?\\s*(?:から|以降|以後|まで|以前))").replace(s) { "${it.groupValues[1]}$KEPT_DOW" }
            s = Regex("$relative$midList(?:毎週\\s*の?\\s*)?$one(?:\\s*(?:と|、|・|や)\\s*$one)*").replace(s) { m ->
                val dows = Regex("([月火水木金土日])曜").findAll(m.value).map { dow.getValue(it.groupValues[1][0]) }.toSet()
                opened(m, every(dows), single = dows.size == 1)
            }
            s = Regex("$relative(?:毎週\\s*の?\\s*|毎)?(?:土日|(?<![今来])週末)").replace(s) { m -> opened(m, every(listOf(6, 7))) }
            s = Regex("$relative(?:毎週\\s*の?\\s*)?平日").replace(s) { m -> opened(m, every(listOf(1, 2, 3, 4, 5))) }
            // 「第3週は休み」も日ごとに開く（希望の行は 1 日ずつ＝日付の範囲のままでは読めない）
            s = Regex("第\\s*([1-6一二三四五六])\\s*週目?(\\s*(?:は|に|で|も)?\\s*[$OPENED_W$OPENED_ALL$OPENED_R]?\\d{1,2}\\s*(?:日|回|度))?").replace(s) { m ->
                val n = kan[m.groupValues[1][0]] ?: m.groupValues[1].toInt()
                // 「第2週は3日休みたい」は週の中の日数の話＝日ごとに開かず、週の言い方も残す（[AiSentence] が回数と読む）
                if (m.groupValues[2].isNotEmpty()) return@replace hold(m.value)
                val js = days.indices.filter { weekOf(start, it) == n }
                // 「第3週の17日は夜勤」「第2週、9日は休み」「第2週のうち3日は休み」の週も、日付の説明・日数の話＝開かずに残す
                if (js.isEmpty()) m.value else opens(m, js)?.let { listed(js, it) } ?: hold(m.value)
            }
            // 始まり・終わりの日を言って開いた並び（「15日以降の水曜」→ 17・24・31日）: 外の日を落とし、始まり・終わりの日の言い方は消す
            //   （その日は希望の日ではない。残すと「15日から17日、24日…」が範囲に見える）
            val byLabel = days.indices.associateBy(::label)
            s = Regex("$sinceHead$NARROWED?([$OPENED_W$OPENED_ALL])([^$OPENED_END]*)$OPENED_END").replace(s) { m ->
                val list = m.groups[6]!!.range.first
                if (apart(m.range.first, s.substring(m.range.first, list), list)) return@replace m.value
                val js = within(m, m.groupValues[7].split('、').mapNotNull { byLabel[it] })
                if (js.isEmpty()) m.value else narrow + listed(js, m.groupValues[6][0])
            }
            s = Regex("[$OPENED_W$OPENED_ALL]([^、$OPENED_END]*)$OPENED_END").replace(s) { it.groupValues[1] }
            // もう片方の端の日を言わずに、すぐ後ろでシフトを言う形（「28日以降は休み」「28日から旅行のため休み」「3日まで休み」）: 続く日に開く（全部か端の日だけかは、札で選んでもらう）。
            //   端は、同じ人の次の「から」の前の日・前の「まで」の次の日まで（「5日まで日勤、6日から夜勤」）。打ち消し・できる話・回数・理由の話（「15日以降は夜勤なし」「17日まで夜勤なので」）は開かない
            class Edge(val from: Int, val to: Int, val day: Int, val on: Boolean, val next: Boolean = false)
            val said = Regex("$sinceDate(以降|以後|から|まで(?!に(?!し|す|お願い))|以前|[〜~](?![\\s　]*\\d))").findAll(s).mapNotNull { m ->
                val g = m.groupValues
                (if (g[3].isNotEmpty()) at(g[3].toInt(), g[4].toInt()) else at(g[1].toIntOrNull(), g[2].toInt()))?.takeIf { s.substring(0, m.range.first).let { p -> p.count(::opening) == p.count { it == OPENED_END } } }
                    ?.let { Edge(m.range.first, m.range.last + 1, it, g[5] !in setOf("まで", "以前")) }
            }.toList()
            // もう片方の端の日を言わない範囲（「28日以降は休み」）の、シフトの手前にはさんでよい語（「できれば」「山本さんと佐藤さんを」）
            val gap = "[、,\\s　]*+"
            val soft = "(?:(?:年末まで|ずっと|全部|すべて|全て|毎日|(?:でき|出来)れば|なるべく|(?:でき|出来)るだけ|可能なら|可能であれば|絶対に?|必ず|基本(?:的に|は)?|しばらく|また)$gap)*"
            val who = "(?>(?:${(staffWords.sortedByDescending { it.length }.map(Regex::escape) + "(?!)").joinToString("|")})(?:\\s*(?:さん|様|さま|君|くん|ちゃん))?)"
            val onLead = "^[\\s　]*(?:は|も|の|に)?$gap".let { h -> listOf("", "$soft(?:$who(?:\\s*(?:(?:と|も?、|も|・)\\s*)?$who)*\\s*[はがもをの]?$gap)?$soft", "[^。、,\\d□]{1,14}?(?:ので|ため|で)[、,]?").map { Regex("$h$it$gap[おご]?") } }
            // シフトを先に言い、人ごとに端の日を言う形（「夜勤は佐藤さんが10日まで、山本さんが11日から」「夜勤は10日まで佐藤さん、11日から山本さん」）と、後ろの人とまとめて言う形（「佐藤さんは28日以降、山本さんは29日以降休み」）
            val on = "[\\d日月/とやか・、,\\s　$OPENED_R$OPENED_ON$OPENED_TO$OPENED_END]+(?:(?:(?:以降|以後|から|まで|以前)[はでに]?|[はでに])$gap)?"
            val told = "(?:${shiftWords.sortedByDescending { it.length }.joinToString("|", transform = Regex::escape)})"
            val people = "(?:(?:$who(?:\\s*[はがもの])?$on)*$who(?:\\s*[はがもの])?|(?:$on$who(?:\\s*(?:が|で(?!す)|です))?$gap)+)[\\s　]*$"
            val perPerson = Regex("$told(?:の?希望)?[はがをも]$gap$people")
            val perTitle = Regex("^[\\s　]*[おご]?$told(?:の?希望)?[、,:：\\s　]+$people")   // 「休み希望：佐藤さん28日以降、山本さん3日まで」
            val together = Regex("^[\\s　]*[はがもに]?$gap$who(?:\\s*[はがもの])?$gap[$OPENED_ON$OPENED_TO]")
            val onDay = Regex("[月火水木金土日][曜$KEPT_DOW]|土日|週末|平日|毎週|[\uF000-\uF8F0$OPENED_W$OPENED_ALL]")
            // 頼みとして言い切っていない話（打ち消し・できる話・弱い話）
            val notAsked = Regex("なし|無し|ない|ません|不可|以外|禁止|避け|外し|NG|ＮＧ|[×✕]|でき|出来|可能|可(?!愛)|大丈夫|OK|ＯＫ|入れ(?:ます|る|そう)|でも|かも|予定が|だった|でした")
            val onDayEnd = Regex("(?:[月火水木金土日][曜$KEPT_DOW]日?|土日|週末|平日|[\\uF000-\\uF8F0$OPENED_END])(?:は|の|に|も|が|だけ|[、,\\s　])*$")
            // 「夜勤は20日までその後は日勤」「夜勤は20日までで日勤は21日から」: 端の話はここまで
            val onward = Regex("それ(?:まで|以[降後])|その(?:後|あと)|あと(?=は)|$told[はがを][^。、,]*?\\d")
            fun tied(x: String) = onDayEnd.find(x)?.let { it.value[0] != OPENED_END || x[x.lastIndexOfAny(charArrayOf(OPENED_W, OPENED_ALL, OPENED_R))] != OPENED_R } == true
            fun named(x: String) = unguard(x).let { u -> staffWords.any { it in u } }
            fun headOf(from: Int) = s.substring(maxOf(sentence(from).first, s.lastIndexOfAny(charArrayOf('、', ','), from) + 1), from)
            // 「15日まで日勤、それ以降は夜勤」の「それ以降」＝言い終えた端の次の日から（間に別の日・曜日があれば、どの日からかが決まらない＝そのまま）
            val edges = (said + Regex("(?:それ(?:以降|以後|より\\s*(?:後|あと|先))|その(?:後|あと)|(?<=[、,。\\s　])以[降後])|それから(?!も)|(?<=[、,。\\s　で])あと(?=\\s*は)|(それ(?:まで|以前|より\\s*(?:前|まえ)))").findAll(s).mapNotNull { m ->
                val back = m.groupValues[1].isNotEmpty()
                val end = s.lastIndexOf(OPENED_END, m.range.first); val last = said.lastOrNull { it.to <= m.range.first }
                val (to, day) = if (last != null && last.to > end) (last.to to last.day).takeIf { last.on == back } ?: return@mapNotNull null
                    else (end + 1) to (s.substring(0, maxOf(end, 0)).takeIf { it.getOrNull(it.lastIndexOfAny(charArrayOf(OPENED_W, OPENED_ALL, OPENED_R))) == OPENED_R }?.let { byLabel[if (back) it.substring(it.lastIndexOf(OPENED_R) + 1).substringBefore('、') else it.substringAfterLast('、')] } ?: return@mapNotNull null)
                val next = if (back) day - 1 else day + 1
                val between = s.substring(to, m.range.first)
                Edge(m.range.first, m.range.last + 1, next, !back, next = true).takeIf { between.none { it.isDigit() } && between.count { it == '。' } < 2 && onDay.find(between) == null && next in days.indices && (says(between) || (last != null && shiftFirst(headOf(last.from)))) }
            }).sortedBy { it.from }
            // 端として読めなかった始まりの日（「24日のイブから25日のクリスマスまで」「16日より20日まで」「16から20まで」）
            val begun = Regex("\\d{1,2}(?:日[^。、,\\d]{0,12}?)?(?:から|より)(?![^。]*(?:から|より))")
            for ((n, e) in edges.withIndex().reversed()) {
                val (a, b) = sentence(e.from, e.to)
                val head = headOf(e.from)
                // 「5日から3日まで」（範囲に読めない両端）と、曜日に付けた端（「毎週水曜は14日以降休み」「水曜の休みは20日まで」）は、そのまま
                if ((!e.next && edges.getOrNull(n - 1)?.to == e.from) || edges.getOrNull(n + 1)?.let { it.from == e.to && !it.next } == true || tied(s.substring(a, e.from).let { x -> if (shiftFirst(x)) x.substring(0, x.lastIndexOf(shiftWords.filter { unguard(x).trimEnd().dropLast(1).trimEnd().removeSuffix("希望").removeSuffix("の").endsWith(it) }.maxBy { it.length })) else x })) continue
                // すぐ後ろの、シフトから始まる区切り（助詞・「ずっと」・名前・短い理由ははさんでよい）。シフトを先に言った形（「夜勤は20日まで」「休みは28日以降で」）は、後ろにシフトの無い区切り
                val bare = unguard(s.substring(e.to, b)).takeWhile { it != '、' && it != ',' }.let { t -> listOf(onDay, onward).mapNotNull { it.find(t)?.range?.first }.minOrNull()?.let { t.substring(0, it) } ?: t }.takeIf { t -> shiftWords.none { it in t } }
                val pre = unguard(s.substring(a, e.from))
                val rest = if (together.containsMatchIn(s.substring(e.to, b))) "" else if (shiftFirst(head) || perPerson.containsMatchIn(pre)) bare ?: continue
                    else bare?.takeIf { perTitle.containsMatchIn(pre) } ?: onLead.asSequence().mapNotNull { it.find(s.substring(e.to, b)) }.map { unguard(s.substring(e.to + it.range.last + 1, b)) }.firstOrNull { r -> shiftWords.any { r.startsWith(it) && (it.length > 1 || r.getOrNull(1) !in '\u4E00'..'\u9FFF' || r[1] in "希望") } }?.takeWhile { it != '、' && it != ',' } ?: continue
                if (reasonEnd.containsMatchIn(rest) || notAsked.containsMatchIn(rest)) continue
                fun same(a: Edge, b: Edge) = !named(s.substring(a.to, b.from))
                // 「16日から旅行で18日まで休み」は、間に言葉をはさんだ 1 つの範囲
                val since = if (e.on) null else edges.take(n).lastOrNull { it.on && !it.next && it.day <= e.day && it.from >= a && same(it, e) }
                val head2 = if (e.on || since != null) null else begun.find(s.substring(a, e.from))?.takeIf { m -> !named(s.substring(a + m.range.last + 1, e.from)) }
                // 「9日朝から12日まで」は、間に言葉をはさんだ 1 つの範囲。読めなければ開かない
                val first = head2?.let { m -> m.value.takeIf { '日' in it }?.let { at(null, it.substringBefore('日').toInt()) }?.takeIf { it < e.day } }
                if (head2 != null && first == null) continue
                val js = if (first != null) (first..e.day).toList() else if (since != null) (since.day..e.day).toList() else if (e.on) (e.day until (edges.drop(n + 1).firstOrNull { it.on && it.day > e.day && same(e, it) }?.day ?: days.size)).toList()
                    else ((edges.take(n).lastOrNull { !it.on && it.day < e.day && same(it, e) }?.day ?: -1) + 1..e.day).toList()
                if (js.size > 1 || e.next) s = s.substring(0, e.from) + (if (edges.getOrNull(n - 1)?.to == e.from) "、" else "") + listed(js, if (e.on) OPENED_ON else if (since != null || first != null) OPENED_R else OPENED_TO) + (if (onDay.find(s.substring(e.to))?.range?.first == 0) "、" else "") + s.substring(e.to)
            }
            // 「20日までに1日休み」「15日までに夜勤を1回」: 20 日の希望ではなく、その日までのどこか＝1 日から並べた日のうちから選ぶ話（[AiSentence.Pool]）。書類の締め切り（「20日までに希望を出します」）は開かない
            val inTime = Regex("^$gap$soft(?:$who(?:\\s*[はがもをの])?$gap)?$soft(?:あと)?(?:\\d{1,2}(?:日間?|回)(?:は|だけ|ほど|くらい|ぐらい|の|を)?$gap)?[おご]?")
            s = Regex("$sinceDate(?:までに(?!し|す|お願い)|までの(?:間|あいだ|どこか|うち|中|なか)[にで]?)(?:あと(?=\\d))?").replace(s) { m ->
                val g = m.groupValues; val pre = s.substring(0, m.range.first)
                val j = if (g[3].isNotEmpty()) at(g[3].toInt(), g[4].toInt()) else at(g[1].toIntOrNull(), g[2].toInt())
                val rest = s.substring(m.range.last + 1, sentence(m.range.first, m.range.last + 1).second).let { t -> inTime.find(t)?.let { unguard(t.substring(it.range.last + 1)) }.orEmpty() }
                if (j == null || j < 1 || pre.count(::opening) != pre.count { it == OPENED_END } || Regex("\\d日?\\s*(?:と|、|,|・|や|か|または|もしくは|$to)\\s*$").containsMatchIn(pre) ||
                    shiftWords.none { rest.startsWith(it) && matchShift(st, it) != null } || notAsked.containsMatchIn(rest.takeWhile { it != '、' && it != ',' }) || Regex("^[^。、,]*?(?:希望[をはの]?(?:出|提出|伝|連絡)|提出|返事|連絡|終わ|終え|済ま)").containsMatchIn(rest)) m.value
                else listed((0..j).toList(), OPENED_R) + "のうち"
            }
        }
        s = resolveWeeks(st, s).replace(KEPT_DOW, '曜')
        held.forEachIndexed { n, v -> s = s.replace(('\uF000' + n).toString(), v) }
        return unguard(s)
    }

    /** 週の言い方は AI に数えさせず先に日付へ: 月曜始まり・1 日を含む週を第 1 週（「第三週」「第3週」→「12/15〜12/21」）。 */
    fun resolveWeeks(st: MagiState, text: String): String {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return text
        val kanji = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6)
        return Regex("第\\s*([1-6１-６一二三四五六])\\s*週").replace(text) { m ->
            val c = m.groupValues[1][0]
            val n = kanji[c] ?: Normalizer.normalize(c.toString(), Normalizer.Form.NFKC).toIntOrNull() ?: return@replace m.value
            val days = (0 until st.dayCount).filter { j -> weekOf(start, j) == n }
            if (days.isEmpty()) m.value
            else "${DayText.short(st.startDate, days.first()).substringBefore('(')}〜${DayText.short(st.startDate, days.last()).substringBefore('(')}"
        }
    }

    /** 期間の日 [j] が何週目か（月曜始まり、1 日を含む週＝1）。 */
    internal fun weekOf(start: java.time.LocalDate, j: Int): Int {
        val firstMon = start.dayOfWeek.value - 1   // 月=0 … 日=6
        return (j + firstMon) / 7 + 1
    }

    fun queryPrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表の質問を読み取る係です。次の質問を、1行だけ「探す|対象|開始日|終了日|除くシフト記号」の形で出力してください。")
        append("対象はグループ名か職員名、全員なら「全員」。日は「12/15」の形。除くシフト記号は「、」で区切ります。質問に無い欄は ? と書きます（除くシフトが無ければ空欄）。説明は書かないでください。\n")
        append("グループ: ").append(st.groups.joinToString(", ") { if (it.kigou.isNotBlank() && it.kigou != it.name) "${it.name}（${it.kigou}）" else it.name }).append('\n')
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("期間: ").append(st.startDate).append("〜").append(st.endDate).append('\n')
        append("質問: ").append(resolveDays(st, text).take(MAX_INPUT_CHARS)).append('\n')
    }

    /** グループの照合: 名前そのまま（札の値）→ 名前 → 記号（全角・半角を寄せて）。 */
    internal fun matchGroup(st: MagiState, raw: String): Int? {
        val plain = raw.trim()
        if (plain.isNotEmpty()) st.groups.indexOfFirst { it.name.trim() == plain }.takeIf { it >= 0 }?.let { return it }
        val q = norm(raw).removeSuffix("グループ")
        if (q.isEmpty()) return null
        st.groups.indexOfFirst { norm(it.name) == q || norm(it.name).removeSuffix("グループ") == q }.takeIf { it >= 0 }?.let { return it }
        return st.groups.indexOfFirst { it.kigou.isNotBlank() && norm(it.kigou) == q }.takeIf { it >= 0 }
    }

    /** 「日を探す」の読み取り（items は 0〜1 件）。AI が形を書けなかったときも対象から 1 問ずつ聞き返す。 */
    fun parseQuery(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<DayQuery> = query(st, aiOutput, heard?.unexpanded())

    /** 「日を探す」の対象に並べた人・グループ（「佐藤さん、山本さん」）。どれか 1 つでも読めなければ [who] そのまま（1 つの対象として読む）。 */
    private fun targets(st: MagiState, who: String): List<String> = who.split(Regex("[、,，・]")).map { it.trim() }.filter { it.isNotEmpty() }
        .takeIf { ws -> ws.size > 1 && ws.all { matchGroup(st, it) != null || matchStaff(st, it) != null } } ?: listOf(who)

    private fun query(st: MagiState, aiOutput: String, heard: Heard?): Parsed<DayQuery> {
        // AI が書いた案内・確かめ済みの印は受けない（[RuleReading.take] と同じ）
        val written = aiOutput.lines().map { it.trim() }
        if (heard?.check == false) written.firstNotNullOfOrNull(::noteOf)?.let { return Parsed(emptyList(), listOf(it)) }
        val done = when (heard?.check) { null -> null; true -> ""; else -> written.firstNotNullOfOrNull { MARK.find(it) }?.groupValues?.get(1) }
        val line0 = written.map { MARK.replace(it, "") }.firstOrNull { l -> cells(l)?.firstOrNull() == "探す" } ?: "探す|?|?|?|"
        val c = pad(cells(line0, parenNames(st), twinNames(st))!!, 5).toMutableList()
        unground(c, 1, heard) { v ->
            fun one(w: String) = matchGroup(st, w)?.let { heard!!.group(st, it) } ?: matchStaff(st, w)?.let { heard!!.staff(st, it) && !heard.said.excluded(it) }
            if (norm(v) == norm("全員")) heard!!.everyone() else targets(st, v).let { ws -> if (ws.size > 1) ws.all { one(it) == true } else one(v) }
        }
        // 範囲を言った文（「12/8〜12/14で」）の開始日・終了日は、その範囲の両端だけ（中の日を両端にした行は、聞き返す）
        unground(c, 2, heard) { v -> matchDay(st, v)?.let { heard!!.edge(st, it, first = true) } }
        unground(c, 3, heard) { v -> matchDay(st, v)?.let { heard!!.edge(st, it, first = false, from = matchDay(st, c[2])) } }
        unground(c, 4, heard) { v -> splitShifts(st, v).map { matchShift(st, it) }.takeIf { l -> l.none { it == null } }?.all { heard!!.shift(st, it!!) } }
        val line = c.joinToString("|")
        fun no(reason: String, ask: Ask?) = Parsed<DayQuery>(emptyList(), listOf(excludedLast(guide(Rejected(line, reason, c, ask), heard), heard, st)))
        val who = c[1]
        val many = targets(st, who)
        val g = if (many.size > 1) null else matchGroup(st, who)
        val i = if (many.size > 1) null else matchStaff(st, who)
        if (done != null) {
            val ex = splitShifts(st, c[4]).mapNotNull { matchShift(st, it) }.toSet()
            fun members(x: Int) = st.staff.indices.filter { st.staff[it].groupIdx == x }.toSet()
            val all = if (many.size > 1) many.flatMap { w -> matchGroup(st, w)?.let(::members) ?: setOf(matchStaff(st, w)!!) }.toSet() else i?.let { setOf(it) } ?: g?.let(::members)
            AiMeaning.search(st, heard!!, c, line, all, g, ex, done, if (many.size > 1) many.map { w -> matchGroup(st, w)?.let { st.groups[it].name } ?: st.staff[matchStaff(st, w)!!].name } else emptyList())?.let { return Parsed(emptyList(), listOf(it)) }
            if (c[4].isBlank() && 'x' !in done && AiMeaning.openSearch(heard)) return no("除くシフトが文にありません（この入口が探すのは「○○以外にできる日」です）", shiftsAsk(st, 4, "どのシフト以外にできる日を探しますか？（複数可）"))
        }
        val staff: List<Int>; val label: String
        when {
            many.size > 1 -> { staff = many.flatMap { w -> matchGroup(st, w)?.let { x -> st.staff.indices.filter { st.staff[it].groupIdx == x } } ?: listOf(matchStaff(st, w)!!) }.distinct().sorted(); label = many.joinToString("・") { w -> matchGroup(st, w)?.let { st.groups[it].name } ?: st.staff[matchStaff(st, w)!!].name } }
            norm(who) == norm("全員") -> { staff = st.staff.indices.toList(); label = "全員" }
            g != null -> { staff = st.staff.indices.filter { st.staff[it].groupIdx == g }; label = "${st.groups[g].name}グループ" }
            i != null -> { staff = listOf(i); label = st.staff[i].name }
            sameNamed(st, who) -> return no(SAME_NAME, null)
            else -> return no(if (who == "?") "対象が文にありません" else "対象「$who」がグループにも職員にも見つかりません", Ask(1, "誰について探しますか？", AskType.CHOICE,
                listOf(Option("全員", "全員")) + st.groups.map { Option("${it.name}グループ", it.name) } + staffOptions(st, if (who == "?") heard?.text.orEmpty() else who)))
        }
        if (staff.isEmpty()) return no("$label に職員がいません", null)
        // 範囲を言った文では、その範囲の端を札にする（開いた中の日を並べない）
        fun edgeAsk(slot: Int, q: String, first: Boolean): Ask = dayAsk(st, slot, q).let { a ->
            val ends = heard?.spans.orEmpty().mapNotNull { dateOf(st, if (first) it.first else it.second)?.dayOfMonth }.distinct().filter { it in a.min..a.max }.take(4)
            if (a.type != AskType.NUMBER || ends.isEmpty()) a else a.copy(options = ends.map { Option("$it${a.unit}", "$it") })
        }
        val from = matchDay(st, c[2]) ?: return no(if (c[2] == "?") missing("開始日", c[2]) else "開始日「${c[2]}」が期間にありません", edgeAsk(2, "いつから探しますか？", first = true))
        val to = matchDay(st, c[3]) ?: return no(if (c[3] == "?") missing("終了日", c[3]) else "終了日「${c[3]}」が期間にありません", edgeAsk(3, "いつまで探しますか？", first = false))
        if (to < from) return no("終了日が開始日より前です", dayAsk(st, 3, "いつまで探しますか？（${DayText.short(st.startDate, from)} 以降）"))
        val exIdx = splitShifts(st, c[4]).map { matchShift(st, it) ?: return no(missing("除くシフト", it), shiftsAsk(st, 4, "どのシフト以外にしたいですか？（複数可）")) }.toSet()
        return Parsed(listOf(DayQuery(label, staff, from..to, exIdx)), emptyList())
    }

    /** 読み取った行の 1 欄を手で直す入口（3.727.154）: [label] は札の文言（「職員」「日」…）、[r] はその欄の問いを持つ行。 */
    data class Edit(val label: String, val r: Rejected)

    private fun edit(label: String, cells: List<String>, ask: Ask) = Edit(label, Rejected(cells.joinToString("|"), "「$label」を直します", cells, ask, confirmed = true))
    private fun md(st: MagiState, j: Int) = DayText.short(st.startDate, j).substringBefore('(')

    /** 希望 1 行の直せる欄（職員・日・シフト）。答えると同じ読み取りに通し直して、元の行と置き換える。 */
    fun wishEdits(st: MagiState, w: WishDraft): List<Edit> {
        val c = listOf(st.staff[w.staff].name, md(st, w.day), st.shifts[w.shift].kigou)
        return listOf(edit("職員", c, staffAsk(st, 0, c[0])), edit("日", c, dayAsk(st, 1, "何日ですか？")), edit("シフト", c, shiftAsk(st, 2, "どのシフトですか？")))
    }

    /** ルール 1 行の直せる欄。 */
    fun ruleEdits(st: MagiState, r: RuleDraft): List<Edit> = when (r) {
        is RuleDraft.Forbidden -> seqEdits(st, if (r.weak) "回避" else "禁止", r.kigou)
        is RuleDraft.Wanted -> seqEdits(st, "守る", r.kigou)
        is RuleDraft.Gap -> { val c = listOf("間隔", r.kigou, "${r.days}"); listOf(edit("シフト", c, shiftAsk(st, 1, "どのシフトの間隔ですか？")), edit("日数", c, AiMeaning.gapAsk(st, 2, r.kigou))) }
        is RuleDraft.Period -> { val c = listOf("期間", "${r.days}", r.kigou, "${r.min}"); listOf(
            edit("日数", c, Ask(1, "何日の中で数えますか？", AskType.NUMBER, min = 1, max = st.dayCount, unit = "日")),
            edit("シフト", c, shiftAsk(st, 2, "どのシフトを数えますか？")),
            edit("最低回数", c, Ask(3, "${r.days} 日の中に何回以上？", AskType.NUMBER, min = 1, max = r.days, unit = "回"))) }
        // 言った側だけを持ち回る（今の設定で埋めた側を、職員・シフトを直した先へ持ち越さない）
        is RuleDraft.StaffRange -> { val c = listOf("回数", st.staff[r.staff].name, st.shifts[r.shift].kigou, r.saidLo, r.saidHi); listOf(
            edit("職員", c, staffAsk(st, 1, c[1])), edit("シフト", c, shiftAsk(st, 2, "どのシフトの回数ですか？")),
            edit("下限", c, Ask(3, "月に何回以上ですか？（下限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回")),
            edit("上限", c, Ask(4, "月に何回までですか？（上限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回"))) }
        is RuleDraft.FreeDay -> { val c = listOf("以外", st.groups[r.group].name, r.period, r.kigou.joinToString("、"), "${r.min}"); listOf(
            edit("種類", c, kindAsk()), edit("グループ", c, Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) })),
            edit("期間", c, periodAsk(st, 2)), edit("シフト", c, shiftsAsk(st, 3, "どのシフト以外にしますか？（複数可）")),
            edit("最低日数", c, Ask(4, "${r.period} ごとに何日以上？", AskType.NUMBER, min = 1, max = 31, unit = "日"))) }
        is RuleDraft.AllHands -> { val c = listOf("全員", st.groups[r.group].name, r.period, r.kigou.joinToString("、"), "${r.days}"); listOf(
            edit("種類", c, kindAsk()), edit("グループ", c, Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) })),
            edit("期間", c, periodAsk(st, 2)), edit("シフト", c, shiftsAsk(st, 3, "出勤に数えないシフトは？（複数可）")),
            edit("日数", c, Ask(4, "${r.period} に全員がそろう日を何日以上？", AskType.NUMBER, min = 1, max = 31, unit = "日"))) }
    }

    /** 並びの直せる欄。3 種類は欄が同じ＝種類（強さ・向き）だけも入れ替えられる。 */
    private fun seqEdits(st: MagiState, word: String, kigou: List<String>): List<Edit> { val c = listOf(word) + kigou
        return listOf(edit("種類", c, Ask(0, "どの種類の並びですか？", AskType.CHOICE, AiSequence.KINDS.map { Option("${AiSequence.title(it)}（${if (it == "禁止") "必ず守る" else "できるだけ守る"}）", it) }))) +
            kigou.indices.map { i -> edit("${i + 1}日目", c, shiftAsk(st, i + 1, "並びの ${i + 1} 日目のシフトは？")) } }

    /** 「指定シフト以外の日」と「全員がそろう日」は欄が同じ＝種類だけを入れ替えられる。 */
    private fun kindAsk() = Ask(0, "どちらの決まりですか？", AskType.CHOICE,
        listOf(Option("各職員ばらばらの日でよい（指定シフト以外の日）", "以外"), Option("全員が同じ日にそろう（全員がそろう日）", "全員")))

    /** 聞き返しの答え [value] を欄に入れた行（同じ読み取りへ通し直す）。行そのものを選ぶ問い（[WHOLE]）は、選んだ札の行（いくつも選ぶ問いは「、」でつないで来る）。 */
    fun fill(r: Rejected, value: String): String {
        val slot = r.ask?.slot ?: return r.line
        if (slot == WHOLE) return if (r.ask.type == AskType.MULTI) value.replace("、$CONFIRMED", "\n$CONFIRMED") else value
        val c = r.cells.orEmpty().toMutableList()
        while (c.size <= slot) c += ""
        c[slot] = value
        return (if (r.confirmed) "$CONFIRMED|" else "") + c.joinToString("|")
    }

    /** ［直す］の問いの答え [value] のあと、元の行を一覧から外すか: 答えが通って置き換わった（[p]）か、登録しない札（案内）を選んだ。 */
    internal fun dropsOld(p: Parsed<*>?, value: String): Boolean = p != null && (p.items.isNotEmpty() || value.startsWith("$NOTE|"))

    /** 足りない欄を ? で埋める（AI が欄を落としても「形が違います」で捨てずに聞き返す）。 */
    private fun pad(c: List<String>, n: Int): List<String> = if (c.size >= n) c else c + List(n - c.size) { "?" }

    /** シフトを並べた欄を切る。欄の全体か「、」で切った片が記号そのもの（札の値。「日/夜」「／」）なら、その中では切らない。 */
    internal fun splitShifts(st: MagiState, raw: String): List<String> {
        fun symbol(s: String) = s.isNotBlank() && st.shifts.any { halfWidth(it.kigou) == halfWidth(s) }
        return if (symbol(raw)) listOf(raw.trim()) else raw.split('、').flatMap { p -> if (symbol(p)) listOf(p.trim()) else p.split(Regex("[,，/・\\s]+")).filter { it.isNotBlank() } }
    }

    /** 職員の札の並び: 書かれた名前と同じ字が多い人を先に（同じなら名簿の順）。 */
    internal fun rankedStaff(st: MagiState, raw: String): List<Int> {
        val q = norm(raw).removeSuffix("さん").toSet()
        return st.staff.indices.sortedByDescending { i -> norm(st.staff[i].name).toSet().count { it in q } }
    }

    private fun staffAsk(st: MagiState, slot: Int, raw: String) =
        Ask(slot, "どの職員ですか？", AskType.CHOICE, staffOptions(st, raw))
    /** 職員の札。まったく同じ名前の人は、札を押しても決められないので出さない（[sameNamed]）。 */
    private fun staffOptions(st: MagiState, raw: String) = rankedStaff(st, raw).filter { i -> st.staff.count { it.name.trim() == st.staff[i].name.trim() } == 1 }.map { Option(st.staff[it].name, st.staff[it].name) }

    private fun shiftOptions(st: MagiState) = st.shifts.map { Option(if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou, it.kigou) }
    private fun shiftAsk(st: MagiState, slot: Int, q: String) = Ask(slot, q, AskType.CHOICE, shiftOptions(st))
    private fun shiftsAsk(st: MagiState, slot: Int, q: String) = Ask(slot, q, AskType.MULTI, shiftOptions(st))

    /** 日の聞き返し: 期間が 1 か月の中なら日にちの数、月をまたぐなら日の札（値は「12/3」）。 */
    internal fun dayAsk(st: MagiState, slot: Int, q: String): Ask {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val last = start?.plusDays((st.dayCount - 1).toLong())
        return if (start != null && last != null && start.monthValue == last.monthValue && start.year == last.year)
            Ask(slot, q, AskType.NUMBER, min = start.dayOfMonth, max = last.dayOfMonth, unit = "日", of = NumberOf.DAY)
        else Ask(slot, q, AskType.CHOICE, (0 until st.dayCount).map { j ->
            Option(DayText.full(st.startDate, j), DayText.short(st.startDate, j))
        })
    }

    private fun periodAsk(st: MagiState, slot: Int, h: Heard? = null): Ask {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val weeks = if (start == null) 0 else weekOf(start, st.dayCount - 1)
        // 文で言った日付の範囲は先頭の札に（AI が別の範囲を書いた行を、文の範囲で直せる）。週の言い方で言った範囲は週の札がある
        val said = h?.spans.orEmpty().map { (a, b) -> "${md(st, a)}〜${md(st, b)}" }.filter { it !in h?.weeks.orEmpty() }.take(2).map { Option(it, it) }
        return Ask(slot, "どの期間ごとに数えますか？", AskType.CHOICE, said + listOf(Option("毎週", "毎週")) + (1..weeks).map { Option("第${it}週", "第${it}週") })
    }

    private fun excludeText(st: MagiState, q: DayQuery) = if (q.exclude.isEmpty()) "どのシフトでも" else q.exclude.sorted().joinToString("・") { st.shifts[it].kigou } + " 以外"

    fun describe(st: MagiState, q: DayQuery): String =
        "${q.label}・${DayText.short(st.startDate, q.days.first)}〜${DayText.short(st.startDate, q.days.last)}・" + excludeText(st, q)

    /** 上位 [top] 日を文に（読むだけ）。全員が指定以外にできる日が無ければ、いちばん多くできる日を出す。見出しの主語は探した相手（1 人・グループ・全員）。 */
    fun describeDays(st: MagiState, q: DayQuery, results: List<com.magi.app.v6.DayFinder.DayResult>, top: Int = 3): String = buildString {
        if (results.isEmpty()) { append("期間に日がありません"); return@buildString }
        val all = results.filter { it.ok == q.staff.size }
        val one = q.staff.size == 1
        val whom = when { q.label == "全員" -> "全員を"; st.staff.none { it.name == q.label } -> "${q.label}の全員を"; else -> "${q.label}さんを" }
        append(when {
            all.isNotEmpty() -> "$whom ${excludeText(st, q)} にできる日: ${all.size}日\n"
            one -> "$whom ${excludeText(st, q)} にできる日はありません\n"
            else -> "${whom}同時にできる日はありません（最大 ${results.first().ok}/${q.staff.size} 人）\n"
        })
        for (r in results.take(top)) {
            append("・").append(DayText.full(st.startDate, r.day)).append("（").append(r.ok).append('/').append(q.staff.size).append("人）\n")
            for (c in r.cells) {
                val nm = st.staff[c.staff].name
                append("　").append(nm).append(": ").append(when (c.kind) {
                    com.magi.app.v6.DayFinder.Kind.ALREADY -> "すでに ${st.shifts[c.shift].kigou}"
                    com.magi.app.v6.DayFinder.Kind.SWAP -> "${st.staff[c.partner].name}さんと入れ替えて ${st.shifts[c.shift].kigou}（必須は増えない）"
                    com.magi.app.v6.DayFinder.Kind.BLOCKED -> "できない（希望・固定、または入れ替えると必須が増える）"
                }).append('\n')
            }
        }
    }

    /** 個人の回数を入れるときの値: 書かなかった側（空欄）は今の設定を残す（「上限だけ 3」で既存の下限を消さない）。 */
    fun mergeRange(existing: com.magi.app.model.Range?, lo: String, hi: String): Pair<String, String> =
        lo.ifEmpty { existing?.lo.orEmpty() } to hi.ifEmpty { existing?.hi.orEmpty() }

    /** 希望 1 行が今の勤務表の設定とどう当たるか（確認の一覧の添え書きと、最初のチェックに使う）。 */
    private enum class WishFit(val note: String, val enters: Boolean) {
        NEW("", true), REPLACES("", true), SAME("（すでに入っています）", false),
        EXT_DAY("（拡張希望の指定日なので入りません）", false), NOT_ASSIGNED("（担当外のシフト）", false),
    }

    private fun fit(st: MagiState, w: WishDraft): WishFit {
        val now = st.wishes["${w.staff},${w.day}"]
        return when {
            com.magi.app.v6.ExtWishRules.wishBlockedBy(st, w.staff, w.day) != null -> WishFit.EXT_DAY
            now == w.shift -> WishFit.SAME
            st.groupShift.getOrNull(st.staff[w.staff].groupIdx)?.getOrNull(w.shift) != 1 -> WishFit.NOT_ASSIGNED
            now != null -> WishFit.REPLACES
            else -> WishFit.NEW
        }
    }

    /** 確認の一覧で最初からチェックを付けるか: 入らない行（拡張希望の指定日・すでに同じ希望）と担当外のシフトは外しておく。 */
    fun preselect(st: MagiState, w: WishDraft): Boolean = fit(st, w).enters

    /** 同じ行がすでにあるルール（入れても変わらない行）は最初のチェックを外しておく。 */
    fun preselect(st: MagiState, r: RuleDraft): Boolean = existing(st, r) == null

    /** 確認画面の 1 行（日本語）。今の設定と当たる行には、どうなるかを添える。 */
    fun describe(st: MagiState, w: WishDraft): String {
        val f = fit(st, w)
        val note = if (f == WishFit.REPLACES) "（今の希望 ${st.shifts.getOrNull(st.wishes["${w.staff},${w.day}"] ?: -1)?.kigou ?: "?"} を置き換えます）" else f.note
        return "${st.staff[w.staff].name}　${DayText.full(st.startDate, w.day)}　${st.shifts[w.shift].kigou}" + note + (listOf(FILLED, FILLED_STAFF).firstOrNull { w.line.endsWith(it) } ?: "")
    }

    /** 除くシフトの記号を、シフトの一覧の順に（手で足すときと同じ並び。一覧に無い記号は後ろへ）。 */
    private fun inShiftOrder(st: MagiState, kigou: List<String>): List<String> = kigou.distinct().sortedBy { k -> st.shifts.indexOfFirst { it.kigou == k }.let { if (it < 0) Int.MAX_VALUE else it } }

    /** ルール [r] と同じ行がすでにあれば、その添え書き。 */
    private fun existing(st: MagiState, r: RuleDraft): String? {
        val view = constraintsViewOf(st)
        fun same(family: String, values: List<String>) = if (view.rowDuplicate(family, values)) "（同じ行がすでにあります）" else null
        return when (r) {
            is RuleDraft.Sequence -> view.duplicateOf(r.family, r.kigou)?.let { "（「$it」に同じ並びがあります）" }
            is RuleDraft.Gap -> same("consGap", listOf(r.kigou, "${r.days}"))
            is RuleDraft.Period -> same("cons1", listOf("${r.days}", r.kigou, "${r.min}"))
            is RuleDraft.StaffRange -> st.staffRange["${r.staff},${r.shift}"]?.let { now -> if (now.lo.trim() == r.lo && now.hi.trim() == r.hi) "（今の設定と同じです）" else null }
            is RuleDraft.FreeDay -> same("consFreeDay", listOf(st.groups[r.group].kigou, inShiftOrder(st, r.kigou).joinToString("・"), r.period, "${r.min}"))
            is RuleDraft.AllHands -> same("consAllHands", listOf(st.groups[r.group].kigou, inShiftOrder(st, r.kigou).joinToString("・"), r.period, "${r.days}"))
        }
    }

    /** 今ある決まりと両立しない行の添え書き（入れることはできる）: 先頭のシフトが同じで続きの違う「守るとよい並び」・禁止の並びを含む並び・同じシフトの別の間隔。 */
    private fun clash(st: MagiState, r: RuleDraft): String? = when (r) {
        is RuleDraft.Wanted -> {
            fun has(p: List<String>, q: List<String>) = q.size in 2..p.size && (0..p.size - q.size).any { p.subList(it, it + q.size) == q }
            val bans = st.cons3n.map { normalizeSeq(it.pattern) }.filter { has(r.kigou, it) }
            val wants = (st.cons3 + st.cons3m).map { normalizeSeq(it.pattern) }.filter { p -> p.size > 1 && r.kigou.size > 1 && p[0] == r.kigou[0] && p.zip(r.kigou).any { (a, b) -> a != b } }
            if (bans.isNotEmpty()) "（「禁止の並び」の ${bans[0].joinToString("→")} と両立しません）"
            else if (wants.isNotEmpty()) "（今ある ${wants[0].joinToString("→")} と、どちらかは守れません）" else null
        }
        is RuleDraft.Forbidden -> (st.cons3 + st.cons3m).map { normalizeSeq(it.pattern) }.firstOrNull { p -> p.size > r.kigou.size && (0..p.size - r.kigou.size).any { p.subList(it, it + r.kigou.size) == r.kigou } }
            ?.let { "（今ある「守るとよい並び」の ${it.joinToString("→")} と両立しません）" }
        is RuleDraft.Gap -> st.consGap.firstOrNull { it.shiftKigou == r.kigou && it.days.trim().toIntOrNull() != r.days }?.let { "（今ある「次まで ${it.days.trim()} 日以上」も残ります。長いほうが効きます）" }
        else -> null
    }

    /** 確認画面の 1 行: どの決まりとして・どの強さで入るか（「必ず守る」は破れない条件、「できるだけ守る」は破れることがある条件）。 */
    fun describe(st: MagiState, r: RuleDraft): String = when (r) {
        is RuleDraft.Forbidden -> (if (r.weak) "回避の並び（できるだけ守る）: " else "禁止の並び（必ず守る）: ") + when {
            r.kigou.distinct().size == 1 -> "${r.kigou[0]} を ${r.kigou.size} 日続けて入れない（続けられるのは ${r.kigou.size - 1} 日まで）"
            r.kigou.size == 2 -> "${r.kigou[0]} の次の日に ${r.kigou[1]} を入れない"
            else -> "${r.kigou.joinToString("→")} と続けて入れない"
        }
        is RuleDraft.Wanted -> "守るとよい並び（できるだけ守る）: " + when {
            r.kigou.distinct().size == 1 -> "${r.kigou[0]} を続けるなら ${r.kigou.size} 日以上"
            r.kigou.size == 2 -> "${r.kigou[0]} の次の日は ${r.kigou[1]}"
            else -> "${r.kigou.joinToString("→")} の順（${r.kigou[0]} を入れた日ごとに、続きもこの順）"
        }
        is RuleDraft.Gap -> "シフトの間隔（できるだけ守る）: ${r.kigou} は次まで ${r.days} 日以上空ける（${AiMeaning.gapText(r.days)}。続けて入れた日は、ひとかたまり）"
        is RuleDraft.Period -> "期間の制約（できるだけ守る）: ${r.days} 日の中に ${r.kigou} を ${r.min} 回以上" +
            (if (r.min == 1 && r.days >= 2 && st.shifts.any { it.kigou == r.kigou && it.role == ShiftRole.Rest }) "（＝${r.days - 1} 連勤まで）" else "")
        is RuleDraft.StaffRange -> "個人の回数（できるだけ守る）: ${st.staff[r.staff].name} の ${st.shifts[r.shift].kigou} を月に ${r.lo.ifEmpty { "－" }}〜${r.hi.ifEmpty { "－" }} 回" +
            (st.staffRange["${r.staff},${r.shift}"]?.takeIf { it.lo.trim() != r.lo || it.hi.trim() != r.hi }?.let { "（今は ${it.lo.ifBlank { "－" }}〜${it.hi.ifBlank { "－" }} 回）" } ?: "")
        is RuleDraft.FreeDay -> "指定シフト以外の日（できるだけ守る）: ${st.groups[r.group].name} の各職員を ${r.period} に ${r.kigou.joinToString("・")} 以外 ${r.min} 日以上"
        is RuleDraft.AllHands -> "全員がそろう日（できるだけ守る）: ${st.groups[r.group].name} の全員が ${r.period} に ${r.kigou.joinToString("・")} 以外の日を ${r.days} 日以上"
    } + (existing(st, r) ?: clash(st, r)).orEmpty()

    /** [applyRules] の結果。件数は入れ先ごと（[seq]＝年間マスターの⑤、[head]＝④、[count]＝③）と入れなかった理由ごと（[skipped]＝同じ行がすでにある、[conflicts]＝下限が上限を超える）。 */
    class Applied(val state: MagiState, val seq: Int, val head: Int, val count: Int, val skipped: Int, val conflicts: Int, val log: List<String>) {
        val added: Int get() = seq + head + count
        /** 入れた後の知らせ（何件・どこへ・入れなかった行）。1 件も入らなければ、その理由。 */
        fun notice(): String {
            val left = listOfNotNull(if (skipped > 0) "同じ行がすでにある ${skipped}件" else null, if (conflicts > 0) "下限が上限を超える ${conflicts}件" else null)
            if (added == 0) return "入れられるルールがありませんでした（${left.joinToString("・").ifEmpty { "選んだ行がありません" }}）"
            val where = listOfNotNull(if (seq > 0) "⑤に ${seq}件" else null, if (head > 0) "④に ${head}件" else null, if (count > 0) "③に ${count}件" else null)
            return "AI で読み取ったルールを ${added}件入れました（年間マスターの${where.joinToString("・")}）" + (if (left.isEmpty()) "" else "。${left.joinToString("・")}は入れていません")
        }
    }

    /** 選んだルールをまとめて入れた状態。同じ行の検査は手で足すときと同じ見方（[ConstraintsView.duplicateOf]・[ConstraintsView.rowDuplicate]）。個人の回数は文で言った側だけをその時点の設定へ重ねる（後の行が前の行の側を消さない）。 */
    fun applyRules(st0: MagiState, items: List<RuleDraft>): Applied {
        var st = st0
        var seq = 0; var head = 0; var count = 0; var skipped = 0; var conflicts = 0
        val log = ArrayList<String>()
        for (r in items) {
            val view = constraintsViewOf(st)
            when (r) {
                is RuleDraft.Sequence -> {
                    val pat = normalizeSeq(r.kigou)
                    if (pat.size < 2 || view.duplicateOf(r.family, pat) != null) { skipped++; continue }
                    val row = C3Row(pat)
                    st = when (r) {
                        is RuleDraft.Forbidden -> if (r.weak) st.copy(cons3mn = st.cons3mn + row) else st.copy(cons3n = st.cons3n + row)
                        is RuleDraft.Wanted -> st.copy(cons3 = st.cons3 + row)
                    }
                    seq++; log += "制約追加(${r.family}): ${pat.joinToString("→")}"
                }
                is RuleDraft.Gap -> {
                    if (consGapInputError("${r.days}", st.dayCount) != null || view.rowDuplicate("consGap", listOf(r.kigou, "${r.days}"))) { skipped++; continue }
                    st = st.copy(consGap = st.consGap + GapRow(r.kigou, "${r.days}")); seq++
                    log += "制約追加(シフトの間隔): ${r.kigou} は次まで${r.days}日以上空ける"
                }
                is RuleDraft.Period -> {
                    if (view.rowDuplicate("cons1", listOf("${r.days}", r.kigou, "${r.min}"))) { skipped++; continue }
                    st = st.copy(cons1 = st.cons1 + C1Row("${r.days}", r.kigou, "${r.min}")); seq++
                    log += "制約追加(連勤/休): ${r.days}日に${r.kigou}${r.min}回以上"
                }
                is RuleDraft.StaffRange -> {
                    val key = "${r.staff},${r.shift}"
                    val now = st.staffRange[key]
                    val (lo, hi) = mergeRange(now, r.saidLo, r.saidHi)
                    when {
                        (lo.isEmpty() && hi.isEmpty()) || (now != null && now.lo.trim() == lo && now.hi.trim() == hi) -> skipped++
                        lo.toIntOrNull() != null && hi.toIntOrNull() != null && lo.toInt() > hi.toInt() -> conflicts++
                        else -> {
                            st = st.copy(staffRange = st.staffRange + (key to Range(lo, hi))); count++
                            log += "個人レンジ: ${st.staff[r.staff].name} ${st.shifts[r.shift].kigou} → ${lo.ifEmpty { "?" }}〜${hi.ifEmpty { "?" }}"
                        }
                    }
                }
                is RuleDraft.FreeDay -> {
                    val g = st.groups[r.group].kigou; val xs = inShiftOrder(st, r.kigou)
                    if (xs.isEmpty() || view.rowDuplicate("consFreeDay", listOf(g, xs.joinToString("・"), r.period, "${r.min}"))) { skipped++; continue }
                    st = st.copy(consFreeDay = st.consFreeDay + FreeDayRow(g, xs, r.period, "${r.min}")); head++
                    log += "制約追加(指定シフト以外の日): $g は ${r.period} に ${xs.joinToString("・")} 以外を${r.min}日以上"
                }
                is RuleDraft.AllHands -> {
                    val g = st.groups[r.group].kigou; val xs = inShiftOrder(st, r.kigou)
                    if (xs.isEmpty() || view.rowDuplicate("consAllHands", listOf(g, xs.joinToString("・"), r.period, "${r.days}"))) { skipped++; continue }
                    st = st.copy(consAllHands = st.consAllHands + AllHandsRow(g, xs, r.period, "${r.days}")); head++
                    log += "制約追加(全員がそろう日): $g の全員が ${r.period} に ${xs.joinToString("・")} 以外の日を${r.days}日以上"
                }
            }
        }
        return Applied(st, seq, head, count, skipped, conflicts, log)
    }

    /** [applyWishes] の結果: 新しい状態と、新しく入れた・置き換えた・すでに同じ・拡張希望の指定日で入らなかった件数。[overlapped]＝同じ人・同じ日の行が重なって、後の行に譲った件数。 */
    class WishesApplied(val state: MagiState, val added: Int, val replaced: Int, val same: Int, val blocked: Int, val overlapped: Int = 0) {
        /** 入れた後の知らせ。1 件も変わらなければ、その理由。 */
        fun notice(): String {
            val left = listOfNotNull(if (same > 0) "すでに入っている ${same}件" else null, if (blocked > 0) "拡張希望の指定日の ${blocked}件" else null,
                if (overlapped > 0) "同じ人・同じ日で重なった前の ${overlapped}件" else null)
            if (added + replaced == 0) return "入れられる希望がありませんでした（${left.joinToString("・").ifEmpty { "選んだ行がありません" }}）"
            return "AI で読み取った希望を ${added + replaced}件入れました" + (if (replaced > 0) "（うち ${replaced}件は今の希望を置き換え）" else "") +
                (if (left.isEmpty()) "" else "。${left.joinToString("・")}は入れていません")
        }
    }

    /** 選んだ希望を入れた状態。期間の外の行は数えない（読み取りの段で落ちている）。 */
    fun applyWishes(st: MagiState, items: List<WishDraft>): WishesApplied {
        val m = st.wishes.toMutableMap()
        var added = 0; var replaced = 0; var same = 0; var blocked = 0
        val valid = items.filter { w -> w.staff in st.staff.indices && w.day in 0 until st.dayCount && w.shift in st.shifts.indices }
        // 同じ人・同じ日の行が 2 つあれば後の行（問いに答えて足した行）だけを入れる。件数は、入れる前の希望と比べて数える
        val last = valid.withIndex().groupBy { it.value.staff to it.value.day }.values.map { it.last() }.sortedBy { it.index }.map { it.value }
        for (w in last) {
            val key = "${w.staff},${w.day}"
            when {
                com.magi.app.v6.ExtWishRules.wishBlockedBy(st, w.staff, w.day) != null -> blocked++
                m[key] == w.shift -> same++
                else -> { if (m.containsKey(key)) replaced++ else added++; m[key] = w.shift }
            }
        }
        return WishesApplied(if (added + replaced == 0) st else st.copy(wishes = m), added, replaced, same, blocked, valid.size - last.size)
    }
}
