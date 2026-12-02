package com.umiocr.mobile

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.umiocr.mobile.ocr.Tbpu
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在真机/模拟器的 ART 上对比 `Character.getType()` 与共享层数据表。
 *
 * 表是用 JDK 21 的字符数据生成的，而 Android 的 Character 来自 ICU，Unicode 版本可能不同。
 * 这个测试用来确认"设备上的原语义"与"新表"是否等价，避免排版出现无法解释的空格差异。
 */
@RunWith(AndroidJUnit4::class)
class PunctDeviceParityTest {

    private val TAG = "PUNCTTEST"

    private fun jvmIsPunct(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
        Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }

    @Test
    fun compareOnDevice() {
        // internal 成员在 JVM 上会被加上模块后缀（isPunct$shared_debug），不能按原名查找
        val m = Tbpu::class.java.declaredMethods.firstOrNull {
            it.name == "isPunct" || it.name.startsWith("isPunct$")
        } ?: error("未找到 isPunct 方法: " + Tbpu::class.java.declaredMethods.joinToString { it.name })
        m.isAccessible = true

        var diff = 0
        var checked = 0
        for (cp in 0..0xFFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val c = cp.toChar()
            if (Character.getType(c) == Character.UNASSIGNED.toInt()) continue
            checked++
            val a = jvmIsPunct(c)
            val b = m.invoke(Tbpu, c) as Boolean
            if (a != b) {
                diff++
                if (diff <= 15) Log.i(TAG, "DIFF U+%04X jvm=%s new=%s".format(cp, a, b))
            }
        }
        Log.i(TAG, "checked=$checked diff=$diff unicode=${System.getProperty("java.version")}")
    }
}
