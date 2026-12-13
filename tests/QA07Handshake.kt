import org.aionlink.core.*
import org.aionlink.protocol.*
import org.aionlink.iccoa.*
import kotlinx.coroutines.*
import java.io.IOException
import java.net.*
import java.util.concurrent.*

private fun adapter(block: suspend () -> NegotiationResult) = object : ProtocolAdapter {
    override val id = "qa07-fixture"
    override suspend fun negotiate(peer: Peer) = block()
}
private fun ready(s: SessionCoordinator) { s.startDiscovery(); s.deviceFound() }
private inline fun illegal(block: () -> Unit) {
    var rejected = false
    try { block() } catch (_: IllegalStateException) { rejected = true }
    check(rejected)
}
fun main() {
    runBlocking {
        var count = 0
        for (transport in TransportKind.entries) {
            val peer = Peer("synthetic", transport)
            val unsupported = SessionCoordinator(adapter { NegotiationResult.Unsupported("fixture") }, 100)
            illegal { runBlocking { unsupported.negotiate(peer) } }
            ready(unsupported)
            unsupported.negotiate(peer)
            check(unsupported.state.value == ConnectionState.PROTOCOL_UNSUPPORTED)
            illegal { runBlocking { unsupported.negotiate(peer) } }
            val timeout = SessionCoordinator(adapter { delay(1000); NegotiationResult.Unsupported("late") }, 100)
            ready(timeout); timeout.negotiate(peer)
            check(timeout.state.value == ConnectionState.TIMEOUT)
            val error = SessionCoordinator(adapter { throw IOException("fixture") }, 100)
            ready(error); error.negotiate(peer)
            check(error.state.value == ConnectionState.TRANSPORT_ERROR)
            count++
        }
        println("QA-07 CarLink: $count transport state matrices passed")
    }
    var versions = 0
    for (usb in listOf(false,true)) for (version in listOf(1793,1281,0,9999)) {
        org.aionlink.iccoa.ExperimentalNormalAuth("123456".toByteArray(),"qa07".toByteArray(),"fixture",1,usb).use { a ->
            val request = a.request()
            illegal { a.request() }
            val valid = ExperimentalNormalAuthTest().peer(request)
            val response = ExperimentalAuthWire.Response(version,valid.authPoint,valid.proof,valid.agreementPoint,valid.agreementSignature,valid.nonce,0,1)
            val expected = if (version == 1793 || usb && version == 1281) PeerCheck.VERIFIED_PROOF_AND_SIGNATURE else PeerCheck.BAD_VERSION_OR_RESULT
            check(a.verify(response) == expected)
            illegal { a.verify(response) }
            versions++
        }
    }
    println("QA-07 CarLink: $versions synthetic USB/IP version negotiation cases passed")
    val loop = InetAddress.getByName("127.0.0.1") as Inet4Address
    ServerSocket(0,1,loop).use { server ->
        server.soTimeout = 3000
        val engine = carlinkpro.PhoneEngine({carlinkpro.Route(loop,server.localPort)},
            {carlinkpro.Grant("123456".toByteArray(),"qa07".toByteArray(),"fixture")},
            retries=0, options=carlinkpro.SessionOptions(authTimeoutMillis=500,playTimeoutMillis=1000),
            onStream={error("silent peer must not project")})
        val task = FutureTask { engine.run() }
        val thread = Thread(task).apply { isDaemon=true; start() }
        try {
            server.accept().use { check(task.get(4,TimeUnit.SECONDS) == carlinkpro.End.TIMEOUT) }
        } finally { engine.close(); thread.join(2000) }
    }
    println("QA-07 CarLink: real loopback silent-peer engine timeout passed")
    println("QA-07 PASS")
}
