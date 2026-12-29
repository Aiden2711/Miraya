package dev.alder

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirtoM2Test {
    private fun audioFormat(mime: String) = Format.Builder().setSampleMimeType(mime).setChannelCount(8).build()

    @Test fun dtsHdDecodesToPcmOnlyOnFireTv() {
        val dtsHd = audioFormat(MimeTypes.AUDIO_DTS_HD)
        val dtsX = audioFormat(MimeTypes.AUDIO_DTS_X)
        val trueHd = audioFormat(MimeTypes.AUDIO_TRUEHD)
        val eac3Joc = audioFormat(MimeTypes.AUDIO_E_AC3_JOC)
        val ac3 = audioFormat(MimeTypes.AUDIO_AC3)
        val dtsCore = audioFormat(MimeTypes.AUDIO_DTS)

        assertTrue(shouldDecodeToPcm(dtsHd, decodeDtsHd = true))
        assertTrue(shouldDecodeToPcm(dtsX, decodeDtsHd = true))
        assertFalse(shouldDecodeToPcm(trueHd, decodeDtsHd = true))
        assertFalse(shouldDecodeToPcm(eac3Joc, decodeDtsHd = true))
        assertFalse(shouldDecodeToPcm(ac3, decodeDtsHd = true))
        assertFalse(shouldDecodeToPcm(dtsCore, decodeDtsHd = true))

        assertFalse(shouldDecodeToPcm(dtsHd, decodeDtsHd = false))
        assertFalse(shouldDecodeToPcm(dtsX, decodeDtsHd = false))
        assertFalse(shouldDecodeToPcm(trueHd, decodeDtsHd = false))
    }

    @Test fun watchNextDisabledOnAmazonFireTv() {
        assertFalse(WatchNext.isWatchNextSupported("Amazon"))
        assertFalse(WatchNext.isWatchNextSupported("amazon"))
        assertTrue(WatchNext.isWatchNextSupported("Google"))
        assertTrue(WatchNext.isWatchNextSupported(null))
    }
}
