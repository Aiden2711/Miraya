package dev.alder

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class MirtoM3Test {
    private fun naiveBoxBlur(src: IntArray, w: Int, h: Int, r: Int = 2, passes: Int = 2): IntArray {
        var a = src.copyOf()
        var b = IntArray(a.size)
        val c = 2 * r + 1
        repeat(passes) {
            for (horizontal in listOf(true, false)) {
                val n = if (horizontal) w else h
                val lines = if (horizontal) h else w
                val step = if (horizontal) 1 else w
                val lineStep = if (horizontal) w else 1
                for (l in 0 until lines) for (i in 0 until n) {
                    var red = 0; var green = 0; var blue = 0
                    for (k in -r..r) {
                        val p = a[l * lineStep + (i + k).coerceIn(0, n - 1) * step]
                        red += p shr 16 and 255; green += p shr 8 and 255; blue += p and 255
                    }
                    b[l * lineStep + i * step] = (255 shl 24) or (red / c shl 16) or (green / c shl 8) or (blue / c)
                }
                val t = a; a = b; b = t
            }
        }
        return a
    }

    private fun sample(w: Int, h: Int) = IntArray(w * h) { idx ->
        val x = idx % w
        val y = idx / w
        val r = (x * 255) / w.coerceAtLeast(1)
        val g = (y * 255) / h.coerceAtLeast(1)
        val b = (x xor y) and 255
        (255 shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test fun slidingBoxBlurIsBitExactWithNaiveReference() {
        for ((w, h) in listOf(64 to 36, 17 to 13, 1 to 1, 1 to 10, 10 to 1, 2 to 2)) {
            val img = sample(w, h)
            assertArrayEquals("Mismatch for ${w}x$h", naiveBoxBlur(img, w, h), boxBlurPixels(img, w, h))
        }
    }
}
