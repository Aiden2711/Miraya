package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferSizeTest {
    private val mb = 1024L * 1024

    @Test fun smallHeapGets48Mb() {
        assertEquals((48 * mb).toInt(), bufferBytesFor(192 * mb))
        assertEquals((48 * mb).toInt(), bufferBytesFor(256 * mb))
    }

    @Test fun fireTvAndLargeHeapsGet64Mb() {
        assertEquals((64 * mb).toInt(), bufferBytesFor(384 * mb))
        assertEquals((64 * mb).toInt(), bufferBytesFor(512 * mb))
    }
}
