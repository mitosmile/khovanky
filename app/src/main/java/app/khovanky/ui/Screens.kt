package app.khovanky.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.khovanky.data.Game
import app.khovanky.data.GameState
import app.khovanky.data.Role
import app.khovanky.data.Winner
import app.khovanky.game.GameRules
import app.khovanky.location.LocationService
import kotlinx.coroutines.delay

@Composable
fun KhovankyRoot(vm: AppViewModel) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding()) {
            val g = vm.game
            when {
                !vm.configured -> Message("Сервер гри не налаштовано.\nЗберіть застосунок за інструкцією з README.")
                vm.uid == null -> vm.connectError?.let { msg ->
                    Message(msg) { Button(onClick = vm::connect) { Text("Спробувати ще раз") } }
                } ?: Message("Підключення…")
                vm.code == null -> HomeScreen(vm)
                g == null -> Message("Завантаження гри…") { OutlinedButton(onClick = vm::leave) { Text("Вийти") } }
                g.state == GameState.LOBBY -> LobbyScreen(vm, g)
                g.state == GameState.RUNNING -> GameScreen(vm, g)
                else -> OverScreen(vm, g)
            }
        }
    }
    vm.error?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.error = null },
            confirmButton = { TextButton(onClick = { vm.error = null }) { Text("Добре") } },
            text = { Text(msg) },
        )
    }
}

@Composable
private fun Message(text: String, extra: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        extra()
    }
}

// ---------- Home ----------

@Composable
private fun HomeScreen(vm: AppViewModel) {
    var joinCode by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Хованки", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        PermissionsCard()
        OutlinedTextField(
            value = vm.nick,
            onValueChange = { vm.nick = it.take(20) },
            label = { Text("Ваше ім'я в грі") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Приєднатися до гри", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = joinCode,
                    onValueChange = { joinCode = it.uppercase().take(5) },
                    label = { Text("Код гри") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { vm.joinGame(joinCode) },
                    enabled = !vm.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Приєднатися") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Нова гра", fontWeight = FontWeight.Bold)
                Text(
                    "Центр зони — там, де ви стоїте зараз. Його можна перенести в лобі.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val d = vm.draft
                Stepper("Тривалість гри", d.durationMin, "хв", 5, 180, 5) { vm.draft = d.copy(durationMin = it) }
                Stepper("Фора для тих, хто ховається", d.headStartMin, "хв", 0, 30, 1) { vm.draft = d.copy(headStartMin = it) }
                Stepper("Пінг кожні", d.pingEveryMin, "хв", 1, 30, 1) { vm.draft = d.copy(pingEveryMin = it) }
                Stepper("Скільки ховаються", d.hiders, "", 1, 20, 1) { vm.draft = d.copy(hiders = it) }
                Stepper("Радіус зони", d.zoneRadiusM, "м", 50, 3000, 50) { vm.draft = d.copy(zoneRadiusM = it) }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = vm::createGame,
                    enabled = !vm.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (vm.busy) "Зачекайте…" else "Створити гру") }
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, unit: String, min: Int, max: Int, step: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(onClick = { onChange((value - step).coerceAtLeast(min)) }, enabled = value > min) { Text("−") }
        Text(
            if (unit.isEmpty()) "$value" else "$value $unit",
            Modifier.width(72.dp),
            textAlign = TextAlign.Center,
            fontWeight = FontWeight.Bold,
        )
        OutlinedButton(onClick = { onChange((value + step).coerceAtMost(max)) }, enabled = value < max) { Text("+") }
    }
}

@Composable
private fun PermissionsCard() {
    val ctx = LocalContext.current
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    var locationOk by remember { mutableStateOf(granted(Manifest.permission.ACCESS_FINE_LOCATION)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationOk = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    if (locationOk) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Потрібен доступ до точної геопозиції — без нього гра не працює.")
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms += Manifest.permission.POST_NOTIFICATIONS
                launcher.launch(perms.toTypedArray())
            }) { Text("Дозволити") }
        }
    }
}

// ---------- Lobby ----------

@Composable
private fun LobbyScreen(vm: AppViewModel, g: Game) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Код гри", style = MaterialTheme.typography.labelLarge)
        Text(g.code, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
        Text("Продиктуйте код друзям — вони вводять його на головному екрані.", style = MaterialTheme.typography.bodySmall)
        PermissionsCard()
        BatteryCard()

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val s = g.settings
                Text("Правила", fontWeight = FontWeight.Bold)
                Text("Гра: ${s.durationMin} хв, з них фора ${s.headStartMin} хв")
                Text("Пінг кожні ${s.pingEveryMin} хв: усі бачать, де були інші в цей момент")
                Text("Ховаються: ${s.hiders} (вибір випадковий), решта шукає")
                Text("Зона: коло радіусом ${s.zoneRadiusM} м")
                Text("Спіймали — вибуваєш. Шукачі виграють, якщо спіймали всіх до кінця часу.")
            }
        }

        Text("Гравці (${vm.players.size})", fontWeight = FontWeight.Bold)
        vm.players.forEach { p ->
            Text("• ${p.nick}" + (if (p.uid == g.hostUid) " (створив гру)" else "") + (if (p.uid == vm.uid) " — це ви" else ""))
        }

        if (vm.isHost) {
            Button(
                onClick = vm::startGame,
                enabled = !vm.busy && vm.players.size >= 2,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(if (vm.players.size >= 2) "Почати гру" else "Чекаємо гравців…") }
            OutlinedButton(onClick = vm::moveZoneHere, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Перенести центр зони сюди")
            }
        } else {
            Text("Чекаємо, поки той, хто створив гру, натисне «Почати».")
        }
        OutlinedButton(onClick = vm::leave, modifier = Modifier.fillMaxWidth()) { Text("Вийти з гри") }
    }
}

@SuppressLint("BatteryLife")
@Composable
private fun BatteryCard() {
    val ctx = LocalContext.current
    val pm = ctx.getSystemService(PowerManager::class.java)
    var ignoring by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        ignoring = pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }
    if (ignoring) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Щоб телефон не вимикав гру з погашеним екраном, дозвольте їй працювати без економії батареї.")
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                launcher.launch(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
                )
            }) { Text("Дозволити роботу у фоні") }
        }
    }
}

// ---------- Game ----------

@Composable
private fun GameScreen(vm: AppViewModel, g: Game) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(g.code, g.startedAtMs) {
        while (true) {
            now = System.currentTimeMillis()
            vm.tick(now)
            delay(1000)
        }
    }
    val start = g.startedAtMs ?: now
    val s = g.settings
    val me = vm.me
    val myLoc by LocationService.lastLocation.collectAsState()
    val gpsOn by LocationService.running.collectAsState()
    val phase = GameRules.phase(now, start, s)
    val hiders = vm.players.filter { it.role == Role.HIDER }
    val free = hiders.filter { !it.caught }
    val caughtUids = hiders.filter { it.caught }.map { it.uid }.toSet()
    var confirmCaught by remember { mutableStateOf(false) }

    // Latest ping of every other player who is still in the game.
    val pins = vm.pings
        .filter { it.uid != vm.uid && it.uid !in caughtUids }
        .groupBy { it.uid }
        .map { (_, list) -> list.maxBy { it.k } }
        .map { p ->
            val mins = ((now - p.atMs) / GameRules.MINUTE).coerceAtLeast(0)
            MapPin(
                p,
                if (p.role == Role.HIDER) COLOR_HIDER else COLOR_SEEKER,
                "${p.nick} (${if (p.role == Role.HIDER) "ховається" else "шукає"}) · $mins хв тому",
            )
        }

    Column(Modifier.fillMaxSize()) {
        val roleColor = if (me?.role == Role.HIDER) Color(COLOR_HIDER) else Color(COLOR_SEEKER)
        Column(Modifier.fillMaxWidth().background(roleColor).padding(12.dp)) {
            val roleText = when {
                me == null -> "Ви глядач"
                me.role == Role.HIDER && me.caught -> "Вас спіймали"
                me.role == Role.HIDER -> "Ви ховаєтеся"
                else -> "Ви шукаєте"
            }
            Text(roleText, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "До кінця гри ${GameRules.formatMmSs(GameRules.endsAt(start, s) - now)} · на волі ${free.size} з ${hiders.size}",
                color = Color.White,
            )
            val phaseText = when (phase) {
                GameRules.Phase.HEAD_START ->
                    "Фора: шукачі стоять ще ${GameRules.formatMmSs(GameRules.huntStartsAt(start, s) - now)}"
                else -> GameRules.nextPingAt(now, start, s)
                    ?.let { "Наступний пінг через ${GameRules.formatMmSs(it - now)}" }
                    ?: "Пінгів більше не буде"
            }
            Text(phaseText, color = Color.White)
            if (me != null && !me.caught && !gpsOn) {
                Text("GPS не працює у фоні — тримайте застосунок відкритим", color = Color.Yellow)
            }
            myLoc?.let { loc ->
                g.zone?.let { z ->
                    if (GameRules.distanceM(loc.latitude, loc.longitude, z.lat, z.lng) > z.radiusM) {
                        Text("ВИ ПОЗА ЗОНОЮ — поверніться!", color = Color.Yellow, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        GameMap(
            zone = g.zone,
            me = myLoc?.let { it.latitude to it.longitude },
            pins = pins,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Legend()
            if (me?.role == Role.HIDER && !me.caught) {
                Button(
                    onClick = { confirmCaught = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(COLOR_SEEKER)),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Мене спіймали") }
            }
            if (me?.role == Role.SEEKER && free.isNotEmpty()) {
                Text("Кого спіймали?", fontWeight = FontWeight.Bold)
                free.forEach { h ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h.nick, Modifier.weight(1f))
                        OutlinedButton(onClick = { vm.markCaught(h.uid) }, enabled = !vm.busy) { Text("Спіймав") }
                    }
                }
            }
            if (vm.isHost) {
                HorizontalDivider()
                TextButton(onClick = vm::endGameNow) { Text("Завершити гру зараз") }
            }
        }
    }

    if (confirmCaught && me != null) {
        AlertDialog(
            onDismissRequest = { confirmCaught = false },
            title = { Text("Вас спіймали?") },
            text = { Text("Ви вибуваєте з гри, і ваша позиція більше не передається.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCaught = false
                    vm.markCaught(me.uid)
                }) { Text("Так, спіймали") }
            },
            dismissButton = { TextButton(onClick = { confirmCaught = false }) { Text("Ні") } },
        )
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendDot(Color(COLOR_ME), "я")
        LegendDot(Color(COLOR_HIDER), "ховається")
        LegendDot(Color(COLOR_SEEKER), "шукає")
        Text("· точка = останній пінг", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

// ---------- Over ----------

@Composable
private fun OverScreen(vm: AppViewModel, g: Game) {
    val text = when (g.winner) {
        Winner.SEEKERS -> "Перемогли ті, хто шукав!"
        Winner.HIDERS -> "Перемогли ті, хто ховався!"
        Winner.NONE -> "Гру завершено"
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        vm.players.filter { it.role == Role.HIDER }.forEach {
            Text("${it.nick}: ${if (it.caught) "спійманий" else "вистояв"}")
        }
        if (vm.isHost) {
            Button(onClick = vm::playAgain, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Ще раз (нові ролі)")
            }
        } else {
            Text("Той, хто створив гру, може почати нову з тими самими гравцями.")
        }
        OutlinedButton(onClick = vm::leave, modifier = Modifier.fillMaxWidth()) { Text("Вийти") }
    }
}
