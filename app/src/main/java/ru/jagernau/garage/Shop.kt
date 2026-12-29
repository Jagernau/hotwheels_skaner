package ru.jagernau.garage

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Muted = Color(0xFFC9DAD3)
private val Mist = Color(0xFFE6EFE5)
private val TabShape = RoundedCornerShape(14.dp)

@Composable
fun FullPhoto(path: String, modifier: Modifier) {
    val bitmap = rememberPhoto(path, 980)
    Box(modifier.clip(TabShape).background(Mist), contentAlignment = Alignment.Center) {
        val img = bitmap
        if (img == null) Text("Нет фото", color = Soft, fontSize = 12.sp)
        else Image(img.asImageBitmap(), "Фото машинки", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

@Composable
fun GarageNav(g: Garage) {
    Row(Modifier.fillMaxWidth().background(Paper).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true, false).forEach { store ->
            val selected = store == g.inStore
            Surface(onClick = { g.inStore = store }, shape = TabShape, color = if (selected) Ink else Paper,
                contentColor = if (selected) Lime else Soft, modifier = Modifier.weight(1f)) {
                Row(Modifier.heightIn(min = 50.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
                    Icon(if (store) Icons.Default.Search else Icons.Default.Home, null)
                    Text(if (store) "Сканер" else "Гараж  ${g.cars.size}", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun Panel(color: Color = Paper, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(Round).background(color).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
private fun Headline(label: String) {
    Text(label, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Black, color = Ink)
}

@Composable
private fun Caption(label: String) {
    Text(label, color = Soft, fontSize = 14.sp, lineHeight = 19.sp)
}

@Composable
private fun Link(g: Garage, label: String, url: String) {
    val handler = LocalUriHandler.current
    if (url.webAddress()) TextButton(onClick = {
        runCatching { handler.openUri(url) }.onFailure { g.message = "Не удалось открыть ссылку" }
    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text("$label  ↗", fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun Evidence(g: Garage, car: Car) {
    if (!car.hasEvidence) return
    Headline(car.edition)
    Text(car.collectible)
    Caption("Версия из поиска с ИИ. Сверьте признаки на машинке и в источнике.")
    Link(g, "Проверить • " + java.net.URI(car.evidence.trim()).host, car.evidence.trim())
}

@Composable
fun Scanner(g: Garage) {
    val ctx = LocalContext.current
    val photo = remember { ctx.transfer("shop-camera.jpg") }
    val uri = remember { ctx.externalUri(photo) }
    val take = rememberLauncherForActivityResult(TakePicture()) { ok ->
        if (ok) g.inspect(uri) else photo.delete()
    }
    val select = rememberLauncherForActivityResult(OpenDocument()) { it?.let(g::inspect) }
    val shoot: () -> Unit = {
        photo.delete()
        runCatching { take.launch(uri) }.onFailure {
            g.message = "Камера недоступна. Выберите готовый снимок."
        }
    }
    val gallery: () -> Unit = { runCatching { select.launch(arrayOf("image/*")) }
        .onFailure { g.message = "Не удалось открыть галерею" } }
    val car = g.find
    var manual by rememberSaveable { mutableStateOf(false) }
    var guide by rememberSaveable { mutableStateOf(false) }
    if (car == null) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().background(Ink).padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Flag()
                        Text("  МАША И ПАПА", color = Lime, fontWeight = FontWeight.Black,
                            fontSize = 12.sp, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { guide = true }, contentPadding = PaddingValues(4.dp)) {
                            Text("Справочник", color = Cream, fontSize = 13.sp)
                        }
                    }
                    Text("Сканер", color = Cream, fontWeight = FontWeight.Black, fontSize = 36.sp,
                        modifier = Modifier.padding(top = 4.dp))
                    Text("Одно фото спереди. Сразу сверим с Mattel.", color = Muted, modifier = Modifier.padding(top = 5.dp))
                    Image(painterResource(R.drawable.scanner), null,
                        Modifier.padding(vertical = 14.dp).fillMaxWidth().heightIn(max = 180.dp).aspectRatio(320f / 162))
                    Button(onClick = shoot, modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp), shape = TabShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Ink)) {
                        Text("Сфотографировать", fontSize = 18.sp, fontWeight = FontWeight.Black)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = gallery) { Text("Из галереи", color = Cream) }
                        TextButton(onClick = { manual = true }) { Text("Ввести вручную", color = Cream) }
                    }
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Panel {
                        Headline(if (g.cars.isEmpty()) "Есть ли у нас такая?" else "Сравним с гаражом")
                        if (g.cars.isEmpty()) {
                            Caption("Загрузите ваши PDF в гараж для сравнения. Проверять выпуски можно уже сейчас.")
                            TextButton(onClick = { g.inStore = false }) { Text("Перейти в гараж  →", color = Rust) }
                        } else Caption("Покажем похожие модели и свободные места в серии. Добавление только по вашему решению.")
                    }
                    GuideStatus(g) { guide = true }
                }
            }
            GarageNav(g)
        }
    } else key(car.front) {
        BackHandler(onBack = g::forgetFind)
        Result(g, car, shoot, gallery, { manual = true }, { guide = true })
    }
    if (manual) Identify(car ?: Car(), { manual = false }) { updated ->
        g.find = autoFill(updated, g.releases, g.specs)
        manual = false
    }
    if (guide) AlertDialog(onDismissRequest = { guide = false },
        title = { Text("Справочник Mainline") },
        text = { Text("Постеры Mattel и справочник уже в телефоне. Обновить дополнительные расцветки и артикулы из HotPeg за 2024–2026 годы? Фото и гараж останутся на устройстве.") },
        confirmButton = { Button(onClick = { guide = false; g.refreshGuide() }) { Text("Обновить") } },
        dismissButton = { TextButton(onClick = { guide = false }) { Text("Отмена") } })
}

@Composable
private fun GuideStatus(g: Garage, refresh: () -> Unit) {
    val count = remember(g.releases) { g.releases.count { it.poster } }
    Panel(Mist) {
        Headline("Mattel  •  2024–2026")
        Caption("$count позиций Mainline сверены с постерами. Поиск работает без сети. Если на фото виден артикул, сверим его и на сайте Mattel. Туда уйдет только код.")
        TextButton(onClick = refresh) { Text("Обновить расцветки HotPeg") }
    }
}

@Composable
private fun Identify(car: Car, close: () -> Unit, apply: (Car) -> Unit) {
    var c by remember { mutableStateOf(car) }
    AlertDialog(onDismissRequest = close, title = { Text("Проверить надписи") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Caption("Начните с модели или номера в году. Заполните только то, что видно.")
                Field("Марка", c.make) { c = c.copy(make = it) }
                Field("Модель", c.model) { c = c.copy(model = it) }
                Field("№ в году, например 16/250", c.number, limit = 12) { c = c.copy(number = it) }
                Field("Цвет и рисунок", c.color) { c = c.copy(color = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Год авто", c.year, Modifier.weight(1f), 10) { c = c.copy(year = it) }
                    Field("Выпуск", c.release, Modifier.weight(1f), 4, number = true) { c = c.copy(release = it) }
                }
                Field("Серия", c.series) { c = c.copy(series = it) }
                Field("В серии", c.position, limit = 12) { c = c.copy(position = it) }
                Field("Артикул", c.sku, limit = 25) { c = c.copy(sku = it) }
                Field("Тип выпуска", c.kind, limit = 35) { c = c.copy(kind = it) }
                if (car.sources.isNotEmpty() && !car.sameIdentity(c))
                    Caption("Изменение данных модели сбросит подсказки из источников.")
            }
        },
        confirmButton = { Button(enabled = listOf(c.model, c.number, c.sku, c.series).any { it.isNotBlank() }, onClick = {
            val revised = c.copy(make = c.make.trim(), model = c.model.trim(), number = c.number.trim(),
                series = c.series.trim(), sku = c.sku.trim().uppercase(), color = c.color.trim(), position = c.position.trim())
            apply(if (car.sameIdentity(revised)) revised
            else if (car.copy(color = revised.color).sameIdentity(revised)) revised.withoutEvidence()
            else Car(front = car.front, make = revised.make,
                model = revised.model, year = revised.year, release = revised.release, number = revised.number,
                color = revised.color, series = revised.series, position = revised.position, sku = revised.sku, kind = revised.kind))
        }) { Text("Проверить") } },
        dismissButton = { TextButton(onClick = close) { Text("Отмена") } })
}

private fun details(vararg values: String) = values.filter { it.isNotBlank() }.joinToString("  •  ")

@Composable
private fun Result(g: Garage, car: Car, shoot: () -> Unit, gallery: () -> Unit,
                   edit: () -> Unit, guide: () -> Unit) {
    var modal by rememberSaveable { mutableStateOf("") }
    var zoom by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Release?>(null) }
    val stock = remember(car, g.cars) { matchStock(car, g.cars) }
    val options = remember(car, g.releases) { findReleases(car, g.releases) }
    val match = options.singleOrNull { row -> car.sources.any { it.url == row.source.url } }
    var expanded by remember(car) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val exact = stock.level == MatchLevel.EXACT
    Column(Modifier.fillMaxSize()) {
        Top("Находка", g::forgetFind) {
            TextButton(onClick = edit) { Text("Уточнить", color = Lime, fontWeight = FontWeight.Bold) }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (car.front.isNotBlank()) FullPhoto(car.front, Modifier.width(108.dp).height(148.dp)
                    .clickable { zoom = car.front })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (match?.poster == true) "MATTEL  •  MAINLINE" else "В МАГАЗИНЕ", fontSize = 11.sp, color = Rust, letterSpacing = 1.4.sp, fontWeight = FontWeight.Black)
                    Text(car.name.ifBlank { "Название не видно" }, fontWeight = FontWeight.Black,
                        fontSize = 23.sp, lineHeight = 26.sp)
                    val description = details(details(car.year,car.color,car.sku), details(car.release,car.number),
                        details(car.series,car.position))
                    if (description.isNotBlank()) Caption(description)
                    if (car.model.isBlank()) TextButton(onClick = edit) { Text("Ввести модель") }
                    else if (match?.newModel == true) Text("Новинка ${match.year} года", color = Rust, fontWeight = FontWeight.Bold)
                    else if (match == null && car.front.isNotEmpty()) Caption("Проверьте надписи на фото")
                }
            }
            if (car.model.isNotBlank()) OutlinedButton(
                onClick = { g.reading = car }, modifier = Modifier.fillMaxWidth(), shape = TabShape
            ) { Text("Посмотреть карточку", fontWeight = FontWeight.Bold) }
            Panel(when (stock.level) {
                MatchLevel.EXACT, MatchLevel.MODEL -> Color(0xFFFFE6C7)
                MatchLevel.NEW -> Color(0xFFE0F3B1)
                else -> Mist
            }) {
                Headline(when (stock.level) {
                    MatchLevel.EXACT -> "Уже в гараже"
                    MatchLevel.MODEL -> "Модель есть • сверим версию"
                    MatchLevel.SIMILAR -> "Есть похожая"
                    MatchLevel.NEW -> "Похоже, у нас такой нет"
                    MatchLevel.UNKNOWN -> if (g.cars.isEmpty()) "Сравнение с гаражом" else "Нужны подробности"
                })
                Text(stock.reason)
                Caption(stock.value)
                stock.cars.forEach { old ->
                    HorizontalDivider(Modifier.padding(vertical = 5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (old.front.isNotBlank()) FullPhoto(old.front, Modifier.size(78.dp).clickable { zoom = old.front })
                        Column(Modifier.weight(1f)) {
                            Text("№ ${old.serial()}  ${old.name}", fontWeight = FontWeight.Bold)
                            Caption(details(old.year, old.release, old.number, old.series, old.position, old.color, old.sku))
                        }
                    }
                }
            }
            if (match?.poster == true) Panel {
                Headline("Выпуск Mattel  •  ${match.year}")
                Text(match.label, fontWeight = FontWeight.Bold)
                Caption(details(match.series, match.slot))
                val members = car.members.filterNot { it == match.label }
                if (members.isNotEmpty()) {
                    var showSeries by remember(match) { mutableStateOf(false) }
                    TextButton(onClick = { showSeries = !showSeries }) {
                        Text(if (showSeries) "Скрыть серию" else "Вся серия  •  ${car.members.size}")
                    }
                    if (showSeries) car.members.forEachIndexed { index, model ->
                        Text("${index + 1}.  $model", fontWeight = if (model == match.label) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                Link(g, "Постер Mattel ${match.year}", posters.getValue(match.year))
                Caption("Номер из 250 и варианты окраски — данные HotPeg.")
            }
            ProductResult(g, car.sku)
            Collecting(g, car, match)
            Panel {
                Headline(if (match == null) "Возможные выпуски" else "Цвета и артикулы")
                Caption(when {
                    options.isEmpty() -> "Точного выпуска в справочнике нет. Проверьте надпись или номер на фото."
                    match == null -> "Выпуск не выбран. Сравните надписи с вариантами ниже. Номера и цвета взяты из HotPeg."
                    else -> "HotPeg • Выберите окраску, только если она совпадает с машинкой."
                })
                val visible = if (match == null || expanded) options else listOf(match)
                visible.forEach { item ->
                    val picked = item == match
                    Column(Modifier.fillMaxWidth().clip(TabShape).background(if (picked) Mist else Cream)
                        .clickable { chosen = item }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(details(if (item.poster) "Mattel" else "HotPeg", item.year.toString(), "${item.index}/250"),
                            color = Rust, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(item.label, fontWeight = FontWeight.Bold)
                        Caption(details(item.series, item.slot, if (item.newModel) "Новинка года" else ""))
                        if (item.hunt.isNotBlank()) {
                            val attribution = if (item.posterTH || item.superListed) "Mattel" else "HotPeg"
                            Text("$attribution • Есть версия ${item.hunt}", color = Rust, fontWeight = FontWeight.Bold)
                        }
                        Caption(item.versions.joinToString("  •  "))
                    }
                }
                if (match != null && options.size > 1) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Скрыть другие варианты" else "Другие совпадения")
                }
                if (options.isEmpty()) TextButton(onClick = guide) { Text("О справочнике") }
            }
            if (car.fact.isNotBlank() || car.body.isNotBlank() || car.engine.isNotBlank()) Panel {
                Headline(car.factTitle.ifBlank { "Об автомобиле" })
                if (car.fact.isNotBlank()) Text(car.fact)
                Caption(details(car.body,car.engine,car.drive,car.power.takeIf { it.isNotBlank() }?.plus(" л. с.").orEmpty(),
                    car.speed.takeIf { it.isNotBlank() }?.plus(" км/ч").orEmpty()))
            }
            Panel {
                Headline("Проверить источники")
                car.sources.filter { it.url != car.evidence }.forEach { Link(g, it.title.ifBlank { "Источник" }, it.url) }
                Link(g, "Mattel • годовые постеры", MATTEL_POSTERS)
                Link(g, "HWtreasure • списки TH и Super", HUNT_LIST)
                if (car.name.isNotBlank() || car.sku.isNotBlank()) {
                    val term = listOf("site:mattel.com", "Hot Wheels", car.name, car.sku, car.release).joinToString(" ")
                    Link(g, "Поиск модели на сайтах Mattel", "https://www.google.com/search?q=" +
                        java.net.URLEncoder.encode(term.trim(), "UTF-8"))
                }
                OutlinedButton(onClick = { if (g.service.base.isEmpty()) g.settings = true else modal = "lookup" },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (g.service.base.isEmpty()) "Настроить поиск с ИИ" else "Узнать больше с ИИ")
                }
            }
            TextButton(onClick = gallery, modifier = Modifier.fillMaxWidth()) { Text("Другая фотография из галереи") }
        }
        Row(Modifier.fillMaxWidth().background(Paper).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = shoot, modifier = Modifier.weight(1f).heightIn(min = 52.dp), shape = TabShape,
                contentPadding = PaddingValues(6.dp)) { Text("Следующая") }
            Button(onClick = {
                if (car.model.isBlank() || exact) edit() else modal = "buy"
            }, modifier = Modifier.weight(1.25f).heightIn(min = 52.dp), shape = TabShape,
                colors = ButtonDefaults.buttonColors(containerColor = if (exact) Ink else Rust),
                contentPadding = PaddingValues(6.dp)) {
                Text(when {
                    exact -> "Другая версия?"
                    car.model.isBlank() -> "Указать модель"
                    else -> "Добавить в гараж"
                }, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (zoom.isNotEmpty()) Dialog(onDismissRequest = { zoom = "" }) {
        Column(Modifier.clip(Round).background(Paper).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            FullPhoto(zoom, Modifier.fillMaxWidth().weight(1f, fill = false))
            TextButton(onClick = { zoom = "" }) { Text("Закрыть") }
        }
    }
    val close = { modal = "" }
    when (modal) {
        "lookup" -> Lookup(g, car, close)
        "buy" -> AlertDialog(onDismissRequest = close, title = { Text("Добавить в гараж?") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(car.name)
                Caption(details(car.release,car.series,car.number,car.position,car.color,car.sku))
                if (stock.cars.isNotEmpty()) Text("Уже есть № ${stock.cars.first().serial()}. ${stock.reason}", color = Rust)
                Text("Сохраним машинку под № ${g.cars.nextNumber().toString().padStart(3, '0')}. Карточка откроется по нажатию на машинку в гараже.")
            } },
            confirmButton = { Button(onClick = { close(); g.buy() }) { Text("Добавить") } },
            dismissButton = { TextButton(onClick = close) { Text("Отмена") } })
    }
    chosen?.let { row ->
        val hide = { chosen = null }
        var variant by remember(row) { mutableStateOf("") }
        AlertDialog(onDismissRequest = hide, title = { Text(row.label) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(details(row.year.toString(), "${row.index}/250", row.series, row.slot))
                    Caption("Артикулы и окраски из HotPeg. Можно оставить только выпуск.")
                    row.versions.forEach { option ->
                        val allowed = variantOf(option) != null
                        Row(Modifier.fillMaxWidth().clip(TabShape).background(if (variant == option) Mist else Paper)
                            .clickable(enabled = allowed) { variant = if (variant == option) "" else option }
                            .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (allowed) Checkbox(variant == option, onCheckedChange = null)
                            Text(option, Modifier.padding(start = 8.dp))
                        }
                    }
                    if (row.hunt.isNotBlank()) Text("Сверьте метки и колеса на самой машинке. Выбор из списка не подтверждает редкость.", color = Rust)
                    row.references().forEach { Link(g, it.title, it.url) }
                    Caption("Заменим данные находки сведениями о выпуске и серии. Сохраним фото. " +
                        if (variant.isEmpty()) "Цвет и артикул останутся прежними." else "Подставим артикул и указанный цвет выбранной версии.")
                }
            },
            confirmButton = { Button(onClick = {
                val selected = row.detailsFor(car, g.releases, g.specs)
                g.find = variantOf(variant)?.let { (sku, color) ->
                    selected.copy(sku = sku, color = color.ifEmpty { selected.color })
                } ?: selected
                hide()
            }) { Text("Выбрать выпуск") } },
            dismissButton = { TextButton(onClick = hide) { Text("Отмена") } })
    }
    Proposal(g) { g.find = it }
    LaunchedEffect(car) { scroll.scrollTo(0) }
}

@Composable
private fun Collecting(g: Garage, car: Car, match: Release?) {
    val hints = huntHints(car)
    var more by rememberSaveable { mutableStateOf(false) }
    Panel {
        Headline("Редкость и интерес")
        if (car.hasEvidence) Evidence(g, car)
        else if (match?.posterTH == true) {
            Text("Treasure Hunt", fontWeight = FontWeight.Bold, color = Rust)
            Caption("Модель отмечена на постере Mattel. Проверьте значок на своем экземпляре.")
        } else if (match?.superListed == true) {
            Text("Есть версия Super Treasure Hunt", fontWeight = FontWeight.Bold, color = Rust)
            Caption("Mattel включила модель в набор Super. Обычная версия может иметь тот же номер.")
            Link(g, "Набор Mattel ${match.year}", superSets.getValue(match.year))
        } else if (hints.isEmpty()) Caption("Особая версия не подтверждена. По одному названию судить о редкости нельзя.")
        else {
            Caption("HotPeg указывает особые версии для номера ${car.number}. Проверьте год и детали.")
            hints.forEach { (year, label) -> Link(g, "$year • $label", hotPeg(year)) }
        }
        if (more || hints.isNotEmpty()) {
            if (match?.posterTH != true && match?.superListed != true) Text("Treasure Hunt", fontWeight = FontWeight.Bold)
            if (match?.superListed != true) Caption("Ищите пламя в круге на кузове. На картоне за машинкой бывает серебристая эмблема.")
            if (match?.posterTH != true && match?.superListed != true) Text("Super Treasure Hunt", fontWeight = FontWeight.Bold)
            if (match?.posterTH != true) Caption("Сверьте буквы TH, блеск краски Spectraflame, резиновые шины Real Riders и золотистое пламя за машинкой. У обычной версии бывает тот же номер.")
            Link(g, "Mattel • примеры и отличия", MATTEL_HUNTS)
        }
        if (hints.isEmpty()) TextButton(onClick = { more = !more }) {
            Text(if (more) "Свернуть" else "Как отличить TH и Super?")
        }
    }
}

@Composable
private fun ProductResult(g: Garage, sku: String) {
    val code = sku.trim().uppercase()
    if (!productId.matches(code)) return
    var item by remember(code) { mutableStateOf<MattelProduct?>(null) }
    var status by remember(code) { mutableStateOf("Сверяем артикул с Mattel…") }
    LaunchedEffect(code) {
        val result = withContext(Dispatchers.IO) { runCatching { fetchProduct(code) } }
        item = result.getOrNull()
        status = if (result.isFailure) "Нет ответа от Mattel. Доступны встроенные данные."
            else "В каталоге поддержки Mattel нет карточки по этому коду."
    }
    Panel(Mist) {
        Headline("Артикул  •  $code")
        val found = item
        if (found == null) Caption(status)
        else {
            Text(details(found.title, found.year), fontWeight = FontWeight.Bold)
            Caption("Данные службы поддержки Mattel. Сверьте название с упаковкой.")
            Link(g, found.source.title, found.source.url)
        }
    }
}
