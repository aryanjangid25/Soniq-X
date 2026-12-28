package com.acoustix
import java.nio.ByteBuffer
import java.security.*
import java.security.spec.*
import javax.crypto.*
import javax.crypto.spec.*

/** Ephemeral ECDH + AES-GCM. Trust comes only from the users comparing the code. */
class Pairing {
    private val pair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
    val publicKey: ByteArray = pair.public.encoded
    private var key: SecretKeySpec? = null

    fun derive(label: String): ByteArray = sha(key!!.encoded + label.toByteArray())

    fun accept(peer: ByteArray): String {
        val secret = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer)), true)
            generateSecret()
        }
        val (a, b) = listOf(publicKey, peer).sortedBy { it.joinToString("") { x -> "%02x".format(x) } }
        key = SecretKeySpec(sha(secret + a + b), "AES")
        // 64 bits: too long for an attacker to search for a colliding key in time.
        return sha(a + b).take(8).joinToString("") { "%02X".format(it) }.chunked(4).joinToString(" ")
    }
    private fun sha(x: ByteArray) = MessageDigest.getInstance("SHA-256").digest(x)

    private fun cipher(mode: Int, nonce: ByteArray, p: Packet) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(ByteBuffer.allocate(9).put(p.type).putInt(p.device).putShort(p.session).putShort(p.seq).array())
    }
    fun seal(header: Packet, plain: ByteArray): Packet {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return header.copy(payload = nonce + cipher(Cipher.ENCRYPT_MODE, nonce, header).doFinal(plain))
    }
    fun open(p: Packet): ByteArray? = if (key == null || p.payload.size < 28) null else try {
        cipher(Cipher.DECRYPT_MODE, p.payload.copyOf(12), p).doFinal(p.payload, 12, p.payload.size - 12)
    } catch (e: GeneralSecurityException) { null }
}
