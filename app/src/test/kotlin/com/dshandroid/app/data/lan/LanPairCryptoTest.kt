package com.dshandroid.app.data.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64 as JBase64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class LanPairCryptoTest {
  private val code = "ABCDEF0123456789ABCD" // 20 hex chars
  private val tokenJson = """{"token":"tok_ABC-1234567890abcdef"}"""

  private data class ServerSide(
    val transcript: String,
    val serverProof: String,
    val serverPublic: ByteArray,
    val iv: ByteArray,
    val ciphertext: ByteArray,
    val tag: ByteArray,
  )

  /** Simulates the gateway end of the handshake exactly as the protocol dictates. */
  private fun runServer(clientPublic: ByteArray, codeForProof: String = code): ServerSide {
    val serverKeys = KeyPairGenerator.getInstance("EC").apply {
      initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    val instanceId = "0123456789abcdef0123456789abcdef"
    val challengeId = "ch-1"
    val nonce = lanHex(ByteArray(16) { it.toByte() })
    val clientPublicB64 = JBase64.getEncoder().encodeToString(clientPublic)
    val serverPublicB64 = JBase64.getEncoder().encodeToString(serverKeys.public.encoded)
    val transcript = "dsh-lan-v1\n$instanceId\n$challengeId\n$nonce\n$clientPublicB64\n$serverPublicB64"
    val codeKey = lanSha256(codeForProof.toByteArray(Charsets.UTF_8))
    val serverProof = lanHex(hmacSha256(codeKey, ("server\n" + transcript).toByteArray(Charsets.UTF_8)))

    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(serverKeys.private)
    val clientPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(clientPublic))
    agreement.doPhase(clientPub, true)
    val shared = agreement.generateSecret()
    val material = ("key\n" + transcript + "\n").toByteArray(Charsets.UTF_8) + shared
    val aesKey = hmacSha256(codeKey, material)
    val iv = ByteArray(12) { (it * 7).toByte() }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
    cipher.updateAAD(transcript.toByteArray(Charsets.UTF_8))
    val combined = cipher.doFinal(tokenJson.toByteArray(Charsets.UTF_8))
    return ServerSide(
      transcript = transcript,
      serverProof = serverProof,
      serverPublic = serverKeys.public.encoded,
      iv = iv,
      ciphertext = combined.copyOfRange(0, combined.size - 16),
      tag = combined.copyOfRange(combined.size - 16, combined.size),
    )
  }

  @Test fun fullRoundtripDecryptsToken() {
    val client = LanPairCrypto()
    val server = runServer(client.publicKeyBytes)
    val proof = client.authenticate(code, server.transcript, server.serverProof)
    val codeKey = lanSha256(code.toByteArray(Charsets.UTF_8))
    assertEquals(
      lanHex(hmacSha256(codeKey, ("client\n" + server.transcript).toByteArray(Charsets.UTF_8))),
      proof,
    )
    val decrypted = client.decrypt(server.serverPublic, server.iv, server.ciphertext, server.tag, server.transcript)
    assertEquals(tokenJson, decrypted)
  }

  @Test fun formattedCodeNormalizes() {
    val client = LanPairCrypto()
    val server = runServer(client.publicKeyBytes)
    // Lowercase + dashes/spaces must normalize to the same code.
    val formatted = "abcd ef01-2345 6789-abcd"
    val proof = client.authenticate(formatted, server.transcript, server.serverProof)
    assertTrue(proof.isNotBlank())
  }

  @Test fun wrongCodeRejected() {
    val client = LanPairCrypto()
    val server = runServer(client.publicKeyBytes)
    try {
      client.authenticate("0123456789ABCDEF0123", server.transcript, server.serverProof)
      fail("expected LanPairException")
    } catch (e: LanPairException) {
      assertEquals("PAIRING_CODE_INVALID", e.message)
    }
  }

  @Test fun malformedCodesRejected() {
    val client = LanPairCrypto()
    for (bad in listOf("", "ABC", "ABCDEF0123456789ABC", "ABCDEF0123456789ABCDE", "GHIJKL0123456789ABCD", "ZZZZZZZZZZZZZZZZZZZZ")) {
      try {
        client.authenticate(bad, "transcript", "00")
        fail("expected rejection for code '$bad'")
      } catch (e: LanPairException) {
        assertEquals("PAIRING_CODE_INVALID", e.message)
      }
    }
  }

  @Test fun decryptBeforeAuthenticateRejected() {
    val client = LanPairCrypto()
    val server = runServer(client.publicKeyBytes)
    try {
      client.decrypt(server.serverPublic, server.iv, server.ciphertext, server.tag, server.transcript)
      fail("expected LanPairException")
    } catch (e: LanPairException) {
      assertEquals("PAIRING_RESPONSE_INVALID", e.message)
    }
  }

  @Test fun decryptShapeValidationAndTamper() {
    val client = LanPairCrypto()
    val server = runServer(client.publicKeyBytes)
    client.authenticate(code, server.transcript, server.serverProof)
    // Bad IV length.
    try {
      client.decrypt(server.serverPublic, ByteArray(11), server.ciphertext, server.tag, server.transcript)
      fail("expected PAIRING_RESPONSE_INVALID for short IV")
    } catch (e: LanPairException) {
      assertEquals("PAIRING_RESPONSE_INVALID", e.message)
    }
    // Tampered ciphertext -> GCM tag failure surfaces as a crypto exception.
    val tampered = server.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
    var threw = false
    try {
      client.decrypt(server.serverPublic, server.iv, tampered, server.tag, server.transcript)
    } catch (e: Exception) {
      threw = true
    }
    assertTrue("tampered ciphertext must fail GCM", threw)
    // Transcript mismatch after authenticate.
    try {
      client.decrypt(server.serverPublic, server.iv, server.ciphertext, server.tag, server.transcript + "x")
      fail("expected PAIRING_RESPONSE_INVALID for transcript mismatch")
    } catch (e: LanPairException) {
      assertEquals("PAIRING_RESPONSE_INVALID", e.message)
    }
  }

  @Test fun lanHexKnownValues() {
    assertEquals("00ff10ab", lanHex(byteArrayOf(0x00, 0xFF.toByte(), 0x10, 0xAB.toByte())))
    assertEquals("", lanHex(ByteArray(0)))
    assertEquals(64, lanHex(lanSha256("x".toByteArray())).length)
  }
}
