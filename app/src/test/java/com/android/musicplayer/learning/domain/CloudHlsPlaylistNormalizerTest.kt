package com.android.musicplayer.learning.domain

import org.junit.Assert.assertTrue
import org.junit.Test

class CloudHlsPlaylistNormalizerTest {

    @Test
    fun resolvesRelativeSegmentAndKeyUrisAgainstRequestUrl() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:4,
            seg-1.ts
            #EXTINF:4,
            /cdn/seg-2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val normalized = CloudHlsPlaylistNormalizer.normalize(
            playlist,
            "https://pan.baidu.com/rest/2.0/xpan/file?method=streaming&access_token=tok"
        )
        assertTrue(normalized.contains("""URI="https://pan.baidu.com/rest/2.0/xpan/key.bin?access_token=tok""""))
        assertTrue(normalized.contains("https://pan.baidu.com/rest/2.0/xpan/seg-1.ts?access_token=tok"))
        assertTrue(normalized.contains("https://pan.baidu.com/cdn/seg-2.ts?access_token=tok"))
        assertTrue(normalized.contains("#EXT-X-ENDLIST"))
    }

    @Test
    fun keepsAbsoluteHttpsSegmentUrlsUnchanged() {
        val playlist = "#EXTM3U\n#EXTINF:4,\nhttps://cdn.example.com/a.ts?sign=xyz\n#EXT-X-ENDLIST"
        val normalized = CloudHlsPlaylistNormalizer.normalize(
            playlist,
            "https://pan.baidu.com/rest/2.0/xpan/file?access_token=tok"
        )
        assertTrue(normalized.contains("https://cdn.example.com/a.ts?sign=xyz"))
    }
}
