package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.UUID

/** Read local pictures only. Results are suggestions for the edit form, never a saved card. */
object Scan {
    suspend fun photos(context: Context, front: String, back: String): Car = withContext(Dispatchers.IO) {
        require(front.isNotBlank() || back.isNotBlank()) { "Выберите хотя бы одно фото." }
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            suspend fun read(path: String, checkSpine: Boolean): String {
                if (path.isBlank()) return ""
                val file = File(path).canonicalFile
                require(file.parentFile == context.filesDir.canonicalFile) { "Выберите фото в гараже." }
                val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path)) { "Не удалось открыть фото." }
                val text = reader.process(InputImage.fromBitmap(bitmap, 0)).await().text
                // The series is often printed vertically along the blister's right margin.
                if (checkSpine && parse(text).series.isBlank()) {
                    for (angle in listOf(90, 270)) {
                        val rotated = reader.process(InputImage.fromBitmap(bitmap, angle)).await().text
                        val spine = parse(rotated).series
                        if (spine.isNotBlank()) return "$text\n$spine"
                    }
                }
                return text
            }
            parse(read(front, true), read(back, false))
        } finally {
            reader.close()
        }
    }

    private val makes = listOf(
        "Red Bull Racing", "Mercedes-AMG", "Mercedes-Benz", "Aston Martin", "Alfa Romeo",
        "Land Rover", "Volkswagen", "Chevrolet", "Lamborghini", "Mitsubishi", "Plymouth",
        "Koenigsegg", "Oldsmobile", "Maserati", "Pontiac", "Cadillac", "Porsche", "Peugeot",
        "Renault", "Chrysler", "Ferrari", "McLaren", "Mercedes", "Alpine", "Williams", "Haas",
        "Toyota", "Nissan", "Datsun", "Dodge", "Subaru", "Bugatti", "Pagani", "Jaguar", "Acura",
        "Mazda", "Honda", "Hyundai", "Lexus", "Tesla", "Shelby", "Bentley", "Audi", "BMW",
        "Ford", "GMC", "MINI", "Jeep", "Fiat", "Chevy", "Volvo", "Lotus", "Kia", "VW"
    )
    private val ratio = Regex("""(?<!\d)(\d{1,3})\s*/\s*(\d{1,3})(?!\d)""")
    private val skuCode = Regex("""\b(?:[A-Z]{3}\d{2}|[A-Z]{2}\d{3}|[A-Z]\d{4})\b""")
    private val seriesName = Regex(
        """(?i)^(?:HW[: ]+.+|[A-Z0-9’' .-]+ SERIES|COMPACT KINGS|FACTORY FRESH|THEN AND NOW|MUSCLE MANIA|TOONED|EXPERIMOTORS|BAJA BLAZERS|NIGHTBURNERZ|RETRO RACERS|MUSTANG 60TH|LAYIN[’']? LOW|FORMULA 1(?: \d{4})?)$"""
    )
    private val packName = Regex("""(?i)\b(\d{1,2})[ -]?PACK\b""")
    private val explicitName = Regex("""(?i)^(?:MODEL(?: NAME)?|CASTING|МОДЕЛЬ)\s*[:#]\s*(.{2,60})$""")
    private val releaseYear = Regex("""(?i)^(?:HOT WHEELS|HW|MAINLINE|RELEASE|ВЫПУСК)\s*[:/-]?\s*((?:19|20)\d{2})$""")
    private val titleYear = Regex("""^(?:((?:18|19|20)\d{2})|[’‘'`´](\d\d))\s+""")
    private val spaces = Regex("""\s+""")

    private fun cleanLines(text: String) = text.lineSequence().map {
        it.replace("®", "").replace("™", "").replace('\u00a0', ' ').trim().replace(spaces, " ")
    }.filter { it.isNotBlank() }.toList()

    private fun splitTitle(title: String): Car? {
        val date = titleYear.find(title)
        val name = title.removePrefix(date?.value.orEmpty())
        val make = makes.firstOrNull { name.startsWith("$it ", true) } ?: return null
        val model = name.drop(make.length).trim()
        if (model.isEmpty() || model.length > 60 || model.contains("LICENSE", true) ||
            model.contains("TRADEMARK", true) || model.contains("MOTOR COMPANY", true)) return null
        // A two-digit year is kept literally; e.g. '05 is ambiguous without a source.
        return Car(make = make, model = model, year = date?.groupValues?.get(1).orEmpty().ifEmpty {
            date?.let { "’" + it.groupValues[2] }.orEmpty()
        })
    }

    internal fun parse(front: String, back: String = ""): Car {
        val face = cleanLines(front)
        val reverse = cleanLines(back)
        val lines = face + reverse
        val ratios = lines.flatMap { line -> ratio.findAll(line).map {
            it.groupValues[1].toInt() to it.groupValues[2].toInt()
        }}.filter { (i, n) -> i in 1..n }.distinct()
        fun fraction(big: Boolean) = ratios.filter { (_, n) -> (n >= 100) == big }
            .singleOrNull()?.let { (i, n) -> "$i/$n" }.orEmpty()
        val labels = lines.map { it.replace(ratio, "").trim(' ', '-', '•') }
        val series = labels.filter { it.length in 3..48 && seriesName.matches(it) && !releaseYear.matches(it) }
            .distinctBy { it.uppercase() }.singleOrNull().orEmpty()
        val candidates = (if (face.isNotEmpty()) face else reverse).mapNotNull { line ->
            val title = line.replace(ratio, "").trim(' ', '-', '•')
            val label = explicitName.matchEntire(title)?.groupValues?.get(1)
            when {
                label != null -> splitTitle(label) ?: Car(model = label)
                seriesName.matches(title) -> null
                else -> splitTitle(title)
            }
        }.distinctBy { it.name.uppercase() }
        val model = candidates.singleOrNull() ?: Car()
        // e.g. "JXX42-521A". Don't mistake a model such as "BMW M1000" for a product code.
        val codes = (reverse + face).filter { splitTitle(it) == null && !it.contains("©") }
            .flatMap { row -> skuCode.findAll(row.uppercase()).map { it.value } }.distinct()
        val release = (lines + face.zipWithNext { a, b -> "$a $b" }).mapNotNull {
            releaseYear.matchEntire(it)?.groupValues?.get(1)
        }.distinct().singleOrNull()
        val pack = lines.mapNotNull { packName.find(it)?.groupValues?.get(1) }.distinct().singleOrNull()
        return model.copy(
            release = release.orEmpty(), number = fraction(true), series = series,
            position = fraction(false), sku = codes.singleOrNull().orEmpty(),
            kind = pack?.let { "$it-Pack" } ?: if (lines.any { it.equals("Mainline", true) }) "Mainline" else ""
        )
    }

    /** Parse text in PDF content order. These older cards have a separate year badge at right. */
    internal fun legacy(front: String, back: String): Car {
        val lines = cleanLines(front)
        val banner = Regex("""(?i)^ГАРАЖ МАШИ И ПАПЫ\s*№\s*(\d{1,6})$""")
        val no = banner.matchEntire(lines.firstOrNull().orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        require(no != null && no > 0) { "Не найдены название гаража и номер карточки." }
        val hw = lines.indexOfFirst { it.equals("HOT WHEELS", true) }
        require(hw in 2..6) { "Не удалось прочитать заголовок карточки." }
        val title = lines.subList(1, hw).joinToString(" ")
        val year = Regex(""" (?:18|19|20)\d{2}$""").find(title)?.value.orEmpty()
        val name = title.removeSuffix(year)
        val base = splitTitle(name) ?: Car(model = name)
        val pack = lines.any { it == "В ПАЧКЕ" }
        val slots = lines.withIndex().filter { ratio.matches(it.value) }
        val position = slots.lastOrNull()?.value.orEmpty()
        val number = if (pack || slots.size < 2) "" else slots.first().value
        val sku = lines.firstOrNull { skuCode.matches(it) }.orEmpty()
        val rear = cleanLines(back).takeWhile {
            !it.startsWith("АВИТО", true) && !it.contains('₽') && !it.startsWith("ЦЕНА", true)
        }
        val rearNo = banner.matchEntire(rear.firstOrNull().orEmpty())?.groupValues?.get(1)
        require(rearNo?.toIntOrNull() == no) { "Проверьте номера лицевой и оборотной сторон." }
        val series = when {
            pack -> rear.getOrNull(1).orEmpty().replace(Regex(""" \d+ ИЗ \d+$"""), "")
            slots.size == 2 -> lines.subList(slots.first().index + 1, slots.last().index).joinToString(" ")
            else -> ""
        }
        val stars = lines.firstOrNull { it.contains('☆') || it.contains('★') }
            .orEmpty().filter { it == '★' || it == '☆' }.takeIf { it.length == 10 }.orEmpty()
        val footer = lines.lastOrNull { it.startsWith("MAINLINE ") || it.startsWith("5-PACK ") ||
            it.startsWith("СКРИНШОТ ") }.orEmpty()
        val driveIndex = lines.indexOfFirst { it in setOf("4WD", "AWD", "FR", "FF", "MR", "RR", "RWD", "FWD") }
        val notes = if (driveIndex >= 0) lines.drop(driveIndex + 2).takeWhile { it != footer }.joinToString(" ") else ""
        val spec = lines.indexOfFirst { '★' in it || '☆' in it }.takeIf { it >= 0 }
            ?.let { lines.getOrNull(it + 1) }.orEmpty()
        val motor = Regex("""(?<!\S)(?:V\d{1,2}|L\d{2}|RB\d{2}[A-Z]+|Рядная|Sport Coupe|Chrysler)(?!\S)""")
            .find(spec)?.range?.first ?: spec.length
        fun metric(units: String): String {
            val value = lines.getOrNull(lines.indexOfFirst { it.startsWith(units) } - 1).orEmpty()
            return value.takeIf { it.matches(Regex("""(?:до )?[≈~]?[\d ,.–-]{1,14}""")) }.orEmpty()
        }
        val acceleration = lines.getOrNull(lines.indexOfFirst { it.startsWith("0–100 км/ч") } - 1)
            ?.removeSuffix(" с").orEmpty()
        val infoStart = rear.indexOfFirst { it.startsWith("Hot Wheels ", true) } + 1
        val activity = rear.indexOfFirst { it.startsWith("МАША", true) }
        val table = rear.indexOfFirst { it.startsWith("НАША СЕРИЯ") || it.contains("Набор собран") }
        val row = Regex("""^[✓□]\s*(.+?) (\d+/\d+) (\d+/\d+)$""")
        val race = Regex("""^[✓□]\s*[А-Яа-яЁё -]+ ([A-Za-z].+?) [\d,.]+ км/ч$""")
        val members = rear.mapNotNull { line ->
            if (pack) {
                race.matchEntire(line)?.groupValues?.get(1)
                    ?.replace(Regex("^Red Bull RB"), "Red Bull Racing RB")
                    ?.replace(Regex("^Mercedes W"), "Mercedes-AMG W")
            } else {
                row.matchEntire(line)?.groupValues?.let {
                    if (it[2] == number && it[3] == position) base.name else it[1]
                }
            }
        }
        val tail = rear.drop(rear.indexOfLast { it.startsWith("✓") || it.startsWith("□") } + 1)
        val answer = if (members.isNotEmpty()) tail.drop(1).joinToString(" ") else ""
        val extra = buildList {
            if (pack) lines.firstOrNull { it.startsWith("Гран-при") }?.let { add(it + ".") }
            // Do not mistake a 0–97 km/h test for the 0–100 km/h figure.
            if (driveIndex >= 2 && acceleration.isEmpty()) {
                add(lines[driveIndex - 2] + " " + lines[driveIndex - 1] + ".")
            }
        }.joinToString(" ")
        return base.copy(
            no = no, year = year.trim().ifEmpty { base.year },
            release = lines.getOrNull(hw + 1)?.takeIf { it.matches(Regex("""\d{4}""")) }.orEmpty(),
            number = number, series = series, position = position, sku = sku,
            kind = when {
                pack -> packName.find(footer)?.groupValues?.get(1)?.let { "$it-Pack" }.orEmpty()
                footer.startsWith("MAINLINE") -> "Mainline"
                else -> ""
            },
            color = footer.substringAfter(' ', ""), rarity = stars.take(5).count { it == '★' },
            interest = stars.drop(5).count { it == '★' }, body = spec.take(motor).trim(),
            engine = spec.drop(motor), power = metric("л. с."), speed = metric("км/ч"),
            acceleration = acceleration, drive = lines.getOrNull(driveIndex).orEmpty(), notes = notes,
            factTitle = if (infoStart in 1 until activity) rear[infoStart] else "",
            fact = if (infoStart in 1 until activity) rear.subList(infoStart + 1, activity).joinToString(" ") else "",
            task = if (activity in 0 until table) rear.subList(activity, table).joinToString(" ") else "",
            members = members, answer = answer, bonus = extra
        )
    }

    private fun loadMetadata(doc: PDDocument): Car? {
        val spec = doc.documentCatalog.names?.embeddedFiles?.getValue("card.json") ?: return null
        val payload = spec.embeddedFileUnicode ?: spec.embeddedFile ?: return null
        val buffer = ByteArrayOutputStream()
        payload.createInputStream().use { input ->
            val chunk = ByteArray(4096)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                require(buffer.size() + n <= 128 * 1024) { "Слишком большое вложение card.json." }
                buffer.write(chunk, 0, n)
            }
        }
        return codec.decodeFromString<Car>(buffer.toString("UTF-8"))
    }

    private fun webHost(value: String): String? = runCatching {
        val uri = URI(value)
        uri.host?.takeIf { uri.scheme == "https" && uri.userInfo == null && value.length <= 2048 }
    }.getOrNull()

    private fun legacySources(doc: PDDocument): List<Source> = doc.pages.flatMap { page ->
        page.annotations.filterIsInstance<PDAnnotationLink>().mapNotNull {
            val url = (it.action as? PDActionURI)?.uri ?: return@mapNotNull null
            val host = webHost(url)?.removePrefix("www.") ?: return@mapNotNull null
            if (host in setOf("drive.google.com", "market.yandex.ru", "avito.ru", "ozon.ru",
                    "wildberries.ru", "wb.ru", "ebay.com")) null else Source(host, url)
        }
    }.distinctBy { it.url }.take(12)

    // Older five-pack cards show different crops of the SAME high-resolution photo.
    // Recover the visible crop from the picture hitbox, without opening the link.
    private fun legacyCrop(context: Context, doc: PDDocument, bytes: ByteArray): Bitmap? {
        val page = doc.getPage(0)
        val box = page.cropBox
        val region = page.annotations.filterIsInstance<PDAnnotationLink>().firstOrNull {
            webHost((it.action as? PDActionURI)?.uri.orEmpty()) == "drive.google.com"
        }?.rectangle ?: return null
        if (region.width !in 50f..500f || region.height !in 50f..500f || page.rotation != 0) return null
        val scale = 1200f / maxOf(region.width, region.height)
        val transform = Matrix().apply {
            setScale(scale, scale)
            postTranslate((box.lowerLeftX - region.lowerLeftX) * scale, (region.upperRightY - box.upperRightY) * scale)
        }
        val input = File.createTempFile("legacy", ".pdf", context.cacheDir)
        try {
            input.writeBytes(bytes)
            ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    renderer.openPage(0).use { sheet ->
                        val cropped = Bitmap.createBitmap((region.width * scale).toInt(),
                            (region.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        cropped.eraseColor(android.graphics.Color.WHITE)
                        sheet.render(cropped, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return cropped
                    }
                }
            }
        } finally {
            input.delete()
        }
    }

    private fun originalImage(doc: PDDocument): Bitmap? {
        val resources = doc.getPage(0).resources ?: return null
        val image = resources.xObjectNames.mapNotNull { resources.getXObject(it) as? PDImageXObject }
            .filter { it.width >= 80 && it.height >= 80 && it.width.toLong() * it.height <= 16_000_000 }
            .maxByOrNull { it.width.toLong() * it.height } ?: return null
        return image.getImage(null, (maxOf(image.width, image.height) + 1799) / 1800)
    }

    private fun photo(context: Context, doc: PDDocument, legacyBytes: ByteArray?): String {
        val bitmap = legacyBytes?.let { legacyCrop(context, doc, it) } ?: originalImage(doc) ?: return ""
        val file = File(context.filesDir, "${UUID.randomUUID()}.jpg")
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            return file.absolutePath
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            bitmap.recycle()
        }
    }

    fun importPdf(context: Context, bytes: ByteArray): Car {
        require(bytes.size in 1..(24 * 1024 * 1024)) { "Выберите PDF размером до 24 МБ." }
        PDFBoxResourceLoader.init(context.applicationContext)
        try {
            return PDDocument.load(bytes).use { doc ->
                require(doc.numberOfPages == 2) { "Выберите двухстраничную карточку, а не каталог." }
                val metadata = loadMetadata(doc)
                val data = metadata ?: run {
                    fun read(n: Int) = PDFTextStripper().apply { startPage = n; endPage = n }.getText(doc)
                    legacy(read(1), read(2)).copy(sources = legacySources(doc))
                }
                require(data.no in 1..99999 && data.model.isNotBlank()) { "Проверьте номер и модель в PDF." }
                // Files and external identities from imported documents must not control local storage.
                data.copy(
                    id = UUID.randomUUID().toString(), front = photo(context, doc, bytes.takeIf { metadata == null }),
                    back = "", url = data.url.takeIf { webHost(it) != null }.orEmpty(),
                    sources = data.sources.filter { webHost(it.url) != null }.take(12),
                    rarity = data.rarity.coerceIn(0, 5), interest = data.interest.coerceIn(0, 5)
                )
            }
        } catch (e: Exception) {
            if (e is IllegalArgumentException && e.message?.firstOrNull() in 'А'..'Я') throw e
            throw IllegalArgumentException("Не удалось прочитать карточку. Проверьте формат и защиту PDF.", e)
        }
    }
}

fun readLinks(context: Context, bytes: ByteArray, cars: List<Car>): List<Car> {
    PDFBoxResourceLoader.init(context.applicationContext)
    return PDDocument.load(bytes).use { doc ->
        val entry = doc.documentCatalog.names?.embeddedFiles?.getValue("catalog.json")
        val attachment = requireNotNull(entry?.embeddedFileUnicode ?: entry?.embeddedFile) {
            "В этом PDF нет вложения catalog.json"
        }
        val json = String(attachment.createInputStream().bounded(8 * 1024 * 1024))
        val catalog = codec.decodeFromString<CatalogLinks>(json)
        val links = doc.pages.flatMap { p ->
            p.annotations.filterIsInstance<PDAnnotationLink>().mapNotNull { (it.action as? PDActionURI)?.uri }
        }.toSet()
        catalog.applyTo(cars, links)
    }
}
