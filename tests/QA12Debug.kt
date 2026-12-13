import carlinkpro.sdk.*
import carlinkpro.Authorization
import carlinkpro.Provision
import carlinkpro.TrustedDevices
import carlinkpro.SessionOptions
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.KeyPairGenerator
import javax.crypto.KeyGenerator
import java.net.*
import java.io.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

private val loop=InetAddress.getByName("127.0.0.1")
private fun server()=ServerSocket(0,2,loop).apply{soTimeout=3000}
private fun checkClosed(session:ProjectionSession, reason:Reason, attempts:Int){
    check(session.awaitClosed(6000)){"session did not terminate"}
    check(session.state.reason==reason){"expected $reason, observed "+session.state.reason}
    check(session.state.attempt==attempts)
    check(session.diagnostics().events.none{it.phase==Phase.PLAYING})
}
private fun eof(socket:Socket){
    socket.soTimeout=3000
    val input=socket.getInputStream()
    val buf=ByteArray(4096)
    while(input.read(buf)>=0) Unit
}
fun main(){
    val routes=Routes({ null })
    var invalid=0
    for(p in listOf(-1,0,65536,Int.MAX_VALUE)){
        var rejected=false
        try{routes.debug(Mode.WIRELESS_DEBUGGING,p)}catch(_:IllegalArgumentException){rejected=true}
        check(rejected);invalid++
    }
    for(mode in listOf(Mode.USB_ONLY,Mode.WIRELESS)){
        var rejected=false
        try{routes.debug(mode,12345)}catch(_:IllegalArgumentException){rejected=true}
        check(rejected);invalid++
    }
    val missing=server().use{it.localPort}
    for(retries in listOf(0,1,2)){
        ProjectionSession(routes.debug(Mode.WIRELESS_DEBUGGING,missing),object:Listener{},retries).start().use{
            checkClosed(it,Reason.LOST,retries+1)
            check(it.diagnostics().events.count{e->e.phase==Phase.RETRYING}==retries)
        }
    }
    println("QA-12: $invalid invalid argument rejections and 3 unavailable-tunnel retry matrices passed")
    var count=0
    repeat(3){server().use{listener->
        ProjectionSession(routes.debug(Mode.WIRELESS_DEBUGGING,listener.localPort),object:Listener{},2).start().use{s->
            listener.accept().use{peer->peer.soTimeout=2000;check(peer.getInputStream().read()==-1)}
            checkClosed(s,Reason.DENIED,1)
        };count++
    }}
    val root=Files.createTempDirectory("qa12-test").toFile()
    try{
        val storageKey=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
        val pair=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
        val authorized=Routes({route->
            TrustedDevices(root.toPath(),storageKey).authorize("fixture",route){request->
                check(request.authorization==Authorization.PAIR)
                Provision(pair,"fixture-only".toByteArray(),"test-phone","TESTONLY".toByteArray(),System.currentTimeMillis()+30000)
            }
        },SessionOptions(authTimeoutMillis=600))
        for(chunk in listOf(1,3,8,65536)) server().use{listener->
            ProjectionSession(authorized.debug(Mode.WIRELESS_DEBUGGING,listener.localPort),object:Listener{},0).start().use{s->
                listener.accept().use{peer->
                    peer.soTimeout=3000
                    DataInputStream(peer.getInputStream()).readFully(ByteArray(36))
                    val bytes=ByteBuffer.allocate(18).putInt(1).putInt(10).putInt(80).putInt(-1).put(1).put(1).array()
                    for(offset in bytes.indices step chunk)peer.getOutputStream().write(bytes,offset,minOf(chunk,bytes.size-offset))
                    peer.getOutputStream().flush()
                    checkClosed(s,Reason.INVALID,1);eof(peer)
                }
            };count++
        }
        repeat(3){server().use{listener->
            ProjectionSession(authorized.debug(Mode.WIRELESS_DEBUGGING,listener.localPort),object:Listener{},2).start().use{s->
                listener.accept().use{peer->
                    peer.soTimeout=3000;DataInputStream(peer.getInputStream()).readFully(ByteArray(36))
                    s.close();checkClosed(s,Reason.CANCELLED,1);eof(peer)
                }
            };count++
        }}
        val recoveryRoutes=Routes({route->
            TrustedDevices(root.toPath(),storageKey).authorize("fixture",route){request->
                check(request.authorization==Authorization.PAIR)
                Provision(pair,"fixture-only".toByteArray(),"test-phone","TESTONLY".toByteArray(),System.currentTimeMillis()+30000)
            }
        },SessionOptions(authTimeoutMillis=2000))
        var recovery=0
        val invalidService=ByteBuffer.allocate(18).putInt(1).putInt(10).putInt(80).putInt(-1).put(1).put(1).array()
        for(cut in listOf(1,7,12)) server().use { listener ->
            ProjectionSession(recoveryRoutes.debug(Mode.WIRELESS_DEBUGGING,listener.localPort),object:Listener{},1).start().use { s ->
                listener.accept().use { first ->
                    first.soTimeout=3000
                    DataInputStream(first.getInputStream()).readFully(ByteArray(36))
                    first.getOutputStream().write(invalidService,0,cut)
                    first.getOutputStream().flush()
                    first.shutdownOutput()
                    eof(first)
                }
                listener.accept().use { second ->
                    second.soTimeout=3000
                    DataInputStream(second.getInputStream()).readFully(ByteArray(36))
                    second.getOutputStream().write(invalidService)
                    second.getOutputStream().flush()
                    checkClosed(s,Reason.INVALID,2)
                    eof(second)
                }
                check(s.diagnostics().events.count{it.phase==Phase.RETRYING && it.reason==Reason.LOST}==1)
                recovery++
            }
        }
        for(retries in listOf(0,1,2)) server().use { listener ->
            ProjectionSession(recoveryRoutes.debug(Mode.WIRELESS_DEBUGGING,listener.localPort),object:Listener{},retries).start().use { s ->
                repeat(retries+1) {
                    listener.accept().use { peer ->
                        peer.soTimeout=3000
                        DataInputStream(peer.getInputStream()).readFully(ByteArray(36))
                        peer.shutdownOutput()
                        eof(peer)
                    }
                }
                checkClosed(s,Reason.LOST,retries+1)
                check(s.diagnostics().events.count{it.phase==Phase.RETRYING && it.reason==Reason.LOST}==retries)
                recovery++
            }
        }
        println("QA-12 CarLink: $recovery/6 partial-frame loss, fresh reconnection and retry exhaustion cases passed")
    }finally{root.deleteRecursively()}
    println("QA-12 CarLink: $count/10 authorization denial, fragmented invalid-service and cancellation cases passed")
    println("QA-12 PASS: local authorized relay only; no physical ADB claim")
}
