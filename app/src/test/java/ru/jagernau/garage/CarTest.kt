package ru.jagernau.garage

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString

class CarTest {
    private val a = Car("a", 7, "Orange", "One", sku = "ABC12", position = "2/5")
    private val b = a.copy(id = "b", no = 2, model = "Two", position = "1/5")
    @Test fun orderAndGaps() {
        val list = listOf(a).replacing(b)
        assertEquals(listOf(2, 7), list.map { it.no })
        assertEquals(8, list.nextNumber())
        assertEquals(2, list.replacing(a.copy(color = "Sky")).size)
        assertNull(b.problem(listOf(a)))
    }
    @Test fun collisions() {
        assertNotNull(b.copy(no = 7).problem(listOf(a)))
        assertNotNull(a.copy(id = "c", no = 8).problem(listOf(a)))
        assertNull(a.copy(id = "c", no = 8, color = "Red").problem(listOf(a)))
    }
    @Test fun suggestions() {
        val result = a.fillEmpty(b.copy(front = "/no", color = "Blue", sources = listOf(Source("x", "file:///x"))))
        assertEquals(a.copy(color = "Blue"), result)
        assertTrue("https://example.org/a".webAddress())
        assertFalse("https://mail@example.org".webAddress())
    }
    @Test fun roundTrip() {
        val input = listOf(a,b)
        assertEquals(input, codec.decodeFromString<List<Car>>(codec.encodeToString(input)))
    }
}
