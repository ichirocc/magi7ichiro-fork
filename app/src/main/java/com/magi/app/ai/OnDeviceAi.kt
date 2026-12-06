package com.magi.app.ai

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlin.coroutines.cancellation.CancellationException

/**
 * 端末内の生成 AI（AICore の Gemini Nano、ML Kit GenAI Prompt API）を呼ぶ薄い窓口（3.727.141）。
 * 対応していない端末・AICore の無い端末・失敗はすべて null／false で返し、呼び出し側は今の画面のまま動く。
 * 文の解釈と検査は [com.magi.app.ui.AiInput]（AI の出力は信用しない）。前面にいる間だけ使える（AICore の制約）。
 */
object OnDeviceAi {
    enum class State { UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, AVAILABLE }

    private var model: GenerativeModel? = null

    @Synchronized private fun client(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    /** [block] の失敗を null にする。取り消し（画面を閉じた）は飲み込まずに伝える。 */
    private inline fun <T> orNull(block: () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    suspend fun state(): State = orNull {
        when (client().checkStatus()) {
            FeatureStatus.AVAILABLE -> State.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> State.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> State.DOWNLOADING
            else -> State.UNAVAILABLE
        }
    } ?: State.UNAVAILABLE

    /** 使える状態にする（必要ならモデルを落とす）。使えれば true。 */
    suspend fun ensureReady(): Boolean {
        when (state()) {
            State.AVAILABLE -> return true
            State.UNAVAILABLE -> return false
            else -> orNull { client().download().collect { } }
        }
        return state() == State.AVAILABLE
    }

    /** 1 回の生成。温度は低め（読み取りは決まった形が欲しい）。失敗は null。 */
    suspend fun generate(prompt: String, temperature: Float = 0.1f): String? = orNull {
        client().generateContent(generateContentRequest(TextPart(prompt)) {
            this.temperature = temperature
            topK = 10
        }).candidates.firstOrNull()?.text
    }
}
