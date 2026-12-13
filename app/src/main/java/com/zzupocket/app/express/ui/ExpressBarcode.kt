package com.zzupocket.app.express.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitArray
import com.google.zxing.common.BitMatrix
import com.google.zxing.oned.Code128Writer
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 条码 / 二维码渲染（原 MaShangQu `BarcodeRenderer` 的等价实现）。
 *
 * 性能策略与上游一致：
 * 1. BitMatrix → IntArray → setPixels 单次批量写入（避免逐像素 JNI，主线程零阻塞）；
 * 2. LruCache 按「内容+尺寸」缓存，同码不重画；
 * 3. 组合期只读缓存，未命中先用占位，后台线程渲染完成后自动上屏。
 */
object ExpressBarcodeRenderer {

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** CODE128 条码（取件码/身份码通用） */
    fun code128(content: String, width: Int = 1000, height: Int = 300): Bitmap? =
        render("128|$content|$width|$height") {
            Code128Writer().encode(
                content,
                BarcodeFormat.CODE_128,
                width,
                height,
                mapOf(EncodeHintType.MARGIN to 10),
            )
        }

    /** QR 二维码（拼多多扫码登录等） */
    fun qr(content: String, size: Int = 720): Bitmap? =
        render("qr|$content|$size") {
            QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                size,
                size,
                mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"),
            )
        }

    fun cachedCode128(content: String, width: Int, height: Int): Bitmap? =
        cache.get("128|$content|$width|$height")

    fun cachedQr(content: String, size: Int): Bitmap? = cache.get("qr|$content|$size")

    /** 同步渲染（只应在后台线程调用） */
    fun render(key: String, encode: () -> BitMatrix): Bitmap? {
        cache.get(key)?.let { return it }
        return try {
            val matrix = encode()
            val w = matrix.width
            val h = matrix.height
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            val row = BitArray(w)
            val pixels = IntArray(w * h)
            var idx = 0
            for (y in 0 until h) {
                matrix.getRow(y, row)
                for (x in 0 until w) {
                    pixels[idx++] = if (row.get(x)) {
                        android.graphics.Color.BLACK
                    } else {
                        android.graphics.Color.WHITE
                    }
                }
            }
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            cache.put(key, bmp)
            bmp
        } catch (e: Exception) {
            null
        }
    }
}

/** CODE128 条码组件（取件码大字下方备用，可选展示） */
@Composable
fun ExpressBarcodeImage(
    content: String,
    modifier: Modifier = Modifier,
    width: Int = 1000,
    height: Int = 300,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val key = "128|$content|$width|$height"
    var bmp by remember(key) { mutableStateOf(ExpressBarcodeRenderer.cachedCode128(content, width, height)) }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (bmp == null) {
            val rendered = withContext(Dispatchers.Default) {
                ExpressBarcodeRenderer.code128(content, width, height)
            }
            if (rendered != null) bmp = rendered else failed = true
        }
    }
    val image = bmp?.asImageBitmap()
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (failed) {
                Text("条码渲染失败", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** QR 二维码组件（扫码登录弹窗） */
@Composable
fun ExpressQrImage(
    content: String,
    modifier: Modifier = Modifier,
    size: Int = 720,
    contentDescription: String? = null,
) {
    val key = "qr|$content|$size"
    var bmp by remember(key) { mutableStateOf(ExpressBarcodeRenderer.cachedQr(content, size)) }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (bmp == null) {
            val rendered = withContext(Dispatchers.Default) { ExpressBarcodeRenderer.qr(content, size) }
            if (rendered != null) bmp = rendered else failed = true
        }
    }
    val image = bmp?.asImageBitmap()
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (failed) {
                Text("二维码生成失败", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
