package com.cleantv.app.adb

import android.content.Context
import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Generates, stores, and formats an RSA-2048 keypair compatible with the
 * AOSP ADB authentication protocol (AUTH_SIGNATURE & AUTH_RSAPUBLICKEY).
 */
class AdbCrypto(context: Context) {

    private val privFile = File(context.filesDir, "adbkey.pk8")
    private val pubFile = File(context.filesDir, "adbkey.x509")
    val keyPair: KeyPair = loadOrCreateKeyPair()

    private fun loadOrCreateKeyPair(): KeyPair {
        if (privFile.exists() && pubFile.exists()) {
            try {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                return KeyPair(pub, priv)
            } catch (_: Exception) {
                // Regenerate if corrupted
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(KEY_LENGTH_BITS)
        val kp = kpg.generateKeyPair()
        privFile.writeBytes(kp.private.encoded)
        pubFile.writeBytes(kp.public.encoded)
        return kp
    }

    /**
     * Signs the 20-byte ADB challenge token using PKCS#1 v1.5 padding
     * with the SHA-1 DigestInfo ASN.1 prefix.
     */
    fun signToken(token: ByteArray): ByteArray {
        val privateKey = keyPair.private as RSAPrivateKey
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        // Build PKCS#1 type 1 block: 0x00 0x01 [0xFF...] 0x00 [DigestInfo] [token]
        val blockSize = KEY_LENGTH_BYTES
        val payloadLen = SIGNATURE_PADDING.size + token.size
        val padded = ByteArray(blockSize)
        padded[0] = 0x00
        padded[1] = 0x01
        val padEnd = blockSize - payloadLen - 1
        for (i in 2 until padEnd) {
            padded[i] = 0xFF.toByte()
        }
        padded[padEnd] = 0x00
        System.arraycopy(SIGNATURE_PADDING, 0, padded, padEnd + 1, SIGNATURE_PADDING.size)
        System.arraycopy(token, 0, padded, padEnd + 1 + SIGNATURE_PADDING.size, token.size)
        return cipher.doFinal(padded)
    }

    /**
     * Encodes the RSA public key in the exact AOSP RSAPublicKey C-struct format,
     * Base64-encoded and null-terminated with the identifier suffix.
     */
    fun getAdbPublicKeyPayload(identifier: String = "clean-tv@android"): ByteArray {
        val pub = keyPair.public as RSAPublicKey
        val n = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val r = BigInteger.ONE.shiftLeft(KEY_LENGTH_BITS)
        val rr = r.multiply(r).mod(n)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32)

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(KEY_LENGTH_WORDS)
        buf.putInt(n0inv.toInt())

        // Write modulus n as 64 little-endian uint32s
        var temp = n
        for (i in 0 until KEY_LENGTH_WORDS) {
            buf.putInt(temp.and(UINT32_MASK).toInt())
            temp = temp.shiftRight(32)
        }

        // Write rr as 64 little-endian uint32s
        temp = rr
        for (i in 0 until KEY_LENGTH_WORDS) {
            buf.putInt(temp.and(UINT32_MASK).toInt())
            temp = temp.shiftRight(32)
        }

        buf.putInt(pub.publicExponent.toInt())

        val b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        val full = "$b64 $identifier\u0000"
        return full.toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val KEY_LENGTH_BITS = 2048
        private const val KEY_LENGTH_BYTES = KEY_LENGTH_BITS / 8
        private const val KEY_LENGTH_WORDS = KEY_LENGTH_BYTES / 4
        private val UINT32_MASK = BigInteger("FFFFFFFF", 16)

        // ASN.1 DigestInfo prefix for SHA-1
        private val SIGNATURE_PADDING = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
    }
}
