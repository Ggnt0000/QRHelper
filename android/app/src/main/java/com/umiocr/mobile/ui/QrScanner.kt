package com.umiocr.mobile.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.PlanarYUVLuminanceSource
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 全屏扫码对话框：识别到内容后回调并自动关闭 */
@Composable
fun QrScannerDialog(onResult: (String) -> Unit, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            QrScannerView(onResult = onResult, onClose = onClose)
        }
    }
}

@Composable
private fun QrScannerView(onResult: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var error by remember { mutableStateOf<String?>(null) }
    // 相机线程与主线程共享，用原子量而非 Compose 状态，避免跨线程写 snapshot
    val hit = remember { AtomicBoolean(false) }
    val frameNo = remember { AtomicInteger(0) }
    // ML Kit 主引擎；为 null 表示该设备不可用，直接走 ZXing
    val ml = remember { com.umiocr.mobile.util.QrCode.mlKitClient() }
    val firstFrame = remember { AtomicBoolean(true) }
    val providerRef = remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            try { providerRef.value?.unbindAll() } catch (_: Throwable) { }
            try { ml?.close() } catch (_: Throwable) { }
            executor.shutdown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                val previewView = PreviewView(c).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }

                val future = ProcessCameraProvider.getInstance(c)
                future.addListener({
                    try {
                        val provider = future.get()
                        providerRef.value = provider

                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                            // 默认 640x480 对远处的二维码像素不足，提到 720p
                            .setTargetResolution(android.util.Size(1280, 720))
                            .build()

                        analysis.setAnalyzer(executor) { proxy ->
                            try {
                                if (firstFrame.compareAndSet(true, false)) {
                                    // 保留首帧信息，便于线上排查不同机型的分辨率/stride 差异
                                    Log.i(
                                        "QrScanner",
                                        "首帧 ${proxy.width}x${proxy.height} rot=${proxy.imageInfo.rotationDegrees} " +
                                            "rowStride=${proxy.planes.firstOrNull()?.rowStride} " +
                                            "pixelStride=${proxy.planes.firstOrNull()?.pixelStride}"
                                    )
                                }
                                if (!hit.get()) {
                                    var text: String? = null

                                    // 1) ML Kit（主引擎，对实拍模糊/倾斜/多码更鲁棒）
                                    val media = try { proxy.image } catch (_: Throwable) { null }
                                    if (ml != null && media != null) {
                                        try {
                                            val input = InputImage.fromMediaImage(
                                                media, proxy.imageInfo.rotationDegrees
                                            )
                                            val codes = Tasks.await(
                                                ml.process(input), 1, TimeUnit.SECONDS
                                            )
                                            text = codes.firstNotNullOfOrNull { c ->
                                                (c.rawValue ?: c.displayValue)
                                                    ?.takeIf { it.isNotBlank() }
                                            }
                                        } catch (_: Throwable) {
                                            // 超时/单帧异常，继续走兜底
                                        }
                                    }

                                    // 2) ZXing 兜底，按帧抽样以免拖慢预览（覆盖反色码等 ML Kit 漏解场景）
                                    if (text.isNullOrBlank() && frameNo.getAndIncrement() % 3 == 0) {
                                        text = decodeFrame(proxy)
                                    }

                                    if (!text.isNullOrBlank() && hit.compareAndSet(false, true)) {
                                        previewView.post {
                                            try { provider.unbindAll() } catch (_: Throwable) { }
                                            onResult(text!!)
                                        }
                                    }
                                }
                            } catch (_: Throwable) {
                                // 单帧失败忽略，继续下一帧
                            } finally {
                                proxy.close()
                            }
                        }

                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } catch (e: Throwable) {
                        error = "相机启动失败：${e.message ?: e.javaClass.simpleName}"
                    }
                }, ContextCompat.getMainExecutor(c))

                previewView
            }
        )

        // 取景框
        Canvas(Modifier.fillMaxSize()) {
            val side = size.minDimension * 0.66f
            val left = (size.width - side) / 2f
            val top = (size.height - side) / 2f
            val corner = side * 0.18f
            val stroke = 3.dp.toPx()
            val c = Color(0xFF9FE1CB)
            // 四角
            fun bar(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(c, Offset(x1, y1), Offset(x2, y2), strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            bar(left, top, left + corner, top)
            bar(left, top, left, top + corner)
            bar(left + side, top, left + side - corner, top)
            bar(left + side, top, left + side, top + corner)
            bar(left, top + side, left + corner, top + side)
            bar(left, top + side, left, top + side - corner)
            bar(left + side, top + side, left + side - corner, top + side)
            bar(left + side, top + side, left + side, top + side - corner)
            drawRect(
                Color.White.copy(alpha = 0.12f),
                topLeft = Offset(left, top),
                size = Size(side, side),
                style = Stroke(1.dp.toPx())
            )
        }

        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.45f)) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, "关闭", tint = Color.White)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.5f)
            ) {
                Column(
                    Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        error ?: "将二维码放入框内，自动识别",
                        color = if (error != null) Color(0xFFFFB4AB) else Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                    if (error == null) {
                        Spacer(Modifier.size(4.dp))
                        Text(
                            "圆形小程序码属微信私有格式，无法离线识别",
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

/** 把 YUV 帧的亮度平面转成 ZXing 可用的灰度源，避免每帧拷贝 Bitmap */
private fun decodeFrame(proxy: ImageProxy): String? {
    val src = proxy.toLuminanceSource() ?: return null
    return com.umiocr.mobile.util.QrCode.decodeLuminance(src)
}

private fun ImageProxy.toLuminanceSource(): PlanarYUVLuminanceSource? {
    if (planes.isEmpty()) return null
    val plane = planes[0]
    val w = width
    val h = height
    val data = packYPlane(plane.buffer, w, h, plane.rowStride, plane.pixelStride) ?: return null
    return PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
}
