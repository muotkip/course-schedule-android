package com.hetao.schedule.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/**
 * 基于 ML Kit 中文文字识别(bundled)的 OCR 引擎。
 * 模型打包在 APK 内,不依赖 Google Play 服务,离线可用。
 */
class MlKitOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /**
     * 识别整张图片。
     *
     * 长截图(高宽比 > 1.8)会先切成若干近似方形的块分别识别再合并。
     * 原因:模型会把整图缩放到固定输入尺寸,一张 1440x6112 的长图缩完后
     * 单字高度只剩几个像素,导致大面积漏识;分块后每块内文字占比大幅提高。
     *
     * 这里做**两遍扫描**,第二遍整体下移半个步长。
     * 单遍扫描时,恰巧横跨分块边界的那一行文字有可能两边都读不完整
     * (上块只看到上半截、下块只看到下半截,模型就整行丢弃),
     * 表现出来就是"某一节课毫无理由地消失",而且换一张图/换一次运行还时有时无。
     * 两遍的边界位置互相错开,任何一行至少能完整落在其中一遍的某个块里。
     */
    suspend fun recognize(context: Context, bitmap: Bitmap): List<OcrLine> {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return emptyList()
        if (h <= w * 1.8f) return dedupe(recognizeBitmap(bitmap, 0))

        // 分块尽量接近方形(而不是原来的 1.25 宽高比):块内文字占比更高,识别更稳。
        val blockH = max((w * 1.0f).toInt(), 600).coerceAtMost(h)
        val step = max(blockH - (blockH * 0.25f).toInt(), 1)

        val all = mutableListOf<OcrLine>()
        for (startY in intArrayOf(0, step / 2)) {
            var y = startY
            while (y < h) {
                val bh = min(blockH, h - y)
                all += recognizeRegion(bitmap, y, w, bh)
                if (y + bh >= h) break
                y += step
            }
        }
        return dedupe(all)
    }

    /** 识别 Uri 指向的图片(不做分块,交由调用方控制) */
    suspend fun recognize(context: Context, uri: Uri): List<OcrLine> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromFilePath(context, uri)
            recognizer.process(image)
                .addOnSuccessListener { cont.resume(flatten(it, 0)) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }

    /** 裁出源图的一块(独立副本,可安全回收)并识别,坐标已回填到整图坐标系 */
    private suspend fun recognizeRegion(src: Bitmap, y: Int, w: Int, h: Int): List<OcrLine> {
        val sub = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(sub).drawBitmap(src, 0f, -y.toFloat(), null)
        return try {
            recognizeBitmap(sub, y)
        } finally {
            runCatching { sub.recycle() }
        }
    }

    private suspend fun recognizeBitmap(bitmap: Bitmap, yOffset: Int): List<OcrLine> =
        suspendCancellableCoroutine { cont ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { cont.resume(flatten(it, yOffset)) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }

    private fun flatten(result: com.google.mlkit.vision.text.Text, yOffset: Int): List<OcrLine> {
        val out = mutableListOf<OcrLine>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val txt = line.text.trim()
                val r = line.boundingBox
                if (txt.isEmpty() || r == null) continue
                out.add(
                    OcrLine(
                        txt,
                        TextBox(r.left, r.top + yOffset, r.right, r.bottom + yOffset)
                    )
                )
            }
        }
        return out
    }

    /**
     * 重叠区内的同一行会被识别两次,按「文本相同或高度相近 + 水平重叠 + 垂直重叠」去重。
     *
     * 两点讲究:
     *  1. 必须同时比较水平位置,否则不同列的同名文字(如多个单元格都写"冯敏")会被误删;
     *  2. 两遍扫描读到的同一行未必逐字相同(可能一边多认出一个标点,或把长行截短),
     *     所以不能要求严格相等 —— 只要一方包含另一方且位置重叠,就算同一行,
     *     并保留信息更完整的那一份(否则会留下半截文本,导致周次/课名残缺)。
     */
    private fun dedupe(lines: List<OcrLine>): List<OcrLine> {
        val out = mutableListOf<OcrLine>()
        for (l in lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))) {
            val idx = out.indexOfFirst { o ->
                sameText(o.text, l.text) &&
                    o.box.overlapX(l.box) > 0.5f * min(o.box.width, l.box.width) &&
                    o.box.overlapY(l.box) > 0.6f * min(o.box.height, l.box.height)
            }
            when {
                idx < 0 -> out.add(l)
                l.text.length > out[idx].text.length -> out[idx] = l
            }
        }
        return out
    }

    /** 两行文字是不是同一行(允许一边把另一边截断) */
    private fun sameText(a: String, b: String): Boolean {
        if (a == b) return true
        val x = a.replace(" ", "").replace("　", "")
        val y = b.replace(" ", "").replace("　", "")
        if (x == y) return true
        if (x.length < 3 || y.length < 3) return false
        return x.contains(y) || y.contains(x)
    }

    fun close() {
        runCatching { recognizer.close() }
    }
}
