package com.umiocr.mobile

import com.umiocr.mobile.ui.packYPlane
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

/**
 * 相机预览帧的亮度平面重排测试。
 * CameraX 给的 Y 平面常带行填充（rowStride > width），直接交给 ZXing 会导致图像错位、解不出码。
 */
class YuvPackTest {

    /** 无填充：rowStride == width，直接整块拷贝 */
    @Test
    fun tightLayout_isCopiedAsIs() {
        val w = 4
        val h = 2
        val buf = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val out = packYPlane(buf, w, h, rowStride = 4, pixelStride = 1)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), out)
    }

    /** 行填充：每行 8 字节，只有前 4 字节是像素，后 4 字节是填充 */
    @Test
    fun rowPadding_isStripped() {
        val w = 4
        val h = 2
        val buf = ByteBuffer.wrap(
            byteArrayOf(
                11, 12, 13, 14, 0, 0, 0, 0,
                21, 22, 23, 24, 0, 0, 0, 0
            )
        )
        val out = packYPlane(buf, w, h, rowStride = 8, pixelStride = 1)
        assertArrayEquals(byteArrayOf(11, 12, 13, 14, 21, 22, 23, 24), out)
    }

    /** 像素跨度：Y 平面按 pixelStride=2 存储，只取偶数字节 */
    @Test
    fun pixelStride_isHonoured() {
        val w = 4
        val h = 1
        val buf = ByteBuffer.wrap(byteArrayOf(10, 99, 20, 99, 30, 99, 40, 99))
        val out = packYPlane(buf, w, h, rowStride = 8, pixelStride = 2)
        assertArrayEquals(byteArrayOf(10, 20, 30, 40), out)
    }

    /** 非法参数应安全返回 null，不能崩 */
    @Test
    fun invalidGeometry_returnsNull() {
        assertNull(packYPlane(ByteBuffer.wrap(ByteArray(8)), 4, 2, rowStride = 2, pixelStride = 1))
        assertNull(packYPlane(ByteBuffer.wrap(ByteArray(8)), 0, 2, rowStride = 8, pixelStride = 1))
        assertNull(packYPlane(ByteBuffer.wrap(ByteArray(8)), 4, 0, rowStride = 8, pixelStride = 1))
    }
}
