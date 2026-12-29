package ru.jagernau.garage

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

val Ink = Color(0xFF082F31)
val Lime = Color(0xFFD8ED68)
val Cream = Color(0xFFFFF8E8)
val Rust = Color(0xFFB63519)
val Soft = Color(0xFF526665)
val Paper = Color(0xFFFFFEF9)
val Round = RoundedCornerShape(18.dp)

class MainActivity : ComponentActivity() {
    private val garage by viewModels<Garage>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Ink, secondary = Rust, background = Cream, surface = Paper,
                onBackground = Ink, onSurface = Ink, onSurfaceVariant = Soft,
                secondaryContainer = Lime, onSecondaryContainer = Ink, outline = Color(0xFF8F9F99)
            )) { GarageApp(garage) }
        }
    }

    override fun onStop() {
        garage.rememberDraft()
        super.onStop()
    }
}

@Composable
fun GarageApp(g: Garage) {
    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().background(Cream)) {
        when {
            g.settings -> Settings(g)
            g.preview != null -> Preview(g, requireNotNull(g.preview))
            g.reading != null -> CardReader(g, requireNotNull(g.reading))
            g.draft != null -> Editor(g, requireNotNull(g.draft))
            g.loaded -> {
                if (g.inStore) Scanner(g)
                else {
                    BackHandler { g.inStore = true }
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { Home(g) }
                        GarageNav(g)
                    }
                }
            }
            else -> Text("Гараж пока недоступен", Modifier.align(Alignment.Center))
        }
    }
    if (g.busy.isNotBlank()) {
        Dialog(onDismissRequest = {}) {
            Surface(shape = Round) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(g.busy, Modifier.padding(top = 16.dp))
                    if (g.busy == "Ищем в интернете") TextButton(onClick = g::cancelLookup) { Text("Отмена") }
                }
            }
        }
    }
    if (g.message.isNotBlank()) {
        val dismiss = { g.message = ""; g.failure = false }
        AlertDialog(onDismissRequest = dismiss, title = { Text(if (g.failure) "Не получилось" else "Гараж") },
            text = { Text(g.message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = dismiss) { Text("Понятно") } })
    }
}

@Composable
fun Flag() {
    Canvas(Modifier.size(34.dp, 14.dp)) {
        val u = size.height / 3
        for (i in 0..6) for (j in 0..2) if ((i + j) % 2 == 0)
            drawRect(Lime, Offset(i * u, j * u), Size(u, u))
    }
}

@Composable
fun Top(title: String, onBack: () -> Unit, right: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(Ink).heightIn(min = 60.dp).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Cream) }
        Text(title, Modifier.weight(1f), color = Cream, fontWeight = FontWeight.Bold, fontSize = 18.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        right()
    }
}

@Composable
fun MainButton(label: String, modifier: Modifier = Modifier, click: () -> Unit) {
    Button(onClick = click, modifier = modifier.heightIn(min = 50.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Rust)) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
internal fun rememberPhoto(path: String, edge: Int): Bitmap? {
    var image by remember(path, edge) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path, edge) {
        image = withContext(Dispatchers.IO) { thumbnail(path, edge) }
    }
    return image
}

@Composable
fun Photo(path: String, modifier: Modifier) {
    val bitmap = rememberPhoto(path, 320)
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Ink)) {
        val image = bitmap
        if (image == null) Image(painterResource(R.drawable.garage), null, Modifier.fillMaxSize())
        else Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Home(g: Garage) {
    var menu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var series by rememberSaveable { mutableStateOf(false) }
    val pdfs = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) g.importCards(it) }
    val links = rememberLauncherForActivityResult(OpenDocument()) { it?.let(g::importLinks) }
    val zip = rememberLauncherForActivityResult(CreateDocument("application/zip")) { it?.let(g::backup) }
    val restore = rememberLauncherForActivityResult(OpenDocument()) { it?.let(g::restore) }
    val results = g.cars.filter { c ->
        listOf(c.serial(), c.name, c.series, c.sku, c.color, c.release).any { it.contains(query.trim(), true) }
    }
    val groups = results.groupBy { it.series.trim().uppercase().ifEmpty { "Без серии" } + "  " + it.release }
    val horizontal = Modifier.padding(horizontal = 18.dp)
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().background(Ink).padding(start = 20.dp, end = 12.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Flag()
                Text("  МАША И ПАПА", color = Lime, fontWeight = FontWeight.Black, fontSize = 13.sp, letterSpacing = 1.6.sp)
                Spacer(Modifier.weight(1f))
                if (g.cars.isNotEmpty()) TextButton(onClick = { g.pdf(true) }) { Text("Каталог PDF", color = Cream) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert,"Меню", tint = Cream) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        fun close(block: () -> Unit) { menu = false; block() }
                        DropdownMenuItem(text = { Text("Импорт карточек PDF") },
                            onClick = { close { pdfs.launch(arrayOf("application/pdf")) } })
                        DropdownMenuItem(text = { Text("Ссылки из каталога PDF") }, enabled = g.cars.isNotEmpty(),
                            onClick = { close { links.launch(arrayOf("application/pdf")) } })
                        DropdownMenuItem(text = { Text("Сохранить архив ZIP") }, enabled = g.cars.isNotEmpty(),
                            onClick = { close { zip.launch("Garage-backup.zip") } })
                        DropdownMenuItem(text = { Text("Восстановить из ZIP") },
                            onClick = { close { restore.launch(arrayOf("application/zip","application/x-zip-compressed")) } })
                        DropdownMenuItem(text = { Text("Настроить поиск с ИИ") }, onClick = { close { g.settings = true } })
                    }
                }
            }
            Text("Наш гараж", color = Cream, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text("В коллекции  ${g.cars.size}     /     Следующий № ${g.cars.nextNumber().toString().padStart(3, '0')}",
                fontSize = 14.sp, color = Color(0xFFC9DAD3), modifier = Modifier.padding(top = 5.dp))
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 14.dp)) {
            if (g.cars.isEmpty()) {
                item {
                    Column(horizontal.fillMaxWidth().clip(Round).background(Paper).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Photo("", Modifier.size(94.dp))
                        Text("С чего начнем?", fontWeight = FontWeight.Black, fontSize = 22.sp)
                        Text("Сравнивайте находки с вашей коллекцией. Загрузите карточки из папки на телефоне или Google Диске.", color = Soft)
                        OutlinedButton(onClick = { pdfs.launch(arrayOf("application/pdf")) }) { Text("Выбрать карточки PDF") }
                    }
                }
            } else {
                item {
                    OutlinedTextField(query, { query = it }, horizontal.fillMaxWidth(),
                        singleLine = true, shape = Round, placeholder = { Text("Модель, серия, артикул") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "Очистить") } })
                }
                item {
                    Row(horizontal, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!series, { series = false }, label = { Text("Машинки  ${results.size}") })
                        FilterChip(series, { series = true }, label = { Text("Серии  ${groups.size}") })
                    }
                }
                if (results.isEmpty()) item { Text("Совпадений нет", horizontal) }
                if (!series) {
                    items(results, key = { it.id }) { car ->
                        Row(horizontal.fillMaxWidth().clip(Round).background(Paper).clickable { g.reading = car }
                            .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Photo(car.front, Modifier.size(78.dp))
                            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                Text("№ ${car.serial()}   ${car.release}", color = Rust, fontSize = 12.sp, fontWeight = FontWeight.Black)
                                Text(car.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOf(car.series,car.position,car.sku).filter { it.isNotBlank() }.joinToString("  •  "),
                                    color = Soft, maxLines = 2, fontSize = 12.sp)
                            }
                        }
                    }
                } else {
                    groups.forEach { (title, cars) ->
                        item {
                            val ref = cars.maxBy { it.members.size }
                            val known = cars.flatMap { it.members }.distinctBy { it.lowercase() }
                            Column(horizontal.fillMaxWidth().clip(Round).background(Paper).padding(16.dp)) {
                                Text(title, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                if (known.isNotEmpty()) {
                                    val found = known.count { ownsMember(ref, it, g.cars) }
                                    Text("В списке собрано $found из ${known.size}", color = Rust)
                                    known.forEach { member ->
                                        Text(if (ownsMember(ref, member, g.cars)) "✓  $member" else "□  $member",
                                            Modifier.padding(top = 5.dp), color = Ink)
                                    }
                                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                }
                                cars.forEach { car ->
                                    TextButton(onClick = { g.reading = car }) { Text("№ ${car.serial()}  ${car.name}") }
                                }
                            }
                        }
                    }
                }
            }
        }
        MainButton("＋   Добавить машинку", horizontal.fillMaxWidth().padding(bottom = 14.dp)) { g.edit() }
    }
}

@Composable
private fun Settings(g: Garage) {
    val back = { g.settings = false }
    BackHandler(onBack = back)
    var address by remember { mutableStateOf(g.service.base) }
    var secret by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Top("Поиск с ИИ", back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Свой сервер", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Поиск необязателен. Без него работают камера, чтение упаковки, ручное заполнение и печать. Инструкция по настройке сервера есть в README проекта.", color = Soft)
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Адрес HTTPS без /v1/enrich") })
            OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text("GARAGE_TOKEN") })
            Text("Используйте только свой адрес и отдельный токен сервера. Ключ OpenAI остается на сервере. Перед каждым запросом вы выбираете, отправлять ли фото спереди.", color = Soft)
            MainButton("Сохранить", Modifier.fillMaxWidth()) {
                runCatching { require(address.isNotBlank()) { "Введите адрес" }; g.service.configure(address, secret.trim()) }
                    .onSuccess { back() }.onFailure { g.message = it.message.orEmpty() }
            }
            if (g.service.base.isNotEmpty()) TextButton(onClick = { g.service.configure("", ""); back() }) { Text("Отключить и забыть токен") }
        }
    }
}

@Composable
private fun Preview(g: Garage, file: File) {
    val context = LocalContext.current
    val back = { g.preview = null }
    BackHandler(onBack = back)
    val create = rememberLauncherForActivityResult(CreateDocument("application/pdf")) { it?.let(g::export) }
    val count = remember(file) { runCatching { renderer(file).use { it.pageCount } }.getOrDefault(0) }
    Column(Modifier.fillMaxSize()) {
        Top(if (g.draft == null && g.reading == null) "Каталог" else "Карточка 10 × 15 см", back) {
            IconButton(onClick = {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, context.externalUri(file))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { context.startActivity(Intent.createChooser(share, "Поделиться PDF")) }
                    .onFailure { g.message = "Нет приложения для отправки PDF" }
            }) { Icon(Icons.Default.Share, "Поделиться PDF", tint = Lime) }
        }
        if (count == 0) Text("Не удалось открыть PDF. Вернитесь к карточке.")
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items(count) { index ->
                var bitmap by remember(file, index) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(file, index) {
                    bitmap = withContext(Dispatchers.IO) {
                        runCatching {
                            renderer(file).use { pdf -> pdf.openPage(index).use { page ->
                                Bitmap.createBitmap(1000, 1000 * page.height / page.width, Bitmap.Config.ARGB_8888)
                                    .also { page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                            } }
                        }.getOrNull()
                    }
                }
                Text("${index + 1} / $count", color = Soft, modifier = Modifier.padding(bottom = 4.dp))
                val pic = bitmap
                if (pic != null) Image(pic.asImageBitmap(),"Страница ${index + 1}", Modifier.widthIn(max = 540.dp).fillMaxWidth(),
                    contentScale = ContentScale.FillWidth)
                else Spacer(Modifier.fillMaxWidth().aspectRatio(.67f))
            }
        }
        MainButton("Сохранить PDF", Modifier.fillMaxWidth().padding(16.dp)) { create.launch(file.name) }
    }
}

private fun renderer(file: File) = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
