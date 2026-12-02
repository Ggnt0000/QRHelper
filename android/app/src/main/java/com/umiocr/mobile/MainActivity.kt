package com.umiocr.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.umiocr.mobile.ui.AppRoot
import com.umiocr.mobile.ui.UmiTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        grabShare(intent)
        setContent {
            UmiTheme { AppRoot() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        grabShare(intent)
    }

    /** 支持从相册/文件管理器/其他应用「分享」图片到本应用直接识别 */
    private fun grabShare(i: Intent?) {
        if (i == null || i.action != Intent.ACTION_SEND) return
        val u: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            i.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (u != null) ShareImage.uri.value = u
    }
}
