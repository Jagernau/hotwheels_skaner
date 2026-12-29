package ru.jagernau.garage

import kotlin.math.abs

enum class MatchLevel { UNKNOWN, NEW, SIMILAR, MODEL, EXACT }

data class StockMatch(
    val level: MatchLevel,
    val cars: List<Car>,
    val reason: String,
    val value: String
)

private val leadingYear = Regex("""^(?:((?:18|19|20)\d\d)|[’‘'`´](\d\d))\s+""")
private val productCode = Regex("""[a-z]{1,3}\d{2,4}""")
private val fraction = Regex("""^0*(\d{1,3})\s*/\s*0*(\d{1,3})$""")
private val aliases = Regex("""^(vw|chevy|mercedes(?:[ -](?:benz|amg))?)\s+""")

private fun String.normal() = lowercase().filter(Char::isLetterOrDigit)
private fun String.slot(): Pair<Int, Int>? {
    val match = fraction.matchEntire(trim()) ?: return null
    val i = match.groupValues[1].toInt()
    val n = match.groupValues[2].toInt()
    return if (i in 1..n) i to n else null
}

private data class Entry(val car: Car) {
    private val date = leadingYear.find(car.name) ?: leadingYear.find(car.model.trim())
    val year = car.year.normal().ifBlank { date?.value.orEmpty().normal() }
    private val label = car.model.trim().replaceFirst(leadingYear, "")
    val model = label.normal()
    val name = aliases.replace("${car.make} $label".trim().lowercase()) {
        when (it.groupValues[1]) {
            "vw" -> "volkswagen "
            "chevy" -> "chevrolet "
            "mercedes amg", "mercedes-amg" -> "mercedesamg "
            else -> "mercedesbenz "
        }
    }.normal()
    val valid = model.isNotEmpty() && name.length >= 3 && name !in setOf("hotwheels", "mattel")
    val sku = car.sku.normal()
    val color = car.color.normal()
    val series = car.series.normal()
    val position = car.position.slot()
    val annual = car.number.slot()
    val release = car.release.trim()
    val kind = car.kind.normal()
    val pack = "pack" in kind || "набор" in kind
}

// One substitution, transposition, lost or extra character can suggest a comparison only.
private fun closeName(a: String, b: String): Boolean {
    val n = minOf(a.length, b.length)
    if (n < 3 || a == b) return false
    if (abs(a.length - b.length) > 1)
        return n >= 5 && (a.startsWith(b) || b.startsWith(a))
    val i = (0 until n).firstOrNull { a[it] != b[it] } ?: return true
    return when {
        a.length > b.length -> a.substring(i + 1) == b.substring(i)
        b.length > a.length -> b.substring(i + 1) == a.substring(i)
        else -> a.substring(i + 1) == b.substring(i + 1) ||
            (i + 1 < n && a[i] == b[i + 1] && a[i + 1] == b[i] &&
                a.substring(i + 2) == b.substring(i + 2))
    }
}

private fun different(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && a != b
private fun differentYear(a: String, b: String): Boolean {
    if (!different(a, b)) return false
    // A printed ’05 can agree with 2005, but 1905 and 2005 still conflict.
    return !(setOf(a.length, b.length) == setOf(2, 4) && a.takeLast(2) == b.takeLast(2))
}

private data class Hit(val car: Car, val level: MatchLevel, val score: Int, val reason: String)

private fun compare(a: Entry, b: Entry): Hit? {
    val sameSku = a.sku.isNotEmpty() && a.sku == b.sku
    val sameColor = a.color.isNotEmpty() && a.color == b.color
    val sameYear = a.release.isNotEmpty() && a.release == b.release
    val sameSlot = sameYear && a.series.isNotEmpty() && a.series == b.series &&
        a.position != null && a.position == b.position
    val sameNumber = sameYear && a.annual != null && a.annual == b.annual
    val names = a.valid && b.valid
    if (!names || a.name != b.name) {
        val hint = when {
            sameSku -> 4 to "Совпадает артикул. В одном наборе он может быть общим."
            sameSlot || sameNumber -> 3 to "Совпадают год выпуска и номер. Сверьте название."
            names && a.model == b.model && (a.car.make.isBlank() || b.car.make.isBlank()) ->
                2 to "Похоже название. Уточните марку."
            names && closeName(a.name, b.name) -> 1 to "Похожие названия. Проверьте буквы и цифры на упаковке."
            else -> return null
        }
        return Hit(b.car, MatchLevel.SIMILAR, hint.first, hint.second)
    }

    val conflict = when {
        differentYear(a.year, b.year) -> "год автомобиля"
        different(a.release, b.release) -> "год выпуска игрушки"
        different(a.sku, b.sku) -> "артикул"
        different(a.color, b.color) -> "цвет или рисунок"
        different(a.kind, b.kind) -> "тип выпуска"
        different(a.series, b.series) -> "серия"
        a.car.position.isNotBlank() && b.car.position.isNotBlank() &&
            (a.position == null || a.position != b.position) -> "позиция в серии"
        a.car.number.isNotBlank() && b.car.number.isNotBlank() &&
            (a.annual == null || a.annual != b.annual) -> "номер в году"
        else -> null
    }
    val pack = a.pack || b.pack
    val specific = sameSku && a.sku.length == 5 && productCode.matches(a.sku) && sameColor
    if (specific && conflict == null && (!pack || (a.kind == b.kind && a.position != null && a.position == b.position))) {
        return Hit(b.car, MatchLevel.EXACT, 10, if (pack)
            "Совпадают название, артикул, цвет и место в наборе."
            else "Совпадают название, артикул и цвет.")
    }
    val reason = when {
        conflict != null -> "Название совпало. Отличается $conflict."
        pack -> "Сверьте место в наборе, артикул и цвет."
        else -> "Название совпало. Сверьте цвет и артикул."
    }
    val score = listOf(sameSku, sameColor, sameYear, sameSlot, sameNumber).count { it }
    return Hit(b.car, MatchLevel.MODEL, if (conflict == null) score + 5 else score, reason)
}

/** Only count known slots from the same edition. Never infer rarity from a local gap. */
private fun seriesNote(scan: Entry, entries: List<Entry>): String? {
    val (i, n) = scan.position ?: return null
    val year = scan.release.toIntOrNull() ?: return null
    if (scan.pack || scan.series.isEmpty() || year !in 1968..2099) return null
    val series = entries.filter { it.series == scan.series && it.release == scan.release }
    if (series.isEmpty() || series.any { it.pack || it.position?.second != n }) return null
    val slots = series.mapNotNull { it.position?.first }.toSet()
    val progress = "В серии за ${scan.release} год отмечено ${slots.size} из $n."
    return when {
        i in slots -> "$progress Позиция $i уже есть."
        entries.any { it.series == scan.series && it.release.isBlank() } -> null
        slots.size == n - 1 -> "$progress Осталась позиция $i."
        else -> "$progress Позиция $i пока свободна."
    }
}

/** Read-only comparison. Local card numbers, IDs and personal ratings are not product identifiers. */
fun matchStock(scan: Car, garage: List<Car>): StockMatch {
    if (garage.isEmpty()) return StockMatch(MatchLevel.UNKNOWN, emptyList(),
        "Гараж пока пуст.", "Импортируйте карточки, чтобы сравнивать находки с коллекцией.")
    val item = Entry(scan)
    val entries = garage.map(::Entry)
    val hits = entries.mapNotNull { compare(item, it) }.sortedWith(
        compareByDescending<Hit> { it.level }.thenByDescending { it.score }.thenBy { it.car.no }
    )
    val first = hits.firstOrNull()
    if (first == null && !item.valid) return StockMatch(MatchLevel.UNKNOWN, emptyList(),
        "Нужно название модели.", "Введите его вручную или снимите надпись крупнее.")
    val level = first?.level ?: MatchLevel.NEW
    val value = seriesNote(item, entries) ?: when (level) {
        MatchLevel.EXACT -> "Ещё одна такая машинка будет повтором по данным гаража."
        MatchLevel.MODEL -> "Другая расцветка или выпуск могут дополнить подборку этой модели."
        MatchLevel.SIMILAR -> "Сравните находку с фото из гаража перед покупкой."
        else -> "Если название прочитано верно, это первая такая модель в гараже."
    }
    return StockMatch(level, hits.map { it.car }, first?.reason ?: "В гараже нет совпадений по названию.", value)
}
