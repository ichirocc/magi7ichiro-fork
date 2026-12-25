package com.magi.app.ai

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.magi.app.ui.PhotoGrid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 端末内の文字の読み取り（ML Kit、日本語）。勤務表の写真で氏名の位置を探すだけに使う（シフト記号は今までどおり AI が読む）。
 * 読み取りの部品は Google Play 開発者サービスが入れる（初回は入るまで使えない）。使えないときは空＝色は AI の答えのまま。
 */
object PhotoText {
    suspend fun lines(picture: Bitmap): List<PhotoGrid.Text> = try {
        val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        try {
            val text = suspendCancellableCoroutine { cont ->
                recognizer.process(InputImage.fromBitmap(picture, 0))
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
            }
            text?.textBlocks.orEmpty().flatMap { b -> b.lines }.mapNotNull { l ->
                l.boundingBox?.let { r -> PhotoGrid.Text(l.text, r.centerX(), r.centerY()) }
            }
        } finally {
            recognizer.close()
        }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
}
