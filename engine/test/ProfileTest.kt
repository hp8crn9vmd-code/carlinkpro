// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import org.aionlink.projection.WfdFormats
import org.aionlink.iccoa.*
import org.junit.Assert.*
import org.junit.Test
import java.net.*
import java.util.concurrent.*

class ProfileTest {
    @Test fun matchOnlyCompatibleCeaModeAndAvcLevel() {
        fun choose(mask: String, level: String, preference: WfdFormats.Preference) =
            WfdFormats.chooseVideo("28 00 03 $level $mask 00000000 00000000 00 0000 0000 00 none none", preference)
        assertEquals(7, choose("000000ff","04", WfdFormats.Preference.FULL_HD)!!.ceaIndex)
        assertEquals(5, choose("000000ff","01", WfdFormats.Preference.FULL_HD)!!.ceaIndex)
        assertEquals(6, choose("000000ff","02", WfdFormats.Preference.HIGH_FRAME_RATE)!!.ceaIndex)
        assertNull(choose("00000080","01", WfdFormats.Preference.FULL_HD))
        assertNull(choose("00000040","01", WfdFormats.Preference.HIGH_FRAME_RATE))
    }
    @Test fun rejectAnUnrelatedCastMode() {
        ExperimentalNormalAuth("123456".toByteArray(), byteArrayOf(1), "test", 1).use {
            it.request()
            assertEquals(PeerCheck.BAD_VERSION_OR_RESULT,
                it.verify(ExperimentalAuthWire.Response(1793, null, null, null, null, null, 0, 4)))
        }
    }

    @Test(timeout = 6000) fun timeoutReleasesAuthAndHonorsRetryBudget() {
        ServerSocket(0, 2, loop).use { listener ->
            var attempts = 0
            val engine = PhoneEngine({ Route(loop, listener.localPort) }, { attempts++; grant() },
                retries = 1, options = SessionOptions(authTimeoutMillis = 600)) { fail() }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            try {
                repeat(2) {
                    listener.accept().use { peer ->
                        peer.soTimeout = 2500
                        val request = UCarFrameReader.read(peer.getInputStream())!!
                        assertEquals(1, request.header.method)
                        peer.getOutputStream().write(0)
                        assertEquals(-1, peer.getInputStream().read())
                    }
                }
                assertEquals(End.TIMEOUT, task.get(2, TimeUnit.SECONDS))
                assertEquals(2, attempts)
            } finally { engine.close() }
        }
    }
}
