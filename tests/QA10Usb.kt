import carlinkpro.*
import org.aionlink.iccoa.*
import java.io.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import java.util.concurrent.atomic.*

private fun packet(ch:Int,body:ByteArray)=ByteBuffer.allocate(8).putInt(ch).putInt(body.size).array()+body.copyOf(maxOf(8,body.size))
private class ShortInput(val bytes:ByteArray,val limit:Int):InputStream(){
    private var pos=0
    override fun read():Int=if(pos==bytes.size)-1 else bytes[pos++].toInt() and 255
    override fun read(b:ByteArray,off:Int,len:Int):Int{
        if(pos==bytes.size)return -1
        val n=minOf(limit,len,bytes.size-pos);bytes.copyInto(b,off,pos,pos+n);pos+=n;return n
    }
}
fun main(){
    val a=UsbChannelStartup.request(7236);val b=UsbChannelStartup.request(4321)
    val startup=a.first+a.second+b.first+b.second
    val wire=startup+packet(2,ByteArray(0))+packet(240,ByteArray(3){it.toByte()})+packet(9,ByteArray(16384))
    for(limit in listOf(1,2,3,7,8,9,16,31,64,255,1024,16384,65536)){
        val decoder=UsbMuxDecoder()
        val result=wire.asList().chunked(limit).flatMap{decoder.accept(it.toByteArray())}
        check(result.size==5 && !decoder.hasPartialFrame)
        check(result[0].control?.knownPort==7236 && result[1].control?.knownPort==4321)
        check(result.drop(2).map{it.declaredBytes}==listOf(0,3,16384))
    }
    println("QA-10 CarLink: 13/13 split/coalesced mux metadata cases passed")
    val malformed=ByteBuffer.allocate(8).putInt(241).putInt(10).array()
    val control=packet(1,ByteBuffer.allocate(10).putInt(80).putInt(-1).put(1).put(1).array())
    val cases=listOf(ByteArray(0) to End.LOST,byteArrayOf(0,0,0) to End.LOST,packet(1,ByteArray(10)).copyOf(12) to End.LOST,malformed to End.INVALID,control to End.INVALID)
    var count=0
    for(limit in listOf(1,7,65536)) for((bytes,expected) in cases){
        val out=ByteArrayOutputStream();val release=AtomicInteger();val got=AtomicReference<End>();val end=CountDownLatch(1)
        val cleanup=CountDownLatch(1)
        val input=ShortInput(bytes,limit)
        val route=UsbRoute(input,out,AutoCloseable{try { release.incrementAndGet();input.close();out.close() } finally { cleanup.countDown() }})
        try{
            route.prepare{got.set(it);end.countDown()}
            check(end.await(3,TimeUnit.SECONDS))
            check(got.get()==expected)
            check(out.toByteArray().contentEquals(startup))
            // reader calls lost before its close, so explicit close races idempotently
        }finally{route.close();route.close()}
        check(cleanup.await(3,TimeUnit.SECONDS)) { "resource release did not complete" }
        check(release.get()==1) { "release count=${release.get()} limit=$limit expected=$expected" }
        count++
    }
    println("QA-10 CarLink: $count/15 actual USB route EOF/truncation/invalid-service and fresh-resource cases passed")
    val entered=CountDownLatch(1);val unblocked=CountDownLatch(1);val released=AtomicInteger()
    val input=object:InputStream(){
        override fun read():Int{entered.countDown();unblocked.await();return -1}
        override fun read(b:ByteArray,off:Int,len:Int):Int=read()
        override fun close(){unblocked.countDown()}
    }
    val route=UsbRoute(input,ByteArrayOutputStream(),AutoCloseable{released.incrementAndGet();input.close()})
    route.prepare{error("cancel must not report loss")}
    check(entered.await(3,TimeUnit.SECONDS))
    route.close();route.close();check(released.get()==1 && unblocked.count==0L)
    println("QA-10 CarLink: blocked read cancellation and exactly-once release passed")
    println("QA-10 ENGINE PASS")
}
