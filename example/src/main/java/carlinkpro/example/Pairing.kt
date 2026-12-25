package carlinkpro.example

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import carlinkpro.AndroidTrust
import carlinkpro.Authorization
import carlinkpro.Grant
import carlinkpro.Provision
import carlinkpro.Route
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyGenerator

/**
 * Pairing for the example app. The user types the PIN the head unit shows; the first session pairs with it and later
 * sessions use the head unit identity stored by [AndroidTrust]. The two keys are created here, in Android Keystore,
 * for this app only. A product would issue them, the client id and the approval from its own authorized service.
 */
class Pairing(private val context: Context, private val receiverId: String, private val pin: String?) {
    /** Called by the SDK once per connection attempt. Null means "not approved" and ends the session as DENIED. */
    fun authorize(route: Route): Grant? {
        createKeys()
        return AndroidTrust(context, RECORDS).authorize(receiverId, route, SIGNING) { request, key ->
            // A stored USB pairing resumes without a PIN; the first pairing and every Wi-Fi session need it.
            val needed = request.authorization != Authorization.RESUME_USB
            if (needed && pin.isNullOrEmpty()) null
            else Provision(key, CLIENT_ID.toByteArray(), model(), if (needed) pin!!.toByteArray() else null,
                System.currentTimeMillis() + 60_000)
        }
    }

    /** A pairing without stored trust: one PIN, one session. The wireless bootstrap over BLE uses the same form. */
    fun once(): Grant? = pin?.takeIf { it.isNotEmpty() }?.let { Grant(it.toByteArray(), CLIENT_ID.toByteArray(), model()) }

    private fun model() = Build.MODEL.filter { it.code in 32..126 }.take(32).ifEmpty { "Android" }

    private fun createKeys() = synchronized(LOCK) {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        if (!store.containsAlias(RECORDS)) KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(KeyGenParameterSpec.Builder(RECORDS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        if (!store.containsAlias(SIGNING)) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
            initialize(KeyGenParameterSpec.Builder(SIGNING, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
            generateKeyPair()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val RECORDS = "carlink-example-records"
        const val SIGNING = "carlink-example-signing"
        const val CLIENT_ID = "exampl" // The BLE bootstrap requires exactly six ASCII letters or digits.
        val LOCK = Any()
    }
}
