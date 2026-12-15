package com.dshandroid.app.ui

import com.dshandroid.app.R

import android.content.Context
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.OperationsExecutor
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.cache.ComposerPrefsStore
import com.dshandroid.app.data.cache.NotifyPrefsStore
import com.dshandroid.app.data.cache.OperationsJournal
import com.dshandroid.app.data.cache.PeakScheduleStore
import com.dshandroid.app.data.cache.ProfilesStore
import com.dshandroid.app.data.cache.RelayStore
import com.dshandroid.app.notify.CatchUpWorker
import com.dshandroid.app.notify.RemoteNotifyService
import com.dshandroid.app.settings.ConfigStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connection section state (Step S4a of the VM split,
 * `plans/next-work-after-1.3.0.md`): gateway config/connect lifecycle,
 * profiles, realtime connection state, LAN discovery/pairing, hosts
 * overview and app-update check. Defaults mirror `AppUiState` 1:1.
 */
data class ConnectionSection(
    val config: ConfigStore.Config? = null,
    val connecting: Boolean = false,
    val connectError: String? = null,
    val profiles: List<com.dshandroid.app.data.cache.GatewayProfile> = emptyList(),
    val activeProfileId: String? = null,
    val profilesError: String? = null,
    val autoSelecting: Boolean = false,
    val realtimeConnected: Boolean = false,
    val realtimeLastFrameAt: Long? = null,
    val lanDiscovering: Boolean = false,
    val lanHosts: List<com.dshandroid.app.data.lan.LanHost> = emptyList(),
    val lanError: String? = null,
    val lanPairing: Boolean = false,
    val hostsOverview: List<HostOverviewRow> = emptyList(),
    val hostsLoading: Boolean = false,
    val appUpdate: com.dshandroid.app.data.AppUpdateInfo? = null,
    val appUpdateChecking: Boolean = false,
    val appUpdateError: String? = null,
)

/** Overlays the Connection section onto the facade state (one combine step in [AppViewModel]). */
internal fun AppUiState.withConnectionSection(s: ConnectionSection): AppUiState = copy(
    config = s.config,
    connecting = s.connecting,
    connectError = s.connectError,
    profiles = s.profiles,
    activeProfileId = s.activeProfileId,
    profilesError = s.profilesError,
    autoSelecting = s.autoSelecting,
    realtimeConnected = s.realtimeConnected,
    realtimeLastFrameAt = s.realtimeLastFrameAt,
    lanDiscovering = s.lanDiscovering,
    lanHosts = s.lanHosts,
    lanError = s.lanError,
    lanPairing = s.lanPairing,
    hostsOverview = s.hostsOverview,
    hostsLoading = s.hostsLoading,
    appUpdate = s.appUpdate,
    appUpdateChecking = s.appUpdateChecking,
    appUpdateError = s.appUpdateError,
)

/**
 * Step S4a extraction (see `plans/next-work-after-1.3.0.md`): owns the
 * gateway client and realtime lifecycle plus profiles/LAN/hosts/update
 * logic 1:1 from the former `AppViewModel` bodies. The VM init-reconcile
 * stays in the facade and calls [reconcileInitialProfile]; cross-section
 * effects (ops executor ready, prefs loaded, announcements, outbox flush,
 * pending ops, sessions refresh, frame routing, reset-all on disconnect)
 * go through constructor callbacks.
 */
class ConnectionController(
    private val scope: CoroutineScope,
    private val contextProvider: () -> Context,
    private val localize: MessageLocalizer = MessageLocalizer { id, args -> contextProvider().getString(id, *args) },
    private val store: ConfigStore,
    private val profilesStore: ProfilesStore,
    private val relayStore: RelayStore,
    private val notifyPrefsStore: NotifyPrefsStore,
    private val composerPrefsStore: ComposerPrefsStore,
    private val peakStore: PeakScheduleStore,
    private val opsJournal: OperationsJournal,
    private val appVersionProvider: () -> String,
    initialConfig: ConfigStore.Config?,
    private val onFrame: (RealtimeFrame) -> Unit,
    private val onRefreshSessions: () -> Unit,
    private val onRefreshPendingOps: () -> Unit,
    private val onLoadAnnouncements: () -> Unit,
    private val onFlushOutbox: () -> Unit,
    private val onOpsExecutorReady: (OperationsExecutor) -> Unit,
    private val onPrefsLoaded: (prefs: com.dshandroid.app.data.cache.NotifyPrefs, composerPrefs: com.dshandroid.app.data.cache.ComposerPrefs) -> Unit,
    private val onSessionsError: (String?) -> Unit,
    private val onPinnedIdsChanged: (Set<String>) -> Unit,
    private val onResetAll: () -> Unit,
    private val activeSessionsCountProvider: () -> Int,
) {
    private val _section = MutableStateFlow(ConnectionSection(config = initialConfig))
    val state: StateFlow<ConnectionSection> = _section.asStateFlow()

    /** The live gateway client; swapped on profile switches (other controllers read it via the facade's provider). */
    var client: GatewayApi? = null
        private set

    private var realtimeJob: Job? = null

    fun reset() {
        _section.value = ConnectionSection()
    }

    /**
     * Init-time profile reconcile (called from the facade init, on IO):
     * migrates a lone ConfigStore config into ProfilesStore if needed,
     * publishes profiles/active id, then re-points the plain client at the
     * active profile when stale or E2EE-relay backed.
     */
    suspend fun reconcileInitialProfile() {
        var profiles = profilesStore.load()
        val cfg = _section.value.config
        if (profiles.isEmpty() && cfg != null) {
            val migrated = com.dshandroid.app.data.cache.GatewayProfile(
                id = "default", name = "Default", baseUrl = cfg.baseUrl, token = cfg.token, clientId = cfg.clientId,
            )
            profiles = profilesStore.upsert(migrated)
            profilesStore.setActiveId(migrated.id)
        }
        val active = profilesStore.activeId()
        _section.update { it.copy(profiles = profiles, activeProfileId = active) }
        // Reconcile the plain client started above with the active
        // profile: it may be an E2EE relay profile (needs the pinned
        // transport), or ConfigStore may simply be stale relative to
        // ProfilesStore if a previous switch was interrupted.
        val activeProfile = profilesStore.loadActive()
        val stale = cfg == null || cfg.baseUrl != activeProfile?.baseUrl ||
            cfg.token != activeProfile?.token || cfg.clientId != activeProfile?.clientId
        if (activeProfile != null && (stale || relayStore.load(activeProfile.id) != null)) {
            withContext(Dispatchers.Main) {
                switchProfile(activeProfile.id)
            }
        }
    }

    // ---------- connection ----------

    fun connect(baseUrl: String, token: String) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        _section.update { it.copy(connecting = true, connectError = null) }
        scope.launch {
            try {
                val probe = GatewayClient(cleanBase, token.trim(), store.clientId())
                val health = probe.health()
                if (!health.ok || health.service != "dsh-remote") {
                    throw IllegalStateException(localize(R.string.i18n_msg_not_gateway, health.service.orEmpty(), health.status.orEmpty()))
                }
                if (!probe.authProbe()) throw IllegalStateException(localize(R.string.i18n_msg_token_rejected))
                store.save(cleanBase, token.trim())
                val cfg = ConfigStore.Config(cleanBase, token.trim(), store.clientId())
                withContext(Dispatchers.IO) {
                    val existing = profilesStore.load()
                    val sameBase = existing.firstOrNull { it.baseUrl == cleanBase }
                    val profile = com.dshandroid.app.data.cache.GatewayProfile(
                        id = sameBase?.id ?: java.util.UUID.randomUUID().toString(),
                        name = sameBase?.name ?: if (existing.isEmpty()) "Default" else cleanBase,
                        baseUrl = cleanBase, token = token.trim(), clientId = cfg.clientId,
                    )
                    val updated = profilesStore.upsert(profile)
                    profilesStore.setActiveId(profile.id)
                    _section.update { it.copy(profiles = updated, activeProfileId = profile.id) }
                }
                _section.update { it.copy(config = cfg, connecting = false) }
                startClient(cfg, connectFlow = true, profileId = _section.value.activeProfileId)
            // (legacy anchor retained for diff readability)
            } catch (e: Exception) {
                _section.update { it.copy(connecting = false, connectError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun disconnect() {
        realtimeJob?.cancel(); realtimeJob = null
        RemoteNotifyService.stop(contextProvider())
        client = null
        store.clear()
        scope.launch(Dispatchers.IO) { profilesStore.save(emptyList()) }
        reset()
        onResetAll()
    }

    fun startClient(cfg: ConfigStore.Config, connectFlow: Boolean, profileId: String? = null) {
        val relayCfg = profileId?.let { relayStore.load(it) }
        if (relayCfg != null) {
            val validationError = com.dshandroid.app.data.lan.E2eeValidator.validate(relayCfg)
            if (validationError != null) {
                onSessionsError("E2EE config invalid: $validationError")
                return
            }
        }
        val c = RelayClientFactory.build(cfg, relayCfg)
        client = c
        onOpsExecutorReady(c.operationsExecutor(opsJournal))
        onRefreshPendingOps()
        onLoadAnnouncements()
        onFlushOutbox()
        CatchUpWorker.schedulePeriodic(contextProvider())
        scope.launch(Dispatchers.IO) {
            val prefs = notifyPrefsStore.load()
            val cprefs = composerPrefsStore.load()
            onPrefsLoaded(prefs, cprefs)
            if (prefs.peaks) refreshPeakSchedule()
        }
        RemoteNotifyService.start(contextProvider())
        onRefreshSessions()
        realtimeJob?.cancel()
        realtimeJob = scope.launch {
            _section.update { it.copy(realtimeConnected = true) }
            try {
                c.realtimeEvents().collect { frame ->
                    _section.update { it.copy(realtimeConnected = true, realtimeLastFrameAt = System.currentTimeMillis()) }
                    onFrame(frame)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Realtime is best-effort (poll fallback inside the client);
                // never surface its transient failures over the sessions RPC,
                // which is the source of truth for the list.
                _section.update { it.copy(realtimeConnected = false) }
            }
        }
    }

    // ---------- HostChanged frame routing (connection-owned) ----------

    /** Returns true when the frame was a HostChanged frame handled here. */
    fun onHostChangedFrame(frame: RealtimeFrame): Boolean {
        if (frame !is RealtimeFrame.HostChanged) return false
        if (frame.type == "host/pinned-sessions-changed") {
            val arr = frame.payload["pinnedSessionIds"] as? kotlinx.serialization.json.JsonArray
            if (arr != null) {
                val ids = arr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
                onPinnedIdsChanged(ids)
            }
        }
        onRefreshSessions()
        return true
    }

    // ---------- peak pricing schedule ----------

    suspend fun refreshPeakSchedule() {
        val c = client ?: return
        val fetched = runCatching { c.peakSchedule() }.getOrNull() ?: return
        withContext(Dispatchers.IO) {
            peakStore.save(fetched, System.currentTimeMillis())
            if (fetched.enabled) {
                CatchUpWorker.schedulePeakWork(contextProvider(), fetched)
            }
        }
    }

    // ---------- profiles ----------

    fun switchProfile(id: String) {
        val profile = _section.value.profiles.firstOrNull { it.id == id } ?: return
        scope.launch(Dispatchers.IO) {
            profilesStore.setActiveId(id)
            store.save(profile.baseUrl, profile.token)
        }
        val cfg = ConfigStore.Config(profile.baseUrl, profile.token, profile.clientId)
        _section.update { it.copy(config = cfg, activeProfileId = id, profilesError = null, connecting = false) }
        RemoteNotifyService.stop(contextProvider())
        startClient(cfg, connectFlow = true, profileId = id)
    }

    fun setRelayConfig(profileId: String, relayCfg: com.dshandroid.app.data.lan.RelayConfig) {
        val error = com.dshandroid.app.data.lan.E2eeValidator.validate(relayCfg)
        if (error != null) {
            _section.update { it.copy(profilesError = localize(R.string.i18n_msg_e2ee_invalid, error)) }
            return
        }
        scope.launch(Dispatchers.IO) {
            relayStore.save(profileId, relayCfg)
            // E2EE profiles address the gateway as the pinned inner hostname.
            val profile = profilesStore.load().firstOrNull { it.id == profileId }
            if (profile != null) {
                profilesStore.upsert(profile.copy(baseUrl = "http://${com.dshandroid.app.data.lan.E2eeValidator.NAME}"))
            }
            _section.update { it.copy(profiles = profilesStore.load(), profilesError = null) }
            withContext(Dispatchers.Main) {
                if (_section.value.activeProfileId == profileId) switchProfile(profileId)
            }
        }
    }

    fun relayConfigFor(profileId: String): com.dshandroid.app.data.lan.RelayConfig? = relayStore.load(profileId)

    fun deleteProfile(id: String) {
        scope.launch(Dispatchers.IO) {
            relayStore.delete(id)
            val updated = profilesStore.delete(id)
            _section.update { it.copy(profiles = updated) }
        }
    }

    fun addProfile(name: String, baseUrl: String, token: String) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        _section.update { it.copy(profilesError = null) }
        scope.launch {
            try {
                val probeClient = GatewayClient(cleanBase, token.trim(), store.clientId())
                val result = probeClient.probe()
                if (!result.authOk) throw IllegalStateException(localize(R.string.i18n_msg_gateway_unreachable_token))
                val profile = com.dshandroid.app.data.cache.GatewayProfile(
                    id = java.util.UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { cleanBase },
                    baseUrl = cleanBase, token = token.trim(), clientId = store.clientId(),
                )
                val updated = withContext(Dispatchers.IO) { profilesStore.upsert(profile) }
                _section.update { it.copy(profiles = updated, profilesError = null) }
            } catch (e: Exception) {
                _section.update { it.copy(profilesError = e.message ?: localize(R.string.i18n_msg_add_failed)) }
            }
        }
    }

    fun autoSelectProfile() {
        val profiles = _section.value.profiles
        if (profiles.size < 2) return
        _section.update { it.copy(autoSelecting = true, profilesError = null) }
        scope.launch {
            try {
                val results = coroutineScope {
                    profiles.map { p ->
                        async {
                            val client = GatewayClient(p.baseUrl, p.token, p.clientId)
                            p.id to runCatching { client.probe() }.getOrNull()
                        }
                    }.map { it.await() }
                }
                val best = results.filter { it.second?.authOk == true }
                    .minByOrNull { it.second!!.latencyMs }
                if (best == null) {
                    _section.update { it.copy(profilesError = localize(R.string.i18n_msg_no_reachable_gateway)) }
                } else if (best.first != _section.value.activeProfileId) {
                    switchProfile(best.first)
                }
            } finally {
                _section.update { it.copy(autoSelecting = false) }
            }
        }
    }

    // ---------- LAN discovery / pairing ----------

    fun discoverLan() {
        if (_section.value.lanDiscovering) return
        _section.update { it.copy(lanDiscovering = true, lanHosts = emptyList(), lanError = null) }
        scope.launch(Dispatchers.IO) {
            try {
                val found = com.dshandroid.app.data.lan.LanDiscoveryClient(contextProvider()).discover { host ->
                    _section.update { s -> if (s.lanHosts.none { it.id == host.id }) s.copy(lanHosts = s.lanHosts + host) else s }
                }
                _section.update { it.copy(lanDiscovering = false, lanHosts = found) }
            } catch (e: com.dshandroid.app.data.lan.LanDiscoveryException) {
                _section.update { it.copy(lanDiscovering = false, lanError = e.code) }
            } catch (e: Exception) {
                _section.update { it.copy(lanDiscovering = false, lanError = e.message ?: "DISCOVERY_FAILED") }
            }
        }
    }

    fun pairLan(host: com.dshandroid.app.data.lan.LanHost, code: String) {
        _section.update { it.copy(lanPairing = true, lanError = null) }
        scope.launch(Dispatchers.IO) {
            try {
                val token = com.dshandroid.app.data.lan.LanDiscoveryClient(contextProvider()).pair(host, code)
                val profile = com.dshandroid.app.data.cache.GatewayProfile(
                    id = java.util.UUID.randomUUID().toString(),
                    name = host.name.ifBlank { host.server },
                    baseUrl = host.server, token = token, clientId = store.clientId(),
                )
                val updated = profilesStore.upsert(profile)
                profilesStore.setActiveId(profile.id)
                _section.update { s -> s.copy(lanPairing = false, profiles = updated, activeProfileId = profile.id) }
                withContext(Dispatchers.Main) { switchProfile(profile.id) }
            } catch (e: Exception) {
                _section.update { it.copy(lanPairing = false, lanError = e.message ?: "PAIRING_FAILED") }
            }
        }
    }

    // ---------- hosts overview ----------

    fun loadHostsOverview() {
        val profiles = _section.value.profiles
        if (profiles.isEmpty()) return
        _section.update { it.copy(hostsLoading = true) }
        scope.launch {
            val activeId = _section.value.activeProfileId
            val rows = profiles.map { profile ->
                scope.async {
                    val cfg = ConfigStore.Config(profile.baseUrl, profile.token, profile.clientId)
                    val relayCfg = runCatching { withContext(Dispatchers.IO) { relayStore.load(profile.id) } }.getOrNull()
                    val api = RelayClientFactory.build(cfg, relayCfg)
                    val probe = runCatching { withContext(Dispatchers.IO) { api.probe() } }.getOrNull()
                    val count = if (profile.id == activeId) activeSessionsCountProvider()
                    else runCatching { withContext(Dispatchers.IO) { api.listSessions().size } }.getOrNull()
                    HostOverviewRow(
                        profileId = profile.id,
                        name = profile.name,
                        baseUrl = profile.baseUrl,
                        active = profile.id == activeId,
                        reachable = probe?.reachable ?: false,
                        authOk = probe?.authOk ?: false,
                        latencyMs = probe?.latencyMs ?: -1L,
                        sessionCount = count,
                        error = probe?.error,
                    )
                }
            }.map { it.await() }
            _section.update { it.copy(hostsOverview = rows, hostsLoading = false) }
        }
    }

    // ---------- app update check ----------

    /** B7: checks GitHub Releases for a newer DSH Android build (own repo only). */
    fun checkAppUpdate() {
        if (_section.value.appUpdateChecking) return
        _section.update { it.copy(appUpdateChecking = true, appUpdateError = null) }
        scope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    val request = okhttp3.Request.Builder()
                        .url(com.dshandroid.app.data.appUpdateApiUrl())
                        .header("User-Agent", "DSH-Android/${appVersionProvider()}")
                        .header("Accept", "application/vnd.github+json")
                        .get()
                        .build()
                    val httpClient = okhttp3.OkHttpClient.Builder()
                        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    httpClient.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw IllegalStateException(localize(R.string.i18n_msg_update_http_failed, response.code))
                        }
                        val element = runCatching {
                            kotlinx.serialization.json.Json.parseToJsonElement(body)
                        }.getOrNull()
                        com.dshandroid.app.data.parseLatestRelease(element)
                    }
                }
                _section.update {
                    it.copy(
                        appUpdateChecking = false,
                        appUpdate = info,
                        appUpdateError = if (info == null) localize(R.string.i18n_msg_could_not_read_release) else null,
                    )
                }
            } catch (e: Exception) {
                _section.update {
                    it.copy(appUpdateChecking = false, appUpdateError = e.message ?: localize(R.string.i18n_msg_update_check_failed))
                }
            }
        }
    }
}
