package com.dshandroid.app.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dshandroid.app.MainActivity
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.settings.ConfigStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlin.random.Random

private const val RECEIVER_TAG = "RemoteNotifyAction"

/**
 * The one background receiver: a single `dataSync` foreground service over
 * the gateway's merged realtime stream ([GatewayApi.realtimeEvents] owns the
 * mux/host merge, WS pins and poll fallback). Decisions live in
 * [NotifyPolicy]; this class owns Android effects only. Lead wiring
 * (manifest, [setAppForeground], permission request, [start]/[stop]) is in
 * docs/NOTIFICATIONS-DESIGN.md.
 */
class RemoteNotifyService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val frames = Channel<RealtimeFrame>(Channel.UNLIMITED)
  private var collectJob: Job? = null
  private var currentConfig: ConfigStore.Config? = null
  private val seen = LinkedHashSet<String>() // dedupe keys (alerted + tombstoned), bounded
  private val activeAlerts = LinkedHashMap<String, Int>() // dedupe key -> notification id
  private val runningSessions = LinkedHashSet<String>() // observed-running gate for task alerts
  private var foregroundText = DEFAULT_FOREGROUND_TEXT

  override fun onCreate() {
    super.onCreate()
    createChannels()
    scope.launch { processLoop() }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }
    try {
      startForegroundCompat(buildForegroundNotification(foregroundText))
    } catch (e: RuntimeException) {
      Log.w(TAG, "startForeground failed: ${e.javaClass.simpleName}")
      stopSelf()
      return START_NOT_STICKY
    }
    setRunning(true)
    val cfg = ConfigStore(this).load()
    if (cfg == null) {
      Log.w(TAG, "no saved gateway config; collector not started")
      stopSelf()
      return START_NOT_STICKY
    }
    val identityChanged = currentConfig?.let { it.baseUrl != cfg.baseUrl || it.token != cfg.token } ?: true
    if (identityChanged) clearSessionState()
    currentConfig = cfg
    if (identityChanged || collectJob?.isActive != true) startCollector(cfg)
    return START_STICKY
  }

  override fun onDestroy() {
    setRunning(false)
    currentConfig = null
    scope.cancel()
    super.onDestroy()
  }

  /**
   * Android 15 (API 35) invokes this when the cumulative dataSync budget is
   * exhausted (never dispatched on older releases). Stop cleanly; only a
   * visible activity can restart the receiver, which integration does on resume.
   */
  override fun onTimeout(startId: Int, foregroundServiceType: Int) {
    Log.w(TAG, "dataSync budget exhausted (startId=$startId type=$foregroundServiceType); stopping")
    setRunning(false)
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun startCollector(cfg: ConfigStore.Config) {
    collectJob?.cancel()
    val api: GatewayApi = GatewayClient(cfg.baseUrl, cfg.token, cfg.clientId) // seam: only impl today
    collectJob = scope.launch {
      var attempt = 0
      while (isActive) {
        try {
          api.realtimeEvents().collect { frame ->
            attempt = 0
            frames.send(frame)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "realtime stream ended (${e.javaClass.simpleName}); backing off")
        }
        if (!isActive) break
        // The merged stream is not expected to finish; any exit reconnects here.
        delay(NotifyPolicy.backoffDelayMs(attempt++, Random.nextDouble(), isPowerSaver()))
      }
    }
  }

  /** Coalesces bursts into one flush instead of one alert per frame. */
  private suspend fun processLoop() {
    while (currentCoroutineContext().isActive) {
      val batch = mutableListOf(frames.receive())
      withTimeoutOrNull(NotifyPolicy.BATCH_WINDOW_MS) {
        while (true) batch += frames.receive()
      }
      flush(batch)
    }
  }

  private fun flush(batch: List<RealtimeFrame>) {
    // Presence preferences are re-read per flush (cheap small file) so toggles
    // in Settings take effect without restarting the service.
    val prefs = com.dshandroid.app.data.cache.NotifyPrefsStore(java.io.File(cacheDir, "dsh_cache")).load()
    // Pass 1: resolutions first, tombstoned in `seen`, so a request resolved
    // inside this batch can never be announced by it.
    for (frame in batch) when (frame) {
      is RealtimeFrame.ApprovalResolved -> {
        cancelAlert(NotifyPolicy.dedupeKeyOf(frame))
        dedupeAdd(NotifyPolicy.dedupeKeyOf(frame))
      }
      is RealtimeFrame.QuestionResolved -> {
        cancelAlert(NotifyPolicy.dedupeKeyOf(frame))
        dedupeAdd(NotifyPolicy.dedupeKeyOf(frame))
      }
      else -> Unit
    }
    // Pass 2: observed-running markers. Only starts are recorded here;
    // completions own removal, so `agent/status: false` just before its
    // `turn/end` in the same batch cannot gate the alert out.
    for (frame in batch) when (frame) {
      is RealtimeFrame.SessionEvent -> when (frame.event.type) {
        "turn/start" -> boundedAdd(runningSessions, frame.sessionId, 64)
        "agent/status" -> if (frame.event.data.flag("running") == true) boundedAdd(runningSessions, frame.sessionId, 64)
        else -> Unit
      }
      is RealtimeFrame.HostChanged ->
        if (frame.type == "host/session-status" && frame.payload.flag("running") == true) {
          boundedAdd(runningSessions, frame.payload.textField("sessionId").orEmpty(), 64)
        }
      else -> Unit
    }
    // Pass 3: actionable requests.
    for (frame in batch) when (frame) {
      is RealtimeFrame.ApprovalRequested ->
        if (NotifyPolicy.decide(frame, isAppForeground(), seen, prefs = prefs) == NotifyPolicy.Decision.NOTIFY) {
          dedupeAdd(NotifyPolicy.dedupeKeyOf(frame))
          postApproval(frame)
        }
      is RealtimeFrame.QuestionRequested ->
        if (NotifyPolicy.decide(frame, isAppForeground(), seen, prefs = prefs) == NotifyPolicy.Decision.NOTIFY) {
          dedupeAdd(NotifyPolicy.dedupeKeyOf(frame))
          postQuestion(frame)
        }
      else -> Unit
    }
    // Pass 4: task completions, collapsed per session (worst severity wins)
    // and across sessions into one summary when several land together.
    val completions = LinkedHashMap<String, Int>()
    for (frame in batch) {
      val candidate = completionOf(frame) ?: continue
      if (candidate.sessionId.isBlank()) continue
      val wasRunning = candidate.sessionId in runningSessions
      val key = NotifyPolicy.dedupeKeyOf(frame)
      val decision = NotifyPolicy.shouldNotify(
        candidate.effectiveType, isAppForeground(), key, seen, candidate.isReplay, wasRunning, prefs,
      )
      if (wasRunning) runningSessions.remove(candidate.sessionId) // run consumed either way
      if (decision == NotifyPolicy.Decision.NOTIFY || decision == NotifyPolicy.Decision.SUPPRESS_FOREGROUND) dedupeAdd(key)
      if (decision == NotifyPolicy.Decision.NOTIFY) {
        val severity = NotifyPolicy.taskSeverity(candidate.effectiveType)
        val previous = completions[candidate.sessionId]
        if (previous == null || severity > previous) completions[candidate.sessionId] = severity
      }
    }
    when {
      completions.size == 1 -> postTask(completions.keys.single(), completions.values.single())
      completions.size > 1 -> postSummary(completions.keys.toList())
    }
    updateForegroundText()
  }

  private data class TaskCandidate(val sessionId: String, val effectiveType: String, val isReplay: Boolean)

  private fun completionOf(frame: RealtimeFrame): TaskCandidate? = when (frame) {
    is RealtimeFrame.SessionEvent -> {
      if (!NotifyPolicy.isTaskCompletion(frame.event.type)) null else {
        val reasonKind = (frame.event.data["reason"] as? JsonObject)?.textField("kind")
        val effective = if (frame.event.type == "turn/end" && reasonKind == "error") "agent/error" else frame.event.type
        TaskCandidate(frame.sessionId, effective, frame.replay)
      }
    }
    is RealtimeFrame.HostChanged -> {
      val sid = frame.payload.textField("sessionId")
      if (frame.type == "host/agent-error" && sid != null) TaskCandidate(sid, frame.type, false) else null
    }
    else -> null
  }

  private fun postApproval(frame: RealtimeFrame.ApprovalRequested) {
    if (!canNotify()) return
    val key = NotifyPolicy.dedupeKeyOf(frame) ?: return
    val notificationId = NotifyPolicy.notificationId(key)
    activeAlerts[key] = notificationId
    val body = frame.toolName?.takeIf { it.isNotBlank() } ?: frame.reason?.takeIf { it.isNotBlank() }
      ?: "An approval is waiting in a session."
    val notification = alertBuilder(CH_ALERT, "Approval requested", body, frame.sessionId, frame.rpcId, notificationId)
      .addAction(approvalAction(frame, notificationId, allowed = true))
      .addAction(approvalAction(frame, notificationId, allowed = false))
      .build()
    notifySafely(notificationId, notification)
  }

  private fun postQuestion(frame: RealtimeFrame.QuestionRequested) {
    if (!canNotify()) return
    val key = NotifyPolicy.dedupeKeyOf(frame) ?: return
    val notificationId = NotifyPolicy.notificationId(key)
    activeAlerts[key] = notificationId
    val first = frame.questions.firstOrNull()
    val body = first?.question?.takeIf { it.isNotBlank() } ?: first?.header?.takeIf { it.isNotBlank() }
      ?: "A question is waiting in a session."
    notifySafely(notificationId, alertBuilder(CH_ALERT, "Question for you", body, frame.sessionId, frame.rpcId, notificationId).build())
  }

  private fun postTask(sessionId: String, severity: Int) {
    if (!canNotify()) return
    val title = when (severity) {
      3 -> "Session stopped with an error"
      2 -> "Goal completed"
      else -> "Session finished"
    }
    val notificationId = NotifyPolicy.notificationId("t:$sessionId:latest") // one slot per session
    notifySafely(notificationId, alertBuilder(CH_TASK, title, sessionLabel(sessionId), sessionId, null, notificationId).build())
  }

  private fun postSummary(sessionIds: List<String>) {
    if (!canNotify()) return
    val labels = sessionIds.take(3).joinToString(", ") { sessionLabel(it) }
    val builder = alertBuilder(CH_TASK, "${sessionIds.size} sessions finished", labels, null, null, NotifyPolicy.SUMMARY_NOTIFICATION_ID)
    notifySafely(NotifyPolicy.SUMMARY_NOTIFICATION_ID, builder.build())
  }

  private fun alertBuilder(channel: String, title: String, body: String, sessionId: String?, rpcId: String?, notificationId: Int): NotificationCompat.Builder =
    NotificationCompat.Builder(this, channel)
      .setSmallIcon(android.R.drawable.stat_notify_chat)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setContentIntent(openPendingIntent(sessionId, rpcId, notificationId))
      .setAutoCancel(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_MESSAGE)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPriority(NotificationCompat.PRIORITY_HIGH)

  private fun approvalAction(frame: RealtimeFrame.ApprovalRequested, notificationId: Int, allowed: Boolean): NotificationCompat.Action {
    val intent = Intent(this, NotifyActionReceiver::class.java).apply {
      action = if (allowed) ACTION_APPROVE else ACTION_REJECT
      putExtra(EXTRA_RPC_ID, frame.rpcId)
      putExtra(EXTRA_SESSION_ID, frame.sessionId)
      putExtra(EXTRA_APPROVAL_ID, frame.approvalId)
      putExtra(EXTRA_ALLOWED, allowed)
      putExtra(EXTRA_NOTIFICATION_ID, notificationId)
    }
    val pending = PendingIntent.getBroadcast(this, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val icon = if (allowed) android.R.drawable.ic_menu_save else android.R.drawable.ic_menu_delete // labels carry meaning
    return NotificationCompat.Action.Builder(icon, if (allowed) "Allow once" else "Reject", pending).build()
  }

  private fun openPendingIntent(sessionId: String?, rpcId: String?, requestCode: Int): PendingIntent {
    val intent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      if (!sessionId.isNullOrBlank()) putExtra(EXTRA_SESSION_ID, sessionId)
      if (!rpcId.isNullOrBlank()) putExtra(EXTRA_RPC_ID, rpcId)
    }
    return PendingIntent.getActivity(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  }

  private fun dedupeAdd(key: String?) {
    key?.takeIf { it.isNotBlank() }?.let { boundedAdd(seen, it, NotifyPolicy.MAX_SEEN_KEYS) }
  }

  /** Adds [key] to an insertion-ordered set, evicting oldest entries past [max]. */
  private fun boundedAdd(set: MutableSet<String>, key: String, max: Int) {
    if (key.isBlank()) return
    set.add(key)
    while (set.size > max) {
      val iterator = set.iterator()
      if (!iterator.hasNext()) break
      iterator.next()
      iterator.remove()
    }
  }

  private fun cancelAlert(key: String?) {
    if (key == null) return
    activeAlerts.remove(key)?.let { cancelNotification(it) }
  }

  private fun clearSessionState() {
    seen.clear()
    activeAlerts.values.forEach { cancelNotification(it) }
    activeAlerts.clear()
    runningSessions.clear()
  }

  private fun updateForegroundText() {
    val pending = activeAlerts.size
    val text = if (pending > 0) "$pending waiting for your reply" else DEFAULT_FOREGROUND_TEXT
    if (text == foregroundText) return
    foregroundText = text
    try {
      notificationManager()?.notify(NotifyPolicy.FOREGROUND_NOTIFICATION_ID, buildForegroundNotification(text))
    } catch (e: RuntimeException) {
      Log.w(TAG, "foreground update failed: ${e.javaClass.simpleName}")
    }
  }

  private fun createChannels() = createChannels(this)

  private fun buildForegroundNotification(text: String): Notification =
    NotificationCompat.Builder(this, CH_FOREGROUND)
      .setSmallIcon(android.R.drawable.stat_notify_chat)
      .setContentTitle("DSH Android")
      .setContentText(text)
      .setContentIntent(openPendingIntent(null, null, NotifyPolicy.FOREGROUND_NOTIFICATION_ID))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setShowWhen(false)
      .build()

  private fun startForegroundCompat(notification: Notification) {
    if (Build.VERSION.SDK_INT >= 29) {
      startForeground(NotifyPolicy.FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      @Suppress("DEPRECATION")
      startForeground(NotifyPolicy.FOREGROUND_NOTIFICATION_ID, notification)
    }
  }

  private fun canNotify(): Boolean = canNotify(this)

  private fun notifySafely(notificationId: Int, notification: Notification) {
    try {
      notificationManager()?.notify(notificationId, notification)
    } catch (e: RuntimeException) {
      Log.w(TAG, "notify($notificationId) failed: ${e.javaClass.simpleName}")
    }
  }

  private fun cancelNotification(notificationId: Int) {
    notificationManager()?.cancel(notificationId)
  }

  private fun notificationManager(): NotificationManager? =
    getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

  private fun isPowerSaver(): Boolean =
    (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

  private fun sessionLabel(sessionId: String): String =
    if (sessionId.length > 8) "…" + sessionId.takeLast(8) else sessionId.ifBlank { "Session" }

  private fun JsonObject?.flag(name: String): Boolean? =
    (this?.get(name) as? JsonPrimitive)?.booleanOrNull

  private fun JsonObject?.textField(name: String): String? =
    (this?.get(name) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

  companion object {
    const val ACTION_START = "com.dshandroid.app.notify.action.START"
    const val ACTION_STOP = "com.dshandroid.app.notify.action.STOP"
    const val ACTION_APPROVE = "com.dshandroid.app.notify.action.APPROVE"
    const val ACTION_REJECT = "com.dshandroid.app.notify.action.REJECT"
    const val EXTRA_SESSION_ID = "com.dshandroid.app.notify.extra.SESSION_ID"
    const val EXTRA_RPC_ID = "com.dshandroid.app.notify.extra.RPC_ID"
    const val EXTRA_APPROVAL_ID = "com.dshandroid.app.notify.extra.APPROVAL_ID"
    const val EXTRA_ALLOWED = "com.dshandroid.app.notify.extra.ALLOWED"
    const val EXTRA_NOTIFICATION_ID = "com.dshandroid.app.notify.extra.NOTIFICATION_ID"
    private const val TAG = "RemoteNotify"
    private const val CH_FOREGROUND = "dsh_notify_foreground"
    private const val CH_ALERT = "dsh_notify_attention"
    private const val CH_TASK = "dsh_notify_tasks"
    private const val DEFAULT_FOREGROUND_TEXT = "Listening for approvals and session activity"

    @Volatile
    private var runningState = false

    @Volatile
    private var foregroundState = false

    /** True between a successful startForeground and destroy/timeout. */
    val isRunning: Boolean get() = runningState

    private fun setRunning(value: Boolean) {
      runningState = value
    }

    /** Foreground seam: lead calls this from MainActivity onStart/onStop. While true, task alerts are suppressed (UI shows outcomes live). */
    fun setAppForeground(foreground: Boolean) {
      foregroundState = foreground
    }

    fun isAppForeground(): Boolean = foregroundState

    /** Creates the three notification channels (shared by the service instance and [postTestNotification]). */
    fun createChannels(context: Context) {
      if (Build.VERSION.SDK_INT < 26) return
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val channels = listOf(
        NotificationChannel(CH_FOREGROUND, "Background alerts", NotificationManager.IMPORTANCE_LOW).apply { description = "Connection status of the background receiver" },
        NotificationChannel(CH_ALERT, "Approvals & questions", NotificationManager.IMPORTANCE_HIGH).apply { description = "Requests that need your answer" },
        NotificationChannel(CH_TASK, "Session activity", NotificationManager.IMPORTANCE_HIGH).apply {
          description = "Sessions that finished, completed a goal, or errored"
          enableVibration(true)
        },
      )
      channels.forEach { manager.createNotificationChannel(it) }
    }

    /** Notification gates (master switch, POST_NOTIFICATIONS on API 33+, alert-channel importance). */
    fun canNotify(context: Context): Boolean {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
      if (!manager.areNotificationsEnabled()) return false
      if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) {
        return false
      }
      if (Build.VERSION.SDK_INT >= 26) {
        val alert = manager.getNotificationChannel(CH_ALERT)
        if (alert != null && alert.importance == NotificationManager.IMPORTANCE_NONE) return false
      }
      return true
    }

    /**
     * Ticket #9 diagnostics check: posts a clearly-labeled TEST notification
     * through the same alert channel + builder shape as approval alerts
     * ([RemoteNotifyService.alertBuilder]), but with no actions attached and
     * independent of the approvals/questions/task presence prefs — it only
     * proves permission + channel + delivery work. Returns true when the
     * notification was handed to the manager.
     */
    fun postTestNotification(context: Context): Boolean {
      createChannels(context)
      if (!canNotify(context)) return false
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
      val title = "TEST notification — DSH Android"
      val body = "This is a test from Diagnostics. If you see this, notification permission, channel and delivery work."
      val openIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val pending = PendingIntent.getActivity(
        context,
        NotifyPolicy.TEST_NOTIFICATION_ID,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val notification = NotificationCompat.Builder(context, CH_ALERT)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setContentIntent(pending)
        .setAutoCancel(true)
        .setOnlyAlertOnce(false)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()
      return try {
        manager.notify(NotifyPolicy.TEST_NOTIFICATION_ID, notification)
        true
      } catch (e: RuntimeException) {
        Log.w(TAG, "test notification failed: ${e.javaClass.simpleName}")
        false
      }
    }

    /** Idempotent start; logs instead of throwing when the platform refuses a background start. */
    fun start(context: Context) {
      try {
        ContextCompat.startForegroundService(context, Intent(context, RemoteNotifyService::class.java).setAction(ACTION_START))
      } catch (e: Exception) {
        Log.w(TAG, "could not start foreground service: ${e.javaClass.simpleName}")
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, RemoteNotifyService::class.java))
    }
  }
}

/**
 * Allow/Reject notification actions (`exported=false`, immutable
 * PendingIntents only). Answers via [GatewayApi.respondApproval]
 * (`allowed-once` / `rejected`); cancels the alert on acceptance, keeps it
 * on failure so the user can still answer in the app.
 */
class NotifyActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val notificationId = intent.getIntExtra(RemoteNotifyService.EXTRA_NOTIFICATION_ID, -1)
    val rpcId = intent.getStringExtra(RemoteNotifyService.EXTRA_RPC_ID)?.takeIf { it.isNotBlank() }
    val approvalId = intent.getStringExtra(RemoteNotifyService.EXTRA_APPROVAL_ID)?.takeIf { it.isNotBlank() }
    val sessionId = intent.getStringExtra(RemoteNotifyService.EXTRA_SESSION_ID).orEmpty()
    val allowed = intent.getBooleanExtra(RemoteNotifyService.EXTRA_ALLOWED, false)
    if (rpcId == null || approvalId == null) {
      cancelNotification(context, notificationId)
      return
    }
    val cfg = ConfigStore(context).load()
    if (cfg == null) {
      Log.w(RECEIVER_TAG, "approval action dropped: no saved gateway config")
      cancelNotification(context, notificationId)
      return
    }
    val pendingResult = goAsync()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scope.launch {
      try {
        val api: GatewayApi = GatewayClient(cfg.baseUrl, cfg.token, cfg.clientId)
        val accepted = api.respondApproval(rpcId, sessionId, approvalId, allowed)
        if (accepted) {
          cancelNotification(context, notificationId)
        } else {
          Log.w(RECEIVER_TAG, "gateway did not accept the approval response; alert kept")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(RECEIVER_TAG, "approval response failed: ${e.javaClass.simpleName}; alert kept")
      } finally {
        scope.cancel()
        pendingResult.finish()
      }
    }
  }

  private fun cancelNotification(context: Context, notificationId: Int) {
    if (notificationId < 0) return
    (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notificationId)
  }
}
