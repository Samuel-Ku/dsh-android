package com.dshandroid.app.data.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class ParseLanReplyTest {
  private val nonce = "0123456789abcdef0123456789abcdef"
  private val instance = "fedcba9876543210fedcba9876543210"
  private val myIp = byteArrayOf(192.toByte(), 168.toByte(), 1, 5)

  private fun ip(a: Int, b: Int, c: Int, d: Int) =
    InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))

  private fun reply(
    type: String = "dsh-remote-host",
    version: Long = 1,
    replyNonce: String = nonce,
    instanceId: String = instance,
    port: Long = 3080,
    name: String? = "My Host",
    pad: Int = 0,
  ): ByteArray {
    val nameJson = if (name == null) "" else ""","name":"$name""""
    val json = """{"type":"$type","version":$version,"nonce":"$replyNonce","instanceId":"$instanceId","port":$port$nameJson,"padding":"${" ".repeat(pad)}"}"""
    return json.toByteArray(Charsets.UTF_8)
  }

  @Test fun validReply() {
    val host = parseLanReply(reply(name = "  Studio PC  "), nonce, ip(192, 168, 1, 20), myIp, 24)!!
    assertEquals("$instance@http://192.168.1.20:3080", host.id)
    assertEquals(instance, host.instanceId)
    assertEquals("Studio PC", host.name)
    assertEquals("http://192.168.1.20:3080", host.server)
  }

  @Test fun identityMismatchesRejected() {
    assertNull(parseLanReply(reply(replyNonce = "ffffffffffffffffffffffffffffffff"), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(type = "other"), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(version = 2), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(instanceId = instance.uppercase()), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(instanceId = instance.dropLast(1)), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(instanceId = "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"), nonce, ip(192, 168, 1, 20), myIp, 24))
  }

  @Test fun portRangeEnforced() {
    assertNull(parseLanReply(reply(port = 0), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(reply(port = 65536), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertEquals(1, parseLanReply(reply(port = 1), nonce, ip(192, 168, 1, 20), myIp, 24)?.let { 1 })
    assertEquals(1, parseLanReply(reply(port = 65535), nonce, ip(192, 168, 1, 20), myIp, 24)?.let { 1 })
  }

  @Test fun subnetChecks() {
    assertNull(parseLanReply(reply(), nonce, ip(192, 168, 2, 20), myIp, 24))
    assertLanHost(parseLanReply(reply(), nonce, ip(192, 168, 2, 20), myIp, 16))
    // /32 requires identical address; differing source is rejected.
    assertNull(parseLanReply(reply(), nonce, ip(192, 168, 1, 20), myIp, 32))
    assertLanHost(parseLanReply(reply(), nonce, ip(192, 168, 1, 5), myIp, 32))
  }

  private fun assertLanHost(h: LanHost?) {
    org.junit.Assert.assertNotNull(h)
  }

  @Test fun oversizeAndGarbageRejected() {
    // Valid JSON padded beyond 512 bytes must be rejected on size alone.
    assertNull(parseLanReply(reply(pad = 600), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply("not json".toByteArray(), nonce, ip(192, 168, 1, 20), myIp, 24))
    assertNull(parseLanReply(ByteArray(0), nonce, ip(192, 168, 1, 20), myIp, 24))
    val v6 = InetAddress.getByAddress(ByteArray(16))
    assertNull(parseLanReply(reply(), nonce, v6, myIp, 24))
  }

  @Test fun nameDefaultsAndTruncates() {
    assertEquals("DSH Remote", parseLanReply(reply(name = null), nonce, ip(192, 168, 1, 20), myIp, 24)!!.name)
    val longName = "x".repeat(50)
    assertEquals(40, parseLanReply(reply(name = longName), nonce, ip(192, 168, 1, 20), myIp, 24)!!.name.length)
  }
}
