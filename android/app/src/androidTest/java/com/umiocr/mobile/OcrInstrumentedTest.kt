package com.umiocr.mobile

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umiocr.mobile.ocr.LayoutMode
import com.umiocr.mobile.ocr.OcrEngine
import com.google.zxing.PlanarYUVLuminanceSource
import com.umiocr.mobile.ui.packYPlane
import com.umiocr.mobile.util.QrCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class OcrInstrumentedTest {

    private val TAG = "OCRTEST"

    @Test
    fun recognizeSampleImage() {
        OpenCvInit.ensure()
        val inst = InstrumentationRegistry.getInstrumentation()
        val target = inst.targetContext

        val bmp = inst.context.assets.open("test_ocr.png").use {
            BitmapFactory.decodeStream(it)
        }
        assertTrue("测试图片解码失败", bmp != null)
        Log.i(TAG, "image=${bmp!!.width}x${bmp.height}")

        val engine = OcrEngine(target)
        val r = engine.recognize(bmp, LayoutMode.MULTI_PARA)

        Log.i(TAG, "elapsed=${r.elapsedMs}ms blocks=${r.blocks.size} chars=${r.text.length}")

        r.blocks.sortedBy { it.pts.minOf { p -> p[1] } }.forEach {
            val x0 = it.pts.minOf { p -> p[0] }.toInt()
            val y0 = it.pts.minOf { p -> p[1] }.toInt()
            val x1 = it.pts.maxOf { p -> p[0] }.toInt()
            val y1 = it.pts.maxOf { p -> p[1] }.toInt()
            Log.i(TAG, "B %4d,%4d - %4d,%4d  h=%2d | %s".format(x0, y0, x1, y1, y1 - y0, it.text))
        }

        Log.i(TAG, "===== MULTI_PARA =====")
        r.text.split("\n").forEachIndexed { i, line ->
            Log.i(TAG, "M%02d| %s".format(i, line))
        }

        Log.i(TAG, "===== SINGLE_PARA =====")
        val r2 = engine.recognize(bmp, LayoutMode.SINGLE_PARA)
        Log.i(TAG, "single elapsed=${r2.elapsedMs}ms blocks=${r2.blocks.size} chars=${r2.text.length}")
        r2.text.split("\n").forEachIndexed { i, line ->
            Log.i(TAG, "S%02d| %s".format(i, line))
        }

        assertTrue("未检测到文本块", r.blocks.size >= 15)
        assertTrue("识别文本过短", r.text.length >= 100)
        assertTrue("未识别出 Umi 关键字: ${r.text.take(200)}", r.text.contains("Umi", true))
        assertTrue("未识别出 Python 关键字", r.text.contains("Python", true))

        engine.close()
    }

    /** 验证二维码「生成 → 解码」闭环，确认 ZXing 解码链路可用（扫码依赖同一解码器） */
    @Test
    fun qrRoundTrip() {
        val text = "https://example.com/umi?id=42&t=测试"
        val bmp = QrCode.encode(text, 480)
        assertTrue("二维码生成失败", bmp != null)

        val decoded = QrCode.decodeAll(bmp!!)
        Log.i(TAG, "QR roundtrip => $decoded")
        assertTrue("未能解出自己生成的二维码", decoded.any { it == text })
    }

    /**
     * 模拟相机帧：把二维码渲染成带行填充的 Y 平面灰度数据，
     * 走一遍扫码实际使用的 packYPlane → PlanarYUVLuminanceSource → HybridBinarizer → decode 管线。
     */
    @Test
    fun qrDecodesFromSyntheticCameraFrame() {
        val text = "https://example.com/scan?id=7&v=测试"
        val bmp = QrCode.encode(text, 600)
        assertTrue("二维码生成失败", bmp != null)
        val b = bmp!!

        assertEquals(text, decodeYuvFrame(b, invert = false))
        assertEquals("反色码在相机帧路径下也应解出", text, decodeYuvFrame(b, invert = true))
    }

    /** 把 Bitmap 编码成"带行填充的 Y 平面"，再走扫码的完整解码管线 */
    private fun decodeYuvFrame(b: android.graphics.Bitmap, invert: Boolean): String {
        val w = b.width
        val h = b.height
        val rowStride = w + 64 // 模拟 CameraX 常见的行填充
        val buf = ByteBuffer.allocate(rowStride * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = b.getPixel(x, y)
                var lum = (((c shr 16 and 0xFF) * 299 +
                    (c shr 8 and 0xFF) * 587 +
                    (c and 0xFF) * 114) / 1000)
                if (invert) lum = 255 - lum
                buf.put(y * rowStride + x, lum.toByte())
            }
        }
        val data = packYPlane(buf, w, h, rowStride, 1)
        assertTrue("Y 平面重排失败", data != null)
        val src = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
        // 走应用内同一条解码入口，保证测的是线上代码
        return QrCode.decodeLuminance(src) ?: ""
    }
}
