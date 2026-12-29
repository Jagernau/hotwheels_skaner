package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
private val rule = 0xffC0C9B9.toInt()
private val condensed by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
private val heavy by lazy { Typeface.create("sans-serif-black", Typeface.ITALIC) }
private val strong by lazy { Typeface.DEFAULT_BOLD }
private val regular by lazy { Typeface.DEFAULT }

internal data class Target(val rect: RectF, val uri: String)
private data class Sheet(val title: String, val scale: Float, val targets: MutableList<Target>)

/**
 * The same Android canvas is used for print and preview. PDFBox adds point-accurate
 * paper size, links, outlines and JSON without rasterizing type or vector artwork.
 */
object GaragePrint {
    private const val CARD_SCALE = (72f * 100f / 25.4f) / 420f

    private fun Frame.drawCard(context: Context, car: Car, collection: List<Car>, releases: List<Release>, back: Boolean, shopping: Boolean = false) {
        val layout = CardLayout(context, canvas, sheet.targets)
        if (back) layout.reverse(car, cardRows(car, collection, releases, shopping), resolveRelease(car, releases))
        else layout.front(car) { icon(car, 22f, 191f, 258f) }
    }

    /** Preview a side without creating a file, allocating a garage number or saving a draft. */
    fun side(context: Context, car: Car, collection: List<Car>, releases: List<Release>, back: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(1260, 1890, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { scale(3f, 3f) }
        Frame(canvas, Sheet("", 1f, mutableListOf())).drawCard(context, car, collection, releases, back, shopping = car.no == 0)
        return bitmap
    }

    fun card(context: Context, car: Car, collection: List<Car>, releases: List<Release> = emptyList()): ByteArray {
        val safe = car.copy(id = "", front = "", back = "", url = car.url.webUrl().orEmpty(),
            sources = car.sources.filter { it.url.webUrl() != null })
        val title = "№ ${car.no.serial()} · ${car.name}"
        return book(context, title, "card.json", codec.encodeToString(safe)) {
            page("Машина", 420, 630, CARD_SCALE) { drawCard(context, car, collection, releases, false) }
            page("Серия и задание", 420, 630, CARD_SCALE) { drawCard(context, car, collection, releases, true) }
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

    fun icon(car: Car, x: Float, y: Float, width: Float) {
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
