package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.net.URI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val paper = 0xffFFF5DC.toInt()
private val ink = 0xff082F35.toInt()
private val teal = 0xff125255.toInt()
private val soft = 0xff3B5D58.toInt()
private val lime = 0xffC3E36C.toInt()
private val flame = 0xffCE421E.toInt()
private val amber = 0xffFFBB43.toInt()
private val rule = 0xffB8BCA7.toInt()
private val selection = 0xffE7E9CB.toInt()
private val center = Paint.Align.CENTER
private val right = Paint.Align.RIGHT

/** One 420 × 630 grid for the screen and both 100 × 150 mm print pages. */
internal class CardLayout(
    context: Context, private val canvas: Canvas, private val links: MutableList<Target>
) {
    private val regular = Typeface.createFromAsset(context.assets, "card/Inter-Regular.ttf")
    private val bold = Typeface.createFromAsset(context.assets, "card/Inter-Bold.ttf")
    private val display = Typeface.createFromAsset(context.assets, "card/BarlowCondensed-BoldItalic.ttf")
    private val condensed = Typeface.createFromAsset(context.assets, "card/Oswald-Bold.ttf")
    private val smallCaps = Typeface.createFromAsset(context.assets, "card/Montserrat-Bold.ttf")
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        isLinearText = true
    }

    private fun box(x: Int, y: Int, end: Int, bottom: Int, color: Int) {
        brush.color = color
        canvas.drawRect(x.toFloat(), y.toFloat(), end.toFloat(), bottom.toFloat(), brush)
    }

    private fun line(
        value: String, x: Int, y: Int, width: Int, size: Number, font: Typeface = bold,
        color: Int = ink, align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f, underline: Boolean = false
    ) {
        val label = value.trim().replace('\n', ' ')
        if (label.isEmpty()) return
        val alternate = font == display && label.any { it in 'А'..'я' || it == 'Ё' }
        text.typeface = if (alternate) condensed else font
        text.textSkewX = if (alternate) -.12f else 0f
        text.textAlign = align
        text.isUnderlineText = underline
        text.color = color
        text.letterSpacing = spacing
        text.textScaleX = 1f
        text.textSize = size.toFloat()
        val fit = width / text.measureText(label).coerceAtLeast(1f)
        if (fit < 1f) {
            // Long model names shrink uniformly before any horizontal compression.
            val shrink = fit.coerceAtLeast(if (font == display) .56f else .86f)
            text.textSize *= shrink
            text.textScaleX = (fit / shrink).coerceAtLeast(.76f)
        }
        // Guard backend-specific glyph measurements, including italic overhang.
        val fitted = if (text.measureText(label) <= width + .25f) label else {
            val available = width - text.measureText("…")
            var n = text.breakText(label, true, available.coerceAtLeast(0f), null)
            if (n > 0 && label[n - 1].isHighSurrogate()) n--
            label.take(n).trimEnd() + "…"
        }
        val left = when (align) {
            Paint.Align.LEFT -> x
            Paint.Align.CENTER -> x - width / 2
            Paint.Align.RIGHT -> x - width
        }
        canvas.save()
        canvas.clipRect(left - 1, 0, left + width + 2, 630)
        canvas.drawText(fitted, x.toFloat(), y.toFloat(), text)
        canvas.restore()
    }

    private fun paragraph(value: String, y: Int, end: Int, size: Float, color: Int = ink, centered: Boolean = false) {
        val body = value.trim().replace(Regex("\\s+"), " ")
        if (body.isEmpty()) return
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            isLinearText = true
            typeface = regular
            this.color = color
        }
        val height = end - y
        var px = size
        while (true) {
            paint.textSize = px
            val last = px <= 10f
            val layout = StaticLayout.Builder.obtain(body, 0, body.length, paint, 376)
                .setIncludePad(false)
                .setAlignment(if (centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.08f)
                .setMaxLines(if (last) (height / (paint.fontSpacing * 1.08f)).toInt().coerceAtLeast(1) else Int.MAX_VALUE)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            if (layout.height <= height || last) {
                canvas.save()
                canvas.translate(22f, y.toFloat())
                canvas.clipRect(0, 0, 376, height)
                layout.draw(canvas)
                canvas.restore()
                return
            }
            px -= .4f
        }
    }

    private fun banner(car: Car) {
        canvas.drawColor(paper)
        box(6, 6, 414, 624, ink)
        box(8, 39, 412, 622, paper)
        repeat(3) { row ->
            repeat(8) { col ->
                if ((row + col) % 2 == 0) {
                    val x = 20 + col * 5
                    val y = 15 + row * 5
                    box(x, y, x + 5, y + 5, lime)
                }
            }
        }
        line("ГАРАЖ МАШИ И ПАПЫ", 73, 28, 245, 13, smallCaps, paper, spacing = .095f)
        val serial = if (car.no > 0) "№ ${car.serial()}" else "НАХОДКА"
        line(serial, 399, 29, 78, if (car.no > 0) 17 else 14, condensed, amber, right)
    }

    private fun photo(car: Car): Bitmap? {
        if (car.front.isBlank()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeFile(car.front, opts)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(car.front, opts)
    }

    private fun placePhoto(bitmap: Bitmap, wide: Boolean) {
        val bounds = if (wide) RectF(8f, 106f, 412f, 273f) else RectF(8f, 106f, 295f, 394f)
        val scale = min(bounds.width() / bitmap.width, bounds.height() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        // Preserve the entire blister on tall photos. A near-square crop fills the frame.
        val rect = RectF(bounds)
        if (w < bounds.width() * .94f || h < bounds.height() * .94f) {
            rect.inset((bounds.width() - w) / 2f, (bounds.height() - h) / 2f)
        } else {
            val fill = maxOf(bounds.width() / bitmap.width, bounds.height() / bitmap.height)
            rect.inset((bounds.width() - bitmap.width * fill) / 2f, (bounds.height() - bitmap.height * fill) / 2f)
        }
        canvas.save()
        canvas.clipRect(bounds)
        canvas.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    }

    private fun packageData(car: Car, wide: Boolean) {
        val pack = car.kind.contains("pack", true) || car.kind.contains("набор", true)
        val f1 = pack && (car.team.isNotBlank() || car.series.contains("formula 1", true) || car.series.contains("F1", true))
        val stats = listOf(
            "HOT WHEELS" to car.release,
            when {
                f1 -> "СЕЗОН F1" to car.year
                pack -> "НАБОР" to car.series.ifBlank { car.kind }
                else -> "В КОЛЛЕКЦИИ" to car.number
            },
            (if (pack) "В ПАЧКЕ" else car.series.ifBlank { "В СЕРИИ" }) to car.position,
            "АРТИКУЛ" to car.sku
        )
        if (wide) box(7, 273, 413, 338, ink) else box(295, 106, 413, 394, ink)
        stats.forEachIndexed { i, (name, value) ->
            val x = if (wide) 58 + i * 101 else 354
            val top = if (wide) 273 else 106 + i * 72
            if (i > 0) {
                val divider = 0xff527774.toInt()
                if (wide) box(x - 51, 282, x - 50, 329, divider) else box(308, top, 400, top + 1, divider)
            }
            val caption = if (name.contains("vs.", true)) name else name.uppercase()
            line(caption, x, top + if (wide) 19 else 21, if (wide) 93 else 105, 10, smallCaps, paper, center)
            line(value.ifBlank { "—" }, x, top + if (wide) 51 else 55, if (wide) 93 else 104,
                if (wide) 25 else 26, condensed, if (i == 3) amber else lime, center)
        }
        if (wide) {
            line(car.team.ifBlank { car.series.ifBlank { car.name } }.uppercase(), 21, 361, 233, 17, condensed, flame)
            line(car.teamMotor, 399, 361, 140, 12, bold, ink, right)
            line(car.race.ifBlank { car.name }, 21, 382, 378, 12.5f, regular)
            box(21, 393, 399, 394, ink)
        }
    }

    private fun rating(name: String, count: Int, x: Int) {
        line(name, x, 416, 184, 12.4f, bold, ink, center)
        repeat(5) { i ->
            val cx = x + (i - 2) * 24
            val star = Path()
            repeat(10) { j ->
                val angle = (j * 36 - 90) * Math.PI / 180
                val radius = if (j % 2 == 0) 8.6 else 3.4
                val px = (cx + radius * cos(angle)).toFloat()
                val py = (437 + radius * sin(angle)).toFloat()
                if (j == 0) star.moveTo(px, py) else star.lineTo(px, py)
            }
            star.close()
            brush.color = if (i < count) flame else if (count == 0) rule else soft
            brush.style = if (i < count) Paint.Style.FILL else Paint.Style.STROKE
            brush.strokeWidth = .7f
            canvas.drawPath(star, brush)
            brush.style = Paint.Style.FILL
        }
    }

    fun front(car: Car, placeholder: () -> Unit) {
        banner(car)
        val hasYear = car.year.isNotBlank()
        line(car.name.uppercase(), 16, 85, if (hasYear) 287 else 384, 40, display)
        if (hasYear) {
            brush.color = flame
            canvas.drawPath(Path().apply {
                moveTo(323f, 48f); lineTo(412f, 48f); lineTo(412f, 97f); lineTo(310f, 97f); close()
            }, brush)
            line(car.year, 363, 86, 85, 36.4f, display, paper, center)
        }
        val bitmap = photo(car)
        val wide = bitmap != null && bitmap.width >= bitmap.height * 1.75f
        if (bitmap == null) {
            placeholder()
            line(car.name.uppercase(), 151, 335, 252, 19, condensed, teal, center)
        } else placePhoto(bitmap, wide)
        packageData(car, wide)
        rating("Редкость", car.rarity, 108)
        rating("Интерес коллекционеров", car.interest, 311)
        box(209, 405, 210, 448, rule)
        box(21, 458, 399, 459, ink)
        specs(car)
        box(7, 596, 413, 623, ink)
        line(car.kind.uppercase().ifBlank { "HOT WHEELS" }, 20, 615, 115, 12, condensed, lime)
        line(car.color.uppercase(), 399, 614, 258, 10, smallCaps, paper, right)
    }

    private fun specs(car: Car) {
        val drive = when (car.drive.uppercase()) {
            "FR", "MR", "RR", "RWD" -> "задний привод"
            "FF", "FWD" -> "передний привод"
            "AWD", "4WD", "4×4", "4X4" -> "полный привод"
            else -> "привод"
        }
        val third = if (car.acceleration.isNotBlank()) {
            val value = car.acceleration
            (if (value.last().isDigit()) "$value с" else value) to "0–100 км/ч"
        } else car.metric to car.metricLabel
        val first = if (car.power.isBlank() && car.quarterMile.isNotEmpty())
            car.quarterMile to "на 402 м" else car.power to "л. с."
        val metrics = listOf(first, car.speed to "км/ч", third, car.drive to drive)
            .filter { it.first.isNotBlank() && it.second.isNotBlank() }
        val heading = car.body.ifBlank { if (metrics.isEmpty()) "МИНИАТЮРА" else "ТЕХНИКА" }
        line(heading.uppercase(), 21, 482, if (car.engine.isEmpty()) 378 else 166, 14, condensed, flame)
        line(car.engine, 399, 482, 205, 11.9f, bold, ink, right)
        if (metrics.isEmpty()) {
            // A scan often identifies only the toy. Keep an unverified engine or speed off the page.
            line(car.name.uppercase(), 210, 524, 370, 34, display, ink, center)
            val summary = listOf(car.series, car.position, car.sku).filter { it.isNotBlank() }.joinToString("   /   ")
            line(summary, 210, 545, 372, 12, bold, teal, center)
        } else {
            val columns = metrics.size
            metrics.forEachIndexed { i, (n, caption) ->
                val x = 7 + i * 406 / columns
                val middle = x + 203 / columns
                if (i != 0) box(x, 496, x + 1, 542, rule)
                line(n, middle, 521, 406 / columns - 10, 29.4f, condensed, ink, center)
                line(caption, middle, 539, 406 / columns - 9, 11.2f, bold, teal, center)
            }
        }
        val notes = car.notes.trim().lines()
        when {
            notes.size >= 2 -> {
                line(notes.first(), 210, 563, 376, 12.1f, regular, ink, center)
                line(notes.drop(1).joinToString(" "), 210, 581, 376, 11.2f, regular, soft, center)
            }
            car.notes.isNotBlank() -> paragraph(car.notes, 553, 590, 12.2f, centered = true)
            else -> {
                val caption = when (car.drive.uppercase()) {
                    "FR" -> "Мотор спереди, ведущие колеса сзади."
                    "FF" -> "И мотор, и ведущие колеса спереди."
                    "MR" -> "Мотор между осями, ведущие колеса сзади."
                    "RR" -> "Мотор сзади, ведущие колеса тоже сзади."
                    "AWD", "4WD", "4×4", "4X4", "ПОЛНЫЙ" -> "Мотор может вращать колеса на обеих осях."
                    else -> if (car.position.isNotBlank() && car.number.isNotBlank())
                        "${car.number} — номер в году. ${car.position} — место в серии."
                    else "Какая деталь поможет узнать эту машинку среди других?"
                }
                line(caption, 210, 571, 376, 12, regular, soft, center)
            }
        }
    }

    private fun seriesTable(rows: List<CardRow>, note: String, end: Int, offset: Int) {
        val visible = rows.take(14).toMutableList()
        if (rows.size > 14 && visible.none { it.current }) {
            rows.find { it.current }?.let { visible[13] = it }
        }
        val footer = when {
            note.isNotBlank() -> note
            rows.size <= 6 -> "Галочка означает, что машинка есть в гараже."
            else -> ""
        }
        val start = 286 + offset
        val footHeight = when {
            rows.size > 14 || footer.isBlank() -> 0
            footer.length > 65 && rows.size <= 7 -> 39
            else -> 23
        }
        val step = (end - start - footHeight).toFloat() / visible.size
        val font = (step * .69f).coerceIn(9f, 12f)
        val showColors = rows.any { it.color.isNotBlank() }
        box(22, start - 1, 398, start, ink)
        visible.forEachIndexed { index, item ->
            val y = start + (index * step).toInt()
            val bottom = start + ((index + 1) * step).toInt()
            val mid = (y + bottom) / 2
            val base = mid + (font * .4f).toInt()
            if (item.current) box(22, y, 398, bottom, selection)
            if (item.owned) {
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = 1.4f
                brush.color = teal
                canvas.drawPath(Path().apply {
                    moveTo(28f, mid.toFloat()); lineTo(30.5f, mid + 3f); lineTo(35f, mid - 4f)
                }, brush)
            } else {
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = .75f
                brush.color = teal
                canvas.drawRect(27f, mid - 4f, 36f, mid + 4f, brush)
            }
            brush.style = Paint.Style.FILL
            if (item.driver.isNotEmpty()) {
                line(item.driver, 44, base, 129, font, bold)
                line(item.name, 180, base, 125, font, regular)
                line(item.speed, 394, base, 85, font, bold, ink, right)
            } else {
                val room = when {
                    showColors -> 125
                    item.number.isNotBlank() -> 240
                    item.position.isNotBlank() -> 293
                    else -> 347
                }
                line(item.name, 44, base, room, font)
                if (showColors) line(item.color, 175, base, 107, font * .9f, regular, teal)
                line(item.number, 343, base, 55, font, bold, ink, right)
                line(item.position, 395, base, 46, font, bold, ink, right)
            }
            box(22, bottom - 1, 398, bottom, rule)
        }
        if (footHeight > 0) paragraph(footer, end - footHeight + 4, end, 11.2f, soft)
    }

    private fun progress(count: Int): String {
        if (count == 0) return "Все собраны!"
        val noun = when {
            count % 100 in 11..14 -> "машин"
            count % 10 == 1 -> "машину"
            count % 10 in 2..4 -> "машины"
            else -> "машин"
        }
        return "Осталось найти $count $noun"
    }

    fun reverse(car: Car, rows: List<CardRow>, release: Release?) {
        banner(car)
        val total = rows.size
        val owned = rows.count { it.owned }
        val race = rows.any { it.driver.isNotBlank() }
        val title = car.series.ifBlank { car.kind.ifBlank { "Наш гараж" } }
        line(title.uppercase(), 19, 83, 242, 37, display)
        val count = if (total > 0) "$owned ИЗ $total" else car.position.ifBlank { car.serial().takeIf { car.no > 0 }.orEmpty() }
        line(count, 399, 71, 122, 26.6f, condensed, flame, right)
        line(when {
            race -> "в наборе"
            total > 0 -> "в нашем списке"
            car.position.isNotBlank() -> "в серии"
            car.no > 0 -> "номер в гараже"
            else -> "новая находка"
        }, 399, 91, 135, 11, bold, soft, right)
        val info = when {
            race -> "Ливреи команд сезона ${car.year} года"
            total > 0 -> "Собрано в серии — $owned из $total"
            else -> car.name
        }
        line("Hot Wheels ${car.release}   /   $info", 22, 110, 377, 12)
        box(21, 120, 399, 121, ink)

        val copy = cardStory(car, rows, release)
        line(copy.title.uppercase(), 22, 140, 376, 14, condensed, flame)
        paragraph(copy.fact, 145, 206, 12.4f)
        val offset = if (copy.task.length > 58) 19 else 0
        box(7, 209, 413, 254 + offset, ink)
        line(copy.taskTitle.uppercase(), 22, 227, 376, 13, condensed, lime)
        paragraph(copy.task, 230, 253 + offset, 12f, paper)
        val tableTitle = when {
            total == 0 -> "ПРИМЕТЫ МАШИНКИ"
            race -> "ПИЛОТЫ И СКОРОСТИ"
            else -> "НАША СЕРИЯ"
        }
        line(tableTitle, 22, 276 + offset, 195, 14, condensed, flame)
        val answerTop = when {
            total >= 12 -> 472
            total >= 9 && copy.answer.length < 82 -> 469
            total >= 8 -> 455
            else -> 432 + offset / 2
        }
        if (total == 0) {
            box(22, 285 + offset, 398, 286 + offset, ink)
            val fields = listOf("Модель" to car.name, "Цвет" to car.color, "Серия" to car.series,
                "Год выпуска" to car.release, "Номер" to car.number, "Артикул" to car.sku,
                "Кузов" to car.body, "Двигатель" to car.engine).filter { it.second.isNotBlank() }.take(5)
            fields.forEachIndexed { i, (name, value) ->
                val y = 286 + offset + i * 24
                line(name, 22, y + 17, 100, 12, regular, teal)
                line(value, 398, y + 17, 260, 12, bold, ink, right)
                box(22, y + 23, 398, y + 24, rule)
            }
            if (fields.size < 4) {
                line("Нарисуй свой знак на капоте", 22, 391, 375, 12, bold, teal)
                box(22, 418, 398, 419, rule)
            }
        } else {
            val status = if (total > 14) "Показано 14 из $total" else progress(total - owned)
            line(status, 399, 276 + offset, 178, 11.9f, bold, teal, right)
            seriesTable(rows, car.seriesNote, answerTop - 6, offset)
        }

        box(7, answerTop, 413, 519, ink)
        line(copy.answerTitle, 22, answerTop + 17, 376, 12.25f, bold, lime)
        paragraph(copy.answer, answerTop + 22, 516, 11.7f, paper)
        line(copy.extraTitle.uppercase(), 22, 539, 376, 13, condensed)
        paragraph(copy.extra, 545, 598, 11.8f)
        box(22, 601, 398, 602, ink)
        sources(car)
    }

    private fun sources(car: Car) {
        val refs = car.sources.sortedByDescending { car.hasEvidence && it.url == car.evidence }
            .filter { it.url.webAddress() }.distinctBy { it.url }.take(8)
        if (refs.isEmpty()) {
            line("ГАРАЖ МАШИ И ПАПЫ", 210, 616, 378, 10, smallCaps, teal, center, .1f)
        }
        refs.forEachIndexed { i, source ->
            val width = 380f / refs.size
            val start = 20 + i * width
            val caption = when {
                source.title.startsWith("Mattel • Mainline") -> "Mattel"
                source.title == "Производитель автомобиля" -> car.make.ifBlank { "Прототип" }
                else -> source.title.ifBlank { "Ссылка ${i + 1}" }
            }
            line(caption, (start + width / 2).toInt(), 615, width.toInt() - 3, 10, bold, teal, center, underline = true)
            links.add(Target(RectF(start, 602f, start + width, 622f), URI(source.url.trim()).toASCIIString()))
        }
    }
}
