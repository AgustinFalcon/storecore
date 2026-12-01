package com.storecore.loyalty.domain

import java.nio.ByteBuffer
import java.security.MessageDigest

/** E30 nullable framing. The existing E2 encoder and its public behavior stay unchanged. */
object LoyaltyCanonicalFrames {
    fun hash(fields: List<String?>): LoyaltyFingerprint {
        val digest = MessageDigest.getInstance("SHA-256")
        fun frameLength(length: Int) { digest.update(ByteBuffer.allocate(4).putInt(length).array()) }
        frameLength(fields.size)
        fields.forEach { field ->
            if (field == null) frameLength(-1)
            else {
                val bytes = try { field.loyaltyCanonicalUtf8() }
                catch (failure: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Invalid canonical UTF-8", failure) }
                frameLength(bytes.size)
                digest.update(bytes)
            }
        }
        return requireNotNull(LoyaltyFingerprint.fromWire(digest.digest().joinToString("") { "%02x".format(it) }))
    }
}
