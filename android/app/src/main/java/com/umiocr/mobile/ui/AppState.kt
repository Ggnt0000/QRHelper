package com.umiocr.mobile.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.umiocr.mobile.data.HistoryStore
import com.umiocr.mobile.ocr.LayoutMode
import com.umiocr.mobile.ocr.OcrEngine

private val UmiColors = lightColorScheme(
    primary = Color(0xFF0F6E56),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9FE1CB),
    onPrimaryContainer = Color(0xFF04342C),
    secondary = Color(0xFF185FA5),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFB5D4F4),
    onSecondaryContainer = Color(0xFF042C53),
    background = Color(0xFFF7F7F5),
    onBackground = Color(0xFF2C2C2A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF2C2C2A),
    surfaceVariant = Color(0xFFF1EFE8),
    onSurfaceVariant = Color(0xFF5F5E5A),
    outline = Color(0xFFB4B2A9),
    error = Color(0xFFA32D2D)
)

@Composable
fun UmiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = UmiColors, content = content)
}

class AppState(ctx: Context) {
    val engine = OcrEngine(ctx)
    val history = HistoryStore(ctx)
    private val prefs = ctx.getSharedPreferences("umi_ocr", Context.MODE_PRIVATE)

    var layoutMode by mutableStateOf(
        LayoutMode.entries.getOrElse(prefs.getInt("mode", 1)) { LayoutMode.SINGLE_PARA }
    )
        private set

    var saveHistory by mutableStateOf(prefs.getBoolean("save_history", true))
        private set

    var engineReady by mutableStateOf(false)
        private set

    fun setMode(m: LayoutMode) {
        layoutMode = m
        prefs.edit().putInt("mode", m.ordinal).apply()
    }

    fun updateSaveHistory(v: Boolean) {
        saveHistory = v
        prefs.edit().putBoolean("save_history", v).apply()
    }

    fun markReady() { engineReady = true }
}
