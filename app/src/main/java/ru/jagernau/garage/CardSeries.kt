package ru.jagernau.garage

internal data class CardRow(
    val name: String, val number: String, val position: String, val owned: Boolean, val current: Boolean,
    val driver: String = "", val speed: String = "", val color: String = ""
)

private val prefix = Regex("""^(?:[’‘'`´]\s*\d\d|(?:18|19|20)\d\d)\s+""")

private val chevy = Regex("^chevy ")
private val vw = Regex("^vw ")

// The garage can use a separate year field and a longer make than the blister.
private fun String.castingKey() = trim().lowercase().replace('×', 'x')
    .replaceFirst(chevy, "chevrolet ").replaceFirst(vw, "volkswagen ")
    .guideKey().replace("skylinegtrbcnr33", "skylinegtrr33")

private data class Casting(val full: String, val model: String, val year: String) {
    fun matches(other: Casting): Boolean {
        if (full != other.full && model != other.full && full != other.model) return false
        return year.isEmpty() || other.year.isEmpty() || year == other.year ||
            (minOf(year.length, other.year.length) == 2 && year.takeLast(2) == other.year.takeLast(2))
    }
}

private fun Car.casting(): Casting {
    val label = model.trim()
    val date = prefix.find(label)?.value.orEmpty()
    val bare = label.removePrefix(date)
    return Casting("$make $bare".castingKey(), bare.castingKey(), year.ifBlank { date }.filter(Char::isDigit))
}

private fun Release.matches(casting: Casting) =
    casting.matches(Scan.catalogName(label).casting()) ||
        (label != title && casting.matches(Scan.catalogName(title).casting()))

private fun Car.poster(data: List<Release>): Release? {
    resolveRelease(this, data)?.let { return it }
    // Retry a known alias, but still require all the release fields (including SKU) to agree.
    if (series.isBlank() || release.isBlank() || model.isBlank()) return null
    val name = casting()
    val index = annualNumber()
    val key = series.seriesKey()
    val match = data.singleOrNull {
        it.year.toString() == release && (index == null || index == it.index) && position.agrees(it.slot) &&
            it.series.seriesKey() == key && it.matches(name)
    } ?: return null
    return resolveRelease(copy(make = "", model = match.label), data)
}

private fun Car.sameSeries(other: Car): Boolean {
    if (release.trim() != other.release.trim()) return false
    if (kind.isNotBlank() && other.kind.isNotBlank() && kind.guideKey() != other.kind.guideKey()) return false
    if ((kind.contains("pack", true) || kind.contains("набор", true)) && sku.isNotBlank() &&
        other.sku.isNotBlank() && !sku.equals(other.sku, true)) return false
    val seriesKey = series.seriesKey()
    return if (seriesKey.isNotEmpty()) seriesKey == other.series.seriesKey()
    else sku.isNotBlank() && sku.equals(other.sku, true)
}

private fun String.agrees(other: String) = isBlank() || other.isBlank() ||
    replace(" ", "").trimStart('0') == other.replace(" ", "").trimStart('0')

private data class Slot(val entry: MemberDetail, val poster: Release?) {
    val name = Scan.catalogName(entry.name).casting()
    val number = entry.number.ifBlank { poster?.let { "${it.index}/250" }.orEmpty() }
    val position = entry.position.ifBlank { poster?.slot.orEmpty() }

    fun accepts(item: Car, casting: Casting): Boolean {
        if (!position.agrees(item.position)) return false
        if (poster == null) return name.matches(casting) && number.agrees(item.number)
        if (!poster.matches(casting)) return false
        if (item.number.isNotBlank() && item.annualNumber() != poster.index) return false
        return item.sku.isBlank() || poster.versions.any { variantOf(it)?.first.equals(item.sku.trim(), true) }
    }
}

// Earlier imports stored the Russian colour column as part of the model name.
private val oldColourRow = Regex("""(.+) ([а-яё-]+)""")
private fun restoredMember(member: String, series: List<Release>): MemberDetail {
    val (name, colour) = oldColourRow.matchEntire(member)?.destructured ?: return MemberDetail(member)
    return if (series.any { it.label.guideKey() == name.guideKey() })
        MemberDetail(name, color = colour) else MemberDetail(member)
}

/** An explicit checklist may be a curated subset. Never replace it with the full poster. */
internal fun cardRows(
    car: Car, collection: List<Car>, releases: List<Release>, shopping: Boolean = false
): List<CardRow> {
    val reference = car.poster(releases)
    val series = if (reference == null) emptyList() else releases.filter {
        it.poster && it.year == reference.year && it.series == reference.series
    }.sortedBy { it.slot.substringBefore('/').toIntOrNull() }
    val members = car.members.map(String::trim).filter(String::isNotEmpty).distinctBy { it.guideKey() }
        .ifEmpty { series.map { it.label } }
    if (members.isEmpty()) return emptyList()

    val details = car.memberDetails.groupBy { it.name.trim() }
    val slots = members.map { member ->
        val entry = details[member]?.singleOrNull() ?: restoredMember(member, series)
        val name = Scan.catalogName(entry.name).casting()
        val candidates = series.filter {
            it.matches(name) && entry.number.agrees("${it.index}/250") && entry.position.agrees(it.slot)
        }
        // Some series have both a base car and a dated version with the same name.
        val exact = candidates.filter { it.label.guideKey() == entry.name.guideKey() }
        Slot(entry, exact.ifEmpty { candidates }.singleOrNull())
    }
    val scope = if (reference == null) car else car.copy(
        release = reference.year.toString(), series = reference.series, kind = "Mainline"
    )
    fun slotFor(item: Car): Slot? {
        val name = item.casting()
        // A shared pack code or an ambiguous bare model cannot mark several rows.
        return slots.singleOrNull { it.accepts(item, name) }
    }
    val current = slotFor(car)
    val owners = collection.asSequence().filter {
        (shopping || car.id.isBlank() || it.id != car.id) && (it == car || scope.sameSeries(it))
    }.mapNotNull { item -> slotFor(item)?.let { it to item } }.groupBy({ it.first }, { it.second })

    return slots.map { slot ->
        val saved = owners[slot].orEmpty()
        val selected = slot == current
        val owned = saved.isNotEmpty() || (selected && !shopping)
        fun unique(field: (Car) -> String): String {
            if (selected && field(car).isNotBlank()) return field(car)
            return saved.map(field).filter(String::isNotBlank).distinct().singleOrNull().orEmpty()
        }
        val detail = slot.entry
        CardRow(detail.name, slot.number.ifBlank { unique { it.number } }, slot.position.ifBlank { unique { it.position } },
            owned, selected, detail.driver, detail.speed, detail.color)
    }
}
