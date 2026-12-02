package com.umiocr.mobile.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.umiocr.mobile.util.ImgUtil
import com.umiocr.mobile.util.QrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun QrScreen(state: AppState) {
    var tab by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<String?>(null) }
    val requireCamera = rememberCameraGate()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("识别") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("生成") })
            }
            if (tab == 0) {
                QrDecode(
                    scanned = scanned,
                    onScannedConsumed = { scanned = null },
                    onScan = { requireCamera { scanning = true } }
                )
            } else {
                QrEncode()
            }
        }

        if (scanning) {
            QrScannerDialog(
                onResult = { text ->
                    scanning = false
                    scanned = text
                },
                onClose = { scanning = false }
            )
        }
    }
}

@Composable
private fun QrDecode(scanned: String?, onScannedConsumed: () -> Unit, onScan: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var results by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }

    // 扫码结果回填
    LaunchedEffect(scanned) {
        if (scanned != null) {
            results = listOf(scanned) + results.filter { it != scanned }
            tip = null
            onScannedConsumed()
        }
    }

    val openGallery = rememberSingleImagePicker { uri ->
        busy = true; tip = null; results = emptyList()
        scope.launch {
            val b = withContext(Dispatchers.IO) { ImgUtil.loadBitmap(ctx, uri) }
            if (b == null) {
                tip = "图片读取失败"
            } else {
                preview = b
                val r = withContext(Dispatchers.Default) { QrCode.decodeAll(b) }
                results = r
                if (r.isEmpty()) tip = "未识别到二维码 / 条码（圆形小程序码无法离线识别）"
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Button(
            onClick = onScan,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 14.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text("扫码识别（相机）")
        }
        Spacer(Modifier.height(12.dp))

        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                val p = preview
                if (p != null) {
                    Image(
                        bitmap = p.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        contentScale = ContentScale.Fit
                    )
                } else if (busy) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                } else {
                    Text("选择含二维码的图片", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { openGallery() },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("选择图片")
        }

        tip?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (results.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("识别结果", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            results.forEachIndexed { i, s ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(s))
                                Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("复制")
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun QrEncode() {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("要生成二维码的文本 / 链接") },
            modifier = Modifier.fillMaxWidth().height(120.dp)
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val b = QrCode.encode(input.trim(), 720)
                    bmp = b
                    err = if (b == null) "生成失败：内容为空" else null
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) { Text("生成") }
            OutlinedButton(
                onClick = { input = ""; bmp = null; err = null },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) { Text("清空") }
        }

        err?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        val b = bmp
        if (b != null) {
            Spacer(Modifier.height(20.dp))
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White)
            ) {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = b.asImageBitmap(),
                        contentDescription = "二维码",
                        modifier = Modifier.size(260.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        val name = "qr_${System.currentTimeMillis()}.png"
                        Toast.makeText(ctx, ImgUtil.exportPng(ctx, b, name), Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) { Text("保存二维码到相册") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
