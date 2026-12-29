package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.Window
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ShopTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun ActivityScenario<MainActivity>.garage(block: (Garage) -> Unit) {
        onActivity { block(ViewModelProvider(it)[Garage::class.java]) }
    }

    // Compose can be idle while the recognizer or the disk transaction is still running.
    private fun ActivityScenario<MainActivity>.awaitIdle() {
        val deadline = SystemClock.elapsedRealtime() + 45_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            garage {
                assertFalse(it.message, it.failure)
                ready = it.loaded && it.busy.isEmpty()
            }
            if (ready) {
                instrumentation.waitForIdleSync()
                return
            }
            SystemClock.sleep(50)
        }
        fail("Store operation timed out")
    }

    private fun ActivityScenario<MainActivity>.capture(name: String) {
        // The API 35 CI emulator can capture the app window without notifications or other apps.
        if (Build.VERSION.SDK_INT < 35 || InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        lateinit var window: Window
        onActivity { window = it.window }
        val ui = instrumentation.uiAutomation
        ui.waitForIdle(500, 10_000)
        val image = requireNotNull(ui.takeScreenshot(window))
        try {
            File(requireNotNull(app.getExternalFilesDir(null)), name).outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.recycle()
        }
    }

    // A legible, entirely synthetic package. No camera, personal files or online lookup.
    private fun packageImage(file: File) {
        val bitmap = Bitmap.createBitmap(900, 940, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val navy = Color.rgb(8, 47, 49)
        with(Canvas(bitmap)) {
            drawColor(Color.rgb(255, 248, 232))
            paint.color = navy
            paint.textSize = 66f
            drawText("HW DEMO   4/10", 450f, 115f, paint)
            paint.textSize = 72f
            drawText("62/250", 450f, 238f, paint)
            paint.color = Color.rgb(240, 85, 37)
            drawPath(Path().apply {
                moveTo(80f, 580f); lineTo(110f, 451f); lineTo(216f, 445f)
                lineTo(338f, 342f); lineTo(503f, 342f); lineTo(604f, 443f)
                lineTo(795f, 473f); lineTo(824f, 580f); close()
            }, paint)
            paint.color = navy
            drawPath(Path().apply {
                moveTo(275f, 445f); lineTo(350f, 374f); lineTo(490f, 374f)
                lineTo(558f, 445f); close()
            }, paint)
            for (x in listOf(234f, 678f)) {
                paint.color = navy
                drawCircle(x, 567f, 90f, paint)
                paint.color = Color.WHITE
                drawCircle(x, 567f, 39f, paint)
            }
            paint.color = navy
            paint.textSize = 95f
            drawText("Ford Mustang", 450f, 833f, paint)
        }
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
        bitmap.recycle()
    }

    @Test fun onlyExplicitPurchasePersistsTheFrontPhoto() {
        // Never run this write test or capture screenshots over an existing user's collection.
        val database = File(app.filesDir, "cars.json")
        val draft = File(app.filesDir, "draft.json")
        assumeTrue(!draft.exists() && !database.exists() && app.filesDir.listFiles().orEmpty().none {
            it.extension == "jpg" || it.name == "cars.json.bak" || it.name == "draft.json.bak"
        })
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitIdle()
            scenario.garage {
                assertTrue(it.inStore && it.cars.isEmpty())
                assertNull(it.draft)
                assertNull(it.find)
            }
            scenario.capture("shop.png")
            val capture = app.transfer("shop-camera.jpg")
            assumeTrue(!capture.exists())
            val source = File.createTempFile("store-front", ".jpg", capture.parentFile)
            val uri = app.externalUri(source)
            try {
                packageImage(source)
                scenario.garage { it.inspect(uri) }
                scenario.awaitIdle()
                lateinit var temporary: File
                scenario.garage { g ->
                    val found = requireNotNull(g.find)
                    assertTrue(found.make == "Ford" || found.number == "62/250" || found.position == "4/10")
                    assertTrue(found.back.isEmpty())
                    temporary = File(found.front)
                    assertTrue(temporary.length() > 0)
                    assertEquals(app.cacheDir.canonicalFile, temporary.canonicalFile.parentFile)
                    assertNull(g.draft)
                    assertTrue(g.cars.isEmpty())
                    g.rememberDraft()
                    g.forgetFind()
                }
                scenario.awaitIdle()
                scenario.garage { assertNull(it.find) }
                assertFalse(temporary.exists())
                assertTrue(source.exists())
                assertFalse(database.exists())
                assertFalse(draft.exists())
                assertTrue(app.filesDir.listFiles().orEmpty().none { it.extension == "jpg" })

                source.copyTo(capture)
                scenario.garage { it.inspect(app.externalUri(capture)) }
                scenario.awaitIdle()
                assertFalse(capture.exists())
                scenario.garage { g ->
                    assertTrue(g.cars.isEmpty())
                    assertNull(g.draft)
                    // Simulate checking and correcting the recognized fields before purchase.
                    g.find = requireNotNull(g.find).copy(make = "Ford", model = "Mustang",
                        number = "62/250", series = "HW Demo", position = "4/10", color = "Красный")
                    temporary = File(requireNotNull(g.find).front)
                }
                scenario.capture("result.png")
                assertFalse(database.exists())
                scenario.garage { it.buy() }
                scenario.awaitIdle()
                scenario.garage {
                    assertNull(it.find)
                    assertNull(it.draft)
                    val saved = it.cars.single()
                    assertEquals("Ford Mustang", saved.name)
                    assertEquals("Красный", saved.color)
                    assertEquals(1, saved.no)
                    assertTrue(File(saved.front).length() > 0)
                    assertEquals(app.filesDir.canonicalFile, File(saved.front).canonicalFile.parentFile)
                    assertEquals(saved, codec.decodeFromString<List<Car>>(database.readText()).single())
                }
                assertFalse(temporary.exists())
                assertFalse(draft.exists())
                // A second visit must find the existing model without allocating a new number.
                scenario.garage { it.message = ""; it.inspect(uri) }
                scenario.awaitIdle()
                scenario.garage { g ->
                    val newScan = requireNotNull(g.find).copy(make = "Ford", model = "Mustang",
                        number = "62/250", series = "HW Demo", position = "4/10", color = "Красный")
                    g.find = newScan
                    val match = matchStock(newScan, g.cars)
                    assertEquals(MatchLevel.MODEL, match.level)
                    assertEquals(1, match.cars.single().no)
                }
                scenario.capture("compare.png")
                scenario.garage { g ->
                    g.forgetFind()
                    assertEquals(1, g.cars.size)
                    assertNull(g.draft)
                }
            } finally {
                source.delete()
                capture.delete()
                scenario.garage { g ->
                    g.forgetFind()
                    g.cars.singleOrNull { it.name == "Ford Mustang" && it.series == "HW Demo" }?.let {
                        g.edit(it)
                        g.remove()
                    }
                }
                scenario.awaitIdle()
                scenario.garage { assertTrue(it.cars.isEmpty()) }
                assertTrue(app.filesDir.listFiles().orEmpty().none { it.extension == "jpg" })
                if (database.exists() && database.readText() == "[]") database.delete()
            }
        }
    }
}
