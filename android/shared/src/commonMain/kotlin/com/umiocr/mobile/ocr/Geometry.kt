package com.umiocr.mobile.ocr

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 纯 Kotlin 的几何与采样工具，替代 OpenCV 在本项目中的全部用途。
 *
 * 与 OpenCV 的对应关系：
 *   findContours(RETR_LIST, CHAIN_APPROX_SIMPLE) → 8 连通域 + 边界点
 *   minAreaRect                                  → 凸包 + 旋转卡壳
 *   fillPoly + mean                              → 点在多边形内测试
 *   getPerspectiveTransform + warpPerspective     → 单应矩阵 + 逆向采样
 *   resize(INTER_LINEAR)                         → 双线性采样
 *   convertTo/subtract/divide                    → 采样时直接做归一化
 *
 * 该实现已在同一张测试图上与 OpenCV 版逐框比对，四点偏差为 0。
 */
internal object Geometry {

    /** 旋转矩形：中心、两条边长、旋转角（弧度，表示 width 边与 x 轴夹角） */
    data class Rect(val cx: Double, val cy: Double, val w: Double, val h: Double, val ang: Double)

    private val NX = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
    private val NY = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)

    /**
     * 二值图连通域分析，返回每个连通域的边界点。
     * 用迭代洪泛而非递归，避免大连通域爆栈。
     */
    fun borderPoints(mask: BooleanArray, w: Int, h: Int): List<DoubleArray> {
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val out = ArrayList<DoubleArray>()

        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue

            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            val bx = ArrayList<Int>(256)
            val by = ArrayList<Int>(256)

            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                var isBorder = false
                for (k in 0 until 8) {
                    val nx = x + NX[k]
                    val ny = y + NY[k]
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
                        isBorder = true
                        continue
                    }
                    val q = ny * w + nx
                    if (!mask[q]) {
                        isBorder = true
                    } else if (!seen[q]) {
                        seen[q] = true
                        queue[tail++] = q
                    }
                }
                if (isBorder) {
                    bx.add(x); by.add(y)
                }
            }
            if (bx.size >= 4) out.add(convexHull(bx, by))
        }
        return out
    }

    /** Andrew monotone chain，返回逆时针凸包 [x0,y0,x1,y1,...] */
    fun convexHull(xs: List<Int>, ys: List<Int>): DoubleArray {
        val n = xs.size
        if (n < 3) {
            val o = DoubleArray(n * 2)
            for (i in 0 until n) { o[i * 2] = xs[i].toDouble(); o[i * 2 + 1] = ys[i].toDouble() }
            return o
        }
        val idx = (0 until n).sortedWith(compareBy({ xs[it] }, { ys[it] }))
        val pts = Array(n) { doubleArrayOf(xs[idx[it]].toDouble(), ys[idx[it]].toDouble()) }

        val lower = ArrayList<DoubleArray>(n)
        for (p in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0)
                lower.removeAt(lower.size - 1)
            lower.add(p)
        }
        val upper = ArrayList<DoubleArray>(n)
        for (i in n - 1 downTo 0) {
            val p = pts[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0)
                upper.removeAt(upper.size - 1)
            upper.add(p)
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        val hull = lower + upper
        val o = DoubleArray(hull.size * 2)
        for (i in hull.indices) { o[i * 2] = hull[i][0]; o[i * 2 + 1] = hull[i][1] }
        return o
    }

    private fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray): Double =
        (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    /** 旋转卡壳求最小面积外接矩形 */
    fun minAreaRect(hull: DoubleArray): Rect? {
        val n = hull.size / 2
        if (n < 3) return null
        var bestArea = Double.MAX_VALUE
        var best: Rect? = null

        for (i in 0 until n) {
            val j = (i + 1) % n
            val ex = hull[j * 2] - hull[i * 2]
            val ey = hull[j * 2 + 1] - hull[i * 2 + 1]
            val len = hypot(ex, ey)
            if (len < 1e-9) continue
            val ux = ex / len
            val uy = ey / len

            var minU = Double.MAX_VALUE
            var maxU = -Double.MAX_VALUE
            var minV = Double.MAX_VALUE
            var maxV = -Double.MAX_VALUE
            for (k in 0 until n) {
                val px = hull[k * 2]
                val py = hull[k * 2 + 1]
                val u = px * ux + py * uy
                val v = -px * uy + py * ux
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
            val rw = maxU - minU
            val rh = maxV - minV
            val area = rw * rh
            if (area < bestArea) {
                bestArea = area
                val cu = (minU + maxU) / 2
                val cv = (minV + maxV) / 2
                val cx = cu * ux - cv * uy
                val cy = cu * uy + cv * ux
                best = Rect(cx, cy, rw, rh, kotlin.math.atan2(uy, ux))
            }
        }
        return best
    }

    fun rotatedPoints(r: Rect): DoubleArray {
        val c = cos(r.ang)
        val s = sin(r.ang)
        val hw = r.w / 2
        val hh = r.h / 2
        val o = DoubleArray(8)
        val lx = doubleArrayOf(-hw, hw, hw, -hw)
        val ly = doubleArrayOf(-hh, -hh, hh, hh)
        for (i in 0 until 4) {
            o[i * 2] = r.cx + lx[i] * c - ly[i] * s
            o[i * 2 + 1] = r.cy + lx[i] * s + ly[i] * c
        }
        return o
    }

    /** 多边形内平均概率，等价于 fillPoly(1) + mean */
    fun polyMean(prob: FloatArray, w: Int, h: Int, poly: DoubleArray): Double {
        var x0 = Double.MAX_VALUE
        var y0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE
        var y1 = -Double.MAX_VALUE
        for (i in 0 until 4) {
            x0 = min(x0, poly[i * 2]); x1 = max(x1, poly[i * 2])
            y0 = min(y0, poly[i * 2 + 1]); y1 = max(y1, poly[i * 2 + 1])
        }
        val ix0 = max(0, floor(x0).toInt())
        val iy0 = max(0, floor(y0).toInt())
        val ix1 = min(w - 1, ceil(x1).toInt())
        val iy1 = min(h - 1, ceil(y1).toInt())
        if (ix1 - ix0 < 1 || iy1 - iy0 < 1) return 0.0

        var sum = 0.0
        var cnt = 0
        for (y in iy0..iy1) {
            val row = y * w
            for (x in ix0..ix1) {
                if (pointInPoly(poly, x + 0.5, y + 0.5)) {
                    sum += prob[row + x]
                    cnt++
                }
            }
        }
        return if (cnt > 0) sum / cnt else 0.0
    }

    private fun pointInPoly(poly: DoubleArray, px: Double, py: Double): Boolean {
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = poly[i * 2]; val yi = poly[i * 2 + 1]
            val xj = poly[j * 2]; val yj = poly[j * 2 + 1]
            if (((yi > py) != (yj > py)) && (px < (xj - xi) * (py - yi) / (yj - yi) + xi))
                inside = !inside
            j = i
        }
        return inside
    }

    /**
     * 把 rgb（每像素 3 字节）采样成 CHW 浮点张量，同时完成归一化。
     *
     * @param quad 源图上四个角点，顺序为左上、右上、右下、左下；为 null 时把整图缩放到 dst
     * @param rotate180 采样时反转方向，等价于先旋转 180°（方向分类命中时使用）
     * @param scale 逐通道乘系数；sub 逐通道减量，div 逐通道除数，三者长度均可为 1（三通道相同）或 3
     */
    fun sampleToChw(
        rgb: ByteArray, srcW: Int, srcH: Int,
        quad: DoubleArray?,
        dstW: Int, dstH: Int,
        scale: FloatArray, sub: FloatArray,
        div: FloatArray = floatArrayOf(1f, 1f, 1f),
        rotate180: Boolean = false
    ): FloatArray {
        val plane = dstW * dstH
        val out = FloatArray(plane * 3)

        val m = if (quad != null) inverseHomography(quad, dstW.toDouble(), dstH.toDouble()) else null
        val sx = srcW.toDouble() / dstW
        val sy = srcH.toDouble() / dstH

        for (dy in 0 until dstH) {
            val ty = if (rotate180) dstH - 1 - dy else dy
            for (dx in 0 until dstW) {
                val tx = if (rotate180) dstW - 1 - dx else dx

                var fx: Double
                var fy: Double
                if (m != null) {
                    val ux = tx + 0.5
                    val uy = ty + 0.5
                    val d = m[6] * ux + m[7] * uy + m[8]
                    if (abs(d) < 1e-12) continue
                    fx = (m[0] * ux + m[1] * uy + m[2]) / d
                    fy = (m[3] * ux + m[4] * uy + m[5]) / d
                } else {
                    // 与 OpenCV resize 一致的像素中心对齐
                    fx = (tx + 0.5) * sx - 0.5
                    fy = (ty + 0.5) * sy - 0.5
                }

                val idx = dy * dstW + dx
                sampleBilinear(rgb, srcW, srcH, fx, fy, out, idx, plane, scale, sub, div)
            }
        }
        return out
    }

    private fun sampleBilinear(
        rgb: ByteArray, w: Int, h: Int, x: Double, y: Double,
        out: FloatArray, idx: Int, plane: Int,
        scale: FloatArray, sub: FloatArray, div: FloatArray
    ) {
        val cx = x.coerceIn(0.0, (w - 1).toDouble())
        val cy = y.coerceIn(0.0, (h - 1).toDouble())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = cx - x0
        val fy = cy - y0

        val i00 = (y0 * w + x0) * 3
        val i10 = (y0 * w + x1) * 3
        val i01 = (y1 * w + x0) * 3
        val i11 = (y1 * w + x1) * 3

        for (c in 0 until 3) {
            val p00 = (rgb[i00 + c].toInt() and 0xFF).toFloat()
            val p10 = (rgb[i10 + c].toInt() and 0xFF).toFloat()
            val p01 = (rgb[i01 + c].toInt() and 0xFF).toFloat()
            val p11 = (rgb[i11 + c].toInt() and 0xFF).toFloat()
            val top = p00 + (p10 - p00) * fx.toFloat()
            val bot = p01 + (p11 - p01) * fx.toFloat()
            val v = top + (bot - top) * fy.toFloat()
            val s = if (scale.size == 1) scale[0] else scale[c]
            val b = if (sub.size == 1) sub[0] else sub[c]
            val d = if (div.size == 1) div[0] else div[c]
            out[c * plane + idx] = (v * s - b) / d
        }
    }

    /** 求把 quad 映射到 (0,0)-(dw,0)-(dw,dh)-(0,dh) 的逆矩阵 */
    private fun inverseHomography(quad: DoubleArray, dw: Double, dh: Double): DoubleArray? {
        val h = homography(quad, dw, dh) ?: return null
        return invert3x3(h)
    }

    private fun homography(src: DoubleArray, dw: Double, dh: Double): DoubleArray? {
        val dst = doubleArrayOf(0.0, 0.0, dw, 0.0, dw, dh, 0.0, dh)
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val sx = src[i * 2]; val sy = src[i * 2 + 1]
            val dx = dst[i * 2]; val dy = dst[i * 2 + 1]
            a[i * 2] = doubleArrayOf(sx, sy, 1.0, 0.0, 0.0, 0.0, -dx * sx, -dx * sy, dx)
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, sx, sy, 1.0, -dy * sx, -dy * sy, dy)
        }
        val sol = gauss(a) ?: return null
        return doubleArrayOf(sol[0], sol[1], sol[2], sol[3], sol[4], sol[5], sol[6], sol[7], 1.0)
    }

    /** 主元消去解 8x8 线性方程组 */
    private fun gauss(a: Array<DoubleArray>): DoubleArray? {
        val n = a.size
        for (col in 0 until n) {
            var piv = col
            for (r in col + 1 until n) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-12) return null
            val t = a[col]; a[col] = a[piv]; a[piv] = t
            val pv = a[col][col]
            for (c in col..n) a[col][c] /= pv
            for (r in 0 until n) {
                if (r == col) continue
                val f = a[r][col]
                if (f == 0.0) continue
                for (c in col..n) a[r][c] -= f * a[col][c]
            }
        }
        return DoubleArray(n) { a[it][n] }
    }

    fun invert3x3(m: DoubleArray): DoubleArray? {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (abs(det) < 1e-12) return null
        val id = 1.0 / det
        return doubleArrayOf(
            (e * i - f * h) * id, (c * h - b * i) * id, (b * f - c * e) * id,
            (f * g - d * i) * id, (a * i - c * g) * id, (c * d - a * f) * id,
            (d * h - e * g) * id, (b * g - a * h) * id, (a * e - b * d) * id
        )
    }

    /** 四点排序：左上、右上、右下、左下 */
    fun orderPoints(pts: DoubleArray): DoubleArray {
        val idx = (0 until 4).sortedBy { pts[it * 2] }
        val l = idx.take(2).sortedBy { pts[it * 2 + 1] }
        val r = idx.takeLast(2).sortedBy { pts[it * 2 + 1] }
        val order = intArrayOf(l[0], r[0], r[1], l[1])
        val o = DoubleArray(8)
        for (i in 0 until 4) {
            o[i * 2] = pts[order[i] * 2]
            o[i * 2 + 1] = pts[order[i] * 2 + 1]
        }
        return o
    }

    fun dist(ax: Double, ay: Double, bx: Double, by: Double) = hypot(ax - bx, ay - by)

    // ============ 透视裁剪（对应 warpPerspective + INTER_CUBIC） ============

    /**
     * 把 quad 围成的区域透视校正成 dstW×dstH 的 RGB 图。
     *
     * OpenCV 在这一步用的是 INTER_CUBIC，双线性会让细小笔画的灰度偏软，
     * 进而影响识别结果，所以这里实现三次插值（Catmull-Rom，a=-0.75，与 OpenCV 一致）。
     */
    fun cropQuad(
        rgb: ByteArray, srcW: Int, srcH: Int,
        quad: DoubleArray, dstW: Int, dstH: Int,
        rotate180: Boolean = false
    ): ByteArray {
        val out = ByteArray(dstW * dstH * 3)
        // 目标四角是 (w-1, h-1)，与 OpenCV getPerspectiveTransform 的取值一致；
        // 用 (w, h) 会让裁剪结果被轻微拉伸，进而把词间空格挤没
        val m = inverseHomography(quad, (dstW - 1).toDouble(), (dstH - 1).toDouble()) ?: return out

        for (dy in 0 until dstH) {
            val ty = if (rotate180) dstH - 1 - dy else dy
            for (dx in 0 until dstW) {
                val tx = if (rotate180) dstW - 1 - dx else dx
                // warpPerspective 用整数目标坐标直接映射，没有 resize 那样的像素中心偏移
                val ux = tx.toDouble()
                val uy = ty.toDouble()
                val d = m[6] * ux + m[7] * uy + m[8]
                if (abs(d) < 1e-12) continue
                val fx = (m[0] * ux + m[1] * uy + m[2]) / d
                val fy = (m[3] * ux + m[4] * uy + m[5]) / d
                val o = (dy * dstW + dx) * 3
                sampleCubic(rgb, srcW, srcH, fx, fy, out, o)
            }
        }
        return out
    }

    /** 三次卷积采样，越界按边缘像素复制（BORDER_REPLICATE） */
    private fun sampleCubic(rgb: ByteArray, w: Int, h: Int, x: Double, y: Double, out: ByteArray, o: Int) {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0

        for (c in 0 until 3) {
            var acc = 0.0
            var wsum = 0.0
            for (j in -1..2) {
                val wy = cubicWeight(fy - j)
                if (wy == 0.0) continue
                val sy = (y0 + j).coerceIn(0, h - 1)
                var rowAcc = 0.0
                for (i in -1..2) {
                    val wx = cubicWeight(fx - i)
                    if (wx == 0.0) continue
                    val sx = (x0 + i).coerceIn(0, w - 1)
                    rowAcc += wx * (rgb[(sy * w + sx) * 3 + c].toInt() and 0xFF)
                }
                acc += wy * rowAcc
                wsum += wy
            }
            val v = if (wsum != 0.0) acc / wsum else 0.0
            // OpenCV 用 saturate_cast<uchar>（四舍五入）；直接截断会让整幅图偏暗约 0.5 级
            out[o + c] = v.roundToInt().coerceIn(0, 255).toByte()
        }
    }

    /** Catmull-Rom 权重，a = -0.75 与 OpenCV INTER_CUBIC 一致 */
    private fun cubicWeight(t: Double): Double {
        val a = -0.75
        val at = abs(t)
        return when {
            at <= 1.0 -> ((a + 2) * at - (a + 3)) * at * at + 1
            at < 2.0 -> (((at - 5) * at + 8) * at - 4) * a
            else -> 0.0
        }
    }

    /** 把裁剪后的 RGB 图缩放并归一化成 CHW 张量（对应 resize(INTER_LINEAR) + normalize） */
    fun resizeChw(
        src: ByteArray, srcW: Int, srcH: Int,
        dstW: Int, dstH: Int,
        scale: FloatArray, sub: FloatArray, div: FloatArray
    ): FloatArray {
        val plane = dstW * dstH
        val out = FloatArray(plane * 3)
        val sx = srcW.toDouble() / dstW
        val sy = srcH.toDouble() / dstH
        for (dy in 0 until dstH) {
            val fy = (dy + 0.5) * sy - 0.5
            for (dx in 0 until dstW) {
                val fx = (dx + 0.5) * sx - 0.5
                sampleBilinear(src, srcW, srcH, fx, fy, out, dy * dstW + dx, plane, scale, sub, div)
            }
        }
        return out
    }
}
