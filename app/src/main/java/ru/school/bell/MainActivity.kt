package ru.school.bell

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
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
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App(store) } } }
    }
    override fun onResume() { super.onResume(); BellWidget.refresh(this) }

    @Composable
    fun Field(label: String, value: String, lines: Int = 1, save: (String) -> Unit) {
        var text by remember { mutableStateOf(value) }
        OutlinedTextField(text, { text = it; save(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = lines)
    }

    @Composable
    fun App(store: Store) {
        var version by remember { mutableIntStateOf(0) }
        var tab by remember { mutableIntStateOf(0) }
        var day by remember { mutableIntStateOf(LocalDate.now().dayOfWeek.value) }
        var draft by remember { mutableStateOf<JSONObject?>(null) }
        var busy by remember { mutableStateOf(false) }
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
        val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
            if (uri != null) contentResolver.openOutputStream(uri)!!.use { it.write(store.active().toString().toByteArray()) }
        }
        val import = rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null) runCatching { store.import(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }
                .onSuccess { changed() }.onFailure { toast("Это не файл профиля") }
        }

        val profiles = remember(version) { store.all() }
        val profile = remember(version) { store.active() }
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (i in 0 until profiles.length()) FilterChip(i == store.index, { store.prefs.edit().putInt("active", i).apply(); changed() },
                    { Text(profiles.getJSONObject(i).getString("name")) }, Modifier.padding(end = 8.dp))
                TextButton({ store.add(store.blank("Профиль ${profiles.length() + 1}")); changed() }) { Text("Добавить") }
            }
            TabRow(tab) { listOf("Уроки", "Звонки", "Настройки").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
            key(store.index, tab, day) {
                when (tab) {
                    0 -> {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEachIndexed { i, d -> FilterChip(day == i + 1, { day = i + 1 }, { Text(d) }, Modifier.padding(end = 4.dp)) }
                        }
                        Field("Предметы: строка = номер урока", profile.getJSONObject("days").optString("$day"), 6) { v -> store.update { it.getJSONObject("days").put("$day", v) }; BellWidget.refresh(this@MainActivity) }
                        Button({ photo.launch("image/*") }, enabled = !busy) { Text(if (busy) "Распознаю…" else "Добавить ДЗ по фото") }
                        OutlinedButton({ draft = JSONObject() }) { Text("Добавить ДЗ вручную") }
                        val hw = profile.getJSONArray("hw")
                        for (i in 0 until hw.length()) hw.getJSONObject(i).let { h ->
                            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                                Text("${h.optString("subject")}, ${h.optString("date")}", style = MaterialTheme.typography.titleSmall)
                                Text(h.optString("task"))
                                TextButton({ store.update { it.getJSONArray("hw").remove(i) }; changed() }) { Text("Удалить") }
                            } }
                        }
                    }
                    1 -> {
                        Field("Название профиля", profile.getString("name")) { v -> store.update { it.put("name", v) } }
                        Field("Звонки, ЧЧ:ММ-ЧЧ:ММ", profile.getString("bells"), 12) { v -> store.update { it.put("bells", v) }; BellWidget.refresh(this@MainActivity) }
                    }
                    else -> {
                        var provider by remember { mutableStateOf(setting("provider", "gemini")) }
                        Row { listOf("gemini", "openai").forEach { p -> FilterChip(provider == p, { provider = p; put("provider", p) }, { Text(p) }, Modifier.padding(end = 8.dp)) } }
                        Field("Адрес API (для openai заканчивается на /v1)", setting("url", "https://generativelanguage.googleapis.com/v1beta")) { put("url", it) }
                        Field("Модель с поддержкой изображений", setting("model", "")) { put("model", it) }
                        Field("API-ключ", setting("key", "")) { put("key", it) }
                        Button({ export.launch("profile.json") }) { Text("Экспортировать профиль") }
                        Button({ import.launch(arrayOf("*/*")) }) { Text("Импортировать профиль") }
                        Text("Чтобы виджет на Huawei не замирал: Настройки → Батарея → Запуск приложений → Звонки → управлять вручную, включить все три переключателя. Также отключите оптимизацию батареи.")
                        OutlinedButton({ startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }) { Text("Открыть настройки приложения") }
                    }
                }
            }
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
