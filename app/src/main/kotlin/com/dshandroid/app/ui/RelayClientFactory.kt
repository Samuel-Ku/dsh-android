package com.dshandroid.app.ui

import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.lan.E2eeSocketFactory
import com.dshandroid.app.data.lan.RelayConfig
import com.dshandroid.app.data.lan.e2eeOkHttpClient
import com.dshandroid.app.settings.ConfigStore

/**
 * Builds the gateway client for a profile: a plain HTTP client, or the
 * pinned-TLS E2EE transport when a relay config is present. Extracted from
 * AppViewModel.startClient so the VM stays orchestration-only; callers
 * validate the relay config first (E2eeValidator.validate).
 */
object RelayClientFactory {
  fun build(cfg: ConfigStore.Config, relayCfg: RelayConfig?): GatewayClient {
    if (relayCfg == null) {
      return GatewayClient(baseUrl = cfg.baseUrl, token = cfg.token, clientId = cfg.clientId)
    }
    val certDer = if (relayCfg.encrypted) {
      runCatching { android.util.Base64.decode(relayCfg.certBase64, android.util.Base64.DEFAULT) }.getOrNull()
    } else null
    val factory = E2eeSocketFactory(
      relayUrl = relayCfg.relayUrl,
      routeToken = relayCfg.routeToken,
      certDer = certDer,
      pin = relayCfg.fingerprint.takeIf { relayCfg.encrypted },
      encrypted = relayCfg.encrypted,
    )
    return GatewayClient(
      baseUrl = "http://${com.dshandroid.app.data.lan.E2eeValidator.NAME}",
      token = cfg.token,
      clientId = cfg.clientId,
      httpClientOverride = e2eeOkHttpClient(factory, relayCfg.deviceSecret, relayCfg.deviceId),
    )
  }
}
