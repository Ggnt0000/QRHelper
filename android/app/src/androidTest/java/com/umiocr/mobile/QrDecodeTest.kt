package com.umiocr.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.umiocr.mobile.util.QrCode
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * 二维码解码的真实场景回归测试。
 * 覆盖：小尺寸嵌入大图、反色、旋转、JPEG 压缩失真、缩放后的码。
 * 这些正是手机拍照 / 截图里常见的劣化情况。
 */
@RunWith(AndroidJUnit4::class)
class QrDecodeTest {

    private val TAG = "QRTEST"
    private val payload = "https://example.com/p?id=2024&n=测试码"
    private val failures = mutableListOf<String>()

    private fun check(name: String, bmp: Bitmap) {
        val r = QrCode.decodeAll(bmp)
        val ok = r.any { it == payload }
        Log.i(TAG, "${if (ok) "PASS" else "FAIL"}  $name  -> ${r.size} 条 ${if (r.isEmpty()) "" else r.first()}")
        if (!ok) failures.add(name)
    }

    @Test
    fun decodeRealWorldVariants() {
        val base = QrCode.encode(payload, 600)!!
        check("干净二维码 600px", base)

        // 1) 小码嵌在大图里（拍照时码只占画面一小块）
        val canvasBmp = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.WHITE)
        val small = Bitmap.createScaledBitmap(base, 300, 300, false)
        c.drawBitmap(small, 1050f, 750f, Paint(Paint.FILTER_BITMAP_FLAG))
        check("2400x1800 大图内嵌 300px 小码", canvasBmp)

        // 2) 更极端：码只占 1/12 宽度
        val canvas2 = Bitmap.createBitmap(3600, 2400, Bitmap.Config.ARGB_8888)
        val c2 = Canvas(canvas2)
        c2.drawColor(Color.WHITE)
        c2.drawBitmap(Bitmap.createScaledBitmap(base, 300, 300, false), 1600f, 1000f, Paint(Paint.FILTER_BITMAP_FLAG))
        check("3600x2400 大图内嵌 300px 小码", canvas2)

        // 3) 反色（深色模式截图里的二维码）
        val inv = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val px = IntArray(base.width * base.height)
        base.getPixels(px, 0, base.width, 0, 0, base.width, base.height)
        for (i in px.indices) {
            val v = px[i]
            px[i] = Color.rgb(255 - Color.red(v), 255 - Color.green(v), 255 - Color.blue(v))
        }
        inv.setPixels(px, 0, base.width, 0, 0, base.width, base.height)
        check("反色二维码", inv)

        // 4) 旋转 90°
        val m = Matrix().apply { postRotate(90f) }
        val rot = Bitmap.createBitmap(base, 0, 0, base.width, base.height, m, true)
        check("旋转90°", rot)

        // 5) JPEG 压缩失真（模拟拍照后的画质损失）
        val bos = ByteArrayOutputStream()
        base.compress(Bitmap.CompressFormat.JPEG, 45, bos)
        val jpg = BitmapFactory.decodeByteArray(bos.toByteArray(), 0, bos.size())
        check("JPEG q45 压缩", jpg)

        // 6) 缩小到 240px（远距离拍摄）
        check("缩到 240px", Bitmap.createScaledBitmap(base, 240, 240, true))

        assertTrue("以下场景解码失败: $failures", failures.isEmpty())
    }
}
