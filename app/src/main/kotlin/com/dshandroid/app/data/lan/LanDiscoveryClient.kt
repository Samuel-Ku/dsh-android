package com.dshandroid.app.data.lan

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Base64
import com.dshandroid.app.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom

/** Discovery/pairing failure carrying the stable error code as its message. */
class LanDiscoveryException(val code: String) : Exception(code)

/** One discovered DSH host on the LAN. */
data class LanHost(
  val id: String,
  val instanceId: String,
  val name: String,
  val server: String,
)

private val INSTANCE_ID_REGEX = Regex("[a-f0-9]{32}")
private val TOKEN_REGEX = Regex("[A-Za-z0-9_-]{16,256}")

/**
 * Validates one discovery reply datagram (pure JVM — no Android types):
 * size ≤ 512, type/version/nonce match, instanceId is 32 lowercase hex,
 * port in 1..65535, source is IPv4 on the same subnet as [myIp]/[prefix].
 * Name is trimmed and capped at 40 chars (default "DSH Remote").
 * Returns null for anything that does not validate.
 */
fun parseLanReply(
  bytes: ByteArray,
  nonce: String,
  sourceIp: InetAddress,
  myIp: ByteArray,
  prefix: Int,
): LanHost? {
  if (bytes.size > 512) return null
  if (sourceIp !is Inet4Address) return null
  val source = sourceIp.address
  if (source.size != 4 || myIp.size != 4) return null
  val p = prefix.coerceIn(0, 32)
  for (bit in 0 until p) {
    val mask = 1 shl (7 - bit % 8)
    if ((source[bit / 8].toInt() and mask) != (myIp[bit / 8].toInt() and mask)) return null
  }
  val obj = runCatching {
    Json.parseToJsonElement(String(bytes, Charsets.UTF_8)).jsonObject
  }.getOrNull() ?: return null
  if (obj.str("type") != "dsh-remote-host") return null
  if (obj.lngVersion() != 1L) return null
  if (obj.str("nonce") != nonce) return null
  val instance = obj.str("instanceId") ?: return null
  if (!INSTANCE_ID_REGEX.matches(instance)) return null
  val port = obj.lngPort() ?: return null
  if (port !in 1..65535) return null
  val server = "http://${sourceIp.hostAddress}:$port"
  val name = (obj.str("name") ?: "DSH Remote").trim().take(40).ifBlank { "DSH Remote" }
  return LanHost(id = "$instance@$server", instanceId = instance, name = name, server = server)
}

private fun JsonObject.lngVersion(): Long? =
  (this["version"] as? kotlinx.serialization.json.JsonPrimitive)?.let {
    it.longOrNullCompat() ?: it.content.toLongOrNull()
  }

private fun JsonObject.lngPort(): Long? =
  (this["port"] as? kotlinx.serialization.json.JsonPrimitive)?.let {
    it.longOrNullCompat() ?: it.content.toLongOrNull()
  }

private fun kotlinx.serialization.json.JsonPrimitive.longOrNullCompat(): Long? =
  runCatching { content.toLong() }.getOrNull()

/**
 * Six-second, user-initiated Wi-Fi host discovery + LAN pairing, speaking the
 * reference gateway's UDP-broadcast discovery and /api/lan-pair handshake.
 * No subnet sweeping and no persistent discovery service: one broadcast
 * request (re-sent every 1.5s) on the bound Wi-Fi network, replies validated
 * by [parseLanReply]. Pairing re-resolves the Wi-Fi network per call, so it
 * works whether invoked right after [discover] or much later.
 */
class LanDiscoveryClient(private val context: Context) {
  private val json = Json { ignoreUnknownKeys = true }

  /**
   * Broadcasts discovery requests for 6 seconds, invoking [onFound] for each
   * newly validated host (deduped by instance@server, max 32).
   * @throws LanDiscoveryException `WIFI_REQUIRED` / `DISCOVERY_FAILED` / `NETWORK_PERMISSION_REQUIRED`
   */
  suspend fun discover(onFound: (LanHost) -> Unit): List<LanHost> = withContext(Dispatchers.IO) {
    val (network, address) = findWifi()
      ?: throw LanDiscoveryException("WIFI_REQUIRED")
    val hosts = LinkedHashMap<String, LanHost>()
    var socket: DatagramSocket? = null
    var processBound = false
    try {
      val transport = DatagramSocket(null)
      socket = transport
      try {
        network.bindSocket(transport)
      } catch (e: Exception) {
        // Some OEM/VPN combinations reject per-socket binding (EPERM) even with
        // CHANGE_NETWORK_STATE granted. Fall back to binding the whole process
        // to the Wi-Fi network for the duration of discovery; if that also
        // fails, a plain socket pinned to the Wi-Fi interface address works
        // because the LAN subnet route already points at wlan0.
        android.util.Log.w("LanDiscovery", "bindSocket failed, falling back to bindProcessToNetwork", e)
        val manager = context.getSystemService(ConnectivityManager::class.java)
        if (manager != null && manager.bindProcessToNetwork(network)) {
          processBound = true
        } else {
          // Plain socket: bind() to the Wi-Fi address below sources traffic
          // from wlan0, and the LAN subnet route points there regardless of VPN.
          android.util.Log.w("LanDiscovery", "bindProcessToNetwork failed, using plain socket bound to Wi-Fi address")
        }
      }
      transport.broadcast = true
      transport.soTimeout = 500
      transport.bind(InetSocketAddress(address.address, 0))

      val nonce = lanHex(ByteArray(16).also { SecureRandom().nextBytes(it) })
      val request = buildJsonObject {
        put("type", "dsh-remote-discover")
        put("version", 1)
        put("nonce", nonce)
        put("padding", " ".repeat(320))
      }.toString().toByteArray(Charsets.UTF_8)

      val myIp = address.address.address
      val prefix = address.prefixLength
      val broadcast = broadcastAddress(myIp, prefix)
      val target = InetAddress.getByAddress(broadcast)

      val deadlineNs = System.nanoTime() + 6_000_000_000L
      var nextSendNs = 0L
      while (System.nanoTime() < deadlineNs) {
        currentCoroutineContext().ensureActive()
        val nowNs = System.nanoTime()
        if (nowNs >= nextSendNs) {
          transport.send(DatagramPacket(request, request.size, target, DISCOVERY_PORT))
          nextSendNs = nowNs + 1_500_000_000L
        }
        val packet = DatagramPacket(ByteArray(513), 513)
        try {
          transport.receive(packet)
        } catch (_: SocketTimeoutException) {
          continue
        }
        if (packet.length > 512) continue
        val host = parseLanReply(
          bytes = packet.data.copyOf(packet.length),
          nonce = nonce,
          sourceIp = packet.address ?: continue,
          myIp = myIp,
          prefix = prefix,
        ) ?: continue
        if (host.id !in hosts && hosts.size < MAX_HOSTS) {
          hosts[host.id] = host
          onFound(host)
        }
      }
      hosts.values.toList()
    } catch (e: CancellationException) {
      throw e
    } catch (e: SecurityException) {
      throw LanDiscoveryException("NETWORK_PERMISSION_REQUIRED")
    } catch (e: LanDiscoveryException) {
      throw e
    } catch (e: Exception) {
      android.util.Log.e("LanDiscovery", "discover failed", e)
      throw LanDiscoveryException("DISCOVERY_FAILED")
    } finally {
      socket?.close()
      if (processBound) {
        context.getSystemService(ConnectivityManager::class.java)?.bindProcessToNetwork(null)
      }
    }
  }

  /**
   * Pairs with [host] using the 20-hex-char code shown by the host UI and
   * returns the issued session token. Re-resolves the Wi-Fi network itself.
   * @throws LanPairException `PAIRING_CODE_INVALID` / `PAIRING_CLOSED` (HTTP 410) /
   *   `PAIRING_FAILED` / `PAIRING_RESPONSE_INVALID`
   * @throws LanDiscoveryException `WIFI_REQUIRED` when no Wi-Fi network is available
   */
  suspend fun pair(host: LanHost, code: String): String = withContext(Dispatchers.IO) {
    val (network, _) = findWifi() ?: throw LanDiscoveryException("WIFI_REQUIRED")
    val crypto = LanPairCrypto()
    val nonce = lanHex(ByteArray(16).also { SecureRandom().nextBytes(it) })
    val clientPublic = Base64.encodeToString(crypto.publicKeyBytes, Base64.NO_WRAP)

    val hello = postPair(network, host.server, buildJsonObject {
      put("step", "hello")
      put("instanceId", host.instanceId)
      put("nonce", nonce)
      put("clientPublic", clientPublic)
    })
    val serverPublicB64 = hello.str("serverPublic") ?: throw LanPairException("PAIRING_RESPONSE_INVALID")
    val challengeId = hello.str("challengeId") ?: throw LanPairException("PAIRING_RESPONSE_INVALID")
    val serverProof = hello.str("serverProof") ?: throw LanPairException("PAIRING_RESPONSE_INVALID")

    val transcript = "dsh-lan-v1\n${host.instanceId}\n$challengeId\n$nonce\n$clientPublic\n$serverPublicB64"
    val proof = crypto.authenticate(code, transcript, serverProof)

    val finish = postPair(network, host.server, buildJsonObject {
      put("step", "finish")
      put("challengeId", challengeId)
      put("proof", proof)
    })
    val iv = decodeB64(finish.str("iv") ?: throw LanPairException("PAIRING_RESPONSE_INVALID"))
    val ciphertext = decodeB64(finish.str("ciphertext") ?: throw LanPairException("PAIRING_RESPONSE_INVALID"))
    val tag = decodeB64(finish.str("tag") ?: throw LanPairException("PAIRING_RESPONSE_INVALID"))
    val serverPublic = decodeB64(serverPublicB64)
    val plaintext = try {
      crypto.decrypt(serverPublic, iv, ciphertext, tag, transcript)
    } catch (e: LanPairException) {
      throw e
    } catch (e: Exception) {
      android.util.Log.e("LanDiscovery", "pair decrypt failed", e)
      throw LanPairException("PAIRING_FAILED")
    }
    val token = runCatching { json.parseToJsonElement(plaintext).jsonObject.str("token") }.getOrNull()
    if (token == null || !TOKEN_REGEX.matches(token)) throw LanPairException("PAIRING_RESPONSE_INVALID")
    token
  }

  // -- internals ---------------------------------------------------------------

  /** First Wi-Fi network carrying an IPv4 link address, or null. */
  @Suppress("DEPRECATION") // allNetworks: no non-deprecated enumeration pre-API 31 callback flow
  private fun findWifi(): Pair<Network, LinkAddress>? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    for (network in manager.allNetworks) {
      val caps = manager.getNetworkCapabilities(network) ?: continue
      if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
      val props = manager.getLinkProperties(network) ?: continue
      for (candidate in props.linkAddresses) {
        if (candidate.address is Inet4Address) return network to candidate
      }
    }
    return null
  }

  /** POSTs one lan-pair step; maps HTTP failures to LanPairException codes. */
  private fun postPair(network: Network, server: String, body: JsonObject): JsonObject {
    val connection = (network.openConnection(URL("$server/api/lan-pair")) as HttpURLConnection)
    try {
      connection.instanceFollowRedirects = false
      connection.connectTimeout = 5_000
      connection.readTimeout = 10_000
      connection.requestMethod = "POST"
      connection.doOutput = true
      connection.setRequestProperty("Content-Type", "application/json")
      val bytes = body.toString().toByteArray(Charsets.UTF_8)
      connection.setFixedLengthStreamingMode(bytes.size)
      connection.outputStream.use { it.write(bytes) }
      val code = connection.responseCode
      if (code != 200) {
        throw LanPairException(if (code == 410) "PAIRING_CLOSED" else "PAIRING_FAILED")
      }
      val out = ByteArrayOutputStream()
      connection.inputStream.use { input ->
        val buf = ByteArray(1024)
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          if (out.size() + n > 4096) throw LanPairException("PAIRING_RESPONSE_INVALID")
          out.write(buf, 0, n)
        }
      }
      return runCatching { json.parseToJsonElement(String(out.toByteArray(), Charsets.UTF_8)).jsonObject }.getOrNull()
        ?: throw LanPairException("PAIRING_RESPONSE_INVALID")
    } finally {
      connection.disconnect()
    }
  }

  private fun decodeB64(s: String): ByteArray = try {
    Base64.decode(s, Base64.DEFAULT)
  } catch (e: Exception) {
    throw LanPairException("PAIRING_RESPONSE_INVALID")
  }

  private fun broadcastAddress(ip: ByteArray, prefix: Int): ByteArray {
    val out = ip.copyOf()
    val p = prefix.coerceIn(0, 32)
    for (bit in p until 32) {
      out[bit / 8] = (out[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
    }
    return out
  }

  private companion object {
    const val DISCOVERY_PORT: Int = 8788
    const val MAX_HOSTS: Int = 32
  }
}
