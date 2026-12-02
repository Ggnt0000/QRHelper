package com.umiocr.mobile.ui

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

private const val TAG = "UmiPicker"

/**
 * 图片选择统一走 ACTION_GET_CONTENT，而不是 androidx 的 PickVisualMedia。
 *
 * 原因：PickVisualMedia 优先拉起 Android 13+ 的 MediaStore.ACTION_PICK_IMAGES。
 * 部分国产 ROM（华为/荣耀等）会满足 androidx 的版本探测、但并未真正注册该 Activity，
 * 拉起时直接抛 ActivityNotFoundException，表现为「点了相册没反应」或闪退。
 *
 * ACTION_GET_CONTENT 从 Android 1.5 就存在，所有 ROM 都实现；而在 Android 14+ 上，
 * 系统会自动把它重定向到新的系统相册选择器，因此不必担心体验落后。
 */
@Composable
fun rememberSingleImagePicker(onPick: (Uri) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) onPick(it)
    }
    return remember {
        {
            try {
                launcher.launch("image/*")
            } catch (e: Throwable) {
                Log.e(TAG, "拉起图片选择器失败", e)
                Toast.makeText(
                    ctx, "无法打开相册，请确认系统「图库」或「文件管理」已启用",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

/** 多选：同上，另外附带 EXTRA_ALLOW_MULTIPLE（新系统会自动升级为相册多选） */
@Composable
fun rememberMultiImagePicker(max: Int, onPick: (List<Uri>) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { if (it.isNotEmpty()) onPick(it.take(max)) }

    return remember {
        {
            try {
                launcher.launch("image/*")
            } catch (e: Throwable) {
                Log.e(TAG, "拉起图片多选器失败", e)
                Toast.makeText(
                    ctx, "无法打开相册，请确认系统「图库」或「文件管理」已启用",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
