package com.ashesremain.velox.net

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The locks of v0.2.4, the same ones on phone and PC (Crypto.cs): P-256 keys (public ones as 64 raw bytes), ECDSA
 * signatures over SHA-256, ECDH, HKDF-SHA256 and AES-256-GCM. No Android in here, so it's tested against the PC's
 * code on its own.
 */
object Crypto {
    val rnd = SecureRandom()
    fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun un64(s: String): ByteArray = try { Base64.getDecoder().decode(s) } catch (_: Exception) { ByteArray(0) }
    fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").let { d -> parts.forEach { p -> d.update(p) }; d.digest() }

    fun newPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private fun fixed(v: BigInteger): ByteArray { val b = v.toByteArray(); return if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b }
    /** x and y, 32 bytes each. */
    fun raw(k: PublicKey): ByteArray { val w = (k as ECPublicKey).w; return fixed(w.affineX) + fixed(w.affineY) }
    private val params: ECParameterSpec by lazy { AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java) }
    fun pub(raw: ByteArray): PublicKey {
        require(raw.size == 64) { "bad key" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(BigInteger(1, raw.copyOfRange(0, 32)), BigInteger(1, raw.copyOfRange(32, 64))), params))
    }
    /** An ASN.1 signature, as every platform makes it. */
    fun verify(rawPub: ByteArray, data: ByteArray, sig: ByteArray): Boolean = try {
        Signature.getInstance("SHA256withECDSA").run { initVerify(pub(rawPub)); update(data); verify(sig) }
    } catch (_: Exception) { false }

    fun agree(mine: KeyPair, theirRaw: ByteArray): ByteArray = KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(pub(theirRaw), true); generateSecret() }

    fun hkdf(secret: ByteArray, salt: ByteArray, info: String): ByteArray {
        fun mac(k: ByteArray, d: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(d) }
        return mac(mac(salt, secret), info.toByteArray() + byteArrayOf(1))          // one block: 32 bytes
    }

    /** 12 random bytes, then the locked data with its 16-byte seal. */
    fun seal(key: ByteArray, data: ByteArray, about: String): ByteArray {
        val iv = random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); c.updateAAD(about.toByteArray())
        return iv + c.doFinal(data)
    }
    /** Null when it was changed on the way, or locked with another key. */
    fun open(key: ByteArray, box: ByteArray, about: String): ByteArray? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, box, 0, 12)); c.updateAAD(about.toByteArray())
        c.doFinal(box, 12, box.size - 12)
    } catch (_: Exception) { null }

    /** How fast one core locks data here, for the later decision about locking whole files. */
    fun speed(): Double {
        val k = random(32); val d = ByteArray(1 shl 20); val t0 = System.nanoTime(); var n = 0
        while (System.nanoTime() - t0 < 150_000_000L) { seal(k, d, ""); n++ }
        return n * d.size / 1e6 / ((System.nanoTime() - t0) / 1e9)
    }

    /** Smaller first: both sides put the two halves in the same order. */
    fun less(a: ByteArray, b: ByteArray): Boolean { for (i in a.indices) { val x = a[i].toInt() and 0xFF; val y = b[i].toInt() and 0xFF; if (x != y) return x < y }; return false }

    /**
     * What two devices agree on at a meeting. Each side is its device key (64), a throwaway key (64) and a random number
     * (16). [code]: six digits, the same on both screens if nobody stands in between; [key]: locks what goes between them.
     */
    class Met(val key: ByteArray, val code: String)
    class Side(val pub: ByteArray, val eph: ByteArray, val nonce: ByteArray) {
        val all get() = pub + eph + nonce
        /** Told before anything else, so nobody can pick a number that makes the code fit. */
        val commit get() = sha("velox-commit".toByteArray(), all)
    }
    fun meet(mine: Side, myEph: KeyPair, theirs: Side): Met {
        val first = if (less(mine.pub, theirs.pub)) mine else theirs; val second = if (first === mine) theirs else mine
        val h = sha("velox-meet".toByteArray(), first.all, second.all)
        val n = ((h[0].toLong() and 0xFF) shl 24 or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)) % 1_000_000
        val d = n.toString().padStart(6, '0')
        return Met(hkdf(agree(myEph, theirs.eph), h, "velox-key"), d.substring(0, 3) + " " + d.substring(3))
    }
    /** What a device signs with its own key: everything of this meeting that's its own, and the other side's promise. */
    fun signed(mine: Side, theirCommit: ByteArray) = "velox-auth".toByteArray() + mine.all + theirCommit
}
