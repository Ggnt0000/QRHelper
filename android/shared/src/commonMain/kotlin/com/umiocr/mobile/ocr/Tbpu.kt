package com.umiocr.mobile.ocr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 排版解析（移植自 Umi-OCR py_src/ocr/tbpu）
 * 对应 line_preprocessing.py / paragraph_parse.py / gap_tree.py / parser_*.py
 *
 * 本文件位于 commonMain，Android 与 iOS 共用同一份实现——排版结果必须两端完全一致，
 * 否则同一张图在手机上给出的文本会不同，对需要留证或复核的场景是硬伤。
 */
object Tbpu {

    private const val ANGLE_THRESHOLD = 3.0
    private const val TH = 1.2f

    fun parse(blocks: List<Block>, mode: LayoutMode): String {
        val valid = blocks.filter { it.text.isNotEmpty() }.toList()
        if (valid.isEmpty()) return ""
        if (mode == LayoutMode.RAW) {
            valid.forEach { it.end = "\n" }
            return render(valid)
        }

        preprocess(valid)

        val columns = if (mode == LayoutMode.SINGLE_LINE || mode == LayoutMode.SINGLE_PARA)
            listOf(valid) else splitColumns(valid)

        val out = ArrayList<Block>(valid.size)
        for (col in columns) {
            val lines = groupLines(col)
            if (mode == LayoutMode.SINGLE_LINE || mode == LayoutMode.MULTI_LINE) {
                for (line in lines) {
                    for ((i, b) in line.withIndex()) {
                        if (i < line.size - 1) {
                            val gap = line[i + 1].nx0 - b.nx1
                            val h = (b.nh + line[i + 1].nh) * 0.5f
                            b.end = if (gap > h * 1.5f) " "
                            else wordSeparator(b.text.last(), line[i + 1].text.first())
                        } else b.end = "\n"
                        out.add(b)
                    }
                }
            } else {
                val units = lines.map { line ->
                    var top = line[0].ny0
                    var right = line[0].nx1
                    var bottom = line[0].ny1
                    for (i in 1 until line.size) {
                        top = min(top, line[i].ny0)
                        right = max(right, line[i].nx1)
                        bottom = max(bottom, line[i].ny1)
                    }
                    ParaUnit(
                        floatArrayOf(line[0].nx0, top, right, bottom),
                        line[0].text.first(), line.last().text.last(), line.last()
                    )
                }
                parseParagraphs(units)
                for (line in lines) out.addAll(line)
            }
        }
        return render(out)
    }

    // ============ 行预处理 ============

    private fun preprocess(list: List<Block>) {
        val angles = list.map { angleOf(it.pts) }.sorted()
        val med = angles[angles.size / 2]
        val thr = deg2rad(ANGLE_THRESHOLD)

        if (abs(med) <= thr) {
            for (b in list) {
                b.nx0 = b.pts.minOf { it[0] }
                b.nx1 = b.pts.maxOf { it[0] }
                b.ny0 = b.pts.minOf { it[1] }
                b.ny1 = b.pts.maxOf { it[1] }
            }
        } else {
            val c = cos(-med)
            val s = sin(-med)
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            val boxes = ArrayList<FloatArray>(list.size)
            for (b in list) {
                var x0 = Float.MAX_VALUE
                var y0 = Float.MAX_VALUE
                var x1 = -Float.MAX_VALUE
                var y1 = -Float.MAX_VALUE
                for (p in b.pts) {
                    val rx = (c * p[0] - s * p[1]).toFloat()
                    val ry = (s * p[0] + c * p[1]).toFloat()
                    x0 = min(x0, rx); y0 = min(y0, ry)
                    x1 = max(x1, rx); y1 = max(y1, ry)
                }
                boxes.add(floatArrayOf(x0, y0, x1, y1))
                minX = min(minX, x0); minY = min(minY, y0)
            }
            val dx = if (minX < 0) -minX else 0f
            val dy = if (minY < 0) -minY else 0f
            for (i in list.indices) {
                list[i].nx0 = boxes[i][0] + dx
                list[i].ny0 = boxes[i][1] + dy
                list[i].nx1 = boxes[i][2] + dx
                list[i].ny1 = boxes[i][3] + dy
            }
        }
        list.sortedBy { it.ny0 }
    }

    private fun angleOf(p: Array<FloatArray>): Double {
        val w = hypot((p[1][0] - p[0][0]).toDouble(), (p[1][1] - p[0][1]).toDouble())
        val h = hypot((p[2][0] - p[1][0]).toDouble(), (p[2][1] - p[1][1]).toDouble())
        var a = if (w < h)
            atan2((p[2][1] - p[1][1]).toDouble(), (p[2][0] - p[1][0]).toDouble())
        else
            atan2((p[1][1] - p[0][1]).toDouble(), (p[1][0] - p[0][0]).toDouble())
        val thr = deg2rad(ANGLE_THRESHOLD)
        if (a < -PI / 2 + thr) a += PI
        else if (a >= PI / 2 + thr) a -= PI
        return a
    }

    private fun deg2rad(d: Double): Double = d * PI / 180.0

    // ============ 单栏分行（移植 SingleLine.get_lines） ============

    private fun groupLines(input: List<Block>): List<MutableList<Block>> {
        val arr: MutableList<Block?> = input.sortedBy { it.nx0 }.toMutableList()
        val lines = ArrayList<MutableList<Block>>()
        for (i1 in arr.indices) {
            val tb1 = arr[i1] ?: continue
            var r1 = tb1.nx1
            val h1 = tb1.nh
            val line = mutableListOf(tb1)
            for (i2 in i1 + 1 until arr.size) {
                val tb2 = arr[i2] ?: continue
                if (tb2.nx0 < r1 - h1) continue
                if (tb2.ny0 < tb1.ny0 - h1 * 0.5f || tb2.ny1 > tb1.ny1 + h1 * 0.5f) continue
                if (abs(h1 - tb2.nh) > min(h1, tb2.nh) * 0.5f) continue
                line.add(tb2)
                arr[i2] = null
                r1 = tb2.nx1
            }
            lines.add(line)
            arr[i1] = null
        }
        lines.sortBy { it[0].ny0 }
        return lines
    }

    // ============ 自然段分析（移植 ParagraphParse） ============

    private class ParaUnit(val bbox: FloatArray, val first: Char, val last: Char, val tail: Block)

    private fun parseParagraphs(units: List<ParaUnit>) {
        if (units.isEmpty()) return
        val u = units.sortedBy { it.bbox[1] }.toMutableList()

        var pL = u[0].bbox[0]
        var pT = u[0].bbox[1]
        var pR = u[0].bbox[2]
        var pB = u[0].bbox[3]
        var pH = pB - pT
        var pS: Float? = null

        var now = mutableListOf(u[0])
        val paras = ArrayList<MutableList<ParaUnit>>()
        val spaces = ArrayList<Float?>()

        for (i in 1 until u.size) {
            val l = u[i].bbox[0]
            val t = u[i].bbox[1]
            val r = u[i].bbox[2]
            val b = u[i].bbox[3]
            val h = b - t
            val ls = t - pB
            if (abs(pL - l) <= pH * TH && abs(pR - r) <= pH * TH &&
                (pS == null || ls < pS!! + pH * 0.5f)
            ) {
                pL = (pL + l) / 2; pR = (pR + r) / 2
                pH = (pH + h) / 2
                pS = if (pS == null) ls else (pS!! + ls) / 2
                now.add(u[i])
            } else {
                paras.add(now); spaces.add(pS)
                now = mutableListOf(u[i])
                pL = l; pR = r; pH = h; pS = null
            }
            pB = b
        }
        paras.add(now); spaces.add(pS)

        for (i1 in paras.indices.reversed()) {
            val para = paras[i1]
            if (para.size != 1) continue
            val l = para[0].bbox[0]
            val top = para[0].bbox[1]
            val r = para[0].bbox[2]
            val bottom = para[0].bbox[3]
            var up = false
            var down = false

            if (i1 > 0) {
                val last = paras[i1 - 1].last().bbox
                val upH = last[3] - last[1]
                up = abs(last[0] - l) <= upH * TH && r <= last[2] + upH * TH
                val s = spaces[i1 - 1]
                if (s != null && top - last[3] > s + upH * 0.5f) up = false
            }
            if (i1 < paras.size - 1) {
                val next = paras[i1 + 1].first().bbox
                val downH = next[3] - next[1]
                if (next[0] - downH * TH <= l && l <= next[0] + downH * (1 + TH)) {
                    down = if (paras[i1 + 1].size > 1) abs(next[2] - r) <= downH * TH
                    else next[2] - downH * TH < r
                }
                val s = spaces[i1 + 1]
                if (s != null && next[1] - bottom > s + downH * 0.5f) down = false
            }

            if (up && down) {
                if (top - paras[i1 - 1].last().bbox[3] < paras[i1 + 1].first().bbox[1] - bottom)
                    paras[i1 - 1].add(para[0]) else paras[i1 + 1].add(0, para[0])
                paras.removeAt(i1); spaces.removeAt(i1)
            } else if (up) {
                paras[i1 - 1].add(para[0]); paras.removeAt(i1); spaces.removeAt(i1)
            } else if (down) {
                paras[i1 + 1].add(0, para[0]); paras.removeAt(i1); spaces.removeAt(i1)
            }
        }

        for (para in paras) {
            for (i in 0 until para.size - 1) {
                para[i].tail.end = wordSeparator(para[i].last, para[i + 1].first)
            }
            para.last().tail.end = "\n"
        }
    }

    // ============ 多栏切分（简化 XY-Cut，对应 gap_tree.py） ============

    /** 单次最大间隙切分。不递归：递归会把表格的列间隙继续切开，破坏表格阅读顺序 */
    private fun splitColumns(blocks: List<Block>, depth: Int = 0): List<List<Block>> {
        if (depth > 0 || blocks.size < 8) return listOf(blocks)
        val totalW = blocks.maxOf { it.nx1 } - blocks.minOf { it.nx0 }
        if (totalW <= 1f) return listOf(blocks)

        // 只用"非通栏块"探测栏间隙：页眉/标题栏会横跨两栏，参与投影会导致永远切不开。
        // 阈值取 70%：两栏正文的块通常各占 40%~50%，必须保留参与探测。
        val narrow = blocks.filter { it.nw < totalW * 0.7f }
        if (narrow.size < 6) return listOf(blocks)

        val segs = narrow.map { it.nx0 to it.nx1 }.sortedBy { it.first }
        var curEnd = segs[0].second
        var bestGap = 0f
        var bestX = 0f
        for (i in 1 until segs.size) {
            val (s, e) = segs[i]
            if (s > curEnd) {
                val gap = s - curEnd
                if (gap > bestGap) { bestGap = gap; bestX = (s + curEnd) / 2 }
            }
            if (e > curEnd) curEnd = e
        }

        // 检测框经过 unclip 外扩后，真实栏间距会被压缩到约一个字高，故阈值取 1 倍字高
        val medH = median(narrow.map { it.nh.toDouble() }).toFloat()
        if (bestGap < max(medH, 14f)) return listOf(blocks)

        // 通栏块（页眉等）归入左栏，保证"页眉 → 左栏 → 右栏"的阅读顺序
        val left = blocks.filter { it.nx0 < bestX }
        val right = blocks.filter { it.nx0 >= bestX }
        if (left.size < 4 || right.size < 4) return listOf(blocks)
        return listOf(left, right)
    }

    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    // ============ 语种连接符（移植 word_separator） ============

    private fun wordSeparator(a: Char, b: Char): String {
        if (isCjk(a) && isCjk(b)) return ""
        if (a == '-') return ""
        if (isPunct(b)) return ""
        return " "
    }

    private fun isCjk(c: Char): Boolean {
        val u = c.code
        return (u in 0x4E00..0x9FFF) || (u in 0x3040..0x30FF) || (u in 0x1100..0x11FF) ||
                (u in 0x3130..0x318F) || (u in 0xAC00..0xD7AF) || (u in 0x3000..0x303F) ||
                (u in 0xFE30..0xFE4F) || (u in 0xFF00..0xFFEF)
    }

    /**
     * 标点判定表：UTF-16 基本平面内所有 Unicode General Category 为 P* 的码点范围。
     *
     * 原实现用 JVM 的 `Character.getType()`，但 Kotlin/Native 没有这个 API。
     * 与其在 iOS 侧写一套近似判断（会与 Android 产生细微差异，表现为排版时多/少一个空格），
     * 不如把 JVM 语义直接展开成数据表：表由 `Character.getType()` 遍历 0..0xFFFF 生成，
     * 因此两端判定完全等价。成对存储 [start, end]，按码点升序排列。
     */
    private val PUNCT_RANGES = intArrayOf(        0x0021, 0x0023, 0x0025, 0x002A, 0x002C, 0x002F, 0x003A, 0x003B,
        0x003F, 0x0040, 0x005B, 0x005D, 0x005F, 0x005F, 0x007B, 0x007B,
        0x007D, 0x007D, 0x00A1, 0x00A1, 0x00A7, 0x00A7, 0x00AB, 0x00AB,
        0x00B6, 0x00B7, 0x00BB, 0x00BB, 0x00BF, 0x00BF, 0x037E, 0x037E,
        0x0387, 0x0387, 0x055A, 0x055F, 0x0589, 0x058A, 0x05BE, 0x05BE,
        0x05C0, 0x05C0, 0x05C3, 0x05C3, 0x05C6, 0x05C6, 0x05F3, 0x05F4,
        0x0609, 0x060A, 0x060C, 0x060D, 0x061B, 0x061B, 0x061D, 0x061F,
        0x066A, 0x066D, 0x06D4, 0x06D4, 0x0700, 0x070D, 0x07F7, 0x07F9,
        0x0830, 0x083E, 0x085E, 0x085E, 0x0964, 0x0965, 0x0970, 0x0970,
        0x09FD, 0x09FD, 0x0A76, 0x0A76, 0x0AF0, 0x0AF0, 0x0C77, 0x0C77,
        0x0C84, 0x0C84, 0x0DF4, 0x0DF4, 0x0E4F, 0x0E4F, 0x0E5A, 0x0E5B,
        0x0F04, 0x0F12, 0x0F14, 0x0F14, 0x0F3A, 0x0F3D, 0x0F85, 0x0F85,
        0x0FD0, 0x0FD4, 0x0FD9, 0x0FDA, 0x104A, 0x104F, 0x10FB, 0x10FB,
        0x1360, 0x1368, 0x1400, 0x1400, 0x166E, 0x166E, 0x169B, 0x169C,
        0x16EB, 0x16ED, 0x1735, 0x1736, 0x17D4, 0x17D6, 0x17D8, 0x17DA,
        0x1800, 0x180A, 0x1944, 0x1945, 0x1A1E, 0x1A1F, 0x1AA0, 0x1AA6,
        0x1AA8, 0x1AAD, 0x1B4E, 0x1B4F, 0x1B5A, 0x1B60, 0x1B7D, 0x1B7F,
        0x1BFC, 0x1BFF, 0x1C3B, 0x1C3F, 0x1C7E, 0x1C7F, 0x1CC0, 0x1CC7,
        0x1CD3, 0x1CD3, 0x2010, 0x2027, 0x2030, 0x2043, 0x2045, 0x2051,
        0x2053, 0x205E, 0x207D, 0x207E, 0x208D, 0x208E, 0x2308, 0x230B,
        0x2329, 0x232A, 0x2768, 0x2775, 0x27C5, 0x27C6, 0x27E6, 0x27EF,
        0x2983, 0x2998, 0x29D8, 0x29DB, 0x29FC, 0x29FD, 0x2CF9, 0x2CFC,
        0x2CFE, 0x2CFF, 0x2D70, 0x2D70, 0x2E00, 0x2E2E, 0x2E30, 0x2E4F,
        0x2E52, 0x2E5D, 0x3001, 0x3003, 0x3008, 0x3011, 0x3014, 0x301F,
        0x3030, 0x3030, 0x303D, 0x303D, 0x30A0, 0x30A0, 0x30FB, 0x30FB,
        0xA4FE, 0xA4FF, 0xA60D, 0xA60F, 0xA673, 0xA673, 0xA67E, 0xA67E,
        0xA6F2, 0xA6F7, 0xA874, 0xA877, 0xA8CE, 0xA8CF, 0xA8F8, 0xA8FA,
        0xA8FC, 0xA8FC, 0xA92E, 0xA92F, 0xA95F, 0xA95F, 0xA9C1, 0xA9CD,
        0xA9DE, 0xA9DF, 0xAA5C, 0xAA5F, 0xAADE, 0xAADF, 0xAAF0, 0xAAF1,
        0xABEB, 0xABEB, 0xFD3E, 0xFD3F, 0xFE10, 0xFE19, 0xFE30, 0xFE52,
        0xFE54, 0xFE61, 0xFE63, 0xFE63, 0xFE68, 0xFE68, 0xFE6A, 0xFE6B,
        0xFF01, 0xFF03, 0xFF05, 0xFF0A, 0xFF0C, 0xFF0F, 0xFF1A, 0xFF1B,
        0xFF1F, 0xFF20, 0xFF3B, 0xFF3D, 0xFF3F, 0xFF3F, 0xFF5B, 0xFF5B,
        0xFF5D, 0xFF5D, 0xFF5F, 0xFF65,
    )

    internal fun isPunct(c: Char): Boolean {
        val u = c.code
        var i = 0
        while (i < PUNCT_RANGES.size) {
            if (u < PUNCT_RANGES[i]) return false   // 表有序，可提前退出
            if (u <= PUNCT_RANGES[i + 1]) return true
            i += 2
        }
        return false
    }

    private fun render(blocks: List<Block>): String {
        val sb = StringBuilder()
        for (b in blocks) { sb.append(b.text); sb.append(b.end) }
        return sb.toString().trimEnd('\n')
    }
}
