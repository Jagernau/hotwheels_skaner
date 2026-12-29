package ru.jagernau.garage

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.PathParser
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.serialization.encodeToString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import kotlin.math.min
import kotlin.math.cos
import kotlin.math.sin

private fun String.key(): String = lowercase().filter(Char::isLetterOrDigit)
private fun Int.serial(): String = toString().padStart(3, '0')
private fun String.value(): String = ifBlank { "—" }

/** A series can return in a different year. A shared five-pack SKU is not a model identity. */
fun ownsMember(car: Car, member: String, collection: List<Car>): Boolean {
    val requested = member.key()
    if (requested.isEmpty()) return false
    val series = car.series.key()
    return (sequenceOf(car) + collection.asSequence()).any { other ->
        (other == car || (
            other.release.trim() == car.release.trim() &&
                if (series.isNotEmpty()) other.series.key() == series
                else car.sku.isNotBlank() && other.sku.key() == car.sku.key()
            )) && (other.model.key() == requested || other.name.key() == requested ||
                (other.year.isNotBlank() && (other.year + other.name).key() == requested))
    }
}

private fun String.webUrl(): String? = runCatching {
    val uri = URI(trim())
    if (uri.scheme.equals("https", true) &&
        !uri.host.isNullOrBlank() && uri.userInfo == null
    ) uri.toASCIIString() else null
}.getOrNull()

private val paper = 0xffFFF8E8.toInt()
private val ink = 0xff082F35.toInt()
private val teal = 0xff185353.toInt()
private val lime = 0xffC3E36C.toInt()
private val flame = 0xffCD3B18.toInt()
private val amber = 0xffFFB92A.toInt()
private val rule = 0xffC0C9B9.toInt()
private val condensed by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
private val heavy by lazy { Typeface.create("sans-serif-black", Typeface.ITALIC) }
private val strong by lazy { Typeface.DEFAULT_BOLD }
private val regular by lazy { Typeface.DEFAULT }

private data class Target(val rect: RectF, val uri: String)
private data class Sheet(val title: String, val scale: Float, val targets: MutableList<Target>)

/**
 * The same Android canvas is used for print and preview. PDFBox adds point-accurate
 * paper size, links, outlines and JSON without rasterizing type or vector artwork.
 */
object GaragePrint {
    private const val CARD_SCALE = (72f * 100f / 25.4f) / 420f

    fun card(context: Context, car: Car, collection: List<Car>): ByteArray {
        val safe = car.copy(id = "", front = "", back = "", url = car.url.webUrl().orEmpty(),
            sources = car.sources.filter { it.url.webUrl() != null })
        val title = "№ ${car.no.serial()} · ${car.name}"
        return book(context, title, "card.json", codec.encodeToString(safe)) {
            page("Машина", 420, 630, CARD_SCALE) { front(car) }
            page("Серия и задание", 420, 630, CARD_SCALE) { reverse(car, collection) }
        }
    }

    fun catalog(context: Context, collection: List<Car>): ByteArray {
        require(collection.isNotEmpty()) { "Добавьте хотя бы одну машину" }
        val ordered = collection.sortedBy { it.no }
        val data = catalogData(ordered)
        return book(context, "Гараж Маши и папы", "catalog.json", data) {
            for (group in ordered.chunked(if (ordered.size > 18) 15 else 18)) {
                val range = "№ ${group.first().no.serial()}   —   ${group.last().no.serial()}"
                page(range, 464, 101 + 66 * group.size + 37, 1f) {
                    index(group, ordered.size, range)
                }
            }
        }
    }

    private fun book(
        context: Context, title: String, filename: String, json: String, render: Book.() -> Unit
    ): ByteArray {
        PDFBoxResourceLoader.init(context.applicationContext)
        val sheets = mutableListOf<Sheet>()
        val draft = ByteArrayOutputStream()
        val document = PdfDocument()
        try {
            Book(document, sheets).render()
            document.writeTo(draft)
        } finally {
            document.close()
        }
        PDDocument.load(draft.toByteArray()).use { pdf ->
            pdf.documentInformation.title = title
            val outline = PDDocumentOutline()
            pdf.documentCatalog.documentOutline = outline
            sheets.forEachIndexed { index, sheet ->
                val page = pdf.getPage(index)
                val k = sheet.scale
                val height = page.mediaBox.height * k
                if (k != 1f) {
                    PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.PREPEND, true).use {
                        it.transform(Matrix.getScaleInstance(k, k))
                    }
                    page.mediaBox = PDRectangle(page.mediaBox.width * k, height)
                    page.cropBox = page.mediaBox
                }
                outline.addLast(PDOutlineItem().apply {
                    this.title = sheet.title
                    setDestination(page)
                })
                sheet.targets.forEach { hit ->
                    val r = hit.rect
                    page.annotations.add(PDAnnotationLink().apply {
                        rectangle = PDRectangle(r.left * k, height - r.bottom * k, r.width() * k, r.height() * k)
                        borderStyle = PDBorderStyleDictionary().apply { width = 0f }
                        action = PDActionURI().apply { setURI(hit.uri) }
                    })
                }
            }
            outline.openNode()
            val bytes = json.toByteArray(Charsets.UTF_8)
            val attachment = PDEmbeddedFile(pdf, bytes.inputStream(), COSName.FLATE_DECODE).apply {
                subtype = "application/json"
                size = bytes.size
            }
            val spec = PDComplexFileSpecification().apply {
                file = filename
                fileUnicode = filename
                embeddedFile = attachment
                embeddedFileUnicode = attachment
            }
            val names = PDDocumentNameDictionary(pdf.documentCatalog)
            names.embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { setNames(mapOf(filename to spec)) }
            pdf.documentCatalog.names = names
            return ByteArrayOutputStream().also { pdf.save(it) }.toByteArray()
        }
    }

    private class Book(val doc: PdfDocument, val sheets: MutableList<Sheet>) {
        fun page(title: String, w: Int, h: Int, scale: Float, paint: Frame.() -> Unit) {
            val current = doc.startPage(PdfDocument.PageInfo.Builder(w, h, sheets.size + 1).create())
            val sheet = Sheet(title, scale, mutableListOf())
            sheets.add(sheet)
            try {
                current.canvas.drawColor(paper)
                Frame(current.canvas, sheet).paint()
            } finally {
                doc.finishPage(current)
            }
        }
    }
}

private class Frame(val canvas: Canvas, val sheet: Sheet) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val type = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    private fun box(left: Int, top: Int, right: Int, bottom: Int, color: Int) {
        brush.color = color
        canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), brush)
    }

    private fun shape(color: Int, data: String) {
        brush.color = color
        PathParser.createPathFromPathData(data)?.let { canvas.drawPath(it, brush) }
    }

    private fun checker(x: Int, y: Int, unit: Int) {
        repeat(3) { row ->
            repeat(5) { col ->
                if ((row + col) % 2 == 0) {
                    val left = x + col * unit
                    val top = y + row * unit
                    box(left, top, left + unit, top + unit, lime)
                }
            }
        }
    }

    /** Fit short labels first by slightly condensing, then shorten at a safe boundary. */
    private fun label(
        value: String, x: Int, baseline: Int, max: Int, size: Int, color: Int = ink,
        font: Typeface = strong, alignment: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f
    ) {
        val line = value.replace('\n', ' ').trim()
        if (line.isEmpty()) return
        type.color = color
        type.typeface = font
        type.textAlign = alignment
        type.textSize = size.toFloat()
        type.letterSpacing = spacing
        type.textScaleX = 1f
        val width = type.measureText(line)
        if (width > max) type.textScaleX = (max / width).coerceAtLeast(.76f)
        if (type.measureText(line) > max) type.textSize *= .83f
        val fitted = TextUtils.ellipsize(line, type, max.toFloat(), TextUtils.TruncateAt.END)
        canvas.drawText(fitted.toString(), x.toFloat(), baseline.toFloat(), type)
    }

    private fun paragraph(
        value: String, y: Int, height: Int, color: Int = ink, initialSize: Int = 15
    ) {
        if (value.isBlank()) return
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            typeface = regular
        }
        val text = value.trim().replace(Regex("\\s+"), " ")
        for (size in initialSize downTo 11) {
            p.textSize = size.toFloat()
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, p, 382)
                .setIncludePad(false)
                .setMaxLines(if (size == 11) maxOf(1, (height / p.fontSpacing).toInt()) else Int.MAX_VALUE)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            if (layout.height <= height || size == 11) {
                canvas.save()
                canvas.translate(19f, y.toFloat())
                canvas.clipRect(0, 0, 382, height)
                layout.draw(canvas)
                canvas.restore()
                return
            }
        }
    }

    private fun banner(car: Car) {
        box(6, 6, 414, 624, ink)
        box(7, 39, 413, 623, paper)
        checker(20, 15, 5)
        label("ГАРАЖ МАШИ И ПАПЫ", 62, 28, 255, 14, paper, spacing = .14f)
        label("№ ${car.no.serial()}", 401, 29, 76, 19, amber, condensed, Paint.Align.RIGHT)
    }

    private fun photo(car: Car) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        if (car.front.isNotBlank()) BitmapFactory.decodeFile(car.front, opts)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        val bitmap = if (car.front.isBlank()) null else BitmapFactory.decodeFile(car.front, opts)
        if (bitmap == null) {
            box(7, 105, 296, 394, Color.rgb(237, 235, 212))
            icon(car, 22f, 191f, 258f)
            label(car.name.uppercase(), 151, 335, 252, 19, teal, condensed, Paint.Align.CENTER)
            return
        }
        // Preserve the nose and tail on wide racing photos, and the blister at the foot of tall packages.
        val ratio = bitmap.width.toFloat() / bitmap.height
        val bounds = RectF(7f, 105f, 296f, 394f)
        val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (ratio > 1.12f || ratio < .9f) {
            box(7, 105, 296, 394, Color.rgb(237, 235, 212))
            val scale = 289f / maxOf(bitmap.width, bitmap.height)
            val h = bitmap.height * scale
            val w = bitmap.width * scale
            if (ratio > 1.75f) {
                val center = 105f + h + (289f - h) / 2f
                bounds.bottom = 105f + h
                icon(car, 42f, center - 47f, 218f)
            } else {
                bounds.inset((289f - w) / 2, (289f - h) / 2)
            }
            canvas.drawBitmap(bitmap, null, bounds, photoPaint)
        } else {
            val side = min(bitmap.width, bitmap.height)
            val x = (bitmap.width - side) / 2
            val y = (bitmap.height - side) / 2
            canvas.drawBitmap(bitmap, Rect(x, y, x + side, y + side), bounds, photoPaint)
        }
    }

    private fun rating(name: String, count: Int, center: Int) {
        label(name, center, 416, 183, 14, ink, strong, Paint.Align.CENTER)
        if (count !in 1..5) {
            label("—", center, 445, 160, 20, teal, regular, Paint.Align.CENTER)
            return
        }
        repeat(5) { i ->
            val cx = center + (i - 2) * 23
            val star = Path()
            repeat(10) { j ->
                val angle = (j * 36 - 90) * Math.PI / 180
                val radius = if (j % 2 == 0) 10.0 else 4.3
                val px = (cx + radius * cos(angle)).toFloat()
                val py = (437 + radius * sin(angle)).toFloat()
                if (j == 0) star.moveTo(px, py) else star.lineTo(px, py)
            }
            star.close()
            brush.color = if (i < count) flame else teal
            brush.style = if (i < count) Paint.Style.FILL else Paint.Style.STROKE
            brush.strokeWidth = 1f
            canvas.drawPath(star, brush)
            brush.style = Paint.Style.FILL
        }
    }

    fun front(car: Car) {
        banner(car)
        val showYear = car.year.isNotBlank()
        label(car.name.uppercase().value(), 16, 85, if (showYear) 270 else 381, 35, ink, heavy)
        if (showYear) {
            shape(flame, "M323 48H413V97H303Z")
            label(car.year, 363, 86, 85, 32, paper, heavy, Paint.Align.CENTER)
        }
        photo(car)
        box(296, 105, 413, 394, ink)
        val pack = car.kind.contains("pack", true) || car.kind.contains("набор", true)
        val stats = listOf(
            "HOT WHEELS" to car.release,
            (if (pack) "НАБОР" else "В КОЛЛЕКЦИИ") to (if (pack) car.series.ifBlank { car.kind } else car.number),
            (if (pack) "В НАБОРЕ" else car.series.ifBlank { "В СЕРИИ" }) to car.position,
            "АРТИКУЛ" to car.sku
        )
        stats.forEachIndexed { i, (name, value) ->
            val top = 105 + i * 72
            if (i != 0) box(307, top, 402, top + 1, Color.rgb(78, 111, 101))
            label(name.uppercase(), 354, top + 22, 105, 12, paper, strong, Paint.Align.CENTER)
            label(value.value(), 354, top + 57, 103, 27, if (i == 3) amber else lime, condensed, Paint.Align.CENTER)
        }
        rating("Редкость", car.rarity, 103)
        rating("Интерес коллекционеров", car.interest, 303)
        box(18, 458, 402, 460, teal)
        label(car.body.uppercase().value(), 18, 482, 177, 16, flame, condensed)
        label(car.engine.value(), 401, 482, 196, 15, ink, strong, Paint.Align.RIGHT)
        val drive = when (car.drive.uppercase()) {
            "FR", "MR", "RR", "RWD" -> "задний привод"
            "FF", "FWD" -> "передний привод"
            "AWD", "4WD", "4×4", "4X4" -> "полный привод"
            else -> "привод"
        }
        listOf(
            car.power to "л. с.", car.speed to "км/ч",
            car.acceleration.let { if (it.lastOrNull()?.isDigit() == true) "$it с" else it } to "0–100 км/ч",
            car.drive to drive
        ).forEachIndexed { i, (n, caption) ->
            val x = 10 + i * 100
            if (i != 0) box(x, 495, x + 1, 551, rule)
            label(n.value(), x + 50, 522, 91, 29, ink, condensed, Paint.Align.CENTER)
            label(caption, x + 50, 545, 92, 12, teal, strong, Paint.Align.CENTER)
        }
        paragraph(car.notes, 559, 35, initialSize = 14)
        box(7, 598, 413, 624, ink)
        label(car.kind.uppercase().ifBlank { "HOT WHEELS" }, 18, 615, 125, 12, lime, condensed)
        label(car.color.uppercase(), 401, 615, 246, 12, paper, strong, Paint.Align.RIGHT)
    }

    fun reverse(car: Car, collection: List<Car>) {
        banner(car)
        val members = car.members.map(String::trim).filter(String::isNotEmpty).distinctBy { it.key() }
            .ifEmpty { listOf(car.name.value()) }
        val checked = members.map { ownsMember(car, it, collection) }
        val owned = checked.count { it }
        val title = car.series.ifBlank { car.kind.ifBlank { "Наш гараж" } }
        label(title.uppercase(), 16, 83, 265, 33, ink, heavy)
        label("$owned ИЗ ${members.size}", 401, 71, 108, 25, flame, condensed, Paint.Align.RIGHT)
        label("в списке", 401, 89, 107, 12, teal, strong, Paint.Align.RIGHT)
        val seriesInfo = listOf("Hot Wheels ${car.release}".trim(), car.position, car.sku)
            .filter { it.isNotBlank() }.joinToString("   /   ")
        label(seriesInfo, 19, 110, 382, 14)
        box(18, 119, 402, 121, teal)
        label(car.factTitle.ifBlank { "О машине" }.uppercase(), 19, 139, 382, 17, flame, condensed)
        paragraph(car.fact.ifBlank {
            listOf(car.name, car.year, car.body, car.engine, car.color).filter(String::isNotBlank).joinToString(" • ")
        }, 145, 60)

        box(7, 210, 413, 260, ink)
        label("ЗАДАНИЕ ДЛЯ МАШИ", 19, 227, 382, 15, lime, condensed)
        paragraph(car.task.ifBlank { "Найди на машинке три детали, которых нет у других машин в гараже." },
            230, 28, paper, 14)
        label("НАША СЕРИЯ", 19, 280, 151, 17, flame, condensed)
        val progress = when {
            car.members.isEmpty() -> "Карточка № ${car.no.serial()}"
            owned == members.size -> "Весь список собран!"
            else -> "Осталось найти ${members.size - owned}"
        }
        label(progress, 401, 280, 225, 14, teal, strong, Paint.Align.RIGHT)
        box(18, 286, 402, 288, teal)

        // One or two columns. The complete unshortened list is also kept in card.json.
        val two = members.size > 6
        val rows = if (two) 7 else 6
        val cell = if (two) 193 else 383
        val step = min(25, 125 / min(rows, members.size))
        members.take(rows * 2).forEachIndexed { index, member ->
            val x = 20 + index / rows * cell
            val top = 290 + index % rows * step
            if (checked[index]) {
                box(x, top, x + cell - 3, top + step, Color.rgb(227, 236, 205))
                shape(teal, "M${x + 5} ${top + step / 2}l4 4 7 -8 2 2 -9 10 -6 -6Z")
            } else {
                brush.style = Paint.Style.STROKE
                brush.color = teal
                brush.strokeWidth = 1f
                val y = top + step / 2f
                canvas.drawRect(x + 6f, y - 4f, x + 14f, y + 4f, brush)
                brush.style = Paint.Style.FILL
            }
            label(member, x + 23, top + step / 2 + 5, cell - 30, if (two) 13 else 15, ink,
                if (checked[index]) strong else regular)
            box(x, top + step - 1, x + cell - 3, top + step, rule)
        }
        if (members.size <= 2) {
            icon(car, 134f, if (members.size == 1) 335f else 352f, 152f)
        }
        val footer = when {
            car.members.isEmpty() -> "Список серии можно дополнить в гараже."
            members.size > rows * 2 -> "Еще ${members.size - rows * 2} позиций в приложении"
            else -> "Галочкой отмечены машины из нашего гаража."
        }
        label(footer, 19, 433, 382, 13, teal, regular)
        box(7, 441, 413, 516, ink)
        label(if (car.answer.isBlank()) "ИГРА В ГАРАЖЕ" else "ОТВЕТ", 19, 461, 380, 15, lime, condensed)
        paragraph(car.answer.ifBlank { "Посмотри на машинку десять секунд, закрой глаза и опиши ее по памяти. Папа проверит!" },
            467, 45, paper, 14)
        val hasEdition = car.bonus.isBlank() && car.hasEvidence
        label(when {
            hasEdition -> "О ВЫПУСКЕ • ${car.edition}"
            car.bonus.isBlank() -> "ИДЕЯ ДЛЯ ИГРЫ"
            else -> "ЕЩЕ ОДИН ФАКТ"
        }, 19, 536, 381, 15, flame, condensed)
        paragraph(if (hasEdition) car.collectible else car.bonus.ifBlank { "Нарисуй для ${car.name} новую раскраску и придумай свой гоночный номер." },
            542, 43, ink, 14)
        box(18, 589, 402, 590, rule)
        val sources = car.sources.sortedByDescending { hasEdition && it.url == car.evidence }.mapNotNull { item -> item.url.webUrl()?.let { item.title to it } }
            .distinctBy { it.second }.take(8)
        if (sources.isEmpty()) label("ГАРАЖ МАШИ И ПАПЫ", 210, 610, 380, 12, teal, strong, Paint.Align.CENTER, .1f)
        sources.forEachIndexed { i, (name, url) ->
            val w = 386 / sources.size
            val left = 17 + i * w
            type.isUnderlineText = true
            label(name.ifBlank { "Ссылка ${i + 1}" }, left + w / 2, 610, w - 4, 12, teal, strong, Paint.Align.CENTER)
            type.isUnderlineText = false
            sheet.targets.add(Target(RectF(left.toFloat(), 591f, (left + w).toFloat(), 622f), url))
        }
    }

    private fun icon(car: Car, x: Float, y: Float, width: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(width / 240f, width / 240f)
        val art = silhouette(car)
        shape(Color.BLACK, art.body)
        shape(paper, art.window)
        for (center in listOf(46f, 190f)) {
            listOf(22f to paper, 19f to Color.BLACK, 12f to paper, 9f to Color.BLACK, 3f to paper)
                .forEach { (radius, fill) ->
                    brush.color = fill
                    canvas.drawCircle(center, 70f, radius, brush)
                }
        }
        canvas.restore()
    }

    fun index(group: List<Car>, count: Int, range: String) {
        box(0, 0, 464, 101, ink)
        shape(flame, "M358 0H464V101H334Z")
        checker(20, 15, 8)
        label("КАТАЛОГ HOT WHEELS", 69, 27, 254, 12, lime, strong, spacing = .13f)
        label("ГАРАЖ МАШИ И ПАПЫ", 18, 64, 312, 29, paper, condensed)
        val tip = if (group.any { it.url.webUrl() != null }) "Строки со стрелкой открывают карточку"
            else "Коллекция по порядку номеров"
        label(tip, 20, 86, 308, 14, paper, regular)
        label(count.toString(), 402, 64, 89, 65, paper, heavy, Paint.Align.CENTER)
        val plural = when {
            count % 100 in 11..14 -> "МАШИН"
            count % 10 == 1 -> "МАШИНА"
            count % 10 in 2..4 -> "МАШИНЫ"
            else -> "МАШИН"
        }
        label(plural, 401, 85, 88, 12, paper, strong, Paint.Align.CENTER, .09f)
        group.forEachIndexed { i, car ->
            val y = 101 + i * 66
            if (i > 0) box(19, y, 446, y + 1, rule)
            box(64, y + 15, 65, y + 51, rule)
            label(car.no.serial(), 37, y + 41, 43, 21, flame, condensed, Paint.Align.CENTER)
            label(car.make.uppercase(), 76, y + 24, 217, 12, teal, strong, spacing = .08f)
            label(car.model.value(), 75, y + 48, 217, 19)
            icon(car, 301f, y + 4f, 126f)
            val url = car.url.webUrl()
            if (url != null) {
                shape(teal, "M439 ${y + 26}l7 7 -7 7 -2 -2 5 -5 -5 -5Z")
                sheet.targets.add(Target(RectF(0f, y.toFloat(), 464f, y + 66f), url))
            } else {
                brush.color = rule
                canvas.drawCircle(442f, y + 33f, 3f, brush)
            }
        }
        val end = 101 + group.size * 66
        box(0, end, 464, end + 37, ink)
        label("HOT WHEELS", 20, end + 23, 154, 12, lime, strong, spacing = .1f)
        repeat(11) { shape(Color.rgb(106, 148, 128), "M${198 + it * 6} ${end + 13}h3l-5 11h-3Z") }
        label(range, 443, end + 24, 150, 12, paper, strong, Paint.Align.RIGHT)
    }
}

// Self-contained artwork. No imported SVG or HTML is interpreted by the renderer.
private data class Silhouette(val body: String, val window: String) {
    fun svg() = buildString {
        append("""<svg xmlns="http://www.w3.org/2000/svg" width="240" height="96" viewBox="0 0 240 96">""")
        append("""<path fill="#000000" d="$body"/><path fill="#FFF8E8" d="$window"/>""")
        for (x in listOf(46, 190)) {
            for ((i, radius) in listOf(22, 19, 12, 9, 3).withIndex()) {
                val fill = if (i % 2 == 0) "#FFF8E8" else "#000000"
                append("""<circle cx="$x" cy="70" r="$radius" fill="$fill"/>""")
            }
        }
        append("</svg>")
    }
}

private fun silhouette(car: Car): Silhouette {
    val description = "${car.body} ${car.model} ${car.series}".lowercase()
    fun matches(vararg tags: String) = tags.any { it in description }
    return when {
        matches("болид", "formula 1", "f1 ", "формула") -> Silhouette(
            "M3 32H27V46L59 42L88 26H102L110 42H119L122 35H133L135 42L211 58L228 72H237V78H14L16 57L7 55Z",
            "M66 70L130 52L147 54L109 60L86 70ZM113 71L134 61L168 60L143 64Z"
        )
        matches("truck", "пикап", "pickup", "f-150", "620") -> Silhouette(
            "M6 38H109V12Q113 9 142 12L171 38L223 43L232 50V67H237V78H7L4 66L7 56Z",
            "M115 17H140L161 38H115ZM13 44H103V46H13ZM109 42H111V72H157V74H109Z"
        )
        matches("suv", "внедорож", "blazer", "wagon", "van", "минивэн", "универсал") -> Silhouette(
            "M5 42L23 14H144L172 41L223 45L233 52V67H238V77H4Z",
            "M13 40L27 19H65V40ZM72 19H107V40H72ZM114 19H142L162 40H114ZM73 48H157V50H73Z"
        )
        matches("hyper", "гипер", "спорт", "super", "гон", "gtp", "le mans") -> Silhouette(
            "M4 29H29L28 42L59 45L91 31Q110 23 142 34L171 48Q209 41 231 65L237 77H6L11 54Z",
            "M81 42Q106 22 149 42L116 45ZM71 55L136 49L145 58L124 55ZM105 72L164 58L131 72Z"
        )
        else -> Silhouette(
            "M5 43L49 39Q75 20 117 21Q137 21 170 41L220 46L232 54L234 66H238V76L175 79H10L3 68L8 60Z",
            "M62 40Q83 28 101 27L98 41ZM108 26Q127 23 158 41H105ZM70 54H162L139 56H70ZM84 71L164 67V71Z"
        )
    }
}

private fun catalogData(ordered: List<Car>): String {
    val records = JSONArray()
    for (car in ordered) {
        val url = car.url.webUrl().orEmpty()
        val id = Regex("""^https://drive\.google\.com/file/d/([a-zA-Z0-9_-]+)(?:/|$)""")
            .find(url)?.groupValues?.get(1).orEmpty()
        records.put(JSONObject().apply {
            put("no", car.no)
            put("make", car.make)
            put("model", car.model)
            put("id", id)
            put("url", url)
            put("file", car.serial() + "_" + car.name.take(54).replace(Regex("[^А-Яа-яЁёA-Za-z0-9-]+"), "_") + ".pdf")
            put("side", silhouette(car).svg())
        })
    }
    val layout = JSONObject().apply {
        put("width", 464)
        put("top", 101)
        put("step", 66)
        put("foot", 37)
        put("split_after", 18)
        put("per_page", 15)
        put("side_box", JSONArray(listOf(301, 4, 427, 54.4)))
        put("link", "https://drive.google.com/file/d/{id}/view")
        put("palette", JSONObject(mapOf("paper" to "#FFF8E8", "ink" to "#082F35", "make" to "#185353",
            "digits" to "#CD3B18", "check" to "#C3E36C", "rule" to "#C0C9B9")))
    }
    return JSONObject().put("version", 1).put("records", records).put("layout", layout).toString()
}
