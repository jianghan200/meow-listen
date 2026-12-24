package com.android.musicplayer.presentation.tv

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** 本地离线生成二维码，电视扫码绑定不依赖第三方图片服务。 */
object QrCodeGenerator {

    fun generate(
        content: String,
        sizePx: Int,
        foreground: Int = Color.BLACK,
        background: Int = Color.WHITE
    ): Bitmap {
        val safeSize = sizePx.coerceIn(64, 2048)
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
        )
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            safeSize,
            safeSize,
            hints
        )
        val pixels = IntArray(safeSize * safeSize)
        for (y in 0 until safeSize) {
            val rowOffset = y * safeSize
            for (x in 0 until safeSize) {
                pixels[rowOffset + x] = if (matrix[x, y]) foreground else background
            }
        }
        return Bitmap.createBitmap(pixels, safeSize, safeSize, Bitmap.Config.ARGB_8888)
    }
}
