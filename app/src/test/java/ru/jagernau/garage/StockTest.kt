package ru.jagernau.garage

import org.junit.Assert.*
import org.junit.Test

class StockTest {
    private val car = Car(id = "a", no = 3, make = "Volkswagen", model = "Golf GTI",
        year = "1990", release = "2024", number = "62/250", series = "HW Demo",
        position = "2/3", color = "Синий", sku = "ABC12")

    private fun level(scan: Car) = matchStock(scan, listOf(car)).level

    @Test fun noFalseAbsenceOnEmptyGarageOrUnreadableLabel() {
        assertEquals(MatchLevel.UNKNOWN, matchStock(car, emptyList()).level)
        assertEquals(MatchLevel.UNKNOWN, level(Car()))
        assertEquals(MatchLevel.UNKNOWN, level(Car(make = "Volkswagen")))
        assertEquals(MatchLevel.UNKNOWN, level(Car(model = "Hot Wheels")))
        assertEquals(MatchLevel.UNKNOWN, level(Car(number = "62/250", position = "2/3")))
    }

    @Test fun aliasesYearsPunctuationAndLeadingZeros() {
        val scan = car.copy(make = "VW", model = "Golf-GTI®", year = "’90", no = 0, id = "",
            sku = "abc12", color = " синий ", position = "02 / 03", number = "062/250")
        assertEquals(MatchLevel.EXACT, level(scan))
        assertEquals(MatchLevel.EXACT, level(scan.copy(make = "", model = "'90 VW Golf GTI", year = "")))
        val other = car.copy(make = "Chevrolet", model = "Camaro")
        assertEquals(MatchLevel.MODEL, matchStock(Car(make = "Chevy", model = "Camaro"), listOf(other)).level)
    }

    @Test fun similarNamesNeedHumanReview() {
        for (model in listOf("G0LF GTI", "Glof GTI", "Glf GTI", "Golf GTI X", "Golf GTI Special")) {
            assertEquals(model, MatchLevel.SIMILAR, level(Car(make = "VW", model = model)))
        }
        assertEquals(MatchLevel.SIMILAR, level(Car(model = "Golf GTI")))
    }

    @Test fun productOrEditionWithoutNameIsOnlyAHint() {
        assertEquals(MatchLevel.SIMILAR, level(Car(sku = "ABC12")))
        assertEquals(MatchLevel.SIMILAR, level(Car(number = "62/250", release = "2024")))
        assertEquals(MatchLevel.SIMILAR, level(Car(series = "HW DEMO", position = "02/3", release = "2024")))
        assertEquals(MatchLevel.UNKNOWN, level(Car(series = "HW DEMO", position = "2/3", release = "2025")))
    }

    @Test fun noVariantCertaintyForNameOnlyOrPartialData() {
        assertEquals(MatchLevel.MODEL, level(Car(make = "VW", model = "Golf GTI")))
        assertEquals(MatchLevel.MODEL, level(car.copy(color = "")))
        assertEquals(MatchLevel.MODEL, level(car.copy(sku = "")))
        val poor = car.copy(sku = "?")
        assertEquals(MatchLevel.MODEL, matchStock(poor, listOf(poor)).level)
    }

    @Test fun conflictingVariantDetailsPreventExactMatch() {
        for (changed in listOf(car.copy(color = "Красный"), car.copy(sku = "ABC13"),
            car.copy(year = "1890"), car.copy(year = "'91"), car.copy(release = "2023"),
            car.copy(number = "12/250"), car.copy(series = "HW Race"), car.copy(position = "1/3"))) {
            assertEquals(changed.toString(), MatchLevel.MODEL, level(changed))
        }
    }

    @Test fun packProductCodeIsShared() {
        val pack = car.copy(kind = "5-Pack", number = "", position = "3/5")
        fun check(scan: Car) = matchStock(scan, listOf(pack)).level
        assertEquals(MatchLevel.SIMILAR, check(pack.copy(model = "Bora", position = "1/5")))
        assertEquals(MatchLevel.MODEL, check(pack.copy(position = "1/5")))
        assertEquals(MatchLevel.MODEL, check(pack.copy(position = "")))
        assertEquals(MatchLevel.MODEL, check(pack.copy(kind = "")))
        assertEquals(MatchLevel.EXACT, check(pack))
    }

    @Test fun localNumbersIdsAndRatingsDoNotDeterminePresence() {
        val other = Car(id = car.id, no = car.no, make = "Ford", model = "GT", rarity = 5, interest = 4)
        val result = matchStock(other, listOf(car))
        assertEquals(MatchLevel.NEW, result.level)
        assertTrue(result.cars.isEmpty())
    }

    @Test fun strongestCandidateFirstAndOriginalOrderIsUntouched() {
        val garage = listOf(car.copy(no = 1, model = "Other"), car.copy(no = 2, color = "Красный"), car)
        val result = matchStock(car, garage)
        assertEquals(MatchLevel.EXACT, result.level)
        assertEquals(listOf(3, 2, 1), result.cars.map { it.no })
        assertEquals(listOf(1, 2, 3), garage.map { it.no })
    }

    @Test fun lastGapUsesUniquePositionsWithinOneEdition() {
        val garage = listOf(car, car.copy(no = 4, color = "Белый"), car.copy(no = 5, position = "1/3"),
            car.copy(no = 6, release = "2023", position = "3/3"))
        val scan = Car(make = "Mazda", model = "MX-5", release = "2024", series = "HW DEMO", position = "3/3")
        val match = matchStock(scan, garage)
        assertTrue(match.value.contains("2 из 3"))
        assertTrue(match.value.contains("Осталась позиция 3"))
        assertTrue(matchStock(scan.copy(position = "1/3"), garage).value.contains("уже есть"))
        assertFalse(matchStock(scan.copy(release = ""), garage).value.contains("Осталась"))
        assertFalse(matchStock(scan.copy(position = "3/4"), garage).value.contains("свободна"))
        assertFalse(matchStock(scan, garage + car.copy(release = "")).value.contains("Осталась"))
        assertFalse(matchStock(scan.copy(kind = "3-Pack"), garage).value.contains("Осталась"))
    }
}
