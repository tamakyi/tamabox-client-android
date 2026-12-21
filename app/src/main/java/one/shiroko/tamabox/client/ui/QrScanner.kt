package one.shiroko.tamabox.client.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 扫码打开提问箱：CameraX 预览 + ZXing 本地解码（不依赖 Google Play Services）。
 * 识别到内容后回调 onScanned，由控制器判断是否为提问箱链接并跳转。
 */
@Composable
fun QrScannerScreen(onScanned: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
    }
    BackHandler { onClose() }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraQrPreview(onScanned = onScanned)
            // 取景框
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(240.dp)
                    .border(2.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(14.dp)),
            )
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("需要相机权限才能扫码", color = Color.White, fontWeight = FontWeight.Medium)
                Text(
                    "用于扫描提问箱二维码或题目链接，不会上传或保存相机画面。",
                    color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("授予相机权限") }
                TextButton(onClick = {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    } catch (_: Exception) {
                        // 系统设置页不可用时忽略
                    }
                }) { Text("打开应用设置", color = Color.White) }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("关闭", color = Color.White) }
            Text(
                "扫码打开提问箱",
                color = Color.White,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "对准提问箱二维码或题目链接",
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp),
        )
    }
}

@Composable
private fun CameraQrPreview(onScanned: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val delivered = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    DisposableEffect(Unit) {
        val executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        val listener = Runnable {
            try {
                provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                var lastTry = 0L
                analysis.setAnalyzer(executor) { image ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastTry >= 220) {
                            lastTry = now
                            val text = decodeQr(image)
                            if (!text.isNullOrBlank() && delivered.compareAndSet(false, true)) {
                                mainHandler.post { onScanned(text) }
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
                provider?.unbindAll()
                provider?.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (_: Exception) {
                // 相机初始化失败（权限变更/被系统占用等），页面仍可通过关闭按钮退出
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            try {
                provider?.unbindAll()
            } catch (_: Exception) {
                // 页面销毁时相机可能已释放，忽略
            }
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun decodeQr(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val buffer = plane.buffer.duplicate()
    val rowStride = plane.rowStride
    val luma = ByteArray(width * height)
    for (y in 0 until height) {
        val pos = y * rowStride
        if (pos >= buffer.limit()) break
        buffer.position(pos)
        val len = minOf(width, buffer.remaining())
        buffer.get(luma, y * width, len)
    }
    return QrDecoder.decodeLuma(luma, width, height, image.imageInfo.rotationDegrees)
}

/** 纯 JVM 的二维码灰度解码（便于单测）；rotateLuma 同时供相机帧旋转使用。 */
internal object QrDecoder {
    data class Luma(val data: ByteArray, val width: Int, val height: Int)

    fun decodeLuma(data: ByteArray, width: Int, height: Int, rotationDegrees: Int): String? {
        if (width <= 0 || height <= 0 || data.size < width * height) return null
        val rotated = rotateLuma(data, width, height, rotationDegrees)
        val source = PlanarYUVLuminanceSource(
            rotated.data, rotated.width, rotated.height,
            0, 0, rotated.width, rotated.height, false,
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
        val reader = MultiFormatReader()
        reader.setHints(hints)
        return try {
            reader.decodeWithState(bitmap).text
        } catch (e: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    fun rotateLuma(src: ByteArray, w: Int, h: Int, degrees: Int): Luma {
        return when (degrees) {
            90 -> {
                val dst = ByteArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val nx = h - 1 - y
                        val ny = x
                        dst[ny * h + nx] = src[y * w + x]
                    }
                }
                Luma(dst, h, w)
            }
            180 -> {
                val dst = ByteArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        dst[(h - 1 - y) * w + (w - 1 - x)] = src[y * w + x]
                    }
                }
                Luma(dst, w, h)
            }
            270 -> {
                val dst = ByteArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val nx = y
                        val ny = w - 1 - x
                        dst[ny * h + nx] = src[y * w + x]
                    }
                }
                Luma(dst, h, w)
            }
            else -> Luma(src, w, h)
        }
    }
}
