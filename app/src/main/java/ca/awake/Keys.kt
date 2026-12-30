package ca.awake

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.*

object Keys {
    private const val alias = "fire-tv-adb"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized fun reset() = store().deleteEntry(alias)

    @Synchronized
    fun load(): KeyPair {
        val db = store()
        if (db.containsAlias(alias))
            return KeyPair(db.getCertificate(alias).publicKey, db.getKey(alias, null) as PrivateKey)
        val spec =
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_NONE)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build()
        return KeyPairGenerator.getInstance("RSA", "AndroidKeyStore")
            .apply { initialize(spec) }
            .generateKeyPair()
    }
}
