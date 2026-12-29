package ru.jagernau.garage

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import java.net.URL
import javax.net.ssl.HttpsURLConnection

const val MATTEL_HUNTS = "https://creations.mattel.com/blogs/inside-look/how-to-spot-a-treasure-hunt-car"
const val MATTEL_POSTERS = "https://community.creations.mattel.com/files/"
const val HUNT_LIST = "https://www.hwtreasure.com/treasure-hunt-checklist/"
internal val guideYears = listOf(2026, 2025, 2024)
internal fun hotPeg(year: Int) = "https://hotpeg.com/hot-wheels/$year"

// Annual positions, not an assertion about the photographed variant. Source links in README.
private val thSlots = mapOf(
    2026 to setOf(9,29,58,81,122,124,147,162,186,196,217,229,238,244,247),
    2025 to setOf(17,32,57,95,110,141,143,168,180,202,212,229,235,246,249),
    2024 to setOf(8,31,72,100,106,129,141,151,159,183,200,216,230,236,245)
)
private val superSlots = mapOf(
    2026 to setOf(13,43,63,95,116,156,159,160,176,208,222,225,234,245,249),
    2025 to setOf(16,46,61,93,107,130,154,175,182,209,221,231,240,245,247),
    2024 to setOf(23,32,67,82,117,132,144,145,153,169,206,211,231,239,249)
)

internal fun Car.annualNumber(): Int? {
    val digits = number.replace(" ", "")
    if ('/' in digits && !digits.endsWith("/250")) return null
    return digits.substringBefore('/').toIntOrNull()?.takeIf { it in 1..250 }
}

internal fun huntHints(car: Car): Map<Int, String> {
    val n = car.annualNumber() ?: return emptyMap()
    if (car.kind.isNotBlank() && !car.kind.equals("Mainline", true)) return emptyMap()
    return guideYears.filter { car.release.isBlank() || car.release == it.toString() }.mapNotNull { year ->
        when (n) {
            in thSlots.getValue(year) -> year to "Treasure Hunt"
            in superSlots.getValue(year) -> year to "Super Treasure Hunt"
            else -> null
        }
    }.toMap()
}

@Serializable
data class Release(val year: Int, val index: Int, val title: String, val series: String,
                   val slot: String, val versions: List<String>, val slug: String, val hunt: String,
                   val poster: Boolean = false, val printed: String = "",
                   val newModel: Boolean = false, val posterTH: Boolean = false,
                   val superListed: Boolean = false) {
    val label get() = printed.ifBlank { title }
    val source get() = Source("HotPeg $year", "https://hotpeg.com/model/$slug")
    val car get() = Scan.catalogName(label).copy(release = year.toString(), number = "$index/250",
        position = slot, series = series, kind = "Mainline", sources = references())
}

private val slotPattern = Regex("""^(.{1,62}) (\d{1,2})/(\d{1,2})$""")
private val variantCode = Regex("""\b[A-Z]{1,3}\d{2,4}\b""")
private val slugPattern = Regex("""[a-z0-9-]{1,150}""")

/** Read facts from a fixed public list. Never load images, execute scripts or follow HTML links. */
internal fun parseReleases(year: Int, html: String): List<Release> {
    require(year in guideYears)
    return Jsoup.parse(html).select("li[data-toy]").take(500).mapNotNull { row ->
        val n = row.selectFirst("b")?.text()?.toIntOrNull()?.takeIf { it in 1..250 } ?: return@mapNotNull null
        val link = row.selectFirst("a[href^=/model/]") ?: return@mapNotNull null
        val slug = link.attr("href").removePrefix("/model/")
        val title = link.text()
        if (!slugPattern.matches(slug) || title.length !in 2..80) return@mapNotNull null
        val lines = row.select("p").eachText()
        val bits = lines.firstOrNull()?.split('·')?.map { it.trim() } ?: return@mapNotNull null
        val slot = slotPattern.matchEntire(bits.first())?.groupValues ?: return@mapNotNull null
        if (slot[2].toInt() !in 1..slot[3].toInt()) return@mapNotNull null
        val variants = (listOf(bits.drop(1).joinToString(" ")) +
            lines.drop(1).flatMap { it.removePrefix("Also ").split(", ") })
            .map { it.replace(Regex("""\b([A-Z]{3}\d{2}) \1\b"""), "$1").replace("(store exclusive)", "(эксклюзив сети)") }
            .filter { it.length in 3..100 }.take(12)
        val hunt = when {
            row.select("i").any { it.text() == "TH" } -> "Treasure Hunt"
            variants.any { "Super Treasure Hunt" in it } -> "Super Treasure Hunt"
            else -> ""
        }
        Release(year, n, title, slot[1], slot[2] + "/" + slot[3], variants, slug, hunt)
    }.distinctBy { Triple(it.index, it.title, it.slug) }
}

internal fun downloadReleases(year: Int): List<Release> {
    require(year in guideYears)
    val conn = URL(hotPeg(year)).openConnection() as HttpsURLConnection
    return try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 8000
        conn.readTimeout = 10000
        conn.setRequestProperty("User-Agent", "GarageAndroid/1.1 (+https://github.com/Jagernau/hotwheels_skaner)")
        check(conn.responseCode == 200)
        val results = parseReleases(year, String(conn.inputStream.bounded(2 * 1024 * 1024), Charsets.UTF_8))
        check(results.map { it.index }.distinct().size == 250)
        results
    } finally { conn.disconnect() }
}

internal fun String.guideKey() = java.text.Normalizer.normalize(lowercase(), java.text.Normalizer.Form.NFD)
    .filter(Char::isLetterOrDigit)
internal fun String.seriesKey() = guideKey().removePrefix("hw")
private val modelYear = Regex("""^(?:['’]\d{2}|(?:19|20)\d\d)\s+""")

/** Candidates only. A number is reused across years and even within one year. */
internal fun findReleases(car: Car, data: List<Release>): List<Release> {
    if (car.kind.isNotBlank() && !car.kind.equals("Mainline", true)) return emptyList()
    val name = car.name.replace(modelYear, "").guideKey()
    val number = car.annualNumber()
    val series = car.series.seriesKey()
    val sku = car.sku.trim()
    return data.asSequence().filter { car.release.isBlank() || it.year.toString() == car.release }.mapNotNull { row ->
        val sameName = name.length >= 3 && row.matchesName(name)
        val sameNumber = row.index == number
        val sameSeries = series.isNotEmpty() && row.series.seriesKey() == series
        val sameSlot = car.position == row.slot
        val sameSku = sku.isNotEmpty() && row.versions.any { v ->
            variantCode.findAll(v).any { it.value.equals(sku, true) }
        }
        if (!sameSku && !sameNumber && !sameName && !(sameSlot && sameSeries)) return@mapNotNull null
        val rank = (if (sameSku) 32 else 0) + (if (sameName) 16 else 0) + (if (sameNumber) 8 else 0) +
            (if (sameSeries) 4 else 0) + (if (sameSlot) 2 else 0)
        row to rank
    }.sortedByDescending { it.second }.take(8).map { it.first }.toList()
}

internal fun Release.selectFor(scan: Car, data: List<Release>): Car {
    val members = data.filter { it.year == year && it.series == series && (!poster || it.poster) }
        .sortedBy { it.slot.substringBefore('/').toIntOrNull() }.map { it.label }.distinct()
    // Identifying a release does not identify a paint variant.
    return car.copy(front = scan.front, sku = scan.sku, color = scan.color, members = members)
}

// Optional, explicitly chosen by the shopper. A special-edition label isn't a paint colour.
internal fun variantOf(label: String): Pair<String, String>? {
    val code = variantCode.findAll(label).singleOrNull() ?: return null
    if (code.value.length != 5) return null
    val colour = label.substring(0, code.range.first).trim()
    return code.value to colour.takeUnless { it.contains("Treasure Hunt", true) }.orEmpty()
}
