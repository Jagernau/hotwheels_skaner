package ru.jagernau.garage

import android.app.Application
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Garage(val app: Application) : AndroidViewModel(app) {
    private val database = File(app.filesDir, "cars.json")
    private val draftFile = File(app.filesDir, "draft.json")
    val service = Service(app)
    var cars by mutableStateOf<List<Car>>(emptyList())
        private set
    var draft by mutableStateOf<Car?>(null)
    var reading by mutableStateOf<Car?>(null)
    var preview by mutableStateOf<File?>(null)
    var message by mutableStateOf("")
    var busy by mutableStateOf("")
    var failure by mutableStateOf(false)
    var pending by mutableStateOf<Car?>(null)
    var warnings by mutableStateOf("")
    var loaded by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var inStore by mutableStateOf(true)
    var find by mutableStateOf<Car?>(null)
    var releases by mutableStateOf<List<Release>>(emptyList())
        private set
    internal var specs: Map<String, Prototype> = emptyMap()
        private set
    private val reference = File(app.filesDir, "releases-v1.json")
    private var running: Job? = null

    init {
        work("Открываем гараж") {
            cars = io {
                if (database.exists() || File(database.path + ".bak").exists())
                    codec.decodeFromString<List<Car>>(String(AtomicFile(database).readFully()))
                else emptyList()
            }
            draft = io { runCatching { codec.decodeFromString<Car>(String(AtomicFile(draftFile).readFully())) }.getOrNull() }
            specs = io {
                app.assets.open("prototypes.json").bufferedReader().use {
                    codec.decodeFromString<List<Prototype>>(it.readText()).associateBy { item -> item.title }
                }
            }
            releases = io {
                app.cacheDir.listFiles()?.filter { it.name.startsWith("scan-") && it.extension == "jpg" }
                    ?.forEach { it.delete() }
                val base = app.assets.open("mainline.json").bufferedReader().use {
                    codec.decodeFromString<List<Release>>(it.readText())
                }
                val cache = runCatching { codec.decodeFromString<List<Release>>(String(AtomicFile(reference).readFully())) }
                    .getOrDefault(emptyList())
                mergeVariants(base, cache)
            }
            if (draft != null) inStore = false
            loaded = true
        }
    }

    private suspend fun <T> io(action: () -> T) = withContext(Dispatchers.IO) { action() }

    fun work(title: String, action: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = title
        running = viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failure = true
                message = e.localizedMessage?.take(400) ?: "Операция не выполнена"
            } finally { busy = "" }
        }
    }

    fun cancelLookup() { running?.cancel() }

    fun edit(c: Car? = null) {
        draft = c ?: Car(id = UUID.randomUUID().toString(), no = cars.nextNumber())
    }

    fun rememberDraft() {
        val c = draft ?: return
        runCatching { draftFile.writeSafely(codec.encodeToString(c).toByteArray()) }
            .onFailure { message = "Черновик не сохранен. Проверьте свободное место." }
    }

    fun closeEditor() {
        draft = null
        pending = null
        AtomicFile(draftFile).delete()
        cleanUp()
    }

    private fun cleanUp() {
        val used = cars.flatMap { listOf(it.front, it.back) }.toSet()
        app.filesDir.listFiles()?.filter { it.extension == "jpg" && it.absolutePath !in used }
            ?.forEach { it.delete() }
    }

    private suspend fun commit(list: List<Car>) {
        check(loaded) { "Не удалось открыть хранилище. Перезапустите приложение" }
        io { database.writeSafely(codec.encodeToString(list).toByteArray()) }
        cars = list
    }

    fun save() = work("Сохраняем машинку") {
        val c = requireNotNull(draft)
        c.problem(cars)?.let { error(it) }
        commit(cars.replacing(c))
        closeEditor()
        message = "В гараже • № ${c.serial()} ${c.name}"
    }

    fun remove() = work("Обновляем гараж") {
        commit(cars.filterNot { it.id == draft?.id })
        closeEditor()
        message = "Машинка удалена с устройства. Экспортированные PDF сохранены."
    }

    fun setPhoto(uri: Uri) = work("Готовим снимок") {
        val c = requireNotNull(draft)
        val new = io { app.imageFrom(uri) }
        draft = c.copy(front = new).withoutEvidence()
        rememberDraft()
    }

    private fun deleteScan(path: String?) {
        val file = path?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        if (file.parentFile == app.cacheDir && file.name.startsWith("scan-")) file.delete()
    }

    fun forgetFind() {
        deleteScan(find?.front)
        find = null
        pending = null
        warnings = ""
    }

    override fun onCleared() {
        deleteScan(find?.front)
        super.onCleared()
    }

    fun inspect(uri: Uri) = work("Читаем лицевую сторону") {
        check(draft == null && loaded)
        val path = try { io { app.imageFrom(uri, temporary = true) } }
            finally {
                val capture = app.transfer("shop-camera.jpg")
                if (uri == app.externalUri(capture)) capture.delete()
            }
        try {
            val result = try { Scan.photos(app, path, releases) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                message = "Фото открыто. Введите название вручную или повторите снимок."
                Car()
            }
            forgetFind()
            find = io { autoFill(result.copy(front = path), releases, specs) }
        } finally { if (find?.front != path) deleteScan(path) }
    }

    fun buy() = work("Добавляем в гараж") {
        check(loaded && draft == null)
        val item = requireNotNull(find)
        val match = matchStock(item, cars)
        if (match.level == MatchLevel.EXACT) error("В гараже уже есть № ${match.cars.first().serial()}")
        val c = item.copy(id = UUID.randomUUID().toString(), no = cars.nextNumber(), back = "", url = "")
        c.problem(cars)?.let { error(it) }
        val photo = if (c.front.isNotBlank()) File(app.filesDir, "${UUID.randomUUID()}.jpg") else null
        val saved = c.copy(front = photo?.absolutePath.orEmpty())
        try {
            if (photo != null) io {
                val src = File(c.front)
                check(src.parentFile == app.cacheDir && src.name.startsWith("scan-") && src.isFile) {
                    "Снимок удален из кеша. Сфотографируйте упаковку еще раз."
                }
                src.copyTo(photo)
            }
            commit(cars.replacing(saved))
        } catch (e: Exception) {
            if (e !is CancellationException) photo?.delete()
            throw e
        }
        forgetFind()
        message = "В гараже • № ${saved.serial()} ${saved.name}"
    }

    fun refreshGuide() = work("Загружаем справочник") {
        val fresh = coroutineScope {
            guideYears.map { year -> async(Dispatchers.IO) {
                runCatching { downloadReleases(year) }.getOrNull()
            } }.awaitAll().filterNotNull()
        }
        if (fresh.isEmpty()) error("Не удалось прочитать списки HotPeg. Проверьте сеть или откройте источники вручную. Сохраненные списки остались на месте.")
        val years = fresh.map { it.first().year }
        val updated = mergeVariants(releases, fresh.flatten())
        io { reference.writeSafely(codec.encodeToString(updated).toByteArray()) }
        releases = updated
        if (years.size < guideYears.size) message = "Обновлены списки за ${years.joinToString()}. Прежние данные за другие годы сохранены."
        else message = "Варианты HotPeg обновлены. Данные Mattel сохранены."
    }

    fun cropFront(zoom: Float, x: Float, y: Float, wide: Boolean) = work("Кадрируем") {
        val c = requireNotNull(draft)
        val photo = io { app.persistImage(crop(requireNotNull(thumbnail(c.front, 1800)), zoom, x, y, wide)) }
        draft = c.copy(front = photo)
        rememberDraft()
    }

    fun suggest(online: Boolean, images: Boolean = false) =
        work(if (online) "Ищем в интернете" else "Читаем упаковку") {
            val c = requireNotNull(draft ?: find)
            val result = if (online) io { service.lookup(c, images) }
                else {
                    val read = Scan.photos(app, c.front, releases)
                    val combined = c.fillEmpty(read)
                    // Never attach a reference for a different car to an existing draft.
                    val conflict = c.name.isNotBlank() && read.name.isNotBlank() &&
                        c.name.guideKey() != read.name.guideKey()
                    Service.Result(if (conflict) read else autoFill(combined, releases, specs))
                }
            val offered = c.fillEmpty(result.car)
            warnings = result.warnings.joinToString("\n").take(800)
            if (offered == c) message = warnings.ifBlank { "Новых данных нет. Попробуйте снять название крупнее или заполните поля вручную." }
            else pending = offered
        }

    // Give earlier scanner records the same display data as new scans. Leave
    // imported and hand-edited specifications alone. The saved record is unchanged.
    internal fun forDisplay(c: Car): Car {
        if (c.memberDetails.isNotEmpty() || c.sources.none { it.url in posters.values }) return c
        return autoFill(c, releases, specs)
    }

    fun pdf(catalog: Boolean = false) = work("Собираем PDF") {
        val c = if (catalog) null else requireNotNull(draft ?: reading)
        c?.problem(cars)?.let { error(it) }
        val collection = if (c == null) cars else cars.replacing(c)
        preview = io {
            val filename = if (c == null) "000_Garage.pdf" else
                c.serial() + "_" + c.name.take(54).replace(Regex("[^А-Яа-яЁёA-Za-z0-9-]+"), "_") + ".pdf"
            val bytes = if (c == null) GaragePrint.catalog(app, collection)
                else GaragePrint.card(app, forDisplay(c), collection, releases)
            app.transfer(filename).apply { writeSafely(bytes) }
        }
    }

    fun export(uri: Uri) = work("Сохраняем PDF") {
        val file = requireNotNull(preview)
        io { requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { out ->
            file.inputStream().use { it.copyTo(out) }
        } }
        message = "PDF сохранен • ${file.name}"
    }

    fun importCards(items: List<Uri>) = work("Читаем PDF") {
        var list = cars
        val errors = mutableListOf<String>()
        val before = cars.size
        for ((index, uri) in items.withIndex()) {
            busy = "Карточка ${index + 1} из ${items.size}"
            try {
                val c = io {
                    val bytes = requireNotNull(app.contentResolver.openInputStream(uri)).bounded(24 * 1024 * 1024)
                    Scan.importPdf(app, bytes)
                }
                val problem = c.problem(list)
                if (problem == null) list = list.replacing(c)
                else errors.add("№ ${c.serial()} • $problem")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                errors.add("Файл ${index + 1} • ${e.message?.take(140)}")
            }
        }
        if (list.size > before) commit(list)
        cleanUp()
        message = "Добавлено ${list.size - before} из ${items.size}. Проверьте распознанные поля." +
            if (errors.isEmpty()) "" else "\n\nПропущено\n" + errors.take(20).joinToString("\n")
    }

    fun importLinks(uri: Uri) = work("Проверяем ссылки") {
        val updated = io {
            val bytes = requireNotNull(app.contentResolver.openInputStream(uri)).bounded(24 * 1024 * 1024)
            readLinks(app, bytes, cars)
        }
        val count = updated.zip(cars).count { (a,b) -> a.url != b.url }
        if (count > 0) commit(updated)
        message = "Добавлено ссылок — $count. Заполненные поля и неоднозначные совпадения пропущены."
    }

    fun backup(uri: Uri) = work("Готовим резервную копию") {
        io {
            ZipOutputStream(requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).buffered()).use { z ->
                val data = cars.map { car ->
                    fun put(path: String): String {
                        if (path.isBlank()) return ""
                        val name = File(path).name
                        z.putNextEntry(ZipEntry(name))
                        File(path).inputStream().use { it.copyTo(z) }
                        z.closeEntry()
                        return name
                    }
                    car.copy(front = put(car.front), back = put(car.back))
                }
                z.putNextEntry(ZipEntry("garage-v1.json"))
                z.write(codec.encodeToString(data).toByteArray())
                z.closeEntry()
            }
        }
        message = "Копия сохранена. Машинок в архиве — ${cars.size}."
    }

    fun restore(uri: Uri) = work("Проверяем архив") {
        val restored = io {
            val images = mutableMapOf<String, String>()
            var data: List<Car>? = null
            var total = 0L
            ZipInputStream(requireNotNull(app.contentResolver.openInputStream(uri)).buffered()).use { z ->
                while (true) {
                    val entry = z.nextEntry ?: break
                    val name = entry.name
                    val json = name == "garage-v1.json"
                    require(json || name.matches(Regex("[a-f0-9-]{36}[.]jpg"))) { "Неверный формат архива" }
                    val buf = ByteArrayOutputStreamCompat.readEntry(z, if (json) 16 else 8)
                    total += buf.size
                    require(total <= 1024L * 1024 * 1024) { "Архив больше 1 ГБ" }
                    if (json) data = codec.decodeFromString<List<Car>>(String(buf))
                    else {
                        val dest = File(app.filesDir, "${UUID.randomUUID()}.jpg")
                        dest.writeBytes(buf)
                        val opt = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeFile(dest.path, opt)
                        require(opt.outWidth in 1..4096 && opt.outHeight in 1..4096) { "Некорректное фото" }
                        images[name] = dest.absolutePath
                    }
                }
            }
            fun path(key: String) = if (key.isEmpty()) "" else requireNotNull(images[key]) { "В архиве отсутствует фото" }
            requireNotNull(data) { "Нет данных гаража" }.map {
                it.copy(id = UUID.randomUUID().toString(), front = path(it.front), back = path(it.back))
            }
        }
        var list = cars
        val before = cars.size
        restored.forEach { if (it.problem(list) == null) list = list.replacing(it) }
        if (list.size > before) commit(list)
        cleanUp()
        message = "Восстановлено ${list.size - before} из ${restored.size}. Совпадения и некорректные записи пропущены."
    }
}

// Read only the current entry without closing the outer ZIP stream.
private object ByteArrayOutputStreamCompat {
    fun readEntry(input: ZipInputStream, mb: Int): ByteArray = object : java.io.FilterInputStream(input) {
        override fun close() = Unit
    }.bounded(mb * 1024 * 1024)
}
