package com.magi.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magi.app.ai.PhotoText
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * 測定（合否なし）: 架空の勤務表の写真で、線で消して書き直したマスがアプリの読み方（[PhotoGrid]→[PhotoCells]→ML Kit→[PhotoRead]）で
 * 何として取り込まれるかを数える。結果は外部ファイル置き場の photo_strike.txt と、表の絵 photo_strike_N.png。
 */
@RunWith(AndroidJUnit4::class)
class PhotoStrikeMeasure {
    private val days = 31
    private val names = listOf("青木 春子", "森田 一郎", "加納 澄子", "坂上 智子", "木村 遥", "大野 健", "西川 美和", "長谷 薫", "石井 茂", "松浦 里美", "岡本 拓", "藤田 恵", "宮下 光", "小池 直子", "上原 誠")
    private val symbols = listOf("日", "夜", "明", "休", "早", "遅", "有", "A4", "Pｼ")
    private val week = "金土日月火水木"

    /** 消し方: DOUBLE＝二重線＋小さく書き直し、SLASH＝斜め 1 本＋書き直し、ONLY＝二重線だけ、SCRIBBLE＝塗りつぶし＋書き直し。 */
    private enum class Strike { DOUBLE, SLASH, ONLY, SCRIBBLE }
    private class Struck(val old: Int, val new: Int, val how: Strike)

    private class Drawn(val bmp: Bitmap, val sched: Array<IntArray>, val struck: Map<Pair<Int, Int>, Struck>)

    private val out = StringBuilder()
    private fun say(s: String) { Log.i("PHOTOM", s); out.append(s).append('\n') }

    private fun draw(seed: Int, tilt: Float, noisy: Boolean): Drawn {
        val rnd = Random(seed)
        val nameW = 210; val cw = 44; val rh = 42; val x0 = 40; val y0 = 110
        val w = x0 * 2 + nameW + days * cw; val h = y0 + (2 + names.size) * rh + 60
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Color.rgb(250, 249, 244))
        c.save(); c.rotate(tilt, w / 2f, h / 2f)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 25, 25); typeface = Typeface.DEFAULT }
        val line = Paint().apply { color = Color.rgb(70, 70, 70); strokeWidth = 2f }
        fun text(s: String, cx: Float, cy: Float, size: Float, p: Paint = ink) { p.textSize = size; val b = p.fontMetrics; c.drawText(s, cx - p.measureText(s) / 2, cy - (b.ascent + b.descent) / 2, p) }
        text("2027年1月 勤務表", w / 2f, 60f, 34f)
        val sched = Array(names.size) { IntArray(days) { rnd.nextInt(symbols.size) } }
        val struck = HashMap<Pair<Int, Int>, Struck>()
        for (s in names.indices) for (d in (0 until days).shuffled(rnd).take(4)) {
            val old = sched[s][d]; var nw = rnd.nextInt(symbols.size); if (nw == old) nw = (nw + 1) % symbols.size
            struck[s to d] = Struck(old, nw, Strike.entries[(s * 4 + struck.size) % 4])
        }
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 50, 140); strokeWidth = 2.2f; style = Paint.Style.STROKE; typeface = Typeface.DEFAULT }
        val penText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 50, 140); typeface = Typeface.DEFAULT; textSkewX = -0.2f }
        for (r in 0 until 2 + names.size) {
            val y = y0 + r * rh; val cy = y + rh / 2f
            if (r == 0) text("氏名", x0 + nameW / 2f, cy, 22f)
            if (r >= 2) text(names[r - 2], x0 + nameW / 2f, cy, 24f)
            for (d in 0 until days) {
                val cx = x0 + nameW + d * cw + cw / 2f
                when (r) {
                    0 -> text("${d + 1}", cx, cy, 20f)
                    1 -> text("${week[d % 7]}", cx, cy, 20f)
                    else -> {
                        val s = r - 2; text(symbols[sched[s][d]], cx, cy, 24f)
                        struck[s to d]?.let { k ->
                            val l = cx - 14; val rr = cx + 14
                            when (k.how) {
                                Strike.DOUBLE, Strike.ONLY -> { c.drawLine(l, cy - 3, rr, cy - 4, pen); c.drawLine(l, cy + 3, rr, cy + 2, pen) }
                                Strike.SLASH -> c.drawLine(l, cy + 12, rr, cy - 12, pen)
                                Strike.SCRIBBLE -> for (i in 0 until 7) c.drawLine(l + i * 4, cy + 10, l + i * 4 + 6, cy - 10, pen)
                            }
                            if (k.how != Strike.ONLY) text(symbols[k.new], cx + 11, y + 10f, 15f, penText)
                        }
                    }
                }
            }
        }
        for (r in 0..2 + names.size) c.drawLine(x0.toFloat(), (y0 + r * rh).toFloat(), (x0 + nameW + days * cw).toFloat(), (y0 + r * rh).toFloat(), line)
        for (k in 0..days + 1) { val x = (if (k == 0) x0 else x0 + nameW + (k - 1) * cw).toFloat(); c.drawLine(x, y0.toFloat(), x, (y0 + (2 + names.size) * rh).toFloat(), line) }
        c.restore()
        val shown = if (noisy) {
            val small = Bitmap.createScaledBitmap(bmp, w * 3 / 4, h * 3 / 4, true); val back = Bitmap.createScaledBitmap(small, w, h, true)
            val px = IntArray(w * h); back.getPixels(px, 0, w, 0, 0, w, h)
            for (i in px.indices) { val n = rnd.nextInt(-10, 11); val x = i % w; val f = 0.85 + 0.15 * x / w
                fun ch(v: Int) = ((v * f).toInt() + n).coerceIn(0, 255)
                px[i] = Color.rgb(ch(Color.red(px[i])), ch(Color.green(px[i])), ch(Color.blue(px[i]))) }
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        } else bmp
        return Drawn(shown, sched, struck)
    }

    /** アプリと同じ順（MagiViewModelAi.uprightTable の向き 0）。途中で止まれば理由を出して null。 */
    private var lastGrid: PhotoGrid.Grid? = null
    private var lastBlocks: List<PhotoGrid.Block?> = emptyList()

    private suspend fun read(bmp: Bitmap): PhotoRead.Photo? {
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        val grid = PhotoGrid.find(PhotoGrid.Picture(px, bmp.width, bmp.height)) ?: run { say("  罫線の表が見つからない"); return null }
        val blocks = PhotoGrid.fitAll(grid.blocks, days)
        lastGrid = grid; lastBlocks = blocks
        say("  表 ${grid.blocks.size}・合った表 ${blocks.count { it != null }}")
        if (blocks.all { it == null }) return null
        suspend fun words(sheets: List<PhotoCells.Sheet>) = sheets.map { PhotoRead.words(it, PhotoText.chars(it.pic)) }
        val nameWords = words(PhotoCells.names(grid, blocks))
        say("  氏名の列で読めた語 ${nameWords.sumOf { it.size }}")
        val heads = words(PhotoCells.heads(grid, blocks))
        val plan = PhotoRead.plan(grid, blocks, days, names, emptySet(), nameWords, heads) ?: run { say("  職員の行が見つからない"); return null }
        return plan.read(words(plan.sheets()), symbols)
    }

    private val feats = ArrayList<Pair<String, Pair<Float, Float>>>()

    /** 罫線のマスの線の長さを、表の中の空でないマスの横の線の中央値で割る（[PhotoCells.lines]）。 */
    private fun lineStats(dr: Drawn) {
        val grid = lastGrid ?: return; val b = lastBlocks.firstOrNull { it != null } ?: return
        if (b.rows.size - 1 != 2 + names.size) { say("  行の数が違う ${b.rows.size - 1}"); return }
        val raw = HashMap<Pair<Int, Int>, Pair<Float, Float>>()
        for (s in names.indices) for (d in 0 until days) {
            val k = PhotoCells.ink(grid.flat, b.cell(s + 2, d + 1))
            raw[s to d] = PhotoCells.lines(k)
        }
        val m = raw.values.map { it.first }.filter { it > 0f }.sorted().let { it[it.size / 2] }
        for ((at, v) in raw) feats += (dr.struck[at]?.how?.name ?: "消していない") to (v.first / m to v.second / m)
    }

    @Test fun measure() = runBlocking {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)!!
        val total = HashMap<String, Int>()
        // 11〜13＝線の長さの基準を決めた写真、21〜23＝決めたあとに初めて使う写真
        val pics = listOf(Triple(11, 0f, false), Triple(12, 1.2f, true), Triple(13, -0.8f, true), Triple(21, 0.5f, false), Triple(22, -1.5f, true), Triple(23, 2.0f, true))
        for ((n, p) in pics.withIndex()) {
            val (seed, tilt, noisy) = p
            val t0 = System.currentTimeMillis()
            val dr = draw(seed, tilt, noisy)
            File(dir, "photo_strike_$n.png").outputStream().use { dr.bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            say("写真 $n（種 $seed・傾き $tilt・ざらつき $noisy）")
            val photo = read(dr.bmp)
            if (photo == null) { total["読めない写真"] = (total["読めない写真"] ?: 0) + 1; continue }
            val rowOf = photo.lines.withIndex().filter { it.value.staff >= 0 }.associate { it.value.staff to it.index }
            say("  職員の行 ${rowOf.size}/${names.size}・記号のまとまり ${photo.marks.size}・${(System.currentTimeMillis() - t0) / 1000} 秒")
            val count = HashMap<String, Int>()
            fun add(k: String) { count[k] = (count[k] ?: 0) + 1; total[k] = (total[k] ?: 0) + 1 }
            for (s in names.indices) {
                val l = rowOf[s] ?: continue
                for (d in 0 until days) {
                    val m = photo.cells[l][d]; val mark = if (m >= 0) photo.marks[m] else null
                    val got = mark?.shift ?: -1; val sure = mark?.sure ?: false
                    val k = dr.struck[s to d]
                    if (k == null) add(when { mark?.struck == true -> "消していない: 消したと見た"; got == dr.sched[s][d] && sure -> "消していない: 正しい"; got == dr.sched[s][d] -> "消していない: 正しい（推定）"; got < 0 -> "消していない: 決められない"; else -> "消していない: 違う記号" })
                    else {
                        val what = when { mark?.struck == true -> "消したと分かった"; got == k.old && sure -> "消した記号のまま（確定）"; got == k.old -> "消した記号のまま（推定）"; got == k.new -> if (sure) "書き直した記号（確定）" else "書き直した記号（推定）"; got < 0 -> "決められない"; else -> "違う記号" }
                        add("消した ${k.how}: $what")
                        if (got == k.old) say("    消したのに ${symbols[k.old]}: 行 ${s + 1} 日 ${d + 1} ${k.how} 読めた字「${mark?.word}」")
                    }
                }
            }
            count.toSortedMap().forEach { (k, v) -> say("  $k $v") }
            lineStats(dr)
        }
        say("線の長さ（表の中央値に対する比）")
        for ((k, v) in feats.groupBy({ it.first }, { it.second }).toSortedMap()) {
            fun q(l: List<Float>, f: Double) = l.sorted().let { if (it.isEmpty()) 0f else it[(f * (it.size - 1)).toInt()] }
            val fl = v.map { it.first }; val sl = v.map { it.second }
            say("  $k ${v.size} 横: 最小 ${"%.2f".format(q(fl, 0.0))} 10% ${"%.2f".format(q(fl, .1))} 中 ${"%.2f".format(q(fl, .5))} 90% ${"%.2f".format(q(fl, .9))} 最大 ${"%.2f".format(q(fl, 1.0))}" +
                " / 斜め: 最小 ${"%.2f".format(q(sl, 0.0))} 10% ${"%.2f".format(q(sl, .1))} 中 ${"%.2f".format(q(sl, .5))} 90% ${"%.2f".format(q(sl, .9))} 最大 ${"%.2f".format(q(sl, 1.0))}")
        }
        for (tf in listOf(1.15f, 1.25f, 1.35f, 1.5f)) for (ts in listOf(0.8f, 1.0f, 1.2f)) {
            val hit = feats.groupBy { it.first }.mapValues { (_, v) -> v.count { it.second.first >= tf || it.second.second >= ts } }
            say("  横≧$tf または 斜め≧$ts: " + hit.entries.joinToString("、") { "${it.key} ${it.value}" })
        }
        say("合計"); total.toSortedMap().forEach { (k, v) -> say("  $k $v") }
        File(dir, "photo_strike.txt").writeText(out.toString())
    }
}
