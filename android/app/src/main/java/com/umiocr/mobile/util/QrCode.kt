package com.umiocr.mobile.util

import android.graphics.Bitmap
import android.graphics.Color
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * 条码/二维码解码。
 *
 * 主引擎：Google ML Kit 条码识别（bundled 模型，离线、不依赖 GMS）。
 * 兜底：ZXing（覆盖 ML Kit 偶尔漏解的倾斜/反色场景）。
 *
 * 能力边界：微信「圆形小程序码」是私有协议（WXA），编码结构未公开、scene 参数加密，
 * 任何离线 SDK 都无法解析，只能由微信客户端联网还原。方形「小程序二维码」本质是普通二维码，
 * 内含 weixin:// 链接，可以正常识别。
 */
object QrCode {

    private val mlScanner: BarcodeScanner? by lazy {
        try {
            BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                    .build()
            )
        } catch (e: Throwable) {
            null
        }
    }

    /** 供相机流式识别复用同一个 client */
    fun mlKitClient(): BarcodeScanner? = mlScanner

    /**
     * 注意：ZXing 必须用 `decode(image, hints)` 这个重载。
     * `decode(image)` 内部是 `decode(image, null)`，会清空先前 setHints 的内容。
     */
    private val ZXING_HINTS = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.EAN_13,
            BarcodeFormat.PDF_417,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC
        )
    )

    private const val MIN_SIDE = 64

    /** 识别图片中的全部条码，返回去重后的文本列表 */
    fun decodeAll(bmp: Bitmap): List<String> {
        if (bmp.width < MIN_SIDE || bmp.height < MIN_SIDE) return emptyList()
        val results = LinkedHashSet<String>()

        // 1) ML Kit
        try {
            val codes = Tasks.await(
                mlScanner?.process(InputImage.fromBitmap(bmp, 0)) ?: return emptyList(),
                8, TimeUnit.SECONDS
            )
            for (c in codes) {
                val v = c.rawValue ?: c.displayValue
                if (!v.isNullOrBlank()) results.add(v)
            }
        } catch (_: Throwable) {
            // 超时或模型异常，落到 ZXing
        }

        // 2) ZXing 兜底：原尺寸 → 逐级缩小 → 3×3 分块
        if (results.isEmpty()) {
            val reader = MultiFormatReader()
            decodeBitmap(bmp, reader)?.let { results.add(it) }

            if (results.isEmpty()) {
                for (scale in intArrayOf(2, 4)) {
                    val sw = max(MIN_SIDE, bmp.width / scale)
                    val sh = max(MIN_SIDE, bmp.height / scale)
                    if (sw >= bmp.width || sh >= bmp.height) continue
                    val scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true)
                    decodeBitmap(scaled, reader)?.let { results.add(it) }
                    if (scaled !== bmp) scaled.recycle()
                    if (results.isNotEmpty()) break
                }
            }

            if (results.isEmpty()) {
                val cols = 3
                val rows = 3
                val cw = bmp.width / cols
                val ch = bmp.height / rows
                if (cw >= MIN_SIDE && ch >= MIN_SIDE) {
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val sub = Bitmap.createBitmap(bmp, c * cw, r * ch, cw, ch)
                            decodeBitmap(sub, reader)?.let { results.add(it) }
                            sub.recycle()
                        }
                    }
                }
            }
            reader.reset()
        }

        return results.toList()
    }

    /** ZXing 解一张 Bitmap */
    fun decodeBitmap(bmp: Bitmap, reader: MultiFormatReader = MultiFormatReader()): String? {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return null
        return try {
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            reader.reset()
            decodeLuminance(RGBLuminanceSource(w, h, px), reader)
        } catch (_: Throwable) {
            null
        }
    }

    /** ZXing 解灰度源（相机兜底帧走这里，避免每帧构造 Bitmap） */
    fun decodeLuminance(src: LuminanceSource, reader: MultiFormatReader = MultiFormatReader()): String? {
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(src)), ZXING_HINTS).text
        } catch (_: Throwable) {
            null
        }
    }

    fun encode(text: String, size: Int = 600): Bitmap? {
        if (text.isEmpty()) return null
        return try {
            val hints = mapOf(
                com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8",
                com.google.zxing.EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val px = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    px[y * size + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            bmp.setPixels(px, 0, size, 0, 0, size, size)
            bmp
        } catch (e: Throwable) {
            null
        }
    }
}
