import org.aionlink.iccoa.*

private fun attempt()=ExperimentalNormalAuth("123456".toByteArray(),"qa08-fixture".toByteArray(),"fixture",1)
private inline fun unavailable(block:()->Unit) {
    var rejected=false
    try { block() } catch(_:IllegalStateException) { rejected=true }
    check(rejected)
}
fun main() {
    var count=0
    for (scenario in 0..5) {
        attempt().use { auth ->
            val req=auth.request()
            val peer=ExperimentalNormalAuthTest().peer(req,wrongPin=scenario==1,corruptSignature=scenario==2)
            val r=when(scenario) {
                3 -> ExperimentalAuthWire.Response(peer.version,peer.authPoint,peer.proof,peer.agreementPoint,peer.agreementSignature,peer.nonce,4,1)
                4 -> ExperimentalAuthWire.Response(peer.version,peer.authPoint,null,peer.agreementPoint,peer.agreementSignature,peer.nonce,0,1)
                5 -> ExperimentalAuthWire.Response(peer.version,peer.authPoint,peer.proof,peer.agreementPoint,peer.agreementSignature,peer.nonce,0,4)
                else -> peer
            }
            val expected=listOf(PeerCheck.VERIFIED_PROOF_AND_SIGNATURE,PeerCheck.BAD_PROOF,PeerCheck.BAD_SIGNATURE,PeerCheck.BAD_VERSION_OR_RESULT,PeerCheck.MISSING_OR_INVALID_FIELDS,PeerCheck.BAD_VERSION_OR_RESULT)[scenario]
            check(auth.verify(r)==expected) { "scenario=$scenario" }
            if(scenario!=0) unavailable { auth.sessionKeyCopy() }
            unavailable { auth.verify(r) }
            count++
        }
    }
    repeat(12) {
        val replay=attempt().use { first ->
            val r=ExperimentalNormalAuthTest().peer(first.request())
            check(first.verify(r)==PeerCheck.VERIFIED_PROOF_AND_SIGNATURE)
            r
        }
        attempt().use { next ->
            next.request()
            check(next.verify(replay)==PeerCheck.BAD_PROOF)
            unavailable { next.sessionKeyCopy() }
        }
        count++
    }
    println("QA-08 CarLink: $count synthetic proof, denial, malformed, tamper and replay cases passed")
    println("QA-08 synthetic peer checks PASS; existing pairing-store suite mandatory")
}
