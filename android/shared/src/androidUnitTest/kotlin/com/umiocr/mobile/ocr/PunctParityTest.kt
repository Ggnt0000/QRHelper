package com.umiocr.mobile.ocr

import org.junit.Test
import java.io.File

/**
 * 校验 Tbpu 的 isPunct 重写（Character.getType → 码点范围）与 JVM 原语义的差异。
 *
 * 这个测试不是"必须零差异"，而是要把差异量化出来：
 * 共享层要同时服务 Android 与 iOS，标点判定的偏差会直接体现为排版时多/少一个空格，
 * 所以差异必须是可解释的，而不是未知的。
 */
class PunctParityTest {

    private fun jvmIsPunct(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
        Character.START_PUNCTUATION, Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }

    @Test
    fun compareWithJvmCharacterType() {
        val onlyJvm = ArrayList<String>()
        val onlyNew = ArrayList<String>()
        val total = StringBuilder()

        for (cp in 0..0xFFFF) {
            if (cp in 0xD800..0xDFFF) continue // 代理区，无对应字符
            val c = cp.toChar()
            if (Character.getType(c) == Character.UNASSIGNED.toInt()) continue
            val a = jvmIsPunct(c)
            val b = Tbpu.isPunct(c)
            if (a == b) continue
            val entry = "U+%04X '%s' jvm=%s new=%s".format(cp, c, a, b)
            if (a) onlyJvm.add(entry) else onlyNew.add(entry)
        }

        total.appendLine("=== JVM 认为是标点、新实现不是（${onlyJvm.size}）===")
        onlyJvm.forEach { total.appendLine(it) }
        total.appendLine()
        total.appendLine("=== 新实现认为是标点、JVM 不是（${onlyNew.size}）===")
        onlyNew.forEach { total.appendLine(it) }

        File("build/punct-parity.txt").apply { parentFile?.mkdirs() }.writeText(total.toString())

        // 硬性要求：ASCII 全部一致（英文排版最敏感的区域）
        for (cp in 0x20..0x7E) {
            val c = cp.toChar()
            assert(jvmIsPunct(c) == Tbpu.isPunct(c)) { "ASCII 区不一致: $c" }
        }
        // 硬性要求：中文常用标点一致
        val cjk = "、。〃〈〉《》「」『』【】〔〕〖〗〜…—－（）！？；：，．／＼＂＇｛｝［］"
        for (c in cjk) {
            assert(jvmIsPunct(c) == Tbpu.isPunct(c)) { "中文标点不一致: $c" }
        }
    }
}
