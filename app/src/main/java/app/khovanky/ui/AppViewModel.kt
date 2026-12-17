package app.khovanky.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.khovanky.KhovankyApp
import app.khovanky.data.Game
import app.khovanky.data.GameSettings
import app.khovanky.data.GameState
import app.khovanky.data.Ping
import app.khovanky.data.Player
import app.khovanky.data.Role
import app.khovanky.data.Winner
import app.khovanky.data.Zone
import app.khovanky.game.GameRules
import app.khovanky.location.LocationService
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = KhovankyApp.repo
    private val prefs = app.getSharedPreferences("khovanky", Context.MODE_PRIVATE)

    val configured = repo != null
    var uid by mutableStateOf<String?>(null); private set
    var nick by mutableStateOf(prefs.getString("nick", "") ?: "")
    var code by mutableStateOf<String?>(prefs.getString("code", null)); private set
    var game by mutableStateOf<Game?>(null); private set
    var players by mutableStateOf<List<Player>>(emptyList()); private set
    var pings by mutableStateOf<List<Ping>>(emptyList()); private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set
    var draft by mutableStateOf(loadDraft())

    private var watchJobs: List<Job> = emptyList()
    private var finishing = false

    val me: Player? get() = players.firstOrNull { it.uid == uid }
    val isHost: Boolean get() = game?.hostUid != null && game?.hostUid == uid

    /** Text shown instead of the app while sign-in fails; null while connecting or connected. */
    var connectError by mutableStateOf<String?>(null); private set

    init {
        connect()
    }

    fun connect() {
        val r = repo ?: return
        connectError = null
        viewModelScope.launch {
            try {
                uid = r.ensureSignedIn()
                code?.let(::watch)
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                connectError = if ("CONFIGURATION_NOT_FOUND" in msg) {
                    "Сервер гри ще не налаштований: у Firebase не ввімкнено анонімний вхід (Authentication → Anonymous)."
                } else {
                    "Немає зв'язку з сервером. Перевірте інтернет.\n\n$msg"
                }
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                busy = false
            }
        }
    }

    private fun saveNick(): Boolean {
        nick = nick.trim().take(20)
        if (nick.isEmpty()) {
            error = "Введіть своє ім'я"
            return false
        }
        prefs.edit().putString("nick", nick).apply()
        return true
    }

    fun createGame() {
        val r = repo ?: return
        val u = uid ?: return
        if (!saveNick()) return
        GameRules.validate(draft)?.let { error = it; return }
        saveDraft(draft)
        run {
            val here = currentLocation() ?: error("Не вдалося визначити, де ви. Увімкніть GPS і спробуйте ще раз")
            val c = r.createGame(u, nick, draft, Zone(here.first, here.second, draft.zoneRadiusM))
            switchToGame(c)
        }
    }

    fun joinGame(input: String) {
        val r = repo ?: return
        val u = uid ?: return
        if (!saveNick()) return
        val c = GameRules.normalizeCode(input)
        if (c.length != 5) {
            error = "Код має 5 символів"
            return
        }
        run {
            r.joinGame(c, u, nick)?.let { error(it) }
            switchToGame(c)
        }
    }

    fun moveZoneHere() {
        val r = repo ?: return
        val c = code ?: return
        val g = game ?: return
        run {
            val here = currentLocation() ?: error("Не вдалося визначити, де ви")
            r.setZone(c, Zone(here.first, here.second, g.settings.zoneRadiusM))
        }
    }

    fun startGame() {
        val r = repo ?: return
        val c = code ?: return
        val g = game ?: return
        if (players.size < 2) {
            error = "Потрібно щонайменше 2 гравці"
            return
        }
        run { r.startGame(c, players.map { it.uid }, g.settings) }
    }

    fun markCaught(playerUid: String) {
        val r = repo ?: return
        val c = code ?: return
        run { r.setCaught(c, playerUid) }
    }

    fun endGameNow() {
        val r = repo ?: return
        val c = code ?: return
        run { r.finishGame(c, GameRules.winner(Long.MAX_VALUE, 0, GameSettings(), players)) }
    }

    fun playAgain() {
        val r = repo ?: return
        val c = code ?: return
        run { r.resetToLobby(c) }
    }

    fun leave() {
        val r = repo ?: return
        val c = code ?: return
        val u = uid ?: return
        LocationService.stop(getApplication())
        run {
            try {
                if (isHost && game?.state != GameState.RUNNING) r.deleteAllPings(c)
                r.leaveGame(c, u)
            } finally {
                switchToGame(null)
            }
        }
    }

    /** Called every second by the game screen: ends the game when time is up or everyone is caught. */
    fun tick(now: Long) {
        val g = game ?: return
        val start = g.startedAtMs ?: return
        if (g.state != GameState.RUNNING || finishing) return
        val w = GameRules.winner(now, start, g.settings, players)
        if (w != Winner.NONE) {
            finishing = true
            viewModelScope.launch {
                try {
                    repo?.finishGame(g.code, w)
                } catch (_: Exception) {
                } finally {
                    finishing = false
                }
            }
        }
    }

    /** Starts or stops GPS tracking to match the game; also called when the app comes back to the screen. */
    fun syncService() {
        val ctx: Context = getApplication()
        val g = game
        val m = me
        val start = g?.startedAtMs
        val shouldRun = g != null && g.state == GameState.RUNNING && start != null && m != null &&
            m.role != Role.NONE && !m.caught && hasLocationPermission()
        if (shouldRun) {
            LocationService.start(
                ctx,
                LocationService.Config(g!!.code, m!!.uid, m.nick, m.role, start!!, g.settings, g.zone),
            )
        } else {
            LocationService.stop(ctx)
        }
    }

    private fun switchToGame(c: String?) {
        code = c
        prefs.edit().apply { if (c == null) remove("code") else putString("code", c) }.apply()
        if (c == null) {
            watchJobs.forEach { it.cancel() }
            watchJobs = emptyList()
            game = null
            players = emptyList()
            pings = emptyList()
        } else {
            watch(c)
        }
    }

    private fun watch(c: String) {
        val r = repo ?: return
        watchJobs.forEach { it.cancel() }
        watchJobs = listOf(
            viewModelScope.launch {
                r.gameFlow(c).collect {
                    game = it
                    syncService()
                }
            },
            viewModelScope.launch {
                r.playersFlow(c).collect {
                    players = it
                    syncService()
                }
            },
            viewModelScope.launch { r.pingsFlow(c).collect { pings = it } },
        )
    }

    private fun hasLocationPermission() = ContextCompat.checkSelfPermission(
        getApplication(), Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Pair<Double, Double>? {
        if (!hasLocationPermission()) error("Дайте застосунку доступ до геопозиції")
        LocationService.lastLocation.value?.let { return it.latitude to it.longitude }
        val loc = LocationServices.getFusedLocationProviderClient(getApplication<Application>())
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
        return loc?.let { it.latitude to it.longitude }
    }

    private fun loadDraft() = GameSettings(
        durationMin = prefs.getInt("durationMin", 45),
        headStartMin = prefs.getInt("headStartMin", 5),
        pingEveryMin = prefs.getInt("pingEveryMin", 5),
        hiders = prefs.getInt("hiders", 1),
        zoneRadiusM = prefs.getInt("zoneRadiusM", 300),
    )

    private fun saveDraft(s: GameSettings) {
        prefs.edit()
            .putInt("durationMin", s.durationMin).putInt("headStartMin", s.headStartMin)
            .putInt("pingEveryMin", s.pingEveryMin).putInt("hiders", s.hiders)
            .putInt("zoneRadiusM", s.zoneRadiusM)
            .apply()
    }
}
