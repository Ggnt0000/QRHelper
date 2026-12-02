package com.umiocr.mobile.ocr

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * PP-OCR (RapidOCR 模型) 推理流水线：检测 → 方向分类 → 识别 → 排版解析
 *
 * 平台相关的只剩下"读图成 RGB 字节"和"调 ONNX Runtime 前向"，
 * 其余几何与数值处理都在 shared 模块的 [OcrCore] 里，与 iOS 共用同一份实现。
 */
class OcrEngine(private val ctx: Context) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var opts: OrtSession.SessionOptions? = null

    private var det: OrtSession? = null
    private var cls: OrtSession? = null
    private var rec: OrtSession? = null
    private var detIn = "x"
    private var clsIn = "x"
    private var recIn = "x"
    private var detFixed: LongArray? = null
    private var chars: List<String> = emptyList()

    @Volatile
    var ready = false
        private set

    @Synchronized
    fun load() {
        if (ready) return
        val so = OrtSession.SessionOptions()
        so.setIntraOpNumThreads(max(1, Runtime.getRuntime().availableProcessors() / 2))
        so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        opts = so

        det = create("models/det.onnx", so).also {
            detIn = it.inputNames.first()
            detFixed = shapeOf(it, detIn)
        }
        cls = create("models/cls.onnx", so).also { clsIn = it.inputNames.first() }
        rec = create("models/rec_ch.onnx", so).also { recIn = it.inputNames.first() }

        val dict = ctx.assets.open("models/dict_ch.txt").bufferedReader(Charsets.UTF_8)
            .readLines().filter { it.isNotEmpty() }
        chars = dict + " "
        ready = true
    }

    private fun create(path: String, so: OrtSession.SessionOptions): OrtSession {
        val bytes = ctx.assets.open(path).use { it.readBytes() }
        return env.createSession(bytes, so)
    }

    private fun shapeOf(s: OrtSession, name: String): LongArray? = try {
        val ni: NodeInfo = s.inputInfo[name] ?: return null
        (ni.info as? TensorInfo)?.shape
    } catch (e: Throwable) {
        null
    }

    @Synchronized
    fun close() {
        try { det?.close() } catch (_: Throwable) {}
        try { cls?.close() } catch (_: Throwable) {}
        try { rec?.close() } catch (_: Throwable) {}
        try { opts?.close() } catch (_: Throwable) {}
        det = null; cls = null; rec = null; opts = null
        ready = false
    }

    fun recognize(bitmap: Bitmap, mode: LayoutMode): OcrResult {
        load()
        val t0 = System.currentTimeMillis()

        val w = bitmap.width
        val h = bitmap.height
        val rgb = bitmapToRgb(bitmap)

        // ---------- 检测 ----------
        var (nw, nh) = OcrCore.detInputSize(w, h).let { it[0] to it[1] }
        detFixed?.let { s ->
            if (s.size >= 4) {
                if (s[2] > 0) nh = s[2].toInt()
                if (s[3] > 0) nw = s[3].toInt()
            }
        }

        val prob = run(det!!, detIn, OcrCore.detInput(rgb, w, h, nw, nh), longArrayOf(1, 3, nh.toLong(), nw.toLong()))
        val quads = OcrCore.detBoxes(prob, nw, nh, w, h)

        // ---------- 逐行方向分类 + 识别 ----------
        val blocks = ArrayList<Block>(quads.size / 8)
        var i = 0
        while (i + 8 <= quads.size) {
            val quad = quads.copyOfRange(i, i + 8)
            i += 8

            val clsLogits = run(
                cls!!, clsIn,
                OcrCore.clsInput(rgb, w, h, quad),
                longArrayOf(1, 3, OcrCore.REC_HEIGHT.toLong(), OcrCore.CLS_WIDTH.toLong())
            )
            val rotate = OcrCore.clsNeedsRotate(clsLogits)

            val rw = OcrCore.recWidth(quad)
            val out = runRec(OcrCore.recInput(rgb, w, h, quad, rw, rotate), rw)
            val (text, score) = out
            if (text.isNotBlank()) {
                blocks.add(
                    Block(
                        Array(4) { floatArrayOf(quad[it * 2].toFloat(), quad[it * 2 + 1].toFloat()) },
                        text.trim(),
                        score
                    )
                )
            }
        }

        val text = Tbpu.parse(blocks, mode)
        return OcrResult(text, blocks, System.currentTimeMillis() - t0, w, h)
    }

    private fun runRec(input: FloatArray, rw: Int): Pair<String, Float> {
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(input),
            longArrayOf(1, 3, OcrCore.REC_HEIGHT.toLong(), rw.toLong())
        ).use { t ->
            rec!!.run(mapOf(recIn to t)).use { o ->
                val tensor = o[0] as OnnxTensor
                val dims = (tensor.info as TensorInfo).shape
                val T = dims[1].toInt()
                val C = dims[2].toInt()
                val data = FloatArray(T * C)
                tensor.floatBuffer.get(data)
                return OcrCore.ctcDecode(data, T, C, chars)
            }
        }
    }

    private fun run(s: OrtSession, inputName: String, data: FloatArray, shape: LongArray): FloatArray {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { t ->
            s.run(mapOf(inputName to t)).use { o ->
                val out = o[0] as OnnxTensor
                val buf = out.floatBuffer
                val arr = FloatArray(buf.remaining())
                buf.get(arr)
                return arr
            }
        }
    }

    private fun bitmapToRgb(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h * 3)
        var o = 0
        for (c in px) {
            out[o] = ((c shr 16) and 0xFF).toByte()
            out[o + 1] = ((c shr 8) and 0xFF).toByte()
            out[o + 2] = (c and 0xFF).toByte()
            o += 3
        }
        return out
    }
}
