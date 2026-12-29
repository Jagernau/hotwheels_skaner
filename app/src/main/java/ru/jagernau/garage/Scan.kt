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
    suspend fun photos(context: Context, front: String): Car = withContext(Dispatchers.IO) {
        require(front.isNotBlank()) { "Снимите упаковку спереди или выберите фото." }
        val file = File(front).canonicalFile
        require(file.parentFile == context.filesDir.canonicalFile || file.parentFile == context.cacheDir.canonicalFile) {
            "Выберите фото в приложении."
        }
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path)) { "Не удалось открыть фото." }
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            suspend fun read(angle: Int) = reader.process(InputImage.fromBitmap(bitmap, angle)).await()
            val face = read(0)
            // Unbranded casting names often appear alone on the strip below the blister.
            val bottom = face.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                line.text.takeIf {
                    box.centerY() >= bitmap.height * .6f && box.centerX() / bitmap.width.toFloat() in 0.25f..0.75f &&
                        box.width() >= bitmap.width * .15f && box.width() > box.height()
                }
            }
            val initial = parse(face.text, bottom = bottom)
            if (initial.series.isNotBlank()) return@withContext initial
            // Use the rotated readings only for the vertical series label and its fraction.
            for (angle in listOf(90, 270)) {
                val side = parse(read(angle).text)
                if (side.series.isNotBlank()) {
                    return@withContext parse(face.text + "\n" + side.series + " " + side.position, bottom = bottom)
                }
            }
            initial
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

    private fun splitTitle(title: String, brands: List<String> = makes): Car? {
        val date = titleYear.find(title)
        val name = title.removePrefix(date?.value.orEmpty())
        val make = brands.firstOrNull { name.startsWith("$it ", true) } ?: return null
        val model = name.drop(make.length).trim()
        if (model.isEmpty() || model.length > 60 || model.contains("LICENSE", true) ||
            model.contains("TRADEMARK", true) || model.contains("MOTOR COMPANY", true)) return null
        // A two-digit year is kept literally; e.g. '05 is ambiguous without a source.
        return Car(make = make, model = model, year = date?.groupValues?.get(1).orEmpty().ifEmpty {
            date?.let { "’" + it.groupValues[2] }.orEmpty()
        })
    }

    private val frontMakes = (makes + listOf(
        "Abarth", "AMC", "Ariel", "Austin", "Austin-Healey", "Automobili Pininfarina",
        "BAC", "Buick", "Caterham", "Citroën", "Citroen", "CUPRA", "Daihatsu", "DeLorean", "De Tomaso",
        "Ducati", "Eagle", "Gordon Murray Automotive", "Harley-Davidson", "Holden", "Infiniti", "International",
        "Kawasaki", "Lancia", "Lincoln", "Lucid", "Mercury", "MG", "Morgan", "Morris", "NIO",
        "Noble", "Opel", "Polestar", "Rimac", "Rivian", "Saab", "Saleen", "Scion", "Škoda", "Skoda",
        "Smart", "Studebaker", "Suzuki", "Triumph", "TVR", "Vauxhall", "Willys", "Yamaha", "Zenvo"
    )).distinct().sortedByDescending { it.length }

    internal fun catalogName(title: String): Car = splitTitle(title, frontMakes) ?: Car(model = title)

    // These are literal name matches, never a hint about the toy's year, rarity or value.
    private val castings = setOf(
        "BONE SHAKER", "TWIN MILL", "TWIN MILL II", "TWIN MILL III", "TWIN MILL GEN-E", "DEORA",
        "DEORA II", "DEORA III", "RODGER DODGER", "DUCK N' ROLL", "CARBONATOR", "RIP ROD", "LOOPSTER",
        "FAST FISH", "MAD MANGA", "TRACK MANGA", "SURF CRATE", "BAJA BONE SHAKER",
        "DAVANCENATOR", "RACE ACE", "24/SEVEN", "GT-SCORCHER", "EL SEGUNDO COUPE", "MIGHTY K",
        "MOD ROD", "THE NASH", "QUICK BITE", "AISLE DRIVER", "TURTOSHELL", "LA TROCA", "DONUT DRIFTER"
    )
    private val roughFraction = Regex(
        """(?i)(?<![A-Z0-9])([O0-9IL|]{1,3})\s*[/⁄∕]\s*([O0-9IL|]{1,3})(?![A-Z0-9])"""
    )
    private val codeRow = Regex(
        """(?i)^(?:(?:SKU|CODE|ITEM|PRODUCT CODE|АРТИКУЛ)\s*[:#-]?\s*)?([A-Z]{3}\d{2}|[A-Z]{2}\d{3}|[A-Z]\d{4})(?:-[A-Z0-9]{2,8})?$"""
    )
    private val nonTitle = Regex(
        """(?i)\b(?:HOT\s*WHEELS|MATTEL|PACK|TREASURE HUNT|NEW FOR|COLLECT|AGES?|PREMIUM|MAINLINE|SERIES|WARNING|DANGER|CHOKING|HAZARD|LICENSED|PRODUCT|MADE IN|GUARANTEED|LIFETIME|SCAN|SCALE|LIMITED EDITION|SPECIAL FEATURE|TRACK STARS|REAL RIDERS|J IMPORTS|ART CARS|RACE DAY|CAR CULTURE|FAST & FURIOUS)\b"""
    )
    private val castingLine = Regex("""[\p{L}\d’'&+.\-() ]{4,44}""")
    private val ageMark = Regex("""(?:^|\s)\d{1,2}\s*\+(?=\s|$)""")
    private val compactYear = Regex("""^[’‘'`´]\s*(\d{2})\s*(?=[a-zA-Z])""")
    private val mercedes = Regex("""(?i)\bMERCEDES (AMG|BENZ)\b""")

    private fun normalizeFront(line: String): String {
        // Fix OCR confusions only inside a number pair. Never alter letters in a model name or SKU.
        val normalized = roughFraction.replace(line) { m ->
            if (m.value.none { it.isDigit() }) m.value
            else m.value.uppercase().replace('O','0').replace('I','1').replace('L','1')
                .replace('|','1').replace('⁄','/').replace('∕','/')
        }
        return normalized.replace(ageMark, " ").trim().replace(compactYear, "’$1 ")
            .replace(mercedes, "Mercedes-$1")
    }

    private fun plausibleCasting(label: String) = castingLine.matches(label) &&
        label.count { it.isLetter() } >= 3 && !nonTitle.containsMatchIn(label) &&
        !seriesName.matches(label) && !releaseYear.matches(label) && !codeRow.matches(label) &&
        !label.startsWith("HW ", true) && frontMakes.none { it.equals(label, true) }

    internal fun parse(front: String, back: String = "", bottom: List<String> = emptyList()): Car {
        val face = cleanLines(front).map(::normalizeFront).filter { it.isNotBlank() }
        val lines = face + cleanLines(back)
        val ratios = lines.flatMap { line -> ratio.findAll(line).map {
            it.groupValues[1].toInt() to it.groupValues[2].toInt()
        }}.filter { (i, n) ->
            // A scale such as 1/64 is not a position. Keep a literal 0/5 without guessing rarity.
            (i in 1..n && !(i == 1 && n in setOf(18, 24, 32, 43, 64))) || (i == 0 && n == 5)
        }.distinct()
        fun fraction(big: Boolean) = ratios.filter { (_, n) -> (n >= 100) == big }
            .singleOrNull()?.let { (i, n) -> "$i/$n" }.orEmpty()
        fun strip(line: String) = line.replace(ratio, "").trim(' ', '-', '•')
        val labels = lines.map(::strip)
        fun seriesLabel(label: String) = seriesName.matches(label) && splitTitle(label, frontMakes) == null
        val series = labels.filter { it.length in 3..48 && seriesLabel(it) && !releaseYear.matches(it) }
            .distinctBy { it.uppercase() }.singleOrNull().orEmpty()
        val titles = face.map(::strip)
        val candidates = titles.mapIndexedNotNull { i, title ->
            val label = explicitName.matchEntire(title)?.groupValues?.get(1)
            val bare = title.replace(titleYear, "")
            val next = titles.getOrNull(i + 1).orEmpty()
            when {
                label != null -> catalogName(label)
                seriesLabel(title) -> null
                title.uppercase().replace('’', '\'') in castings -> Car(model = title)
                frontMakes.any { it.equals(bare, true) } && plausibleCasting(next) &&
                    splitTitle(next, frontMakes) == null -> splitTitle("$title $next", frontMakes)
                nonTitle.containsMatchIn(title) && !title.endsWith(" SERIES", true) -> null
                else -> splitTitle(title, frontMakes)
            }
        }.distinctBy { it.name.uppercase() to it.year }
        val pack = lines.mapNotNull { packName.find(it)?.groupValues?.get(1) }.distinct().singleOrNull()
        val kind = pack?.let { "$it-Pack" } ?: if (lines.any { it.equals("Mainline", true) }) "Mainline" else ""
        if (candidates.size > 1) return Car(kind = kind)
        val hasLabel = series.isNotEmpty() || fraction(true).isNotEmpty() ||
            titles.any { it.replace(" ", "").equals("HOTWHEELS", true) }
        // Only accept an unfamiliar name with one well-positioned line and other package evidence.
        // Never break a tie between two identified models using their positions in the photograph.
        val model = when {
            candidates.isNotEmpty() -> candidates.single()
            hasLabel && pack == null -> cleanLines(bottom.joinToString("\n")).map { strip(normalizeFront(it)) }
                .filter { it in titles && plausibleCasting(it) }.distinctBy { it.uppercase() }.singleOrNull()
                ?.let { Car(model = it) }
            else -> null
        } ?: Car()
        // Do not mistake printed model names (BMW M1000) or stray shelf labels for item codes.
        val codes = labels.mapIndexedNotNull { i, label ->
            val previous = labels.getOrNull(i - 1)?.replace(titleYear, "")
            if (previous != null && frontMakes.any { it.equals(previous, true) }) null
            else codeRow.matchEntire(label)?.groupValues?.get(1)?.uppercase()
        }.distinct()
        val release = (lines + face.zipWithNext { a, b -> "$a $b" }).mapNotNull {
            releaseYear.matchEntire(it)?.groupValues?.get(1)
        }.distinct().singleOrNull()
        return model.copy(
            release = release.orEmpty(), number = fraction(true), series = series,
            position = fraction(false), sku = codes.singleOrNull().orEmpty(),
            kind = kind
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
