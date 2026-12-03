package com.umiocr.mobile.ocr

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.memcpy

/**
 * Kotlin/Native → Swift 的桥接层。
 *
 * 存在的理由：Swift 侧要频繁与 C 指针（ONNX Runtime 的输入输出缓冲）打交道。
 * 若在 Swift 里逐元素构造 KotlinByteArray，3 MB 的图像要几十万次跨语言调用，慢到不可用。
 * 所以把"指针 ↔ Kotlin 数组"的转换放在这一侧，Swift 只传 NSData，由 Kotlin 内部 memcpy。
 *
 * 设计上刻意避免在跨语言边界传集合类型（NSArray / List 的桥接规则容易出错），
 * 改为"句柄 + 增量填充"的方式：Swift 拿到一个对象，逐条往里塞数据，最后一次性取结果。
 */
@OptIn(ExperimentalForeignApi::class)
object OcrBridge {

    private var chars: List<String> = emptyList()

    /**
     * 从文件加载识别字典（每行一个字符），并追加空格字符。
     * 字典是静态资源，放在 Kotlin 侧持有，Swift 不需要关心内容。
     *
     * @return 词表大小
     */
    fun loadDict(path: String): Int {
        val text = readTextFile(path) ?: return 0
        chars = text.split("\n")
            .map { it.trimEnd('\r') }
            .filter { it.isNotEmpty() } + " "
        return chars.size
    }

    /** 读整个文本文件。用 posix 而不是 NSString，避免绑定名在 Kotlin/Native 上不确定。 */
    private fun readTextFile(path: String): String? {
        val fp = fopen(path, "rb") ?: return null
        try {
            if (fseek(fp, 0, SEEK_END) != 0) return null
            val size = ftell(fp)
            if (size <= 0L) return null
            if (fseek(fp, 0, SEEK_SET) != 0) return null
            val buf = ByteArray(size.toInt())
            val got = buf.usePinned {
                fread(it.addressOf(0), 1.convert(), size.convert(), fp)
            }
            if (got == 0UL) return null
            return buf.decodeToString(0, got.toInt())
        } finally {
            fclose(fp)
        }
    }

    /**
     * 把一帧 RGBA8888 解码成跨平台引擎可用的图像句柄。
     *
     * iOS 的 CGBitmapContext 只支持 32 位像素格式，所以去 alpha 这一步必须在 Kotlin 里做；
     * 而且只做一次——后续每个文本框的裁剪都复用这份 RGB 数据。
     */
    fun makeImage(rgba: NSData, width: Int, height: Int): OcrImage {
        val n = width * height
        if (n <= 0) return OcrImage(ByteArray(0), width, height)
        val rgb = ByteArray(n * 3)
        val src = rgba.bytes
        if (src != null) {
            // 一次性把整块 RGBA 读成 ByteArray，再按通道挑出 RGB。
            // 直接对 CPointer 做下标运算在 Kotlin/Native 上要额外导入运算符函数，
            // 而且逐点跨边界访问更慢，不如一次拷贝。
            val px = src.reinterpret<UByteVar>().readBytes(n * 4)
            if (px.size >= n * 4) {
                for (i in 0 until n) {
                    val o = i * 4
                    val d = i * 3
                    rgb[d] = px[o]
                    rgb[d + 1] = px[o + 1]
                    rgb[d + 2] = px[o + 2]
                }
            }
        }
        return OcrImage(rgb, width, height)
    }

    /** 检测后处理：概率图 → 框列表（扁平四点） */
    fun detBoxes(prob: FloatArray, nw: Int, nh: Int, srcW: Int, srcH: Int): DoubleArray =
        OcrCore.detBoxes(prob, nw, nh, srcW, srcH)

    /** FloatArray → NSData，用于喂给 ONNX Runtime */
    fun floatsToData(arr: FloatArray): NSData {
        if (arr.isEmpty()) return NSData()
        return arr.usePinned { pinned ->
            NSData.dataWithBytes(pinned.addressOf(0), (arr.size * 4).toULong())
        }
    }

    /** NSData → FloatArray，用于接收 ONNX Runtime 输出 */
    fun dataToFloats(data: NSData): FloatArray {
        val bytes = data.length.toInt()
        val n = bytes / 4
        val out = FloatArray(n)
        if (n == 0) return out
        val src = data.bytes ?: return out
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, bytes.convert())
        }
        return out
    }

    /** 检测输入尺寸 [nw, nh] */
    fun detInputSize(width: Int, height: Int): IntArray = OcrCore.detInputSize(width, height)

    /** 角度分类判定 */
    fun clsNeedsRotate(logits: FloatArray): Boolean = OcrCore.clsNeedsRotate(logits)

    /** CTC 解码；字典由 [loadDict] 预先装载 */
    fun ctcDecode(logits: FloatArray, t: Int, c: Int): CtcOut {
        val (text, score) = OcrCore.ctcDecode(logits, t, c, chars)
        return CtcOut(text, score)
    }

    /** 创建一个排版累加器 */
    fun makeLayout(): LayoutBuilder = LayoutBuilder()

    val recHeight: Int get() = OcrCore.REC_HEIGHT

    val clsWidth: Int get() = OcrCore.CLS_WIDTH
}

/** 一帧已解码为 RGB 三通道的图像，复用同一份像素数据完成检测/分类/识别输入构造 */
class OcrImage internal constructor(
    private val rgb: ByteArray,
    val width: Int,
    val height: Int
) {
    /** 检测输入张量 [1,3,nh,nw] */
    fun detInput(nw: Int, nh: Int): NSData =
        OcrBridge.floatsToData(OcrCore.detInput(rgb, width, height, nw, nh))

    /** 方向分类输入 [1,3,48,192] */
    fun clsInput(quad: KotlinDoubleArrayRef): NSData =
        OcrBridge.floatsToData(OcrCore.clsInput(rgb, width, height, quad.toArray()))

    /** 识别输入 [1,3,48,W] */
    fun recInput(quad: KotlinDoubleArrayRef, dstW: Int, rotate180: Boolean): NSData =
        OcrBridge.floatsToData(OcrCore.recInput(rgb, width, height, quad.toArray(), dstW, rotate180))

    /** 识别输入宽度 */
    fun recWidth(quad: KotlinDoubleArrayRef): Int = OcrCore.recWidth(quad.toArray())
}

/**
 * 四边形坐标的载体。
 *
 * 不用 Kotlin 的 DoubleArray 直接做参数，是因为 Swift 侧构造 KotlinDoubleArray 需要逐个 set，
 * 而这里只需要 8 个数——直接收成一个类，Swift 传 8 个 Double 更直观。
 */
class KotlinDoubleArrayRef(private val v: DoubleArray) {
    constructor(
        x0: Double, y0: Double, x1: Double, y1: Double,
        x2: Double, y2: Double, x3: Double, y3: Double
    ) : this(doubleArrayOf(x0, y0, x1, y1, x2, y2, x3, y3))

    internal fun toArray(): DoubleArray = v

    val size: Int get() = v.size

    fun get(index: Int): Double = v[index]
}

/** 排版累加器：Swift 逐条塞入识别结果，最后一次性渲染成文本 */
class LayoutBuilder internal constructor() {

    private val blocks = ArrayList<Block>(64)

    fun add(quad: KotlinDoubleArrayRef, text: String, score: Float) {
        if (text.isEmpty()) return
        val pts = Array(4) { i ->
            floatArrayOf(quad.get(i * 2).toFloat(), quad.get(i * 2 + 1).toFloat())
        }
        blocks.add(Block(pts, text, score))
    }

    fun render(modeIndex: Int): String {
        val mode = LayoutMode.entries.getOrElse(modeIndex) { LayoutMode.SINGLE_PARA }
        return Tbpu.parse(blocks, mode)
    }

    val count: Int get() = blocks.size
}

/** CTC 解码结果，避免 Swift 侧解构 Pair */
class CtcOut(val text: String, val score: Float)
