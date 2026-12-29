package ru.jagernau.garage

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class MattelTest {
    private val catalog = codec.decodeFromString<List<Release>>(File("src/main/assets/mainline.json").readText())
    private val specs = codec.decodeFromString<List<Prototype>>(File("src/main/assets/prototypes.json").readText())
        .associateBy { it.title }

    @Test fun bundledSourcesCoverThreeYearsWithNoDuplicateAttribution() {
        assertEquals(753, catalog.size)
        assertEquals(753, catalog.distinctBy { it.slug }.size)
        for (year in guideYears) {
            val rows = catalog.filter { it.year == year }
            assertEquals((1..250).toSet(), rows.map { it.index }.toSet())
            val poster = rows.filter { it.poster }
            assertEquals(if (year == 2025) 245 else 250, poster.size)
            assertEquals(poster.size, poster.distinctBy { it.series to it.slot }.size)
            assertEquals(if (year == 2024) 14 else 15, poster.count { it.posterTH })
            assertEquals(if (year == 2026) 0 else 15, rows.count { it.superListed })
            assertTrue(poster.all { r -> r.references().first().url == posters[year] })
            assertTrue(rows.flatMap { it.references() }.all { it.url.webAddress() })
        }
        assertEquals(15, specs.size)
        assertTrue(specs.values.all { it.url.webAddress() && it.fact.isNotEmpty() && catalog.any { r -> r.title == it.title } })
        assertEquals(25, catalog.count { it.title in specs })
    }

    @Test fun eachPosterEntryCanBeResolvedFromItsProductCodeWithoutGuessingPaint() {
        val codes = mutableSetOf<String>()
        for (row in catalog) for (version in row.versions) {
            val code = requireNotNull(variantOf(version)) { version }.first
            assertTrue(codes.add(code))
            val scan = Car(sku = code)
            val found = autoFill(scan, catalog)
            if (row.poster) {
                assertEquals(row.car.name, found.name)
                assertEquals(row.year.toString(), found.release)
                assertEquals(row.slot, found.position)
                assertEquals(row.series, found.series)
                assertEquals("", found.color)
                assertEquals(0, found.rarity)
                assertFalse(found.hasEvidence)
            } else assertEquals(scan, found)
        }
        assertEquals(1315, codes.size)
    }

    @Test fun readsFrontAndFillsReleaseSeriesAndManufacturerFact() {
        val scan = Scan.parse("HOT WHEELS\n191/250\nFerrari SF90 Stradale").copy(front = "scan.jpg")
        val item = autoFill(scan, catalog, specs)
        assertEquals("2025", item.release)
        assertEquals("Factory Fresh", item.series)
        assertEquals("5/5", item.position)
        assertEquals(5, item.members.size)
        assertEquals("scan.jpg", item.front)
        assertTrue(item.engine.contains("V8"))
        assertEquals("1000", item.power)
        assertEquals("340", item.speed)
        assertEquals("2,5", item.acceleration)
        assertTrue(specs.values.all { it.specUrl.isBlank() || it.specUrl.webAddress() })
        assertTrue(item.fact.isNotEmpty())
        assertTrue(item.sources.any { it.url.startsWith("https://cdn.ferrari.com/") })
        assertEquals("", item.sku)
        assertEquals(0, item.no)
        assertEquals("", item.id)
        assertEquals(item, autoFill(item, catalog, specs))
    }

    @Test fun sameNameAndAnnualNumberAcrossYearsNeedAnExtraClue() {
        val a = Scan.parse("Mazda MX-5 Miata\n001/250")
        assertNull(resolveRelease(a, catalog))
        assertEquals("2025", autoFill(a.copy(position = "2/5"), catalog).release)
        assertEquals("2026", autoFill(a.copy(position = "1/5"), catalog).release)
        assertNull(resolveRelease(Car(number = "59/250", release = "2025"), catalog))
        assertEquals(3, findReleases(Car(number = "59/250", release = "2025"), catalog).size)
    }

    @Test fun disagreementsNeverPickTheNearestModel() {
        val a = Scan.parse("Ferrari SF90 Stradale\n191/250")
        for (ambiguous in listOf(Car(number = "13/250"), Car(model = "Carbonator"), a.copy(kind = "Premium"),
            a.copy(kind = "5-Pack"), a.copy(number = "191/365"), a.copy(sku = "JJJ02"),
            a.copy(position = "1/5"), a.copy(release = "2026"), a.copy(series = "Ferrari"),
            Car(model = "Mazda MX-5 Miata", number = "1/250", position = "2/5", release = "2026"),
            Car(model = "Lamborghini Centenario Roadster", number = "2/250", year = "2017"))) {
            assertEquals(ambiguous, autoFill(ambiguous, catalog, specs))
        }
    }

    @Test fun proofOfExistenceDoesNotCertifyTheToy() {
        val known = autoFill(Car(sku = "JBC35"), catalog)
        assertTrue(known.sources.any { it.url == superSets[2025] })
        assertFalse(known.hasEvidence)
        assertEquals("", known.edition)
        assertEquals(0, known.rarity)
        assertFalse(catalog.single { it.year == 2024 && it.index == 230 }.posterTH)
        assertFalse(catalog.single { it.year == 2026 && it.index == 13 }.superListed)
    }

    @Test fun downloadedRowsCannotForgePosterClaims() {
        val first = catalog.first()
        val fake = first.copy(newModel = !first.newModel, posterTH = true, superListed = true,
            versions = listOf("Yellow XXX12"))
        val merged = mergeVariants(listOf(first), listOf(fake)).single()
        assertEquals(first.copy(versions = fake.versions), merged)
        assertEquals(first, mergeVariants(listOf(first), listOf(fake.copy(index = 2))).single())
        assertEquals(first, mergeVariants(listOf(first), listOf(fake, fake)).single())
    }

    @Test fun servicePageRequiresBothHotWheelsAndExactProductNumber() {
        val html = """<span id="lblName" class="productPagehead">HW TOYOTA TACOMA</span>
            <div id="trProductInfo">Product#:&nbsp;JCL98<br>Released: &nbsp;2025<br>Battery Info: &nbsp;No</div>"""
        val product = requireNotNull(parseProduct("JCL98", html))
        assertEquals("HW TOYOTA TACOMA", product.title)
        assertEquals("2025", product.year)
        assertTrue(product.source.url.contains("prodno=JCL98&"))
        assertNull(parseProduct("JCL99", html))
        assertNull(parseProduct("JCL98", html.replace("HW ", "")))
        assertNull(parseProduct("JCL98", "<html>Mattel</html>"))
        assertNull(parseProduct("JCL98&x", html))
    }

    @Test fun physicalCarCanBeIdentifiedIndependentlyFromItsToyYear() {
        val car = autoFill(Scan.parse("Ferrari SF90 Stradale"), catalog, specs)
        assertTrue(car.fact.isNotEmpty())
        assertEquals("", car.release)
        assertEquals("", car.number)
        assertTrue(car.sources.single().url.startsWith("https://cdn.ferrari.com/"))
        assertTrue(autoFill(Scan.parse("Ford Mustang Shelby GT500"), catalog, specs).fact.isEmpty())
    }

    @Test fun posterVocabularyHandlesNamesMissedByTheBaseRecognizer() {
        val labels = catalog.map { it.series.guideKey() }.toSet()
        val names = catalog.map { it.title.guideKey() }.toSet()
        val raw = Scan.parse("MATTEL\nTRUCKIN’ ALONG 1/5\n013/250\nDRIFT-ENDER",
            seriesKeys = labels, nameKeys = names)
        assertEquals("DRIFT-ENDER", raw.name)
        assertEquals("2026", autoFill(raw, catalog).release)
        assertTrue(Scan.parse("Ferrari SF90 Stradale\nDRIFT-ENDER\n41/250",
            seriesKeys = labels, nameKeys = names).name.isBlank())
    }

    @Test fun conflictingOcrDoesNotCreateAMisleadingPartialKey() {
        for (text in listOf("41/250", "HW Art Cars", "Hot Wheels Premium", "1/5\n2/5", "JBC35\nJBC48")) {
            val scan = Scan.parse("191/250\nFerrari SF90 Stradale\nFactory Fresh\n$text")
            assertNull(text, resolveRelease(scan, catalog))
        }
    }

    @Test fun posterTitlesAndTwoFractionsRoundTrip() {
        val labels = catalog.filter { it.poster }.map { it.series.guideKey() }.toSet()
        val names = catalog.filter { it.poster }.flatMap { listOf(it.label, it.title) }
            .map { it.guideKey() }.filter { it.length >= 4 && it !in labels }.toSet()
        val missed = catalog.filter { it.poster }.mapNotNull { row ->
            val raw = Scan.parse("HOT WHEELS\n${row.index}/250\n${row.slot}\n${row.label.uppercase()}",
                seriesKeys = labels, nameKeys = names)
            val actual = resolveRelease(raw, catalog)
            // The identical 3/250 and 1/10 appeared in consecutive years.
            val repeated = row.index == 3 && row.label == "Monster High Ghoul Mobile"
            if (repeated) {
                assertNull(actual)
                assertEquals(row, resolveRelease(raw.copy(release = row.year.toString()), catalog))
            }
            if ((repeated || actual == row) && raw.model.isNotBlank()) null
            else "${row.index} ${row.label} -> ${raw.name} / ${raw.series} / ${actual?.label}"
        }
        assertTrue(missed.joinToString("\n"), missed.isEmpty())
    }
}
