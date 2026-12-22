package com.magi.app.ui

import com.magi.app.model.MagiState

/**
 * AI が読み取った行の「向き・強さ」を、利用者の文の言い方と照らして確かめる（3.727.163、AI は使わない）。欄の値が全部文にあっても、意味が逆・強さが違う行は黙って通さない。
 * 確かめる問いは行そのものを札にし（[AiInput.WHOLE]）、この入口で入れられない内容は行き先を案内の行（[note]）で返す。
 */
internal object AiMeaning {
    /** 確かめ済みの行。[done]＝済んだ確かめの印（残りの確かめは、読み直しで続けて聞く）。空なら全部済み。 */
    private fun ok(row: String, done: String = "") = "${AiInput.CONFIRMED}$done|$row"
    private fun no(label: String) = AiInput.Option("入れない", note(label, "入れませんでした"))
    private fun note(label: String, text: String) = "${AiInput.NOTE}|$label|$text"
    private fun ask(line: String, reason: String, question: String, options: List<AiInput.Option>, type: AiInput.AskType = AiInput.AskType.CHOICE) =
        AiInput.Rejected(line, reason, null, AiInput.Ask(AiInput.WHOLE, question, type, options))

    // 打ち消しの語尾は ない・ません・ず・ぬ（「入れません」「組みません」「入れぬこと」）。ます形の語幹が違う動詞（組ま→組み、入ら→入り）は別に並べる
    private val NEGATION = Regex("(入れ|いれ|続け|つづけ|つけ|付け|させ|し|でき|出来|いけ|並べ|入れられ|割り当て|割当て|来|認め)(ない|ません|ず|ぬ)|(組ま|組み込ま|入ら|なら|置か|作ら)(ない|ず|ぬ)|(組み|組み込み|入り|なり|置き|作り)ません" +
        "|(入れる|いれる|する|組む|つける|付ける|続ける|させる|並べる|置く)な(?![ぁ-んァ-ヶ一-龠])" +
        "|なし|無し|禁止|禁じ|厳禁|だめ|ダメ|駄目|ng|不可|避け|やめ|控え|困る|無理|外す|はずす|なくす|なくし" +
        "|(?:入れ|いれ|組み|置き|続け|並べ|つけ|付け|当て|(?:に|は|を)し)たく(?:ない|ありません)(?!の?で(?!す)|から|ため)|当て(?:ない|ません|ず)|(?:外|はず)して(?!も(?!ら[いえ])|大丈夫|いい|良い|よい|ok|構)" +
        "|[×✕✖](?![0-9])|バツ|ばつ|防(?:ぎたい|いで|ぐ|ぎます)(?:です|ください|下さい)?(?:[、。]|$)")
    private const val MUST = "(いけない|いけません|ならない|なりません|ならぬ|ならず|だめ|ダメ|駄目|困る|こまる|まずい)"
    // 打ち消しではない: 義務（「しないといけない」「しないと、困る」「しなければ」。「入れないと決めた」「入れないという」の「と」は引用＝打ち消しのまま）・
    //   「かならず」「少しずつ」「問題なし」・「までしか入れない」
    private val NOT_NEGATION = Regex("かならず|必ず|ないと(?!する|します|した|して|決|きめ|きま|いう|いっ|いい|言|のこと|の事|お願|おねが|思|おも|考え|伝え|聞|なって|なりま|なる|書|定め|き|か)(、?$MUST)?" +
        "|な(ければ|くては|きゃ|くちゃ)$MUST?|ねばなら(ない|ぬ)|ねばなりません|ずつ|問題(は|が|も)?(なし|無し|ない|無い|ありません)|しか[^、。]{0,6}?(ない|ません)")
    // 打ち消しでない「ません」「ない」: 頼む・尋ねる（「入れてもらえませんか」）、前置き（「すみません」）、許す（「構いません」）、「かもしれません」、
    //   差し支えが無い（「問題になりません」「禁止していません」）、入れた結果の話（「入れても注意しません」）。理由の「入れないから」は打ち消しのまま
    private val NOT_REFUSAL = Regex("(ない|ません)(か(?![らぎ])|でしょうか|ですか|\\?)|(もらえ|くれ|いただけ|頂け|願え)(ない|ません)|すみません|すいません|申し訳(ない|ありません|ございません)" +
        "|(構|かま)(い|わ)(ません|ない)|差し支え(ない|ありません)|かもしれ(ない|ません)|気にし(ない|ません)|気になら(ない|ず)|気になりません" +
        "|(問題|負担|支障|違反|迷惑|無理|邪魔|不利|不都合|トラブル|過労|事故|原因|対象|減点|マイナス|ストレス|妨げ)(に|には|にも|とは|と)?(は|も)?(なりません|ならない|ならなかった|しません|しない|しなかった)" +
        "|(文句|苦情|クレーム|不満)(は|も|が)?(来|出|あり)(ません|ない)|(支障|問題|不都合)(は|を|も)?(きた|来た)(しません|さない)" +
        "|(反対|制限|禁止|注意|拒否|否定|指摘|非難|心配|問題視)(は|も|を)?(し|して|してい|しては|してはい|でき|出来)(ません|ない)" +
        "|((入れ|いれ|入っ|はいっ|組ん|続け|つづけ|つけ|付け|並べ|置い|当て|(?<!いずれ|どちら|それ|何|なん|どっち)(に|を)し)(て|で)も|(入れ|いれ|入ら|組ま|続け|つけ|付け|並べ|置か|(に|を)し)なくても)(?!ら)[^、。]*")
    private fun negates(c: String) = NEGATION.containsMatchIn(NOT_REFUSAL.replace(NOT_NEGATION.replace(c, "＿"), "＿"))
    // 回数の打ち消しは、打ち消す数より後ろだけを広く拾う（「5回以上は入れません」「2日以上作らない」）。向きの語そのもの（「超えない」「欠かさず」）・
    //   頼む言い方（「〜してもらえませんか」）・前置き（「すみません」）は打ち消しではない
    private val DENY = Regex("ない|ません|ぬよう|ず(?!つ)|禁止|だめ|ダメ|駄目|ng|不可|避け|やめ|控え|無理|困(?!らな)|こま(?:る|り)")
    private val NOT_DENIAL = Regex("(超え|こえ|越え|上回ら|下回ら|欠かさ)(ない|ません|ず|ぬ)|(ない|ません)(か|でしょうか|ですか)|(もらえ|くれ|いただけ|頂け|願え)(ない|ません)|すみません|すいません" +
        "|申し訳(ない|ありません|ございません)|(構|かま)(い|わ)(ません|ない)|差し支え(ない|ありません)|かもしれ(ない|ません)|(少|すく)ない|(足|た)りない|とりあえず|ひとまず|ずっと|(変|か|関|かか)わらず|問わず")
    private fun denies(tail: String) = DENY.containsMatchIn(NOT_DENIAL.replace(NOT_NEGATION.replace(tail, "＿"), "＿"))
    // 決まりにしない話: 「禁止ではない」「避けなくていい」「入れないわけではない」「5回以上でも大丈夫」、決まりそのものをやめる話（「日勤禁止をやめて」「入れないルールはなくなりました」）、「もう入れて大丈夫」
    private const val FINE = "(?:大丈夫|だいじょうぶ|いい|良い|よい|ok|構い|構わ|かまい|かまわ|結構|問題な|問題あり|問題は)"
    private val WAIVED = Regex("(?:禁止|禁じ|厳禁|だめ|ダメ|駄目|ng|不可)(?:で(?:は|も)?|じゃ|に(?:は|も)?|は|も)?し?(?:な(?:い|く)|ありません|しません)|(?<!少|すく)な(?:いで|くて)も?、?$FINE|(?:ない|な|の|という)(?:わけ|こと|もの)(?:では|じゃ|でも|は|も)(?:な(?:い|く)|ありません)" +
        "|以上(?:で|[^、。]{0,6}[てっ][てで]?)も、?$FINE|(?:(?:禁止|ng)(?:は|を|が|も)|(?:決まり|きまり|ルール|制約|制限|規則|入れないの|しないの|入れないこと|しないこと)(?:は|を|が|も)?)、?(?:もう|今後は?|今は)?、?(?:いらな|要らな|いりません|要りません|不要|やめ|止め|廃止|撤廃|解除|なくな|無くな|なくし|無くし|なし|無し|終わり|終了)" +
        "|もう[^、。]{0,6}(?:入れて|入って|組んで|して|つけて)も?、?$FINE")
    // 尋ねる形（文の終わり）。頼む形（「〜してもらえませんか」「〜にできますか」「〜してもらっていいですか」）は決まりの頼み
    private val ASKING = Regex("(?:す|た|る|い|の|ん|う)か$|っけ$|(?:です|ます)よね$|なぜ|どうして|(?:誰|だれ)が")
    private val ASKING_FOR = Regex("(?:もらえ|くれ|いただけ|頂け|願え|(?:に|願い|ねがい)(?:でき|出来)|もらって(?:も)?(?:いい|良い|よい|よろしい|大丈夫))(?:ます|ません|ない|る|です|でしょう)?(?:か|でしょうか|ですか)?$")
    // 起きたことの報告（「遅番が5回以上になっていて困っています」「先月は6回以上ありました」）
    private val REPORTED = Regex("(?:回|日|度)(?:以上|以下|まで)?(?:に|も)?なって(?:い)?(?:て|る|ます|ました)|(?:回|日|度)(?:以上|以下|も)?(?:が|は)?(?:あり|入り|なり)ました")
    // すぐ後ろの文の取り消し・言い直し（「古い設定は取り消して」は別の話）と、例外
    private val OLD_ONE = Regex("(?:古い|前の|以前の|これまでの|今までの|既存の|元の|先月の)[^。]*")
    private val UNDONE = Regex("取り消|取消|キャンセル|撤回|なかったこと|無かったこと|忘れて|無視して|やっぱり|やっぱ|やはり|間違え|まちがえ|訂正(?!は|も|な|不要)|先月までの|前の話|昔の")
    private val EXEMPT = Regex("^(?:ただし|但し|ただ|でも|けど|だけど|もっとも)|例外|だけは|(?:とき|時|場合|日|人|方)(?:は|だけ|には|なら)[^。]*(?:て(?:も)?(?:いい|良い|よい|大丈夫|ok|構)|ok|可|除く|除い|別|入れます|入ります|もらいます|入れる)")
    private val ONLY = Regex("以外|(?<!た)しか(?![しもた])")
    private val WHO_TAIL = Regex("(さん|様|君|くん|ちゃん|氏|グループ|メンバー|職員|スタッフ|の人|担当|者)$")
    private val SOFT = Regex("できれば|出来れば|なるべく|できるだけ|出来るだけ|可能なら|可能な限り|可能であれば|極力|望ましい|避けたい|控えたい|基本|原則|できたら|出来たら")
    private val ORDER = Regex("前の日|前日|の前に|の前は|の前の|前には")
    private val DAYS_ON = Regex("翌々日|翌翌日|次の次の|[2-9二三四五六七八九]日(?:後|あと)")
    private val SAME_DAY = Regex("同じ日|同日|一緒|同時|組み合わせ|組合せ|ペア")
    private val UPPER = Regex("(?<!今|いま|これ|それ|月)まで|以下|以内|上限|最大|多くて|(超え|こえ|越え|上回ら)(ない|ません|ず|ぬ)")
    private val UNDER = Regex("未満|より少な|よりも少な")
    private val LOWER = Regex("以上|最低|少なくとも|下限|は必要|欠かさ|下回ら(ない|ません|ず|ぬ)")
    private val EXACT = Regex("ちょうど|きっかり|ぴったり|固定(?!休)")
    // 向きの語を使わない上限・下限の言い方は、向きの語に直してから見る（中の「ダメ」「ない」を回数の打ち消しと読まない）。[CAPS]＝「まで」（「2回が限度」「2回を超えたらダメ」「2回より多くしない」「2回しか入れない」「2回だけ」「MAX2回」）、
    //   [FLOORS]＝「以上」（「2回未満にならないように」「2回を切らない」「2回より減らさない」）
    private const val NOT_SO = "[^、。]{0,8}?(?:な(?:い|く)(?!と(?:困|こま|いけ|だめ|ダメ|駄目)|て(?:は|も|いい)|ちゃ)|ません|(?<!必)ず(?!つ)|ぬ|だめ|ダメ|駄目|ng|不可|禁止|困|無理|避け|やめ|控え)"
    private val CAPS = Regex("限度|限界|(?:超え|こえ|越え|上回)(?!ても|てい|なけ)$NOT_SO|より(?:も)?(?:多|増や)$NOT_SO|しか(?!な|あり)$NOT_SO|(?<=[回日度])だけ(?!は|で(?:も|は|な)|じゃ)|max|マックス|最高|最多")
    private val FLOORS = Regex("未満(?:に|は|で)?(?:は|も)?$NOT_SO|より(?:も)?(?:少な|減ら)$NOT_SO|(?<=[回日度])[をが]?(?:切|割)(?:ら|っ|る)$NOT_SO")
    private fun directed(c: String) = CAPS.replace(FLOORS.replace(c, "以上"), "まで")
    // 許す話（「2回入れても大丈夫」「2回でもいい」「1回もなくても問題ない」）は、下限とも上限とも読める
    private val PERMITS = Regex("(?:て|で)も、?(?:大丈夫|だいじょうぶ|いい|良い|よい|ok|構|かま|問題|可)|なくて(?:いい|良い|よい|大丈夫|ok|構|かま|問題)")
    // 「3回は入れて」「2回はほしい」: 「は」で受けて頼む数は下限（「3回は多い」「3回は入れない」は違う）
    private const val WISHED = "入れて(?!も|い[るた])|入れ(?:る(?!な)|たい|ます|よう)|いれて(?!も|い[るた])|ほしい|欲しい|確保|必要|休ませ|休みに[しす]|取らせ|とらせ|つけて(?!も)|付けて(?!も)|あげて|組んで(?!も)|入って(?!も|い[るた])|割り?当てて(?!も)|作って|作る|つくる"
    private val WANTED = Regex("$WISHED|(?<!と|は)必ず")
    private val AT_LEAST = Regex("(?:回|日|度)(?:くらい|ぐらい)?は[^、。]{0,10}?(?:$WISHED|お願い|に[しす])")
    /** 回数の話 [c]（[tail]＝その数から後ろ）が、向きの語を使わずに下限を言っているか（「3回は入れて」「2日は夜勤」）。 */
    private fun atLeast(h: AiInput.Heard, k: Int, c: String, tail: String): Boolean = !denies(tail) && !PERMITS.containsMatchIn(c) &&
        (AT_LEAST.containsMatchIn(c) || h.said.wordsOf(k).any { w -> Regex("(?:回|日|度)は${Regex.escape(w)}(?:[、。にでをと]|$)").containsMatchIn(c) })
    private fun worded(c: String) = UPPER.containsMatchIn(c) || LOWER.containsMatchIn(c) || UNDER.containsMatchIn(c) || EXACT.containsMatchIn(c)
    private val CHANGE = Regex("に変|に増|に減|にして|へ変|へ増|へ減|から(?:増|減|変)")
    private val TOGETHER = Regex("そろ|揃|同じ日|一斉|全員が出|全員出勤|みんなで|全員で|合同|集ま")
    private val ALL_HANDS = Regex("そろ|揃|一斉|全員|みんな|合同|集ま")
    private val EXCEPT = Regex("以外|除|のぞ|抜き|ぬき|ほか")
    // 「出勤・勤務」は、休みの役割のシフトを除いた日の言い方（「休 以外」の行に当たる）
    private val WORKDAY = Regex("出勤|勤務(?!表)|働(?!き方)")
    private val REST_TOGETHER = Regex("(そろって|揃って|一斉に|一緒に|同時に|同じ日に|全員が|全員で|みんなが|みんなで)(休(?!み?(以外|を除|をのぞ))|有給|有休)|休み(を|が)?(そろ|揃|合わせ|あわせ)|全員休み|一斉休")
    private val RUN = Regex("連勤|連続勤務|連続出勤|連続で勤務|連続して勤務|続けて勤務|続けて出勤|勤務が続|出勤が続")
    // シフトの語と連勤の語の間に挟まってよいもの（「夜勤は最大2連勤」「夜勤を3日以上続けて勤務」）
    private const val RUN_LINK = "(は|の|が|も|を|で)?(最大|最長|最高|多くても?|原則|基本)?(で)?[\\d一二三四五六七八九十]*(日|回)?(間)?(以上|以内|まで)?(の)?"
    private val STREAK = Regex("連続|連勤|連休|続けて|続く|続か|続け(?=な|ま)|(?<!引き)(?<![引手])続き")
    private val HEADCOUNT = Regex("[\\d一二三四五六七八九十]+(人|名)(は|が)?(以上|以下|まで|必要|ほしい|欲しい|体制|配置|確保|ずつ|いる|入れ|出勤|にし|にする|に変|。|$)")
    private val GAP = Regex("空け|間隔|おきに|日おき|日あけ|日開け")
    private val ASKS_COUNT = Regex("ですか|ますか|\\?|教えて|何回|どれくらい|どのくらい|いくつ")
    private val MONTHLY = Regex("毎月|ひと月|[1一]か月|(?<![\\d一二三四五六七八九十])月(に|あたり|当たり|間)?[\\d一二三四五六七八九十]+(回|日)|(?<![\\d一二三四五六七八九十])月に")
    private val WISH_WORD = Regex("希望|休みたい|休ませて|入りたい")

    private const val TO_AVOID = "この入口で入るのは「禁止の並び」（必ず守る）だけです。できるだけ守る決まりは、年間マスターの⑤「回避の並び」で入れます"
    private const val TO_WANT = "この入口で入るのは「禁止の並び」だけです。続けたい並びは、年間マスターの⑤「守るとよい並び」で入れます"
    private const val TO_PAIR = "同じ日の組み合わせは、年間マスターの④「グループペア禁止」で入れます（グループ単位の決まりです）"
    private const val TO_ONE = "並びや期間の決まりは担当できる全員に効きます。1 人だけの都合は、月次条件の希望・拡張希望か、年間マスターの③「回数（1人あたり）」で入れます"
    private const val TO_GROUP = "並びや期間の決まりは担当できる全員に効きます（グループだけには絞れません）。グループの回数は年間マスターの③「回数（1人あたり）」の「グループ一括設定」、グループの人数・日数の決まりは④で入れます"
    private const val TO_COUNT = "「指定シフト以外の日」は、そのシフトに入らない日を数える決まりです。シフトそのものの回数は、この入口の「期間の制約」（全員）か、年間マスターの③「回数（1人あたり）」の「グループ一括設定」で入れます"
    private const val TO_REST = "「全員がそろう日」は、全員が出勤する日を作る決まりです。休みをそろえる決まりは入れられません。同じ日の休みは、勤務表の下の「希望の一括操作」で希望として入れます"
    private const val TO_WEEKDAY = "この入口の決まりは曜日を選べません。曜日ごとの休み・シフトは、勤務表の下の「希望の一括操作」で希望として入れます"
    private const val TO_UPPER = "この入口の「期間の制約」は「何回以上」だけです。1 人あたりの月の上限は年間マスターの③「回数（1人あたり）」、同じシフトを空ける日数は⑤「シフトの間隔」で入れます"
    private const val TO_FREE = "そのシフトの無い日を数える決まりは「指定シフト以外の日」です（グループごと・毎週か第○週）。「ベテランは毎週、夜勤以外を2日以上」のように、グループを付けて言い直してください"
    private const val TO_SPAN = "期間の制約は 1 つの期間だけには絞れません。その期間だけの休み・シフトは、勤務表の下の「希望の一括操作」で希望として入れます"
    private const val TO_MONTH = "「個人の回数」は 1 か月の回数だけです。週・期間ごとの決まりは、担当できる全員に効く「7日の中に○回以上」の形で入れます"
    internal const val COUNT_QUESTION = "回数を尋ねる文のようです（決まりは入れません）。今の設定は、年間マスターの③「回数（1人あたり）」で見られます"
    /** 全員・グループの月の回数を言った文への案内（この入口の「個人の回数」は 1 人ずつ）。 */
    internal val EVERYONE_COUNT = AiInput.Rejected("全員・グループの月の回数",
        "この入口で入るのは 1 人ずつの回数だけです。全員・グループの月の回数は、年間マスターの③「回数（1人あたり）」の「グループ一括設定」で入れます")
    /** 1 人だけの並びの決まりを言った文への案内。 */
    internal val ONE_PERSON = AiInput.Rejected("1 人だけの決まり", TO_ONE)

    /** この入口では受けない話（連勤・1 日の人数・シフトの間隔・同じ日の組み合わせ・希望）の文から AI が作った、欄の欠けた行か＝聞き返さずに捨てる。別の文で言ったシフト [shifts]・職員 [staff] の行は捨てない。 */
    fun elsewhere(h: AiInput.Heard, shifts: List<Int>, staff: Int? = null, groupRow: Boolean = false): Boolean {
        val all = h.said.sentences
        // 「全員がそろう日」は「同じ日・一緒」と言う決まり＝グループの行 [groupRow] では、同じ日の言い方を手がかりにしない
        // 日を言わない「夜勤なしを希望」（[monthLong]）は、希望の入口では入らない話＝希望の話として捨てると、どちらの入口でも入らない
        val wish = staff == null || !monthLong(h, staff, shifts.singleOrNull())
        val cues = listOfNotNull(RUN, HEADCOUNT, GAP, SAME_DAY.takeIf { !groupRow }, WISH_WORD.takeIf { wish })
        val cue = all.filter { s -> cues.any { it.containsMatchIn(s) } }
        return when {
            cue.isEmpty() -> false
            shifts.isNotEmpty() -> cue.any { h.said.shiftsSaid(it).containsAll(shifts) }
            staff != null -> cue.any { h.said.names(it, staff) }
            else -> cue.size == all.size
        }
    }

    /** 「全員がそろう日」の話に読める文か（「そろう」「全員」など。「同じ日」だけでは、同じ日の組み合わせの話と見分けられない）。 */
    fun togetherTalk(h: AiInput.Heard): Boolean = ALL_HANDS.containsMatchIn(h.said.text)

    /** 間隔・同じ日の組み合わせを言った文の、同じシフトを並べただけの行（「夜勤と夜勤の間は3日空ける」→「禁止|夜勤|夜勤」）。案内に任せて捨てる。 */
    fun sameShiftElsewhere(h: AiInput.Heard, k: Int): Boolean =
        h.said.sentences.any { s -> (GAP.containsMatchIn(s) || SAME_DAY.containsMatchIn(s)) && k in h.said.shiftsSaid(s) }

    /** シフト [k] の話が月あたりの回数か（「夜勤は月8回まで」）。数える日数の無い「期間」の行は、日数を聞かずに③へ案内する。 */
    fun monthly(h: AiInput.Heard, k: Int): Boolean = MONTHLY.containsMatchIn(h.said.aroundShift(k))

    /** 連勤の上限（「5連勤まで」「6連勤は禁止」）を、休みの役割のシフト [rest] を数える「期間の制約」に直す問い（N 連勤まで＝N+1 日の中に休みを 1 回以上）。「6連勤は禁止」は 5 連勤までなので、文の数とその 1 つ前の両方を札にする。 */
    fun consecutive(st: MagiState, h: AiInput.Heard, rest: String, covered: (Int?) -> Boolean): AiInput.Rejected? {
        // 出勤のシフト 1 つの連続を言った連勤（「夜勤は2連勤まで」）は、同じシフトの並びの問い（[sameShiftRuns]）に任せる
        val runs = h.said.cued(RUN).filter { runShift(st, h, it.clause) == null }
        if (runs.isEmpty()) return null
        val c = runs.joinToString("。") { it.talk }
        val max = st.dayCount - 1
        val forbids = negates(c) && !UPPER.containsMatchIn(c)
        // 札は、連勤の語に付けて言った数だけ（別の決まりの「2回以上」の 2 は札にしない）
        val said = runs.flatMap { it.counts }.filter { it in 1..max }.distinct().sorted()
        // 同じ決まりがもう読めていれば聞かない: 数を言っていればその数（禁止の言い方なら 1 つ前も）の行、言っていなければ休みを数える期間の行
        if (if (said.isEmpty()) covered(null) else said.all { n -> covered(n) || (forbids && n >= 2 && covered(n - 1)) }) return null
        val cards = said.flatMap { n ->
            listOfNotNull(if (forbids && n >= 2) AiInput.Option("${n - 1}連勤まで（${n}連勤にしない）", "${n - 1}") else null,
                AiInput.Option("${n}連勤まで（${n + 1}連勤にしない）", "$n"))
        }.distinctBy { it.value }
        return AiInput.Rejected("連勤|?", "連勤の上限は「期間の制約」に直して入れます（数えるのは $rest だけです）", listOf("連勤", "?"),
            AiInput.Ask(1, "何連勤までにしますか？", AiInput.AskType.NUMBER, cards, min = 1, max = max, unit = "連勤"))
    }

    private fun workShifts(st: MagiState, h: AiInput.Heard, part: String) = h.said.shiftsSaid(part).filter { st.shifts[it].role != com.magi.app.model.ShiftRole.Rest }

    /** 連勤の語のある節 [clause] が、出勤のシフト 1 つの連続の話（「夜勤は2連勤まで」「日勤の連勤は3日まで」）ならそのシフト。シフトが連勤の語に係らない節（「夜勤も含めて連勤は5日まで」「連勤は5日まで、夜勤は月8回まで」）は、全体の連勤の話＝null。 */
    private fun runShift(st: MagiState, h: AiInput.Heard, clause: String): Int? = workShifts(st, h, clause).singleOrNull()
        ?.takeIf { k -> h.said.wordsOf(k).any { w -> Regex(Regex.escape(w) + RUN_LINK + "(" + RUN.pattern + ")").containsMatchIn(clause) } }

    /** 出勤のシフト 1 つの連続を言った連勤の文（「夜勤は2連勤まで」）の、そのシフト。同じシフトの並びとして「何日まで続けてよいか」を聞く。 */
    fun sameShiftRuns(st: MagiState, h: AiInput.Heard): List<Int> = h.said.cued(RUN).mapNotNull { runShift(st, h, it.clause) }.distinct()

    /** 連勤の上限 [n] は担当できる全員に効く＝職員・グループを言った連勤の話は、全員の決まりかを確かめる。 */
    fun consecutiveWho(st: MagiState, h: AiInput.Heard, n: Int, line: String): AiInput.Rejected? {
        // 誰の話かは、連勤を言った節までで見る（「連勤は5日まで、山本さんの希望休は優先する」の山本さんは別の話）
        val c = h.said.cued(RUN).filter { runShift(st, h, it.clause) == null }.joinToString("。") { it.upTo }
        val row = ok("連勤|$n")
        return when {
            signed(st, h) || named(st, h, c) -> ask(line, "連勤の上限は担当できる全員に効きます", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる（${n}連勤まで）", row), AiInput.Option("入れない（1 人だけの話）", note("1 人だけの決まり（${n}連勤まで）", TO_ONE))))
            groupsIn(st, c).isNotEmpty() -> ask(line, "連勤の上限は担当できる全員に効きます（グループだけには絞れません）", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる（${n}連勤まで）", row), AiInput.Option("入れない（グループだけの話）", note("グループだけの決まり（${n}連勤まで）", TO_GROUP))))
            else -> null
        }
    }

    /** ルールの文の一部 [part] で職員の名前（[i] を渡せばその人）を言っているか。シフトの名前・記号の中の字（シフト「山本番」の「山本」）は名前に数えない＝長い語から伏せてから探す。 */
    fun named(st: MagiState, h: AiInput.Heard, part: String, i: Int? = null): Boolean =
        h.said.names(st.shifts.indices.flatMap { h.said.wordsOf(it) }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }.fold(part) { t, w -> t.replace(w, "□".repeat(w.length)) }, i)

    // 日数の違う人（「夜勤は2日連続まで。ただし山本さんは1日まで」）
    private val OTHER_RUN = Regex("(?:は|が|も|だけ|のみ|なら)(?:最大|最長|多くても?)?(?<![0-9月週に])[1-9一二三四五六七八九]日(?:間|連続|続けて)?(?:まで|以内|が(?:上限|限度))")
    private val BUT_FOR = Regex("^(?:ただし|但し)|除い|除く|は別|例外")
    private val SIGNED = Regex("^[^、]{2,16}?(?:です|でございます|と申します|と言います|といいます|さん|様|より|から)$")
    /** 書いた本人が名乗った文か（「山本です。連休は3日までにしてください」「山本さんから。…」）。 */
    private fun signed(st: MagiState, h: AiInput.Heard) = h.said.sentences.firstOrNull()?.let { SIGNED.matches(it) && h.said.shiftsSaid(it).isEmpty() && AiInput.numbersIn(it).isEmpty() && named(st, h, it) } == true

    /** 同じ読み取りの、主語を持つ別の行: 職員の回数の行（[staff]）かグループの日数の行（[group]）と、その行のシフト・数。 */
    class Owner(val staff: Int?, val group: Int?, val shifts: List<Int>, val numbers: List<Int>)

    private const val POSSESSIVE = "^[^、,。はがをもにで]{0,14}の"
    /** 誰の話かを見る文 [part] から、同じ読み取りの別の行（[others]）の主語を伏せる: 「5日の中に休みを1回以上入れて、佐藤さんの遅番は月6回までにする」の佐藤さんは、期間の行（[mine]）の話ではない。
     * 名前の区切りにその行のシフトと数があり、確かめる行はほかの区切りで言い切っているときだけ。文の頭の「佐藤さんは」は後ろにも掛かりうるので、確かめる行が後ろに続くなら「の」で自分のシフトに付いた名前だけを伏せる。 */
    private fun withoutOwners(st: MagiState, h: AiInput.Heard, part: String, others: List<Owner>, mine: (String) -> Boolean): String {
        if (others.isEmpty()) return part
        fun veil(seg: String, later: Boolean): String {
            val said = h.said.shiftsSaid(seg); val nums = AiInput.numbersIn(seg)
            return others.filter { o -> o.numbers.isNotEmpty() && said.containsAll(o.shifts) && nums.containsAll(o.numbers) }.fold(seg) { t, o ->
                val words = if (o.staff != null) AiInput.fold(st.staff[o.staff].name).let { name -> (0..name.length - 2).map { name.substring(it, it + 2) } }
                    else listOf(st.groups[o.group!!].name, st.groups[o.group].kigou).map(AiInput::fold).filter { it.length >= 2 }
                val at = words.map { t.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return@fold t
                val own = o.shifts.flatMap { h.said.wordsOf(it) }.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
                if (later && !Regex("$POSSESSIVE(?:$own)").containsMatchIn(t.substring(at))) t else words.fold(t) { u, w -> u.replace(w, "◆".repeat(w.length)) }
            }
        }
        val parts = part.split('。')
        val first = parts.indexOfFirst(mine)
        return parts.withIndex().joinToString("。") { (at, sentence) ->
            // 決まりを言い切った文より後ろの、別の行の文（「夜勤は2日連続まで。山本さんの夜勤は月4回まで」）
            if (first in 0 until at && !mine(sentence)) return@joinToString veil(sentence, false)
            val cut = ArrayList<String>()
            for (piece in Regex("[^、,]*[、,]?").findAll(sentence).map { it.value }.filter { it.isNotEmpty() }) {
                val open = cut.lastOrNull()?.let { h.said.shiftsSaid(it).isEmpty() && AiInput.numbersIn(it).isEmpty() } == true
                if (open) cut[cut.size - 1] = cut.last() + piece else cut += piece
            }
            val home = cut.map(mine)
            cut.indices.joinToString("") { n ->
                val seg = cut[n]
                if (home[n] || home.indices.none { it != n && home[it] }) return@joinToString seg
                veil(seg, later = (n + 1 until cut.size).any { home[it] })
            }
        }
    }

    /** 文の一部 [part]（[AiSentence.text] の形）で言ったグループ（名前、2 文字以上の記号）。シフトと同じ記号（グループ「Pｼ」とシフト「Pｼ」）はシフトの語として読む＝数えない。 */
    internal fun groupsIn(st: MagiState, part: String): Set<Int> {
        val shifts = st.shifts.flatMap { listOf(it.kigou, it.name) }
        val words = st.groups.map { it.name } + shifts
        return st.groups.indices.filter { g ->
            val sym = st.groups[g].kigou
            AiInput.saidAlone(part, st.groups[g].name, words) || (sym.length >= 2 && shifts.none { AiInput.fold(it) == AiInput.fold(sym) } && AiInput.saidAlone(part, sym, shifts))
        }.toSet()
    }

    /** 「以外」「しか」が並びのシフトに掛かる言い方か（「休み以外入れない」「日勤しか」「それ以外は」）。人・グループを除く「新人以外は」は数えない。 */
    private fun only(st: MagiState, h: AiInput.Heard, c: String): Boolean = ONLY.findAll(c).any { m ->
        val pre = c.substring(0, m.range.first)
        m.value != "以外" || h.said.endsWithShift(pre) || !(WHO_TAIL.containsMatchIn(pre) || st.groups.any { pre.endsWith(AiInput.fold(it.name)) } || h.said.names(pre.takeLast(3)))
    }

    // 並びを許す言い方（「はいいけど」「はOK」）
    private val ALLOWED = Regex("$FINE|可(?!能)|入れて(?!も)")
    private val MEANT = Regex("^(?:に|を|は|が)?(?:必ず)?(?:し(?:て|、|たい|ます|ないと|なければ|なくて)|する|なる|なり|入れ(?:る|た|ます|、|ないと|なければ)|もら|お願|必要)")
    private fun denied(o: AiSentence.Order) = negates(o.tail)

    private val BAN_TITLE = Regex("[^\\p{L}\\p{N}]*(?:(?:次|以下|下)の)?(?:(?:並び|順番?|シフト|組み?合わせ)(?:の|は|で|を)?)?(?:禁止|厳禁|ng|不可|だめ|ダメ|駄目|(?:入れ|並べ|続け|し)(?:ない|ては?(?:いけない|だめ|ダメ|ならない))|(?:入れ|並べ)たくない|避け(?:る|たい))な?(?:の|する|にする)?" +
        "(?:シフトの?)?(?:並び方?|順番?|組み?合わせ|パターン|もの|シフト|こと|事項)?(?:です|は(?:以下|次|下)(?:の(?:とおり|通り))?(?:です)?)?[^\\p{L}\\p{N}]*")
    private const val N_RUN = "([0-9]{1,2}|[一二三四五六七八九十])"
    private const val RUN_DENIED = "(?:の?(?:シフト|勤務|並び))?(?:は|を|が|も|で|に|には|と)?(?:入れない|入れません|しない|しません|させない|させません|続けない|続けません|ならない|なりません|禁止|だめ|ダメ|駄目|ng|不可|なし|避ける|やめる)" +
        "(?:で|に|と|こと|よう|する|して|します|したい|ほしい|お願いします|ください|下さい|です|だ|ね)*"
    private const val RUN_CAPPED = "(?:の?(?:シフト|勤務))?(?:が|は|を)?(?:まで|以内|限度|上限)(?:に|で|と|が|なら|する|して|します|したい|ほしい|お願いします|ください|下さい|です|だ|ね|大丈夫|ok|可|いい|良い|よい)*"
    private const val RUN_CAP = "、?(?:最大|最長|最高|多くても?|長くても?)?(?:でも?)?"
    private const val RUN_ON = "(?:の?連続|連勤|続けて|続き|(?=続け(?:ない|ません)))"
    /** 同じシフト [k] の連続を日数で言い切った話で、[n] 個並べた禁止がそのとおりか（「3連続は禁止」「3日以上続けない」「2連続まで」＝3 個、「夜勤の次の日に夜勤は入れない」＝2 個）。
     * 1 つずれやすいので、連続を言った所がどれもこの形で数も合うときだけ true（ほかは続けてよい日数を聞く）。並べて言った別の決まり（「夜勤の次の日は日勤を入れない。夜勤は2日連続まで」）は見ない。 */
    private fun runAsSaid(st: MagiState, h: AiInput.Heard, k: Int, n: Int): Boolean {
        val w = h.said.wordsOf(k).sortedByDescending { it.length }.joinToString("|", "(?:", ")") { Regex.escape(it) }
        val end = "($RUN_CAPPED|$RUN_DENIED)"
        val shapes = (listOf("$w(?:は|の|を|が|も)?$RUN_CAP(?:$N_RUN(?:日|回|夜)?間?(?:以上)?$RUN_ON|(?:連続|続けて)(?:で|して|は)?$RUN_CAP$N_RUN(?:日|回|夜)?間?)(?:で|して|の|は)?(?:以上)?(?:で|の|は)?(?:$w)?$end",
            "$N_RUN(?:日|回|夜)?間?(?:以上)?$RUN_ON(?:で|して|の)?(?:以上)?(?:で|の)?$w$end") +
            if (st.shifts[k].role != com.magi.app.model.ShiftRole.Rest) emptyList() else listOf("連休(?:は|を|が|も)?$RUN_CAP$N_RUN(?:日間?(?:以上)?|以上)?$end", "$N_RUN(?:日)?(?:以上)?の?連休(?:以上)?$end")).map(::Regex)
        val twice = Regex("$w(?:の|を(?:し|入れ)た)(?:次の日|翌日|あと|後)(?:に|は|も|には)?、?(?:また)?$w$RUN_DENIED")
        /** 言い切った形で数も合えば true、連続の話なのに形か数が合わなければ false、連続の話でなければ null。 */
        fun fits(part: String): Boolean? {
            if (n == 2 && twice.matches(part)) return true
            val m = shapes.firstNotNullOfOrNull { it.matchEntire(part) } ?: return if (STREAK.containsMatchIn(part)) false else null
            val got = m.groupValues.drop(1).filter { it.isNotEmpty() }
            val said = AiInput.numeral(got.first()) ?: return false
            return n == if (Regex(RUN_CAPPED).matches(got.last())) said + 1 else said
        }
        val seen = h.said.about(shifts = listOf(k)).split('。').map { it.trim('、', '!') }.filter { it.isNotEmpty() }.flatMap { part ->
            if (fits(part) == true) listOf(true) else part.split('、').filter { it.isNotEmpty() }.let { cs ->
                if (cs.size == 1) listOf(fits(part)) else cs.map { c -> if ("連休" in c && st.shifts[k].role != com.magi.app.model.ShiftRole.Rest) null else h.said.shiftsSaid(c.replace("連休", if (st.shifts[k].role == com.magi.app.model.ShiftRole.Rest) c else "＿")).let { ks -> if (k in ks) fits(c) else if (ks.isNotEmpty() || COURTESY.containsMatchIn(c)) null else false } } }
        }
        return seen.any { it == true } && seen.none { it == false }
    }

    /** 並びの禁止 [ks]（シフトの番号の並び）。確かめは 1 つずつ聞き、[done]（済んだ確かめの印）に無いものを続けて聞く（「できれば」と「前の日」の両方がある文は、強さと順の両方）。 */
    fun forbidden(st: MagiState, h: AiInput.Heard, ks: List<Int>, line: String, done: String = "", others: List<Owner> = emptyList(), written: Boolean = true): AiInput.Rejected? {
        val sym = ks.map { st.shifts[it].kigou }
        val row = "禁止|" + sym.joinToString("|")
        val seq = sym.joinToString("→")
        fun todo(mark: Char) = mark !in done
        val same = ks.distinct().size == 1
        val c = h.said.about(shifts = ks.distinct())
        // 打ち消しかどうかは、文に付けた「?」を戻して見る（[AiSentence.sentences] は文の終わりの記号を持たない。「夜勤にしません？」は問い）
        val asked = c.split('。').joinToString("。") { p -> if (p.isNotEmpty() && h.said.text.indexOf(p).let { it >= 0 && h.said.text.getOrNull(it + p.length) == '?' }) "$p?" else p }
        // 誰の話かは、別の行の主語（「…入れないで、山本さんの夜勤は月3回まで」の山本さん）を伏せて見る。伏せて誰の話でもなくなった行は、ほかの確かめの答えを読み直すとき（別の行はもう見えない）にも聞かない＝済みの印 w を先に付ける
        val who = withoutOwners(st, h, c, others) { p -> if (same && STREAK.containsMatchIn(c)) STREAK.containsMatchIn(p) else h.said.shiftsSaid(p).containsAll(ks) }.let { w -> if (same && STREAK.containsMatchIn(c)) w.split('。').let { ps -> ps.take(ps.indexOfLast(STREAK::containsMatchIn) + 1) }.joinToString("。") else w }
        val lone = signed(st, h) || (same && h.said.sentences.any { p -> STREAK.find(p)?.let { named(st, h, p.substring(0, it.range.first)) } == true })
        val free = if (todo('w') && who != c && !lone && !named(st, h, who) && groupsIn(st, who).isEmpty()) "w" else ""
        fun yes(mark: Char, r: String = row) = ok(r, done + free + mark)
        // 文で言った並び（[AiSentence.orders]）と行を照らす。[told]＝行のとおりに言った所（同じシフトを重ねた頭は、文が日数・連続を言っているとき）
        val orders = if (same) emptyList() else c.split('。').flatMap { h.said.orders(it) }
        val lead = ks.takeWhile { it == ks[0] }.size
        val told = orders.filter { it.shifts == ks.drop(lead - 1) && (lead == 1 || lead in AiInput.numbersIn(c) || "続" in c) }
        fun arrow(p: List<Int>) = p.joinToString("→") { st.shifts[it].kigou }
        // 「【禁止】。夜勤→日勤。遅番→日勤」「入れてはいけない並び。…」: 並べた並びの上の見出しが、入れないことを言い切っている
        val lines = h.said.sentences
        val any = st.shifts.indices.flatMap { h.said.wordsOf(it) }.distinct().sortedByDescending { it.length }.joinToString("|", "(?:", ")") { Regex.escape(it) }
        val bare = Regex("[^\\p{L}\\p{N}]*(?:[0-9]{1,2}[.):、]?)?$any(?:(?:→|⇒|➡|[-=]>|の?(?:次の日|翌日|あと|後|次)(?:に|の)?、?)$any)+(?:など|等)?[^\\p{L}\\p{N}]*")
        val banned = !same && lines.indices.filter { n -> h.said.orders(lines[n]).any { it.shifts == ks } }.let { at -> at.isNotEmpty() && at.all { n ->
            val head = (n - 1 downTo 0).firstOrNull { h.said.orders(lines[it]).isEmpty() }?.let(lines::get).orEmpty()
            BAN_TITLE.matches(head) && bare.matches(lines[n]) && lines.take(n).none { h.said.names(it) } } }
        val runs = same && todo('r') && !(written && runAsSaid(st, h, ks[0], ks.size))
        if (!runs && (same || banned || negates(asked))) doubt(h, told.map { it.clause }.ifEmpty { listOf(c) }.joinToString("。"), line, row, "並び（$seq）", "この並び（$seq）を禁止しますか？", done, "n", general = same)?.let { return it }
        return when {
            // 同じシフトの連続は 1 つずれやすい（「2日連続まで」は 3 つ並べて禁止）＝文の日数どおりの行でなければ、続けてよい日数で選ぶ（[written]＝AI が書いた行か）
            runs -> ask(line, "同じシフトを続ける決まりは、続けてよい日数で確かめます", "${sym[0]} は何日まで続けてよいですか？",
                (1..4).map { n -> AiInput.Option("${n}日まで（${n + 1}日は続けない）", yes('r', "禁止|" + List(n + 1) { sym[0] }.joinToString("|"))) })
            // 「翌々日」「2 日後」は間の日を問わない決まり＝続いた日の並びでは言えない
            ks.size == 2 && !same && todo('x') && DAYS_ON.containsMatchIn(c) -> ask(line, "文に「翌々日」「2日後」などの言い方があります（禁止の並びは、すぐ次の日だけに効きます）", "次の日に ${sym[1]} を入れない決まりにしますか？", listOf(
                no("並び（$seq）"), AiInput.Option("次の日の決まりで入れる", yes('x'))))
            // 2 つの決まりのシフトを AI が入れ違えた行（どのシフトも文で言っているのに、どの 1 文もまとめては言っていない。札で選んだシフトは文に無い＝当たらない）
            !same && todo('x') && h.said.sentences.size > 1 && h.said.sentences.none { h.said.shiftsSaid(it).containsAll(ks) } && h.said.shiftsSaid(h.said.text).containsAll(ks) ->
                ask(line, "並びのシフトを別々の文で言っています", "この並び（$seq）を禁止しますか？", listOf(AiInput.Option("禁止する（$seq を入れない）", yes('x')), no("並び（$seq）")))
            // 行の順が文と逆（「遅番の次の日は日勤を入れない」に 日勤→遅番 の行）
            !same && todo('o') && told.isEmpty() && orders.any { it.shifts == ks.reversed() } -> ask(line, "文では「${arrow(ks.reversed())}」の順で言っています", "どちらの順を禁止しますか？", listOf(
                AiInput.Option("${sym[1]} の次の日に ${sym[0]}", yes('o', "禁止|${sym[1]}|${sym[0]}")), AiInput.Option("${sym[0]} の次の日に ${sym[1]}", ok(row, done + free + "ox"))))
            // 行の並びを文は言っていない: 2 つの並びを 1 行につないだ（「遅番の次の日は日勤も夜勤もなし」に 遅番→日勤→夜勤）、別々の並びから取り合わせた、「夜勤→休み→日勤」の途中を抜いた
            !same && todo('x') && told.isEmpty() && orders.isNotEmpty() && ks.all { k -> orders.any { k in it.shifts } } -> orders.filter { denied(it) }.let { ds -> ds.filter { ks.containsAll(it.shifts) }.ifEmpty { ds } }.map { it.shifts }.distinct().let { ps ->
                ask(line, "文で言っている並びと、行の並びが合いません", "どの並びを禁止しますか？", listOfNotNull(
                    if (ps.isEmpty()) null else AiInput.Option("${ps.joinToString("・", transform = ::arrow)}（文のとおり）", ps.joinToString("\n") { p -> yes('x', "禁止|" + p.joinToString("|") { st.shifts[it].kigou }) }),
                    AiInput.Option(if (ks.size > 2) "$seq と ${ks.size} 日続く並びだけ" else seq, yes('x')), no("並び（$seq）"))) }
            // 「休み以外入れない」「日勤しか入れない」は、その並びだけにしたい話
            !same && todo('n') && only(st, h, c) -> ask(line, "文に「以外」「しか」の言い方があります（その並びだけにしたい話かもしれません）", "この並び（$seq）を禁止しますか？", listOf(
                AiInput.Option("禁止する（$seq を入れない）", yes('n')), AiInput.Option("禁止しない（この並びにしたい）", note("続けたい並び（$seq）", TO_WANT))))
            !same && todo('n') && !negates(asked) && !banned -> ask(line, "文に「入れない」「禁止」などの言い方がありません", "この並び（$seq）を禁止しますか？", listOf(
                AiInput.Option("禁止する（$seq を入れない）", yes('n')), AiInput.Option("禁止しない（この並びにしたい）", note("続けたい並び（$seq）", TO_WANT))))
            // 「日勤→遅番はOK、遅番→日勤はNG」の 日勤→遅番: 打ち消しは別の並びの話
            // 「夜勤の次の日は休みにして、日勤は入れない」の 夜勤→休み も同じ
            !same && todo('n') && told.isNotEmpty() && told.all { !negates(it.tail) && (ALLOWED.containsMatchIn(it.tail) || MEANT.containsMatchIn(it.tail) && orders.any(::denied)) } -> ask(line, "文では、この並びを「OK」「そうしたい」と言っています", "この並び（$seq）を禁止しますか？", listOf(
                no("並び（$seq）"), AiInput.Option("禁止する（$seq を入れない）", yes('n'))))
            todo('s') && SOFT.containsMatchIn(c + (if (banned) lines.filter { BAN_TITLE.matches(it) }.joinToString("") else "")) -> ask(line, "文に「できれば」などの言い方があります", "必ず守る決まりとして入れますか？", listOf(
                AiInput.Option("必ず守る決まりで入れる", yes('s')), AiInput.Option("できるだけ守る決まりにしたい", note("できるだけ避けたい並び（$seq）", TO_AVOID))))
            ks.size == 2 && !same && todo('o') && ORDER.containsMatchIn(c) -> ask(line, "文に「前」の言い方があるので、順を確かめます", "どちらの順を禁止しますか？", listOf(
                AiInput.Option("${sym[0]} の次の日に ${sym[1]}", yes('o')), AiInput.Option("${sym[1]} の次の日に ${sym[0]}", yes('o', "禁止|${sym[1]}|${sym[0]}"))))
            !same && todo('d') && SAME_DAY.containsMatchIn(c) -> ask(line, "文に「同じ日」などの言い方があります", "日をまたぐ並び（$seq）の決まりですか？", listOf(
                AiInput.Option("日をまたぐ並びで入れる", yes('d')), AiInput.Option("同じ日の組み合わせの話", note("同じ日の組み合わせ", TO_PAIR))))
            todo('w') && (lone || named(st, h, who)) -> ask(line, "禁止の並びは担当できる全員に効きます", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる", yes('w')), AiInput.Option("入れない（1 人だけの話）", note("1 人だけの決まり（$seq）", TO_ONE))))
            todo('w') && groupsIn(st, who).isNotEmpty() -> ask(line, "禁止の並びは担当できる全員に効きます（グループだけには絞れません）", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる", yes('w')), AiInput.Option("入れない（グループだけの話）", note("グループだけの決まり（$seq）", TO_GROUP))))
            else -> null
        }
    }

    /** 決まりを言った所 [part]（「。」でつないだ文の一部）と、すぐ後ろに続くシフトを言わない文に、そのまま入れてよいか決まらない言い方（取り消し・例外・尋ねる形・「禁止ではない」・報告）があれば、[question] を確かめる（済んだ印は q と [also]）。 */
    private fun doubt(h: AiInput.Heard, part: String, line: String, row: String, label: String, question: String, done: String, also: String = "", general: Boolean = false): AiInput.Rejected? {
        if ('q' in done) return null
        val clauses = part.split('。').filter { it.isNotEmpty() }
        val next = h.said.trailing { s -> clauses.any { it in s } }.map { OLD_ONE.replace(it, "＿") }
        val c = NOT_NEGATION.replace(part, "＿")
        val keep = AiInput.Option("この決まりを入れる", ok(row, done + 'q' + also))
        return when {
            next.any { UNDONE.containsMatchIn(it) } -> ask(line, "すぐ後ろの文に、取り消し・言い直しの言い方があります", question, listOf(no(label), keep))
            WAIVED.containsMatchIn(c) -> ask(line, "文に「禁止ではない」「しなくていい」「でも大丈夫」などの言い方があります（決まりにしない話かもしれません）", question, listOf(no(label), keep))
            REPORTED.containsMatchIn(c) -> ask(line, "起きたことの報告のようです（決まりの頼みかを確かめます）", question, listOf(no(label), keep))
            clauses.any { p -> (h.said.questioned(p) || ASKING.containsMatchIn(p)) && !ASKING_FOR.containsMatchIn(p) } -> ask(line, "尋ねる文のようです（決まりの頼みかを確かめます）", question, listOf(keep, no(label)))
            next.any { EXEMPT.containsMatchIn(it) } || (general && h.said.sentences.any { p -> (clauses.none { it in p } && BUT_FOR.containsMatchIn(p)) || (STREAK.containsMatchIn(part) && p.split('、').any { c -> !STREAK.containsMatchIn(c) && OTHER_RUN.containsMatchIn(c) && h.said.shiftsSaid(part).containsAll(h.said.shiftsSaid(c)) }) }) -> ask(line, "すぐ後ろの文に、例外の言い方があります（例外は入りません。いつも同じに効きます）", question, listOf(AiInput.Option("例外なしで入れる", ok(row, done + 'q' + also)), no(label)))
            else -> null
        }
    }

    /** 曜日を言った話 [part] の決まり [line]: 決まりに曜日は入らない＝曜日を落として入れるかを、ほかの確かめより先に聞く（済んだ印は y）。 */
    fun weekday(h: AiInput.Heard, part: String, line: String, done: String): AiInput.Rejected? =
        if ('y' in done || !h.said.weekday(part)) null
        else ask(line, "この入口の決まりに曜日は入りません（どの曜日にも同じに効きます）", "曜日を決めずに入れますか？", listOf(
            AiInput.Option("曜日を決めずに入れる", ok(line, done + 'y')), AiInput.Option("入れない（曜日ごとの話）", note("曜日ごとの決まり", TO_WEEKDAY))))

    private val WINDOW_WITHIN = Regex("(?<![0-9一二三四五六七八九十])([0-9]{1,2}|[一二三四五六七八九十]{1,3})日間?以内")
    /** 回数の話 [c]（[tail]＝その数から後ろ）が「N 回以上」ではない言い方か（上限・未満・ちょうど・「N回以上入れない」）。 */
    private fun notAtLeast(c: String, tail: String) = (UPPER.containsMatchIn(c) && !LOWER.containsMatchIn(c)) || UNDER.containsMatchIn(c) || EXACT.containsMatchIn(c) || (LOWER.containsMatchIn(c) && denies(tail))

    /** 期間の制約: [days] 日の中にシフト [k] を [min] 回以上。確かめは [forbidden] と同じく 1 つずつ続けて聞く。 */
    fun period(st: MagiState, h: AiInput.Heard, days: Int, k: Int, min: Int, line: String, done: String = "", others: List<Owner> = emptyList()): AiInput.Rejected? {
        val sym = st.shifts[k].kigou
        val row = "期間|$days|$sym|$min"
        fun todo(mark: Char) = mark !in done
        // 向きは回数を言った区切りで見る（「休みは2回以上、夜勤は4回まで」を混ぜない）。誰の話かは文で見る
        // 数える幅に付いた「以内」（「6日以内に休みを1回は」）は回数の上限の語ではない＝向きを見る前に伏せる（回数に付いた「1回以内」は残る）
        fun unwindowed(p: String) = WINDOW_WITHIN.replace(p) { m -> if (AiInput.numeral(m.groupValues[1]) == days) "＿" else m.value }
        val on = h.said.onShift(k)
        val c = directed(unwindowed(h.said.aroundCount(min, on = on) ?: h.said.aroundShift(k)))
        val tail = directed(unwindowed(h.said.afterCount(min, on = on) ?: c))
        // 別の行の主語（「…入れて、佐藤さんの遅番は月6回まで」の佐藤さん）は伏せて見る（[forbidden] と同じ）
        val said = h.said.about(shifts = listOf(k))
        val who = withoutOwners(st, h, said, others) { p -> k in h.said.shiftsSaid(p) && AiInput.numbersIn(p).let { days in it || min in it } }
        val free = if (todo('w') && who != said && !named(st, h, who) && groupsIn(st, who).isEmpty()) "w" else ""
        fun yes(mark: Char) = ok(row, done + free + mark)
        // 「N日は」の形で読んだ回数（[AiInput.RuleSaid]。「7日のうち2日は夜勤に入れない」）は、その話が打ち消しなら上限の話かもしれない＝向きを確かめる
        val shaped = min in h.ruleSaid.counts && min !in h.said.counts && negates(c)
        val exact = EXACT.containsMatchIn(c); val under = UNDER.containsMatchIn(c) || (LOWER.containsMatchIn(c) && denies(tail)) || shaped
        // 向きの語が無い: 休み（「休みは週2日」）と、頼む形（「1回は日勤を入れて」）は「以上」と読める。ほか（「夜勤は週2回で」「2回入れても大丈夫」）は、上限の話かもしれない＝向きを選んでもらう
        val vague = !worded(c) && !atLeast(h, k, c, tail) && ((st.shifts[k].role != com.magi.app.model.ShiftRole.Rest && !WANTED.containsMatchIn(c)) || PERMITS.containsMatchIn(c) || denies(tail))
        doubt(h, h.said.countTail(min, null, on).ifEmpty { said }, line, row, "期間の制約（$sym）", "$days 日の中に $sym を $min 回「以上」で入れますか？", done, general = true)?.let { return it }
        // 「週に2日は夜勤以外」「夜勤を入れない日を2日以上」: そのシフトの無い日を数える話＝この行だと逆に増える
        val outside = if (todo('e')) h.said.outside(k, min) else emptySet()
        if (outside.isNotEmpty()) return outside.sorted().map { st.shifts[it].kigou }.let { xs -> ask(line, "文では「${xs.joinToString("・")} 以外」の日を数えています（この行だと $sym を増やす決まりになります）", "どちらの決まりですか？", listOfNotNull(
            if (days == 7 && outside.size < st.shifts.size) AiInput.Option("${xs.joinToString("・")} 以外の日を毎週 $min 日以上（グループを選ぶ）", ok("以外|?|毎週|${xs.joinToString("、")}|$min")) else null,
            AiInput.Option("$days 日の中に $sym を $min 回以上", yes('e')),
            AiInput.Option("入れない（$sym の無い日を数える話）", note("${xs.joinToString("・")} 以外の日の決まり", TO_FREE)))) }
        return when {
            // 2 つの決まりの数を AI が入れ違えた行（その回数を別のシフトと同じ区切りで言っている、そのシフトの話の日数が別の数）
            todo('x') && (h.said.strays(min, k) || h.said.strayWindow(days, k) || h.said.strayPair(days, min, k)) -> ask(line, "その回数・日数は、別の決まりの所で言っています",
                "「$days 日の中に $sym を $min 回以上」で入れますか？", listOf(AiInput.Option("このまま入れる", yes('x')), no("期間の制約（$sym）")))
            todo('u') && (notAtLeast(c, tail) || shaped) -> ask(line, when {
                exact -> "文に「ちょうど」などの言い方があります（この入口の期間の制約は「何回以上」だけです）"
                under -> "文に「未満」「以上は入れない」などの言い方があります（上限の話かもしれません）"
                else -> "文に「まで」「以下」などの上限の言い方があります"
            }, "$days 日の中に $sym を $min 回「以上」で入れますか？", listOf(AiInput.Option("$min 回以上で入れる", yes('u')), when {
                exact -> AiInput.Option("ちょうど $min 回にしたい", note("ちょうどの決まり（$days 日の中に $sym を $min 回）", TO_UPPER))
                under -> AiInput.Option("上限（$min 回未満）にしたい", note("上限の決まり（$days 日の中に $sym を $min 回未満）", TO_UPPER))
                else -> AiInput.Option("上限（$min 回まで）にしたい", note("上限の決まり（$days 日の中に $sym を $min 回まで）", TO_UPPER))
            }))
            todo('u') && vague -> ask(line, "「以上」か「まで」かが文から決まりません（この入口の期間の制約は「何回以上」だけです）", "$days 日の中に $sym を $min 回「以上」で入れますか？", listOf(
                AiInput.Option("$min 回以上で入れる", yes('u')), AiInput.Option("上限（$min 回まで）にしたい", note("上限の決まり（$days 日の中に $sym を $min 回まで）", TO_UPPER)),
                AiInput.Option("ちょうど $min 回にしたい", note("ちょうどの決まり（$days 日の中に $sym を $min 回）", TO_UPPER))))
            todo('v') && ONE_SPAN.containsMatchIn(h.raw.about(listOf(k))) -> ask(line, "文では、決まった 1 つの期間の話をしています（この入口の期間の制約は、どの $days 日間にも効きます）", "どの $days 日の中にも $sym を $min 回以上で入れますか？", listOf(
                AiInput.Option("入れない（その期間だけの話）", note("1 つの期間だけの決まり（$sym）", TO_SPAN)), AiInput.Option("どの $days 日間にも入れる", yes('v'))))
            todo('w') && (signed(st, h) || named(st, h, who)) -> ask(line, "期間の制約は担当できる全員に効きます", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる", yes('w')), AiInput.Option("入れない（1 人だけの話）", note("1 人だけの決まり（$sym）", TO_ONE))))
            todo('w') && groupsIn(st, who).isNotEmpty() -> ask(line, "期間の制約は担当できる全員に効きます（グループだけには絞れません）", "全員の決まりとして入れますか？", listOf(
                AiInput.Option("全員の決まりで入れる", yes('w')), AiInput.Option("入れない（グループだけの話）", note("グループだけの決まり（$sym）", TO_GROUP))))
            else -> null
        }
    }

    /** 日数と回数の欄を取り違えた期間の行（文は「[days] 日の中に [min] 回」と言っている）: 入れ替えた行を選んでもらう。向き・誰の話かの確かめは、選んだ後に続けて聞く。 */
    fun swappedPeriod(st: MagiState, k: Int, days: Int, min: Int, line: String): AiInput.Rejected {
        val sym = st.shifts[k].kigou
        return ask(line, "日数と回数が、文と入れ替わっています", "「$days 日の中に $sym を $min 回以上」で入れますか？",
            listOf(AiInput.Option("$days 日の中に $min 回以上で入れる", ok("期間|$days|$sym|$min", "p")), no("期間の制約（$sym）")))
    }

    /** 回数を尋ねる文か（下限も上限も言っていない行で、上限を聞き返す代わりに案内する）。 */
    fun asksCount(h: AiInput.Heard, staff: Int): Boolean = ASKS_COUNT.containsMatchIn(h.said.about(staff = staff))

    /** 個人の回数: 文で言った側だけが [lo]・[hi] に入っている（言っていない側は空）。数 1 つが下限か上限かを言い方で確かめる。 */
    fun range(st: MagiState, h: AiInput.Heard, staff: Int, k: Int, lo: String, hi: String, line: String, span: Pair<Int, Int>? = null, done: String = ""): AiInput.Rejected? {
        val name = st.staff[staff].name; val sym = st.shifts[k].kigou
        fun row(a: String, b: String) = ok("回数|$name|$sym|$a|$b")
        // 別のシフトの回数と入れ違えた行（「夜勤は月3回まで、日勤は月2回まで」→ 日勤 3）
        if (listOf(lo, hi).mapNotNull { it.toIntOrNull() }.any { h.said.strays(it, k, staff = staff) })
            return ask(line, "その回数は、別のシフトと同じ区切りで言っています", "$name の $sym の回数として入れますか？",
                listOf(AiInput.Option("このまま入れる（${lo.ifEmpty { "－" }}〜${hi.ifEmpty { "－" }} 回）", row(lo, hi)), no("個人の回数（$name の $sym）")))
        val both = lo.isNotEmpty() && hi.isNotEmpty()
        val on = h.said.onShift(k)
        val one = if (both) null else lo.ifEmpty { hi }.toIntOrNull()
        // 「2人合わせて8回まで」「夜勤と遅番を合わせて10回まで」: この入口の回数は、1 人・1 シフトずつ
        if ('v' !in done && h.said.aroundShift(k, staff).split('。').any { p -> !EACH.containsMatchIn(p) && SUMMED.find(p)?.let { m -> m.value.any { it in "人名" } || h.said.shiftsSaid(p).size > 1 || h.said.beside(staff).size > 1 } == true })
            return ask(line, "文では、合わせた回数として言っています（この入口の回数は、1 人・1 シフトずつの決まりです）", "$name の $sym の回数として入れますか？",
                listOf(no("個人の回数（$name の $sym）"), AiInput.Option("このまま入れる（${lo.ifEmpty { "－" }}〜${hi.ifEmpty { "－" }} 回）", row(lo, hi))))
        // 数 1 つの行が、文の別の数に置き換わる話: 前の数・言い直す前の数（「3回までだったのを5回までに」）と、全員の数（「夜勤は月4回まで、佐藤さんだけ6回まで」の 4）＝後ろの数・本人の数を 1 枚目の札にする
        if (one != null && 'v' !in done) (countAfter(h, staff, k, one)?.let { it to "文では、$one 回を前の数（言い直す前の数）として言っています" }
            ?: h.said.ownCounts(staff, k, one).singleOrNull()?.let { it to "文では、$name は $it 回です（$one 回は${if (h.said.countPlaces(one).all(RUN::containsMatchIn)) "連勤" else "全員"}の話）" })?.let { (n, why) ->
            val low = n.let { h.said.aroundCount(it, staff, on) }?.let { LOWER.containsMatchIn(directed(it)) } ?: lo.isNotEmpty()
            fun card(v: Int, down: Boolean) = AiInput.Option("$v 回${if (down) "以上（下限）" else "まで（上限）"}", if (down) row("$v", "") else row("", "$v"))
            return ask(line, why, "$name の $sym は月に何回にしますか？", listOf(card(n, low), card(one, lo.isNotEmpty()), no("個人の回数（$name の $sym）")))
        }
        // 連勤の数（「連勤は5日まで、佐藤さんの遅番は月6回まで」の 5）は、個人の回数ではない
        if (one != null && 'v' !in done) h.said.countPlaces(one).let { ps -> if (ps.isNotEmpty() && ps.all { RUN.containsMatchIn(it) && k !in h.said.shiftsSaid(it) }) return ask(line, "その数は、連勤の話で言っています", "$name の $sym の回数として入れますか？",
            listOf(no("個人の回数（$name の $sym）"), AiInput.Option("このまま入れる（${lo.ifEmpty { "－" }}〜${hi.ifEmpty { "－" }} 回）", row(lo, hi)))) }
        listOf(hi, lo).firstNotNullOfOrNull { it.toIntOrNull() }?.let { n ->
            val part = h.said.countTail(n, staff, on).ifEmpty { h.said.aroundShift(k, staff) }
            doubt(h, part, line, "回数|$name|$sym|$lo|$hi", "個人の回数（$name の $sym）", "$name の $sym を月に ${lo.ifEmpty { "－" }}〜${hi.ifEmpty { "－" }} 回で入れますか？", done)?.let { return it }
            // 「週1回まで」「2週間に3回」「第1週は」「3連続まで」: この入口の個人の回数は 1 か月の決まりだけ（週・範囲は日付に直す前の文で見る）
            val span = h.raw.countTail(n, staff, h.raw.onShift(k), lead = true).ifEmpty { part }.let { s -> if (MONTHLY.containsMatchIn(s) || NOT_MONTH.containsMatchIn(s)) s else h.raw.sentences.firstOrNull { p -> k in h.raw.shiftsSaid(p) && !h.raw.names(p) &&
                ((STREAK.containsMatchIn(p) && OTHER_RUN.containsMatchIn(s)) || (WINDOW_DAYS.find(p)?.let { m -> m.groupValues.drop(1).mapIndexedNotNull { x, v -> AiInput.numeral(v)?.let { if (x == 0) it * 7 else it } }.firstOrNull() }?.let { it >= n } == true && atLeast(h, k, directed(s), directed(s)))) }?.let { "$it。$s" } ?: s }
            if ('v' !in done && NOT_MONTH.containsMatchIn(span) && !MONTHLY.containsMatchIn(span)) {
                val days = WINDOW_DAYS.find(span)?.let { m -> m.groupValues.drop(1).mapIndexedNotNull { n, v -> AiInput.numeral(v)?.let { if (n == 0) it * 7 else it } }.firstOrNull() } ?: if ("隔週" in span) 14 else if (Regex("(?<![今来先隔])週(?!目)").containsMatchIn(span) && "第" !in span) 7 else null
                val times = days?.let { st.dayCount / it }?.takeIf { it >= 2 }
                // 数 1 つの行の向きは、文の向きの語に合わせる（どちらも無い休みの「週休2日」は下限）
                val way = directed(part).let { d -> when {
                    both || denies(d) -> 0
                    !worded(d) && (st.shifts[k].role == com.magi.app.model.ShiftRole.Rest || atLeast(h, k, d, d)) -> 1
                    else -> (if (LOWER.containsMatchIn(d)) 1 else 0) - (if (UPPER.containsMatchIn(d)) 1 else 0) } }
                val a = if (way == 1) "$n" else if (way == -1) "" else lo
                val b = if (way == -1) "$n" else if (way == 1) "" else hi
                val open = way == 0 && !both && !denies(directed(part))   // 向きを言っていない（「週に2回」）
                val fits = times != null && (n * times) <= st.dayCount
                fun card(a: String, b: String, by: Int): AiInput.Option {
                    val x = a.toIntOrNull()?.let { "${it * by}" }.orEmpty(); val y = b.toIntOrNull()?.let { "${it * by}" }.orEmpty()
                    val said = when { x.isEmpty() -> "$y 回まで"; y.isEmpty() -> "$x 回以上"; else -> "$x〜$y 回" }
                    // 札で向きまで決まらないときは、あとで向きを聞く（印 v）
                    return AiInput.Option("月に $said${if (by > 1) "（$by 倍の目安）" else ""}", if (way != 0 || (open && fits)) row(x, y) else ok("回数|$name|$sym|$x|$y", done + 'v'))
                }
                val out = AiInput.Option("入れない（月の回数ではない）", note("月ではない期間の回数（$name の $sym）", TO_MONTH))
                // 月に直せない言い方（「3連続まで」「第1週は2回まで」）は、入れないほうを先に出す
                return ask(line, "文では、1 か月ではない期間・続ける日数の数として言っています（この入口の個人の回数は 1 か月の回数だけです）", "$name の $sym を、月の回数として入れますか？",
                    if (times == null || !fits) listOf(out, card(a, b, 1)) else listOfNotNull(card(a, b, times), if (open) card(b, a, times) else null, card(a, b, 1), out))
            } }
        if (both && lo != hi) {
            // 範囲を言い切った文（「3回以上5回以下にしてください」「4〜6回にして」「2回から3回までにして」）は、頼む形の「にして」で聞かない。
            //   聞くのは、今の数から変える言い方（「3回から5回に増やして」「3回を5回にして」）と、行の範囲が変える前の範囲のとき
            //   （「2〜3回から4〜6回に変えて」の 2〜3: 後ろに別の回数が続く、「ではなく」「でしたが」で受ける、「今までは」が付く）
            val change = changed(h, staff, k, lo, hi) ?: return null
            // 変える前の範囲を書いた行は、文が別に言った範囲・回数（変えた後）を先頭の札にする
            val next = change.next
            val asIs = AiInput.Option("$lo〜$hi 回", row(lo, hi))
            val why = if (change.worded) "文に「変える」「増やす」などの言い方があります" else "文の「$lo〜$hi」は、今までの回数として言っています"
            return ask(line, why, "$name の $sym は月に何回にしますか？", when {
                next == null -> listOf(asIs, AiInput.Option("上限を $hi 回", row("", hi)), AiInput.Option("下限を $hi 回", row(hi, "")), AiInput.Option("ちょうど $hi 回", row(hi, hi)))
                next.first != next.second -> listOf(AiInput.Option("${next.first}〜${next.second} 回", row("${next.first}", "${next.second}")), asIs, no("個人の回数（$name の $sym）"))
                else -> "${next.first}".let { n -> listOf(AiInput.Option("上限を $n 回", row("", n)), AiInput.Option("下限を $n 回", row(n, "")), AiInput.Option("ちょうど $n 回", row(n, n)), asIs) }
            })
        }
        val n = lo.ifEmpty { hi }.toIntOrNull() ?: return null
        // 向きは、その回数をこのシフトの話で言った所で見る（「10回以上。15回まで」の 10 と 15、「夜勤は6回まで、遅番は6回以上」の 6 を別々に）。そこに向きの語が無ければ、文の頭の見出し（「夜勤の上限は佐藤6回、山本7回」）を見る
        val own = directed(h.said.aroundCount(n, staff, on) ?: h.said.aroundShift(k, staff))
        val tail = directed(h.said.afterCount(n, staff, on) ?: own)
        val c = if (worded(own) || PAST_COUNT.containsMatchIn(own)) own else directed(h.said.heading(n, staff, on)) + "。" + own
        val under = c.contains("未満"); val exact = EXACT.containsMatchIn(c)
        val upper = UPPER.containsMatchIn(c); val lower = LOWER.containsMatchIn(c) || (!upper && atLeast(h, k, c, tail))
        // 「5回以上入れない」（＝4 回まで）、「6回以下にはしない」（＝7 回以上）は、語の向きと意味が逆
        val denied = denies(tail) && (upper || lower)
        // 下限と上限に同じ数: 0 回（入れない）と、「ちょうど」と言った文だけ、そのまま通す
        if (both) { if (n == 0 || exact) return null }
        else if (!under && !exact && !denied && (if (hi.isNotEmpty()) upper && !lower else lower && !upper)) return null
        val sides = listOf(AiInput.Option("$n 回以上（下限）", row("$n", "")), AiInput.Option("$n 回まで（上限）", row("", "$n")))
        val options = listOfNotNull(if (under && n >= 1) AiInput.Option("${n - 1} 回まで（$n 回未満）", row("", "${n - 1}")) else null,
            if (denied && lower && n >= 1) AiInput.Option("${n - 1} 回まで（$n 回以上は入れない）", row("", "${n - 1}")) else null,
            if (denied && upper && !lower) AiInput.Option("${n + 1} 回以上（$n 回以下にはしない）", row("${n + 1}", "")) else null) +
            (if (upper && !lower) sides.reversed() else sides) + AiInput.Option("ちょうど $n 回", row("$n", "$n"))
        val reason = when {
            under -> "「未満」はその数を含みません"
            denied -> "文に打ち消しの言い方があります（「以上」「まで」の向きが逆かもしれません）"
            both -> "下限と上限が同じ数です（文に「ちょうど」などの言い方がありません）"
            upper != lower -> "文の言い方（以上・まで）と読み取りの向きが合いません"
            else -> "「以上」か「まで」かが文から決まりません"
        }
        // 文は範囲で言っている（[span]）: その範囲を 1 枚目の札にする
        val whole = span?.let { (a, b) -> listOf(AiInput.Option("$a〜$b 回", row("$a", "$b"))) }.orEmpty()
        return ask(line, reason, "$name の $sym を月に「$n 回」、どう決めますか？", whole + options)
    }

    private val PAST_COUNT = Regex("(?:先月|前月|先々月|前回|昨年|去年|今(?!月)|いま|現在|現状)(?:は|が|の|に|で|も)?(?:月に?)?[0-9一二三四五六七八九十]|回も?(?:入っ|ある|あり|は?多い|は?少な)")
    private val EACH = Regex("それぞれ|各自|各々|おのおの|[1一]人(?:ずつ|あたり|当たり|につき)|ひとり(?:ずつ|あたり)")
    private val SUMMED = Regex("(?:(?:[2-9二三四五六七八九][人名](?:で|を|とも)?)?(?:合わせて|あわせて|合計(?:で|が|は)?|合算(?:で|して)?)|[2-9二三四五六七八九][人名]で(?:月に?)?)[^、。0-9]{0,4}[0-9一二三四五六七八九十]")
    // 月ではない期間・続ける日数（「週に」「7日の中に」「第1週」「月の前半」「1日から15日で」「年に」「3連続」）と、その幅の日数
    private val NOT_MONTH = Regex("週(?!末)|(?:[0-9]{1,2}|[一二三四五六七八九十]{1,3})日(?:間|の(?:中|うち|間))|日(?:から|[〜~－ー-])[0-9]{1,2}日|前半|後半|上旬|中旬|下旬|年(?:に|間)|連続|連勤|続けて")
    private val WINDOW_DAYS = Regex("([0-9]{1,2}|[一二三四五六七八九十]{1,3})週間|([0-9]{1,2}|[一二三四五六七八九十]{1,3})日(?:間|の(?:中|うち|間))")
    // 前の数を受ける言い方（「3回までだったのを」「3回までじゃなく」）と、言い直す語（「3回まで、いや5回まで」）
    private val ONE_BEFORE = Regex("^(?:回|日|度)(?:まで|以上|以下|以内)?(?:から(?!は)|で(?:は|も)?なく|じゃなく|でした(?!ら|っけ)|だった(?!ら|ので|から)|(?:だ|です|なんだ|なんです)(?:けど|けれど|が)|(?<!まで|以下|以内)なので|も(?:ある|あり|入っ)|は多|は少|(?:入って|なって)い|をやめ|を止め)")
    // 「今は4回までにしてください」の 4 は、頼む数
    private val ASKED_COUNT = Regex("^(?:回|日|度)(?:まで|以上|以下|以内)?(?:に|で|と|を)、?(?:し(?:て|たい|ます)|お?願|変|減|増|抑|希望)")
    private val NOW_BEFORE = Regex("(?:今は|今(?=[、,\\d])|いまは|いま|現在|現状)(?:は|が|の|も)?[、,]?(?:月に?|毎月)?$")
    private val REDONE = Regex("(?:^|[、。])(?:いや|いえ|やっぱり?|やはり|間違え|まちがえ|訂正|もとい)")
    /** 数 1 つの行の数 [n] が、[staff] の [k] の話で前の数・言い直す前の数としてだけ出てくるとき、その後ろの数（無ければ null）。範囲（「3回から5回まで」）は変える語があるときだけ。 */
    fun countAfter(h: AiInput.Heard, staff: Int, k: Int, n: Int): Int? {
        val c = h.raw.aroundShift(k, staff)
        val all = h.raw.sentences; val talk = c.split('。').filter { it.isNotEmpty() }
        val t = (talk + all.drop(all.indexOfLast { s -> talk.any(s::contains) } + 1).takeWhile { s -> h.raw.shiftsSaid(s).isEmpty() && (!h.raw.names(s) || h.raw.names(s, staff)) }).joinToString("。")
        val counts = ONE_COUNT.findAll(t).mapNotNull { m -> AiInput.numeral(m.groupValues[1])?.let { it to m.range } }.toList()
        if (counts.none { it.first == n } || (ranges(t, 0).any { it.range.first == n } && !CHANGE.containsMatchIn(t))) return null
        return counts.indices.filter { counts[it].first == n }.map { i ->
            val at = counts[i].second
            // 「夜勤4回まで（今は5回）」の 5 は今の回数＝手前で言った数
            val next = counts.drop(i + 1).firstOrNull { it.first != n } ?: return if (NOW_BEFORE.containsMatchIn(t.substring(0, at.first)) && !ASKED_COUNT.containsMatchIn(t.substring(at.last))) counts.take(i).lastOrNull { it.first != n }?.first else null
            if (!RANGE_WAS.containsMatchIn(t.substring(0, at.first)) && !ONE_BEFORE.containsMatchIn(t.substring(at.last)) && !REDONE.containsMatchIn(t.substring(at.last + 1, next.second.first))) return null
            next.first
        }.lastOrNull()
    }

    // 決まった 1 つの期間（「年末の1週間」「15日からの1週間」「第1週は」）
    private val ONE_SPAN = Regex("(?:年末|年始|月末|月初め?|上旬|中旬|下旬|初旬|最初|最後|初め|はじめ|終わり|お盆|正月|連休(?:中)?|日から|明け|あと|後|今|来|翌)の?(?:$N_RUN(?:週間|日間|日の(?:間|あいだ|うち|内|中))|週(?!に|間))|第[1-6一二三四五六]週")

    private const val NUM_UNIT = "(?:回|日|度)?"
    private const val NUM_ANY = "(?<![0-9一二三四五六七八九十])([0-9]{1,2}|[一二三四五六七八九十]{1,3})"
    // 範囲のすぐ後ろが、変える前の数を受ける言い方（「2〜3回から」「6〜8回ではなく」「2〜3回でしたが」「2回から3回までだったのを」「6〜8回は多いので」）
    private val RANGE_BEFORE = Regex("^(?:回|日|度)?(?:まで|以下|以内)?(?:程度|くらい|ぐらい|ほど)?(?:から|で(?:は|も)?なく|じゃなく|でした|だった|は多|は少|をやめ|を止め)")
    // 範囲のすぐ前が、前の数を言う語（「今までは2〜3回」「以前は月2〜3回」。「今までどおり2〜3回」は違う）と、今の数を言う語（「今は4〜5回」。「今月2〜3回」は違う）
    private val RANGE_WAS = Regex("(?:今まで|これまで|いままで|以前|従来|元は|元々|もともと|(?:先月|前月)(?:まで)?)(?:は|が|の|も)?[、,]?(?:月に?|毎月)?$")
    private val RANGE_NOW = Regex("(?:今は|現在|現状)(?:は|が|の|も)?[、,]?(?:月に?|毎月)?$")
    // 範囲の後ろに続く別の回数（「…から4〜6回に」「…を5回に」）。日付の「12月1日から」、副詞の「一度」は数えない
    private val MORE_COUNT = Regex("$NUM_ANY(?:回|[-‐–−ー－〜~～]$NUM_ANY|日(?=に(?:して|変|増|減)|へ(?:変|増|減)|以上|以下|以内|まで|くらい|ぐらい|程度|ほど))|(?<![0-9])[0-9]{1,2}度")
    // 範囲の形（どの数でも）: 「4〜6回」「4回から6回」「4回以上6回」「最低4回、最大6回」「3、4回」。日付の並び（「2日、3日」）は範囲にしない
    private val ANY_RANGE = Regex("$NUM_ANY(?:(?:回|度)?[、,・]|$NUM_UNIT(?:[-‐–−ー－〜~～]|から|(?:以上|より多く)[、,]?(?:月に?)?|(?:で|かつ|且つ)?[、,・]?(?:最大|最高|最多|多くても?|上限)(?:は|を|で|が)?))$NUM_ANY")
    private val LATER_ONE = Regex("$NUM_ANY(?:回|日)|(?<![0-9])([0-9]{1,2})度")
    private val MONTH_HEAD = Regex("[0-9]月$")
    private val ONE_COUNT = Regex("$NUM_ANY[回度]")

    /** 文で範囲 [range] を言った所: その文の中での前 [head]・後ろ [tail] と、話の中の順 [at]。 */
    private class Spot(val range: Pair<Int, Int>, val head: String, val tail: String, val at: Int)

    private fun before(s: Spot) = RANGE_WAS.containsMatchIn(s.head) || RANGE_BEFORE.containsMatchIn(s.tail)
    private fun now(s: Spot) = RANGE_NOW.containsMatchIn(s.head)

    /** 行の範囲を聞くとき: 文が別に言った範囲 [next]（無ければ null）と、変える語（「変える」「増やす」「にして」）があったか [worded]。 */
    private class Changed(val next: Pair<Int, Int>?, val worded: Boolean)

    /** 行の範囲 [lo]〜[hi] を聞くか（聞かずに通すなら null）: 変える語のある文で行の範囲を言い切っていないとき、または行の範囲が前の数で、文が別の範囲も言っているとき（「今まで月2〜3回でした。今月から4〜6回に」）。
     * 日ごとに開く前の文で見る（開くと「9〜11日」が日付の並びになり、範囲に見える）。 */
    private fun changed(h: AiInput.Heard, staff: Int, k: Int, lo: String, hi: String): Changed? {
        val own = (lo.toIntOrNull() ?: return null) to (hi.toIntOrNull() ?: return null)
        val c = h.raw.aroundShift(k, staff)
        val talk = c.split('。').filter { it.isNotEmpty() }
        val at = talk.flatMapIndexed { n, p -> spots(p, own, n) }
        // すぐ後ろに続く、シフトも別の人も言わない文（「今月から4〜6回にしてください」）も同じ話
        val all = h.raw.sentences
        val more = all.drop(all.indexOfLast { s -> talk.any(s::contains) } + 1).takeWhile { s -> h.raw.shiftsSaid(s).isEmpty() && (!h.raw.names(s) || h.raw.names(s, staff)) }
        val rest = (talk + more).flatMapIndexed { n, p -> ranges(p, n) }.filter { it.range != own }
        // 「今は4〜5回」は、頼んだ範囲が別にあるときだけ前の数（「以前は2〜3回でしたが今は4〜6回です」の 4〜6 は違う）
        val asked = (at + rest).any { !before(it) && !now(it) }
        fun was(s: Spot) = before(s) || (now(s) && asked)
        // 言い切った範囲＝前の数として言っていない・後ろに別の回数が続かない（後ろに添えた「（今までは2〜3回）」は続きに数えない）
        fun aside(head: String) = RANGE_WAS.containsMatchIn(head) || RANGE_NOW.containsMatchIn(head)
        if (at.any { s -> !was(s) && MORE_COUNT.findAll(s.tail).all { aside(s.tail.substring(0, it.range.first)) } }) return null
        // 変えた後の範囲: 行の範囲のすぐ後ろで言ったもの（無ければ、ほかで言った最後のもの）。範囲が無ければ後ろの回数 1 つ
        val others = rest.filterNot(::was)
        val from = (at.firstOrNull(::was) ?: at.firstOrNull())?.at
        val next = (others.firstOrNull { from != null && it.at > from } ?: others.lastOrNull())?.range
            ?: at.firstNotNullOfOrNull { s -> LATER_ONE.findAll(s.tail).mapNotNull { m -> AiInput.numeral(m.groupValues[1].ifEmpty { m.groupValues[2] }) }.lastOrNull() }?.let { it to it }
        val worded = CHANGE.containsMatchIn(c)
        if (!worded && !(at.isNotEmpty() && at.all(::was) && next != null)) return null
        return Changed(next, worded)
    }

    /** 変える話で、行の範囲 [lo]〜[hi] が変える前の範囲のとき、文が別に言った範囲（回数 1 つは同じ数の組）。変えた後の範囲を書いた行・聞かずに通す行は null。 */
    fun rangeAfter(h: AiInput.Heard, staff: Int, k: Int, lo: String, hi: String): Pair<Int, Int>? = changed(h, staff, k, lo, hi)?.next

    /** 文 [p]（話の [n] 番目）で言った範囲。日付の範囲（「12月1日から5日」）は除く。 */
    private fun ranges(p: String, n: Int): List<Spot> = ANY_RANGE.findAll(p).mapNotNull { m ->
        val a = AiInput.numeral(m.groupValues[1]); val b = AiInput.numeral(m.groupValues[2]); val head = p.substring(0, m.range.first)
        if (a == null || b == null || b <= a || MONTH_HEAD.containsMatchIn(head)) null else Spot(a to b, head, p.substring(m.range.last + 1), n * 10000 + m.range.first)
    }.toList()

    /** 文 [p]（話の [n] 番目）で、行の範囲 [own] を範囲として言った所（言っていなければ空）: 「3〜5回」「3回から5回まで」「3回以上5回以下」「最低3回、最大5回」「下限2回・上限4回」「3、4回」。 */
    private fun spots(p: String, own: Pair<Int, Int>, n: Int): List<Spot> {
        fun num(v: Int) = "(?<![0-9一二三四五六七八九十])(?:$v|${kanji(v)})"
        val a = num(own.first); val b = num(own.second)
        val gap = "(?:で|かつ|且つ|は入れて|にして)?[、,・]?(?:月に?)?"
        val least = "(?:最低|最少|少なくとも|下限)(?:は|を|で|が)?"; val most = "(?:最大|最高|最多|多くても?|上限)(?:は|を|で|が)?"
        val shapes = listOf("$a$NUM_UNIT[-‐–−ー－〜~～]$b", "$a(?:回|度)?[、,・]$b", "$a${NUM_UNIT}から$b${NUM_UNIT}(?:まで|以下|以内|の範囲|の間|のあいだ)",
            "$a$NUM_UNIT(?:以上|より多く)$gap$b$NUM_UNIT(?:以下|まで|以内)", "$b$NUM_UNIT(?:以下|まで|以内)$gap$a${NUM_UNIT}以上",
            "$least$a$NUM_UNIT$gap(?:で|、)?$most$b", "$most$b$NUM_UNIT$gap(?:で|、)?$least$a").map(::Regex)
        return shapes.flatMap { r -> r.findAll(p).map { Spot(own, p.substring(0, it.range.first), p.substring(it.range.last + 1), n * 10000 + it.range.first) } }
    }

    private fun kanji(n: Int): String = "一二三四五六七八九".let { d -> when {
        n in 1..9 -> d[n - 1].toString()
        n in 10..99 -> (if (n >= 20) d[n / 10 - 1].toString() else "") + "十" + (if (n % 10 > 0) d[n % 10 - 1].toString() else "")
        else -> "$n"
    } }

    /** 範囲で書いた回数の行の 2 つの数 [span] が、文では日付とも回数とも読める（「休みは9日から11日」）: 回数の範囲として入れるかを確かめる。 */
    fun spanOrDates(st: MagiState, staff: Int, k: Int, span: Pair<Int, Int>, line: String): AiInput.Rejected {
        val name = st.staff[staff].name; val sym = st.shifts[k].kigou
        return ask(line, "文の「${span.first}」「${span.second}」は、日付とも回数とも読めます", "$name の $sym は月に何回にしますか？",
            listOf(AiInput.Option("${span.first}〜${span.second} 回", ok("回数|$name|$sym|${span.first}|${span.second}")),
                AiInput.Option("入れない（日付の話）", note("希望", "日付で決める希望は、月次条件の「言葉で希望を入れる」で入れます"))))
    }

    /** 下限＞上限になる行（両方を文で言った）: 欄の取り違えとみなし、入れ替えた行を選んでもらう。 */
    fun swapped(st: MagiState, staff: Int, k: Int, lo: Int, hi: Int, line: String): AiInput.Rejected {
        val name = st.staff[staff].name; val sym = st.shifts[k].kigou
        return ask(line, "下限が上限より大きくなります", "$name の $sym は月に何回にしますか？",
            listOf(AiInput.Option("$hi〜$lo 回", ok("回数|$name|$sym|$hi|$lo")), no("個人の回数（$name の $sym）")))
    }

    /** 「指定シフト以外の日」（[all]=false）と「全員がそろう日」（true）。2 つの取り違え・「以外」の言い方が無い行・休みをそろえる話・上限の話・別のグループの日数を、1 つずつ確かめる（[done]＝済んだ確かめ）。 */
    fun groupDays(st: MagiState, h: AiInput.Heard, all: Boolean, group: Int, period: String, kigou: List<String>, n: Int, line: String, done: String = ""): AiInput.Rejected? {
        val g = st.groups[group].name
        val tail = "|$g|$period|${kigou.joinToString("、")}|$n"
        val row = (if (all) "全員" else "以外") + tail
        fun yes(mark: Char, r: String = row) = ok(r, done + mark)
        fun todo(mark: Char) = mark !in done
        val text = h.said.text
        val label = if (all) "全員がそろう日" else "指定シフト以外の日"
        val xs = kigou.joinToString("・")
        val on = { p: String -> groupsIn(st, p).let { if (it.isEmpty()) null else group in it } }
        doubt(h, h.said.countTail(n, null, on).ifEmpty { text }, line, row, "$label（$g）", "$g の決まり（$xs ${if (all) "を除く全員" else "以外"} $n 日以上）を入れますか？", done)?.let { return it }
        val ks = kigou.mapNotNull { AiInput.matchShift(st, it) }.toSet()
        val missing = if (groupsIn(st, text).size != 1 || ks.isEmpty()) emptySet() else h.said.outside(ks.first(), n) - ks
        val restRow = kigou.any { x -> st.shifts.any { it.kigou == x && it.role == com.magi.app.model.ShiftRole.Rest } }
        return when {
            todo('t') && all != TOGETHER.containsMatchIn(text) -> ask(line, if (all) "文に「そろう」「同じ日」などの言い方がありません" else "文に「そろう」「同じ日」などの言い方があります", "どちらの決まりですか？", listOf(
                AiInput.Option("各職員ばらばらの日でよい（指定シフト以外の日）", yes('t', "以外$tail")), AiInput.Option("全員が同じ日にそろう（全員がそろう日）", yes('t', "全員$tail"))))
            // 2 つの決まりの日数を AI が入れ違えた行（その日数を、別のグループの文でだけ言っている）
            todo('x') && (h.said.sentencesWith(n).let { ss -> ss.isNotEmpty() && ss.all { p -> groupsIn(st, p).let { it.isNotEmpty() && group !in it } } } ||
                h.said.countPlaces(n).let { ps -> ps.isNotEmpty() && ps.all { on(it) == false } }) ->
                ask(line, "その日数は、別のグループの話で言っています", "$g の決まりとして入れますか？", listOf(AiInput.Option("このまま入れる", yes('x')), no("$label（$g）")))
            !all && todo('o') && missing.isNotEmpty() -> (ks + missing).sorted().map { st.shifts[it].kigou }.let { full -> ask(line, "文では「${full.joinToString("・")} 以外」と言っています", "どのシフト以外の日を数えますか？", listOf(
                AiInput.Option("${full.joinToString("・")} 以外", yes('o', "以外|$g|$period|${full.joinToString("、")}|$n")), AiInput.Option("$xs 以外だけ", yes('o')))) }
            !all && todo('e') && !EXCEPT.containsMatchIn(text) && !(restRow && WORKDAY.containsMatchIn(h.said.aroundCount(n, on = on) ?: text)) -> ask(line, "文に「以外」「除く」などの言い方がありません", "「$xs 以外」の日を数える決まりですか？", listOf(
                AiInput.Option("$xs 以外の日を $n 日以上で入れる", yes('e')), AiInput.Option("入れない（そのシフトの回数の話）", note("シフトの回数（$g の $xs）", TO_COUNT))))
            all && todo('r') && REST_TOGETHER.containsMatchIn(text) -> ask(line, "文に「そろって休む」などの言い方があります（全員がそろう日は、全員が出勤する日の決まりです）", "全員が出勤する日をそろえる決まりですか？", listOf(
                AiInput.Option("全員が出勤する日を $n 日以上で入れる", yes('r')), AiInput.Option("入れない（休みをそろえる話）", note("休みをそろえる決まり（$g）", TO_REST))))
            todo('u') && directed(h.said.aroundCount(n, on = on) ?: text).let { notAtLeast(it, directed(h.said.afterCount(n, on = on) ?: it)) } -> ask(line, "文に上限・打ち消しの言い方があります（この決まりは「何日以上」だけです）", "$n 日「以上」で入れますか？", listOf(
                AiInput.Option("$n 日以上で入れる", yes('u')), AiInput.Option("入れない（上限の話）", note("上限の決まり（$label）", "「$label」は「何日以上」だけです（上限・ちょうどの決まりは入れられません）"))))
            else -> null
        }
    }

    /** 希望の言い方の手がかり（先のものが優先）。[restOnly]＝休みのシフトとして読んだ行にだけ当てる。 */
    private enum class WishCue(val regex: Regex, val reason: String, val no: String, val label: String, val text: String, val restOnly: Boolean = false) {
        // 文に名前が出てくるだけの人の行（「10日は佐藤さんの代わりに夜勤」に AI が書いた佐藤の行）: 言い方ではなく [AiInput.Heard.aside] で決める
        ASIDE(Regex("(?!)"), "文では、この職員は名前が出てくるだけです（本人の希望かを確かめます）", "入れない（本人の希望ではない）", "名前が出てくるだけの職員の行",
            "入れませんでした（本人の希望なら「○○さんは△日は休み」のように、名前から言うと入ります）"),
        CANCEL(Regex("取り消|取消|キャンセル|撤回|消して|消す|削除|なしに|無しに|なしで(?!す)|無しで(?!す)|やっぱりなし|やっぱり無し|やめ(?!に(?:上|あが|帰|来|出|終|切|退|決|知|教|連絡|返))|不要|いらな|要らな|変更|変えて|ずらし|振り替|振替|入れ替え|入れかえ|を(?:交代|交替|交換)|[をは][^、。]{1,10}と(?:交代|交替|交換)(?:し(?:ま|た|て(?:く|下さ|ほし|欲し|もら|いただ|頂|お願))|を?お?願|でき|希望)"),
            "文に取り消し・変更の言い方があります", "入れない（消す・変える話）", "希望を消す・変える",
            "この入口は希望を足すだけです。消す・変えるのは、月次条件の『希望シフト登録』で日を選んで行います"),
        NEG(Regex("以外|じゃなく|ではなく|でなく|ng|無理(?!なら|を?(言|い)っ)|不可|(だめ|ダメ|駄目)(?!なら)|(?:入れ|出られ|出れ|でき|休め|取れ|とれ|来られ|来れ)なくな|(?<!(?:朝|昼|夜|夕方|午前中?|午後|早朝|深夜|夜間)(?:は|に|には|も)?)(?:来られ|来れ)(?:ない|ません)(?!なら|場合|ようなら|ようでしたら)|(入れ|いれ|でき|出られ|出れ|休め|入れられ)(ない|ません)(?!なら|場合|とき|と(困|こま))|外して|はずして|避け|したくない|(?<!気に)しないで|禁止|なし(?!に)|無し(?!に)|困る|$UNWANTED"),
            "文に打ち消しの言い方（以外・できない など）があります", "入れない（そのシフト以外にしたい）", "そのシフト以外にしたい日",
            "「そのシフト以外」は、月次条件の『希望シフト登録』の拡張希望（この日はこのシフト以外）で入れます"),
        // 「9日休み、いや夜勤」: その日の話にシフトが 2 つあるときだけ、どのシフトかを聞く（[says]）
        REPHRASE(Regex(REDO_WORDS), "文に言い直しの言い方があります", "入れない", "言い直した希望", "入れませんでした"),
        MONTH(Regex("(?:来月|再来月|先月|翌月|前月|次の月)(?![^、。\\d]*?(?:[なるたい]ので|のため|だから|[るたい]から))"), "文に「来月」などの言い方があります（日は今のデータの月として読みます）", "入れない（別の月の話）", "別の月の希望",
            "この入口は今のデータの月の希望だけを入れます。別の月の希望は、その月のデータを開いてから入れます"),
        EITHER(Regex("どちらか|どっちか|いずれか|どれか"), "文に「どちらか」の言い方があります（入れた日はどれも必ず守る条件になります）", "入れない（どちらでもよい日）", "どちらかでよい希望",
            "「どちらか」の希望は入れられません（入れた希望は必ず守る条件になります）。どちらでもよい日は、できあがった勤務表を手で直せます"),
        // 期間の言い方が残った文の曜日（「水曜は休み、ただし15日まで」）: 言い方ではなく [AiSentence.limited] で決め、入れる日を選んでもらう
        LIMIT(Regex("(?!)"), "文に期間の言い方があります（曜日は、月のその曜日ぜんぶに読めます）", "入れない（期間を付けて言い直す）", "期間の決まらない曜日の希望",
            "期間のある希望は「15日以降の水曜は休み」のように、期間と曜日を続けて言うと入ります"),
        // もう片方の端の日を言わない範囲（「28日以降は休み」「3日まで休み」）: これも [AiSentence.limited] で決める
        OPEN_END(Regex("(?!)"), "文に「から」「以降」「まで」の言い方があります（もう片方の端の日が文にありません）", "入れない（日を言い直す）", "端の日だけを言った希望",
            "続く日の希望は「28日から31日まで休み」のように、始まりと終わりの日を言うと入ります"),
        // 日を分ける言い方（「土日は山本さんと佐藤さんが交代で休み」）: これも [AiSentence.limited] で決める
        DEALT(Regex("(?!)"), "文に「交代で」「1日ずつ」などの分け方があります（誰がどの日かは文から決まりません）", "入れない（日を言い直す）", "分け方だけを言った希望",
            "人ごとに日を分ける希望は「山本さんは9日と11日」のように、1 人ずつ日を言うと入ります"),
        DAY_AFTER(Regex("(?<!週|連休|休み|休暇|育休|産休|年|正月|盆|夏休み|冬休み|休職|療養|退院|研修|出張|gw|梅雨|忌引)明け"), "文に「明け」の言い方があります（そのシフトの次の日の話かもしれません）", "入れない", "「明け」の日",
            "「明け」の日は、月次条件の『希望シフト登録』でその日のシフトを選んで入れます"),
        HOLIDAY_WORK(Regex("(休日出勤|休日勤務|休出)(?!の?(代休|振替|振り替え|振休|代わり|かわり))"), "文に「休日出勤」の言い方があります（休みではなく出勤の話かもしれません）", "入れない（出勤の話）", "休日出勤の日",
            "出勤する日の希望は、月次条件の『希望シフト登録』でその日のシフトを選んで入れます", restOnly = true),
        PART(Regex("午前休|午後休|半休|半日|時間(?:休|有)|午前だけ|午後だけ|午前のみ|午後のみ|午前中(?:だけ|のみ)|午後から(?![^、。\\d]*?(?:ので|ため|だから))|早退|遅刻|(午前中?|午後|夕方|夜間?|お?昼|\\d{1,2}(?:時半?|:\\d\\d)(から|まで|より|以降|以後))(の|は|を|に|も|、|から|まで|より|以降)*(お?休|有)|(昼|朝)(は|だけ|のみ)、?お?休"), "文に半日・時間単位の言い方があります（希望は 1 日単位で入ります）", "入れない", "半日・時間単位の休み",
            "希望は 1 日単位です（半日・時間単位の休みは入れられません）", restOnly = true),
        AROUND(Regex("\\d日?(あたり|辺り|ごろ|頃|前後|付近|近辺|過ぎ|すぎ)"), "文に「ごろ」「あたり」などの言い方があります（その日ちょうどの希望として入ります）", "入れない（日が決まっていない）", "日の決まっていない希望",
            "希望は日を決めて入れます。日が決まったら、もう一度この入口か、月次条件の『希望シフト登録』で入れます"),
        // 今週・来週の後ろで、別の日と並べた数・範囲の始まりは日付でしかない（「来週は3日と5日が夜勤」）。「2日まで」「2日、夜勤に入ります」「今週のうち2日」は日数とも読める。
        //   「に」「が」ですぐシフトを言った数（「今週は6日に夜勤」）は [says] が日付として外す。「第1週は3日が夜勤」は聞くまま。その行の日の数だけを見る
        SPAN(Regex("(今週|来週|再来週|翌週|先週)(は|に|も|で)?(?<!\\d)[1-7]日(?!間|目|(と|や|、|,|・)\\d|から)|(第[1-6一二三四五六]週目?|[1-6一二三四五六]週目)(は|に|も|で)?(?<!\\d)[1-7]日(?!間|目)|(月|前半|後半|連休|期間|週間?|年末年始|日間)の((うち|中|なか)(の|で|に)?|どこか(で|に)?)、?\\d{1,2}日(?!に|の|から|まで|以|目)|今月(は|に|も|で)\\d{1,2}日(?!は|に|の|が|と|や|か|、|,|・|から|まで|間|目|以)"),
            "文の日の数は、日付とも日数とも読めます（その日付の希望として入ります）", "入れない（日数の話）", "日数の希望",
            NO_WEEK_COUNT),
        SOFT(Regex("できれば|出来れば|なるべく|可能なら|可能であれば|無理なら|無理でなければ|無理にとは|無理は(言|い)(い|え|わ)(ません|ない)|どちらでも|どっちでも|第2希望|第二希望|できたら|出来たら|余裕があれば"),
            "文に「できれば」などの言い方があります（希望は必ず守る条件として入ります）", "入れない", "弱い希望",
            "希望に強さの区別はありません（入れた希望は必ず守る条件になります）。入れない日は、できあがった勤務表を手で直せます"),
        // その日は会議・用事などの話だけで、シフトは別の日の話が言っている行（「水曜は会議、金曜は休み」の水曜）: 言い方ではなく [AiSentence.unrelated] で決める
        OTHER_TALK(Regex("(?!)"), "文では、この日は別の話です（このシフトは、ほかの日の話で言っています）", "入れない（別の話の日）", "別の話の日の行",
            "入れませんでした（希望なら「○○さんは△日は休み」のように、日とシフトを続けて言うと入ります）"),
    }

    /** 入れる日を、日の並びから選んでもらう手がかり（[AiSentence.limited]）。 */
    private val SPAN_CUES = setOf(WishCue.LIMIT, WishCue.OPEN_END, WishCue.DEALT)

    // 取り消し・打ち消しではない言い方: 他に無い・しない（「他は変更なしです」「キャンセルはしません」）、頼む形（「休みにできませんか」。「入れないかもしれません」は打ち消し）、前置き（「申し訳ありません」）、
    //   できないことの話（「予約が取り消せない」「避けられません」。「変更はできませんか」は取り消しのまま）、仮定の連絡（「変更の際はご連絡ください」「無理な場合は連絡ください」。「休みに変更になったら」は変更のまま）、
    //   休みの種類（「振替休日」）、結びの一言（「特に支障なしです」）
    private val NOT_CANCEL = Regex("(?:休め|取れ|とれ)ない(?:と|のは|の)(?:困|こま|まず|厳し|きつ|つら|辛)[^、。]*|(?:休め|取れ|とれ|もらえ|いただけ|頂け|でき)ない(?:もの)?かと?(?:相談|お願い|思|聞|の(?:相談|問い合わせ|希望|話))|(でき|いただけ|頂け|もらえ|貰え|くれ|願え|なり|入れ|いれ|休め|出られ|出れ|入れられ)(ない|ません)(か|でしょうか|ですか|ものでしょうか)(?=(ね|な)?([。!?、,.…)」』＿]|$))|申し訳(ない|ありません|ございません)" +
        "|無理(を|は|な|の)?(言|い)(っ|い|う)|無理(を|な|の)(お願|おねが)|無理(を|は)?(承知|申し)|無理(の|が)?な(い|く)|(それ|これ|その日|その他|上記)以外" +
        "|変更(が|は|等が)?(あれば|あったら|ありましたら|ある(時|とき|際))|(?<![にへ])変更(に(なったら|なれば|なりましたら)|(の|する)?(際|とき|時(?!間|期|刻)))|(取り消し?|取消し?|キャンセル|撤回|変更|削除)(は|も)?(不可|でき(ない|ません))(?!か|でしょうか|ですか)" +
        "|(返信|返事|連絡|返答|対応|確認|訂正|修正|診断書|証明書|書類)(は|も)?(不要|(い|要)りません)|(振替|振り替え|振替え)(休日|休暇|休み|休)|振休|代休|" +
        "(取り消し?|取消し?|キャンセル|撤回|変更|削除|訂正|修正)(の予定|の必要|点)?(は|も|が)?(し|あり|ござい)?(ません|ない|なし|無し)|(取り消し?|取消し?|キャンセル|変更)(の|す|する|がある|になる|になった)場合|(特に|ほかは|他は|ほかに|他に|以上|問題|支障|不都合|漏れ|抜け)(は|も)?(なし|無し|ありません|ないです)" +
        "|(取り消|取消)せ(ない|ません)(?!か|でしょうか|ですか)|キャンセル待ち|避けられ(ない|ません)(?!か|でしょうか|ですか)" +
        "|(無理|不可能?|だめ|ダメ|駄目|ng)(そう)?(な|の|で)?(場合|とき|時|際|なら|ならば|でしたら|であれば|ようなら|ようでしたら)は?[、,]?[^、,。\\d]*?(返信|返事|返答|回答|連絡|一報|教え|知らせ|伝え|相談)")
    // 希望とは別の用事の話（「残業なしの日勤」「会議なしなら休み」「日程が変更になったため」「残業はできません」）は、その希望の打ち消し・取り消しではない。用事の名前を挙げたものだけ伏せる
    //   ＝「今回なしで」「一旦なしで」「絶対なしで」「休暇なしで」「夜勤シフトは変更になりました」は、その希望の取り消し・打ち消しのまま（挙げていない語は聞く側）
    private val OWN_TOPIC = Regex("(残業|会議|委員会|勉強会|研修|面談|送迎|入浴|行事|用事)(?:は|が|も)?(?:なし|無し)" +
        "|(日程|予定|予約|旅行|行事|用事|約束|出張|研修|会議|委員会|勉強会|面談|面接|試験|授業|講習|受診|通院|診察|検査|手術|法事|結婚式|葬儀|試合|大会|発表会|参観|運動会)(?:は|が|も)(?:変更|キャンセル|取り消し|取消し?|中止|延期)に(?:なっ|なり)" +
        "|(残業|延長|超勤|時間外)(?:は|が|も)?(?:でき(?:ない|ません)|無理|不可|ng|だめ|ダメ|駄目)")
    // シフトの読めなかった行（[notAWish]）では、読めないシフトの名前に付く「なし」（「早番なしで」「当直なしで」）も伏せて、どのシフトかを聞く側へ回す（答えた行は言い方の確かめをもう一度通る）
    private val UNREAD_TOPIC = Regex("([\\p{IsHan}\\p{IsKatakana}ー]{2,})((は|が|も)?(なし|無し)|(は|が|も)(変更|キャンセル|取り消し|取消し?|中止|延期)に(なっ|なり))")
    // そのシフトに変える言い方（「24日を休みに変更してください」）は、その希望を入れる話＝取り消し・変更の確かめから外す（「24日の休みを変更」「休みを25日に変更」「休みに変更しないで」は聞く）
    private val TURNED_INTO = Regex("(?:希望)?(?:に|へ)(?:変更|変え|替え|振り替え|振替)(?!に?(?:なったら|なれば|なりましたら|なる(?:なら|場合|とき))|の?(?:場合|際|とき)|(?:を|は|も|が)?(?:し|せ|でき|出来|ら|て|る|こと|の)*(?:ない|ません|なく|なし|ず))")
    // ほかの日を除く言い方（「水曜は休み（11日以外）」）は、その日ではない日の希望の打ち消しではない
    private val OTHER_DAY = Regex("(?<!\\d)(?<!日[と、・や])(\\d{1,2})日以外")
    private val WISH_NOUN = Regex("(希望|申請)$")
    // ほかの日の話（「9日は休み、他は希望なしです」「それ以外の希望はなしです」）は、その希望の話ではない＝次の読点・次の日まで見ない（「ほかの人に」「あとで」「ほかの日に変更」は数えない）。
    //   「ほかに〜」は、無いと言い切る形だけ（「ほかに困ることはありません」。「ほかに方法がないので取り消してください」「他に入れる人がいれば外してください」はその希望の話）
    private val REST_CLAUSE = Regex("((他|ほか|あと|残り|のこり)(の日|の希望|の分)?(は|も)|(それ|これ|その日|その他|上記)以外の)[^、,。\\d]*|(他|ほか)に[^、,。\\d]*?(ありません|ございません|ない(です)?|なし(です)?|無し(です)?)(?=[。、,!?]|$)")
    // 働けない・外してほしい言い方。休み・有給の行では、「出勤・勤務」に付くか、どのシフトよりも前にあれば、休みがほしい理由（「9日は出勤できません」「9日は入れないので休みをください」）
    private val CANT_WORK = Regex("(入れ|いれ|でき|出来|出られ|出れ|入れられ|来られ|来れ)(ない|ません|なくな)|無理|不可|ng|だめ|ダメ|駄目|外して|はずして|避け|したくない|困る|$UNWANTED")
    /** 断りの言い方（「夜勤を入れたくない」「夜勤×」「夜勤はちょっと…」）。 */
    private const val UNWANTED = "たく(?:ない|ありません|ございません)|[×✕✖✗✘❌](?!\\d)|バツ|防ぎたい|遠慮(?:した|しま|させ|願)|はちょっと(?:です|[。.、!]|$)|(?:難し|むずかし|厳し|きつ|キツ|しんど)い(?:です|かも|と思|ので|[。、!]|$)"
    private val REFUSED = Regex(UNWANTED)
    private val EITHER = Regex("(?:と|や|・|、|,|/|か|または|もしくは)$")
    private val ONLY_THIS = Regex("しか[^、。]{0,6}?(?:ない|ません|無理)")
    private val ENDED = Regex("(?:です|ます|でした|ました|そう|とのこと|との事|よう|ので|ため|から|けど|が)*")
    private val DAY_NO = Regex("[0-9]{1,2}日")
    private val FOR_REASON = Regex("^[^、。0-9]{0,6}?(?:ので|から|ため|ですし)")
    /** 前のシフトとして言った語の後ろ（「夜勤→日勤」「夜勤を日勤に」）。 */
    private val TURNED_FROM = Regex("^の?(?:シフト|勤務|希望|予定)?(?:→|⇒|➡|[-=]>|を|から|(?:と(?:言|お?伝え|申|書|お願い|連絡)[^。、,0-9]{0,12}?|でした|だった)(?:が|けど|けれども?|の(?:を|が))[、,]?)お?")
    private val CHANGED = Regex("変更|変え|訂正|間違|まちがい|誤り")
    private val CARRIED = Regex("$CHANGED|移(?:し|動)|動か|ずら|振り?替|延期|取り?消|キャンセル|やめ|止め")
    /** その日の話 [t] を言い切らずに、同じ文の後ろで取り消し・変更を言ったか: 「9日休みと言いましたが、11日の夜勤に変更して」「9日の休みを、16日に変更して」「4日の休み、9日に変更して」「山本さんの9日の休みと花子さんの10日の休みはキャンセル」。 */
    private fun leftOpen(h: AiInput.Heard, t: AiSentence.Talk): Boolean {
        val rest = NOT_CANCEL.replace(h.said.restOf(t.at), "＿")
        fun open(tail: Regex) = h.said.endsWithShift(tail.replace(t.text, ""))
        return (SAID_THEN.containsMatchIn(t.text) && CHANGED.containsMatchIn(rest)) || (OPEN_TAIL.containsMatchIn(t.text) && open(OPEN_TAIL) && CARRIED.containsMatchIn(rest)) || (MOVED_ON.containsMatchIn(rest) && open(TALK_TAIL))
    }
    private val MOVED_ON = Regex("^[、,]?[0-9]{1,2}日(?:に|へ)(?:お?日程?を|と)?お?(?:$CARRIED|して(?:$|[。、]|ください|下さい|もら|貰|いただ|頂|ほし|欲し))")
    private val TALK_TAIL = Regex("(?:の(?:件|分))?(?:は|が|も|(?:なん|なの)?ですが|(?:なん|なの)?だ?けれ?ど)?[、,]?$")
    private val OPEN_TAIL = Regex("(?:シフト|勤務|希望)?(?:を(?:[0-9]{1,2}日(?:に|へ))?|と|や|および|及び)[、,]?$")
    private val SAID_THEN = Regex("(?:(?:と(?:言|お?伝え|申|書|お願い|連絡)|(?:お願い|連絡|申請|希望|提出)し|で(?:出|申)し)[^。、,0-9]{0,12}|でした|だった)(?:が|けど|けれども?)[、,]?$")
    private val TURNED_TO = Regex("^(?:シフト|勤務|希望)?(?:に|へ|で|$|[。、)])")
    private val MOVE = Regex("移して|移し(?:たい|ます)|動かし(?:て|たい|ます)|移動(?:して|します|したい|で?を?お願)")
    private val WISH_OBJECT = Regex("(?:希望|シフト|勤務|の日|分)*$")
    /** [p] に、日かシフトを動かす話があるか（「9日の夜勤を12日に移して」「休みを10日から13日に移動」）。「帰省先へ移動します」「風邪を移してしまう」「足を動かして」は違う。 */
    private fun moved(h: AiInput.Heard, p: String): Boolean = MOVE.findAll(p).any { m ->
        val pre = p.substring(0, m.range.first).substringAfterLast('。')
        fun wish(to: Int) = pre.substring(0, to).let { b -> WISH_OBJECT.replaceFirst(b, "").let { h.said.tailWord(it) != null || (it.length < b.length && !it.endsWith("を")) } }
        val wo = pre.lastIndexOf('を')
        if (wo >= 0) wish(wo) || ENDS_IN_DAY.containsMatchIn(pre.substring(0, wo)) else pre.indices.any { q -> (pre[q] in "はも" || (pre[q] == '、' && STARTS_WITH_DAY.containsMatchIn(pre.substring(q + 1)))) && wish(q) } }
    private val ENDS_IN_DAY = Regex("[0-9]日分?$")
    private val STARTS_WITH_DAY = Regex("^[0-9]{1,2}日")
    /** [p] で、シフト [k] を前のシフトとして言っているか（「14日 夜勤→日勤」「10日の夜勤を日勤にしてほしい」の夜勤）。 */
    private fun turnedFrom(h: AiInput.Heard, p: String, k: Int): Boolean = h.said.wordsOf(k).any { w -> Regex(Regex.escape(w)).findAll(p).any { m ->
        val rest = p.substring(m.range.last + 1)
        TURNED_FROM.find(rest)?.let { f -> h.said.headWord(rest.substring(f.value.length))?.let { x -> k !in h.said.shiftsSaid(x) && TURNED_TO.containsMatchIn(rest.substring(f.value.length + x.length)) } } == true } }
    private val WORK_WORD = Regex("(出勤|勤務|仕事|出社)(は|が|も|に|には|を)?$")
    // 後ろの文の手がかりの語のうち、前の希望の取り消し・打ち消しではないもの（[says]）: 打ち消して言った語（「無理ではありません」「キャンセルではないです」）と、
    //   休み・有給の行で理由を付けて働けないと言った文（「用事があるので無理です」「どうしても無理なので」＝休みがほしい理由）
    private const val TAKES_UP = "(やっぱり|やはり|それ|その日|これ|全部|すべて|全て|どれも|両方|どちらも|両日|当日|上記|先ほど|希望|絶対|本当|必ず|急遽|急|[別他日週月来今再翌前次]|[ぁ-ゖー＿、,])*"
    private val REASONED = Regex(".*(ので|から|ため|ために|により|につき|けど|けれども?|(?<=です|ます|した|せん)が|で)[、,]?$TAKES_UP")
    private val REASON_END = Regex("^な?(ため|から|ので)(です|だ|でした)?$")
    private val NOT_CONCLUDED = Regex("^(こと|の|わけ)?(では|じゃ|は|も|が)?(ない|ありません|ございません|なし|無し)")
    // 返事・連絡・相談を頼む一言の「できれば」は、希望の強さの話ではない（「できれば返信ください」「可能なら明日までに返事をください」「できたら早めに教えてください」「無理なら相談させてください」）
    private val REPLY_ASKED = Regex("(できれば|出来れば|なるべく|可能なら|可能であれば|無理なら|無理でなければ|できたら|出来たら|余裕があれば)[、,]?[^、,。\\d]*?(返信|返事|返答|回答|連絡|一報|教え|知らせ|伝え|相談)")
    // 後ろの文だけで言った強い言い直し（「24日は夜勤。訂正します。休みです」）。打ち消し・仮定・頼みの形（「訂正はありません」「訂正は不要です」「訂正があれば連絡します」「間違っていたら訂正してください」
    //   「間違えていたらすみません」「間違いでしたらすみません」「間違ってないと思います」「間違えないでください」）は言い直しではない
    private val CORRECTION = Regex("(?<!(たら|れば|なら|場合|場合は|ときは|際は)[、,]?)訂正(?!(の予定)?(は|も|が)?(し|あり|ござい)?(ません|ない|なし|無し)|(等|など)?(が|は)?(あれば|あったら|ありましたら|ある(時|とき|際|場合))|(は|も)?(不要|(い|要)りません))" +
        "|間違(え(?!の?(な|無)|て(い)?(たら|れば)|たら|れば)|っ(?!て(い)?(な|ませ|たら|れば))|い(で(?!したら|あれば|あったら|なければ|は?(な|あり|ござい))|だ(?!ったら)))")
    private val REDO_HEAD = Regex("^($REDO_WORDS)")
    private val DATED_BY = Regex("^(には?|が)")
    private val DATED_WEEK = Regex("(今週|来週|再来週|翌週|先週)(は|に|も|で)?\\d日")

    /** [p] の「休みに変更」の文字（[TURNED_INTO]）。[k]＝その希望のシフト（null＝どのシフトでも）。 */
    private fun turned(h: AiInput.Heard, p: String, k: Int?): List<String> = TURNED_INTO.findAll(p).mapNotNull { m ->
        h.said.tailWord(p.substring(0, m.range.first))?.takeIf { w -> h.said.shiftsSaid(w).let { if (k == null) it.size == 1 else it == setOf(k) } }?.plus(m.value)
    }.toList()

    private val GAVE_UP = Regex("(?:(?:入れ|出られ|出れ|でき|出来|休め|取れ|とれ|来られ|来れ)なくな(?:っ|り)|(?:入れ|出られ|出れ|でき|出来)ない(?=ので|ため)|(?:来られ|来れ)(?:ない|ません))[^、。0-9]{0,10}?(?:ので|から|ため|$|(?=[。、]))")
    /** [p] の「入れなくなった」[m] が、その後ろ（[next]＝すぐ後ろの区切り）で [dom] 日の [k] を頼むわけか（「9日の夜勤に入れなくなりました。休みで」「9日に休めなくなったので12日に休みを」）。後ろがほかの日の話・断りの話なら違う。
     * ほかの人の話（「佐藤さんが来れなくなったので山本さんで」の山本 [staff]）も、わけ。 */
    private fun askedAfter(h: AiInput.Heard, p: String, m: MatchResult, k: Int, dom: Int, staff: Int?, next: String): Boolean {
        val post = p.substring(m.range.last + 1) + "。" + next; val pre = p.substring(0, m.range.first).substringAfterLast('。')
        if (WishCue.NEG.regex.containsMatchIn(post) || WishCue.CANCEL.regex.containsMatchIn(post)) return false
        if (staff != null && h.said.names(post, staff) && !h.said.names(pre, staff) && h.said.names(pre)) return true
        val days = DAY_NO.findAll(post).map { it.value }.toList()
        return requested(h, post, k, staff) && (if (days.isEmpty()) k !in h.said.shiftsSaid(pre) else "${dom}日" in days)
    }

    private const val REQUEST = "(?:シフト|勤務|帯)?(?:希望)?(?:で(?!き(?:な|ま))|に(?!つ)|を(?:お?願|希望|入れ|付け|つけ|やり|くだ|下さ|頂|いただ|もら|貰|取|とり|とら|使|申請|し(?:たい|ます))|が(?:いい|良い|よい|希望|助か|ありがた|ほし|欲し)|のみ|だけ|だと|なら|ok|た[いく]|ま?せて|希望|です|[。、]|$)"
    /** [post] が、[staff]（分かっていれば）の [k] を頼む形か（「日勤でお願いします」「休みにしてください」）。「9日の夜勤は山本さんに」「夜勤は免除して」「夜勤の代わりを探して」は、頼む形ではない。 */
    private fun requested(h: AiInput.Heard, post: String, k: Int, staff: Int?): Boolean = h.said.wordsOf(k).any { w -> Regex(Regex.escape(AiInput.fold(w)) + REQUEST).containsMatchIn(post) || (w == "休み" && Regex("休(?:み|ませ|ま(?:せて|さ)|めれ)").containsMatchIn(post) && Regex("休(?:ませ|みた|めれ)").containsMatchIn(post)) }.let { it || (staff != null && k in h.said.shiftsSaid(post) && h.said.names(post, staff)) } &&
        !SOMEONE_ELSE.containsMatchIn(post) && (staff == null || !h.said.names(if (h.said.names(post, staff)) "" else post))
    private val SOMEONE_ELSE = Regex("誰か|だれか|(?:他|ほか|別)の(?:人|方|職員|スタッフ)|代わ(?:って|りを|りの)|替わって|交代して|免除|パス|勘弁|探し")

    /** 休み・有給のシフトか（「出勤できない」は、その行の打ち消しではなく理由）。 */
    private fun leave(st: MagiState, k: Int) = st.shifts[k].role == com.magi.app.model.ShiftRole.Rest || AiInput.synonymShift(st, AiInput.norm("有給")) == k

    /** [p] の、取り消し・打ち消しではない所を伏せる（[NOT_CANCEL]・[OWN_TOPIC]・[REST_CLAUSE]）。[leave]＝休み・有給の行: [CANT_WORK] も伏せる。[apart]＝人の集まりを言う「〜以外」（[AiSentence.apart]）。[unread]＝シフトの読めなかった行（[UNREAD_TOPIC]）。 */
    private fun plain(h: AiInput.Heard, p: String, leave: Boolean, apart: List<String> = emptyList(), unread: Boolean = false, k: Int? = null, dom: Int? = null, staff: Int? = null, next: String = ""): String {
        val t = NOT_CANCEL.replace(REST_CLAUSE.replace(apart.fold(if (k == null || dom == null) p else GAVE_UP.replace(p) { m -> if (askedAfter(h, p, m, k, dom, staff, next)) "＿" else m.value }) { t, w -> t.replace(w, "＿") }, "＿"), "＿")
        val s = if (unread) UNREAD_TOPIC.replace(t) { m -> if (h.said.endsWithShift(m.groupValues[1]) || WISH_NOUN.containsMatchIn(m.groupValues[1])) m.value else "＿" }
            // 挙げた名前がこのデータのシフトなら伏せない。「休みの予定が変更になりました」のように、シフトの予定・日程と言ったものも伏せない
            else OWN_TOPIC.replace(t) { m -> if (h.said.shiftsSaid(m.value).isNotEmpty() || (m.groupValues[2].isNotEmpty() && h.said.endsWithShift(t.substring(0, m.range.first).removeSuffix("の")))) m.value else "＿" }
        // 断ったのが働くシフトなら、休みの行の打ち消しではない（「夜勤を入れたくないので休みに」）
        fun refused(m: MatchResult, pre: String) = REFUSED.matches(m.value) && h.said.shiftsSaid(pre).none { it in h.said.shiftsSaid("休み有給") }
        if (!leave && k != null) {
            // 「日勤しか入れない」は、そのシフトだけがよい話
            val t2 = ONLY_THIS.replace(s) { m -> s.substring(0, m.range.first).removeSuffix("に").let { pre -> h.said.tailWord(pre)?.let { w -> k in h.said.shiftsSaid(w) && !(EITHER.find(pre.removeSuffix(w))?.let { j -> h.said.endsWithShift(pre.substring(0, j.range.first)) } ?: false) } == true }.let { if (it) "＿" else m.value } }
            // 「お迎えが難しいので8日は日勤で」「夜勤は難しいので日勤に」: このシフトを頼むわけ（手前でこのシフトを言っていれば、その断りかもしれない＝伏せない）
            return CANT_WORK.replace(t2) { m ->
                val pre = t2.substring(0, m.range.first).substringAfterLast('。'); val post = t2.substring(m.range.last + 1).substringBefore('。')
                if (((m.value.endsWith("ので") || FOR_REASON.containsMatchIn(post)) && k !in h.said.shiftsSaid(pre) && requested(h, post, k, staff)) ||
                    (dom != null && ENDED.matches(post) && askedAfter(h, t2, m, k, dom, staff, next))) "＿" else m.value }
        }
        // 「7日の夜勤に入れなくなったので休みにしてください」: 休みを頼むわけ
        val t3 = if (!leave || k == null) s else CANT_WORK.replace(s) { m -> s.substring(m.range.last + 1).substringBefore('。').let { post -> if (FOR_REASON.containsMatchIn(post) && requested(h, post, k, staff) && !DAY_NO.containsMatchIn(post)) "＿" else m.value } }
        return if (!leave) s else CANT_WORK.replace(t3) { m -> t3.substring(0, m.range.first).let { pre -> if (WORK_WORD.containsMatchIn(pre) || h.said.shiftsSaid(pre).isEmpty() || refused(m, pre)) "＿" else m.value } }
    }

    /** 並べた日と同じ数（3 つ以上）のシフトを矢印で並べた話で、[dom] 日が [k] にあたるか（「15日から17日、夜勤→休み→日勤」の 15 日の夜勤）。2 つは「2 日とも夜勤から休みに」とも読める＝聞く。 */
    private fun inTurn(h: AiInput.Heard, t: AiSentence.Talk, dom: Int, k: Int): Boolean = t.on.size > 2 && h.said.orders(t.text).any { it.shifts.size == t.on.size && it.shifts.getOrNull(t.on.indexOf(dom)) == k }

    /** [t]（その日の話）に [cue] の言い方があるか。[leave]＝休み・有給の行、[dom]＝その行の日にち。 */
    private fun says(h: AiInput.Heard, cue: WishCue, t: AiSentence.Talk, leave: Boolean, dom: Int, apart: List<String>, k: Int, staff: Int): Boolean {
        val denial = cue == WishCue.CANCEL || cue == WishCue.NEG
        fun hit(p: String, next: String = t.next) = cue.regex.containsMatchIn(if (denial) plain(h, p, leave, apart, k = k, dom = dom, staff = staff, next = next) else if (cue == WishCue.SOFT) REPLY_ASKED.replace(p, "＿") else p)
        // その日だけの話の中で、シフトを言ってから言い直しの語をはさんで別のシフトを言ったか（「25日は夜勤いややっぱり休み」）
        fun swapped(p: String) = cue.regex.findAll(p).any { m -> h.said.shiftsSaid(p.substring(0, m.range.first)).isNotEmpty() && h.said.shiftsSaid(p.substring(m.range.last + 1)).isNotEmpty() }
        // シフトを言ったあと、同じ文を「間違えました」で終えたか（「9日は休み、間違えました」。後ろにシフトを言い直した形は上の 2 つが見る）
        fun withdrawn(p: String) = CORRECTION.findAll(p).any { m -> h.said.shiftsSaid(p.substring(0, m.range.first)).isNotEmpty() && h.said.shiftsSaid(p.substring(m.range.last + 1)).isEmpty() }
        // 後ろの文 [u] に足した [cue] の語は、前の希望の取り消し・打ち消し・弱め（「この件は取り消してください」「正直無理です」「一旦キャンセルで」「できればでいいです」）。
        //   前の希望の話でない所は伏せてから見る（[plain]・ほかの日の話・返事を頼む「できれば」）。受ける語の一覧では決めない＝一覧に無い語で始めた取り消しを黙って入れないため
        fun follows(u: String): Boolean = (if (denial) plain(h, u, false) else REPLY_ASKED.replace(REST_CLAUSE.replace(u, "＿"), "＿")).let { p -> cue.regex.findAll(p).any { m ->
            val before = p.substring(0, m.range.first); val after = p.substring(m.range.last + 1)
            !NOT_CONCLUDED.containsMatchIn(after) &&
                !(leave && cue == WishCue.NEG && CANT_WORK.matchesAt(p, m.range.first) && (WORK_WORD.containsMatchIn(before) || REASONED.matches(before) || REASON_END.containsMatchIn(after)))
        } }
        return when (cue) {
            // 言い直しは、途中の区切りが言い直しの語で始まるか、1 日の話の中にあるとき（「24日休みで25日はやっぱり夜勤」の強調は数えない）
            WishCue.REPHRASE -> (h.said.shiftsSaid(t.text).size > 1 && (t.redo || (t.days <= 1 && hit(t.text)))) || swapped(t.own) || withdrawn(t.text) || CORRECTION.containsMatchIn(t.after) ||
                (REDO_HEAD.containsMatchIn(t.after) && h.said.shiftsSaid(t.after).isNotEmpty())
            WishCue.CANCEL, WishCue.NEG, WishCue.SOFT -> hit(t.text) || t.after.split('。').any(::follows) || (cue == WishCue.NEG && dom in h.said.excluded) ||
                (cue == WishCue.CANCEL && (moved(h, t.text) || leftOpen(h, t) || (turnedFrom(h, if (SAID_THEN.containsMatchIn(t.text)) t.text + "、" + t.next else t.text, k) && !inTurn(h, t, dom, k)))) || (cue == WishCue.NEG && !leave && h.said.wordsOf(k).any { w -> Regex(Regex.escape(w) + "(?:シフト|勤務)?(?:(?:を|は)お?休(?:み(?:たい|に(?:し|な|変|でき)|で(?!足|人)|ます|希望(?:です|で|$|[。、])|です|$|[。、])|ませ|ま(?:な|ざ)|め)|がお?休みにな)").containsMatchIn(t.text) })
            // 「今週は5日勤務なので6日は休み」の 6 日の行は、日数とも読める数（5）の行ではない。今週・来週の後ろで「に」「が」ですぐシフトを言った数は日付（「今週は6日に夜勤」「来週は3日が休み」）
            // 「午前も午後も休み」は 1 日の休み
            WishCue.PART -> hit(ALL_DAY.replace(t.text, "＿"))
            // 「来週のうち9日は休み」の 9 は日付でしかない（「のうち」の後ろは、日数とも読める数だけ）
            WishCue.SPAN -> cue.regex.findAll(t.text).any { m -> val rest = t.text.substring(m.range.last + 1)
                Regex("(\\d{1,2})日$").find(m.value)?.groupValues?.get(1)?.toIntOrNull() == dom && ("の" !in m.value || dom in h.said.counts) && !h.said.retyped(dom) &&
                    !(DATED_WEEK.matches(m.value) && DATED_BY.find(rest)?.let { h.said.startsWithShift(rest.substring(it.value.length).removePrefix("希望")) } == true) }
            // 「9日か10日のうち1日休み」「9日か10日に休み」も、並べた日のどれかの話
            WishCue.EITHER -> hit(t.text) || t.pool != null || (t.days > 1 && AiInput.SOMEWHERE.containsMatchIn(t.text))
            else -> hit(t.text)
        }
    }

    private val ALL_DAY = Regex("午前(も|と|・|、)?午後(も|とも)?")

    /** 日をいくつか選んでもらう問いの添え書き（[n]＝選ぶ日数、0＝決まっていない）。 */
    fun pickDays(n: Int) = if (n > 1) "$n 日を選びます" else "入れる日をすべて選びます"

    /** 「か・または」「のうち」でつないだ話の問いの理由（「どちらか」の語は [WishCue.EITHER] の reason）。 */
    private const val ONE_OF = "文に「か」「のうち」などの選ぶ言い方があります（入れた希望はどれも必ず守る条件になります）"

    /** 希望の行のうち、その日の話に取り消し・打ち消し・弱い言い方があるものを「このまま入れる／入れない」の問いにまとめる（同じ言い方・同じシフトは 1 問）。問いにしなかった行と、問いを返す。[picked]＝「どちらか」の札で選んだ行（「どちらか」はもう聞かない）。 */
    fun wishes(st: MagiState, h: AiInput.Heard, rows: List<AiInput.WishDraft>, picked: Set<AiInput.WishDraft> = emptySet(), dayed: Set<AiInput.WishDraft> = emptySet(), sure: Set<AiInput.WishDraft> = emptySet()): Pair<List<AiInput.WishDraft>, List<AiInput.Rejected>> {
        if (runCatching { java.time.LocalDate.parse(st.startDate) }.isFailure) return rows to emptyList()
        val keep = ArrayList<AiInput.WishDraft>()
        val asked = LinkedHashMap<WishKey, MutableList<AiInput.WishDraft>>()
        // 「24日か25日のどちらか」の、AI が書かなかったほうの日
        val eitherDays = HashMap<WishKey, java.util.TreeSet<Int>>()
        val limits = LinkedHashMap<SpanKey, java.util.TreeSet<Int>>(); val confirmed = HashSet<SpanKey>()
        for (w in rows) {
            val c = cued(st, h, w, w in picked, w in dayed, w in sure)
            if (c == null) { keep += w; continue }
            val cue = c.cue; val part = c.part; val alts = c.alts
            if (cue in SPAN_CUES) { val key = SpanKey(cue, w.staff, w.shift, c.edge); limits.getOrPut(key) { java.util.TreeSet() } += c.days + w.day; if (w in sure) confirmed += key; continue }
            // 「のうち1日」「9日か10日」と言った話は、並べた日だけを札にする（日数の「1日」は日付ではない）。人・シフトをつないだ話では、日の札は出さない
            val byDay = cue == WishCue.EITHER && alts.isEmpty() && c.staff == null
            val others = if (!byDay) emptyList() else (c.pool?.days ?: c.on).mapNotNull { AiInput.matchDay(st, "$it") }
            val key = WishKey(cue, w.shift, alts, if (byDay) w.staff else null, c.staff?.who.orEmpty(), if (cue == WishCue.EITHER && !cue.regex.containsMatchIn(part)) ONE_OF else cue.reason, c.staff?.n ?: c.pool?.n ?: 1, if (cue == WishCue.EITHER) c.staff?.from ?: c.pool?.from ?: c.at else 0)
            asked.getOrPut(key) { ArrayList() } += w
            if (others.isNotEmpty()) eitherDays.getOrPut(key) { java.util.TreeSet() } += others
        }
        fun day(j: Int) = DayText.short(st.startDate, j).substringBefore('(')
        // 期間の決まらない曜日: 同じ日の並びの人はまとめて、入れる日を選んでもらう（平日のように札が多すぎる並びは、文が言う日付の前か後か、全部かを聞く）
        val spans = limits.entries.groupBy({ (if (it.key.cue == WishCue.DEALT) it.key else it.key.copy(staff = -1)) to it.value.toList() }, { it.key.staff }).map { (key, staff) ->
            val done = if (staff.all { key.first.copy(staff = it) in confirmed }) AiInput.ALL_DONE else AiInput.EITHER_DONE
            val (of, js) = key; val cue = of.cue; val edge = of.edge; val sym = st.shifts[of.shift].kigou
            fun rows(of: List<Int>) = staff.joinToString("\n") { i -> of.joinToString("\n") { ok("${st.staff[i].name}|${day(it)}|$sym", done) } }
            val who = people(st, staff.flatMap { i -> js.map { i to it } })
            if (cue == WishCue.OPEN_END) ask("$who $sym", cue.reason, "希望「$sym」は、どの日に入れますか？", listOf(
                AiInput.Option(if (js.last() - js.first() == js.size - 1) "${day(js.first())}〜${day(js.last())} の ${js.size} 日とも" else "${js.size} 日とも入れる", rows(js)),
                ) + (if (js.size > 7) listOf(edge ?: js.first()) else js).map { AiInput.Option("${DayText.full(st.startDate, it)} だけ", rows(listOf(it))) } + AiInput.Option(cue.no, note("${cue.label}（$who）", cue.text)))
            else if (js.size in 2..AiInput.POOL_DAYS) ask("$who $sym", cue.reason, "どの日を希望「$sym」として入れますか？（${pickDays(0)}）", js.map { AiInput.Option(DayText.full(st.startDate, it), rows(listOf(it))) }, AiInput.AskType.MULTI)
            else ask("$who $sym", cue.reason, if (edge != null && js.size > 1) "どの日を希望「$sym」として入れますか？" else "希望「$sym」として入れますか？",
                (edge?.let { e -> listOf("まで" to js.filter { it <= e }, "から" to js.filter { it >= e }).filter { it.second.size in 1 until js.size }.map { (w, of) -> AiInput.Option("${day(e)} $w（${of.size} 日）", rows(of)) } }.orEmpty()) +
                    AiInput.Option(if (js.size > 1) "${js.size} 日とも入れる" else "このまま入れる", rows(js)) + AiInput.Option(cue.no, note("${cue.label}（$who）", cue.text)))
        }
        val each = asked.entries.flatMap { (key, ws) -> if (key.cue == WishCue.CANCEL && ws.distinctBy { it.staff }.size in 2 until ws.size) ws.groupBy { it.staff }.values.map { key to it } else listOf(key to ws.toList()) }
        return keep to spans + each.map { (key, ws) ->
            val cue = key.cue; val sym = st.shifts[key.shift].kigou
            val who = people(st, ws.map { it.staff to it.day })
            val n = if (ws.size > 1) "（${ws.size}件）" else ""
            fun rows(shift: Int, cells: List<Pair<Int, Int>> = ws.map { it.staff to it.day }) = cells.joinToString("\n") { (i, j) -> ok("${st.staff[i].name}|${day(j)}|${st.shifts[shift].kigou}", if (cue != WishCue.EITHER) "" else if (key.alts.isNotEmpty() || key.people.isNotEmpty()) AiInput.WHO_DONE else AiInput.EITHER_DONE) }
            // 「今月は9日休みがほしい」は月の回数＝ルールの入口で入る（「来週は3日」はどちらにも入らない）
            val no = AiInput.Option(cue.no, note("${cue.label}（$who）", if (cue == WishCue.SPAN && !THIS_WEEK_DAYS.containsMatchIn(h.said.text)) MONTH_COUNT else cue.text))
            val days = if (key.staff == null) emptyList() else (ws.map { it.day } + eitherDays[key].orEmpty()).distinct().sorted()
            fun each(j: Int) = rows(key.shift, listOf(key.staff!! to j))
            when {
                key.alts.size > 1 -> ask("$who $sym", key.reason, "どのシフトの希望ですか？", key.alts.map { k -> AiInput.Option(shiftLabel(st, k) + n, rows(k)) } + if (cue == WishCue.EITHER) no.copy(label = "入れない（どちらのシフトでもよい）") else no)
                // 「山本さんか花子さんが9日は夜勤」: AI が 1 人ぶんだけ書いても、つないだ人をみんな札にする
                key.people.isNotEmpty() -> ws.map { it.day }.distinct().sorted().let { js ->
                    fun cells(of: Collection<Int>) = rows(key.shift, of.flatMap { i -> js.map { i to it } })
                    val label = key.people.joinToString("・") { st.staff[it].name } + " " + js.joinToString("・") { DayText.short(st.startDate, it) }
                    if (key.n > 1) ask("$label $sym", key.reason, "誰の希望「$sym」として入れますか？（${key.n} 人を選びます）", key.people.sorted().map { i -> AiInput.Option(st.staff[i].name, cells(listOf(i))) }, AiInput.AskType.MULTI)
                    else ask("$label $sym", key.reason, "誰の希望「$sym」として入れますか？", key.people.sorted().map { i -> AiInput.Option("${st.staff[i].name} だけ", cells(listOf(i))) } +
                        AiInput.Option("${key.people.size} 人とも入れる", cells(key.people)) + AiInput.Option("入れない（どちらの人でもよい）", note("${cue.label}（$label）", cue.text)))
                }
                key.staff != null && days.size > AiInput.POOL_DAYS -> AiInput.Rejected("${st.staff[key.staff].name}|?|$sym", key.reason, listOf(st.staff[key.staff].name, "?", sym), AiInput.dayAsk(st, 1, "何日ですか？"), confirmed = true)
                // 「土日のうち2日」「9日と10日か、15日と16日」: 日をいくつか選んで決める
                days.size > key.n && key.n != 1 -> ask("$who $sym", key.reason, "どの日を希望「$sym」として入れますか？（${pickDays(key.n)}）", days.map { AiInput.Option(DayText.full(st.startDate, it), each(it)) }, AiInput.AskType.MULTI)
                days.size > 1 -> ask("$who $sym", key.reason, "どの日を希望「$sym」として入れますか？",
                    days.map { j -> AiInput.Option("${DayText.full(st.startDate, j)} だけ", each(j)) } +
                        AiInput.Option("${days.size} 日とも入れる", rows(key.shift, days.map { key.staff!! to it })) + no)
                // 「9日の休みを11日に変更して」: AI が前の日と後の日の両方を書いたら、入れる日を選んでもらう
                cue == WishCue.CANCEL && ws.size in 2..AiInput.POOL_DAYS && ws.distinctBy { it.staff }.size == 1 -> ws.sortedBy { it.day }.map { w -> DayText.full(st.startDate, w.day) to rows(key.shift, listOf(w.staff to w.day)) }.let { each ->
                    if (each.size > 2) ask("$who $sym", key.reason, "どの日を希望「$sym」として入れますか？（${pickDays(0)}）", each.map { (d, row) -> AiInput.Option(d, row) }, AiInput.AskType.MULTI)
                    else ask("$who $sym", key.reason, "どの日を希望「$sym」として入れますか？", each.map { (d, row) -> AiInput.Option("$d だけ", row) } + AiInput.Option("${each.size} 日とも入れる", rows(key.shift)) + no) }
                else -> ask("$who $sym", key.reason, "希望「$sym」として入れますか？", listOf(AiInput.Option("このまま入れる$n", rows(key.shift)), no))
            }
        }
    }

    /** 行 [w] に当たった言い方 [cue]、それを見た話 [part]、どのシフトかを選んでもらう札の並び [alts]（打ち消し・言い直し・「休みか遅番」のときだけ）、並べた日から選ぶ話 [pool]（[AiSentence.Talk.pool]）、「山本さんか花子さん」の人たち [staff]、期間の決まらない曜日の日の並び [days] と、文が言う日付の境 [edge]。 */
    private class Cued(val cue: WishCue, val part: String, val alts: List<Int>, val pool: AiSentence.Pool?, val staff: AiSentence.People?, val days: List<Int>, val edge: Int?, val on: List<Int>, val at: Int)

    /** 行 [w] の、その日の話に当たる言い方（先のものが優先）。無ければ null。[picked]＝「どちらか」の札で選んだ行。 */
    private fun cued(st: MagiState, h: AiInput.Heard, w: AiInput.WishDraft, picked: Boolean, dayed: Boolean = false, sure: Boolean = false): Cued? {
        val dom = runCatching { java.time.LocalDate.parse(st.startDate).plusDays(w.day.toLong()).dayOfMonth }.getOrNull() ?: return null
        val t = h.said.talk(w.staff, dom, w.shift)
        val rest = st.shifts[w.shift].role == com.magi.app.model.ShiftRole.Rest
        // 「明け」がシフトの名前にあるデータでは、「明け」はそのシフトの話
        val named = st.shifts.any { "明" in it.name || "明" in it.kigou }
        // 「ベテラン以外は9日は休み」「山本さん以外は出勤、山本さんは休み」の「以外」は人の集まりの話＝その人のシフトの打ち消しではない
        val apart = h.said.apart(w.staff, w.shift) + t?.let { turned(h, it.text, w.shift) + OTHER_DAY.findAll(it.text).filter { m -> m.groupValues[1].toInt() != dom }.map { m -> m.value } }.orEmpty()
        // 「山本さんか花子さんが9日は夜勤」「9日は休みか遅番」: 人・シフトを「か」でつないだ話
        val people = if (picked) null else h.said.eitherStaff(w.staff, dom)
        val shifts = if (picked || t == null) emptySet() else h.said.orShifts(if (h.said.shiftsSaid(t.own).isEmpty()) t.text else t.own).takeIf { w.shift in it }.orEmpty()
        // 「山本さんか花子さんが9日か10日に夜勤」: 人・シフトを選んだあとも、日を選ぶ話は聞く
        val dayLeft = picked && !dayed && t?.pool != null
        val cue = (if (w.staff in h.aside && !sure && !h.said.given(w.staff, dom, w.shift)) WishCue.ASIDE
            else t?.let { WishCue.entries.firstOrNull { c -> (!sure || c in SPAN_CUES) && (!c.restOnly || rest || (c == WishCue.PART && leave(st, w.shift))) && !(c == WishCue.DAY_AFTER && named) && !(picked && ((c == WishCue.EITHER && !dayLeft) || c == WishCue.SPAN || c == WishCue.SOFT)) &&
                (says(h, c, it, leave(st, w.shift), dom, apart, w.shift, w.staff) || (c == WishCue.CANCEL && h.said.handedOver(w.staff, dom, w.shift)) || (c == WishCue.OTHER_TALK && !picked && !dayed && h.said.unrelated(w.staff, dom, w.shift)) || (c == WishCue.EITHER && (people != null || shifts.size > 1)) || (c in SPAN_CUES && !dayed && h.said.limited(w.staff, dom, w.shift)?.let { l -> if (l.dealt) WishCue.DEALT else if (l.open) WishCue.OPEN_END else WishCue.LIMIT } == c)) } }) ?: return null
        val part = if (t == null) "" else if (cue == WishCue.REPHRASE && t.after.isNotEmpty()) t.text + "。" + t.after else t.text
        // 「夜勤ではなく休み」: その日の話に出てくるシフトから選んでもらう（打ち消しの後ろに言ったシフトを先に）
        val alts = if (cue == WishCue.EITHER && people == null) shifts.toList() else if (cue != WishCue.NEG && cue != WishCue.REPHRASE) emptyList() else {
            val after = h.said.shiftsSaid(cue.regex.find(part)?.let { part.substring(it.range.last + 1) }.orEmpty())
            (h.said.shiftsSaid(part) + w.shift).sortedBy { if (it in after) 0 else if (it == w.shift) 1 else 2 }
        }
        val limit = if (cue in SPAN_CUES) h.said.limited(w.staff, dom, w.shift) else null
        return Cued(cue, part, alts, t?.pool, people.takeIf { cue == WishCue.EITHER }, limit?.days.orEmpty().mapNotNull { AiInput.matchDay(st, "$it") }, limit?.edge?.let { AiInput.matchDay(st, "$it") }, t?.on.orEmpty(), t?.at ?: 0)
    }

    /** 文が言い切っているのに AI が行を書かなかった希望 [rows] を、シフトごとに 1 問で聞く（取り消し・「できれば」などの話は聞かない）。 */
    fun leftOut(st: MagiState, h: AiInput.Heard, rows: List<AiInput.WishDraft>, offered: List<AiInput.WishDraft>): List<AiInput.Rejected> {
        val (plain, asked) = if (rows.isEmpty()) rows to emptyList() else wishes(st, h, rows)
        // 選んでもらう話（「28日以降は休み」と、[offered]＝「9日か10日に休み」「9日は休みか有給」）は、その問いをそのまま出す
        return plain.groupBy { it.shift }.map { (k, ws) -> leftOut(st, k, ws) } + asked.filter { a -> SPAN_CUES.any { it.reason == a.reason } } +
            (if (offered.isEmpty()) emptyList() else wishes(st, h, offered).second.filter { it.reason == WishCue.EITHER.reason || it.reason == ONE_OF })
    }

    private fun leftOut(st: MagiState, k: Int, ws: List<AiInput.WishDraft>): AiInput.Rejected {
        val sym = st.shifts[k].kigou; val who = people(st, ws.map { it.staff to it.day })
        return ask("$who $sym", "文にありますが、AI の読みに行がありませんでした", "希望「$sym」も入れますか？", listOf(
            AiInput.Option("入れる" + if (ws.size > 1) "（${ws.size}件）" else "", ws.joinToString("\n") { ok(it.line) }), AiInput.Option("入れない", note("AI が読まなかった希望（$who $sym）", "入れませんでした"))))
    }

    /** 同じ人・同じ日の先の行 [first] の話が、[wishes] がどのシフトかを聞く形か（打ち消し・言い直し＋シフト 2 つ: 「夜勤ではなく休み」「休み、いや夜勤」）。 */
    fun asksShift(st: MagiState, h: AiInput.Heard, first: AiInput.WishDraft): Boolean =
        cued(st, h, first, false)?.let { (it.cue == WishCue.NEG || it.cue == WishCue.REPHRASE) && it.alts.size > 1 } == true

    /** 日の並びから選ぶ問い（[SPAN_CUES]）を 1 問にまとめる単位。 */
    private data class SpanKey(val cue: WishCue, val staff: Int, val shift: Int, val edge: Int?)

    /** 1 問にまとめる単位（[at]＝「か」の並びの位置: 「9日か10日に休み、20日か21日に休み」は 2 問）。 */
    private data class WishKey(val cue: WishCue, val shift: Int, val alts: List<Int>, val staff: Int?, val people: Set<Int>, val reason: String, val n: Int, val at: Int)
    private fun shiftLabel(st: MagiState, k: Int) = st.shifts[k].let { if (it.name.isNotBlank() && it.name != it.kigou) "${it.kigou}（${it.name}）" else it.kigou }

    /** 「佐藤直美 12/6・12/7 ほか2日、山本昌幸 12/24」（1 人 4 日まで並べる）。 */
    private fun people(st: MagiState, cells: List<Pair<Int, Int>>): String = cells.groupBy({ it.first }, { it.second }).entries.joinToString("、") { (i, js) -> "${st.staff[i].name} " + dayList(st, js) }

    /** 日の並び。長いときは 4 日までと残りの日数（「12/6・12/7・12/13・12/14 ほか4日」）。 */
    fun dayList(st: MagiState, js: List<Int>): String = js.take(if (js.size > 5) 4 else 5).joinToString("・") { DayText.short(st.startDate, it) } + if (js.size > 5) " ほか${js.size - 4}日" else ""

    /** 全員・グループを言った希望（「ベテランは全員24日休み」）を、職員を 1 人ずつ聞かずにまとめて確かめる問い。[cells]＝入れる（職員, 日）。答えた行は言い方の確かめをもう一度通る。 */
    fun crowd(st: MagiState, label: String, cells: List<Pair<Int, Int>>, k: Int, some: Int? = null): AiInput.Rejected {
        val sym = st.shifts[k].kigou
        fun day(j: Int) = DayText.short(st.startDate, j).substringBefore('(')
        val days = dayList(st, cells.map { it.second }.distinct().sorted())
        val people = cells.map { it.first }.distinct().size
        if (some != null && some < people) {
            val each = cells.groupBy({ it.first }, { it.second }).map { (i, js) -> AiInput.Option(st.staff[i].name + if (some == 1) " だけ" else "", js.joinToString("\n") { ok("${st.staff[i].name}|${day(it)}|$sym", AiInput.WHO_DONE) }) }
            val reason = "「$label」のうち $some 人の希望に読めます"
            return if (some > 1) ask("$label $days $sym", reason, "誰の希望「$sym」として入れますか？（$some 人を選びます）", each, AiInput.AskType.MULTI)
                else ask("$label $days $sym", reason, "誰の希望「$sym」として入れますか？", each + AiInput.Option("入れない（どの人でもよい）", note("$label の希望（$days $sym）", "入れませんでした")))
        }
        return ask("$label $days $sym", "「$label」の希望に読めます（$people 人）", "$label の $people 人ぶんの希望「$sym」として入れますか？", listOf(
            AiInput.Option("$people 人ぶん入れる（${cells.size}件）", cells.joinToString("\n") { (i, j) -> "${st.staff[i].name}|${day(j)}|$sym" }),
            AiInput.Option("入れない", note("$label の希望（$days $sym）", "入れませんでした"))))
    }

    /** シフトの読めなかった行で、その日の話が取り消し・打ち消しのときの案内（シフトを聞いてから確かめ直すと二度手間）。そうでなければ null。 */
    fun notAWish(st: MagiState, h: AiInput.Heard, staff: Int, day: Int): AiInput.Rejected? {
        val dom = runCatching { java.time.LocalDate.parse(st.startDate).plusDays(day.toLong()).dayOfMonth }.getOrNull() ?: return null
        val t = h.said.talk(staff, dom) ?: return null
        val c = t.text
        val heard = h.said.shiftsSaid(c)
        val p = plain(h, c, heard.all { leave(st, it) }, turned(h, c, null), unread = true)
        val cue = listOf(WishCue.CANCEL, WishCue.NEG).firstOrNull { it.regex.containsMatchIn(p) } ?: return null
        // 打ち消しをその日だけの話の中で言っていれば、数えるシフトもそこで言ったものだけ（「9日は出勤できません、10日は夜勤」の夜勤は 10 日の話＝9 日はどのシフトかを聞く）
        val said = if (cue == WishCue.NEG && cue.regex.containsMatchIn(plain(h, t.own, false, unread = true))) h.said.shiftsSaid(t.own) else heard
        // 「夜勤ではなく休み」のようにシフトを 2 つ言った打ち消しと、シフトを 1 つも言っていない打ち消し（「9日以外で」。どのシフト以外かが文に無い）は、どのシフトかを聞く
        if (cue == WishCue.NEG && said.size != 1) return null
        return AiInput.Rejected("${cue.label}（${st.staff[staff].name} ${DayText.short(st.startDate, day)}）", cue.text)
    }

    // 日付にできない、ある日の言い方（「来週の水曜は夜勤以外で」「明日は夜勤できません」は、その日の話＝月ずっとの決まりではない）
    private val SOME_DAY = Regex("明日|明後日|あさって|今日|本日|再来週|来週|今週|今度|[月火水木金土日]曜|祝日|祭日|連休|誕生日|記念日|年末|年始|正月")

    /** 日を言わずに「夜勤はしたくない」「夜勤NG」と言った話（＝その月ずっとの決まり）か。[k]＝その行のシフト（読めていれば）。 */
    fun never(h: AiInput.Heard, staff: Int, k: Int?): Boolean {
        val mine = h.said.of(staff)
        val noDays = if (mine != null) mine.days.isEmpty() else h.said.days.isEmpty() && h.said.dates.isEmpty()
        return noDays && !SOME_DAY.containsMatchIn(h.said.talkOf(staff)) && WishCue.NEG.regex.containsMatchIn(if (k != null) h.said.aroundShift(k, staff) else h.said.about(staff = staff))
    }

    private val NO_LIMIT = Regex("(上限|下限|制限|回数)(は|を|も|が)?(なし|無し|なく|無く)")

    // 「0 回」を文の言い方だけで通すのは、条件の付かない言い切りだけ（「佐藤さんは夜勤なし」「…は1年目なので夜勤に入れません」）: 人（◆）・理由・「今月は」・そのシフト（◇）・打ち消しの語・文末だけでできた形。
    //   日・週・相手・並びの条件（「18日は」「一緒に」）、打ち消しの打ち消し（「禁止ではない」）、別の話（「夜勤の日は残業なし」）は形に合わない＝上限を聞く。
    //   語を足していく表にしない（言い方は尽くせない）。曜日だけは [weekday] が先に聞くので通す
    private const val Z_SAN = "(?:さん|様|さま|君|くん|ちゃん|氏|先生|看護師|主任|師長)?"
    // 名前の並び。後ろに「と」を残さない（「山本さんと夜勤は組まない」は、組み合わせの話）
    private const val Z_NAMES = "(?:◆$Z_SAN(?:と|や|、|・|及び|および|&|/|も)?)*◆$Z_SAN"
    private const val Z_WHO = "(?:$Z_NAMES(?:は|が|も|の|を|には|にも|について(?:は)?)?、?)?"
    // ほかのシフト（□）を並べた言い方も、そのシフトの言い切り（「夜勤と遅番はNG」「夜勤も遅番もなし」）
    private const val Z_SHIFT = "(?:□(?:と|や|・|、|も|及び|および)?)*◇(?:(?:と|や|・|、|も|及び|および)□)*(?:の?(?:シフト|勤務|担当))?"
    private const val Z_WHY = "(?:[^、。]*?(?:なので|ので|のため|ため|だから|ですから|(?:希望|事情|都合|意向|申し出)(?:で|により|によって))、?)?"
    private const val Z_EVER = "(?:(?:毎月|今月|当面|当分|しばらく|今後|これから|ずっと|常に|いつも|まだ|もう|一切|絶対に?|全く|まったく|完全に)(?:から|は|も|の間は?)?、?)*"
    private const val Z_DOW_WORD = "(?:[月火水木金土日]曜日?|土日|週末|平日)"
    private const val Z_DOW = "(?:(?:毎週|毎月の?|最初の|最後の|第[1-6一二三四五六]の?)?$Z_DOW_WORD(?:(?:と|や|・|、|か)?$Z_DOW_WORD)*(?:は|も|の|に|には|だけは?)?、?)?"
    private const val Z_WORD = "(?:なし|無し|ゼロ|ng|不可|禁止|免除|だめ|ダメ|駄目|無理|(?:入れ|はいれ|いれ|入れられ|入ら|はいら|入り|はいり|でき|出来|させ|やら|やり|やらせ|し|つけ|付け|組ま|組み|割り当て|担当(?:でき|させ|し))(?:ない|ません)" +
        "|(?:外|はず)(?:して|す|します)|(?:し|やり|入り|はいり)たくない)"
    private const val Z_END = "(?:(?:で|に)?(?:して|する|します|したい|してほしい|して欲しい|しておいて)?(?:ください|下さい)?|と(?:して|する|します)(?:ください|下さい)?|(?:で|を)?(?:お願い|おねがい)(?:します|いたします|致します|したい|したいです)?" +
        "|(?:だ|です)?(?:そう|とのこと)(?:だ|です)?|です|だ|ように(?:して|する|します|お願いします)?(?:ください|下さい)?|こと(?:にして|にする|にします|とする)?(?:ください|下さい)?|で?(?:ほしい|欲しい)(?:です)?)"
    // 「夜勤なしを希望しています」: 日を言わない希望は、希望の入口では入らない＝ここで言い切りとして読む
    private const val Z_WISH = "(?:(?:を|が|で|の|と|との)?ご?希望(?:する|します|して(?:いる|います|おります)|され(?:る|ます|て(?:いる|います|おります)))?(?:(?:だ|です)?(?:そう|とのこと)(?:だ|です)?|です|だ)?)?"
    // 人が先（「山本さんは夜勤に入れない」）でも、シフトが先（「夜勤から山本さんを外してください」）でもよい
    private val ZERO_SHAPE = Regex("^$Z_WHY(?:$Z_WHO$Z_WHY$Z_EVER$Z_DOW$Z_EVER$Z_SHIFT(?:は|を|に|が|も|には|にも|から|とも|って)?|$Z_SHIFT(?:は|に|には|から)、?$Z_NAMES(?:は|が|も|を|には|にも)?)、?$Z_EVER$Z_WORD$Z_END$Z_WISH" +
        "(?:、?(?:◆$Z_SAN(?:と|や|、|・)?)+も(?:同じ|同様|同じく)?(?:です|で)?)?(?:ね|よ)?$")
    // 理由の中に言った日・相手（「24日は研修なので夜勤なし」「来週は出張のため」）も、月ずっとの話ではない
    private val ZERO_WHEN = Regex("[0-9]+日|[0-9]+/[0-9]+|明日|明後日|あさって|今日|本日|昨日|再来週|来週|今週|先週|翌週|今度|次回|祝日|祭日|連休|誕生日|記念日|年末|年始|正月|月初|月末|上旬|中旬|下旬|前半|後半" +
        "|第[1-6一二三四五六]週|同じ日|同日|一緒|同時|組み合わせ|組合せ|ペア")
    // 勤務を目安にした条件（「夜勤明けのため日勤なし」「夜勤の翌日なので」）は、理由の中に言っても月ずっとの話ではない。「育休明け」の「休」は勤務ではない
    private val ZERO_NEXT = Regex("(?<![一-龥])[□◇](?:明け|後|翌日|前日|の(?:翌日|翌朝|次の日|次の勤務|前日|前の日|あと|後|前|日|とき|時|場合|週))")
    private val MONTH_WORD = Regex("(?<![0-9/])([0-9]{1,2})月(?![0-9])")
    // 2 人以上を並べた「組まない」は、その人たちを同じ勤務に組まない話（1 人ずつの 0 回ではない）
    private val ZERO_PAIRED = Regex("組(?:ま|み)(?:ない|ません)")

    // 言い切りの後ろに付いても中身を変えない文: ほかの人の話（「山本さんも」）・あいさつ・理由
    private val COURTESY = Regex("よろしく|宜しく|お願い|ありがとう|^以上(?:です)?$|助かります|(?:希望|事情|都合|妊娠中?|産休|育休|体調|病気|通院|育児|介護|新人|1年目|一年目|資格|未経験|不慣れ|ため|から|ので)(?:です|だ|で|だから|なので|のため)?$")
    private val UNSURE = Regex("確認|未定|かも|たぶん|多分|検討|来月|先月|再来月|来週")
    private fun settled(h: AiInput.Heard, s: String, staff: Int): Boolean = !UNDONE.containsMatchIn(s) && ((h.said.names(s) && !h.said.names(s, staff)) ||
        (COURTESY.containsMatchIn(s) && !UNSURE.containsMatchIn(s) && !EXEMPT.containsMatchIn(s)))

    /** [staff] の [k] の話が「入れない」「NG」「なし」の言い切りか（「0 回」を、文に 0 が無くても通す根拠）: その人の話に日が無く、上の形のときだけ（＝月ずっとの決まり）。「上限はなし」は 0 回の話ではない。 */
    fun zero(st: MagiState, h: AiInput.Heard, k: Int, staff: Int): Boolean {
        // 「夜勤の次の日は日勤を入れない。山本さんは夜勤なし」の前の文は、みんなの並びの決まり＝この人の話ではない
        val talk = h.said.aroundShift(k, staff).split('。').filter { it.isNotEmpty() }.let { ps -> ps.filter { h.said.names(it) || h.said.orders(it).isEmpty() }.ifEmpty { ps } }.joinToString("。")
        val mine = h.said.of(staff)
        if (if (mine != null) mine.days.isNotEmpty() else h.said.days.isNotEmpty() || h.said.dates.isNotEmpty()) return false
        val c = NOT_NEGATION.replace(NO_LIMIT.replace(talk, "＿"), "＿").replace(',', '、')
        if (ZERO_WHEN.containsMatchIn(c)) return false
        // 尋ねる話（「夜勤なし？」）と、すぐ後ろの文で受けた話（「やっぱり入れます」「来月からは入れます」「確認中です」）は、言い切りではない
        val said = talk.split('。').filter { it.isNotEmpty() }
        if (said.any(h.said::questioned) || h.said.trailing { s -> said.any { it in s } }.any { !settled(h, it, staff) }) return false
        // シフト（長い語から）→ 職員の名前の順に伏せる（シフト「山本番」の中の「山本」を人にしない）
        val words = st.shifts.indices.flatMap { j -> h.said.wordsOf(j).map { it to if (j == k) "◇" else "□" } }.sortedByDescending { it.first.length }
        var t = words.fold(c) { s, (w, mark) -> s.replace(w, mark) }
        val names = st.staff.flatMap { p -> AiInput.fold(p.name).let { n -> (2..n.length).flatMap { len -> (0..n.length - len).map { n.substring(it, it + len) } } } }.distinct().sortedByDescending { it.length }
        t = names.fold(t) { s, n -> s.replace(n, "◆") }
        if (ZERO_NEXT.containsMatchIn(t)) return false
        // 「12月から」は、今のデータの月なら「今月から」と同じ
        val months = runCatching { java.time.LocalDate.parse(st.startDate) }.getOrNull()?.let { d -> (0 until st.dayCount).map { d.plusDays(it.toLong()).monthValue }.toSet() }.orEmpty()
        t = MONTH_WORD.replace(t) { m -> if (m.groupValues[1].toInt() in months) "今月" else m.value }
        return t.split('。').map { it.trim('、', '!', '?') }.filter { it.isNotEmpty() }.let { ps ->
            ps.isNotEmpty() && ps.all { p -> ZERO_SHAPE.matches(p) && !(p.count { it == '◆' } >= 2 && ZERO_PAIRED.containsMatchIn(p)) }
        }
    }

    private val ZERO_WORD = Regex(Z_WORD)

    /** 文で言ったのに、読み取った行 [rows]（種類・欄）のどれにも出てこない決まり（AI の書き落とし）の知らせ。確かに言った形だけを見る: 並べて禁止した並び（「次の日は日勤も遅番もなし」）、向きの語のある回数、「夜勤なし」、並べて言ったグループ。 */
    fun missed(st: MagiState, h: AiInput.Heard, rows: List<List<String>>, onePerson: Boolean): AiInput.Rejected? {
        if (rows.isEmpty()) return null
        fun shifts(cell: String?) = cell.orEmpty().split(Regex("[、,，/・\\s]+")).filter { it.isNotBlank() }.map { AiInput.matchShift(st, it) }
        val out = LinkedHashSet<String>()
        val bans = rows.filter { it[0] == "禁止" }.map { r -> r.drop(1).flatMap { shifts(it) }.toSet() }
        // 文の並びと合わない行は、その行の問いに文の並びの札がある（[forbidden]）＝重ねて知らせない
        val told = h.said.sentences.filterNot { h.said.names(it) }.flatMap { h.said.orders(it) }
        fun fits(b: Set<Int?>, o: AiSentence.Order) = null in b || b.containsAll(o.shifts) || o.shifts.containsAll(b)
        if (bans.all { b -> told.any { fits(b, it) } }) for (o in told) if (denied(o) && !ONLY_THEM.containsMatchIn(o.tail) && bans.none { fits(it, o) }) out += o.shifts.joinToString("→") { st.shifts[it].kigou }
        val held = rows.filter { it[0] == "回数" }.map { AiInput.matchStaff(st, it.getOrElse(1) { "" }) to AiInput.matchShift(st, it.getOrElse(2) { "" }) }
        fun held(i: Int?, k: Int) = held.any { (j, x) -> (j == null || i == null || j == i) && (x == null || x == k) }
        val spans = rows.flatMap { r -> when (r[0]) { "期間" -> shifts(r.getOrNull(2)); "以外", "全員" -> shifts(r.getOrNull(3)); else -> emptyList() } }.toSet()
        for (c in h.said.counted()) {
            val k = c.shifts.singleOrNull() ?: continue
            val t = directed(c.text)
            if (STREAK.containsMatchIn(c.text) && STREAK_RULE.containsMatchIn(c.text) && c.staff.isEmpty() && k !in spans && rows.none { it[0] == "連勤" } && bans.none { it == setOf(k) || null in it } && !WISH_WORD.containsMatchIn(c.text) && !REPORTED.containsMatchIn(c.text) && !ASKING.containsMatchIn(c.text)) out += "${st.shifts[k].kigou} の連続"
            if (k in spans || null in spans || !(worded(t) || AT_LEAST.containsMatchIn(t)) || listOf(STREAK, GAP, APART, HEADCOUNT, SAME_DAY, WISH_WORD, REPORTED, ASKING).any { it.containsMatchIn(c.text) }) continue
            if (c.staff.isEmpty()) { if (!held(null, k)) out += "${st.shifts[k].kigou} の回数" }
            else c.staff.filter { !held(it, k) }.forEach { out += "${st.staff[it].name} の ${st.shifts[k].kigou}" }
        }
        if (!onePerson) for (i in h.said.people()) {
            val mine = h.said.of(i); if (mine == null && h.said.manyPeople) continue
            for (k in mine?.shifts ?: h.said.shiftsSaid(h.said.text)) if (!held(i, k) && zero(st, h, k, i)) out += "${st.staff[i].name} の ${st.shifts[k].kigou}"
        }
        val groups = rows.filter { it[0] == "以外" || it[0] == "全員" }.map { AiInput.matchGroup(st, it.getOrElse(1) { "" }) }
        // 並べて言ったグループと、別の日数を言ったグループ（「新人は毎週2日、ベテランは毎週3日、夜勤以外に」）
        if (groups.isNotEmpty() && null !in groups && !SAME_DAY.containsMatchIn(h.said.text)) (beside(st, h, groups.filterNotNull().toSet()) + h.said.counted().filter { WEEKLY.containsMatchIn(it.text) }.flatMap { groupsIn(st, it.text) } - groups.toSet()).forEach { g -> g?.let { out += "${st.groups[it].name}グループ" } }
        return if (out.isEmpty()) null else AiInput.Rejected("文の" + out.take(4).joinToString("") { "「$it」" } + "の決まり", "入っていません（AI の読み取りに出てきませんでした）。必要なら、その決まりだけを言い直してください")
    }

    /** 1 人の回数の行 [rows] だけがあって、文の頭の「夜勤は月4回まで、佐藤さんだけ6回まで」の 4 回（全員の回数）が入っていないか。 */
    fun everyoneToo(st: MagiState, h: AiInput.Heard, rows: List<List<String>>): Boolean = rows.any { r -> r[0] == "回数" && AiInput.matchStaff(st, r.getOrElse(1) { "" })?.let { i -> AiInput.matchShift(st, r.getOrElse(2) { "" })?.let { k ->
        h.said.counted().any { c -> c.staff.isEmpty() && k in c.shifts && worded(directed(c.text)) && !NOT_MONTH.containsMatchIn(c.text) && AiInput.numbersIn(c.text).any { n -> h.said.ownCounts(i, k, n).isNotEmpty() } } } } == true }

    /** グループ [used] のどれかと、文で並べて言ったグループ（「新人とベテランは」）。 */
    fun beside(st: MagiState, h: AiInput.Heard, used: Set<Int>): Set<Int> {
        fun words(g: Int) = listOf(st.groups[g].name, st.groups[g].kigou).map(AiInput::fold).filter { it.length >= 2 }.distinct().joinToString("|") { Regex.escape(it) }
        return h.said.sentences.flatMap { s -> groupsIn(st, s).let { gs -> if (gs.none(used::contains)) emptySet() else gs.filter { g -> g !in used && words(g).isNotEmpty() && used.any { u -> words(u).isNotEmpty() &&
            Regex("(?:${words(u)})(?:グループ)?$BETWEEN(?:${words(g)})|(?:${words(g)})(?:グループ)?$BETWEEN(?:${words(u)})").containsMatchIn(s) } } } }.toSet()
    }
    private val STREAK_RULE = Regex("(?:まで|以内|限度|上限|禁止|不可|(?:入れ|続け|続か|なら)(?:ない|ません))")
    private val APART = Regex("の間は|(?:あけ|空け|開け)(?:る|て|た|な)")
    private val ONLY_THEM = Regex("^(?:以外|しか|だけ|のみ)")
    private val WEEKLY = Regex("毎週|週に|週ごと|第[1-6一二三四五六]週")
    private const val BETWEEN = "(?:と|や|・|、|か|も|及び|および|または|又は)"

    // 「日を探す」: 除くシフトを言う形と、入れる・休める日を聞く形
    private val EXCLUDES = Regex("以外|じゃな|な(?:い|く|し)|無(?:い|し)|除|のぞ|抜き|外し|外れ|ほか|他の")
    private val CAN_DO = Regex("出勤|勤務(?!表)|働(?!き方)|入れる|入れそう|はいれる|休め|(?:取|と)れ(?!な)")
    private val EITHER_WHO = Regex("どちらか|どっちか|いずれか|(?:誰|だれ)か|のうち[1一]人|[1一]人でも")
    private const val TO_FREE_DAY = "この入口で探せるのは「○○以外にできる日」だけです。「夜勤以外にできる日」のように、除くシフトで言い直してください"
    /** 「日を探す」の行 [c]（[line]）が、文の言い方と合っているか: 除くシフトなのに文に「以外」が無い（「夜勤に入れる日」）、並べて除いた 2 つ目のシフト・並べて言った 2 人目が行に無い。 */
    fun search(st: MagiState, h: AiInput.Heard, c: List<String>, line: String, staff: Set<Int>?, group: Int?, ex: Set<Int>, done: String, labels: List<String> = emptyList()): AiInput.Rejected? {
        fun sym(ks: Set<Int>) = ks.sorted().joinToString("・") { st.shifts[it].kigou }
        fun row(mark: Char, who: String = c[1], off: Set<Int> = ex) = ok("探す|$who|${c[2]}|${c[3]}|${off.sorted().joinToString("、") { st.shifts[it].kigou }}", done + mark)
        val said = h.said.text
        if ('x' !in done) {
            // 別の人の「以外」（「佐藤さんが夜勤以外、山本さんが遅番以外にできる日」）は混ぜない
            val one = staff?.singleOrNull()
            val off = h.said.off(one)
            val all = if (one == null || ex.any { it in h.said.shiftsSaid(h.said.talkOf(one)) }) off + ex else off
            if (!EXCLUDES.containsMatchIn(said)) ex.ifEmpty { if (CAN_DO.containsMatchIn(said)) h.said.shiftsSaid(said) else emptySet() }.let { ks ->
                if (ks.isNotEmpty()) return ask(line, "文に「以外」「じゃない」などの言い方がありません（この入口が探すのは、除くシフトのほかにできる日です）", "${sym(ks)} 以外にできる日を探しますか？", listOf(
                    AiInput.Option("${sym(ks)} 以外にできる日を探す", row('x', off = ks)), AiInput.Option("${sym(ks)} に入れる日・取れる日を知りたい", note("${sym(ks)} の日", TO_FREE_DAY)))) }
            else if (!ex.containsAll(off)) return ask(line, "文では「${sym(off)} 以外」と言っています", "どのシフト以外にできる日を探しますか？", listOf(
                AiInput.Option("${sym(all)} 以外", row('x', off = all)), if (ex.isEmpty()) AiInput.Option("どのシフトでも", row('x')) else AiInput.Option("${sym(ex)} 以外だけ", row('x'))))
        }
        if ('w' !in done) {
            fun who(names: List<String>, reason: String, together: AiInput.Option? = null) = ask(line, reason, "誰について探しますか？", names.take(4).map { AiInput.Option("$it だけ", row('w', who = it)) } + listOfNotNull(together))
            // 「山本さんか直美さんのどちらかが」「研修か普通のどちらかのグループが」: いっしょに探すか、1 人ずつか
            if (labels.size > 1 && (EITHER_WHO.containsMatchIn(said) || h.said.orListed(staff.orEmpty()))) return who(labels, "文に「どちらか」「または」の言い方があります", AiInput.Option("${labels.joinToString("・")}（いっしょに）", row('w', who = labels.joinToString("、"))))
            // 「○○さん以外の全員」「研修以外の人」
            val left = if (staff == null) st.staff.indices.filter(h.said::excluded) else if (group != null && Regex("(?:" + listOf(st.groups[group].name, st.groups[group].kigou).map(AiInput::fold).filter { it.length >= 2 }.joinToString("|") { Regex.escape(it) } + ")(?:グループ)?(?:の(?:人|方|職員|スタッフ|メンバー))?(?:以外|を除|抜き)").containsMatchIn(said)) staff.toList() else emptyList()
            val others = st.staff.indices - left.toSet()
            if (left.isNotEmpty() && others.isNotEmpty() && (staff != null || AiInput.norm(c[1]) == AiInput.norm("全員"))) return ask(line, "文では「${group?.let { st.groups[it].name } ?: left.joinToString("・") { st.staff[it].name }} 以外」と言っています", "誰について探しますか？", listOf(
                AiInput.Option("${group?.let { st.groups[it].name + "グループ" } ?: left.joinToString("・") { st.staff[it].name }} 以外の ${others.size} 人", row('w', who = others.joinToString("、") { st.staff[it].name })), AiInput.Option(if (group != null) "${st.groups[group].name}グループ" else "全員", row('w'))))
            staff?.singleOrNull()?.let { h.namesakes(st, it) }?.takeIf { it.isNotEmpty() }?.let { return who(it.sorted().map { i -> st.staff[i].name }, "文の名前に当てはまる人が ${it.size} 人います") }
            val more = staff.orEmpty().flatMap { h.said.beside(it) }.toSet().filterNot(h.said::excluded).toSet()
            val names = if ((more - staff.orEmpty()).isNotEmpty()) more.sorted().map { st.staff[it].name } else group?.let { g -> beside(st, h, setOf(g)).takeIf { it.isNotEmpty() }?.let { (it + g).sorted().map { x -> st.groups[x].name } } }.orEmpty()
            if (names.isNotEmpty()) return ask(line, "文では「${names.joinToString("・")}」と並べて言っています", "誰について探しますか？",
                listOf(AiInput.Option("${names.joinToString("・")}（いっしょに）", row('w', who = names.joinToString("、")))) + names.take(3).map { AiInput.Option("$it だけ", row('w', who = it)) })
        }
        return null
    }
    /** 除くシフトの無い「出勤できる日」「休める日」か＝除くシフトを聞く。 */
    fun openSearch(h: AiInput.Heard): Boolean = !EXCLUDES.containsMatchIn(h.said.text) && CAN_DO.containsMatchIn(h.said.text)

    /** 日を言わずに、[staff] の [k] を打ち消した話か（「夜勤免除を強く希望しています」）。希望の入口は「決まり」へ案内するので（[never]）、ルールの入口では希望の話として捨てずに上限を聞く。 */
    fun monthLong(h: AiInput.Heard, staff: Int, k: Int?): Boolean {
        if (k == null) return false
        if (never(h, staff, k)) return true
        val mine = h.said.of(staff)
        val noDays = if (mine != null) mine.days.isEmpty() else h.said.days.isEmpty() && h.said.dates.isEmpty()
        return noDays && !SOME_DAY.containsMatchIn(h.said.talkOf(staff)) && ZERO_WORD.containsMatchIn(NOT_NEGATION.replace(NO_LIMIT.replace(h.said.aroundShift(k, staff), "＿"), "＿"))
    }

    /** [staff] の [k] の話が「上限はなしにして」（＝決まりを外す話）か。 */
    fun unlimits(h: AiInput.Heard, k: Int, staff: Int): Boolean = NO_LIMIT.containsMatchIn(h.said.aroundShift(k, staff))

    /** 日を言わずに「希望を消して」と言った話か（＝消し方を案内する）。 */
    fun cancelsAll(st: MagiState, h: AiInput.Heard, staff: Int): AiInput.Rejected? {
        val mine = h.said.of(staff)
        val noDays = if (mine != null) mine.days.isEmpty() else h.said.days.isEmpty() && h.said.dates.isEmpty()
        return if (noDays && WishCue.CANCEL.regex.containsMatchIn(h.said.about(staff = staff))) AiInput.Rejected("${WishCue.CANCEL.label}（${st.staff[staff].name}）", WishCue.CANCEL.text) else null
    }

    // 「やめて」「なしに」「外して」は禁止の頼み方でもある＝決まりを消す話は、はっきりした言い方だけで見る
    private val REMOVE = Regex("取り消|取消|キャンセル|撤回|削除|解除|(決まり|ルール|制約|設定|上限|下限)を?(消|なく|無く|やめ|外)")
    val REMOVAL = AiInput.Rejected("決まりを消す・変える", "この入口は決まりを足すだけです。消す・変えるのは、年間マスターの一覧の行（右端の「削除」・タップで変更）で行います")

    /** [shifts]（と [staff]）の話が、決まりを消す話か。 */
    fun removes(h: AiInput.Heard, shifts: List<Int>, staff: Int? = null): Boolean = REMOVE.containsMatchIn(h.said.about(shifts, staff))

    // その週だけの日数（「第2週は3日休みたい」「来週は3日休みたい」）は、どちらの入口にも入れ先が無い＝ルールの入口へ回さない（希望の入口へ戻されるだけ）
    private const val NO_WEEK_COUNT = "その週だけの日数は入れられません（日が決まったら日付で入れます）。月の回数は、年間マスターの⑤にある「言葉でルールを入れる」で入れます"
    private const val MONTH_COUNT = "月の回数の決まりは、年間マスターの⑤にある「言葉でルールを入れる」で「月に○回以上」のように入れます"
    private val WEEK_DAYS = Regex("(第[1-6一二三四五六]週目?|[1-6一二三四五六]週目)(は|に|で|も)?[1-7]日")
    private val THIS_WEEK_DAYS = Regex("(今週|来週|再来週|翌週|先週|第[1-6一二三四五六]週目?|[1-6一二三四五六]週目)(は|に|も|で)?(?<!\\d)[1-7]日")
    private val RULE_WORD = Regex("連勤|禁止|ルール|決まり|回以上|回まで|人以上|毎月|次の日(?!曜)|翌日|続けて|連続")
    private val BULK = Regex("毎週|毎日|土日|平日|(?<![今来先])週末|全員|みんな|グループ")
    private val FIND = Regex("空いて|あいて|できる日|いつなら|いつが|どの日")

    /** この入口では入れられない内容の行き先（3 件まで）。[rules]＝ルールの入口、[read]＝1 件でも読めた、[wrongEntrance]＝もう一方の入口の形の行があった、[asked]＝すでに出す問い（同じ行き先を選べる問いがあれば案内を重ねない）、[groupRow]＝グループの日数の行があった、[askedMonthLong]＝日を言わない打ち消しの話（[monthLong]）の上限を聞いている（希望の入口へは案内しない）。入口違い・質問の案内は 1 件も読めなかったときだけ。 */
    fun hints(h: AiInput.Heard, rules: Boolean, read: Boolean, wrongEntrance: Boolean, asked: List<AiInput.Rejected> = emptyList(), groupRow: Boolean = false, askedMonthLong: Boolean = false): List<AiInput.Rejected> {
        val c = h.said.text
        // 曜日の言い方は [AiInput.resolveDays] が日付に開く＝利用者の書いた文で見る
        val typed = AiInput.fold(h.text)
        val out = ArrayList<AiInput.Rejected>()
        if (rules) {
            if (HEADCOUNT.containsMatchIn(c)) out += AiInput.Rejected("1 日の人数の決まり",
                "この入口では入れられません。年間マスターの①（シフトごとの必要人数）・④「グループのレンジ」か、月次条件の必要人数（日ごと）で入れます")
            if (GAP.containsMatchIn(c)) out += AiInput.Rejected("シフトの間隔の決まり", "この入口では入れられません。年間マスターの⑤「シフトの間隔」で入れます")
            // 「全員が同じ日にそろう」の行を読めた・聞いているとき [groupRow] は、同じ日の組み合わせの案内を重ねない
            if (SAME_DAY.containsMatchIn(c) && !(groupRow && ALL_HANDS.containsMatchIn(c)) && asked.none { r -> r.ask?.options?.any { it.value.contains(TO_PAIR) } == true })
                out += AiInput.Rejected("同じ日の組み合わせの決まり", "この入口では入れられません。$TO_PAIR")
            if (wrongEntrance || (!read && !askedMonthLong && WISH_WORD.containsMatchIn(c))) out += AiInput.Rejected("希望", "希望は、月次条件の「言葉で希望を入れる」で入れます")
        } else {
            if (!read && asked.none { it.ask != null } && BULK.containsMatchIn(typed)) out += AiInput.Rejected("曜日ごと・全員の希望", "この入口は「だれが・何日に・どのシフト」の希望だけです。曜日ごと・全員の希望は、勤務表の下の「希望の一括操作」で入れます")
            if (wrongEntrance || (!read && RULE_WORD.containsMatchIn(c))) {
                // 「第2週に夜勤以外を3日以上」はルールの入口で入る＝その案内のまま
                val week = WEEK_DAYS.containsMatchIn(c) && "以外" !in c && asked.none { r -> r.ask?.options?.any { NO_WEEK_COUNT in it.value } == true }
                if (week) out += AiInput.Rejected("その週だけの日数", NO_WEEK_COUNT)
                if (!week || RULE_WORD.containsMatchIn(c)) out += AiInput.Rejected("決まり（ルール）", "決まりは、年間マスターの⑤にある「言葉でルールを入れる」で入れます")
            }
            // 何も読めなかった取り消し・打ち消しの頼み（「さっきのを取り消して」「24日は夜勤を入れないで」）
            if (!read && out.isEmpty() && asked.isEmpty()) listOf(WishCue.CANCEL, WishCue.NEG).firstOrNull { it.regex.containsMatchIn(c) }?.let { out += AiInput.Rejected(it.label, it.text) }
        }
        if (!read && FIND.containsMatchIn(c)) out += AiInput.Rejected("日を探す質問", "空いている日は、月次条件の「言葉で日を探す」で尋ねます")
        return out.take(3)
    }
}
