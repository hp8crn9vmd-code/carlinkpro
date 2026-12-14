import org.aionlink.projection.*
import java.net.*
import java.io.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicReference

private val sizes=listOf(1280 to 720,720 to 1280,1024 to 1024,1920 to 720,1080 to 1920,1920 to 1080)
private val rates=listOf(15,20,24,25,30,60)
private val loop=InetAddress.getByName("127.0.0.1")
private fun caps(mask:String,level:String="10")="00 00 03 $level $mask 00000000 00000000 00 0000 0000 00 none none"
private fun send(s:Socket,text:String){s.getOutputStream().write(text.toByteArray());s.getOutputStream().flush()}
private fun modeValue(index:Int)=when(index){5->Triple(1280,720,30);6->Triple(1280,720,60);7->Triple(1920,1080,30);else->Triple(640,480,60)}
fun main(){
    val expectedModes=listOf(5,6,7)
    var count=0
    for(size in sizes)for(rate in rates)for((i,pref) in WfdFormats.Preference.entries.withIndex()){
        val desc="mode=0;display=${size.first}:${size.second};dpi=160;fps=$rate"
        val car=checkNotNull(WfdFormats.parseCarDisplayMode(desc))
        check(car.width to car.height==size&&car.fps==rate)
        val mode=checkNotNull(WfdFormats.chooseVideo(caps("000000e1"),pref))
        val (w,h,fps)=modeValue(expectedModes[i])
        check(mode.ceaIndex==expectedModes[i]&&mode.width==w&&mode.height==h&&mode.fps==fps)
        val standard=WfdFormats.encodeTarget(mode,car,false)
        val custom=WfdFormats.encodeTarget(mode,car,true)
        check(standard.width==w&&standard.height==h&&standard.fps==fps&&standard.source=="CEA")
        check(custom.width==size.first/16*16&&custom.height==size.second/16*16&&custom.fps==minOf(rate,fps))
        check(custom.bitrate in 4_000_000..16_000_000)
        count++
    }
    println("QA-14 CarLink: $count/108 reported display and CEA/custom target policy cases passed")
    val rejection=listOf(caps("00000080","01") to WfdFormats.Preference.FULL_HD,caps("00000040","01") to WfdFormats.Preference.HIGH_FRAME_RATE,caps("00000000") to WfdFormats.Preference.DEFAULT,"none" to WfdFormats.Preference.DEFAULT)
    for((offer,pref) in rejection)check(WfdFormats.chooseVideo(offer,pref)==null)
    check(WfdFormats.chooseVideo(caps("000000e1","01"),WfdFormats.Preference.FULL_HD)?.ceaIndex==5)
    check(WfdFormats.chooseVideo(caps("00000001"),WfdFormats.Preference.DEFAULT)?.ceaIndex==0)
    for(desc in listOf("display=0:720","display=720:0","display=3841:720","display=720:2161","display=bad"))check(WfdFormats.parseCarDisplayMode(desc)==null)
    println("QA-14 CarLink: 11/11 unsupported capability, fallback and malformed display cases passed")
    var negotiated=0
    for(size in sizes)for(rate in rates){
        val pref=if(rate==60)WfdFormats.Preference.HIGH_FRAME_RATE else if(size==1920 to 1080)WfdFormats.Preference.FULL_HD else WfdFormats.Preference.DEFAULT
        val index=if(rate==60)6 else if(size==1920 to 1080)7 else 5
        val (w,h,fps)=modeValue(index)
        val played=CountDownLatch(1);val observed=AtomicReference<WfdPlay>()
        val source=WfdSource(loop,port=0,onStatus={},onPlay={observed.set(it);played.countDown()})
        source.preference=pref
        try{
            source.start()
            Socket(loop,source.boundPort).use{sink->
                sink.soTimeout=3000
                val input=BufferedInputStream(sink.getInputStream())
                val m1=checkNotNull(source.read(input))
                send(sink,"RTSP/1.0 200 OK\r\nCSeq: ${m1.cseq}\r\n\r\n")
                send(sink,"OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n")
                check(source.read(input)?.status==200)
                val m3=checkNotNull(source.read(input))
                val body="wfd_video_formats: ${caps("000000e1")}\r\nwfd_client_rtp_ports: RTP/AVP/UDP;unicast 19000 0 mode=play\r\nwfd_car_display_mode: mode=0;display=${size.first}:${size.second};dpi=160;fps=$rate\r\n"
                send(sink,"RTSP/1.0 200 OK\r\nCSeq: ${m3.cseq}\r\nContent-Length: ${body.length}\r\n\r\n$body")
                val m4=checkNotNull(source.read(input))
                val declared=checkNotNull(m4.parameters()["wfd_video_formats"])
                check(declared==WfdVideoMode(index,w,h,fps,1,16).m4Value())
                send(sink,"RTSP/1.0 200 OK\r\nCSeq: ${m4.cseq}\r\n\r\n")
                val m5=checkNotNull(source.read(input));send(sink,"RTSP/1.0 200 OK\r\nCSeq: ${m5.cseq}\r\n\r\n")
                send(sink,"SETUP rtsp://127.0.0.1/wfd1.0/streamid=0 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/UDP;unicast;client_port=19000\r\n\r\n")
                val setup=checkNotNull(source.read(input));check(setup.status==200)
                val session=checkNotNull(setup.headers["session"]).substringBefore(';')
                send(sink,"PLAY rtsp://127.0.0.1/wfd1.0/streamid=0 RTSP/1.0\r\nCSeq: 3\r\nSession: $session\r\n\r\n")
                check(source.read(input)?.status==200&&played.await(3,TimeUnit.SECONDS))
                val result=checkNotNull(observed.get())
                check(result.mode.width==w&&result.mode.height==h&&result.mode.fps==fps)
                check(result.carDisplay==CarDisplayMode(0,size.first,size.second,160,rate))
                send(sink,"TEARDOWN rtsp://127.0.0.1/wfd1.0/streamid=0 RTSP/1.0\r\nCSeq: 4\r\nSession: $session\r\n\r\n")
                check(source.read(input)?.status==200)
            }
            negotiated++
        }finally{source.close()}
    }
    println("QA-14 CarLink: $negotiated/36 actual RTSP M1-M7 display/CEA negotiation and fresh-session rotation cases passed")
    println("QA-14 LIMITATION: native portrait/square/ultrawide metadata and custom target helper do not imply active SDK native-size output; current engine publishes negotiated CEA size; no in-session rotation or physical encoder/render claim")
    println("QA-14 PASS: simulated negotiation only")
}
