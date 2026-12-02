package com.umiocr.mobile

import android.net.Uri
import androidx.compose.runtime.mutableStateOf

/** 接收其他应用「分享图片」传过来的 Uri */
object ShareImage {
    val uri = mutableStateOf<Uri?>(null)
}
