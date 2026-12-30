package com.magi.app.ai

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.magi.app.ui.PhotoGrid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 端末内の文字の読み取り（ML Kit、日本語）。勤務表の写真の題名と、マスの中の字を読む（[com.magi.app.ui.PhotoRead] が使う）。
 * 読み取りの部品は Google Play 開発者サービスが入れる（初回は入るまで使えない）。使えないときは空＝AI の答えだけで読む。
 */
object PhotoText {
    /** 1 行ずつ。 */
    suspend fun lines(picture: PhotoGrid.Picture): List<PhotoGrid.Text> = read(picture) { t -> t.textBlocks.flatMap { b -> b.lines }.mapNotNull { l -> at(l.text, l.boundingBox) } }

    /** 1 字ずつ。 */
    suspend fun chars(picture: PhotoGrid.Picture): List<PhotoGrid.Text> =
        read(picture) { t -> t.textBlocks.flatMap { b -> b.lines }.flatMap { l -> l.elements }.flatMap { e -> e.symbols }.mapNotNull { c -> at(c.text, c.boundingBox) } }

    private fun at(text: String, box: Rect?) = box?.let { PhotoGrid.Text(text, it.centerX(), it.centerY()) }

    private suspend fun read(picture: PhotoGrid.Picture, take: (Text) -> List<PhotoGrid.Text>): List<PhotoGrid.Text> = try {
        val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        val bitmap = Bitmap.createBitmap(picture.px, picture.w, picture.h, Bitmap.Config.ARGB_8888)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
            }?.let(take).orEmpty()
        } finally {
            recognizer.close()
        }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
}
