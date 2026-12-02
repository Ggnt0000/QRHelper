package com.umiocr.mobile.ref

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 检测后处理的"零依赖"实现，用于替代 OpenCV 的以下调用链：
 *
 *   threshold → findContours → minAreaRect → fillPoly/mean → RotatedRect 扩边
 *
 * 存在意义：iOS 侧若引入 OpenCV 会让包体积增加约 40 MB，且官方没有 SPM 支持、
 * 集成与维护都麻烦。因此计划用纯 Swift 重写这段后处理。
 * 但这段代码在 Windows 上无法运行验证，所以先在 Kotlin 里写一份等价实现，
 * 在模拟器上与 OpenCV 版逐框比对；确认一致后，Swift 只是逐行翻译，风险可控。
 *
 * 与 OpenCV 的对应关系：
 *   findContours(RETR_LIST, CHAIN_APPROX_SIMPLE)  → 8 连通域 + 边界点
 *   minAreaRect                                    → 凸包 + 旋转卡壳
 *   fillPoly + mean                                → 点在多边形内测试
 */
object PureDetect {

    /** 一个旋转矩形：中心、两条边长、旋转角（弧度） */
    data class Rect(val cx: Double, val cy: Double, val w: Double, val h: Double, val ang: Double)

    /**
     * @param prob 检测模型输出的概率图，行优先，长度 w*h
     * @return 每个元素的 4 个顶点，按 [x0,y0,x1,y1,x2,y2,x3,y3] 排列
     */
    fun boxes(
        prob: FloatArray,
        w: Int,
        h: Int,
        thresh: Float,
        boxThresh: Float,
        unclipRatio: Double
    ): List<DoubleArray> {
        val mask = BooleanArray(w * h)
        for (i in mask.indices) mask[i] = prob[i] > thresh

        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val borderX = IntArray(0) // 占位，实际用 ArrayList
        val result = ArrayList<DoubleArray>()

        for (start in 0 until w * h) {
            if (!mask[start] || seen[start]) continue

            // 8 连通域，迭代式洪泛（避免递归深度问题）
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

            if (bx.size < 4) continue

            val hull = convexHull(bx, by)
            if (hull.size < 4) continue

            val rect = minAreaRect(hull) ?: continue
            if (min(rect.w, rect.h) < 3.0) continue

            val poly = rotatedPoints(rect)
            if (boxScore(prob, w, h, poly) < boxThresh) continue

            val peri = 2.0 * (rect.w + rect.h)
            val delta = if (peri > 0) (rect.w * rect.h * unclipRatio) / peri else 0.0
            val ex = rotatedPoints(Rect(rect.cx, rect.cy, rect.w + 2 * delta, rect.h + 2 * delta, rect.ang))
            result.add(ex)
        }
        return result
    }

    private val NX = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
    private val NY = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)

    /** Andrew monotone chain 凸包，返回按逆时针排列的点 [x0,y0,x1,y1,...] */
    fun convexHull(xs: ArrayList<Int>, ys: ArrayList<Int>): DoubleArray {
        val n = xs.size
        val idx = (0 until n).sortedWith(compareBy({ xs[it] }, { ys[it] }))
        if (n < 3) {
            val out = DoubleArray(n * 2)
            for (i in idx.indices) {
                out[i * 2] = xs[idx[i]].toDouble()
                out[i * 2 + 1] = ys[idx[i]].toDouble()
            }
            return out
        }
        val pts = Array(n) { doubleArrayOf(xs[idx[it]].toDouble(), ys[idx[it]].toDouble()) }

        val lower = ArrayList<DoubleArray>(n)
        for (p in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0) {
                lower.removeAt(lower.size - 1)
            }
            lower.add(p)
        }
        val upper = ArrayList<DoubleArray>(n)
        for (i in n - 1 downTo 0) {
            val p = pts[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0) {
                upper.removeAt(upper.size - 1)
            }
            upper.add(p)
        }
        lower.removeAt(lower.size - 1)
        upper.removeAt(upper.size - 1)
        val hull = lower + upper
        val out = DoubleArray(hull.size * 2)
        for (i in hull.indices) {
            out[i * 2] = hull[i][0]
            out[i * 2 + 1] = hull[i][1]
        }
        return out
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
            val len = kotlin.math.hypot(ex, ey)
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
            val w = maxU - minU
            val h = maxV - minV
            val area = w * h
            if (area < bestArea) {
                bestArea = area
                val cu = (minU + maxU) / 2
                val cv = (minV + maxV) / 2
                // 由 (u,v) 反算中心点：(cu,cv) 在 (ux,uy) 与 (-uy,ux) 基下
                val cx = cu * ux - cv * uy
                val cy = cu * uy + cv * ux
                best = Rect(cx, cy, w, h, atan2(uy, ux))
            }
        }
        return best
    }

    /** 按 Rect 生成 4 个顶点：[x0,y0,x1,y1,...] */
    fun rotatedPoints(r: Rect): DoubleArray {
        val c = cos(r.ang)
        val s = sin(r.ang)
        val hw = r.w / 2
        val hh = r.h / 2
        val local = doubleArrayOf(-hw, -hh, hw, -hh, hw, hh, -hw, hh)
        val out = DoubleArray(8)
        for (i in 0 until 4) {
            val lx = local[i * 2]
            val ly = local[i * 2 + 1]
            out[i * 2] = r.cx + lx * c - ly * s
            out[i * 2 + 1] = r.cy + lx * s + ly * c
        }
        return out
    }

    /** 多边形内平均概率，等价于 OpenCV 的 fillPoly(1) + mean */
    fun boxScore(prob: FloatArray, w: Int, h: Int, poly: DoubleArray): Double {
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
            for (x in ix0..ix1) {
                if (pointInPoly(poly, x.toDouble() + 0.5, y.toDouble() + 0.5)) {
                    sum += prob[y * w + x]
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
            val xi = poly[i * 2]
            val yi = poly[i * 2 + 1]
            val xj = poly[j * 2]
            val yj = poly[j * 2 + 1]
            val intersect = ((yi > py) != (yj > py)) &&
                    (px < (xj - xi) * (py - yi) / (yj - yi) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    /**
     * 透视变换采样：把 src 上由 srcQuad 围成的区域映射到 dstW×dstH。
     * 等价于 getPerspectiveTransform + warpPerspective(INTER_CUBIC, BORDER_REPLICATE)。
     * 这里用双线性（与 INTER_CUBIC 有细微差异，但用于坐标比对足够）。
     */
    fun warpPerspective(
        src: FloatArray, sw: Int, sh: Int, srcQuad: DoubleArray,
        dstW: Int, dstH: Int
    ): FloatArray {
        val out = FloatArray(dstW * dstH * 3)
        val m = homography(srcQuad, dstW.toDouble(), dstH.toDouble())
        // 输出 → 输入，需要逆变换；这里直接对目标像素做逆向映射求源坐标
        val inv = invert3x3(m) ?: return out

        for (dy in 0 until dstH) {
            for (dx in 0 until dstW) {
                val x = dx + 0.5
                val y = dy + 0.5
                val d = inv[6] * x + inv[7] * y + inv[8]
                if (abs(d) < 1e-12) continue
                val sx = (inv[0] * x + inv[1] * y + inv[2]) / d
                val sy = (inv[3] * x + inv[4] * y + inv[5]) / d
                val o = (dy * dstW + dx) * 3
                sampleBilinear(src, sw, sh, sx, sy, out, o)
            }
        }
        return out
    }

    private fun sampleBilinear(src: FloatArray, w: Int, h: Int, x: Double, y: Double, out: FloatArray, o: Int) {
        val cx = x.coerceIn(0.0, (w - 1).toDouble())
        val cy = y.coerceIn(0.0, (h - 1).toDouble())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = cx - x0
        val fy = cy - y0
        for (c in 0 until 3) {
            val p00 = src[(y0 * w + x0) * 3 + c].toDouble()
            val p10 = src[(y0 * w + x1) * 3 + c].toDouble()
            val p01 = src[(y1 * w + x0) * 3 + c].toDouble()
            val p11 = src[(y1 * w + x1) * 3 + c].toDouble()
            val top = p00 + (p10 - p00) * fx
            val bot = p01 + (p11 - p01) * fx
            out[o + c] = (top + (bot - top) * fy).toFloat()
        }
    }

    /** 求把 srcQuad 映射到 (0,0)-(dw,0)-(dw,dh)-(0,dh) 的单应矩阵 */
    private fun homography(src: DoubleArray, dw: Double, dh: Double): DoubleArray {
        val dst = doubleArrayOf(0.0, 0.0, dw, 0.0, dw, dh, 0.0, dh)
        // 解 8 元线性方程组：h33 = 1
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val sx = src[i * 2]
            val sy = src[i * 2 + 1]
            val dx = dst[i * 2]
            val dy = dst[i * 2 + 1]
            a[i * 2] = doubleArrayOf(sx, sy, 1.0, 0.0, 0.0, 0.0, -dx * sx, -dx * sy, dx)
            a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, sx, sy, 1.0, -dy * sx, -dy * sy, dy)
        }
        val sol = gauss(a) ?: return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        return doubleArrayOf(sol[0], sol[1], sol[2], sol[3], sol[4], sol[5], sol[6], sol[7], 1.0)
    }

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

    private fun invert3x3(m: DoubleArray): DoubleArray? {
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
}
