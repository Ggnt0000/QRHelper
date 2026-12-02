package com.umiocr.mobile

/**
 * 仅测试用的 OpenCV 初始化。
 *
 * 生产代码已不再依赖 OpenCV（几何运算全部移到 shared 模块的 OcrCore），
 * 但回归测试需要旧实现作为基准答案，因此把 OpenCV 限制在 androidTest 里。
 */
object OpenCvInit {
    @Volatile
    private var done = false

    @Synchronized
    fun ensure() {
        if (done) return
        val ok = try {
            val cls = Class.forName("org.opencv.android.OpenCVLoader")
            val m = cls.getMethod("initLocal")
            (m.invoke(null) as? Boolean) ?: false
        } catch (e: Throwable) {
            false
        }
        if (!ok) {
            try { System.loadLibrary("opencv_java4") } catch (_: Throwable) { }
        }
        done = true
    }
}
