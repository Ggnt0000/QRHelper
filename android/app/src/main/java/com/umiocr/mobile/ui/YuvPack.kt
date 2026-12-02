package com.umiocr.mobile.ui

import java.nio.ByteBuffer

/**
 * 把 ImageProxy 的亮度平面（Y plane）重排成"紧密排列"的灰度数组。
 *
 * CameraX 给的 Y 平面通常带有行填充（rowStride > width），部分设备还有像素间隔
 * （pixelStride），直接丢给 ZXing 会得到错位的图像、解不出码。这里按 stride 逐行重排。
 *
 * 单独拆成纯函数（不依赖 Android 类）以便在 JVM 上单测。
 */
internal fun packYPlane(
    buf: ByteBuffer,
    w: Int,
    h: Int,
    rowStride: Int,
    pixelStride: Int
): ByteArray? {
    if (w <= 0 || h <= 0 || rowStride <= 0 || pixelStride <= 0) return null
    if (rowStride < w * pixelStride) return null

    val data = ByteArray(w * h)
    return try {
        buf.rewind()
        if (pixelStride == 1 && rowStride == w) {
            buf.get(data, 0, minOf(w * h, buf.remaining()))
        } else {
            val row = ByteArray(rowStride)
            for (y in 0 until h) {
                val pos = y * rowStride
                if (pos >= buf.limit()) break
                buf.position(pos)
                val n = minOf(rowStride, buf.remaining())
                buf.get(row, 0, n)
                for (x in 0 until w) {
                    data[y * w + x] = row[x * pixelStride]
                }
            }
        }
        data
    } catch (e: Throwable) {
        null
    }
}
