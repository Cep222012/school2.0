package ru.school.bell

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.*
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (dark) darkColorScheme(primary = Color(0xFF60CDFF), onPrimary = Color(0xFF003A57), background = Color(0xFF202020), surface = Color(0xFF2B2B2B), surfaceVariant = Color(0xFF383838), secondaryContainer = Color(0xFF004C75))
                else lightColorScheme(primary = Color(0xFF0078D4), background = Color(0xFFF3F3F3), surface = Color.White, surfaceVariant = Color(0xFFE5E5E5), secondaryContainer = Color(0xFFCCE4F7))
            window.statusBarColor = (if (dark) Color(0xFF2B2B2B) else Color(0xFF005A9E)).toArgb()
            MaterialTheme(colorScheme = colors) { App(store) }
        }
    }
    private val resumed = mutableIntStateOf(0)
    override fun onResume() { super.onResume(); resumed.intValue++; BellWidget.refresh(this) }

    @Composable
    fun Field(label: String, value: String, lines: Int = 1, save: (String) -> Unit) {
        var text by remember { mutableStateOf(value) }
        OutlinedTextField(text, { text = it; save(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = lines, shape = RoundedCornerShape(14.dp))
    }

    @Composable
    fun Modifier.bounce(onClick: () -> Unit): Modifier {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val size by animateFloatAsState(if (pressed) 0.95f else 1f, spring(Spring.DampingRatioMediumBouncy), label = "press")
        return scale(size).clickable(source, null, onClick = onClick)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun App(store: Store) {
        var version by remember { mutableIntStateOf(0) }
        var tab by remember { mutableIntStateOf(0) }
        var day by remember { mutableIntStateOf(LocalDate.now().dayOfWeek.value) }
        var draft by remember { mutableStateOf<JSONObject?>(null) }
        var busy by remember { mutableStateOf(false) }
        var table by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        fun changed() { version++; BellWidget.refresh(this) }
        fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
        fun setting(k: String, d: String) = store.prefs.getString(k, d)!!
        fun put(k: String, v: String) = store.prefs.edit().putString(k, v).apply()

        val photo = rememberLauncherForActivityResult(GetContent()) { uri: Uri? ->
            if (uri != null) scope.launch {
                busy = true
                runCatching {
                    withContext(Dispatchers.IO) {
                        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        val gemini = setting("provider", "gemini") == "gemini"
                        recognize(Base64.encodeToString(bytes, Base64.NO_WRAP), contentResolver.getType(uri) ?: "image/jpeg", gemini,
                            setting("url", "https://generativelanguage.googleapis.com/v1beta"), setting("model", ""), setting("key", ""),
                            store.active().getJSONObject("days").toString())
                    }
                }.onSuccess { draft = it }.onFailure { toast(it.message ?: "Не удалось распознать") }
                busy = false
            }
        }
        val week = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
        val schedulePhoto = rememberLauncherForActivityResult(GetContent()) { uri: Uri? ->
            if (uri != null) scope.launch {
                busy = true
                runCatching {
                    withContext(Dispatchers.IO) {
                        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        val json = recognize(Base64.encodeToString(bytes, Base64.NO_WRAP), contentResolver.getType(uri) ?: "image/jpeg",
                            setting("provider", "gemini") == "gemini", setting("url", "https://generativelanguage.googleapis.com/v1beta"),
                            setting("model", ""), setting("key", ""), "",
                            "На фото школьное расписание уроков. Ответь только JSON: {\"lessons\":[{\"day\":1,\"number\":1,\"subject\":\"\",\"room\":\"\",\"time\":\"09:00-09:45\"}]}. " +
                                "day: 1 = понедельник, 7 = воскресенье. Чего нет на фото, оставь пустой строкой, не придумывай.")
                        val rows = json.getJSONArray("lessons")
                        (0 until rows.length()).joinToString("\n") {
                            val l = rows.getJSONObject(it)
                            "${week[l.getInt("day") - 1]};${l.getInt("number")};${l.optString("subject")};${l.optString("room")};${l.optString("time")}"
                        }
                    }
                }.onSuccess { table = it }.onFailure { toast(it.message ?: "Не удалось распознать") }
                busy = false
            }
        }
        fun saveTable(text: String) {
            val rows = text.lines().filter { it.isNotBlank() }.map { line -> line.split(";").map { it.trim() } }
            val bad = rows.firstOrNull { it.size != 5 || it[0] !in week || it[1].toIntOrNull() !in 1..20 }
            if (rows.isEmpty() || bad != null) return toast("Проверьте строку: ${bad?.joinToString(";") ?: "список пуст"}")
            store.update { p ->
                val rooms = p.optJSONObject("rooms") ?: JSONObject()
                val bellRows = p.getString("bells").lines().toMutableList()
                rows.groupBy { week.indexOf(it[0]) + 1 }.forEach { (d, list) ->
                    val lines = MutableList(20) { "" }
                    for (i in 0 until 20) rooms.remove("$d-$i")
                    list.forEach { r ->
                        val i = r[1].toInt() - 1
                        lines[i] = r[2]
                        rooms.put("$d-$i", r[3])
                        if (Regex("\\d{1,2}:\\d{2}\\s*[-–]\\s*\\d{1,2}:\\d{2}").matches(r[4])) {
                            while (bellRows.size <= i) bellRows.add("")
                            bellRows[i] = r[4].split('-', '–').joinToString("-") { it.trim().padStart(5, '0') }
                        }
                    }
                    p.getJSONObject("days").put("$d", lines.joinToString("\n").trimEnd('\n'))
                }
                p.put("rooms", rooms).put("bells", bellRows.joinToString("\n"))
            }
            table = null; changed()
        }
        val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
            if (uri != null) contentResolver.openOutputStream(uri)!!.use { it.write(store.active().toString().toByteArray()) }
        }
        val import = rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null) runCatching { store.import(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }
                .onSuccess { changed() }.onFailure { toast("Это не файл профиля") }
        }

        var edit by remember { mutableStateOf<Int?>(null) }
        var clock by remember { mutableStateOf(java.time.LocalTime.now()) }
        LaunchedEffect(resumed.intValue) {
            day = LocalDate.now().dayOfWeek.value
            while (true) { clock = java.time.LocalTime.now(); delay(5000) }
        }
        var adding by remember { mutableStateOf(false) }
        val profiles = remember(version) { store.all() }
        val profile = remember(version) { store.active() }
        val subjects = profile.getJSONObject("days").optString("$day").lines()
        val bells = profile.getString("bells").lines()
        val dark = isSystemInDarkTheme()
        val bar = if (dark) MaterialTheme.colorScheme.surface else Color(0xFF0078D4)
        val avatars = listOf(0xFF0078D4, 0xFF107C10, 0xFF8764B8, 0xFFD83B01, 0xFF038387, 0xFFC239B3)

        Scaffold(
            topBar = {
                TopAppBar(title = { Text(profile.getString("name"), fontWeight = FontWeight.SemiBold) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = bar, titleContentColor = Color.White))
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    listOf("Уроки" to Icons.Filled.DateRange, "ДЗ" to Icons.Filled.Create, "Настройки" to Icons.Filled.Settings).forEachIndexed { i, (name, icon) ->
                        NavigationBarItem(tab == i, { tab = i }, { Icon(icon, null) }, label = { Text(name) })
                    }
                }
            },
            floatingActionButton = {
                AnimatedContent(tab, transitionSpec = { scaleIn(spring(Spring.DampingRatioMediumBouncy)) togetherWith scaleOut() }, label = "fab") { shown ->
                if (shown == 0) FloatingActionButton({ adding = true }, shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary) { Icon(Icons.Filled.Add, "Добавить расписание") }
                if (shown == 1) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallFloatingActionButton({ draft = JSONObject() }, shape = CircleShape) { Icon(Icons.Filled.Add, "Добавить вручную") }
                    ExtendedFloatingActionButton({ if (!busy) photo.launch("image/*") }, containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary) { Text(if (busy) "Распознаю…" else "ДЗ по фото") }
                }
                }
            }
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    for (i in 0 until profiles.length()) FilterChip(i == store.index, { store.prefs.edit().putInt("active", i).apply(); changed() },
                        { Text(profiles.getJSONObject(i).getString("name")) }, Modifier.padding(end = 8.dp), shape = CircleShape)
                    TextButton({ store.add(store.blank("Профиль ${profiles.length() + 1}")); changed() }) { Text("+ Профиль") }
                }
                AnimatedContent(Triple(store.index, tab, if (tab == 0) day else 0), label = "screen", transitionSpec = {
                    val way = if (targetState.second * 10 + targetState.third >= initialState.second * 10 + initialState.third) 1 else -1
                    val move = spring<androidx.compose.ui.unit.IntOffset>(0.85f, 380f)
                    (slideInHorizontally(move) { it * way } + fadeIn()) togetherWith (slideOutHorizontally(move) { -it * way / 3 } + fadeOut())
                }) { (_, shownTab, shownDay) ->
                    val shown = profile.getJSONObject("days").optString("$shownDay").lines()
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        when (shownTab) {
                            0 -> {
                                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEachIndexed { i, d ->
                                        Surface(onClick = { day = i + 1 }, shape = CircleShape, modifier = Modifier.size(42.dp),
                                            color = if (day == i + 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
                                            Box(contentAlignment = Alignment.Center) { Text(d) }
                                        }
                                    }
                                }
                                FilledTonalButton({ schedulePhoto.launch("image/*") }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), enabled = !busy) {
                                    Text(if (busy) "Распознаю…" else "Расписание по фото")
                                }
                                val today = shownDay == LocalDate.now().dayOfWeek.value
                                val mark = if (!today) -1 else bells.indices.firstOrNull { k ->
                                    val end = runCatching { java.time.LocalTime.parse(bells[k].split("-")[1].trim()) }.getOrNull()
                                    !shown.getOrNull(k).isNullOrBlank() && end != null && clock < end
                                } ?: -1
                                bells.forEachIndexed { i, time ->
                                    val name = shown.getOrNull(i).orEmpty()
                                    Row(Modifier.fillMaxWidth().bounce { edit = i }.background(if (i == mark) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(48.dp).background(Color(avatars[i % avatars.size]), CircleShape), contentAlignment = Alignment.Center) {
                                            Text("${i + 1}", color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                        Column(Modifier.padding(start = 14.dp)) {
                                            Text(name.ifBlank { "Свободно" }, fontWeight = FontWeight.SemiBold,
                                                color = if (name.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
                                            Text(time + profile.optJSONObject("rooms")?.optString("$shownDay-$i").orEmpty().let { if (it.isBlank()) "" else " · каб. $it" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                    HorizontalDivider(Modifier.padding(start = 78.dp), thickness = 0.5.dp)
                                }
                                Spacer(Modifier.height(96.dp))
                            }
                            1 -> {
                                val hw = profile.getJSONArray("hw")
                                if (hw.length() == 0) Text("Заданий пока нет. Добавьте первое по фото или вручную.", Modifier.padding(24.dp))
                                for (i in 0 until hw.length()) hw.getJSONObject(i).let { h ->
                                    Surface(Modifier.padding(start = 12.dp, end = 48.dp, top = 8.dp), shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp),
                                        color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
                                        Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 8.dp)) {
                                            Text(h.optString("subject"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                            Text(h.optString("task"))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(h.optString("date"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                                IconButton({ store.update { it.getJSONArray("hw").remove(i) }; changed() }) { Icon(Icons.Filled.Delete, "Удалить", tint = MaterialTheme.colorScheme.outline) }
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(140.dp))
                            }
                            else -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                var provider by remember { mutableStateOf(setting("provider", "gemini")) }
                                Field("Название профиля", profile.getString("name")) { v -> store.update { it.put("name", v) }; version++ }
                                Field("Звонки, ЧЧ:ММ-ЧЧ:ММ", profile.getString("bells"), 4) { v -> store.update { it.put("bells", v) }; changed() }
                                Row { listOf("gemini", "openai").forEach { p -> FilterChip(provider == p, { provider = p; put("provider", p) }, { Text(p) }, Modifier.padding(end = 8.dp)) } }
                                Field("Адрес API (openai: …/v1)", setting("url", "https://generativelanguage.googleapis.com/v1beta")) { put("url", it) }
                                Field("Модель с поддержкой изображений", setting("model", "")) { put("model", it) }
                                Field("API-ключ", setting("key", "")) { put("key", it) }
                                Button({ export.launch("profile.json") }, Modifier.fillMaxWidth()) { Text("Экспортировать профиль") }
                                Button({ import.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Импортировать профиль") }
                                Text("Для виджета на Huawei: Настройки → Батарея → Запуск приложений → Моя школа → управлять вручную, включить всё.")
                                OutlinedButton({ startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, Modifier.fillMaxWidth()) { Text("Настройки приложения") }
                            }
                        }
                    }
                }
            }
        }
        if (adding) ModalBottomSheet(onDismissRequest = { adding = false }) {
            var onDay by remember { mutableIntStateOf(day) }
            var number by remember { mutableStateOf("1") }
            var name by remember { mutableStateOf("") }
            var room by remember { mutableStateOf("") }
            var time by remember { mutableStateOf(bells.firstOrNull().orEmpty()) }
            val n = number.toIntOrNull()?.takeIf { it in 1..20 }
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Новый урок", style = MaterialTheme.typography.titleLarge)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEachIndexed { i, label ->
                        FilterChip(onDay == i + 1, { onDay = i + 1 }, { Text(label) }, Modifier.padding(end = 6.dp), shape = CircleShape)
                    }
                }
                OutlinedTextField(number, { number = it; time = bells.getOrNull((it.toIntOrNull() ?: 0) - 1).orEmpty() }, Modifier.fillMaxWidth(), label = { Text("Номер урока") }, singleLine = true)
                OutlinedTextField(name, { name = it.replace("\n", " ") }, Modifier.fillMaxWidth(), label = { Text("Предмет") }, singleLine = true)
                OutlinedTextField(room, { room = it }, Modifier.fillMaxWidth(), label = { Text("Кабинет") }, singleLine = true)
                OutlinedTextField(time, { time = it }, Modifier.fillMaxWidth(), label = { Text("Время, ЧЧ:ММ-ЧЧ:ММ (для всех дней)") }, singleLine = true)
                val valid = Regex("([01]\\d|2[0-3]):[0-5]\\d-([01]\\d|2[0-3]):[0-5]\\d").matches(time.trim())
                Button({
                    store.update { p ->
                        val lines = p.getJSONObject("days").optString("$onDay").lines().toMutableList()
                        while (lines.size < n!!) lines.add("")
                        lines[n - 1] = name.trim()
                        p.getJSONObject("days").put("$onDay", lines.joinToString("\n"))
                        val rows = p.getString("bells").lines().toMutableList()
                        while (rows.size < n) rows.add("")
                        rows[n - 1] = time.trim()
                        p.put("bells", rows.joinToString("\n"))
                        p.put("rooms", (p.optJSONObject("rooms") ?: JSONObject()).put("$onDay-${n - 1}", room.trim()))
                    }
                    day = onDay; adding = false; changed()
                }, Modifier.fillMaxWidth(), enabled = n != null && name.isNotBlank() && valid) { Text("Добавить") }
            }
        }
        table?.let { text ->
            AlertDialog(onDismissRequest = {},
                title = { Text("Проверьте расписание") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("День;номер;предмет;кабинет;время. Дни из этого списка будут заменены, время уроков общее для всей недели.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(text, { table = it }, Modifier.fillMaxWidth(), minLines = 8)
                } },
                confirmButton = { TextButton({ saveTable(text) }) { Text("Сохранить") } },
                dismissButton = { TextButton({ table = null }) { Text("Отмена") } })
        }
        edit?.let { i ->
            var text by remember(i) { mutableStateOf(subjects.getOrNull(i).orEmpty()) }
            var room by remember(i) { mutableStateOf(profile.optJSONObject("rooms")?.optString("$day-$i").orEmpty()) }
            AlertDialog(onDismissRequest = { edit = null },
                title = { Text("Урок ${i + 1}") },
                text = { Column {
                    OutlinedTextField(text, { text = it.replace("\n", " ") }, label = { Text("Предмет") }, singleLine = true)
                    OutlinedTextField(room, { room = it }, label = { Text("Кабинет") }, singleLine = true)
                } },
                confirmButton = { TextButton({
                    val lines = subjects.toMutableList()
                    while (lines.size <= i) lines.add("")
                    lines[i] = text
                    store.update {
                        it.getJSONObject("days").put("$day", lines.joinToString("\n"))
                        it.put("rooms", (it.optJSONObject("rooms") ?: JSONObject()).put("$day-$i", room.trim()))
                    }
                    edit = null; changed()
                }) { Text("Сохранить") } },
                dismissButton = { TextButton({ edit = null }) { Text("Отмена") } })
        }
        draft?.let { d ->
            AlertDialog(onDismissRequest = { draft = null },
                confirmButton = { TextButton({ store.update { it.getJSONArray("hw").put(d) }; draft = null; changed() }) { Text("Сохранить") } },
                dismissButton = { TextButton({ draft = null }) { Text("Отмена") } },
                text = { Column {
                    Field("Предмет", d.optString("subject")) { d.put("subject", it) }
                    Field("Дата", d.optString("date")) { d.put("date", it) }
                    Field("Задание", d.optString("task"), 3) { d.put("task", it) }
                } })
        }
    }
}
