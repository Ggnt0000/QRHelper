package com.umiocr.mobile.ref

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 旧版 Android 引擎（基于 OpenCV）的完整复刻，仅用于回归比对。
 *
 * 作用是提供一个"基准答案"：共享层（OcrCore）改造后，识别文本是否与改造前一致。
 * 生产代码已不再依赖 OpenCV，这个类只存在于测试源集。
 */
class LegacyEngine(private val ctx: Context) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var opts: OrtSession.SessionOptions? = null
    private var det: OrtSession? = null
    private var cls: OrtSession? = null
    private var rec: OrtSession? = null
    private var detIn = "x"
    private var clsIn = "x"
    private var recIn = "x"
    private var chars: List<String> = emptyList()

    fun load() {
        val so = OrtSession.SessionOptions()
        so.setIntraOpNumThreads(2)
        so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        opts = so
        det = create("models/det.onnx", so).also { detIn = it.inputNames.first() }
        cls = create("models/cls.onnx", so).also { clsIn = it.inputNames.first() }
        rec = create("models/rec_ch.onnx", so).also { recIn = it.inputNames.first() }
        chars = ctx.assets.open("models/dict_ch.txt").bufferedReader(Charsets.UTF_8)
            .readLines().filter { it.isNotEmpty() } + " "
    }

    private fun create(path: String, so: OrtSession.SessionOptions): OrtSession =
        env.createSession(ctx.assets.open(path).use { it.readBytes() }, so)

    fun recognize(bitmap: Bitmap): List<Pair<String, FloatArray>> {
        val src = Mat()
        Utils.bitmapToMat(bitmap, src)
        val rgb = Mat()
        Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
        src.release()

        val quads = detect(rgb)
        val out = ArrayList<Pair<String, FloatArray>>(quads.size)
        for (q in quads) {
            val crop = cropMat(rgb, q)
            if (crop.rows() < 4 || crop.cols() < 4) { crop.release(); continue }
            val fixed = clsRotate(crop)
            val text = recText(fixed)
            fixed.release()
            if (text.isNotBlank()) {
                out.add(text to FloatArray(8) { i ->
                    if (i % 2 == 0) q[i / 2].x.toFloat() else q[i / 2].y.toFloat()
                })
            }
        }
        rgb.release()
        return out
    }

    private fun detect(rgb: Mat): List<Array<Point>> {
        val h0 = rgb.rows()
        val w0 = rgb.cols()
        var scale = 1.0
        val mx = max(h0, w0).toDouble()
        if (mx > 1600.0) scale = 1600.0 / mx
        var nh = (ceil(h0 * scale / 32.0).toInt() * 32).coerceIn(32, 2048)
        var nw = (ceil(w0 * scale / 32.0).toInt() * 32).coerceIn(32, 2048)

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
            det!!.run(mapOf(detIn to t)).use { o -> (o[0] as OnnxTensor).floatBuffer.get(prob) }
        }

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
        val res = ArrayList<Array<Point>>()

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
            val bw = max(dist(ord[0], ord[1]), dist(ord[3], ord[2]))
            val bh = max(dist(ord[0], ord[3]), dist(ord[1], ord[2]))
            if (bw >= 6 && bh >= 6) res.add(ord)
            c.release()
        }
        probMat.release(); bin.release()
        res.sortWith(compareBy({ it[0].y }, { it[0].x }))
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

    private fun cropMat(src: Mat, q: Array<Point>): Mat {
        val w = max(dist(q[0], q[1]), dist(q[3], q[2])).roundToInt().coerceAtLeast(4)
        val h = max(dist(q[0], q[3]), dist(q[1], q[2])).roundToInt().coerceAtLeast(4)
        val srcPts = MatOfPoint2f(*q)
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0), Point(w - 1.0, 0.0),
            Point(w - 1.0, h - 1.0), Point(0.0, h - 1.0)
        )
        val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val out = Mat()
        Imgproc.warpPerspective(src, out, m, Size(w.toDouble(), h.toDouble()),
            Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        return out
    }

    private fun clsRotate(crop: Mat): Mat {
        val rs = Mat()
        Imgproc.resize(crop, rs, Size(192.0, 48.0))
        val buf = matToChw(rs, 1.0 / 127.5, 1.0)
        rs.release()
        var rotate = false
        try {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(buf), longArrayOf(1, 3, 48, 192)).use { t ->
                cls!!.run(mapOf(clsIn to t)).use { o ->
                    val arr = FloatArray(2)
                    (o[0] as OnnxTensor).floatBuffer.get(arr)
                    rotate = arr[1] > 0.9f
                }
            }
        } catch (_: Throwable) {}
        if (!rotate) return crop
        val o = Mat()
        Core.rotate(crop, o, Core.ROTATE_180)
        crop.release()
        return o
    }

    private fun recText(crop: Mat): String {
        val h = 48
        val ratio = crop.cols().toFloat() / crop.rows().toFloat()
        val w = (h * ratio).roundToInt().coerceIn(8, 1600)
        val rs = Mat()
        Imgproc.resize(crop, rs, Size(w.toDouble(), h.toDouble()))
        val buf = matToChw(rs, 1.0 / 127.5, 1.0)
        rs.release()

        OnnxTensor.createTensor(env, FloatBuffer.wrap(buf), longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            rec!!.run(mapOf(recIn to t)).use { o ->
                val tensor = o[0] as OnnxTensor
                val dims = (tensor.info as TensorInfo).shape
                val T = dims[1].toInt()
                val C = dims[2].toInt()
                val data = FloatArray(T * C)
                tensor.floatBuffer.get(data)
                val sb = StringBuilder()
                var prev = -1
                for (ti in 0 until T) {
                    var best = 0
                    var bp = data[ti * C]
                    for (c in 1 until C) {
                        val v = data[ti * C + c]
                        if (v > bp) { bp = v; best = c }
                    }
                    if (best != 0 && best != prev) {
                        val idx = best - 1
                        if (idx in chars.indices) sb.append(chars[idx])
                    }
                    prev = best
                }
                return sb.toString()
            }
        }
    }

    private fun matToChw(m: Mat, scale: Double, sub: Double): FloatArray {
        val f = Mat()
        m.convertTo(f, CvType.CV_32FC3, scale)
        Core.subtract(f, Scalar(sub, sub, sub), f)
        val plane = f.rows() * f.cols()
        val hwc = FloatArray(plane * 3)
        f.get(0, 0, hwc)
        f.release()
        val chw = FloatArray(plane * 3)
        for (i in 0 until plane) {
            chw[i] = hwc[i * 3]
            chw[plane + i] = hwc[i * 3 + 1]
            chw[2 * plane + i] = hwc[i * 3 + 2]
        }
        return chw
    }

    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    private fun orderPoints(p: Array<Point>): Array<Point> {
        val s = p.sortedBy { it.x }
        val l = s.take(2).sortedBy { it.y }
        val r = s.takeLast(2).sortedBy { it.y }
        return arrayOf(l[0], r[0], r[1], l[1])
    }
}
