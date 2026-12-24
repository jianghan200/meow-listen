package com.android.musicplayer.presentation.tv

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class QrCodeGeneratorTest {

    @Test
    fun generate_producesSquareBitmapWithDarkAndLightModules() {
        val bitmap = QrCodeGenerator.generate(
            "https://api.example.test/oauth/baidu/start?session=session-1",
            240
        )

        assertEquals(240, bitmap.width)
        assertEquals(240, bitmap.height)
        var dark = 0
        var light = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (pixel == Color.BLACK) dark++ else if (pixel == Color.WHITE) light++
            }
        }
        assertTrue("QR should contain dark modules", dark > 500)
        assertTrue("QR should contain light modules", light > 500)
        assertEquals(Color.WHITE, bitmap.getPixel(0, 0))
    }

    @Test
    fun generate_isDeterministicAndWorksWithUnicodeContent() {
        val first = QrCodeGenerator.generate("猫听听绑定：https://example.test/a", 160)
        val second = QrCodeGenerator.generate("猫听听绑定：https://example.test/a", 160)

        for (y in 0 until first.height step 7) {
            for (x in 0 until first.width step 7) {
                assertEquals(first.getPixel(x, y), second.getPixel(x, y))
            }
        }
    }
}
