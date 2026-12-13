// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import android.content.Context
import java.io.File
import java.security.KeyPair
import java.security.KeyStore
import java.security.PrivateKey
import javax.crypto.SecretKey

/**
 * Open existing application/OEM-managed Android Keystore aliases. This code never
 * creates credentials, exports private keys or substitutes a software key.
 */
class AndroidTrust internal constructor(context: Context, private val keys: KeyStore, recordAlias: String) {
    constructor(context: Context, recordAlias: String) :
        this(context, KeyStore.getInstance("AndroidKeyStore").apply { load(null) }, recordAlias)

    private val store = TrustedDevices(File(context.noBackupFilesDir, "carlinkpro/trust").toPath(),
        keys.getKey(recordAlias, null) as? SecretKey ?: throw SecurityException("Missing record key"))

    fun authorize(receiverId: String, route: Route, signingAlias: String,
                  approve: (ProvisionRequest, KeyPair) -> Provision?): Grant? {
        return store.authorize(receiverId, route) provision@{ request ->
            val privateKey = keys.getKey(signingAlias, null) as? PrivateKey ?: return@provision null
            val publicKey = keys.getCertificate(signingAlias)?.publicKey ?: return@provision null
            val handle = KeyPair(publicKey, privateKey)
            val result = approve(request, handle) ?: return@provision null
            if (result.signingKey !== handle) {
                result.close()
                throw SecurityException("Unexpected signing handle")
            }
            result
        }
    }

    fun forget(receiverId: String, kind: TransportKind) = store.forget(receiverId, kind)
}
