package ru.jagernau.garage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanTest {
    @Test fun explicitFictionalNameDoesNotNeedAManufacturer() {
        val car = Scan.parse("Model: Treasure Rocket\n3/10")
        assertEquals("Treasure Rocket", car.model)
        assertEquals("", car.make)
        assertEquals("", car.year)
    }

    @Test fun packageFieldsAreIndependent() {
        val car = Scan.parse(
            "HOT WHEELS® 2024\n005 / 250\nHW Race Day™ 3/10\n1990 MAZDA MX-5",
            "© 2022 Mattel\nABX42-521A"
        )
        assertEquals("Mazda", car.make)
        assertEquals("MX-5", car.model)
        assertEquals("1990", car.year)
        assertEquals("2024", car.release)
        assertEquals("5/250", car.number)
        assertEquals("3/10", car.position)
        assertEquals("HW Race Day", car.series)
        assertEquals("ABX42", car.sku)
    }

    @Test fun neverGuessCenturyOrReadCopyrightAsToyRelease() {
        val car = Scan.parse("’68 Ford Mustang\n15/365\n1/5", "©2020 Mattel, Inc.")
        assertEquals("Ford", car.make)
        assertEquals("’68", car.year)
        assertEquals("", car.release)
        assertEquals("15/365", car.number)
        assertEquals("", car.kind)
    }

    @Test fun conflictsRequireReview() {
        val car = Scan.parse("Ferrari F40\nFord GT\n5-Pack\n11/10", "AAZ41\nBBB12")
        assertEquals("", car.make)
        assertEquals("", car.model)
        assertEquals("", car.position)
        assertEquals("", car.sku)
        assertEquals("5-Pack", car.kind)
    }

    @Test fun multiWordBrandsAndModelCodes() {
        val car = Scan.parse("Aston Martin Vantage\nHW\n2026")
        assertEquals("Aston Martin", car.make)
        assertEquals("Vantage", car.model)
        assertEquals("2026", car.release)
        assertEquals("", Scan.parse("BMW M1000").sku)
    }

    @Test fun frontLabelRepairsNumericPairsWithoutDamagingModelOrSku() {
        val car = Scan.parse("Hot Wheels®\n3+ 0O5/25O\nHW EXOTICS I⁄10\n' 68Ford Torino™ 3+\nSKU: OIL42")
        assertEquals("Ford Torino", car.name)
        assertEquals("’68", car.year)
        assertEquals("5/250", car.number)
        assertEquals("HW EXOTICS", car.series)
        assertEquals("1/10", car.position)
        assertEquals("OIL42", car.sku)
    }

    @Test fun literalFantasyNameWithoutMakeOrInternet() {
        val car = Scan.parse("TWIN MILL™\nHW Art Cars\n2/10")
        assertEquals("TWIN MILL", car.name)
        assertEquals("", car.make)
        assertEquals("", Scan.parse("3+\n12/250\nMATTEL").name)
        assertEquals("Duck N’ Roll", Scan.parse("Duck N’ Roll").model)
    }

    @Test fun fallbackNeedsBothOneBottomLabelAndOtherPackagingEvidence() {
        val label = "Moon Jumper"
        val bottom = listOf("Mattel", "3+", label, "HW Art Cars", "0/5")
        val text = bottom.joinToString("\n")
        assertEquals(label, Scan.parse(text, bottom = bottom).model)
        assertEquals("", Scan.parse(text).model)
        assertEquals("", Scan.parse(label, bottom = listOf(label)).model)
        assertEquals("", Scan.parse("$text\nBig City", bottom = bottom + "Big City").model)
        assertEquals("", Scan.parse("$text\n5-Pack", bottom = bottom).model)
        assertEquals("", Scan.parse("12/250\nCOLLECT THEM ALL", bottom = listOf("COLLECT THEM ALL")).model)
    }

    @Test fun twoModelsMustNotInheritAnUnrelatedProductCode() {
        val car = Scan.parse("'70 Ford Mustang\n'71 Ford Mustang\nAAZ41\n21/250",
            bottom = listOf("'71 Ford Mustang"))
        assertEquals("", car.name)
        assertEquals("", car.sku)
        assertEquals("", car.number)
        assertEquals("", Scan.parse("Twin Mill\nBone Shaker\n1/5").model)
    }

    @Test fun splitBrandAndCodeGuards() {
        assertEquals("Nissan SKYLINE GT-R", Scan.parse("NISSAN\nSKYLINE GT-R").name)
        assertEquals("Mercedes-AMG GT", Scan.parse("MERCEDES AMG GT").name)
        assertEquals("BMW 3 SERIES", Scan.parse("BMW 3 SERIES").name)
        assertEquals("", Scan.parse("BMW\nM1000").sku)
        assertEquals("", Scan.parse("Photo JKL20 shelf label").sku)
    }

    @Test fun scaleIsIgnoredAndZeroIsNotAnAutomaticRarityRating() {
        val car = Scan.parse("1/64\n0/5\nFord GT")
        assertEquals("0/5", car.position)
        assertEquals(0, car.rarity)
        assertEquals(0, car.interest)
    }

    @Test fun splitTitlesFromCatalogPreserveUnknownNames() {
        assertEquals("Rimac", Scan.catalogName("Rimac Nevera").make)
        assertEquals("’94", Scan.catalogName("'94 Toyota Supra").year)
        assertEquals("Moon Jumper", Scan.catalogName("Moon Jumper").model)
    }

    // Synthetic cards only. No user photographs, paths or private Drive links.
    private val banner = "ГАРАЖ МАШИ И ПАПЫ № 123"
    private val main = """
        $banner
        FORD GT 2005
        HOT WHEELS
        2024
        В КОЛЛЕКЦИИ
        17/250
        HW TEST
        SERIES
        2/5
        АРТИКУЛ
        XXZ42
        Редкость Интерес коллекционеров
        ★☆☆☆☆ ★★☆☆☆
        КУПЕ V8 5,4 л
        550
        л. с.
        320
        км/ч
        4,1 с
        0–100 км/ч
        MR
        задний привод
        Тест двигателя.
        MAINLINE БЕЛЫЙ
    """.trimIndent()
    private val rear = """
        $banner
        HW TEST SERIES 1 ИЗ 2
        Hot Wheels 2024 / Собрано в серии — 1 из 5
        ЗАГАДКА
        Угадай
        размер колеса.
        МАША, ПРОВЕРЬ
        Положи рядом линейку.
        НАША СЕРИЯ
        ✓ ’05 Ford GT 17/250 2/5
        □ Toyota Supra 13/250 5/5
        Два автомобиля.
        Ответ
        Колеса разного размера.
        АВИТО / В УПАКОВКЕ
        123 ₽
    """.trimIndent()

    @Test fun twoPageMainlineKeepsLabelAndExcludesPrice() {
        val car = Scan.legacy(main, rear)
        assertEquals(123, car.no)
        assertEquals("Ford GT", car.name)
        assertEquals("2005", car.year)
        assertEquals("2024", car.release)
        assertEquals("HW TEST SERIES", car.series)
        assertEquals("2/5", car.position)
        assertEquals("XXZ42", car.sku)
        assertEquals("БЕЛЫЙ", car.color)
        assertEquals("V8 5,4 л", car.engine)
        assertEquals("550", car.power)
        assertEquals("320", car.speed)
        assertEquals("4,1", car.acceleration)
        assertEquals(1, car.rarity)
        assertEquals(2, car.interest)
        assertEquals("Угадай размер колеса.", car.fact)
        assertEquals(listOf("Ford GT", "Toyota Supra"), car.members)
        assertEquals("МАША, ПРОВЕРЬ", car.taskTitle)
        assertEquals("Положи рядом линейку.", car.task)
        assertEquals("Два автомобиля.", car.seriesNote)
        assertEquals("Ответ", car.answerTitle)
        assertEquals("Колеса разного размера.", car.answer)
        assertEquals(MemberDetail("Ford GT", "17/250", "2/5"), car.memberDetails.first())
        assertFalse(car.toString().contains("АВИТО"))
        assertFalse(car.toString().contains("₽"))
    }

    @Test fun doNotConfuseDifferentTimingTests() {
        val car = Scan.legacy(main.replace("0–100", "0–97"), rear)
        assertEquals("", car.acceleration)
        assertEquals("4,1 с", car.metric)
        assertEquals("0–97 км/ч", car.metricLabel)
        assertTrue(car.bonus.contains("0–97 км/ч"))
    }

    @Test fun preserveCustomStatAndSeparatePaintFromNameWhenThereIsNoTableNote() {
        val face = main.replace("4,1 с\n0–100 км/ч", "8\nцилиндров")
            .replace("Тест двигателя.", "Тест двигателя.\nСкорость примерная.")
        val back = rear.replace("Toyota Supra 13/250", "Toyota Supra светло-синяя 13/250")
            .replace("Два автомобиля.\n", "")
        val car = Scan.legacy(face, back)
        assertEquals("8", car.metric)
        assertEquals("цилиндров", car.metricLabel)
        assertEquals("", car.acceleration)
        assertEquals("Тест двигателя.\nСкорость примерная.", car.notes)
        assertEquals("", car.seriesNote)
        assertEquals("Ответ", car.answerTitle)
        assertEquals("Toyota Supra", car.members.last())
        assertEquals(MemberDetail("Toyota Supra", "13/250", "5/5", color = "светло-синяя"), car.memberDetails.last())
    }

    @Test fun missingMetricIsNotCopiedFromSpeed() {
        val car = Scan.legacy(main.replace("4,1 с\n0–100 км/ч\n", ""), rear)
        assertEquals("320", car.speed)
        assertEquals("", car.metric)
        assertEquals("", car.metricLabel)
        assertEquals("", Scan.legacy(main.substringBefore("Редкость"), rear).drive)
    }

    @Test fun fivePackKeepsTheSeasonAndPositionSeparate() {
        val face = """
            $banner
            RED BULL RACING RB19 2023
            HOT WHEELS
            2024
            СЕЗОН F1
            2023
            В ПАЧКЕ
            2/5
            АРТИКУЛ
            XYA22
            TEST RACING Мотор Test
            Гран-при Италии 2023 / Гонщик Второй
            Редкость Интерес коллекционеров
            ★☆☆☆☆ ★★☆☆☆
            БОЛИД RB19 V6 1,6 л
            ≈1 000
            л. с.
            300,1
            км/ч
            2-е
            место в гонке
            MR
            задний привод
            5-PACK СИНИЙ
        """.trimIndent()
        val race = """
            $banner
            FORMULA 1 2023 5 ИЗ 5
            Hot Wheels 2024 / Ливреи команд
            МОНЦА • СКОРОСТЬ Набор собран целиком
            ✓ Гонщик Первый Williams FW45 300,4 км/ч
            ✓ Гонщик Второй Red Bull RB19 300,1 км/ч
        """.trimIndent()
        val car = Scan.legacy(face, race)
        assertEquals("Red Bull Racing RB19", car.name)
        assertEquals("FORMULA 1 2023", car.series)
        assertEquals("2023", car.year)
        assertEquals("2024", car.release)
        assertEquals("5-Pack", car.kind)
        assertEquals("2/5", car.position)
        assertEquals("", car.number)
        assertEquals("XYA22", car.sku)
        assertEquals(listOf("Williams FW45", car.name), car.members)
        assertEquals("TEST RACING", car.team)
        assertEquals("Мотор Test", car.teamMotor)
        assertEquals("Гран-при Италии 2023 / Гонщик Второй", car.race)
        assertEquals("2-е", car.metric)
        assertEquals("место в гонке", car.metricLabel)
        assertEquals("Гонщик Второй", car.memberDetails.last().driver)
        assertEquals("300,1 км/ч", car.memberDetails.last().speed)
        assertEquals("", car.answer)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refuseMixedSides() {
        Scan.legacy(main, rear.replace("№ 123", "№ 124"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refuseUnrelatedPdf() {
        Scan.legacy("OTHER FILE", "text")
    }
}
