package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PrintTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val car = Car(
        no = 1, make = "Test", model = "City Runner", year = "2001", release = "2024",
        kind = "Mainline", series = "Race", members = listOf("City Runner", "B"),
        fact = "Очень длинная строка. ".repeat(120), task = "Выбери цвет", answer = "Синий",
        rarity = 3, interest = 4,
        sources = listOf(Source("Тест", "https://example.org/1"), Source("Игнорировать", "file:///data"))
    )

    @Test fun printableCardHasTwoSidesSafeLinksAndReimportableMetadata() {
        val image = File.createTempFile("photo", ".jpg", context.cacheDir)
        val file = File.createTempFile("card", ".pdf", context.cacheDir)
        val photo = Bitmap.createBitmap(320, 220, Bitmap.Config.ARGB_8888)
        try {
            photo.eraseColor(Color.BLUE)
            image.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            val bytes = GaragePrint.card(context, car.copy(front = image.absolutePath), listOf(car))
            file.writeBytes(bytes)
            PDDocument.load(bytes).use { doc ->
                assertEquals(2, doc.numberOfPages)
                doc.pages.forEach {
                    assertEquals(100f, it.mediaBox.width * 25.4f / 72f, .01f)
                    assertEquals(150f, it.mediaBox.height * 25.4f / 72f, .01f)
                }
                val data = doc.documentCatalog.names.embeddedFiles.getValue("card.json").embeddedFile.toByteArray()
                val metadata = JSONObject(data.toString(Charsets.UTF_8))
                assertEquals("", metadata.getString("front"))
                assertEquals(car.model, metadata.getString("model"))
                val link = doc.getPage(1).annotations.single() as PDAnnotationLink
                assertEquals(car.sources.first().url, (link.action as PDActionURI).uri)
                assertTrue(link.rectangle.lowerLeftY > 0)
                assertTrue(link.rectangle.upperRightY < 40)
            }
            val imported = Scan.importPdf(context, bytes)
            try {
                assertTrue(imported.id.isNotBlank())
                assertEquals(car.copy(sources = car.sources.take(1)), imported.copy(id = "", front = ""))
                assertTrue(File(imported.front).length() > 0L)
            } finally {
                if (imported.front.isNotBlank()) File(imported.front).delete()
            }
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                repeat(2) { index ->
                    renderer.openPage(index).use { page ->
                        val bitmap = Bitmap.createBitmap(420, 630, Bitmap.Config.ARGB_8888)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        assertTrue(Color.red(bitmap.getPixel(10, 10)) < 60)
                        assertTrue(Color.red(bitmap.getPixel(10, 42)) > 200)
                        if (index == 0) assertTrue(Color.blue(bitmap.getPixel(145, 245)) > 200)
                        bitmap.recycle()
                    }
                }
            }
        } finally {
            photo.recycle()
            image.delete()
            file.delete()
        }
    }

    @Test fun widePhotoFillsTheTopAndMovesTheStatsBelowIt() {
        val image = File.createTempFile("wide", ".jpg", context.cacheDir)
        val original = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888)
        original.eraseColor(Color.BLUE)
        val crop = crop(original, 1f, .5f, .5f, wide = true)
        try {
            assertEquals(WIDE_ASPECT, crop.width.toFloat() / crop.height, .01f)
            image.outputStream().use { crop.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            val pack = car.copy(front = image.absolutePath, series = "Formula 1", kind = "5-Pack")
            val face = GaragePrint.side(context, pack, listOf(pack), emptyList(), false)
            try {
                assertEquals(2 * face.height, 3 * face.width)
                assertTrue(Color.blue(face.getPixel(375 * 3, 150 * 3)) > 225)
                assertTrue(Color.red(face.getPixel(20 * 3, 310 * 3)) < 60)
                assertTrue(Color.red(face.getPixel(20 * 3, 345 * 3)) > 220)
            } finally {
                face.recycle()
            }
        } finally {
            crop.recycle()
            original.recycle()
            image.delete()
        }
    }

    @Test fun catalogIsSortedAndHasWholeRowTargetsOnBothPages() {
        val cars = (19 downTo 1).map { car.copy(no = it, url = "https://drive.google.com/file/d/test$it/view") }
        PDDocument.load(GaragePrint.catalog(context, cars)).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val payload = doc.documentCatalog.names.embeddedFiles.getValue("catalog.json").embeddedFile.toByteArray()
            val records = JSONObject(payload.toString(Charsets.UTF_8)).getJSONArray("records")
            assertEquals(19, records.length())
            val rows = doc.pages.flatMap { it.annotations }.map { it as PDAnnotationLink }
            assertEquals(19, rows.size)
            rows.forEachIndexed { index, row ->
                assertEquals(464f, row.rectangle.width, .01f)
                assertEquals(66f, row.rectangle.height, .01f)
                assertEquals(cars[18 - index].url, (row.action as PDActionURI).uri)
                assertEquals(index + 1, records.getJSONObject(index).getInt("no"))
            }
        }
    }
}
