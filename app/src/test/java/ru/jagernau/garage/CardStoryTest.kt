package ru.jagernau.garage

import org.junit.Assert.*
import org.junit.Test

class CardStoryTest {
    @Test fun personalizedQuizMatchesTheTable() {
        val car = Car(model = "Comet", members = listOf("Comet", "Rocket"))
        val story = cardStory(car, cardRows(car, emptyList(), emptyList()), null)
        assertTrue(story.task.contains("ниже"))
        assertTrue(story.answer.contains("Rocket"))
        assertTrue(car.task.isBlank() && car.answer.isBlank())
    }

    @Test fun manualTextAlwaysWins() {
        val car = Car(factTitle = "Загадка", fact = "История", taskTitle = "Маша, смотри",
            task = "Покажи", answerTitle = "Подсказка", answer = "Синий", bonus = "Весна")
        val story = cardStory(car, emptyList(), null)
        assertEquals(car.factTitle, story.title)
        assertEquals(car.fact, story.fact)
        assertEquals(car.taskTitle, story.taskTitle)
        assertEquals(car.task, story.task)
        assertEquals(car.answerTitle, story.answerTitle)
        assertEquals(car.answer, story.answer)
        assertEquals(car.bonus, story.extra)
    }

    @Test fun olderRecordsAndNewFieldsRoundTrip() {
        val old = codec.decodeFromString<Car>("""{"model":"Comet","no":1}""")
        assertTrue(old.memberDetails.isEmpty())
        val car = old.copy(metric = "7", metricLabel = "передач", memberDetails = listOf(
            MemberDetail("Comet", driver = "Гонщик", speed = "320 км/ч")))
        assertEquals(car, codec.decodeFromString<Car>(codec.encodeToString(Car.serializer(), car)))
    }
}
