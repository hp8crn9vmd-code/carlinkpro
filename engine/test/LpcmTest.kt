// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.io.ByteArrayOutputStream
import org.aionlink.projection.*
import org.junit.Assert.*
import org.junit.Test

class LpcmTest {
    @Test fun demuxFragmentedStereoAndVerifyTiming() {
        val units = mutableListOf<ByteArrayOutputStream>()
        var descriptor = false
        val mux = TsRtpStreamer({ rtp ->
            for (p in 12 until rtp.size step 188) {
                val pid = (rtp[p+1].toInt() and 31) * 256 + (rtp[p+2].toInt() and 255)
                when (pid) {
                    0x100 -> {
                        val start = p + 5
                        val len = 3 + (rtp[start+2].toInt() and 255)
                        val table = rtp.copyOfRange(start, start + len)
                        assertEquals(0, TsRtpStreamer.crc32Mpeg(table, 0, table.size))
                        assertArrayEquals(byteArrayOf(-125, -15, 0, -16, 4, -125, 2, 70, 47),
                            table.copyOfRange(len - 13, len - 4))
                        descriptor = true
                    }
                    0x1100 -> {
                        if (rtp[p+1].toInt() and 64 != 0) units.add(ByteArrayOutputStream())
                        val offset = if (rtp[p+3].toInt() and 32 == 0) 4 else 5 + (rtp[p+4].toInt() and 255)
                        units.last().write(rtp, p + offset, 188 - offset)
                    }
                }
            }
        }, lpcm = true)
        val source = ByteArray(1920 * 100) { (it * 19).toByte() }
        mux.onAccessUnit(byteArrayOf(0,0,1,0x65), 0, true)
        var pos = 0
        while (pos < source.size) {
            val end = minOf(source.size, pos + 4100)
            mux.onPcm16Le(source.copyOfRange(pos, end), pos * 250000L / 48000)
            pos = end
        }
        assertTrue(descriptor)
        assertEquals(100, units.size)
        units.forEachIndexed { index, bytes ->
            val pes = bytes.toByteArray()
            assertEquals(1938, pes.size)
            assertArrayEquals(byteArrayOf(0,0,1,-67,7,-116), pes.copyOf(6))
            assertArrayEquals(byteArrayOf(-96,6,0,17), pes.copyOfRange(14,18))
            val pts = ((pes[9].toLong() and 14) shl 29) or ((pes[10].toLong() and 255) shl 22) or
                ((pes[11].toLong() and 254) shl 14) or ((pes[12].toLong() and 255) shl 7) or
                ((pes[13].toLong() and 254) shr 1)
            assertTrue(pts in (8999L + index*900)..(9000L + index*900))
            val restored = ByteArray(1920) { pes[18 + (it xor 1)] }
            assertArrayEquals(source.copyOfRange(index*1920, (index+1)*1920), restored)
        }
        assertThrows(IllegalArgumentException::class.java) { mux.onPcm16Le(ByteArray(3), 0) }
        assertThrows(IllegalArgumentException::class.java) { TsRtpStreamer({}, audio = true, lpcm = true) }
    }
}
