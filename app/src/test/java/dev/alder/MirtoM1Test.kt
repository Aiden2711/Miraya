package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirtoM1Test {
    private fun stream(title: String, desc: String, url: String = "https://real-debrid.com/d/abc", size: Long = 20_000_000_000L): Stream =
        Stream(title, desc, url, emptyMap(), size, desc.lines().firstOrNull(), null)

    @Test fun cachedOnlyFiltersOutUncachedAndP2p() {
        val rdPlus = stream("[RD+] Torrentio 4k", "Movie.2024.2160p.WEB-DL.DV.HDR.HEVC.mkv")
        val rdBolt = stream("Torrentio [RD⚡]", "Movie.2024.2160p.WEB-DL.HDR10.HEVC.mkv")
        val rdFlash = stream("⚡RD MediaFusion", "Movie.2024.1080p.WEB-DL.HEVC.mkv")
        val rdCheck = stream("AIOStreams [RD]", "✅ Movie.2024.2160p.WEB-DL.mkv")
        val rdWait = stream("[RD⏳] Comet", "Movie.2024.2160p.WEB-DL.mkv")
        val rdDownload = stream("[RD download] Torrentio", "Movie.2024.2160p.WEB-DL.mkv")
        val direct = stream("Direct HTTP", "Movie.2024.1080p.mp4", url = "https://example.com/movie.mp4")
        val p2p = Stream.from(
            JSONObject()
                .put("name", "Torrentio [RD+]")
                .put("description", "Movie.2024.1080p.mkv")
                .put("infoHash", "0123456789abcdef0123456789abcdef01234567"),
            allowTorrents = true,
        )!!

        assertTrue(rdPlus.isCached)
        assertTrue(rdBolt.isCached)
        assertTrue(rdFlash.isCached)
        assertTrue(rdCheck.isCached)
        assertFalse(rdWait.isCached)
        assertFalse(rdDownload.isCached)
        assertFalse(direct.isCached)
        assertFalse(p2p.isCached)

        assertTrue(StreamsResolver.wantedStream(rdPlus, 0, 0L, allowHdr = true, cachedOnly = true))
        assertTrue(StreamsResolver.wantedStream(rdWait, 0, 0L, allowHdr = true, cachedOnly = false))
        assertFalse(StreamsResolver.wantedStream(rdWait, 0, 0L, allowHdr = true, cachedOnly = true))
        assertFalse(StreamsResolver.wantedStream(rdDownload, 0, 0L, allowHdr = true, cachedOnly = true))
        assertFalse(StreamsResolver.wantedStream(direct, 0, 0L, allowHdr = true, cachedOnly = true))
        assertFalse(StreamsResolver.wantedStream(p2p, 0, 0L, allowHdr = true, cachedOnly = true))
    }

    @Test fun dvProfile7RemuxIsDemotedBelowProfile8() {
        val p7Fel = stream("[RD+] Torrentio 4k", "Dune.2024.2160p.UHD.BluRay.REMUX.DV.P7.FEL.HDR10.TrueHD.Atmos.7.1.HEVC.mkv")
        val p7Implicit = stream("[RD+] Torrentio 4k", "Dune.2024.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.Atmos.7.1.HEVC.mkv")
        val p8 = stream("[RD+] Torrentio 4k", "Dune.2024.2160p.UHD.BluRay.REMUX.DV.P8.1.HDR10.TrueHD.Atmos.7.1.HEVC.mkv")
        val webDv = stream("[RD+] Torrentio 4k", "Dune.2024.2160p.WEB-DL.DV.DDP5.1.Atmos.H.265.mkv")

        assertTrue(p7Fel.likelyDolbyVisionProfile7)
        assertTrue(p7Implicit.likelyDolbyVisionProfile7)
        assertFalse(p8.likelyDolbyVisionProfile7)
        assertFalse(webDv.likelyDolbyVisionProfile7)

        val tv = Device(hevc = true, av1 = true, dolbyVision = true, hdr = true, height = 2160)
        val ranked = StreamsResolver.rank(listOf(p7Fel, p7Implicit, p8), tv, 0, null, null, lower = false) { 0 }
        assertEquals(p8, ranked.first())
    }

    @Test fun refreshRateMatcherHandlesExactAndFractionalModes() {
        val fullCinema = listOf(23.976f, 24.000002f, 25.0f, 29.97f, 30.000002f, 50.0f, 59.94f, 60.000004f)
        assertEquals(23.976f, pickBestRefreshRate(fullCinema, 59.94f, 24000f / 1001f))
        assertEquals(24.000002f, pickBestRefreshRate(fullCinema, 59.94f, 24.0f))
        assertNull(pickBestRefreshRate(fullCinema, 23.976f, 24000f / 1001f))
        assertNull(pickBestRefreshRate(fullCinema, 50.0f, 25.0f))

        val intOnly = listOf(24.0f, 30.0f, 50.0f, 60.0f)
        assertEquals(24.0f, pickBestRefreshRate(intOnly, 60.0f, 24000f / 1001f))
        assertEquals(24.0f, pickBestRefreshRate(intOnly, 60.0f, 23.98f))
        assertEquals(30.0f, pickBestRefreshRate(intOnly, 60.0f, 30000f / 1001f))
        assertNull(pickBestRefreshRate(intOnly, 24.0f, 24000f / 1001f))
        assertNull(pickBestRefreshRate(listOf(50.0f, 60.0f), 60.0f, 24000f / 1001f))
    }
}
