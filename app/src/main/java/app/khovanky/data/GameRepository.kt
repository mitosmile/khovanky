package app.khovanky.data

import app.khovanky.game.GameRules
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

/**
 * Firestore layout:
 *   games/{code}                 game card: host, state, settings, zone, start time, winner
 *   games/{code}/players/{uid}   nickname, role, caught
 *   games/{code}/pings/{uid_k}   position of a player at ping k (deleted when the game is reset or left)
 */
class GameRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth,
) {
    private fun gameRef(code: String) = db.collection("games").document(code)
    private fun players(code: String) = gameRef(code).collection("players")
    private fun pings(code: String) = gameRef(code).collection("pings")

    suspend fun ensureSignedIn(): String =
        auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid

    suspend fun createGame(hostUid: String, nick: String, s: GameSettings, zone: Zone): String {
        repeat(5) {
            val code = GameRules.newCode(Random.Default)
            val ref = gameRef(code)
            val created = db.runTransaction { tx ->
                if (tx.get(ref).exists()) {
                    false
                } else {
                    tx.set(
                        ref,
                        mapOf(
                            "code" to code,
                            "hostUid" to hostUid,
                            "state" to "lobby",
                            "settings" to settingsMap(s),
                            "zone" to zoneMap(zone),
                            "startedAt" to null,
                            "winner" to "none",
                            "createdAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    tx.set(players(code).document(hostUid), newPlayer(nick))
                    true
                }
            }.await()
            if (created) return code
        }
        error("Не вдалося створити код гри, спробуйте ще раз")
    }

    /** Returns null on success or a Ukrainian error text. */
    suspend fun joinGame(code: String, uid: String, nick: String): String? {
        val game = gameRef(code).get().await()
        if (!game.exists()) return "Гру з кодом $code не знайдено"
        val me = players(code).document(uid).get().await()
        if (me.exists()) {
            players(code).document(uid).update("nick", nick).await()
            return null
        }
        if (game.getString("state") != "lobby") return "Гра вже почалася — дочекайтеся наступної"
        players(code).document(uid).set(newPlayer(nick)).await()
        return null
    }

    suspend fun leaveGame(code: String, uid: String) {
        deleteMyPings(code, uid)
        players(code).document(uid).delete().await()
    }

    suspend fun setZone(code: String, zone: Zone) {
        gameRef(code).update(mapOf("zone" to zoneMap(zone), "settings.zoneRadiusM" to zone.radiusM)).await()
    }

    suspend fun startGame(code: String, playerUids: List<String>, s: GameSettings) {
        val roles = GameRules.assignRoles(playerUids, s.hiders, Random.Default)
        val batch = db.batch()
        roles.forEach { (uid, role) ->
            batch.update(players(code).document(uid), mapOf("role" to role.name.lowercase(), "caught" to false))
        }
        batch.update(
            gameRef(code),
            mapOf("state" to "running", "startedAt" to FieldValue.serverTimestamp(), "winner" to "none"),
        )
        batch.commit().await()
    }

    suspend fun setCaught(code: String, uid: String) {
        players(code).document(uid).update(mapOf("caught" to true, "caughtAt" to FieldValue.serverTimestamp())).await()
    }

    /** Moves a running game to "over"; a game that is already over is left as it is. */
    suspend fun finishGame(code: String, winner: Winner) {
        val ref = gameRef(code)
        db.runTransaction { tx ->
            if (tx.get(ref).getString("state") == "running") {
                tx.update(ref, mapOf("state" to "over", "winner" to winner.name.lowercase()))
            }
        }.await()
    }

    /** Host only: back to the lobby with the same players, all positions deleted. */
    suspend fun resetToLobby(code: String) {
        deleteAllPings(code)
        val batch = db.batch()
        players(code).get().await().documents.forEach {
            batch.update(it.reference, mapOf("role" to "none", "caught" to false))
        }
        batch.update(gameRef(code), mapOf("state" to "lobby", "startedAt" to null, "winner" to "none"))
        batch.commit().await()
    }

    /** Fire-and-forget: Firestore keeps the write and sends it when the network is back. */
    fun sendPing(code: String, p: Ping) {
        pings(code).document("${p.uid}_${p.k}").set(
            mapOf(
                "uid" to p.uid, "nick" to p.nick, "role" to p.role.name.lowercase(), "k" to p.k,
                "lat" to p.lat, "lng" to p.lng, "at" to FieldValue.serverTimestamp(),
            ),
        )
    }

    suspend fun deleteAllPings(code: String) {
        val docs = pings(code).get().await().documents
        docs.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.delete(it.reference) }
            batch.commit().await()
        }
    }

    private suspend fun deleteMyPings(code: String, uid: String) {
        val docs = pings(code).whereEqualTo("uid", uid).get().await().documents
        if (docs.isEmpty()) return
        val batch = db.batch()
        docs.forEach { batch.delete(it.reference) }
        batch.commit().await()
    }

    fun gameFlow(code: String): Flow<Game?> = callbackFlow {
        val reg = gameRef(code).addSnapshotListener { snap, err ->
            if (err == null) trySend(snap?.takeIf { it.exists() }?.let(::toGame))
        }
        awaitClose { reg.remove() }
    }

    fun playersFlow(code: String): Flow<List<Player>> = callbackFlow {
        val reg = players(code).addSnapshotListener { snap, err ->
            if (err == null && snap != null) {
                trySend(snap.documents.map(::toPlayer).sortedBy { it.nick.lowercase() })
            }
        }
        awaitClose { reg.remove() }
    }

    fun pingsFlow(code: String): Flow<List<Ping>> = callbackFlow {
        val reg = pings(code).addSnapshotListener { snap, err ->
            if (err == null && snap != null) trySend(snap.documents.mapNotNull(::toPing))
        }
        awaitClose { reg.remove() }
    }

    private fun newPlayer(nick: String) = mapOf(
        "nick" to nick, "role" to "none", "caught" to false, "joinedAt" to FieldValue.serverTimestamp(),
    )

    private fun settingsMap(s: GameSettings) = mapOf(
        "durationMin" to s.durationMin, "headStartMin" to s.headStartMin,
        "pingEveryMin" to s.pingEveryMin, "hiders" to s.hiders, "zoneRadiusM" to s.zoneRadiusM,
    )

    private fun zoneMap(z: Zone) = mapOf("lat" to z.lat, "lng" to z.lng, "radiusM" to z.radiusM)

    private fun toGame(d: DocumentSnapshot): Game {
        @Suppress("UNCHECKED_CAST")
        val s = d.get("settings") as? Map<String, Any?> ?: emptyMap()
        @Suppress("UNCHECKED_CAST")
        val z = d.get("zone") as? Map<String, Any?>
        fun int(key: String, def: Int) = (s[key] as? Number)?.toInt() ?: def
        return Game(
            code = d.id,
            hostUid = d.getString("hostUid") ?: "",
            state = when (d.getString("state")) {
                "running" -> GameState.RUNNING
                "over" -> GameState.OVER
                else -> GameState.LOBBY
            },
            settings = GameSettings(
                durationMin = int("durationMin", 45),
                headStartMin = int("headStartMin", 5),
                pingEveryMin = int("pingEveryMin", 5),
                hiders = int("hiders", 1),
                zoneRadiusM = int("zoneRadiusM", 300),
            ),
            zone = z?.let {
                val lat = (it["lat"] as? Number)?.toDouble()
                val lng = (it["lng"] as? Number)?.toDouble()
                val r = (it["radiusM"] as? Number)?.toInt()
                if (lat != null && lng != null && r != null) Zone(lat, lng, r) else null
            },
            startedAtMs = d.getTimestamp("startedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time,
            winner = when (d.getString("winner")) {
                "hiders" -> Winner.HIDERS
                "seekers" -> Winner.SEEKERS
                else -> Winner.NONE
            },
        )
    }

    private fun toRole(s: String?) = when (s) {
        "hider" -> Role.HIDER
        "seeker" -> Role.SEEKER
        else -> Role.NONE
    }

    private fun toPlayer(d: DocumentSnapshot) = Player(
        uid = d.id,
        nick = d.getString("nick") ?: "?",
        role = toRole(d.getString("role")),
        caught = d.getBoolean("caught") ?: false,
    )

    private fun toPing(d: DocumentSnapshot): Ping? {
        val lat = d.getDouble("lat") ?: return null
        val lng = d.getDouble("lng") ?: return null
        return Ping(
            uid = d.getString("uid") ?: return null,
            nick = d.getString("nick") ?: "?",
            role = toRole(d.getString("role")),
            k = d.getLong("k")?.toInt() ?: 0,
            lat = lat,
            lng = lng,
            atMs = d.getTimestamp("at", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L,
        )
    }
}
