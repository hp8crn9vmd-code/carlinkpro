import carlinkpro.*
import org.aionlink.iccoa.*
import org.aionlink.bluetooth.*
import org.aionlink.wifi.P2pSourceAddress
import org.json.JSONObject
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.*

private fun ip(s:String)=InetAddress.getByName(s)
private fun candidate(s:String,p:Int=24)=P2pSourceAddress.Candidate(ip(s),p)
private fun info(mode:Int,port:Any)=JSONObject().put("ssid",if(mode==1001)"DIRECT-ab-fixture" else "fixture-network")
    .put("psk","fixture-only-pass").put("mac","02:11:22:33:44:66").put("freq",if(mode==1001)5180 else 0).put("type",mode).put("port",port)
fun main(){
    var bootstrap=0
    for(mode in listOf(1001,1002))for(port in listOf(1,57209,65535,"57209")){
        val j=info(mode,port);val bytes=j.toString().toByteArray()
        val parsed=ServerInfo.parse(bytes)
        check(parsed.mode.wireValue==mode&&parsed.port==port.toString().toInt())
        check(!parsed.toString().contains("fixture-only-pass"))
        bootstrap++
    }
    var invalid=0
    for(mode in listOf(1001,1002)){
        for(port in listOf(0,-1,65536,"bad")){
            val bytes=info(mode,port).toString().toByteArray()
            check(ServerInfo.parseForNetwork(bytes).port==null)
            var rejected=false
            try{ServerInfo.parse(bytes)}catch(e:ServerInfoException){check(e.fault==ServerInfoFault.PORT);rejected=true}
            check(rejected);invalid++
        }
        val bytes=info(mode,57209).toString().toByteArray()
        for(cut in listOf(0,1,bytes.size/2,bytes.size-1)){
            var rejected=false
            try{ServerInfo.parse(bytes.copyOf(cut))}catch(_:ServerInfoException){rejected=true}
            check(rejected);invalid++
        }
    }
    println("QA-13 CarLink: $bootstrap/8 BLE bootstrap payloads and $invalid/16 incomplete/invalid endpoint cases passed")
    val owner=ip("192.0.2.1");val a=candidate("192.0.2.2");val b=candidate("192.0.2.3");val other=candidate("198.51.100.2")
    val cases=listOf(listOf(a) to a.address,listOf(a,other) to a.address,listOf(a,a) to a.address,listOf(a,b) to null,listOf(other) to null,emptyList<P2pSourceAddress.Candidate>() to null,listOf(candidate("192.0.2.1")) to null,listOf(candidate("192.0.2.2",31)) to null)
    for((c,expected) in cases)check(P2pSourceAddress.select(owner,c)==expected)
    println("QA-13 CarLink: 8/8 route selection, ambiguity and route loss cases passed")
    var found=emptyList<DiscoveredDevice>()
    val first=DiscoveredDevice("fixture-a","receiver A","BLE",-50,1,setOf("fixture-evidence"),true)
    val second=DiscoveredDevice("fixture-b","receiver B","BLE",-40,0,emptySet(),false)
    found=mergeObservation(found,first);found=mergeObservation(found,second)
    found=mergeObservation(found,first.copy(rssi=-30,recognizedServices=emptySet(),observedServiceCount=0))
    check(found.map{it.id}==listOf(first.id,second.id)&&found.first().recognizedServices==first.recognizedServices)
    found=mergeObservation(found,first.copy(connectable=false))
    check(found.none{it.connectable==true})
    println("QA-13 CarLink: competing BLE observations, evidence retention and nonconnectable update passed")
    val loop=ip("127.0.0.1") as Inet4Address
    var native=0
    for(loss in listOf(false,true)) for(retries in listOf(0,1,2)){
        ServerSocket(0,4,loop).use{server->
            server.soTimeout=3000
            val attempts=LinkedBlockingQueue<Route>();val released=AtomicInteger();val binds=AtomicInteger();val streams=AtomicInteger()
            val engine=PhoneEngine({
                Route(loop,server.localPort){binds.incrementAndGet()}.also{route->route.onRelease={released.incrementAndGet()};attempts.offer(route)}
            },{Grant("123456".toByteArray(),"test-only".toByteArray(),"test-phone")},retries=retries,
                options=SessionOptions(authTimeoutMillis=700)){streams.incrementAndGet()}
            val task=FutureTask{engine.run()}
            val worker=Thread(task).apply{isDaemon=true;start()}
            try{
                repeat(retries+1){
                    val route=checkNotNull(attempts.poll(3,TimeUnit.SECONDS))
                    server.accept().use{peer->
                        peer.soTimeout=3000
                        check(peer.getInputStream().read()>=0)
                        if(loss)route.networkLost()
                        // Otherwise leave the receiver silent until the auth watchdog fires.
                        val buf=ByteArray(4096)
                        while(peer.getInputStream().read(buf)>=0) Unit
                    }
                }
                val result=task.get(5,TimeUnit.SECONDS)
                check(result==(if(loss)End.LOST else End.TIMEOUT)){"unexpected terminal result: $result"}
                check(released.get()==retries+1&&binds.get()==retries+1&&streams.get()==0)
                native++
            }finally{engine.close();worker.join(3000)}
        }
    }
    println("QA-13 CarLink: $native/6 native IP loss/timeout, retry budget and route release cases passed")
    println("QA-13 PASS: BLE metadata and native IP simulation; physical GATT/radio deferred")
}
