package ru.pavel.chulan

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ChulanItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val place: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ChulanScreen()
        }
    }
}

private fun loadItems(context: Context): List<ChulanItem> {
    val prefs = context.getSharedPreferences("chulan_prefs", Context.MODE_PRIVATE)
    val raw = prefs.getString("items_json", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        val list = mutableListOf<ChulanItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                ChulanItem(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    name = obj.optString("name", ""),
                    place = obj.optString("place", "")
                )
            )
        }
        list
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveItems(context: Context, items: List<ChulanItem>) {
    val arr = JSONArray()
    items.forEach { item ->
        val obj = JSONObject().apply {
            put("id", item.id)
            put("name", item.name)
            put("place", item.place)
        }
        arr.put(obj)
    }
    context.getSharedPreferences("chulan_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("items_json", arr.toString())
        .apply()
}

private fun vibrateShort(context: Context) {
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        vibrator.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
    } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(80)
    }
}
@Composable
fun ChulanScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("chulan_prefs", Context.MODE_PRIVATE) }

    var isDarkTheme by remember { mutableStateOf(prefs.getBoolean("dark_theme", false)) }
    var items by remember { mutableStateOf(loadItems(context)) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedShelf by remember { mutableStateOf<String?>(null) }

    var showEditDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ChulanItem?>(null) }
    var inputName by remember { mutableStateOf("") }
    var inputPlace by remember { mutableStateOf("") }

    var itemToDelete by remember { mutableStateOf<ChulanItem?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var bulkText by remember { mutableStateOf("") }

    var showShelvesDialog by remember { mutableStateOf(false) }
    var movingFromShelf by remember { mutableStateOf<String?>(null) }
    var moveTargetShelf by remember { mutableStateOf("") }

    // 0 = поиск, 1 = "Что", 2 = "Где лежит", 3 = "Куда переложить"
    var voiceTarget by remember { mutableIntStateOf(0) }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                when (voiceTarget) {
                    0 -> searchQuery = spoken
                    1 -> inputName = spoken.replaceFirstChar { it.uppercase() }
                    2 -> inputPlace = spoken.replaceFirstChar { it.uppercase() }
                    3 -> moveTargetShelf = spoken.replaceFirstChar { it.uppercase() }
                }
            }
        }
    }

    fun startVoice(target: Int, prompt: String) {
        voiceTarget = target
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Голосовой ввод недоступен на устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    // Список полок с количеством предметов: Pair(Название полки, Кол-во)
    val shelvesList = remember(items) {
        val map = linkedMapOf<String, MutableList<ChulanItem>>()
        items.forEach { item ->
            val key = item.place.trim().ifEmpty { "Без полки" }
            val existingKey = map.keys.firstOrNull { it.equals(key, ignoreCase = true) } ?: key
            map.getOrPut(existingKey) { mutableListOf() }.add(item)
        }
        map.map { (shelf, list) -> shelf to list.size }
            .sortedByDescending { it.second }
    }

    val filteredItems = remember(items, searchQuery, selectedShelf) {
        items.filter { item ->
            val itemShelf = item.place.trim().ifEmpty { "Без полки" }
            val matchesShelf = selectedShelf == null || itemShelf.equals(selectedShelf, ignoreCase = true)
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                    item.name.lowercase().contains(q) ||
                    item.place.lowercase().contains(q)
            matchesShelf && matchesQuery
        }
    }

    val bgColor = if (isDarkTheme) Color(0xFF121212) else Color(0xFFF5F5F5)
    val cardColor = if (isDarkTheme) Color(0xFF1E1E1E) else Color(0xFFFFFFFF)
    val textColor = if (isDarkTheme) Color(0xFFFFFFFF) else Color(0xFF111111)
    val subTextColor = if (isDarkTheme) Color(0xFFB0BEC5) else Color(0xFF455A64)
    val accentGreen = Color(0xFF2E7D32)
	Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .padding(14.dp)
    ) {
        // Шапка: Название + Полки + Текст + День/Ночь
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Чулан (${items.size})",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = textColor,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { showShelvesDialog = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("Полки (${shelvesList.size})", fontSize = 13.sp, color = textColor)
            }
            OutlinedButton(
                onClick = {
                    bulkText = items.joinToString("\n\n") {
                        if (it.place.isNotBlank()) "${it.name} — ${it.place}" else it.name
                    }
                    showBackupDialog = true
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("Текст", fontSize = 13.sp, color = textColor)
            }
            OutlinedButton(
                onClick = {
                    isDarkTheme = !isDarkTheme
                    prefs.edit().putBoolean("dark_theme", isDarkTheme).apply()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isDarkTheme) "День" else "Ночь",
                    fontSize = 13.sp,
                    color = textColor
                )
            }
        }

        // Плашка активной полки, если выбран фильтр
        if (selectedShelf != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1976D2)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Полка: $selectedShelf (${filteredItems.size})",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Показать все ✕",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable { selectedShelf = null }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Строка поиска + голосовой поиск
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Поиск вещи или места...", fontSize = 16.sp) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = textColor,
                    unfocusedTextColor = textColor,
                    focusedContainerColor = cardColor,
                    unfocusedContainerColor = cardColor
                ),
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            text = "✕",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = subTextColor,
                            modifier = Modifier
                                .clickable { searchQuery = "" }
                                .padding(8.dp)
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { startVoice(0, "Скажите, что ищем") },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1976D2)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp)
            ) {
                Text("Голос", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Список вещей
        if (filteredItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (items.isEmpty()) {
                        "В чулане пока пусто.\nНажмите «+ Добавить вещь» или загрузите список через кнопку «Текст»."
                    } else {
                        "Ничего не найдено."
                    },
                    fontSize = 18.sp,
                    color = subTextColor,
                    textAlign = TextAlign.Center,
                    lineHeight = 26.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredItems, key = { it.id }) { item ->
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = cardColor),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingItem = item
                                inputName = item.name
                                inputPlace = item.place
                                showEditDialog = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor
                                )
                                if (item.place.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = item.place,
                                        fontSize = 16.sp,
                                        color = subTextColor
                                    )
                                }
                            }
                            TextButton(onClick = { itemToDelete = item }) {
                                Text("Удалить", fontSize = 14.sp, color = Color(0xFFD32F2F))
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = {
                editingItem = null
                inputName = ""
                inputPlace = selectedShelf?.takeIf { it != "Без полки" } ?: ""
                showEditDialog = true
            },
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accentGreen),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 62.dp)
        ) {
            Text(
                text = "+ Добавить вещь",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Разработчик: просто Паша",
            fontSize = 12.sp,
            color = Color.Gray,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
	// Диалог списка полок и перекладывания
    if (showShelvesDialog) {
        AlertDialog(
            onDismissRequest = { showShelvesDialog = false },
            title = { Text("Полки (${shelvesList.size})", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
            text = {
                if (shelvesList.isEmpty()) {
                    Text("Пока нет ни одной полки.")
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(shelvesList) { (shelfName, count) ->
                            Card(
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = bgColor)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedShelf = shelfName
                                            showShelvesDialog = false
                                        }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = shelfName,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = textColor
                                        )
                                        Text(
                                            text = "Предметов: $count",
                                            fontSize = 13.sp,
                                            color = subTextColor
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            movingFromShelf = shelfName
                                            moveTargetShelf = ""
                                            showShelvesDialog = false
                                        }
                                    ) {
                                        Text("Переложить", fontSize = 13.sp, color = Color(0xFF1976D2))
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (selectedShelf != null) {
                    TextButton(onClick = { selectedShelf = null; showShelvesDialog = false }) {
                        Text("Показать все полки")
                    }
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showShelvesDialog = false }) { Text("Закрыть") }
            }
        )
    }

    // Диалог массового переноса с одной полки на другую
    if (movingFromShelf != null) {
        val otherShelves = shelvesList.map { it.first }
            .filter { !it.equals(movingFromShelf, ignoreCase = true) && it != "Без полки" }

        AlertDialog(
            onDismissRequest = { movingFromShelf = null },
            title = { Text("Переложить с полки «$movingFromShelf»", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = moveTargetShelf,
                            onValueChange = { moveTargetShelf = it },
                            label = { Text("На какую полку") },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = { startVoice(3, "Назовите новую полку") },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) { Text("Голос") }
                    }
                    if (otherShelves.isNotEmpty()) {
                        Text("Или выберите готовую:", fontSize = 13.sp, color = subTextColor)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            otherShelves.forEach { target ->
                                OutlinedButton(
                                    onClick = { moveTargetShelf = target },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(target, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val dest = moveTargetShelf.trim()
                        val from = movingFromShelf!!
                        val updated = items.map { item ->
                            val currentShelf = item.place.trim().ifEmpty { "Без полки" }
                            if (currentShelf.equals(from, ignoreCase = true)) {
                                item.copy(place = dest)
                            } else item
                        }
                        items = updated
                        saveItems(context, updated)
                        if (selectedShelf != null && selectedShelf.equals(from, ignoreCase = true)) {
                            selectedShelf = dest.ifEmpty { "Без полки" }
                        }
                        vibrateShort(context)
                        Toast.makeText(context, "Переложено на «${dest.ifEmpty { "Без полки" }}»", Toast.LENGTH_SHORT).show()
                        movingFromShelf = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentGreen)
                ) { Text("Переложить") }
            },
            dismissButton = {
                OutlinedButton(onClick = { movingFromShelf = null }) { Text("Отмена") }
            }
        )
    }

    // Диалог добавления / редактирования одной вещи
    if (showEditDialog) {
        val quickShelves = shelvesList.map { it.first }.filter { it != "Без полки" }
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = {
                Text(
                    text = if (editingItem == null) "Новая запись" else "Изменить запись",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = inputName,
                            onValueChange = { inputName = it },
                            label = { Text("Что (название)") },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = { startVoice(1, "Назовите вещь") },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) { Text("Голос") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = inputPlace,
                            onValueChange = { inputPlace = it },
                            label = { Text("Где лежит (полка)") },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = { startVoice(2, "Скажите, где лежит") },
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) { Text("Голос") }
                    }
                    if (quickShelves.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickShelves.forEach { shelf ->
                                OutlinedButton(
                                    onClick = { inputPlace = shelf },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(shelf, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
					confirmButton = {
                Button(
                    onClick = {
                        val cleanName = inputName.trim()
                        val cleanPlace = inputPlace.trim()
                        if (cleanName.isNotEmpty()) {
                            val updated = if (editingItem == null) {
                                listOf(ChulanItem(name = cleanName, place = cleanPlace)) + items
                            } else {
                                items.map {
                                    if (it.id == editingItem!!.id) it.copy(name = cleanName, place = cleanPlace) else it
                                }
                            }
                            items = updated
                            saveItems(context, updated)
                            vibrateShort(context)
                            showEditDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentGreen)
                ) { Text("Сохранить", fontSize = 16.sp) }
            },
            dismissButton = {
                OutlinedButton(onClick = { showEditDialog = false }) { Text("Отмена", fontSize = 16.sp) }
            }
        )
    }

    // Диалог удаления и диалог текста
    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            title = { Text("Удалить запись?") },
            text = { Text("Убрать «${itemToDelete!!.name}» из чулана?") },
            confirmButton = {
                Button(
                    onClick = {
                        val updated = items.filterNot { it.id == itemToDelete!!.id }
                        items = updated
                        saveItems(context, updated)
                        itemToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                ) { Text("Удалить") }
            },
            dismissButton = {
                OutlinedButton(onClick = { itemToDelete = null }) { Text("Отмена") }
            }
        )
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("Список текстом (Импорт / Копия)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bulkText,
                        onValueChange = { bulkText = it },
                        modifier = Modifier.fillMaxWidth().height(210.dp)
                    )
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Chulan", bulkText))
                            Toast.makeText(context, "Весь список скопирован в буфер", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Скопировать весь текст в буфер") }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val blocks = bulkText
                            .split(Regex("\\n\\s*\\n|\\n"))
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && !it.startsWith("---") && !it.startsWith("___") }
                        val imported = blocks.map { line ->
                            val parts = line.split(" — ", " - ", limit = 2)
                            if (parts.size == 2) ChulanItem(name = parts[0].trim(), place = parts[1].trim())
                            else ChulanItem(name = line, place = "")
                        }
                        if (imported.isNotEmpty()) {
                            val updated = imported + items
                            items = updated
                            saveItems(context, updated)
                            vibrateShort(context)
                            Toast.makeText(context, "Добавлено записей: ${imported.size}", Toast.LENGTH_SHORT).show()
                        }
                        showBackupDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentGreen)
                ) { Text("Добавить из текста") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showBackupDialog = false }) { Text("Закрыть") }
            }
        )
    }
}
