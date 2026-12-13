package org.aionlink.iccoa

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyAgreement

enum class PeerCheck { VERIFIED_PROOF_AND_SIGNATURE, BAD_VERSION_OR_RESULT, MISSING_OR_INVALID_FIELDS, BAD_PROOF, BAD_SIGNATURE }

/** Single-use candidate for the normal key-negotiation stage. A verified response yields a session key
 * used only for the observed AuthConfirm; acceptance by the receiver is not implied. */
class ExperimentalNormalAuth internal constructor(pinInput: ByteArray, clientId: ByteArray, model: String, workModes: Int, private val usb: Boolean,
    private val binding: carlinkpro.Binding?) : AutoCloseable {
    constructor(pinInput: ByteArray, clientId: ByteArray, model: String, workModes: Int, usb: Boolean = false)
        : this(pinInput, clientId, model, workModes, usb, null)
    private val resume = binding?.mode == carlinkpro.Authorization.RESUME_USB
    private var pin: ByteArray? = null
    private var authPair: KeyPair? = null
    private var agreementPair: KeyPair? = null
    private val nonce = ByteArray(32)
    private val id = clientId.copyOf()
    private val phoneModel = model
    private val modes = workModes
    private var issued = false
    private var sessionKey: ByteArray? = null
    init {
        if (resume) require(usb && pinInput.isEmpty() && binding?.expected?.size == 64)
        else require((pinInput.size == 6 && pinInput.all { it in 48..57 }) || (usb && ExperimentalAuthCrypto.usbPin(pinInput)))
        require(id.size in 1..64 && phoneModel.toByteArray(Charsets.UTF_8).size in 1..64 && modes >= 0)
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        authPair = binding?.identity ?: generator.generateKeyPair()
        agreementPair = generator.generateKeyPair()
        SecureRandom().nextBytes(nonce)
        pin = pinInput.copyOf()
    }
    fun request(): ExperimentalAuthWire.Request {
        check(!issued && pin != null) { "Attempt unavailable" }
        issued = true
        try {
            val auth = authPair ?: error("Attempt unavailable")
            val agreement = agreementPair ?: error("Attempt unavailable")
            val authPublic = encode(auth.public as ECPublicKey)
            val agreementPublic = encode(agreement.public as ECPublicKey)
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(auth.private)
            signer.update(agreementPublic); signer.update(nonce)
            val signature = signer.sign()
            if (binding != null) {
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(auth.public)
                verifier.update(agreementPublic)
                verifier.update(nonce)
                check(verifier.verify(signature) && binding.valid())
            }
            val proof = if (resume) ByteArray(0) else ExperimentalAuthCrypto.pinProof(authPublic, nonce, pin!!)
            return ExperimentalAuthWire.Request(1793, if (resume) ByteArray(0) else authPublic, proof,
                agreementPublic, signature, nonce.copyOf(), id.copyOf(), phoneModel, !resume, modes, "AionLink Open", resume)
        } catch (error: Exception) { close(); throw error }
    }

    /** Consumes the attempt and deletes the PIN copy regardless of outcome. */
    fun verify(response: ExperimentalAuthWire.Response): PeerCheck {
        check(issued && pin != null) { "Attempt unavailable" }
        try {
            // The USB receiver may select v1.5 normal cast. All cryptographic checks below remain mandatory.
            val usb15 = usb && response.version == 1281 && response.workModes == 1
            if ((!usb15 && response.version != 1793) || (response.result ?: 0) != 0) return PeerCheck.BAD_VERSION_OR_RESULT
            if (response.workModes != null && (response.workModes and modes) == 0)
                return PeerCheck.BAD_VERSION_OR_RESULT
            val peerAuth = if (resume) {
                if (response.authPoint != null || response.proof != null) return PeerCheck.MISSING_OR_INVALID_FIELDS
                checkNotNull(binding?.expected)
            } else response.authPoint ?: return PeerCheck.MISSING_OR_INVALID_FIELDS
            binding?.expected?.let { if (!MessageDigest.isEqual(it, peerAuth)) return PeerCheck.BAD_PROOF }
            val peerAgreement = response.agreementPoint ?: return PeerCheck.MISSING_OR_INVALID_FIELDS
            val peerSignature = response.agreementSignature ?: return PeerCheck.MISSING_OR_INVALID_FIELDS
            val peerNonce = response.nonce ?: return PeerCheck.MISSING_OR_INVALID_FIELDS
            if (peerAuth.size != 64 || peerAgreement.size != 64 || peerNonce.size != 32 || peerSignature.size !in 8..80)
                return PeerCheck.MISSING_OR_INVALID_FIELDS
            val localAuth = encode(authPair!!.public as ECPublicKey)
            val localAgreement = encode(agreementPair!!.public as ECPublicKey)
            if (!resume && !ExperimentalAuthCrypto.verifyPeerProof(peerAuth, localAuth, peerNonce, nonce, pin!!,
                    response.proof ?: return PeerCheck.MISSING_OR_INVALID_FIELDS)) return PeerCheck.BAD_PROOF
            val authPublic = try { ExperimentalAuthCrypto.decodePublicPoint(peerAuth) } catch (_: Exception) { return PeerCheck.MISSING_OR_INVALID_FIELDS }
            try { ExperimentalAuthCrypto.decodePublicPoint(peerAgreement) } catch (_: Exception) { return PeerCheck.MISSING_OR_INVALID_FIELDS }
            if (!ExperimentalAuthCrypto.verifyPeerAgreementSignature(authPublic, peerAgreement, localAgreement, peerNonce, nonce, peerSignature))
                return PeerCheck.BAD_SIGNATURE
            sessionKey = deriveSessionKey(peerAgreement, peerNonce)
            binding?.verified(peerAuth)
            return PeerCheck.VERIFIED_PROOF_AND_SIGNATURE
        } finally { wipeNegotiation() }
    }

    /** Samsung KeyNegotiator.agreeOnSessionKey: HKDF-SHA256(ECDH, SHA-256(local || peer nonce), "session_key", 16). */
    private fun deriveSessionKey(peerAgreement: ByteArray, peerNonce: ByteArray): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(agreementPair!!.private)
        agreement.doPhase(ExperimentalAuthCrypto.decodePublicPoint(peerAgreement), true)
        val secret = agreement.generateSecret()
        val salt = MessageDigest.getInstance("SHA-256").run { update(nonce); digest(peerNonce) }
        try { return ExperimentalAuthCrypto.hkdfSha256(secret, salt, "session_key".toByteArray(Charsets.UTF_8), 16) }
        finally { secret.fill(0); salt.fill(0) }
    }

    /** Copy of the derived session key for the caller's encrypted channels; the caller must wipe it. */
    fun sessionKeyCopy(): ByteArray = (sessionKey ?: throw IllegalStateException("Session key unavailable")).copyOf()

    /** Observed AuthConfirm cipher: session-sealed UTF-8 "<local group address>:0". Single use. */
    fun confirmCipher(localAddress: String): ByteArray {
        val key = sessionKey ?: throw IllegalStateException("Session key unavailable")
        require(localAddress.isNotEmpty() && localAddress.length <= 64)
        val plain = "$localAddress:0".toByteArray(Charsets.UTF_8)
        try { return ExperimentalAuthCrypto.sessionSeal(key, plain) }
        finally { plain.fill(0); key.fill(0); sessionKey = null }
    }

    private fun wipeNegotiation() {
        pin?.fill(0); pin = null; nonce.fill(0); id.fill(0)
        authPair = null; agreementPair = null
    }
    override fun close() {
        wipeNegotiation()
        sessionKey?.fill(0); sessionKey = null
    }
    override fun toString() = "ExperimentalNormalAuth(redacted)"
    private fun encode(key: ECPublicKey): ByteArray = coordinate(key.w.affineX) + coordinate(key.w.affineY)
    private fun coordinate(n: BigInteger): ByteArray {
        val value = n.toByteArray()
        require(value.size <= 33 && (value.size != 33 || value[0] == 0.toByte()))
        val count = minOf(32, value.size)
        return ByteArray(32).also { System.arraycopy(value, value.size - count, it, 32 - count, count) }
    }
}
