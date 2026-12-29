package ru.jagernau.garage

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun Field(title: String, text: String, modifier: Modifier = Modifier,
                  limit: Int = 70, multi: Boolean = false, number: Boolean = false, set: (String) -> Unit) {
    OutlinedTextField(text, { value ->
        if (value.length <= limit && (!number || value.all(Char::isDigit))) set(value)
    }, modifier.fillMaxWidth(), label = { Text(title, maxLines = 1) },
        shape = RoundedCornerShape(14.dp), singleLine = !multi, minLines = if (multi) 2 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Paper, focusedContainerColor = Paper))
}

@Composable
private fun Heading(label: String) {
    Text(label, fontWeight = FontWeight.Black, fontSize = 19.sp, color = Ink, modifier = Modifier.padding(top = 6.dp))
}

@Composable
fun Editor(g: Garage, car: Car) {
    var page by rememberSaveable(car.id) { mutableIntStateOf(0) }
    var modal by rememberSaveable { mutableStateOf("") }
    val old = g.cars.find { it.id == car.id }
    val back = { if (old == car || (old == null && car == Car(id = car.id, no = g.cars.nextNumber())))
        g.closeEditor() else modal = "discard" }
    BackHandler(onBack = back)
    val put: (Car) -> Unit = {
        g.draft = if (car.hasEvidence && (!it.sameIdentity(car) || !it.hasEvidence)) it.withoutEvidence() else it
    }
    Column(Modifier.fillMaxSize()) {
        Top("Машинка № ${car.serial()}", back) {
            if (old != null) IconButton(onClick = { modal = "delete" }) { Icon(Icons.Default.Delete, "Удалить", tint = Cream) }
            TextButton(onClick = { g.pdf() }) { Text("Вид PDF", color = Lime, fontWeight = FontWeight.Bold) }
        }
        Row(Modifier.fillMaxWidth().background(Ink).padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
            listOf("Модель","Техника","История").forEachIndexed { index, label ->
                val selected = page == index
                Surface(onClick = { page = index }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                    color = if (selected) Lime else Ink) {
                    Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontWeight = FontWeight.Bold, color = if (selected) Ink else Cream, fontSize = 14.sp)
                    }
                }
            }
        }
        key(page) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (page) {
                    0 -> {
                        Photos(g,car)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { g.suggest(false) }, modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(6.dp), enabled = car.front.isNotEmpty()) {
                                Text("Прочитать фото")
                            }
                            Button(onClick = { if (g.service.base.isEmpty()) g.settings = true else modal = "lookup" },
                                contentPadding = PaddingValues(6.dp), modifier = Modifier.weight(1f)) {
                                Text(if (g.service.base.isEmpty()) "Настроить ИИ" else "Поиск с ИИ")
                            }
                        }
                        Heading("Миниатюра")
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("№", if (car.no > 0) car.no.toString() else "", Modifier.weight(.32f), 5, number = true) {
                                put(car.copy(no = it.toIntOrNull() ?: 0))
                            }
                            Field("Марка", car.make, Modifier.weight(.68f)) { put(car.copy(make = it)) }
                        }
                        Field("Модель *", car.model) { put(car.copy(model = it)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("Год авто", car.year, Modifier.weight(1f), 10) { put(car.copy(year = it)) }
                            Field("Год игрушки", car.release, Modifier.weight(1f), 4, number = true) { put(car.copy(release = it)) }
                        }
                        Field("Серия или набор", car.series) { put(car.copy(series = it)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("№ в году", car.number, Modifier.weight(1f), 12) { put(car.copy(number = it)) }
                            Field("В серии", car.position, Modifier.weight(1f), 12) { put(car.copy(position = it)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("Артикул", car.sku, Modifier.weight(1f), 25) { put(car.copy(sku = it)) }
                            Field("Тип выпуска", car.kind, Modifier.weight(1f), 35) { put(car.copy(kind = it)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp),modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("Mainline","5-Pack","Premium","Fantasy").forEach { kind ->
                                FilterChip(car.kind == kind, { put(car.copy(kind = kind)) }, { Text(kind) })
                            }
                        }
                        Field("Цвет и рисунок на кузове", car.color) { put(car.copy(color = it)) }
                        Field("HTTPS-ссылка на PDF для каталога", car.url, limit = 2048) { put(car.copy(url = it)) }
                    }
                    1 -> {
                        Heading("Настоящий автомобиль")
                        Text("Для вымышленных моделей характеристики можно оставить пустыми.", color = Soft)
                        Field("Кузов или класс", car.body) { put(car.copy(body = it)) }
                        Field("Двигатель", car.engine) { put(car.copy(engine = it)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("Мощность, л. с.", car.power, Modifier.weight(1f), 12) { put(car.copy(power = it)) }
                            Field("Макс. км/ч", car.speed, Modifier.weight(1f), 12) { put(car.copy(speed = it)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field("0–100 км/ч, с", car.acceleration, Modifier.weight(1f), 12) { put(car.copy(acceleration = it)) }
                            Field("Привод", car.drive, Modifier.weight(1f), 12) { put(car.copy(drive = it)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("FF", "FR", "MR", "RR", "AWD", "4WD").forEach { code ->
                                FilterChip(car.drive == code, { put(car.copy(drive = code)) }, { Text(code) })
                            }
                        }
                        if (car.power.isBlank()) {
                            Field("Время на 402 м, с единицами", car.quarterMile, limit = 14) { put(car.copy(quarterMile = it)) }
                        }
                        if (car.acceleration.isBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Field("Значение", car.metric, Modifier.weight(.42f), 12) { put(car.copy(metric = it)) }
                                Field("Вместо разгона", car.metricLabel, Modifier.weight(.58f), 30) { put(car.copy(metricLabel = it)) }
                            }
                            Text("Например, 6 и «цилиндров» или 7-е и «место в гонке».", color = Soft)
                        }
                        if (car.team.isNotEmpty() || car.kind.contains("pack", true) || car.kind.contains("набор", true)) {
                            Heading("Под широким фото")
                            Field("Команда", car.team) { put(car.copy(team = it)) }
                            Field("Поставщик мотора", car.teamMotor) { put(car.copy(teamMotor = it)) }
                            Field("Гонка и пилот", car.race) { put(car.copy(race = it)) }
                        }
                        Field("Пояснение к характеристикам",car.notes, limit = 160, multi = true) { put(car.copy(notes = it)) }
                        if (car.hasEvidence) {
                            Evidence(g, car)
                            TextButton(onClick = { put(car.withoutEvidence()) }) { Text("Убрать сведения о выпуске") }
                        }
                        Heading("Личные отметки")
                        Text("Ноль означает, что оценка не выставлена.", color = Soft)
                        Stars("Редкость", car.rarity) { put(car.copy(rarity = it)) }
                        Stars("Интерес коллекционеров", car.interest) { put(car.copy(interest = it)) }
                    }
                    else -> {
                        Heading("Оборот PDF")
                        Field("Заголовок", car.factTitle) { put(car.copy(factTitle = it)) }
                        Field("История или загадка", car.fact, limit = 300, multi = true) { put(car.copy(fact = it)) }
                        Field("Заголовок задания", car.taskTitle) { put(car.copy(taskTitle = it)) }
                        Field("Задание для Маши", car.task, limit = 150, multi = true) { put(car.copy(task = it)) }
                        Field("Заголовок ответа", car.answerTitle) { put(car.copy(answerTitle = it)) }
                        Field("Ответ", car.answer, limit = 220, multi = true) { put(car.copy(answer = it)) }
                        Field("Еще один факт", car.bonus, limit = 200, multi = true) { put(car.copy(bonus = it)) }
                        Heading("Наша серия")
                        Text("По одной модели на строку, включая эту. Для отметок важны одинаковые серия и год выпуска.", color = Soft)
                        Field("Список моделей", car.members.joinToString("\n"), limit = 3000, multi = true) {
                            put(car.copy(members = if (it.isEmpty()) emptyList() else it.split('\n')))
                        }
                        Field("Подпись под таблицей", car.seriesNote, limit = 160, multi = true) { put(car.copy(seriesNote = it)) }
                        Heading("Источники")
                        val handler = LocalUriHandler.current
                        car.sources.forEachIndexed { i, source ->
                            fun change(s: Source) = put(car.copy(sources = car.sources.toMutableList().apply { set(i, s) }))
                            Field("Название ${i+1}", source.title) { change(source.copy(title = it)) }
                            Field("Ссылка HTTPS", source.url, limit = 2048) { change(source.copy(url = it)) }
                            Row {
                                TextButton(enabled = source.url.webAddress(), onClick = {
                                    runCatching { handler.openUri(source.url.trim()) }.onFailure { g.message = "Не удалось открыть ссылку" }
                                }) { Text("Проверить") }
                                TextButton(onClick = { put(car.copy(sources = car.sources.filterIndexed { j, _ -> j != i })) }) {
                                    Text("Убрать", color = Rust)
                                }
                            }
                        }
                        if (car.sources.size < 12) OutlinedButton(onClick = { put(car.copy(sources = car.sources + Source())) }) {
                            Text("＋ Источник")
                        }
                        Text("В PDF помещается до 14 моделей и 8 ссылок. Перед печатью проверьте, как уместился текст.", color = Soft)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (page == 2) g.pdf() else page++ }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                Text(if (page == 2) "Вид PDF" else "Дальше")
            }
            MainButton("В гараж", Modifier.weight(1f)) { g.save() }
        }
    }

    when (modal) {
        "discard", "delete" -> {
            val remove = modal == "delete"
            AlertDialog(onDismissRequest = { modal = "" },
                title = { Text(if (remove) "Удалить машинку?" else "Выйти без сохранения?") },
                text = { Text(if (remove) "Запись и ее фото будут удалены с телефона. Файлы на Диске сохранятся."
                    else "Изменения в карточке не сохранятся. Экспорт PDF и сохранение в гараж работают отдельно.") },
                confirmButton = { TextButton(onClick = { modal = ""; if (remove) g.remove() else g.closeEditor() }) {
                    Text(if (remove) "Удалить" else "Выйти", color = Rust) } },
                dismissButton = { TextButton(onClick = { modal = "" }) { Text("Отмена") } })
        }
        "lookup" -> Lookup(g, car) { modal = "" }
    }
    Proposal(g) { g.draft = it }
}

@Composable
internal fun Lookup(g: Garage, car: Car, close: () -> Unit) {
    var photos by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { close() }, title = { Text("Дополнить карточку?") },
        text = {
            Column {
                Text("Данные о модели уйдут на ${g.service.base} и в OpenAI для поиска. Запрос может стоить денег. Изменения можно проверить.")
                if (car.front.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(photos, { photos = it })
                    Text("Приложить фото спереди")
                }
            }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text("Отмена") } },
        confirmButton = { Button(onClick = { close(); g.suggest(true, photos) }) { Text("Искать") } })
}

@Composable
internal fun Proposal(g: Garage, put: (Car) -> Unit) {
    g.pending?.let { proposal ->
        val changes = listOf("Марка" to proposal.make, "Модель" to proposal.model,
            "Год авто" to proposal.year, "Выпуск" to proposal.release, "Номер" to proposal.number,
            "Серия" to proposal.series, "Позиция" to proposal.position, "Артикул" to proposal.sku,
            "Цвет" to proposal.color, "Тип" to proposal.kind, "Кузов" to proposal.body, "Мотор" to proposal.engine,
            "л. с." to proposal.power, "км/ч" to proposal.speed, "0–100" to proposal.acceleration, "Привод" to proposal.drive,
            "Заметки" to proposal.notes, "Тема" to proposal.factTitle, "Факт" to proposal.fact,
            "Задание" to proposal.task, "Ответ" to proposal.answer, "Еще факт" to proposal.bonus,
            "В серии" to proposal.members.joinToString(", "))
        AlertDialog(onDismissRequest = { g.pending = null }, title = { Text("Проверьте карточку") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Заполнятся только пустые поля. Проверьте данные перед печатью.", color = Rust)
                    if (g.warnings.isNotBlank()) Text(g.warnings)
                    if (proposal.hasEvidence) Evidence(g, proposal)
                    changes.filter { it.second.isNotBlank() }.forEach { (k, v) -> Text("$k • $v") }
                    val handler = LocalUriHandler.current
                    proposal.sources.forEach { s ->
                        TextButton(onClick = { runCatching { handler.openUri(s.url) }.onFailure { g.message = "Ошибка ссылки" } },
                            enabled = s.url.webAddress()) { Text(s.title + " • " + s.url.take(75)) }
                    }
                }
            },
            confirmButton = { Button(onClick = { put(proposal); g.pending = null }) { Text("Применить") } },
            dismissButton = { TextButton(onClick = { g.pending = null }) { Text("Отмена") } })
    }
}

@Composable
private fun Stars(label: String, n: Int, update: (Int) -> Unit) {
    Text(label, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { update(0) }, Modifier.weight(1f)) { Text("0") }
        for (i in 1..5) IconButton(onClick = { update(i) }, modifier = Modifier.weight(1f)) {
            Text(if (i <= n) "★" else "☆", color = Rust, fontSize = 25.sp)
        }
    }
}

@Composable
private fun Photos(g: Garage, car: Car) {
    val context = LocalContext.current
    var choice by rememberSaveable { mutableStateOf(false) }
    var cropping by rememberSaveable { mutableStateOf(false) }
    val uri = remember { context.externalUri(context.transfer("camera.jpg")) }
    val take = rememberLauncherForActivityResult(TakePicture()) { ok -> if (ok) g.setPhoto(uri) }
    val select = rememberLauncherForActivityResult(OpenDocument()) { it?.let(g::setPhoto) }
    Column(Modifier.fillMaxWidth().clipForPhoto { choice = true },
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (car.front.isBlank()) {
            Box(Modifier.fillMaxWidth().height(104.dp).background(ColorPanel), contentAlignment = Alignment.Center) {
                Text("＋  Добавить фото спереди", fontWeight = FontWeight.Bold, color = Ink)
            }
        } else {
            FullPhoto(car.front, Modifier.fillMaxWidth().height(175.dp))
            Text("Заменить или кадрировать", fontWeight = FontWeight.Bold,
                fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
    if (choice) AlertDialog(onDismissRequest = { choice = false },
        title = { Text("Фото спереди") },
        text = {
            Column {
                TextButton(onClick = {
                    choice = false
                    runCatching { take.launch(uri) }.onFailure { g.message = "Камера недоступна. Выберите готовый снимок." }
                }) { Text("Снять на камеру") }
                TextButton(onClick = { choice = false; select.launch(arrayOf("image/*")) }) { Text("Выбрать файл") }
                if (car.front.isNotBlank()) {
                    TextButton(onClick = { choice = false; cropping = true }) { Text("Кадрировать") }
                    TextButton(onClick = {
                        g.draft = car.copy(front = "").withoutEvidence()
                        choice = false
                    }) { Text("Убрать фото", color = Rust) }
                }
            }
        }, confirmButton = { TextButton(onClick = { choice = false }) { Text("Закрыть") } })
    if (cropping) {
        var wide by remember { mutableStateOf(car.team.isNotBlank()) }
        var zoom by remember { mutableFloatStateOf(1f) }
        var x by remember { mutableFloatStateOf(.5f) }
        var y by remember { mutableFloatStateOf(.5f) }
        val bitmap = rememberPhoto(car.front, 350)
        AlertDialog(onDismissRequest = { cropping = false }, title = { Text("Фото для карточки") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!wide, { wide = false }, { Text("Квадрат") })
                    FilterChip(wide, { wide = true }, { Text("Широкое") })
                }
                bitmap?.let {
                    Image(crop(it, zoom, x, y, wide).asImageBitmap(), "Область фото",
                        Modifier.fillMaxWidth().aspectRatio(if (wide) WIDE_ASPECT else 1f))
                }
                Text("Масштаб")
                Slider(zoom, { zoom = it }, valueRange = 1f..4f)
                Text("По горизонтали")
                Slider(x, { x = it })
                Text("По вертикали")
                Slider(y, { y = it })
            }
        }, confirmButton = { Button(onClick = { cropping = false; g.cropFront(zoom,x,y,wide) }) { Text("Обрезать") } },
            dismissButton = { TextButton(onClick = { cropping = false }) { Text("Отмена") } })
    }
}

private val ColorPanel = androidx.compose.ui.graphics.Color(0xFFE6EAD6)
private fun Modifier.clipForPhoto(action: () -> Unit) =
    this.background(Paper, RoundedCornerShape(12.dp)).clickable(onClick = action)
