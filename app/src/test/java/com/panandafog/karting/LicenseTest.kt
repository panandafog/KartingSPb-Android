package com.panandafog.karting

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Test

class LicenseTest {
    @Test fun scanBothFormats() {
        for (text in listOf(
            """https://smstim.in?["pitstoppremium","CODE1234"]""",
            "https://smstim.in?%5B%22pitstoppremium%22,%22code1234%22%5D",
            "KartingSPb:login:1:pitstoppremium:code1234"
        )) {
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400)
            val pixels = IntArray(400 * 400) { if (matrix[it % 400, it / 400]) 0xff000000.toInt() else -1 }
            val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(400, 400, pixels)))
            val license = checkNotNull(License.parse(QRCodeReader().decode(image).text, "premium"))
            check(license.code == "code1234" && license.venue == "pitstoppremium")
        }
    }

    @Test fun rejectUnrelatedData() {
        check(License.parse("KartingSPb:login:1:premium:sample11", "drive") == null)
        check(License.parse("KartingSPb:login:1:premium:sample\u000011", "premium") == null)
        for (text in listOf("https://example.com", "KartingSPb:login:1:test:code1234:extra",
            "KartingSPb:login:1:test:someone@example.org", "https://smstim.in?%INVALID",
            """https://smstim.in?["club",12345678]""", """https://smstim.in?["club","code1234","more"]""")) {
            check(License.parse(text, "premium") == null)
        }
    }
}
