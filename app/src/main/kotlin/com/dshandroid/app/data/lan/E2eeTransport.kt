package com.dshandroid.app.data.lan

import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.CertificateParsingException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** Static config for one E2EE/plain relay route. */
data class RelayConfig(
  val relayUrl: String,
  val routeToken: String,
  val certBase64: String,
  val fingerprint: String,
  val encrypted: Boolean = true,
  /** Per-device pairing secret (v2), sent inner as X-DSH-Relay-Device. */
  val deviceSecret: String? = null,
  /** Device id from the pairing record; header value is `<deviceId>.<deviceSecret>`. */
  val deviceId: String? = null,
)

/** Broker rejection during the relay upgrade (carries HTTP status + error code). */
class E2eeRelayException(val status: Int, val code: String) : Exception(code)

/** Pure parse of a relay rejection: status, error code, Retry-After (ms). */
data class RelayRejection(val status: Int, val code: String, val retryAfterMs: Long)

private val ERROR_CODE_REGEX = Regex(""""error"\s*:\s*"([A-Z0-9_]{3,64})"""")

/**
 * Parses a relay rejection header block (+ optional error body) without
 * touching the network. Status comes from the status line; code from the
 * body's "error" field when present (default E2EE_RELAY_REJECTED);
 * retryAfterMs from Retry-After seconds ×1000.
 */
fun parseRelayRejection(header: String, body: String? = null): RelayRejection {
  val status = header.lineSequence().firstOrNull()
    ?.split(' ', limit = 3)?.getOrNull(1)?.toIntOrNull() ?: 0
  var retryAfterMs = 0L
  val lower = header.lowercase()
  val retryAt = lower.indexOf("\r\nretry-after:")
  if (retryAt >= 0) {
    val start = retryAt + "\r\nretry-after:".length
    val end = header.indexOf('\r', start)
    if (end > start) {
      retryAfterMs = (header.substring(start, end).trim().toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1000L
    }
  }
  val code = body?.let { ERROR_CODE_REGEX.find(it)?.groupValues?.get(1) } ?: "E2EE_RELAY_REJECTED"
  return RelayRejection(status = status, code = code, retryAfterMs = retryAfterMs)
}

/**
 * Validates an upgrade response header block: must be 101 with the expected
 * Upgrade token line. Returns the HTTP status (101) on success.
 * @throws E2eeRelayException with the parsed rejection otherwise.
 */
fun validateUpgradeResponse(header: String, encrypted: Boolean): Int {
  val token = if (encrypted) "dsh-e2ee-v1" else "dsh-relay-plain-v1"
  val rejection = parseRelayRejection(header)
  if (rejection.status == 101 && header.lowercase().contains("\r\nupgrade: $token\r\n")) {
    return 101
  }
  throw E2eeRelayException(rejection.status, rejection.code)
}

/** Pairing/config validation + pinned-certificate verification for relay routes. */
object E2eeValidator {
  const val NAME = "dsh-remote-e2ee.local"

  private val TOKEN_REGEX = Regex("[A-Za-z0-9_-]{43}")
  private val PIN_REGEX = Regex("[a-f0-9]{64}")

  /** Lowercase hex SHA-256 over the DER bytes. */
  fun fingerprint(certDer: ByteArray): String = lanHex(lanSha256(certDer))

  /**
   * Standard Base64 decode with java.util.Base64 basic-decoder semantics,
   * API 24-safe (java.util.Base64 needs API 26+ on Android). Unpadded final
   * groups accepted; when padding is present it must be canonical (total
   * length a multiple of 4 with the exact pad count); whitespace and
   * invalid characters rejected; non-zero trailing bits are ignored like
   * the JDK decoder. Throws [IllegalArgumentException].
   */
  internal fun decodeBase64Basic(s: String): ByteArray {
    val values = IntArray(128) { -1 }
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    for (i in alphabet.indices) values[alphabet[i].code] = i
    var padding = 0
    for (c in s) {
      if (c == '=') padding++ else if (padding > 0) throw IllegalArgumentException("bad base64 padding")
    }
    if (padding > 2) throw IllegalArgumentException("bad base64 padding")
    val coreLength = s.length - padding
    if (coreLength % 4 == 1) throw IllegalArgumentException("bad base64 length")
    if (padding > 0) {
      val expected = (4 - coreLength % 4) % 4
      if (s.length % 4 != 0 || padding != expected) throw IllegalArgumentException("bad base64 padding")
    }
    val out = ByteArray(coreLength * 6 / 8)
    var acc = 0
    var accBits = 0
    var outPos = 0
    for (i in 0 until coreLength) {
      val c = s[i]
      val v = if (c.code < 128) values[c.code] else -1
      if (v < 0) throw IllegalArgumentException("bad base64 char")
      acc = (acc shl 6) or v
      accBits += 6
      if (accBits >= 8) {
        accBits -= 8
        out[outPos++] = (acc shr accBits).toByte()
      }
    }
    return out
  }

  /**
   * Validates [cfg] fully (without any network): URL shape, route token,
   * and — encrypted mode only — pin format, certificate parseability/size,
   * fingerprint match, validity window, and SAN dNS == [NAME].
   * @return null when valid, else one of
   *   `INVALID_E2EE_PAIRING` | `E2EE_PIN_MISMATCH` | `E2EE_HOSTNAME_MISMATCH`.
   *   Plain mode skips all certificate checks.
   */
  fun validate(cfg: RelayConfig): String? {
    val uri = try {
      URI(cfg.relayUrl)
    } catch (_: Exception) {
      return "INVALID_E2EE_PAIRING"
    }
    val expectedPath = if (cfg.encrypted) "/relay/v1/e2ee" else "/relay/v1/plain"
    if (!"https".equals(uri.scheme, ignoreCase = true) ||
      uri.host == null ||
      uri.rawUserInfo != null ||
      uri.rawQuery != null ||
      uri.rawFragment != null ||
      uri.rawPath != expectedPath
    ) {
      return "INVALID_E2EE_PAIRING"
    }
    if (!TOKEN_REGEX.matches(cfg.routeToken)) return "INVALID_E2EE_PAIRING"
    if (!cfg.encrypted) return null

    val pin = cfg.fingerprint
    if (!PIN_REGEX.matches(pin)) return "INVALID_E2EE_PAIRING"
    val der = try {
      decodeBase64Basic(cfg.certBase64)
    } catch (_: Exception) {
      return "INVALID_E2EE_PAIRING"
    }
    if (der.size > 8192) return "INVALID_E2EE_PAIRING"
    val cert = parseCert(der) ?: return "INVALID_E2EE_PAIRING"
    if (!MessageDigest.isEqual(fingerprint(der).toByteArray(StandardCharsets.US_ASCII), pin.toByteArray(StandardCharsets.US_ASCII))) {
      return "E2EE_PIN_MISMATCH"
    }
    return try {
      verifyPinned(cert, pin)
      null
    } catch (e: CertificateException) {
      when (e.message) {
        "E2EE_PIN_MISMATCH", "E2EE_HOSTNAME_MISMATCH" -> e.message
        else -> "INVALID_E2EE_PAIRING" // validity-window failures land here
      }
    }
  }

  /**
   * Verifies one peer certificate against the pin: validity window,
   * SHA-256 fingerprint equality (constant-time), SAN dNS contains [NAME].
   * @throws CertificateException with message E2EE_PIN_MISMATCH / E2EE_HOSTNAME_MISMATCH,
   *   or a validity CertificateException from checkValidity().
   */
  internal fun verifyPinned(cert: X509Certificate, pin: String) {
    cert.checkValidity()
    val fp = lanHex(lanSha256(cert.encoded))
    if (!MessageDigest.isEqual(fp.toByteArray(StandardCharsets.US_ASCII), pin.toByteArray(StandardCharsets.US_ASCII))) {
      throw CertificateException("E2EE_PIN_MISMATCH")
    }
    val sans = try {
      cert.subjectAlternativeNames
    } catch (_: CertificateParsingException) {
      null
    }
    val named = sans?.any { entry ->
      entry.size >= 2 && (entry[0] as? Int) == 2 &&
        NAME.equals(entry[1] as? String ?: "", ignoreCase = true)
    } ?: false
    if (!named) throw CertificateException("E2EE_HOSTNAME_MISMATCH")
  }

  internal fun parseCert(der: ByteArray): X509Certificate? = try {
    CertificateFactory.getInstance("X.509")
      .generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
  } catch (_: Exception) {
    null
  }
}

/**
 * SocketFactory producing pre-established relay channels: one outer TLS
 * connection to the broker, an HTTP Upgrade handshake, then (encrypted
 * mode) a layered inner TLS 1.3 connection with certificate pinning.
 * OkHttp pooling reuses ONE persistent inner channel for HTTP; WebSocket
 * calls get their own socket from the same factory. Base URL for such
 * profiles is plain `http://dsh-remote-e2ee.local` — encryption is the
 * inner TLS itself.
 *
 * Better than the original per-request channel setup: the upgrade +
 * handshake cost is paid once per pooled connection, not per request.
 */
class E2eeSocketFactory(
  private val relayUrl: String,
  private val routeToken: String,
  private val certDer: ByteArray?,
  private val pin: String?,
  private val encrypted: Boolean = true,
) : SocketFactory() {

  override fun createSocket(): java.net.Socket = connectInner()

  override fun createSocket(host: String?, port: Int): java.net.Socket = connectInner()

  override fun createSocket(host: InetAddress?, port: Int): java.net.Socket = connectInner()

  override fun createSocket(
    host: String?,
    port: Int,
    localHost: InetAddress?,
    localPort: Int,
  ): java.net.Socket = connectInner()

  override fun createSocket(
    host: InetAddress?,
    port: Int,
    localHost: InetAddress?,
    localPort: Int,
  ): java.net.Socket = connectInner()

  /**
   * Establishes one relay channel (outer TLS + upgrade + optional inner TLS).
   * @throws E2eeRelayException on broker rejection (with status + code)
   * @throws IOException on transport/handshake/pinning failures
   */
  fun connectInner(): java.net.Socket {
    val uri = try {
      URI(relayUrl)
    } catch (_: Exception) {
      throw IOException("INVALID_E2EE_PAIRING")
    }
    val host = uri.host ?: throw IOException("INVALID_E2EE_PAIRING")
    val port = if (uri.port < 0) 443 else uri.port

    if (encrypted) {
      val der = certDer ?: throw IOException("INVALID_E2EE_PAIRING")
      val p = pin ?: throw IOException("INVALID_E2EE_PAIRING")
      val cert = E2eeValidator.parseCert(der) ?: throw IOException("INVALID_E2EE_PAIRING")
      try {
        E2eeValidator.verifyPinned(cert, p)
      } catch (e: CertificateException) {
        throw IOException(e.message ?: "E2EE_PEER_REJECTED")
      }
    }

    val outer = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket() as SSLSocket
    try {
      outer.connect(InetSocketAddress(host, port), 10_000)
      outer.soTimeout = 10_000
      val outerParams = outer.sslParameters
      outerParams.endpointIdentificationAlgorithm = "HTTPS"
      outer.sslParameters = outerParams
      outer.startHandshake()

      val upgradeToken = if (encrypted) "dsh-e2ee-v1" else "dsh-relay-plain-v1"
      val path = if (encrypted) "/relay/v1/e2ee" else "/relay/v1/plain"
      val hostHeader = if (port == 443) host else "$host:$port"
      val request = "GET $path HTTP/1.1\r\n" +
        "Host: $hostHeader\r\n" +
        "Connection: Upgrade\r\n" +
        "Upgrade: $upgradeToken\r\n" +
        "Authorization: DSHRelay $routeToken\r\n" +
        "\r\n"
      outer.outputStream.write(request.toByteArray(StandardCharsets.US_ASCII))
      outer.outputStream.flush()

      // Byte-at-a-time header read: NO buffered/pushback wrapper here —
      // buffered bytes would be lost when the layered socket takes over.
      val header = readHeaderBytes(outer.inputStream)
      try {
        validateUpgradeResponse(header, encrypted)
      } catch (e: E2eeRelayException) {
        val body = readRejectionBody(outer.inputStream, header)
        val rejection = parseRelayRejection(header, body)
        throw E2eeRelayException(rejection.status, rejection.code)
      }

      if (!encrypted) return outer

      val p = pin!!
      val ctx = SSLContext.getInstance("TLS")
      ctx.init(null, arrayOf(pinningTrustManager(p)), SecureRandom())
      val layered = ctx.socketFactory.createSocket(outer, E2eeValidator.NAME, 443, true) as SSLSocket
      try {
        if (!layered.supportedProtocols.contains("TLSv1.3")) {
          throw IOException("E2EE_TLS13_UNAVAILABLE")
        }
        val lp = layered.sslParameters
        lp.endpointIdentificationAlgorithm = null
        lp.serverNames = listOf(SNIHostName(E2eeValidator.NAME))
        lp.protocols = arrayOf("TLSv1.3")
        layered.sslParameters = lp
        layered.startHandshake()
        val session = layered.session
        if (session.protocol != "TLSv1.3") throw IOException("E2EE_TLS13_REQUIRED")
        val peer = session.peerCertificates.firstOrNull() as? X509Certificate
          ?: throw IOException("E2EE_PEER_REJECTED")
        try {
          E2eeValidator.verifyPinned(peer, p)
        } catch (e: CertificateException) {
          throw IOException(e.message ?: "E2EE_PEER_REJECTED")
        }
        return layered
      } catch (e: Exception) {
        try { layered.close() } catch (_: Exception) {}
        throw e
      }
    } catch (e: Exception) {
      try { outer.close() } catch (_: Exception) {}
      throw e
    }
  }

  private fun pinningTrustManager(pin: String): X509TrustManager = object : X509TrustManager {
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
      throw CertificateException("CLIENT_NOT_SUPPORTED")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
      val first = chain?.firstOrNull() ?: throw CertificateException("EMPTY_CHAIN")
      try {
        E2eeValidator.verifyPinned(first, pin)
      } catch (e: Exception) {
        throw CertificateException("E2EE_PEER_REJECTED", e)
      }
    }
  }

  /** Reads until CRLFCRLF (cap 16384, ~10s deadline); ISO-8859-1 decode. */
  private fun readHeaderBytes(input: InputStream): String {
    val out = ByteArrayOutputStream()
    var state = 0
    val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    val end = byteArrayOf(13, 10, 13, 10)
    while (out.size() < 16_384) {
      if (System.nanoTime() > deadlineNs) throw IOException("E2EE_HEADER_TIMEOUT")
      val b = input.read()
      if (b < 0) throw IOException("E2EE_HEADER_CLOSED")
      out.write(b)
      state = if (b == end[state].toInt()) state + 1 else if (b == 13) 1 else 0
      if (state == 4) return out.toString(StandardCharsets.ISO_8859_1.name())
    }
    throw IOException("E2EE_HEADER_TOO_LARGE")
  }

  /** Reads a small rejection body per Content-Length (≤2048), or null. */
  private fun readRejectionBody(input: InputStream, header: String): String? {
    val lower = header.lowercase()
    val at = lower.indexOf("\r\ncontent-length:")
    if (at < 0) return null
    val start = at + "\r\ncontent-length:".length
    val end = header.indexOf('\r', start)
    if (end <= start) return null
    val len = header.substring(start, end).trim().toIntOrNull() ?: return null
    if (len <= 0 || len > 2048) return null
    val data = ByteArray(len)
    var offset = 0
    while (offset < len) {
      val n = input.read(data, offset, len - offset)
      if (n < 0) break
      offset += n
    }
    return String(data, 0, offset, StandardCharsets.UTF_8)
  }
}

/** OkHttp client over the relay socket factory (same timeouts as GatewayClient). */
/**
 * OkHttp resolves the request host before invoking the socket factory, so
 * the dummy E2EE host must resolve locally; the factory ignores the
 * address and dials the relay instead.
 */
val e2eeDns: okhttp3.Dns = object : okhttp3.Dns {
  override fun lookup(hostname: String): List<java.net.InetAddress> =
    if (hostname == E2eeValidator.NAME) {
      listOf(java.net.InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
    } else {
      okhttp3.Dns.SYSTEM.lookup(hostname)
    }
}

fun e2eeOkHttpClient(factory: E2eeSocketFactory, deviceSecret: String? = null, deviceId: String? = null): OkHttpClient {
  val builder = OkHttpClient.Builder()
    .dns(e2eeDns)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .pingInterval(20, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .socketFactory(factory)
  if (!deviceSecret.isNullOrBlank()) {
    val deviceHeader = if (!deviceId.isNullOrBlank()) "$deviceId.$deviceSecret" else deviceSecret
    builder.addInterceptor { chain ->
      chain.proceed(
        chain.request().newBuilder().header("X-DSH-Relay-Device", deviceHeader).build(),
      )
    }
  }
  return builder.build()
}
