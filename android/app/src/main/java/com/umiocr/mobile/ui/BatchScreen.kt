package com.umiocr.mobile.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.umiocr.mobile.util.ImgUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class BatchEntry(
    val uri: Uri,
    val status: Int = 0,
    val text: String = "",
    val ms: Long = 0
)

@Composable
fun BatchScreen(state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val list = remember { mutableStateListOf<BatchEntry>() }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var detail by remember { mutableStateOf<BatchEntry?>(null) }
    var detailIndex by remember { mutableStateOf(1) }

    val openGallery = rememberMultiImagePicker(30) { uris ->
        list.clear()
        uris.forEach { list.add(BatchEntry(it)) }
    }

    fun runAll() {
        if (running || list.isEmpty()) return
        running = true
        progress = 0
        total = list.size
        scope.launch {
            for (i in list.indices) {
                list[i] = list[i].copy(status = 1)
                val item = list[i]
                try {
                    val b = withContext(Dispatchers.IO) { ImgUtil.loadBitmap(ctx, item.uri) }
                    if (b == null) {
                        list[i] = list[i].copy(status = 3)
                    } else {
                        val r = withContext(Dispatchers.Default) { state.engine.recognize(b, state.layoutMode) }
                        b.recycle()
                        list[i] = list[i].copy(status = 2, text = r.text, ms = r.elapsedMs)
                        if (state.saveHistory && r.text.isNotBlank())
                            state.history.add(r.text, state.layoutMode.label)
                    }
                } catch (e: Throwable) {
                    list[i] = list[i].copy(status = 3)
                }
                progress = i + 1
            }
            running = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { openGallery() },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("选择图片")
            }
            Button(
                onClick = { runAll() },
                enabled = list.isNotEmpty() && !running,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) { Text(if (running) "识别中 $progress/$total" else "开始识别") }
        }

        if (running && total > 0) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress.toFloat() / total.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (list.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "共 ${list.size} 张 · 已完成 ${list.count { it.status == 2 }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        val all = combinedText(list)
                        if (all.isBlank()) {
                            Toast.makeText(ctx, "没有可复制的内容", Toast.LENGTH_SHORT).show()
                        } else {
                            clipboard.setText(AnnotatedString(all))
                            Toast.makeText(ctx, "已复制 ${all.length} 字", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = list.any { it.status == 2 && it.text.isNotBlank() },
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("复制全部")
                }
                TextButton(
                    onClick = {
                        val all = combinedText(list)
                        if (all.isBlank()) {
                            Toast.makeText(ctx, "没有可导出的内容", Toast.LENGTH_SHORT).show()
                        } else {
                            val name = "umi_batch_${System.currentTimeMillis()}.txt"
                            Toast.makeText(ctx, ImgUtil.exportTxt(ctx, name, all), Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = list.any { it.status == 2 && it.text.isNotBlank() },
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Outlined.SaveAlt, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("导出")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "点击任意一条可查看全文，长按文字可选取部分内容",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.height(4.dp))
        }

        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(list) { idx, e ->
                val openable = e.status == 2 && e.text.isNotBlank()
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .then(
                            if (openable) Modifier.clickable {
                                detail = e
                                detailIndex = idx + 1
                            } else Modifier
                        ),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "第 ${idx + 1} 张",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            when (e.status) {
                                0 -> Text("待识别", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                1 -> Text("识别中…", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                                2 -> Text(
                                    if (e.text.isBlank()) "（无文字）" else e.text.take(60).replace("\n", " "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                                else -> Text("读取或识别失败", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            if (e.status == 2 && e.text.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${e.text.length} 字 · ${e.ms} ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                        Spacer(Modifier.size(8.dp))
                        when {
                            e.status == 1 -> CircularProgressIndicator(
                                Modifier.size(20.dp), strokeWidth = 2.dp
                            )
                            e.status == 2 && e.text.isNotBlank() -> IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(e.text))
                                    Toast.makeText(ctx, "已复制第 ${idx + 1} 张的文本", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.ContentCopy, "复制",
                                    Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            e.status == 2 -> Icon(
                                Icons.Outlined.CheckCircle, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            e.status == 3 -> Icon(
                                Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    detail?.let { rec ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text("第 $detailIndex 张 · ${rec.text.length} 字") },
            text = {
                Column(
                    Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(rec.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(rec.text))
                    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("复制全文")
                }
            },
            dismissButton = {
                TextButton(onClick = { detail = null }) { Text("关闭") }
            }
        )
    }
}

/** 把所有已完成的识别结果拼成一段文本，供「复制全部」与「导出」共用 */
private fun combinedText(list: List<BatchEntry>): String {
    val sb = StringBuilder()
    list.forEachIndexed { idx, e ->
        if (e.text.isNotBlank()) {
            sb.append("===== 第 ${idx + 1} 张 =====\n").append(e.text).append("\n\n")
        }
    }
    return sb.toString().trimEnd()
}
