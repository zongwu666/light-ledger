package com.zhaoyao.lightledger.util

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 本机离线 OCR：只用于识别当前屏幕上的导航文字（微信屏蔽无障碍树时的可视化兜底），图片不落盘、不上传 */
object ScreenOcr {
    data class Line(val text: String, val rect: Rect)

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): List<Line> = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (!cont.isActive) return@addOnSuccessListener
                val lines = ArrayList<Line>()
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val r = line.boundingBox ?: continue
                        lines.add(Line(line.text.trim(), Rect(r)))
                    }
                }
                cont.resume(lines)
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
    }
}