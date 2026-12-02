package com.umiocr.mobile

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umiocr.mobile.ref.PureDetect
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.RotatedRect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 对比检测后处理的两套实现：
 *   1) OpenCV（线上 Android 使用）
 *   2) PureDetect（零依赖，用于 iOS 移植的参考实现）
 *
 * 两者输出的四点坐标应基本重合。若差异超过阈值，说明 PureDetect 的某个环节
 * （连通域 / 凸包 / 最小外接矩形 / 面积打分 / 扩边）与原实现不等价，
 * 在翻译成 Swift 之前必须先修正。
 */
@RunWith(AndroidJUnit4::class)
class DetectParityTest {

    private val TAG = "DETPARITY"

    @Test
    fun comparePostprocess() {
        OpenCvInit.ensure()
        val inst = InstrumentationRegistry.getInstrumentation()

        val bmp = inst.context.assets.open("test_ocr.png").use { BitmapFactory.decodeStream(it) }
        checkNotNull(bmp)

        val src = Mat()
        Utils.bitmapToMat(bmp, src)
        val rgb = Mat()
        Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
        src.release()

        val h0 = rgb.rows()
        val w0 = rgb.cols()

        // ---- 尺寸与 Android 引擎保持一致：长边不超过 1600，宽高向上取 32 的倍数 ----
        var scale = 1.0
        val mx = max(h0, w0).toDouble()
        if (mx > 1600.0) scale = 1600.0 / mx
        val nh = (ceil(h0 * scale / 32.0).toInt() * 32).coerceIn(32, 2048)
        val nw = (ceil(w0 * scale / 32.0).toInt() * 32).coerceIn(32, 2048)

        Log.i(TAG, "image=${w0}x${h0} det_input=${nw}x${nh}")

        val prob = runDet(rgb, nw, nh)
        rgb.release()

        val cvQuads = postprocessOpenCv(prob, nw, nh, w0, h0)
        val pureQuads = postprocessPure(prob, nw, nh, w0, h0)

        Log.i(TAG, "opencv=${cvQuads.size} pure=${pureQuads.size}")

        // 逐框匹配最邻近，统计四点最大偏差
        var matched = 0
        var worst = 0.0
        var sumMax = 0.0
        for (a in cvQuads) {
            var bestD = Double.MAX_VALUE
            for (b in pureQuads) {
                var d = 0.0
                for (i in 0 until 4) {
                    d = max(d, hypot(a[i * 2] - b[i * 2], a[i * 2 + 1] - b[i * 2 + 1]))
                }
                if (d < bestD) bestD = d
            }
            if (bestD < 6.0) matched++
            if (bestD > worst) worst = bestD
            sumMax += bestD
        }
        val avg = if (cvQuads.isNotEmpty()) sumMax / cvQuads.size else 0.0
        Log.i(TAG, "matched(<6px)=$matched/${cvQuads.size} avgMaxDev=%.2f worst=%.2f".format(avg, worst))

        if (worst > 6.0) {
            for ((i, a) in cvQuads.withIndex()) {
                Log.i(TAG, "CV[%d] %s".format(i, a.joinToString(",") { "%.1f".format(it) }))
            }
            for ((i, b) in pureQuads.withIndex()) {
                Log.i(TAG, "PU[%d] %s".format(i, b.joinToString(",") { "%.1f".format(it) }))
            }
        }

        check(pureQuads.size >= cvQuads.size - 2) {
            "PureDetect 少检出 ${cvQuads.size - pureQuads.size} 个框"
        }
        check(worst < 6.0) { "四边最大偏差超过 6px: $worst" }
    }

    // ---------------- 推理 ----------------

    private fun runDet(rgb: Mat, nw: Int, nh: Int): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        val so = OrtSession.SessionOptions()
        so.setIntraOpNumThreads(2)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = ctx.assets.open("models/det.onnx").use { it.readBytes() }
        val session = env.createSession(bytes, so)
        val inputName = session.inputNames.first()

        val rs = Mat()
        Imgproc.resize(rgb, rs, Size(nw.toDouble(), nh.toDouble()))
        val f = Mat()
        rs.convertTo(f, CvType.CV_32FC3, 1.0 / 255.0)
        rs.release()
        Core.subtract(f, Scalar(0.485, 0.456, 0.406), f)
        Core.divide(f, Scalar(0.229, 0.224, 0.225), f)

        val plane = nh * nw
        val hwc = FloatArray(plane * 3)
        f.get(0, 0, hwc)
        f.release()

        val chw = FloatArray(plane * 3)
        for (i in 0 until plane) {
            chw[i] = hwc[i * 3]
            chw[plane + i] = hwc[i * 3 + 1]
            chw[2 * plane + i] = hwc[i * 3 + 2]
        }

        val prob = FloatArray(plane)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), longArrayOf(1, 3, nh.toLong(), nw.toLong())).use { t ->
            session.run(mapOf(inputName to t)).use { out ->
                (out[0] as OnnxTensor).floatBuffer.get(prob)
            }
        }
        session.close()
        so.close()
        return prob
    }

    // ---------------- OpenCV 后处理（与 OcrEngine.detect 一致） ----------------

    private fun postprocessOpenCv(prob: FloatArray, nw: Int, nh: Int, w0: Int, h0: Int): List<DoubleArray> {
        val probMat = Mat(nh, nw, CvType.CV_32FC1)
        probMat.put(0, 0, prob)
        val bin = Mat(nh, nw, CvType.CV_8UC1)
        Core.compare(probMat, Scalar(0.3), bin, Core.CMP_GT)

        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(bin, contours, hier, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()

        val scX = w0.toDouble() / nw
        val scY = h0.toDouble() / nh
        val res = ArrayList<DoubleArray>()

        for (c in contours) {
            if (c.rows() < 4) { c.release(); continue }
            val rr = Imgproc.minAreaRect(MatOfPoint2f(*c.toArray()))
            if (min(rr.size.width, rr.size.height) < 3.0) { c.release(); continue }

            val poly = Array(4) { Point() }
            rr.points(poly)
            if (boxScore(probMat, poly) < 0.5) { c.release(); continue }

            val peri = 2.0 * (rr.size.width + rr.size.height)
            val delta = if (peri > 0) (rr.size.width * rr.size.height * 1.6) / peri else 0.0
            val ex = RotatedRect(rr.center, Size(rr.size.width + 2 * delta, rr.size.height + 2 * delta), rr.angle)
            val exPts = Array(4) { Point() }
            ex.points(exPts)

            val quad = Array(4) {
                Point(
                    (exPts[it].x * scX).coerceIn(0.0, (w0 - 1).toDouble()),
                    (exPts[it].y * scY).coerceIn(0.0, (h0 - 1).toDouble())
                )
            }
            val ord = orderPoints(quad)
            res.add(DoubleArray(8) { i ->
                if (i % 2 == 0) ord[i / 2].x else ord[i / 2].y
            })
            c.release()
        }
        probMat.release(); bin.release()
        res.sortWith(compareBy({ it[1] }, { it[0] }))
        return res
    }

    private fun boxScore(prob: Mat, pts: Array<Point>): Double {
        val x0 = max(0, floor(pts.minOf { it.x }).toInt())
        val y0 = max(0, floor(pts.minOf { it.y }).toInt())
        val x1 = min(prob.cols() - 1, ceil(pts.maxOf { it.x }).toInt())
        val y1 = min(prob.rows() - 1, ceil(pts.maxOf { it.y }).toInt())
        if (x1 - x0 < 1 || y1 - y0 < 1) return 0.0
        val sub = prob.submat(y0, y1, x0, x1)
        val mask = Mat.zeros(y1 - y0, x1 - x0, CvType.CV_8UC1)
        val shifted = Array(4) { Point(pts[it].x - x0, pts[it].y - y0) }
        Imgproc.fillPoly(mask, listOf(MatOfPoint(*shifted)), Scalar(1.0))
        val m = Core.mean(sub, mask)
        sub.release(); mask.release()
        return m.`val`[0]
    }

    private fun orderPoints(p: Array<Point>): Array<Point> {
        val s = p.sortedBy { it.x }
        val l = s.take(2).sortedBy { it.y }
        val r = s.takeLast(2).sortedBy { it.y }
        return arrayOf(l[0], r[0], r[1], l[1])
    }

    // ---------------- 纯算法后处理 ----------------

    private fun postprocessPure(prob: FloatArray, nw: Int, nh: Int, w0: Int, h0: Int): List<DoubleArray> {
        val quads = PureDetect.boxes(prob, nw, nh, 0.3f, 0.5f, 1.6)
        val scX = w0.toDouble() / nw
        val scY = h0.toDouble() / nh
        val res = ArrayList<DoubleArray>()
        for (q in quads) {
            val pts = Array(4) {
                Point(
                    (q[it * 2] * scX).coerceIn(0.0, (w0 - 1).toDouble()),
                    (q[it * 2 + 1] * scY).coerceIn(0.0, (h0 - 1).toDouble())
                )
            }
            val ord = orderPoints(pts)
            res.add(DoubleArray(8) { i -> if (i % 2 == 0) ord[i / 2].x else ord[i / 2].y })
        }
        res.sortWith(compareBy({ it[1] }, { it[0] }))
        return res
    }
}
