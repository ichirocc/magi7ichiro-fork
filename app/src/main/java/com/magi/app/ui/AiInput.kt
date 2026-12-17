package com.magi.app.ui

import com.magi.app.model.MagiState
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
        const val NOT_AVAILABLE = 8
        const val BUSY = 9
        const val REQUEST_TOO_LARGE = 12
        const val NOT_SUPPORTED = 16
        const val BATTERY_QUOTA = 27
        const val BACKGROUND_BLOCKED = 30
        const val NO_DISK_SPACE = 501
        const val NEEDS_SYSTEM_UPDATE = 604
        const val AICORE_INCOMPATIBLE = -101
    }

    /** 生成の失敗 [code]（[GenAiCode]）を、何が起きて次に何をすればよいかの文に。[retryAfterMs] は端末が示した待ち時間。 */
    fun failMessage(code: Int, retryAfterMs: Long? = null): String = when (code) {
        GenAiCode.BUSY -> "AI が混み合っていて答えを返せませんでした。数秒おいてからもう一度押してください"
        GenAiCode.BATTERY_QUOTA -> "このアプリが AI を使える量（電池の割り当て。1 日あたりなど長い期間で決まる）が上限に達しました。${waitText(retryAfterMs)}もう一度押してください"
        GenAiCode.BACKGROUND_BLOCKED -> "アプリが前面に無かったため AI を使えませんでした。画面を開いたままもう一度押してください"
        GenAiCode.REQUEST_TOO_LARGE -> "AI に渡す内容（職員・シフトの一覧を含む）が端末の上限を超えました。文を短くしてください"
        GenAiCode.NO_DISK_SPACE -> "端末の空き容量が足りず、AI を使えません"
        GenAiCode.NEEDS_SYSTEM_UPDATE, GenAiCode.AICORE_INCOMPATIBLE -> "AI を使うには端末のシステム（AICore）の更新が必要です"
        GenAiCode.NOT_AVAILABLE, GenAiCode.NOT_SUPPORTED -> AI_UNAVAILABLE
        else -> "AI の読み取りに失敗しました（コード $code）。もう一度押すか、文を短くしてください"
    }

    private fun waitText(ms: Long?): String = when {
        ms == null || ms <= 0 -> "しばらくおいてから"
        ms < 60_000 -> "約 ${(ms + 999) / 1_000} 秒おいてから"
        else -> "約 ${(ms + 59_999) / 60_000} 分おいてから"
    }

    data class WishDraft(val staff: Int, val day: Int, val shift: Int, val line: String)
    sealed interface RuleDraft {
        val line: String
        /** 禁止の並び（cons3n）。 */
        data class Forbidden(val kigou: List<String>, override val line: String) : RuleDraft
        /** 期間の制約（c1）: [days] 日の中に [kigou] を [min] 回以上。 */
        data class Period(val days: Int, val kigou: String, val min: Int, override val line: String) : RuleDraft
        /** 個人の回数の下限・上限（空欄＝その側は決めない）。 */
        data class StaffRange(val staff: Int, val shift: Int, val lo: String, val hi: String, override val line: String) : RuleDraft
        /** 指定シフト以外の日（consFreeDay）: [period] ごとにグループ [group] の各職員を [kigou] 以外に [min] 日以上。 */
        data class FreeDay(val group: Int, val period: String, val kigou: List<String>, val min: Int, override val line: String) : RuleDraft
        /** 全員がそろう日（consAllHands）: [period] ごとにグループ [group] の全員が同じ日に [kigou] 以外へ就く日を [days] 日以上。 */
        data class AllHands(val group: Int, val period: String, val kigou: List<String>, val days: Int, override val line: String) : RuleDraft
    }
    /** 読めなかった行。[ask] があれば 1 問で聞き返せる（答えを [cells] の欄へ入れて同じ読み取りへ通し直す＝[fill]、3.727.147）。 */
    data class Rejected(val line: String, val reason: String, val cells: List<String>? = null, val ask: Ask? = null)
    enum class AskType { CHOICE, MULTI, NUMBER }
    data class Option(val label: String, val value: String)
    /**
     * 聞き返しの 1 問: 欄 [slot] を札（[options]、CHOICE は 1 つ・MULTI は複数）か [min]〜[max] の数で埋める（NUMBER の [options] は文に出た数の札）。
     * 先頭の [lead] 枚は聞き取った文に近い札（[guide]）。[unit] は数の札に添える単位。
     */
    data class Ask(
        val slot: Int, val question: String, val type: AskType, val options: List<Option> = emptyList(), val min: Int = 0, val max: Int = 0,
        val unit: String = "", val lead: Int = 0,
    )
    data class Parsed<T>(val items: List<T>, val rejected: List<Rejected>)

    fun wishPrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表の希望を読み取る係です。次の文に書かれた希望を、1行に1件「職員名|日|シフト記号」の形だけで出力してください。")
        append("日は数字だけ（例: 3）。複数の日はそれぞれ1行にします。職員・日・シフトのうち文に無いものは ? と書きます。希望が読み取れなければ何も出力しません。説明や前置きは書かないでください。\n")
        append("職員: ").append(st.staff.joinToString(", ") { it.name }).append('\n')
        append("シフト記号（名前）: ").append(st.shifts.joinToString(", ") { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }).append('\n')
        append("期間: ").append(st.startDate).append("〜").append(st.endDate).append('\n')
        append("文: ").append(resolveDays(st, text, expandRanges = true).take(MAX_INPUT_CHARS)).append('\n')
    }

    fun rulePrompt(st: MagiState, text: String): String = buildString {
        append("あなたは看護師の勤務表のルールを読み取る係です。次の文に書かれたルールを、1行に1件、次の5つの形のどれかだけで出力してください。文に無い欄は ? と書きます。説明や前置きは書かないでください。\n")
        // 欄の名前だけを見本にすると小さいモデルは「禁止|シフト記号|シフト記号」と書き写す（3.727.151 の音声検証）＝言い方と書き方の対で示す
        append("・並びの禁止（この順に続けて入れない）。例: 「夜勤の次の日に日勤は入れない」→ 禁止|夜勤|日勤（3日の並びならシフトを3つ）\n")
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

    /** 職員名の照合: 完全一致 → 空白を除いて一致 → 部分一致が 1 人だけ。 */
    internal fun matchStaff(st: MagiState, raw: String): Int? {
        val q = norm(raw).removeSuffix("さん")
        if (q.isEmpty()) return null
        val names = st.staff.map { norm(it.name) }
        names.indexOf(q).takeIf { it >= 0 }?.let { return it }
        if (q.length < 2) return null   // 1 文字の部分一致は別人を拾いやすい
        val partial = names.indices.filter { names[it].contains(q) || q.contains(names[it]) }
        if (partial.isNotEmpty()) return partial.singleOrNull()
        // 音声入力の漢字違い（福澤→福沢など）: 3 文字以上で 1 文字違いが 1 人だけなら同じ人とみなす（確認画面で必ず見せる）
        if (q.length < 3) return null
        return names.indices.filter { names[it].length >= 3 && editDistanceAtMostOne(names[it], q) }.singleOrNull()
    }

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

    /** シフトの照合: 記号 → 名前（全角・半角を寄せて）。 */
    internal fun matchShift(st: MagiState, raw: String): Int? {
        val q = norm(raw)
        if (q.isEmpty()) return null
        st.shifts.indexOfFirst { norm(it.kigou) == q }.takeIf { it >= 0 }?.let { return it }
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
    internal fun fold(s: String): String = norm(s).map { ITAIJI[it] ?: it }.joinToString("")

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

    /**
     * 利用者が書いた・話した文 [text]（3.727.151）。AI が欄に書いた値は、文に出てくるものだけを信じる（出てこない職員・日・シフト・数は
     * AI の補い＝「?」に戻して札で聞き返す。音声の検証で、抜けた職員を全員ぶん並べる・日を作るのが見つかった）。
     * [check]=false は聞き返しの答えを読み直すとき（答えは文に無くてよい）＝札を文に近い順に並べるのにだけ使う。
     */
    class Heard(st: MagiState, val text: String, val check: Boolean = true) {
        private val resolved = resolveDays(st, text, expandRanges = true)
        private val t = fold(text + " " + resolved)
        private val periodText = normalizePeriod(text)
        /** 「12日と13日」「3日、4日、5日」のように並べた日の組（[resolveDays] の後の文から）。 */
        val dayLists: List<List<Int>> = Regex("\\d{1,2}日(?:\\s*(?:と|、|,|・|や)\\s*\\d{1,2}日)+").findAll(resolved)
            .map { m -> Regex("(\\d{1,2})日").findAll(m.value).map { it.groupValues[1].toInt() }.toList() }.toList()
        /** 言い直す前の日（「12日、いや13日」の 12）は数えない＝[resolveDays] の後の文だけから拾う。 */
        val numbers: Set<Int> = numbersIn(resolved)
        fun has(word: String): Boolean = fold(word).let { it.isNotEmpty() && t.contains(it) }
        /** 名前は 2 文字の連なりが 1 つでも出てくれば言及とみなす（姓だけ・名だけ・異体字・敬称つき）。 */
        fun near(name: String): Int { val n = fold(name); return if (n.length < 2) (if (n.isNotEmpty() && t.contains(n)) 1 else 0) else (0..n.length - 2).count { t.contains(n.substring(it, it + 2)) } }
        fun staff(st: MagiState, i: Int) = near(st.staff[i].name) > 0
        fun shift(st: MagiState, k: Int) = has(st.shifts[k].kigou) || (st.shifts[k].name.isNotBlank() && has(st.shifts[k].name)) ||
            SHIFT_SYNONYMS.any { w -> has(w) && synonymShift(st, norm(w)) == k }
        fun group(st: MagiState, g: Int) = has(st.groups[g].name) || (st.groups[g].kigou.length >= 2 && has(st.groups[g].kigou))
        fun number(n: Int) = n in numbers
        fun day(st: MagiState, j: Int) = runCatching { java.time.LocalDate.parse(st.startDate).plusDays(j.toLong()).dayOfMonth }.getOrNull()?.let { it in numbers } == true
        fun everyone() = listOf("全員", "みんな", "皆", "全て", "すべて").any { has(it) }
        fun period(p: String): Boolean = when {
            p == "毎週" -> has("毎週") || has("週ごと") || has("1週間ごと")
            p.startsWith("第") -> periodText.contains(p)
            else -> Regex("\\d+").findAll(p).all { number(it.value.toInt()) }
        }
    }

    /** 文に無い値の欄を「?」に戻す（値が読めないときはそのまま＝従来の「見つかりません」で聞く）。 */
    private fun unground(c: MutableList<String>, slot: Int, h: Heard?, known: (String) -> Boolean?) {
        if (h == null || !h.check || slot >= c.size) return
        val v = c[slot]
        if (v.isEmpty() || v == "?") return
        if (known(v) == false) c[slot] = "?"
    }

    private fun missing(what: String, raw: String) = if (raw == "?" || raw.isBlank()) "${what}が文にありません" else "${what}「$raw」が見つかりません"

    /** 思考誘導: 札は文に近いものを先頭へ（[Ask.lead] 枚）、数の問いには文に出た数を札にする。 */
    private fun guide(r: Rejected, h: Heard?): Rejected {
        val a = r.ask ?: return r
        if (h == null) return r
        val g = when (a.type) {
            AskType.NUMBER -> if (a.options.isNotEmpty()) a else
                a.copy(options = h.numbers.filter { it in a.min..a.max }.sorted().map { Option("$it${a.unit}", "$it") })
            else -> {
                val scored = a.options.map { o -> o to maxOf(h.near(o.label), if (h.has(o.value)) 2 else 0) }
                val near = scored.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
                a.copy(options = near + a.options.filter { it !in near }, lead = near.size)
            }
        }
        return r.copy(ask = g)
    }

    private fun cells(line: String): List<String>? {
        val l = Normalizer.normalize(line, Normalizer.Form.NFKC).trim().trimStart('-', '*', '・', ' ')
        if (!l.contains('|')) return null
        // AI が見本の注記や記号の名前（「夜勤（3日の並びなら…）」「Dﾃ（夜勤）」）を欄に書き写すことがある＝括弧書きを外す
        return l.split('|').map { it.replace(Regex("\\([^)]*\\)"), "").trim() }
    }

    fun parseWishes(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<WishDraft> {
        val ok = ArrayList<WishDraft>(); val bad = ArrayList<Rejected>()
        val seen = HashSet<Pair<Int, Int>>()
        val rows = aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line ->
            val c = cells(line)?.let { pad(it, 3) }?.toMutableList() ?: return@mapNotNull null
            val raw = c.toList()
            unground(c, 0, heard) { v -> matchStaff(st, v)?.let { heard!!.staff(st, it) } }
            unground(c, 1, heard) { v -> matchDay(st, v)?.let { heard!!.day(st, it) } }
            unground(c, 2, heard) { v -> matchShift(st, v)?.let { heard!!.shift(st, it) } }
            Triple(line, raw, c.toList())
        }
        // 文に名前のある行と同じ日・シフトに、文に無い職員を並べた行＝AI の水増し（全員ぶん並べる）→ 聞かずに捨てる
        val named = rows.filter { it.third[0] != "?" }.map { it.second[1] to it.second[2] }.toSet()
        val asked = HashSet<String>()
        for ((line, raw, c) in rows) {
            if (c[0] == "?" && raw[0] != "?" && (raw[1] to raw[2]) in named) { bad += Rejected(line, "文に名前の無い職員（AI が補った行）"); continue }
            if (c.any { it == "?" } && !asked.add(c.joinToString("|"))) continue
            val shown = c.joinToString("|")
            val i = matchStaff(st, c[0]) ?: run { bad += Rejected(shown, missing("職員", c[0]), c, staffAsk(st, 0, if (c[0] == "?") heard?.text.orEmpty() else c[0])); null } ?: continue
            val j = matchDay(st, c[1]) ?: run { bad += Rejected(shown, if (c[1] == "?") missing("日", c[1]) else "日「${c[1]}」が期間にありません", c, dayAsk(st, 1, "何日ですか？")); null } ?: continue
            val k = matchShift(st, c[2]) ?: run { bad += Rejected(shown, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトですか？")); null } ?: continue
            if (!seen.add(i to j)) { bad += Rejected(line, "同じ人・同じ日の希望が重なっています"); continue }
            ok += WishDraft(i, j, k, line)
        }
        if (heard != null && heard.check) ok += siblingDays(st, ok, heard)
        return Parsed(ok, bad.map { guide(it, heard) })
    }

    /**
     * 「12日と13日に休み」のように日を並べた文で、AI が最初の日だけを書いたとき（3.727.154、音声検証の複数件の取りこぼし）:
     * 並びの中の日を 1 つでも読めた人・シフトで、残りの日も足す（文に並んだ日だけ。足した行も確認の一覧でチェックつきで見せる）。
     */
    private fun siblingDays(st: MagiState, ok: List<WishDraft>, heard: Heard): List<WishDraft> {
        val have = ok.map { it.staff to it.day }.toHashSet()
        val out = ArrayList<WishDraft>()
        for (group in heard.dayLists) {
            val js = group.mapNotNull { d -> matchDay(st, "$d") }
            for (w in ok.filter { it.day in js }.distinctBy { it.staff to it.shift }) {
                for (j in js) if (have.add(w.staff to j)) out += WishDraft(w.staff, j, w.shift, "${st.staff[w.staff].name}|${j + 1}|${st.shifts[w.shift].kigou}（文から補った日）")
            }
        }
        return out
    }

    /**
     * AI がルールの種類や欄の位置を取り違えた行を、欄の中身から直す（3.727.154、音声検証で見つかった形）。
     * 「期間」なのに: 「以外」の欄かグループ名がある→以外／日数の欄がシフト→日数を「?」にして右へずらす／日数の欄が数でもシフトでもない→回数（職員名）。
     * 「以外」の欄が 4 つでシフトの欄が数だけ→最低日数とみなしシフトを「?」に。直せなければそのまま（従来の聞き返しへ）。
     */
    internal fun repairRule(st: MagiState, c: List<String>): List<String> {
        when (c.getOrNull(0)) {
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
                if (c1.isNotEmpty() && !c1.any { it.isDigit() }) {
                    if (matchShift(st, c1) != null) return listOf("期間", "?") + c.drop(1)
                    // 職員の回数を「期間」で書いた: 「2から5」は下限と上限、数 1 つはどちらか分からない＝空欄で聞く
                    val range = c.drop(3).joinToString("|")
                    val m = Regex("(\\d+)\\s*(?:から|〜|~|-)\\s*(\\d+)").find(range)
                    return listOf("回数", c1, c.getOrElse(2) { "?" }, m?.groupValues?.get(1).orEmpty(), m?.groupValues?.get(2).orEmpty())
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
        val num: (String) -> Boolean? = { v -> v.filter { it.isDigit() }.toIntOrNull()?.let { h.number(it) } }
        when (c.getOrNull(0)) {
            "禁止" -> (1 until c.size).forEach { unground(c, it, h, shift) }
            "期間" -> { unground(c, 1, h, num); unground(c, 2, h, shift); unground(c, 3, h, num) }
            "回数" -> {
                unground(c, 1, h) { v -> matchStaff(st, v)?.let { h.staff(st, it) } }; unground(c, 2, h, shift)
                // 下限・上限は文に無ければ空欄（＝その側は決めない）。両方空なら上限を聞く
                for (k in 3..4) if (k < c.size && num(c[k]) == false) c[k] = ""
            }
            "以外", "全員" -> {
                unground(c, 1, h) { v -> matchGroup(st, v)?.let { h.group(st, it) } }
                unground(c, 2, h) { v -> h.period(normalizePeriod(v)) }
                unground(c, 3, h) { v -> splitShifts(v).map { matchShift(st, it) }.takeIf { l -> l.isNotEmpty() && l.none { it == null } }?.all { h.shift(st, it!!) } }
                unground(c, 4, h, num)
            }
        }
        return c
    }

    fun parseRules(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<RuleDraft> {
        val ok = ArrayList<RuleDraft>(); val bad = ArrayList<Rejected>()
        val asked = HashSet<String>()
        for (line0 in aiOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val raw = cells(line0)?.let { repairRule(st, it) } ?: continue
            val c0 = groundRule(st, raw, heard)
            val line = if (c0 == raw) line0 else c0.joinToString("|")
            if (c0 != raw && !asked.add(line)) continue
            when (c0[0]) {
                "禁止" -> {
                    val c = pad(c0, 3)
                    val slots = (1 until c.size).filter { c[it].isNotEmpty() }
                    if (slots.size > 5) { bad += Rejected(line, "並びは 2〜5 日で書きます"); continue }
                    val idx = slots.map { matchShift(st, c[it]) }
                    val miss = idx.indexOf(null)
                    when {
                        miss >= 0 -> bad += Rejected(line, missing("シフト", c[slots[miss]]), c, shiftAsk(st, slots[miss], "並びの ${miss + 1} 日目のシフトは？"))
                        slots.size < 2 -> bad += Rejected(line, "並びは 2〜5 日で書きます", c, shiftAsk(st, c.size, "続けて入れないシフトは？（${slots.size + 1} 日目）"))
                        else -> ok += RuleDraft.Forbidden(idx.map { st.shifts[it!!].kigou }, line)
                    }
                }
                "期間" -> {
                    val c = pad(c0, 4)
                    val days = c[1].filter { it.isDigit() }.toIntOrNull()
                    val k = matchShift(st, c[2])
                    val min = c[3].filter { it.isDigit() }.toIntOrNull()
                    when {
                        days == null || days !in 1..st.dayCount -> bad += Rejected(line, "日数「${c[1]}」は 1〜${st.dayCount} で書きます", c,
                            Ask(1, "何日の中で数えますか？", AskType.NUMBER, min = 1, max = st.dayCount, unit = "日"))
                        k == null -> bad += Rejected(line, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトを数えますか？"))
                        min == null || min !in 1..days -> bad += Rejected(line, "最低回数「${c[3]}」は 1〜$days で書きます", c,
                            Ask(3, "$days 日の中に ${st.shifts[k].kigou} を何回以上？", AskType.NUMBER, min = 1, max = days, unit = "回"))
                        else -> ok += RuleDraft.Period(days, st.shifts[k].kigou, min, line)
                    }
                }
                "回数" -> {
                    val c = pad(c0, 5)
                    val i = matchStaff(st, c[1])
                    val k = matchShift(st, c[2])
                    val loIn = c[3].filter { it.isDigit() }; val hiIn = c[4].filter { it.isDigit() }
                    if (i == null) { bad += Rejected(line, missing("職員", c[1]), c, staffAsk(st, 1, if (c[1] == "?") heard?.text.orEmpty() else c[1])); continue }
                    if (k == null) { bad += Rejected(line, missing("シフト", c[2]), c, shiftAsk(st, 2, "どのシフトの回数ですか？")); continue }
                    val who = "${st.staff[i].name} の ${st.shifts[k].kigou}"
                    if (loIn.isEmpty() && hiIn.isEmpty()) {
                        bad += Rejected(line, "下限か上限のどちらかを書きます", c, Ask(4, "$who は月に何回までですか？（上限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回")); continue
                    }
                    // 書かなかった側は今の設定を残す（確認画面にも登録後の値を出す）
                    val (lo, hi) = mergeRange(st.staffRange["$i,$k"], loIn, hiIn)
                    when {
                        lo.toIntOrNull()?.let { it > st.dayCount } == true -> bad += Rejected(line, "回数は 0〜${st.dayCount} で書きます", c,
                            Ask(3, "$who は月に何回以上ですか？（下限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回"))
                        hi.toIntOrNull()?.let { it > st.dayCount } == true -> bad += Rejected(line, "回数は 0〜${st.dayCount} で書きます", c,
                            Ask(4, "$who は月に何回までですか？（上限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回"))
                        lo.toIntOrNull() != null && hi.toIntOrNull() != null && lo.toInt() > hi.toInt() ->
                            bad += Rejected(line, "下限が上限より大きくなります（今の設定 ${lo}〜${hi}）", c,
                                Ask(3, "$who は月に何回以上ですか？（下限・上限 $hi 回以下）", AskType.NUMBER, min = 0, max = hi.toInt(), unit = "回"))
                        else -> ok += RuleDraft.StaffRange(i, k, lo, hi, line)
                    }
                }
                "以外" -> {
                    val c = pad(c0, 5)
                    val g = matchGroup(st, c[1])
                    val period = normalizePeriod(c[2])
                    val wins = com.magi.app.v6.FreeDayRule.windows(period, st.startDate, st.dayCount)
                    val ks = splitShifts(c[3])
                    val idx = ks.map { matchShift(st, it) }
                    val min = c[4].filter { it.isDigit() }.toIntOrNull()
                    val longest = wins?.maxOf { it[1] - it[0] + 1 } ?: 0
                    when {
                        g == null -> bad += Rejected(line, missing("グループ", c[1]), c,
                            Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) }))
                        wins.isNullOrEmpty() -> bad += Rejected(line, if (c[2] == "?") missing("期間", c[2]) else "期間「${c[2]}」が読めません（毎週・第3週・12/14〜12/20）", c, periodAsk(st, 2))
                        ks.isEmpty() || idx.any { it == null } -> bad += Rejected(line, missing("シフト", ks.getOrNull(idx.indexOf(null)) ?: c[3]), c,
                            shiftsAsk(st, 3, "どのシフト以外にしますか？（複数可）"))
                        min == null || min !in 1..longest -> bad += Rejected(line, "最低日数「${c[4]}」は 1〜$longest で書きます", c,
                            Ask(4, "$period ごとに何日以上？", AskType.NUMBER, min = 1, max = longest, unit = "日"))
                        else -> ok += RuleDraft.FreeDay(g, period, idx.map { st.shifts[it!!].kigou }.distinct(), min, line)
                    }
                }
                "全員" -> {
                    val c = pad(c0, 5)
                    val g = matchGroup(st, c[1])
                    val period = normalizePeriod(c[2])
                    val wins = com.magi.app.v6.FreeDayRule.windows(period, st.startDate, st.dayCount)
                    val ks = splitShifts(c[3])
                    val idx = ks.map { matchShift(st, it) }
                    val days = c[4].filter { it.isDigit() }.toIntOrNull()
                    val longest = wins?.maxOf { it[1] - it[0] + 1 } ?: 0
                    when {
                        g == null -> bad += Rejected(line, missing("グループ", c[1]), c,
                            Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) }))
                        wins.isNullOrEmpty() -> bad += Rejected(line, if (c[2] == "?") missing("期間", c[2]) else "期間「${c[2]}」が読めません（毎週・第3週・12/14〜12/20）", c, periodAsk(st, 2))
                        ks.isEmpty() || idx.any { it == null } -> bad += Rejected(line, missing("シフト", ks.getOrNull(idx.indexOf(null)) ?: c[3]), c,
                            shiftsAsk(st, 3, "出勤に数えないシフトは？（複数可）"))
                        days == null || days !in 1..longest -> bad += Rejected(line, "日数「${c[4]}」は 1〜$longest で書きます", c,
                            Ask(4, "$period に全員がそろう日を何日以上？", AskType.NUMBER, min = 1, max = longest, unit = "日"))
                        else -> ok += RuleDraft.AllHands(g, period, idx.map { st.shifts[it!!].kigou }.distinct(), days, line)
                    }
                }
                else -> bad += Rejected(line, "ルールの種類が分かりません", c0, Ask(0, "どの種類のルールですか？", AskType.CHOICE, listOf(
                    Option("並びの禁止", "禁止"), Option("期間の最低回数", "期間"), Option("個人の回数", "回数"), Option("指定シフト以外の日", "以外"), Option("全員がそろう日", "全員"))))
            }
        }
        return Parsed(ok, bad.map { guide(it, heard) })
    }

    /** 「日を探す」の条件（3.727.145）: [staff] を [days] の中で [exclude] 以外にできる日を探す。 */
    data class DayQuery(val label: String, val staff: List<Int>, val days: IntRange, val exclude: Set<Int>)

    /**
     * 日の言い方を AI に渡す前に日付へ（3.727.153、音声の検証で AI が日付にできなかった言い方）: 言い直し（「12日、いや13日」「6日じゃなくて7日」→ 後の日）、
     * 呼び名（クリスマスイブ・クリスマス・大晦日・元日・月末・月初め）、「第N週のX曜日」→ その日、[expandRanges] なら「3日から5日まで」→「3日、4日、5日」。
     * 最後に [resolveWeeks]。期間に無い日は置き換えない。
     */
    fun resolveDays(st: MagiState, text: String, expandRanges: Boolean = false): String {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull() ?: return text
        val days = (0 until st.dayCount).map { start.plusDays(it.toLong()) }
        val oneMonth = days.all { it.monthValue == start.monthValue }
        fun label(j: Int) = if (oneMonth) "${days[j].dayOfMonth}日" else DayText.short(st.startDate, j).substringBefore('(')
        fun at(month: Int?, day: Int) = days.indexOfFirst { it.dayOfMonth == day && (month == null || it.monthValue == month) }.takeIf { it >= 0 }
        val kan = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6)
        var s = text.map { if (it in '０'..'９') '0' + (it - '０') else it }.joinToString("")
        s = s.replace(Regex("(\\d{1,2})日?\\s*[、,]?\\s*(?:いや|いえ|じゃなくて|ではなくて?|でなくて)\\s*(\\d{1,2})日"), "$2日")
        val named = listOf("クリスマスイブ" to (12 to 24), "クリスマス・イブ" to (12 to 24), "クリスマス" to (12 to 25), "大晦日" to (12 to 31), "大みそか" to (12 to 31),
            "おおみそか" to (12 to 31), "元日" to (1 to 1), "元旦" to (1 to 1))
        for ((w, md) in named) at(md.first, md.second)?.let { j -> s = s.replace(w, label(j)) }
        val lastOfMonth = days.indices.last { days[it].monthValue == start.monthValue }
        s = s.replace(Regex("月末"), label(lastOfMonth)).replace(Regex("月初め|月はじめ|月初"), label(0))
        val dow = mapOf('月' to 1, '火' to 2, '水' to 3, '木' to 4, '金' to 5, '土' to 6, '日' to 7)
        s = Regex("第\\s*([1-6一二三四五六])\\s*週目?の?\\s*([月火水木金土日])曜日?").replace(s) { m ->
            val n = kan[m.groupValues[1][0]] ?: m.groupValues[1].toInt()
            days.indices.firstOrNull { weekOf(start, it) == n && days[it].dayOfWeek.value == dow[m.groupValues[2][0]] }?.let(::label) ?: m.value
        }
        // 「2週間に1回」の 2 は日数でない＝先に 14 日間へ（AI が 2 日と読み、文に 2 があるので照合も通っていた）
        s = Regex("(?<!第)(\\d{1,2}|[一二三四五六])\\s*週間").replace(s) { m -> "${(kan[m.groupValues[1][0]] ?: m.groupValues[1].toInt()) * 7}日間" }
        if (expandRanges) s = Regex("(\\d{1,2})日?\\s*(?:から|〜|~|～)\\s*(\\d{1,2})日(?:まで)?").replace(s) { m ->
            val a = at(null, m.groupValues[1].toInt()); val b = at(null, m.groupValues[2].toInt())
            if (a == null || b == null || b < a) m.value else (a..b).joinToString("、") { label(it) }
        }
        return resolveWeeks(st, s)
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

    /** グループの照合: 名前 → 記号（全角・半角を寄せて）。 */
    internal fun matchGroup(st: MagiState, raw: String): Int? {
        val q = norm(raw).removeSuffix("グループ")
        if (q.isEmpty()) return null
        st.groups.indexOfFirst { norm(it.name) == q || norm(it.name).removeSuffix("グループ") == q }.takeIf { it >= 0 }?.let { return it }
        return st.groups.indexOfFirst { it.kigou.isNotBlank() && norm(it.kigou) == q }.takeIf { it >= 0 }
    }

    /** 「日を探す」の読み取り（items は 0〜1 件）。AI が形を書けなかったときも対象から 1 問ずつ聞き返す。 */
    fun parseQuery(st: MagiState, aiOutput: String, heard: Heard? = null): Parsed<DayQuery> {
        val line0 = aiOutput.lines().map { it.trim() }.firstOrNull { l -> cells(l)?.firstOrNull() == "探す" } ?: "探す|?|?|?|"
        val c = pad(cells(line0)!!, 5).toMutableList()
        unground(c, 1, heard) { v ->
            if (norm(v) == norm("全員")) heard!!.everyone()
            else matchGroup(st, v)?.let { heard!!.group(st, it) } ?: matchStaff(st, v)?.let { heard!!.staff(st, it) }
        }
        unground(c, 2, heard) { v -> matchDay(st, v)?.let { heard!!.day(st, it) } }
        unground(c, 3, heard) { v -> matchDay(st, v)?.let { heard!!.day(st, it) } }
        unground(c, 4, heard) { v -> splitShifts(v).map { matchShift(st, it) }.takeIf { l -> l.none { it == null } }?.all { heard!!.shift(st, it!!) } }
        val line = c.joinToString("|")
        fun no(reason: String, ask: Ask?) = Parsed<DayQuery>(emptyList(), listOf(guide(Rejected(line, reason, c, ask), heard)))
        val who = c[1]
        val g = matchGroup(st, who)
        val i = matchStaff(st, who)
        val staff: List<Int>; val label: String
        when {
            norm(who) == norm("全員") -> { staff = st.staff.indices.toList(); label = "全員" }
            g != null -> { staff = st.staff.indices.filter { st.staff[it].groupIdx == g }; label = "${st.groups[g].name}グループ" }
            i != null -> { staff = listOf(i); label = st.staff[i].name }
            else -> return no(if (who == "?") "対象が文にありません" else "対象「$who」がグループにも職員にも見つかりません", Ask(1, "誰について探しますか？", AskType.CHOICE,
                listOf(Option("全員", "全員")) + st.groups.map { Option("${it.name}グループ", it.name) } + rankedStaff(st, if (who == "?") heard?.text.orEmpty() else who).map { Option(st.staff[it].name, st.staff[it].name) }))
        }
        if (staff.isEmpty()) return no("$label に職員がいません", null)
        val from = matchDay(st, c[2]) ?: return no(if (c[2] == "?") missing("開始日", c[2]) else "開始日「${c[2]}」が期間にありません", dayAsk(st, 2, "いつから探しますか？"))
        val to = matchDay(st, c[3]) ?: return no(if (c[3] == "?") missing("終了日", c[3]) else "終了日「${c[3]}」が期間にありません", dayAsk(st, 3, "いつまで探しますか？"))
        if (to < from) return no("終了日が開始日より前です", dayAsk(st, 3, "いつまで探しますか？（${DayText.short(st.startDate, from)} 以降）"))
        val exIdx = splitShifts(c[4]).map { matchShift(st, it) ?: return no(missing("除くシフト", it), shiftsAsk(st, 4, "どのシフト以外にしたいですか？（複数可）")) }.toSet()
        return Parsed(listOf(DayQuery(label, staff, from..to, exIdx)), emptyList())
    }

    /** 読み取った行の 1 欄を手で直す入口（3.727.154）: [label] は札の文言（「職員」「日」…）、[r] はその欄の問いを持つ行。 */
    data class Edit(val label: String, val r: Rejected)

    private fun edit(label: String, cells: List<String>, ask: Ask) = Edit(label, Rejected(cells.joinToString("|"), "「$label」を直します", cells, ask))
    private fun md(st: MagiState, j: Int) = DayText.short(st.startDate, j).substringBefore('(')

    /** 希望 1 行の直せる欄（職員・日・シフト）。答えると同じ読み取りに通し直して、元の行と置き換える。 */
    fun wishEdits(st: MagiState, w: WishDraft): List<Edit> {
        val c = listOf(st.staff[w.staff].name, md(st, w.day), st.shifts[w.shift].kigou)
        return listOf(edit("職員", c, staffAsk(st, 0, c[0])), edit("日", c, dayAsk(st, 1, "何日ですか？")), edit("シフト", c, shiftAsk(st, 2, "どのシフトですか？")))
    }

    /** ルール 1 行の直せる欄。 */
    fun ruleEdits(st: MagiState, r: RuleDraft): List<Edit> = when (r) {
        is RuleDraft.Forbidden -> { val c = listOf("禁止") + r.kigou; r.kigou.indices.map { i -> edit("${i + 1}日目", c, shiftAsk(st, i + 1, "並びの ${i + 1} 日目のシフトは？")) } }
        is RuleDraft.Period -> { val c = listOf("期間", "${r.days}", r.kigou, "${r.min}"); listOf(
            edit("日数", c, Ask(1, "何日の中で数えますか？", AskType.NUMBER, min = 1, max = st.dayCount, unit = "日")),
            edit("シフト", c, shiftAsk(st, 2, "どのシフトを数えますか？")),
            edit("最低回数", c, Ask(3, "${r.days} 日の中に何回以上？", AskType.NUMBER, min = 1, max = r.days, unit = "回"))) }
        is RuleDraft.StaffRange -> { val c = listOf("回数", st.staff[r.staff].name, st.shifts[r.shift].kigou, r.lo, r.hi); listOf(
            edit("職員", c, staffAsk(st, 1, c[1])), edit("シフト", c, shiftAsk(st, 2, "どのシフトの回数ですか？")),
            edit("下限", c, Ask(3, "月に何回以上ですか？（下限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回")),
            edit("上限", c, Ask(4, "月に何回までですか？（上限）", AskType.NUMBER, min = 0, max = st.dayCount, unit = "回"))) }
        is RuleDraft.FreeDay -> { val c = listOf("以外", st.groups[r.group].name, r.period, r.kigou.joinToString("、"), "${r.min}"); listOf(
            edit("グループ", c, Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) })),
            edit("期間", c, periodAsk(st, 2)), edit("シフト", c, shiftsAsk(st, 3, "どのシフト以外にしますか？（複数可）")),
            edit("最低日数", c, Ask(4, "${r.period} ごとに何日以上？", AskType.NUMBER, min = 1, max = 31, unit = "日"))) }
        is RuleDraft.AllHands -> { val c = listOf("全員", st.groups[r.group].name, r.period, r.kigou.joinToString("、"), "${r.days}"); listOf(
            edit("グループ", c, Ask(1, "どのグループですか？", AskType.CHOICE, st.groups.map { Option(it.name, it.name) })),
            edit("期間", c, periodAsk(st, 2)), edit("シフト", c, shiftsAsk(st, 3, "出勤に数えないシフトは？（複数可）")),
            edit("日数", c, Ask(4, "${r.period} に全員がそろう日を何日以上？", AskType.NUMBER, min = 1, max = 31, unit = "日"))) }
    }

    /** 聞き返しの答え [value] を欄に入れた行（同じ読み取りへ通し直す）。 */
    fun fill(r: Rejected, value: String): String {
        val c = r.cells.orEmpty().toMutableList()
        val slot = r.ask?.slot ?: return r.line
        while (c.size <= slot) c += ""
        c[slot] = value
        return c.joinToString("|")
    }

    /** 足りない欄を ? で埋める（AI が欄を落としても「形が違います」で捨てずに聞き返す）。 */
    private fun pad(c: List<String>, n: Int): List<String> = if (c.size >= n) c else c + List(n - c.size) { "?" }

    private fun splitShifts(raw: String): List<String> = raw.split(Regex("[、,，/・\\s]+")).filter { it.isNotBlank() }

    /** 職員の札の並び: 書かれた名前と同じ字が多い人を先に（同じなら名簿の順）。 */
    internal fun rankedStaff(st: MagiState, raw: String): List<Int> {
        val q = norm(raw).removeSuffix("さん").toSet()
        return st.staff.indices.sortedByDescending { i -> norm(st.staff[i].name).toSet().count { it in q } }
    }

    private fun staffAsk(st: MagiState, slot: Int, raw: String) =
        Ask(slot, "どの職員ですか？", AskType.CHOICE, rankedStaff(st, raw).map { Option(st.staff[it].name, st.staff[it].name) })

    private fun shiftOptions(st: MagiState) = st.shifts.map { Option(if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou, it.kigou) }
    private fun shiftAsk(st: MagiState, slot: Int, q: String) = Ask(slot, q, AskType.CHOICE, shiftOptions(st))
    private fun shiftsAsk(st: MagiState, slot: Int, q: String) = Ask(slot, q, AskType.MULTI, shiftOptions(st))

    /** 日の聞き返し: 期間が 1 か月の中なら日にちの数、月をまたぐなら日の札（値は「12/3」）。 */
    internal fun dayAsk(st: MagiState, slot: Int, q: String): Ask {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val last = start?.plusDays((st.dayCount - 1).toLong())
        return if (start != null && last != null && start.monthValue == last.monthValue && start.year == last.year)
            Ask(slot, q, AskType.NUMBER, min = start.dayOfMonth, max = last.dayOfMonth, unit = "日")
        else Ask(slot, q, AskType.CHOICE, (0 until st.dayCount).map { j ->
            Option(DayText.full(st.startDate, j), DayText.short(st.startDate, j))
        })
    }

    private fun periodAsk(st: MagiState, slot: Int): Ask {
        val start = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()
        val weeks = if (start == null) 0 else weekOf(start, st.dayCount - 1)
        return Ask(slot, "どの期間ごとに数えますか？", AskType.CHOICE, listOf(Option("毎週", "毎週")) + (1..weeks).map { Option("第${it}週", "第${it}週") })
    }

    fun describe(st: MagiState, q: DayQuery): String =
        "${q.label}・${DayText.short(st.startDate, q.days.first)}〜${DayText.short(st.startDate, q.days.last)}・" +
            (if (q.exclude.isEmpty()) "どのシフトでも" else q.exclude.sorted().joinToString("・") { st.shifts[it].kigou } + " 以外")

    /** 上位 [top] 日を文に（読むだけ）。全員が指定以外にできる日が無ければ、いちばん多くできる日を出す。 */
    fun describeDays(st: MagiState, q: DayQuery, results: List<com.magi.app.v6.DayFinder.DayResult>, top: Int = 3): String = buildString {
        if (results.isEmpty()) { append("期間に日がありません"); return@buildString }
        val all = results.filter { it.ok == q.staff.size }
        append(if (all.isNotEmpty()) "全員を ${describe(st, q).substringAfterLast('・')} にできる日: ${all.size}日\n"
            else "全員を同時にできる日はありません（最大 ${results.first().ok}/${q.staff.size} 人）\n")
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

    /** 確認画面の 1 行（日本語）。 */
    fun describe(st: MagiState, w: WishDraft): String =
        "${st.staff[w.staff].name}　${DayText.full(st.startDate, w.day)}　${st.shifts[w.shift].kigou}"

    fun describe(st: MagiState, r: RuleDraft): String = when (r) {
        is RuleDraft.Forbidden -> "禁止の並び: ${r.kigou.joinToString("→")}"
        is RuleDraft.Period -> "期間の制約: ${r.days} 日の中に ${r.kigou} を ${r.min} 回以上"
        is RuleDraft.StaffRange -> "個人の回数: ${st.staff[r.staff].name} の ${st.shifts[r.shift].kigou} を ${r.lo.ifEmpty { "－" }}〜${r.hi.ifEmpty { "－" }} 回"
        is RuleDraft.FreeDay -> "指定シフト以外の日: ${st.groups[r.group].name} の各職員を ${r.period} に ${r.kigou.joinToString("・")} 以外 ${r.min} 日以上"
        is RuleDraft.AllHands -> "全員がそろう日: ${st.groups[r.group].name} の全員が ${r.period} に ${r.kigou.joinToString("・")} 以外の日を ${r.days} 日以上"
    }
}
