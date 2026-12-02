package com.umiocr.mobile.ocr

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 与平台无关的 OCR 核心流程：预处理 → 检测后处理 → 裁剪 → 识别解码。
 *
 * 调用方（Android / iOS）只负责两件事：把图片解成 RGB 字节、调用 ONNX Runtime 做前向。
 * 其余所有数值处理都在这里完成，保证两个平台对同一张图给出完全一致的文本。
 *
 * 参数与 Umi-OCR 内置 RapidOCR 插件保持一致。
 */
object OcrCore {

    const val DET_THRESH = 0.3f
    const val DET_BOX_THRESH = 0.5f
    const val DET_UNCLIP_RATIO = 1.6
    const val DET_MAX_SIDE = 1600.0
    const val REC_HEIGHT = 48
    const val REC_MAX_WIDTH = 1600
    const val CLS_WIDTH = 192
    const val CLS_THRESH = 0.9f

    private val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val DET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /** 检测网络的输入尺寸：长边不超过 1600，宽高向上取 32 的倍数 */
    fun detInputSize(w: Int, h: Int): IntArray {
        var scale = 1.0
        val mx = max(w, h).toDouble()
        if (mx > DET_MAX_SIDE) scale = DET_MAX_SIDE / mx
        val nh = (ceil(h * scale / 32.0).toInt() * 32).coerceIn(32, 2048)
        val nw = (ceil(w * scale / 32.0).toInt() * 32).coerceIn(32, 2048)
        return intArrayOf(nw, nh)
    }

    /** 检测输入张量 [1,3,nh,nw]，RGB 顺序，ImageNet 均值方差归一化 */
    fun detInput(rgb: ByteArray, w: Int, h: Int, nw: Int, nh: Int): FloatArray =
        Geometry.sampleToChw(
            rgb, w, h, null, nw, nh,
            scale = floatArrayOf(1f / 255f, 1f / 255f, 1f / 255f),
            sub = DET_MEAN, div = DET_STD
        )

    /**
     * 检测后处理：概率图 → 文本行四边形。
     *
     * @return 扁平的 8*N 数组，每 8 个数是一个框的 (x0,y0)-(x1,y1)-(x2,y2)-(x3,y3)，
     *         已按左上、右上、右下、左下排序，坐标换算回原图
     */
    fun detBoxes(prob: FloatArray, nw: Int, nh: Int, srcW: Int, srcH: Int): DoubleArray {
        val mask = BooleanArray(nw * nh)
        for (i in mask.indices) mask[i] = prob[i] > DET_THRESH

        val hulls = Geometry.borderPoints(mask, nw, nh)
        val scX = srcW.toDouble() / nw
        val scY = srcH.toDouble() / nh
        val quads = ArrayList<DoubleArray>(hulls.size)

        for (hull in hulls) {
            val r = Geometry.minAreaRect(hull) ?: continue
            if (min(r.w, r.h) < 3.0) continue

            val poly = Geometry.rotatedPoints(r)
            if (Geometry.polyMean(prob, nw, nh, poly) < DET_BOX_THRESH) continue

            // 按面积/周长扩边，把文字框略微外扩以完整包含笔画
            val peri = 2.0 * (r.w + r.h)
            val delta = if (peri > 0) (r.w * r.h * DET_UNCLIP_RATIO) / peri else 0.0
            val ex = Geometry.rotatedPoints(
                Geometry.Rect(r.cx, r.cy, r.w + 2 * delta, r.h + 2 * delta, r.ang)
            )

            val scaled = DoubleArray(8)
            for (i in 0 until 4) {
                scaled[i * 2] = (ex[i * 2] * scX).coerceIn(0.0, (srcW - 1).toDouble())
                scaled[i * 2 + 1] = (ex[i * 2 + 1] * scY).coerceIn(0.0, (srcH - 1).toDouble())
            }
            val ord = Geometry.orderPoints(scaled)

            val bw = max(
                Geometry.dist(ord[0], ord[1], ord[2], ord[3]),
                Geometry.dist(ord[6], ord[7], ord[4], ord[5])
            )
            val bh = max(
                Geometry.dist(ord[0], ord[1], ord[6], ord[7]),
                Geometry.dist(ord[2], ord[3], ord[4], ord[5])
            )
            if (bw >= 6 && bh >= 6) quads.add(ord)
        }

        quads.sortWith(compareBy({ it[1] }, { it[0] }))
        val out = DoubleArray(quads.size * 8)
        for (i in quads.indices) quads[i].copyInto(out, i * 8)
        return out
    }

    /** 框的像素尺寸，与 OpenCV 版 warpPerspective 的输出尺寸一致 */
    fun quadSize(quad: DoubleArray): IntArray {
        val tw = max(
            Geometry.dist(quad[0], quad[1], quad[2], quad[3]),
            Geometry.dist(quad[6], quad[7], quad[4], quad[5])
        )
        val th = max(
            Geometry.dist(quad[0], quad[1], quad[6], quad[7]),
            Geometry.dist(quad[2], quad[3], quad[4], quad[5])
        )
        return intArrayOf(
            tw.roundToInt().coerceAtLeast(4),
            th.roundToInt().coerceAtLeast(4)
        )
    }

    /** 方向分类输入 [1,3,48,192] */
    fun clsInput(rgb: ByteArray, w: Int, h: Int, quad: DoubleArray): FloatArray {
        val s = quadSize(quad)
        val crop = Geometry.cropQuad(rgb, w, h, quad, s[0], s[1], false)
        return Geometry.resizeChw(
            crop, s[0], s[1], CLS_WIDTH, REC_HEIGHT,
            scale = floatArrayOf(2f / 255f, 2f / 255f, 2f / 255f),
            sub = floatArrayOf(1f), div = floatArrayOf(1f)
        )
    }

    /** 识别输入尺寸：高固定 48，宽按文字行长宽比推算 */
    fun recWidth(quad: DoubleArray): Int {
        val s = quadSize(quad)
        val ratio = s[0].toFloat() / s[1].toFloat()
        return (REC_HEIGHT * ratio).roundToInt().coerceIn(8, REC_MAX_WIDTH)
    }

    /** 识别输入 [1,3,48,W]；rotate180 用于角度分类判定为倒置时 */
    fun recInput(rgb: ByteArray, w: Int, h: Int, quad: DoubleArray, dstW: Int, rotate180: Boolean): FloatArray {
        val s = quadSize(quad)
        val crop = Geometry.cropQuad(rgb, w, h, quad, s[0], s[1], rotate180)
        return Geometry.resizeChw(
            crop, s[0], s[1], dstW, REC_HEIGHT,
            scale = floatArrayOf(2f / 255f, 2f / 255f, 2f / 255f),
            sub = floatArrayOf(1f), div = floatArrayOf(1f)
        )
    }

    /** 角度分类结果是否倒置（logits 长度 2，第二类为 180°） */
    fun clsNeedsRotate(logits: FloatArray): Boolean =
        logits.size >= 2 && logits[1] > CLS_THRESH

    /**
     * CTC 贪心解码：逐帧取最大概率，跳过 blank(0) 与重复帧。
     *
     * @param logits 形状 [T, C] 的扁平数组
     * @param chars 索引 0 对应 blank，实际字符从 1 开始
     */
    fun ctcDecode(logits: FloatArray, T: Int, C: Int, chars: List<String>): Pair<String, Float> {
        val sb = StringBuilder()
        var prev = -1
        var sum = 0f
        var cnt = 0
        for (t in 0 until T) {
            val base = t * C
            var best = 0
            var bp = logits[base]
            for (c in 1 until C) {
                val v = logits[base + c]
                if (v > bp) { bp = v; best = c }
            }
            if (best != 0 && best != prev) {
                val idx = best - 1
                if (idx in chars.indices) sb.append(chars[idx])
                sum += bp
                cnt++
            }
            prev = best
        }
        return sb.toString() to (if (cnt > 0) sum / cnt else 0f)
    }
}
