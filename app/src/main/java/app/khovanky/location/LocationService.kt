package app.khovanky.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.khovanky.KhovankyApp
import app.khovanky.MainActivity
import app.khovanky.data.GameSettings
import app.khovanky.data.Ping
import app.khovanky.data.Role
import app.khovanky.data.Zone
import app.khovanky.game.GameRules
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Keeps the GPS on while a game runs, also with the screen off, and sends this player's
 * position once at every ping moment. A foreground service with type "location" started while
 * the app is open is what lets Android deliver positions in the background without the
 * "allow all the time" permission.
 */
class LocationService : Service() {

    data class Config(
        val code: String,
        val uid: String,
        val nick: String,
        val role: Role,
        val startedAtMs: Long,
        val settings: GameSettings,
        val zone: Zone?,
    )

    companion object {
        private const val TAG = "LocationService"
        private const val CH_GAME = "game"
        private const val CH_ALERT = "alert"
        private const val NOTIF_GAME = 1
        private const val NOTIF_ALERT = 2
        private const val ACTION_STOP = "app.khovanky.STOP"

        private val _lastLocation = MutableStateFlow<Location?>(null)
        val lastLocation: StateFlow<Location?> = _lastLocation

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        @Volatile private var pending: Config? = null

        /** Returns false if Android refused to start the service (for example, app in background). */
        fun start(ctx: Context, cfg: Config): Boolean {
            if (_running.value && pending == cfg) return true
            pending = cfg
            return try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java))
                true
            } catch (e: Exception) {
                Log.w(TAG, "start refused", e)
                false
            }
        }

        fun stop(ctx: Context) {
            if (!_running.value) return
            try {
                ctx.startService(Intent(ctx, LocationService::class.java).setAction(ACTION_STOP))
            } catch (e: Exception) {
                Log.w(TAG, "stop refused", e)
            }
        }
    }

    private lateinit var fused: FusedLocationProviderClient
    private var cfg: Config? = null
    private var lastSentK = 0
    private var outside = false
    private var updatesOn = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(::onLocation)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        val newCfg = pending ?: cfg
        if (newCfg == null || !hasLocationPermission()) {
            shutdown()
            return START_NOT_STICKY
        }
        if (newCfg != cfg) {
            cfg = newCfg
            lastSentK = 0
            outside = false
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIF_GAME, gameNotification(statusText()),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground refused", e)
            shutdown()
            return START_NOT_STICKY
        }
        _running.value = true
        requestUpdates()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun requestUpdates() {
        if (updatesOn) return
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
            .setMinUpdateIntervalMillis(5_000L)
            .build()
        fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
        updatesOn = true
    }

    private fun onLocation(loc: Location) {
        _lastLocation.value = loc
        val c = cfg ?: return
        val now = System.currentTimeMillis()
        if (GameRules.phase(now, c.startedAtMs, c.settings) == GameRules.Phase.OVER) {
            shutdown()
            return
        }
        val k = GameRules.pingsDue(now, c.startedAtMs, c.settings)
        if (k > lastSentK) {
            lastSentK = k
            KhovankyApp.repo?.sendPing(
                c.code,
                Ping(c.uid, c.nick, c.role, k, loc.latitude, loc.longitude, now),
            )
        }
        c.zone?.let { z ->
            val out = GameRules.distanceM(loc.latitude, loc.longitude, z.lat, z.lng) > z.radiusM
            if (out != outside) {
                outside = out
                if (out) alert("Ви поза зоною!", "Поверніться в межі зони гри") else cancelAlert()
            }
        }
        notify(NOTIF_GAME, gameNotification(statusText()))
    }

    private fun statusText(): String {
        val c = cfg ?: return "Гра триває"
        val now = System.currentTimeMillis()
        val role = if (c.role == Role.HIDER) "Ви ховаєтеся" else "Ви шукаєте"
        val next = GameRules.nextPingAt(now, c.startedAtMs, c.settings)
        val tail = if (next != null) "пінг о ${clock(next)}" else "пінгів більше не буде"
        val zone = if (outside) " · ПОЗА ЗОНОЮ" else ""
        return "$role · $tail$zone"
    }

    private fun clock(ms: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    private fun shutdown() {
        if (updatesOn) fused.removeLocationUpdates(callback)
        updatesOn = false
        cfg = null
        pending = null
        _running.value = false
        cancelAlert()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (updatesOn) fused.removeLocationUpdates(callback)
        _running.value = false
        super.onDestroy()
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_GAME, "Гра триває", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Попередження гри", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400)
            },
        )
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun gameNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_GAME)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Хованки: гра триває")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .build()

    private fun alert(title: String, text: String) {
        notify(
            NOTIF_ALERT,
            NotificationCompat.Builder(this, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openApp())
                .build(),
        )
    }

    private fun cancelAlert() = getSystemService(NotificationManager::class.java).cancel(NOTIF_ALERT)

    @SuppressLint("MissingPermission")
    private fun notify(id: Int, n: Notification) {
        val canPost = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (canPost) getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
