package com.magi.app.ai

import android.graphics.Bitmap
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlin.coroutines.cancellation.CancellationException

/**
 * 端末内の生成 AI（AICore の Gemini Nano、ML Kit GenAI Prompt API）を呼ぶ薄い窓口（3.727.141）。
 * 対応していない端末・AICore の無い端末は [State.UNAVAILABLE]、生成の失敗は [Result] に理由（ML Kit のエラーコード）を載せて返す。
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

    /** 使える状態にする（必要ならモデルを落とし、取得中なら終わるまで最長 [READY_WAIT_MS] 待つ）。返り値は最後の状態。 */
    suspend fun ensureReady(): State {
        when (val s = state()) {
            State.AVAILABLE, State.UNAVAILABLE -> return s
            State.DOWNLOADABLE -> orNull { client().download().collect { } }
            State.DOWNLOADING -> Unit
        }
        val until = System.currentTimeMillis() + READY_WAIT_MS
        while (true) {
            val s = state()
            if (s != State.DOWNLOADING || System.currentTimeMillis() >= until) return s
            kotlinx.coroutines.delay(2_000)
        }
    }

    private const val READY_WAIT_MS = 5 * 60_000L

    sealed interface Result {
        data class Ok(val text: String) : Result
        /** 候補か本文が無かった（[finishReason] は Candidate.FinishReason）。 */
        data class NoAnswer(val finishReason: Int?) : Result
        /** [code] は [GenAiException.ErrorCode]、[retryAfterMs] は端末が示した待ち時間。 */
        data class Failed(val code: Int, val retryAfterMs: Long?, val detail: String) : Result
    }

    /** 生成（[image] があれば画像と文を一緒に渡す）。温度は低め（読み取りは決まった形が欲しい）。混雑（BUSY）だけは待って [BUSY_TRIES] 回まで試す（公式の案内）。 */
    suspend fun generate(prompt: String, temperature: Float = 0.1f, image: Bitmap? = null): Result {
        val config: GenerateContentRequest.Builder.() -> Unit = {
            this.temperature = temperature
            topK = 10
        }
        val req = if (image != null) generateContentRequest(ImagePart(image), TextPart(prompt), config) else generateContentRequest(TextPart(prompt), config)
        var wait = 1_000L
        for (attempt in 1..BUSY_TRIES) {
            val r = once(req)
            if (r !is Result.Failed || r.code != GenAiException.ErrorCode.BUSY || attempt == BUSY_TRIES) return r
            kotlinx.coroutines.delay((r.retryAfterMs ?: wait).coerceIn(0L, MAX_BUSY_WAIT_MS))
            wait *= 2
        }
        error("unreachable")
    }

    private const val BUSY_TRIES = 3
    private const val MAX_BUSY_WAIT_MS = 5_000L

    private suspend fun once(req: GenerateContentRequest): Result = try {
        val c = client().generateContent(req).candidates.firstOrNull()
        c?.text?.let { Result.Ok(it) } ?: Result.NoAnswer(c?.finishReason)
    } catch (e: CancellationException) {
        throw e
    } catch (e: GenAiException) {
        val size = if (e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE) tokens(req) else ""
        Result.Failed(e.errorCode, e.retryDelay.toMillis().takeIf { it > 0 }, "${e.message.orEmpty()}$size（AICore ${e.aiCoreErrorCode}/${e.aiCoreErrorType}）")
    } catch (e: Throwable) {
        Result.Failed(GenAiException.ErrorCode.UNKNOWN, null, "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
    }

    /** 入力の大きさと端末の上限（トークン）。測れなければ空。 */
    private suspend fun tokens(req: GenerateContentRequest): String =
        orNull { "・${client().countTokens(req).totalTokens} トークン／上限 ${client().getTokenLimit()}" }.orEmpty()
}
