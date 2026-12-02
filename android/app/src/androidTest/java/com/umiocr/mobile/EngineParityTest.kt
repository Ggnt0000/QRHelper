package com.umiocr.mobile

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umiocr.mobile.ocr.LayoutMode
import com.umiocr.mobile.ocr.OcrEngine
import com.umiocr.mobile.ref.LegacyEngine
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max

/**
 * 共享层（OcrCore）与旧 OpenCV 实现的逐块比对。
 *
 * 关注的不是"字符数是否相同"，而是"每个文本框识别出来的内容是否相同"——
 * 字符数差异可能只是排版空格策略造成，而块内容差异才说明采样链路变了。
 */
@RunWith(AndroidJUnit4::class)
class EngineParityTest {

    private val TAG = "ENGINE"

    @Test
    fun compareBlocks() {
        OpenCvInit.ensure()
        val inst = InstrumentationRegistry.getInstrumentation()
        val bmp = inst.context.assets.open("test_ocr.png").use { BitmapFactory.decodeStream(it) }
        checkNotNull(bmp)

        val legacy = LegacyEngine(inst.targetContext)
        legacy.load()
        val a = legacy.recognize(bmp)
        Log.i(TAG, "legacy blocks=${a.size} chars=${a.sumOf { it.first.length }}")

        val engine = OcrEngine(inst.targetContext)
        val r = engine.recognize(bmp, LayoutMode.MULTI_PARA)
        Log.i(TAG, "shared blocks=${r.blocks.size} chars=${r.blocks.sumOf { it.text.length }}")
        Log.i(TAG, "shared text len=${r.text.length}")

        val n = minOf(a.size, r.blocks.size)
        var sameText = 0
        var maxDev = 0f
        for (i in 0 until n) {
            val ta = a[i].first.trim()
            val tb = r.blocks[i].text.trim()
            if (ta == tb) sameText++
            else Log.i(TAG, "DIFF[$i] legacy='$ta'  shared='$tb'")

            // 坐标偏差
            val pa = a[i].second
            val pb = r.blocks[i].pts
            for (k in 0 until 4) {
                maxDev = max(maxDev, max(abs(pa[k * 2] - pb[k][0]), abs(pa[k * 2 + 1] - pb[k][1])))
            }
        }
        Log.i(TAG, "sameText=$sameText/$n  maxCoordDev=%.2f".format(maxDev))
        Log.i(TAG, "legacyTextLen=${a.joinToString("") { it.first }.length}")

        // 顺序差异是否影响最终排版：把旧版块也走一遍 Tbpu，比对最终文本
        val legacyBlocks = a.map { (t, pts) ->
            com.umiocr.mobile.ocr.Block(
                Array(4) { floatArrayOf(pts[it * 2], pts[it * 2 + 1]) }, t.trim(), 1f
            )
        }
        val legacyText = com.umiocr.mobile.ocr.Tbpu.parse(legacyBlocks, LayoutMode.MULTI_PARA)
        Log.i(TAG, "legacy final len=${legacyText.length} shared final len=${r.text.length} identical=${legacyText == r.text}")
        if (legacyText != r.text) {
            val l1 = legacyText.split("\n")
            val l2 = r.text.split("\n")
            for (i in 0 until minOf(l1.size, l2.size)) {
                if (l1[i] != l2[i]) Log.i(TAG, "LINE[$i] legacy='${l1[i]}' shared='${l2[i]}'")
            }
        }

        engine.close()
    }
}
