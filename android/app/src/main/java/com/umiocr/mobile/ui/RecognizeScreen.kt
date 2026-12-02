package com.umiocr.mobile.ui

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.umiocr.mobile.ocr.OcrResult
import com.umiocr.mobile.util.ImgUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun RecognizeScreen(state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var text by remember { mutableStateOf("") }
    var stat by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var camUri by remember { mutableStateOf<Uri?>(null) }
    var pending by remember { mutableStateOf<Uri?>(null) }

    val openGallery = rememberSingleImagePicker { pending = it }
    val requireCamera = rememberCameraGate()
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) pending = camUri
    }

    LaunchedEffect(pending) {
        val u = pending ?: return@LaunchedEffect
        err = null; text = ""; stat = null
        val b = withContext(Dispatchers.IO) { ImgUtil.loadBitmap(ctx, u) }
        bmp = b
        if (b == null) err = "图片读取失败"
    }

    // 接收外部应用分享进来的图片
    val shared = com.umiocr.mobile.ShareImage.uri.value
    LaunchedEffect(shared) {
        if (shared != null) {
            com.umiocr.mobile.ShareImage.uri.value = null
            pending = shared
        }
    }

    fun launchCamera() {
        try {
            val f = File(ctx.cacheDir, "cap_${System.currentTimeMillis()}.jpg")
            val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
            camUri = u
            camera.launch(u)
        } catch (e: Throwable) {
            android.util.Log.e("UmiCamera", "launch ACTION_IMAGE_CAPTURE failed", e)
            val msg = when (e) {
                is android.content.ActivityNotFoundException -> "没有可用的相机应用，请改用相册选择"
                is SecurityException -> "相机启动被系统拒绝，请改用相册选择"
                else -> "相机启动失败，请改用相册选择"
            }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun runOcr() {
        val b = bmp ?: return
        if (busy) return
        busy = true; err = null
        scope.launch {
            try {
                val r: OcrResult = withContext(Dispatchers.Default) {
                    state.engine.recognize(b, state.layoutMode)
                }
                state.markReady()
                text = r.text
                stat = "${r.blocks.size} 行 · ${r.text.length} 字 · ${r.elapsedMs} ms · ${r.width}×${r.height}"
                if (state.saveHistory && r.text.isNotBlank()) state.history.add(r.text, state.layoutMode.label)
                if (r.text.isBlank()) err = "未识别到文字，可尝试更换图片或调整排版模式"
            } catch (e: Throwable) {
                err = "识别失败：${e.message ?: e.javaClass.simpleName}"
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                Modifier.fillMaxWidth().height(260.dp),
                contentAlignment = Alignment.Center
            ) {
                val b = bmp
                if (b != null) {
                    Image(
                        bitmap = b.asImageBitmap(),
                        contentDescription = "预览",
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Outlined.TextFields, null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "选择图片开始识别",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (busy) {
                    Box(
                        Modifier.fillMaxSize().background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(36.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("识别中…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { openGallery() },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("相册")
            }
            OutlinedButton(
                onClick = { requireCamera { launchCamera() } },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("拍照")
            }
            Button(
                onClick = { runOcr() },
                enabled = bmp != null && !busy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Text("识别")
            }
        }

        if (err != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                err!!,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        if (text.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("识别结果", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                stat?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().height(260.dp),
                textStyle = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("复制")
                }
                OutlinedButton(
                    onClick = {
                        val name = "umi_${System.currentTimeMillis()}.txt"
                        val msg = ImgUtil.exportTxt(ctx, name, text)
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.SaveAlt, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("保存")
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(
            "引擎：PP-OCRv4 离线推理 · 排版：${state.layoutMode.label}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Power By 南海电子物证",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.outline
        )
        Spacer(Modifier.height(16.dp))
    }
}
