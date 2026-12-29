package ru.jagernau.garage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    // All model names, variant descriptions, codes and HTML here are synthetic.
    private fun row(
        index: String = "046", slug: String = "model-rocket", title: String = "&#x27;87 Ford Rocket",
        series: String = "Moon Team 3/10", badge: String = "", extra: String = ""
    ) = """
        <li data-toy="XYZ91"><b>$index</b><div><a href="/model/$slug">$title</a>$badge
          <p>$series&nbsp;· Pale Green&nbsp;· XYZ91</p>$extra
        </div><button>+</button></li>
    """.trimIndent()

    private val sample get() = parseReleases(2026, row()).single()

    @Test fun htmlKeepsColoursAndRecognisesHuntLabelsAsPossibilities() {
        val html = row(extra = "<p>Also <!-- -->Blue XYZ92 (store exclusive), Super Treasure Hunt XYZ93</p>")
        val comet = row("047", "comet", "Comet", badge = "<i>TH</i>")
        val releases = parseReleases(2026, "<ul>$html$html$comet</ul>")
        assertEquals(2, releases.size)
        val rocket = releases.first()
        assertEquals(46, rocket.index)
        assertEquals("'87 Ford Rocket", rocket.title)
        assertEquals("Moon Team", rocket.series)
        assertEquals("3/10", rocket.slot)
        assertEquals(listOf("Pale Green XYZ91", "Blue XYZ92 (эксклюзив сети)", "Super Treasure Hunt XYZ93"), rocket.versions)
        assertEquals("Super Treasure Hunt", rocket.hunt)
        assertEquals("Treasure Hunt", releases.last().hunt)
        assertEquals("", sample.hunt)
        assertEquals("https://hotpeg.com/model/model-rocket", rocket.source.url)
        assertEquals("", rocket.car.sku)
        assertEquals("", rocket.car.color)
        assertEquals(0, rocket.car.rarity)
    }

    @Test fun invalidRowsAndUntrustedLinksAreSkippedIndividually() {
        val badLinks = listOf("../x", "//evil.test/", "x?redirect=evil", "x#payload", "x%2Fz", "", "a".repeat(151))
        val broken = badLinks.joinToString("") { row(slug = it) } +
            row().replace("/model/", "https://evil.test/model/") +
            row().replace("data-toy", "data-invalid") +
            row("0") + row("251") + row("x") + row(title = " ") +
            row(series = "Test 3/2") + row(series = "Test 0/0") + row(series = "No position")
        assertTrue(parseReleases(2026, broken).isEmpty())
        assertEquals(listOf(sample), parseReleases(2026, broken + row()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refuseUnknownListYear() {
        parseReleases(1970, row())
    }

    @Test fun yearIsAStrictFilterEvenIfTheSkuOrNumberMatches() {
        val older = sample.copy(year = 2025, title = "Moon Rover", slug = "rover")
        val data = listOf(older, sample)
        val scan = Car(number = "046/250", sku = "xyz91")
        assertEquals(2, findReleases(scan, data).size)
        assertEquals(listOf(older), findReleases(scan.copy(release = "2025"), data))
        assertTrue(findReleases(scan.copy(release = "2024"), data).isEmpty())
        assertTrue(findReleases(scan.copy(kind = "5-Pack"), data).isEmpty())
    }

    @Test fun rankSkuBeforeTitleBeforeNumberBeforeSeriesAndPosition() {
        val a = sample.copy(index = 1, title = "Comet", series = "Earth Team", slot = "1/5",
            versions = listOf("Turquoise XXX15", "Mango ABC42"))
        val b = a.copy(index = 2, title = "’87 Ford Rocket", versions = emptyList())
        val c = b.copy(index = 3, title = "Meteor")
        val d = c.copy(index = 4, title = "Star", series = "Moon Team", slot = "3/10")
        val e = d.copy(index = 5, slot = "4/10")
        val data = listOf(e, d, c, b, a)
        val scan = Car(make = "Ford", model = "Rock-et", number = "3 / 250",
            series = "Moon team", position = "3/10", sku = "abc42")
        assertEquals(listOf(a, b, c, d), findReleases(scan, data))
        assertTrue(findReleases(Car(), data).isEmpty())
        assertTrue(findReleases(Car(number = "3/365", sku = "ABC4"), data).isEmpty())
        assertTrue(findReleases(Car(position = "3/10"), data).isEmpty())
    }

    @Test fun hintDependsOnReleaseYearAndMainlineNumberOnly() {
        val scan = Car(number = "009/250", release = "2026", kind = "Mainline")
        assertEquals(mapOf(2026 to "Treasure Hunt"), huntHints(scan))
        assertEquals(mapOf(2026 to "Super Treasure Hunt"), huntHints(scan.copy(number = "13")))
        assertTrue(huntHints(scan.copy(release = "2025")).isEmpty())
        assertTrue(huntHints(scan.copy(kind = "Premium")).isEmpty())
        assertTrue(huntHints(scan.copy(number = "9/10")).isEmpty())
        assertTrue(huntHints(Car(release = "2026", position = "9/10")).isEmpty())
        assertEquals(setOf(2024, 2025), huntHints(Car(number = "32/250")).keys)
    }

    @Test fun choicePreservesPhysicalCluesWithoutAssigningNumberOrGuessingVariant() {
        val selected = sample
        val first = selected.copy(index = 31, title = "Rocket One", slot = "1/10")
        val last = selected.copy(index = 71, title = "Rocket Ten", slot = "10/10")
        val otherSeries = selected.copy(title = "Off Route", series = "Another Team")
        val older = selected.copy(title = "Old Rocket", year = 2025)
        val scan = Car(model = "Misread", front = "photo.jpg", color = "Синий", sku = "AAA23")
        val car = selected.selectFor(scan, listOf(last, otherSeries, selected, older, first, first))
        assertEquals(listOf(first.title, selected.title, last.title), car.members)
        assertEquals("Ford Rocket", car.name)
        assertEquals("’87", car.year)
        assertEquals("2026", car.release)
        assertEquals("46/250", car.number)
        assertEquals("3/10", car.position)
        assertEquals(scan.front, car.front)
        assertEquals(scan.sku, car.sku)
        assertEquals(scan.color, car.color)
        assertEquals(listOf(selected.source), car.sources)
        assertEquals(0, car.no)
        assertEquals("", car.id)
    }
}
