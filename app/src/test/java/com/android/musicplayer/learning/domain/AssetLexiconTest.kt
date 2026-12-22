package com.android.musicplayer.learning.domain

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AssetLexiconTest {

    @Test
    fun bundledLexiconIncludesChineseMeaningAndEnglishDefinition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lexicon = AssetLexicon(context.assets)
        val apple = lexicon.lookup("apple")
        assertNotNull(apple)
        assertTrue(apple!!.meaningZh.contains("苹果"))
        assertTrue(apple.definitionEn.orEmpty().contains("fruit", ignoreCase = true))

        val running = lexicon.lookup("running")
        assertNotNull(running)
        assertTrue(running!!.definitionEn.orEmpty().isNotBlank())
        assertTrue(lexicon.entries().size >= 6_000)
    }
}
