package ru.jagernau.garage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

fun Context.transfer(name: String): File =
    File(File(cacheDir, "transfer").apply { mkdirs() }, name)
fun Context.externalUri(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", file)

fun InputStream.bounded(maxBytes: Int): ByteArray = use {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(result.size() + n <= maxBytes) { "Файл больше ${maxBytes / 1024 / 1024} МБ" }
        result.write(buffer, 0, n)
    }
    result.toByteArray()
}

fun File.writeSafely(bytes: ByteArray) {
    val atomic = AtomicFile(this)
    val out = atomic.startWrite()
    try {
        out.write(bytes)
        atomic.finishWrite(out)
    } catch (e: Exception) {
        atomic.failWrite(out)
        throw e
    }
}

fun Context.persistImage(image: Bitmap, temporary: Boolean = false): String {
    val id = UUID.randomUUID()
    val dest = if (temporary) File(cacheDir, "scan-$id.jpg") else File(filesDir, "$id.jpg")
    try { dest.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 89, it)) } }
    catch (e: Exception) { dest.delete(); throw e }
    return dest.absolutePath
}

fun Context.imageFrom(uri: Uri, temporary: Boolean = false): String {
    val bytes = requireNotNull(contentResolver.openInputStream(uri)).bounded(32 * 1024 * 1024)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val long = max(options.outWidth, options.outHeight)
    require(options.outWidth > 0 && options.outHeight > 0) { "Фотография не читается" }
    options.inJustDecodeBounds = false
    while (long / options.inSampleSize > 3000) options.inSampleSize *= 2
    val source = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "Не удалось открыть фото" }
    val exif = runCatching { ExifInterface(bytes.inputStream()) }.getOrNull()
    val factor = minOf(1f, 1800f / max(source.width, source.height))
    val rotation = Matrix().apply {
        if (exif?.isFlipped == true) postScale(-1f, 1f)
        postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
        postScale(factor, factor)
    }
    val image = Bitmap.createBitmap(source, 0, 0, source.width, source.height, rotation, true)
    return persistImage(image, temporary)
}

fun thumbnail(path: String, edge: Int): Bitmap? {
    if (path.isBlank()) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeFile(path, options)
    while (max(options.outWidth, options.outHeight) / options.inSampleSize > edge * 2)
        options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(path, options)
}

internal const val WIDE_ASPECT = 404f / 167f

fun crop(source: Bitmap, zoom: Float, x: Float, y: Float, wide: Boolean = false): Bitmap {
    val ratio = if (wide) WIDE_ASPECT else 1f
    val height = min(source.width / ratio, source.height.toFloat()) / zoom
    val w = (height * ratio).roundToInt().coerceIn(1, source.width)
    val h = height.roundToInt().coerceIn(1, source.height)
    return Bitmap.createBitmap(source, ((source.width - w) * x).roundToInt(),
        ((source.height - h) * y).roundToInt(), w, h)
}

private const val KEY = "garage-service-token"
private fun key(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(KEY, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        .apply { init(spec) }.generateKey()
}

class Service(private val context: Context) {
    private val prefs = context.getSharedPreferences("service", Context.MODE_PRIVATE)
    val base get() = prefs.getString("base", "").orEmpty()
    fun configure(address: String, token: String) {
        val url = address.trim().trimEnd('/')
        if (url.isEmpty()) { prefs.edit().clear().apply(); return }
        require(url.webAddress() && '?' !in url && '#' !in url) { "Нужен адрес вида https://garage.example.org" }
        require(token.matches(Regex("[a-zA-Z0-9._~-]{32,160}")) && !token.startsWith("sk-")) {
            "Введите токен сервера GARAGE_TOKEN, а не ключ OpenAI"
        }
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = aes.iv + aes.doFinal(token.toByteArray())
        prefs.edit().putString("base", url)
            .putString("token", Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }

    private fun token(): String {
        val data = Base64.decode(prefs.getString("token", ""), Base64.NO_WRAP)
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return String(aes.doFinal(data, 12, data.size - 12))
    }

    @Serializable private data class Query(val car: Car, val images: List<String>)
    @Serializable data class Result(val car: Car, val warnings: List<String> = emptyList())
    fun lookup(c: Car, photos: Boolean): Result {
        require(base.isNotEmpty()) { "Настройте сервер в гараже" }
        val pictures = if (!photos) emptyList() else listOf(c.front).filter { it.isNotBlank() }.map {
            val stream = ByteArrayOutputStream()
            check(requireNotNull(thumbnail(it, 800)).compress(Bitmap.CompressFormat.JPEG, 78, stream))
            Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        }
        val hint = Car(make = c.make, model = c.model, year = c.year, release = c.release,
            number = c.number, series = c.series, position = c.position, sku = c.sku,
            color = c.color, kind = c.kind)
        require(c.model.isNotBlank() || c.sku.isNotBlank() || pictures.isNotEmpty()) {
            "Укажите модель, артикул или разрешите отправку снимка"
        }
        val conn = URL("$base/v1/enrich").openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15000
            conn.readTimeout = 150000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type","application/json")
            conn.setRequestProperty("Authorization","Bearer ${token()}")
            conn.outputStream.use { it.write(codec.encodeToString(Query(hint, pictures)).toByteArray()) }
            when (val code = conn.responseCode) {
                200 -> return codec.decodeFromString(String(conn.inputStream.bounded(1024 * 1024)))
                401 -> error("Проверьте токен сервера")
                429 -> error("Лимит запросов. Повторите позже")
                422 -> error("Проверьте модель, артикул и фото")
                else -> error("Поиск недоступен • HTTP $code")
            }
        } finally { conn.disconnect() }
    }
}
