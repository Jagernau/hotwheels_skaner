package ru.jagernau.garage

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CardSeriesTest {
    private val catalog = codec.decodeFromString<List<Release>>(File("src/main/assets/mainline.json").readText())

    @Test fun everyPosterCarHasOneCurrentRowAndTheRightFractions() {
        for (row in catalog.filter { it.poster }) {
            val rows = cardRows(row.car, emptyList(), catalog)
            val own = rows.singleOrNull { it.owned }
            assertEquals(row.slug, row.label, own?.name)
            assertEquals(row.slug, "${row.index}/250", own?.number)
            assertEquals(row.slug, row.slot, own?.position)
            assertEquals(row.slug, own, rows.singleOrNull { it.current })
            assertTrue(row.slug, rows.all { it.number.isNotEmpty() && it.position.isNotEmpty() })
        }
    }

    @Test fun importedChecklistKeepsOrderAndDoesNotGainExcludedCars() {
        val car = Car(make = "Chevrolet", model = "Impala", year = "1959", release = "2026",
            series = "LAYIN’ LOW", number = "044/250", position = "2/5", sku = "JJK81",
            members = listOf("’59 Chevy Impala", "La Troca", "’64 Impala", "’47 Chevy Fleetline"),
            memberDetails = listOf(MemberDetail("La Troca", "137/250", "5/5", color = "зеленая")))
        val other = Car(make = "Chevrolet", model = "Fleetline", year = "1947", series = "Layin' Low",
            release = "2026", sku = "JJM64")
        val rows = cardRows(car, listOf(car, other), catalog)
        assertEquals(car.members, rows.map { it.name })
        assertEquals(listOf("44/250", "137/250", "95/250", "45/250"), rows.map { it.number })
        assertEquals(listOf("2/5", "5/5", "4/5", "3/5"), rows.map { it.position })
        assertEquals("зеленая", rows[1].color)
        assertEquals(listOf(true, false, false, true), rows.map { it.owned })
        assertEquals(rows.first(), rows.single { it.current })
        val older = car.copy(members = listOf("Chevrolet Impala", "’47 Chevy Fleetline светло-зеленая"),
            memberDetails = emptyList())
        val legacy = cardRows(older, listOf(other), catalog)
        assertEquals("светло-зеленая", legacy.last().color)
        assertEquals("3/5", legacy.last().position)
        assertTrue(legacy.all { it.owned })
    }

    @Test fun skylineAliasAndDifferentPaintVersionsUseOneSlot() {
        val car = Car(make = "Nissan", model = "Skyline GT-R R33", year = "1995", release = "2025",
            series = "’70s vs. ’90s", number = "144/250", position = "8/10", sku = "HYY04")
        val audi = autoFill(Car(sku = "HYX60"), catalog)
        val rows = cardRows(car, listOf(audi, car.copy(sku = "HYY80")), catalog)
        assertEquals(10, rows.size)
        assertEquals("Nissan Skyline GT-R (BCNR33)", rows.single { it.current }.name)
        assertEquals(listOf("29/250", "144/250"), rows.filter { it.owned }.map { it.number })
        for (other in listOf(audi.copy(release = "2026"), audi.copy(series = "Art Cars"), audi.copy(sku = "HYY80"),
            audi.copy(position = "1/10"), audi.copy(number = "32/250"), audi.copy(year = "1995"))) {
            assertFalse(cardRows(car, listOf(other), catalog)[1].owned)
        }
    }

    @Test fun manualPackHasNoInferredAnnualNumbersOrOtherSeasons() {
        val car = Car(model = "Comet", series = "Space", release = "2026", kind = "5-Pack", sku = "AAA11",
            position = "2/5", members = listOf("Rocket", "Comet", "Star"),
            memberDetails = listOf(MemberDetail("Comet", driver = "Пилот", speed = "301,2 км/ч")))
        val other = car.copy(model = "Rocket", position = "1/5")
        val rows = cardRows(car, listOf(other, car.copy(model = "Star", release = "2025")), catalog)
        assertEquals(listOf("1/5", "2/5", ""), rows.map { it.position })
        assertEquals(listOf(true, true, false), rows.map { it.owned })
        assertEquals(CardRow("Comet", "", "2/5", true, true, "Пилот", "301,2 км/ч"), rows[1])
    }

    @Test fun importedFractionsWinAndContradictoryOrAmbiguousCarsStayUnchecked() {
        val current = Car(model = "Rocket", series = "Race", position = "4/5", members = listOf(
            "Rocket", "Other", "’87 Ford GT", "2005 Ford GT"
        ), memberDetails = listOf(MemberDetail("Other", "123/250", "1/5")))
        val cars = listOf(current.copy(model = "Other", number = "123/250", position = "3/5"),
            current.copy(model = "Ford GT", position = ""))
        val rows = cardRows(current, cars, emptyList())
        assertEquals(CardRow("Other", "123/250", "1/5", false, false), rows[1])
        assertEquals(listOf(true, false, false, false), rows.map { it.owned })
    }

    @Test fun shopHighlightsTheFindButCountsOnlySavedCars() {
        val find = autoFill(Car(sku = "HYY04"), catalog)
        val saved = autoFill(Car(sku = "HYX60"), catalog).copy(id = "a")
        val rows = cardRows(find, listOf(saved), catalog, shopping = true)
        assertFalse(rows.single { it.current }.owned)
        assertEquals(saved.number, rows.single { it.owned }.number)
        val otherPaint = autoFill(Car(sku = "HYY80"), catalog).copy(id = "b")
        assertTrue(cardRows(find, listOf(otherPaint), catalog, shopping = true).single { it.current }.owned)
        assertTrue(cardRows(find, emptyList(), catalog).single { it.current }.owned)
    }

    @Test fun noInventedSingleItemSeriesOrConflictingPosterMatch() {
        val incomplete = Car(make = "Ferrari", model = "SF90 Stradale")
        val invalid = incomplete.copy(release = "2025", series = "Factory Fresh", number = "41/250")
        assertTrue(cardRows(incomplete, emptyList(), catalog).isEmpty())
        assertTrue(cardRows(invalid, emptyList(), catalog).isEmpty())
    }
}
