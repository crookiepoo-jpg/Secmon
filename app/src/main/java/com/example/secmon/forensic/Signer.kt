package com.example.secmon.forensic

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.spec.ECGenParameterSpec

/**
 * Signs evidence with an EC P-256 key that lives in the Android Keystore. The private key cannot be exported;
 * where the phone has secure hardware it never leaves it. Anyone with the public key can check a bundle came from this key.
 */
object Signer {
    private const val ALIAS = "secmon_evidence_v1"
    data class Info(val hardware: String, val publicPem: String, val chainPem: String, val attested: Boolean)

    private fun ks(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun generate(strongBox: Boolean, attest: Boolean) {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (attest) b.setAttestationChallenge("secmon-evidence".toByteArray())
        if (strongBox && Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
        val g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        g.initialize(b.build())
        g.generateKeyPair()
    }

    @Synchronized fun ensure(): Info {
        val store = ks()
        if (!store.containsAlias(ALIAS)) {
            var done = false
            for ((sb, at) in listOf(true to true, false to true, false to false)) {
                try { generate(sb, at); done = true; break } catch (_: Throwable) { runCatching { store.deleteEntry(ALIAS) } }
            }
            if (!done) throw IllegalStateException("this phone would not create a Keystore signing key")
        }
        val priv = store.getKey(ALIAS, null) as PrivateKey
        val cert = store.getCertificate(ALIAS)
        val chain = store.getCertificateChain(ALIAS)?.toList() ?: listOf(cert)
        var hw = "unknown"
        try {
            val info = KeyFactory.getInstance(priv.algorithm, "AndroidKeyStore").getKeySpec(priv, KeyInfo::class.java) as KeyInfo
            hw = if (Build.VERSION.SDK_INT >= 31) when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox secure chip"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "trusted execution environment (hardware)"
                else -> "software"
            } else if (info.isInsideSecureHardware) "hardware" else "software"
        } catch (_: Throwable) { }
        return Info(hw, pem("PUBLIC KEY", cert.publicKey.encoded), chain.joinToString("") { pem("CERTIFICATE", it.encoded) }, chain.size > 1)
    }

    /** DER-encoded ECDSA signature over [data], checkable with: openssl dgst -sha256 -verify pub.pem -signature sig data */
    fun sign(data: ByteArray): ByteArray {
        val priv = ks().getKey(ALIAS, null) as PrivateKey
        return Signature.getInstance("SHA256withECDSA").run { initSign(priv); update(data); sign() }
    }

    fun verify(data: ByteArray, sig: ByteArray): Boolean = try {
        val pub = ks().getCertificate(ALIAS).publicKey
        Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update(data); verify(sig) }
    } catch (_: Throwable) { false }

    private fun pem(type: String, der: ByteArray): String =
        "-----BEGIN $type-----\n" + Base64.encodeToString(der, Base64.NO_WRAP).chunked(64).joinToString("\n") + "\n-----END $type-----\n"
}
