package com.example.secmon.defense

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Verifies signed defense bundles pushed by the developer.
 * Signature: ECDSA P-256 / SHA-256 over (payload bytes + version as text).
 * Paste your own public key (base64 of the X.509 DER) below. Empty means every bundle is rejected.
 */
object BundleVerifier {
    const val PINNED_PUBKEY_B64 = ""

    sealed class Result {
        object Ok : Result()
        data class Rejected(val why: String) : Result()
    }

    fun lastVersion(ctx: Context): Long =
        ctx.getSharedPreferences("bundle", Context.MODE_PRIVATE).getLong("version", 0L)

    fun status(ctx: Context): String =
        "pinned key: ${if (PINNED_PUBKEY_B64.isEmpty()) "NOT SET (all bundles rejected)" else "set"}\n" +
            "last accepted version: ${lastVersion(ctx)}"

    fun verify(ctx: Context, payload: ByteArray, sigB64: String, version: Long): Result {
        if (PINNED_PUBKEY_B64.isEmpty()) return Result.Rejected("no pinned key configured")
        if (version <= lastVersion(ctx)) return Result.Rejected("stale or rolled-back version")
        return try {
            val pub = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(Base64.decode(PINNED_PUBKEY_B64, Base64.DEFAULT)))
            val sig = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(pub)
                update(payload)
                update(version.toString().toByteArray())
            }
            if (!sig.verify(Base64.decode(sigB64, Base64.DEFAULT))) return Result.Rejected("bad signature")
            ctx.getSharedPreferences("bundle", Context.MODE_PRIVATE).edit().putLong("version", version).apply()
            Result.Ok
        } catch (e: Exception) {
            Result.Rejected("invalid signature data")
        }
    }
}
