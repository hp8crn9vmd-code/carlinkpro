import org.aionlink.iccoa.ExperimentalAuthCrypto as Crypto
import java.nio.ByteBuffer
import java.nio.BufferUnderflowException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

private fun hex(s:String)=s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun rejects(block:()->Unit) {
    var rejected=false
    try { block() } catch(_:GeneralSecurityException) { rejected=true }
    catch(_:IllegalArgumentException) { rejected=true }
    catch(_:BufferUnderflowException) { rejected=true }
    check(rejected) { "Invalid envelope accepted" }
}
fun main() {
    val key=ByteArray(16)
    val iv=ByteArray(12)
    // Standard AES-128-GCM zero-key/zero-IV known-answer vector, one zero block.
    val ciphertext=hex("0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf")
    val known=ByteBuffer.allocate(20+ciphertext.size).putInt(12).put(iv).putInt(ciphertext.size).put(ciphertext).array()
    check(Crypto.sessionOpen(key,known).contentEquals(ByteArray(16)))
    val expected=hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865")
    check(Crypto.hkdfSha256(ByteArray(22){0x0b},hex("000102030405060708090a0b0c"),hex("f0f1f2f3f4f5f6f7f8f9"),42).contentEquals(expected))
    rejects { Crypto.hkdfSha256(key,iv,iv,0) }
    rejects { Crypto.hkdfSha256(key,iv,iv,8161) }
    check(Crypto.hkdfSha256(key,iv,iv,8160).size==8160)
    println("QA-09 CarLink: AES-GCM known-answer and RFC5869 HKDF vectors passed")
    val rnd=Random(20261213)
    var count=0
    var invalid=0
    for(size in listOf(0,1,15,16,17,31,32,33,255,256,257,1024,14991,16384)) repeat(8) {
        val k=rnd.nextBytes(16)
        val p=rnd.nextBytes(size)
        val envelope=Crypto.sessionSeal(k,p)
        check(Crypto.sessionOpen(k,envelope).contentEquals(p))
        val buf=ByteBuffer.wrap(envelope)
        check(buf.int==12)
        val nonce=ByteArray(12).also { buf.get(it) }
        check(buf.int==size+16 && buf.remaining()==size+16)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE,SecretKeySpec(k,"AES"),GCMParameterSpec(128,nonce)) }
        check(cipher.doFinal(envelope,buf.position(),buf.remaining()).contentEquals(p))
        for (bad in listOf(
            envelope.copyOf().apply { this[lastIndex]=(last().toInt() xor 1).toByte() },
            envelope.copyOf().apply { this[4]=(this[4].toInt() xor 1).toByte() },
            envelope.copyOf(envelope.size-1),
            envelope+byteArrayOf(0),
            envelope.copyOf().apply { ByteBuffer.wrap(this).putInt(-1) },
            envelope.copyOf().apply { ByteBuffer.wrap(this).putInt(16,Int.MAX_VALUE) }
        )) { rejects { Crypto.sessionOpen(k,bad) }; invalid++ }
        rejects { Crypto.sessionOpen(k.copyOf().apply { this[0]=(this[0].toInt() xor 1).toByte() },envelope) }; invalid++
        check(Crypto.sessionOpen(k,envelope).contentEquals(p)) // replay policy is above envelope codec
        count++
    }
    for(size in 0..19) { rejects { Crypto.sessionOpen(key,ByteArray(size)) }; invalid++ }
    for(size in listOf(0,15,17,32)) { rejects { Crypto.sessionSeal(ByteArray(size),iv) }; invalid++ }
    println("QA-09 CarLink: $count/112 round-trip and independent JCA cases, $invalid malformed/tampered/wrong-key rejections passed")
    println("QA-09 LIMITATION: envelope codec alone does not track replay; no physical receiver claim")
    println("QA-09 PASS")
}
