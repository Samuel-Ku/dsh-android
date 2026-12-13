package com.dshandroid.app.data.lan

import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** LAN-pairing failure carrying the wire error code as its message. */
class LanPairException(message: String) : Exception(message)

private val HEX_CHARS = "0123456789abcdef".toCharArray()

/** Lowercase hex encoding (table-driven; no per-byte String.format). */
fun lanHex(bytes: ByteArray): String {
  val out = CharArray(bytes.size * 2)
  for (i in bytes.indices) {
    val v = bytes[i].toInt() and 0xFF
    out[i * 2] = HEX_CHARS[v ushr 4]
    out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
  }
  return String(out)
}

fun lanSha256(bytes: ByteArray): ByteArray =
  MessageDigest.getInstance("SHA-256").digest(bytes)

fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
  val mac = Mac.getInstance("HmacSHA256")
  mac.init(SecretKeySpec(key, "HmacSHA256"))
  return mac.doFinal(data)
}

private fun utf8(s: String): ByteArray = s.toByteArray(StandardCharsets.UTF_8)

/**
 * Ephemeral ECDH (P-256) client for LAN pairing: a random 80-bit pairing
 * code authenticates the handshake transcript (HMAC proofs), then the
 * channel key is derived from ECDH shared secret + transcript and the
 * session token arrives AES-GCM encrypted. Pure JVM (javax.crypto only) —
 * wire-compatible with the reference gateway `serveLanPair`, implemented
 * from the protocol behavior in idiomatic Kotlin.
 *
 * Stateful like the original: [authenticate] must succeed before [decrypt]
 * (it stores the code key derived from the pairing code).
 */
class LanPairCrypto {
  private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply {
    initialize(ECGenParameterSpec("secp256r1"))
  }.generateKeyPair()

  private var codeKey: ByteArray? = null
  private var authenticatedTranscript: String? = null

  /** X.509-encoded EC public key, sent to the host in the hello step. */
  val publicKeyBytes: ByteArray = keys.public.encoded

  /**
   * Verifies the server proof for [code] over [transcript] and returns the
   * client proof hex for the finish step. Code is normalized (spaces/dashes
   * stripped, uppercased) and must be exactly 20 hex chars.
   * @throws LanPairException `PAIRING_CODE_INVALID` on bad format or proof mismatch.
   */
  fun authenticate(code: String, transcript: String, serverProofHex: String): String {
    val normalized = code.replace(Regex("[\\s-]"), "").uppercase()
    if (!CODE_REGEX.matches(normalized)) throw LanPairException("PAIRING_CODE_INVALID")
    val key = lanSha256(utf8(normalized))
    val expected = lanHex(hmacSha256(key, utf8("server\n" + transcript)))
    val given = serverProofHex.lowercase()
    if (!MessageDigest.isEqual(utf8(expected), utf8(given))) {
      throw LanPairException("PAIRING_CODE_INVALID")
    }
    codeKey = key
    authenticatedTranscript = transcript
    return lanHex(hmacSha256(key, utf8("client\n" + transcript)))
  }

  /**
   * Decrypts the token payload: ECDH with the server public key, channel key
   * = HMAC(codeKey, "key\n" + transcript + "\n" + sharedSecret), AES/GCM with
   * [transcript] as AAD. Requires a prior successful [authenticate] whose
   * transcript matches [transcript].
   * @throws LanPairException `PAIRING_RESPONSE_INVALID` on shape/transcript violations.
   */
  fun decrypt(
    serverPublic: ByteArray,
    iv: ByteArray,
    ciphertext: ByteArray,
    tag: ByteArray,
    transcript: String,
  ): String {
    val key = codeKey ?: throw LanPairException("PAIRING_RESPONSE_INVALID")
    val stored = authenticatedTranscript
    if (stored != null && stored != transcript) throw LanPairException("PAIRING_RESPONSE_INVALID")
    if (iv.size != 12 || tag.size != 16 || ciphertext.size > 2048) {
      throw LanPairException("PAIRING_RESPONSE_INVALID")
    }
    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(keys.private)
    val serverKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(serverPublic))
    agreement.doPhase(serverKey, true)
    val shared = agreement.generateSecret()
    val material = utf8("key\n" + transcript + "\n") + shared
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
      Cipher.DECRYPT_MODE,
      SecretKeySpec(hmacSha256(key, material), "AES"),
      GCMParameterSpec(128, iv),
    )
    cipher.updateAAD(utf8(transcript))
    return String(cipher.doFinal(ciphertext + tag), StandardCharsets.UTF_8)
  }

  private companion object {
    val CODE_REGEX = Regex("[A-F0-9]{20}")
  }
}
