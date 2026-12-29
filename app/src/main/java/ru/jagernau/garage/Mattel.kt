package ru.jagernau.garage

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal val posters = mapOf(
    2024 to "https://community.creations.mattel.com/files/file/2662-2024-hot-wheels-mainline-wave-4-poster/",
    2025 to "https://community.creations.mattel.com/files/file/2675-2025-hot-wheels-wave-1-4-posters/",
    2026 to "https://community.creations.mattel.com/news/hot-wheels/public-news-stories/download-the-2026-hot-wheels-full-year-poster-wave-4-r2280/"
)
internal val superSets = mapOf(
    2024 to "https://creations.mattel.com/products/rlc-exclusive-2024-super-treasure-hunt-set-hwx38",
    2025 to "https://creations.mattel.com/products/red-line-club-exclusive-2025-hot-wheels-super-treasure-hunt-set-jcp51"
)

internal fun Release.references() = buildList {
    if (poster) posters[year]?.let { add(Source("Mattel • Mainline $year", it)) }
    if (superListed) superSets[year]?.let { add(Source("Mattel • Super Treasure Hunt $year", it)) }
    add(source)
}

// Cache entries, including files created by 1.1.5, are never trusted for Mattel flags.
// Only the list of colour variants may change, and only for the same edition.
internal fun mergeVariants(base: List<Release>, extra: List<Release>): List<Release> {
    if (extra.isEmpty()) return base
    val bySlug = extra.groupBy { it.slug }
    return base.map { row ->
        val fresh = bySlug[row.slug]?.singleOrNull()
        if (fresh != null && fresh.year == row.year && fresh.index == row.index &&
            fresh.title == row.title && fresh.series == row.series && fresh.slot == row.slot &&
            fresh.versions.isNotEmpty() && fresh.versions.all { variantOf(it) != null })
            row.copy(versions = fresh.versions)
        else row
    }
}

private val prefixYear = Regex("""^(?:['’](\d\d)|((?:19|20)\d\d))\s+""")
internal fun Release.matchesName(key: String) = title.replace(prefixYear, "").guideKey() == key ||
    (printed.isNotBlank() && printed.replace(prefixYear, "").guideKey() == key)

private fun yearsAgree(a: String, b: String): Boolean {
    val first = a.filter(Char::isDigit)
    val second = b.filter(Char::isDigit)
    return first.isBlank() || second.isBlank() || first == second ||
        (minOf(first.length, second.length) == 2 && first.takeLast(2) == second.takeLast(2))
}

/** All visible fields must agree. Resolve ties over the full data, including non-poster
 * variants with a shared number, before considering the provenance of the winner. */
internal fun resolveRelease(scan: Car, data: List<Release>): Release? {
    if (scan.kind.isNotBlank() && !scan.kind.equals("Mainline", true)) return null
    val number = scan.annualNumber()
    if (scan.number.isNotBlank() && number == null) return null
    val name = scan.name.replace(prefixYear, "").guideKey()
    val series = scan.series.seriesKey()
    val position = scan.position.replace(" ", "")
    val year = scan.year.ifBlank { prefixYear.find(scan.name)?.value.orEmpty() }
    val sku = scan.sku.trim()
    // A name alone is not unique outside these three years. A slot alone repeats too.
    if (sku.isEmpty() && !(name.length >= 3 && (number != null || scan.release.isNotEmpty() ||
                series.isNotEmpty() || position.isNotEmpty())) &&
        !(number != null && (scan.release.isNotEmpty() || series.isNotEmpty() || position.isNotEmpty())) &&
        !(series.isNotEmpty() && position.isNotEmpty() && scan.release.isNotEmpty())) return null
    return data.asSequence().filter { row ->
        (number == null || row.index == number) &&
            (scan.release.isBlank() || row.year.toString() == scan.release) &&
            (position.isBlank() || row.slot == position) &&
            (series.isBlank() || row.series.seriesKey() == series) &&
            (name.isBlank() || row.matchesName(name)) &&
            yearsAgree(year, prefixYear.find(row.title)?.value.orEmpty()) &&
            (sku.isEmpty() || row.versions.any { variantOf(it)?.first.equals(sku, true) })
    }.singleOrNull()?.takeIf { it.poster }
}

@Serializable
internal data class Prototype(val title: String, val url: String, val engine: String = "",
    val body: String = "", val drive: String = "", val fact: String = "",
    val power: String = "", val speed: String = "", val acceleration: String = "", val specUrl: String = "")

internal fun Release.detailsFor(scan: Car, data: List<Release>, specs: Map<String, Prototype>): Car {
    val selected = selectFor(scan, data)
    val prototype = specs[title] ?: return selected
    return selected.fillEmpty(prototype.facts())
}

private fun Prototype.facts() = Car(body = body, engine = engine, drive = drive,
    factTitle = "О настоящем автомобиле", fact = fact,
    power = power, speed = speed, acceleration = acceleration,
    sources = buildList {
        add(Source("Производитель автомобиля", url))
        if (specUrl != url && specUrl.webAddress()) add(Source("Характеристики", specUrl))
    })

internal fun autoFill(scan: Car, data: List<Release>, specs: Map<String, Prototype> = emptyMap()): Car {
    val row = resolveRelease(scan, data)
    if (row == null) {
        // A legible model name can identify the real car even when its toy year is unknown.
        // Do not add a release or a source for the toy in this case.
        if (scan.model.isBlank() || scan.number.isNotBlank() || scan.sku.isNotBlank() ||
            scan.series.isNotBlank() || scan.position.isNotBlank() || scan.release.isNotBlank() ||
            scan.kind.isNotBlank()) return scan
        val name = scan.name.replace(prefixYear, "").guideKey()
        val year = scan.year.ifBlank { prefixYear.find(scan.name)?.value.orEmpty() }
        val prototype = specs.values.singleOrNull { spec ->
            val printedYear = prefixYear.find(spec.title)?.value.orEmpty()
            spec.title.replace(prefixYear, "").guideKey() == name &&
                (printedYear.isEmpty() || year.isNotBlank() && yearsAgree(printedYear, year))
        } ?: return scan
        return scan.fillEmpty(prototype.facts())
    }
    val details = row.detailsFor(scan, data, specs)
    // Keep literal readings and filled-in fields, including physical clues and the photo.
    // Avoid duplicating a make on a label entered entirely in the model field.
    return scan.fillEmpty(if (scan.model.isNotBlank()) details.copy(make = "") else details)
}

internal data class MattelProduct(val title: String, val year: String, val source: Source)
internal val productId = Regex("""(?:[A-Z]{3}\d{2}|[A-Z]{2}\d{3}|[A-Z]\d{4})""")
private fun productUrl(code: String) = "https://service.mattel.com/us/productDetail.aspx?prodno=$code&siteid=27"

internal fun parseProduct(code: String, html: String): MattelProduct? {
    if (!productId.matches(code)) return null
    val doc = Jsoup.parse(html)
    val title = doc.selectFirst("#lblName")?.text()?.takeIf { it.length in 3..120 } ?: return null
    val info = doc.selectFirst("#trProductInfo")?.text() ?: return null
    val id = Regex("""Product#:\s*([A-Z0-9]+)\b""").find(info)?.groupValues?.get(1)
    if (code != id || !Regex("""(?i)\b(HW|HOT WHEELS)\b""").containsMatchIn(title)) return null
    val year = Regex("""Released:\s*((?:19|20)\d{2})\b""").find(info)?.groupValues?.get(1).orEmpty()
    return MattelProduct(title, year, Source("Mattel • $code", productUrl(code)))
}

// Exact product code only. No photo, title, personal notes or garage ids in the request.
// The US support catalogue may describe multipacks or a different scale, so its result
// is shown separately and never used to assign a Mainline year or rarity.
internal fun fetchProduct(code: String): MattelProduct? {
    require(productId.matches(code))
    val conn = URL(productUrl(code)).openConnection() as HttpsURLConnection
    return try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 3500
        conn.readTimeout = 4500
        conn.setRequestProperty("User-Agent", "GarageAndroid/1.1 (+https://github.com/Jagernau/hotwheels_skaner)")
        check(conn.responseCode == 200)
        parseProduct(code, String(conn.inputStream.bounded(512 * 1024), Charsets.UTF_8))
    } finally { conn.disconnect() }
}
