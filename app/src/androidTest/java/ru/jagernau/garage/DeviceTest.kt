package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DeviceTest {
    @Test fun opensGarageAndEditor() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val garage = androidx.lifecycle.ViewModelProvider(activity)[Garage::class.java]
                if (garage.draft == null) garage.edit()
                assertNotNull(garage.draft)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                val garage = androidx.lifecycle.ViewModelProvider(activity)[Garage::class.java]
                if (garage.draft?.model == "" && garage.draft?.front == "" && garage.draft?.back == "") garage.draft = null
            }
        }
    }

    @Test fun offlineListOnAndroid() {
        val html = """<li data-toy="ABC42"><b>041</b><a href="/model/example">Galaxy</a>
            <p>Moon Team 3/5 · Green · ABC42</p></li>"""
        val releases = parseReleases(2025, html)
        assertEquals("Galaxy", findReleases(Car(number = "41/250"), releases).single().title)
    }

    @Test fun localPhotoAndRecognition() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val img = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(img)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 84f
        }
        canvas.drawText("Ford Mustang", 64f, 130f, paint)
        canvas.drawText("62/250", 64f, 300f, paint)
        canvas.drawText("4/10", 64f, 480f, paint)
        val input = ctx.transfer("device-test.jpg")
        input.outputStream().use { img.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val file = ctx.imageFrom(ctx.externalUri(input))
        try {
            val recognized = runBlocking { Scan.photos(ctx, file) }
            assertTrue("Unexpected OCR result: $recognized",
                recognized.make == "Ford" || recognized.number == "62/250" || recognized.position == "4/10")
            val small = requireNotNull(thumbnail(file, 160))
            assertTrue(small.width in 1..320)
            assertEquals(small.height, crop(small, 1f, 0.5f, 0.5f).width)
        } finally {
            File(file).delete()
            input.delete()
        }
    }
}
