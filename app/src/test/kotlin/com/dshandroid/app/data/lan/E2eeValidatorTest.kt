package com.dshandroid.app.data.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class E2eeValidatorTest {
  private val token = "a".repeat(43)

  private fun cfg(
    relayUrl: String = "https://relay.example.com/relay/v1/e2ee",
    routeToken: String = token,
    certBase64: String = GOOD_B64,
    fingerprint: String = E2eeValidator.fingerprint(Base64.getDecoder().decode(GOOD_B64)),
    encrypted: Boolean = true,
  ) = RelayConfig(relayUrl, routeToken, certBase64, fingerprint, encrypted)

  @Test fun fingerprintKnownVector() {
    // SHA-256("abc") — well-known test vector.
    assertEquals(
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
      E2eeValidator.fingerprint("abc".toByteArray(Charsets.UTF_8)),
    )
  }

  @Test fun validEncryptedConfig() {
    assertNull(E2eeValidator.validate(cfg()))
  }

  @Test fun pinMismatchDetected() {
    val goodPin = E2eeValidator.fingerprint(Base64.getDecoder().decode(GOOD_B64))
    val flipped = goodPin.dropLast(1) + if (goodPin.last() == '0') '1' else '0'
    assertEquals("E2EE_PIN_MISMATCH", E2eeValidator.validate(cfg(fingerprint = flipped)))
  }

  @Test fun hostnameMismatchDetected() {
    val pin = E2eeValidator.fingerprint(Base64.getDecoder().decode(NOSAN_B64))
    assertEquals(
      "E2EE_HOSTNAME_MISMATCH",
      E2eeValidator.validate(cfg(certBase64 = NOSAN_B64, fingerprint = pin)),
    )
  }

  @Test fun expiredCertRejected() {
    val pin = E2eeValidator.fingerprint(Base64.getDecoder().decode(OLD_B64))
    assertEquals(
      "INVALID_E2EE_PAIRING",
      E2eeValidator.validate(cfg(certBase64 = OLD_B64, fingerprint = pin)),
    )
  }

  @Test fun tokenAndPinShapes() {
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(routeToken = "a".repeat(42))))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(routeToken = "a".repeat(42) + "+")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(fingerprint = "xyz")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(fingerprint = "A".repeat(64))))
  }

  @Test fun urlShapes() {
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "http://relay.example.com/relay/v1/e2ee")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "https://user@relay.example.com/relay/v1/e2ee")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "https://relay.example.com/relay/v1/e2ee?x=1")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "https://relay.example.com/relay/v1/e2ee#f")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "https://relay.example.com/relay/v1/plain")))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(relayUrl = "https://relay.example.com/other")))
    assertNull(E2eeValidator.validate(cfg(relayUrl = "https://relay.example.com:8443/relay/v1/e2ee")))
  }

  @Test fun malformedCertsRejected() {
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(certBase64 = "!!!not-base64!!!")))
    assertEquals(
      "INVALID_E2EE_PAIRING",
      E2eeValidator.validate(cfg(certBase64 = Base64.getEncoder().encodeToString("hello".toByteArray()))),
    )
    val oversized = Base64.getEncoder().encodeToString(ByteArray(8193))
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(cfg(certBase64 = oversized)))
  }

  @Test fun plainModeSkipsCertChecks() {
    val plain = cfg(
      relayUrl = "https://relay.example.com/relay/v1/plain",
      certBase64 = "!!!garbage!!!",
      fingerprint = "garbage",
      encrypted = false,
    )
    assertNull(E2eeValidator.validate(plain))
    // Plain mode still enforces URL + token shape.
    assertEquals("INVALID_E2EE_PAIRING", E2eeValidator.validate(plain.copy(routeToken = "short")))
    assertEquals(
      "INVALID_E2EE_PAIRING",
      E2eeValidator.validate(plain.copy(relayUrl = "https://relay.example.com/relay/v1/e2ee")),
    )
  }

  @Test fun upgradeResponseValidation() {
    val okHeader = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: dsh-e2ee-v1\r\nConnection: Upgrade\r\n\r\n"
    assertEquals(101, validateUpgradeResponse(okHeader, encrypted = true))
    val okPlain = "HTTP/1.1 101 Switching Protocols\r\nUPGRADE: DSH-RELAY-PLAIN-V1\r\n\r\n"
    assertEquals(101, validateUpgradeResponse(okPlain, encrypted = false))
    // Wrong token for the mode.
    try {
      validateUpgradeResponse(okHeader, encrypted = false)
      fail("expected E2eeRelayException")
    } catch (e: E2eeRelayException) {
      assertEquals(101, e.status) // status parsed even on token mismatch; code default
    }
    // Plain 403 rejection.
    try {
      validateUpgradeResponse("HTTP/1.1 403 Forbidden\r\nContent-Length: 2\r\n\r\n{}", encrypted = true)
      fail("expected E2eeRelayException")
    } catch (e: E2eeRelayException) {
      assertEquals(403, e.status)
      assertEquals("E2EE_RELAY_REJECTED", e.code)
    }
  }

  @Test fun parseRelayRejectionExtractsCodeAndRetry() {
    val header = "HTTP/1.1 503 Service Unavailable\r\nRetry-After: 2\r\nContent-Length: 30\r\n\r\n"
    val withBody = parseRelayRejection(header, """{"error":"E2EE_PAIRING_EXPIRED"}""")
    assertEquals(503, withBody.status)
    assertEquals("E2EE_PAIRING_EXPIRED", withBody.code)
    assertEquals(2000L, withBody.retryAfterMs)

    val noBody = parseRelayRejection(header)
    assertEquals("E2EE_RELAY_REJECTED", noBody.code)
    assertEquals(2000L, noBody.retryAfterMs)

    val badBody = parseRelayRejection("HTTP/1.1 400 Bad Request\r\n\r\n", """{"error":"lowercase"}""")
    assertEquals(400, badBody.status)
    assertEquals("E2EE_RELAY_REJECTED", badBody.code)
    assertEquals(0L, badBody.retryAfterMs)
  }

  @Test fun e2eeDnsResolvesDummyHostToLoopback() {
    val addrs = e2eeDns.lookup(E2eeValidator.NAME)
    assertEquals(1, addrs.size)
    assertEquals("127.0.0.1", addrs[0].hostAddress)
  }

  @Test fun decodeBase64BasicVectors() {
    assertEquals("Man", String(E2eeValidator.decodeBase64Basic("TWFu"), Charsets.US_ASCII))
    assertEquals("Ma", String(E2eeValidator.decodeBase64Basic("TWE="), Charsets.US_ASCII))
    assertEquals("M", String(E2eeValidator.decodeBase64Basic("TQ=="), Charsets.US_ASCII))
    assertEquals("Ma", String(E2eeValidator.decodeBase64Basic("TWE"), Charsets.US_ASCII))
    assertEquals("", String(E2eeValidator.decodeBase64Basic(""), Charsets.US_ASCII))
  }

  @Test fun decodeBase64BasicRejectsInvalid() {
    // Padding placement must be canonical (java.util.Base64 basic semantics);
    // non-zero trailing bits are accepted like the JDK decoder ("AB" -> 0x00).
    assertEquals(0, E2eeValidator.decodeBase64Basic("AB")[0].toInt())
    for (bad in listOf("TWFu ", "TW Fu", "TW=u", "TQ===", "TQ=", "TWE==", "TWFu=", "A", "TWF*")) {
      try {
        E2eeValidator.decodeBase64Basic(bad)
        org.junit.Assert.fail("expected rejection for <" + bad + ">")
      } catch (_: IllegalArgumentException) {
        // expected
      }
    }
  }

  private companion object {
    // Self-signed EC fixtures generated with keytool:
    // GOOD: CN+SAN dsh-remote-e2ee.local, validity 2026→2036.
    // NOSAN: CN=other.local, no SAN. OLD: SAN present but expired 2020-01-02.
    const val GOOD_B64 =
      "MIIBejCCASCgAwIBAgIJAMlj2+aDkmmhMAoGCCqGSM49BAMDMCAxHjAcBgNVBAMTFWRzaC1yZW1vdGUtZTJlZS5sb2NhbDAeFw0yNjEyMTMxNDQzMzlaFw0zNjEyMTAxNDQzMzlaMCAxHjAcBgNVBAMTFWRzaC1yZW1vdGUtZTJlZS5sb2NhbDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABMXynZigVjishFOmMpfi7WH9J8k497CbYGAC9CwwB6cCHQTPa3rgtfQGEwxhYYiebwMMVSqZou7/FKlYi9THfXCjQzBBMB0GA1UdDgQWBBQroowqwkWpCJOknHWhj3IKYFTPdTAgBgNVHREEGTAXghVkc2gtcmVtb3RlLWUyZWUubG9jYWwwCgYIKoZIzj0EAwMDSAAwRQIhAKDyp8oAJDWqvcxu1eGM0NunMRyYG/ax43bSfrPkaYXEAiAygdmZycNhQgWk3H2GGy5UU1GWwbHlejB6TKISZw0vKw=="
    const val NOSAN_B64 =
      "MIIBQzCB6qADAgECAgkAhBrhIap627owCgYIKoZIzj0EAwMwFjEUMBIGA1UEAxMLb3RoZXIubG9jYWwwHhcNMjYxMjEzMTQ0MzQ4WhcNMzYxMjEwMTQ0MzQ4WjAWMRQwEgYDVQQDEwtvdGhlci5sb2NhbDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABGtva4f72koQCjeldsqfHp1BEnB5AnsV3E2ihHYhbHM8UdEn7kYrjClsQhB92BYTHNeRFUJdJsqy38XyccFlksajITAfMB0GA1UdDgQWBBQn7ipq71LkvHo1nwcXnhQqhL3+4TAKBggqhkjOPQQDAwNIADBFAiBKQShLYJ6kb4MQBJ+usaAR5Kwq0XXCou9q5ffDDEqwqgIhALFQIrV8rCGNZzGUOVpC+QE/0h2AsoBYERlsl2qjvJIr"
    const val OLD_B64 =
      "MIIBejCCASCgAwIBAgIJAMcggUEEm957MAoGCCqGSM49BAMDMCAxHjAcBgNVBAMTFWRzaC1yZW1vdGUtZTJlZS5sb2NhbDAeFw0xOTEyMzEyMzAwMDBaFw0yMDAxMDEyMzAwMDBaMCAxHjAcBgNVBAMTFWRzaC1yZW1vdGUtZTJlZS5sb2NhbDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABNM5m2yE8kQ1Abdi9rvSD2wqAx+sUF6ZeDvR5a1znxC4QMqLhxQXdqvNS5wn9DJ48DO/9TxUY5ZxIup+2eumudijQzBBMB0GA1UdDgQWBBTPVUomS0m8QjcTpy5uhB4a/O83mzAgBgNVHREEGTAXghVkc2gtcmVtb3RlLWUyZWUubG9jYWwwCgYIKoZIzj0EAwMDSAAwRQIgYJhGMdXB6gXPXMprDlwQTOg0GeTQ8TAFzqWmvZG+30wCIQCuMS3hYwpmwpgdUt/BPsyUjYZ+AepTWJ7HM7gnr7uFdg=="
  }
}
