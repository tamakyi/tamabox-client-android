package one.shiroko.tamabox.client.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrDecoderTest {
    private fun qrLuma(text: String, size: Int = 360): Pair<ByteArray, Int> {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            size,
            size,
            mapOf(EncodeHintType.MARGIN to 2),
        )
        val w = matrix.width
        val h = matrix.height
        val data = ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (matrix.get(x, y)) 0.toByte() else 255.toByte()
        }
        return data to w
    }

    @Test
    fun decodesUprightQr() {
        val url = "http://127.0.0.1:5877/_/at97818965"
        val (data, w) = qrLuma(url)
        assertEquals(url, QrDecoder.decodeLuma(data, w, w, 0))
    }

    @Test
    fun decodesRotatedCameraFrames() {
        val url = "https://box.example.org/_/demo/42?t=secret"
        val (upright, w) = qrLuma(url)
        for (d in listOf(90, 180, 270)) {
            // 相机帧相对正向旋转了 360-d 度（逆时针 d 度），解码时按 rotationDegrees=d 转回。
            val frame = QrDecoder.rotateLuma(upright, w, w, (360 - d) % 360)
            assertEquals("rotation=$d", url, QrDecoder.decodeLuma(frame.data, frame.width, frame.height, d))
        }
    }

    @Test
    fun returnsNullForGarbage() {
        val blank = ByteArray(64 * 64) { 255.toByte() }
        assertNull(QrDecoder.decodeLuma(blank, 64, 64, 0))
        assertNull(QrDecoder.decodeLuma(ByteArray(0), 0, 0, 0))
    }
}
