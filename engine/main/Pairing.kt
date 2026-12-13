// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.StandardOpenOption.*
import java.security.*
import java.security.interfaces.ECPublicKey
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.aionlink.iccoa.ExperimentalAuthCrypto

enum class TransportKind { USB, IP }
enum class Authorization { PAIR, RESUME_USB, PINNED_IP }

/** peerId is the OEM's stable identifier for a selected receiver, never a transient IP. */
class ProvisionRequest(val peerId: String, val transport: TransportKind, val authorization: Authorization)

/** Implement in the owning security domain. Return null on denial. Never return a shared PIN buffer. */
fun interface OemProvisioner {
    fun issue(request: ProvisionRequest): Provision?
}

/** The private key may be a hardware-backed JCA handle. It is never serialized by this library. */
class Provision(val signingKey: KeyPair, val clientId: ByteArray, val model: String,
                val pin: ByteArray?, val expiresAtMillis: Long) : AutoCloseable {
    override fun close() { pin?.fill(0); clientId.fill(0) }
}

/**
 * App-private directory with an independently managed AES-GCM key. Each encrypted
 * record binds a peer to one transport, local public key and client id.
 */
class TrustedDevices(private val directory: Path, private val master: SecretKey) {
    init {
        require(master.algorithm.equals("AES", true))
        Files.createDirectories(directory)
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
    }

    private fun name(id: String, transport: TransportKind): Path {
        require(id.isNotBlank() && id.toByteArray().size <= 256)
        val digest = MessageDigest.getInstance("SHA-256").digest("CarLinkPro/1/$transport/$id".toByteArray())
        return directory.resolve(digest.joinToString("") { "%02x".format(it) } + ".peer")
    }

    // Serialize enrollment and revocation across store instances and processes.
    private fun <T> locked(block: () -> T): T = synchronized(mutex) {
        FileChannel.open(directory.resolve(".lock"), CREATE, WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
            channel.lock().use { block() }
        }
    }
    private companion object { val mutex = Any() }

    fun forget(peerId: String, transport: TransportKind): Boolean =
        locked { Files.deleteIfExists(name(peerId, transport)) }

    private fun read(path: Path, aad: ByteArray): ByteArray {
        val encoded = ByteBuffer.allocate(92) // 12 byte IV, 64 byte P-256 point, 16 byte tag
        FileChannel.open(path, READ, LinkOption.NOFOLLOW_LINKS).use {
            require(it.size() == encoded.capacity().toLong())
            while (encoded.hasRemaining()) check(it.read(encoded) > 0)
        }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, encoded.array(), 0, 12))
            updateAAD(aad)
            doFinal(encoded.array(), 12, 80)
        }.also { ExperimentalAuthCrypto.decodePublicPoint(it) }
    }

    private fun save(path: Path, aad: ByteArray, point: ByteArray) {
        ExperimentalAuthCrypto.decodePublicPoint(point)
        val record = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, master)
            require(iv.size == 12)
            updateAAD(aad)
            iv + doFinal(point)
        }
        check(record.size == 92)
        val tmp = Files.createTempFile(directory, "pair-", ".tmp")
        try {
            FileChannel.open(tmp, WRITE, LinkOption.NOFOLLOW_LINKS).use {
                val bytes = ByteBuffer.wrap(record)
                while (bytes.hasRemaining()) it.write(bytes)
                it.force(true)
            }
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE)
        } finally { Files.deleteIfExists(tmp) }
    }

    /** Call once per attempt. Existing unreadable records fail closed, without automatic re-pairing. */
    fun authorize(peerId: String, route: Route, oem: OemProvisioner): Grant? {
        val kind = if (route is UsbRoute) TransportKind.USB else TransportKind.IP
        val path = name(peerId, kind)
        val pairing = locked { Files.notExists(path, LinkOption.NOFOLLOW_LINKS) }
        val mode = when {
            pairing -> Authorization.PAIR
            kind == TransportKind.USB -> Authorization.RESUME_USB
            else -> Authorization.PINNED_IP
        }
        val issued = oem.issue(ProvisionRequest(peerId, kind, mode)) ?: return null
        issued.use {
            if (System.currentTimeMillis() >= it.expiresAtMillis) return null
            require(it.clientId.size in 1..64 && it.model.toByteArray().size in 1..64)
            require((it.pin == null) == (mode == Authorization.RESUME_USB))
            val pub = it.signingKey.public as ECPublicKey
            val p256 = AlgorithmParameters.getInstance("EC").apply {
                init(java.security.spec.ECGenParameterSpec("secp256r1"))
            }.getParameterSpec(java.security.spec.ECParameterSpec::class.java)
            require(pub.params.curve == p256.curve && pub.params.generator == p256.generator && pub.params.order == p256.order)
            val aad = path.fileName.toString().toByteArray() + MessageDigest.getInstance("SHA-256").digest(pub.encoded) + it.clientId
            val expected = if (pairing) null else locked { read(path, aad) }
            val binding = Binding(it.signingKey, expected, mode, it.expiresAtMillis, route, MessageDigest.getInstance("SHA-256").digest(it.clientId)) { point ->
                locked {
                    if (pairing) {
                        check(Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
                        save(path, aad, point)
                    } else check(MessageDigest.isEqual(point, read(path, aad)))
                }
            }
            return Grant(it.pin?.copyOf() ?: ByteArray(0), it.clientId.copyOf(), it.model).also { grant ->
                grant.binding = binding
            }
        }
    }
}

internal class Binding(val identity: KeyPair, val expected: ByteArray?, val mode: Authorization,
                       private val expiry: Long, private val route: Route, private val client: ByteArray,
                       private val commit: (ByteArray) -> Unit) {
    private var verified: ByteArray? = null
    private val claimed = java.util.concurrent.atomic.AtomicBoolean()
    fun claim(selected: Route, id: ByteArray): Boolean =
        valid() && route === selected && MessageDigest.isEqual(client, MessageDigest.getInstance("SHA-256").digest(id)) && claimed.compareAndSet(false, true)
    fun valid() = System.currentTimeMillis() < expiry
    fun verified(point: ByteArray) { verified = point.copyOf() }
    fun accept() {
        check(valid())
        commit(checkNotNull(verified))
        verified = null
    }
}
