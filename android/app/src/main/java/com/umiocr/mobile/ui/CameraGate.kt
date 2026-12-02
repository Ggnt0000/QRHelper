package com.umiocr.mobile.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

fun hasCameraPermission(ctx: Context): Boolean =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

/**
 * 相机权限门。
 *
 * manifest 里声明了 CAMERA（扫码用 CameraX 需要），而一旦声明，未授权时系统连
 * ACTION_IMAGE_CAPTURE 都会拒绝。所以识别页的「拍照」和二维码页的「扫码」都必须先过这里：
 * 已授权直接执行，未授权先弹授权框，授权成功后继续。
 */
@Composable
fun rememberCameraGate(): (action: () -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pending
        pending = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(ctx, "未授予相机权限，无法使用相机", Toast.LENGTH_SHORT).show()
        }
    }

    return remember {
        { action: () -> Unit ->
            if (hasCameraPermission(ctx)) {
                action()
            } else {
                pending = action
                launcher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}
