package ru.jagernau.garage

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Source(val title: String = "", val url: String = "")

@Serializable
data class MemberDetail(
    val name: String, val number: String = "", val position: String = "",
    val driver: String = "", val speed: String = "", val color: String = ""
)

@Serializable
data class Car(
    val id: String = "",
    val no: Int = 0,
    val make: String = "",
    val model: String = "",
    val year: String = "",
    val release: String = "",
    val number: String = "",
    val series: String = "",
    val position: String = "",
    val sku: String = "",
    val color: String = "",
    val kind: String = "",
    val body: String = "",
    val engine: String = "",
    val power: String = "",
    val speed: String = "",
    val acceleration: String = "",
    val drive: String = "",
    val notes: String = "",
    val rarity: Int = 0,
    val interest: Int = 0,
    val factTitle: String = "",
    val fact: String = "",
    val task: String = "",
    val answer: String = "",
    val bonus: String = "",
    val members: List<String> = emptyList(),
    val sources: List<Source> = emptyList(),
    val front: String = "",
    val back: String = "",
    val url: String = "",
    val edition: String = "",
    val collectible: String = "",
    val evidence: String = "",
    val quarterMile: String = "",
    val metric: String = "",
    val metricLabel: String = "",
    val taskTitle: String = "",
    val answerTitle: String = "",
    val team: String = "",
    val teamMotor: String = "",
    val race: String = "",
    val seriesNote: String = "",
    val memberDetails: List<MemberDetail> = emptyList()
) {
    val name: String get() = "$make $model".trim()
}

val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun Car.serial() = no.toString().padStart(3, '0')
fun List<Car>.nextNumber(): Int = (maxOfOrNull { it.no } ?: 0) + 1
fun List<Car>.replacing(car: Car) = (filterNot { it.id == car.id } + car).sortedBy { it.no }
fun String.webAddress(): Boolean = runCatching {
    val uri = java.net.URI(trim())
    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
}.getOrDefault(false)

private fun String.identity() = lowercase().filter(Char::isLetterOrDigit)
fun Car.problem(others: List<Car>): String? {
    if (no !in 1..99999) return "Укажите номер от 1 до 99999"
    if (model.isBlank()) return "Укажите модель машинки"
    if (url.isNotBlank() && !url.webAddress()) return "Нужна полная HTTPS-ссылка на карточку"
    if (sources.any { !it.url.webAddress() }) return "Проверьте HTTPS-ссылки на источники"
    for (old in others) {
        if (old.id == id && id.isNotBlank()) continue
        val reason = when {
            old.no == no -> "Номер занят"
            url.isNotBlank() && old.url.substringBefore('?') == url.substringBefore('?') -> "Ссылка уже есть"
            name.identity() != old.name.identity() -> continue
            sku.isNotBlank() && sku.equals(old.sku, true) && position == old.position &&
                color.trim().equals(old.color.trim(), true) -> "Совпадают модель, артикул, цвет и позиция"
            listOf(year, release, number, series, position, color, sku).map { it.identity() } ==
                listOf(old.year, old.release, old.number, old.series, old.position, old.color, old.sku)
                    .map { it.identity() } -> "Такая модель уже есть"
            else -> continue
        }
        return "$reason • № ${old.serial()} ${old.name}"
    }
    return null
}

/** Recognition never replaces an existing value or a local reference. */
fun Car.fillEmpty(other: Car): Car {
    val refs = (sources + other.sources.filter { it.url.webAddress() }).distinctBy { it.url }.take(12)
    val supported = evidence.isBlank() && other.evidence.webAddress() && refs.any { it.url == other.evidence } &&
        other.edition.isNotBlank() && other.collectible.isNotBlank()
    return copy(
        make = make.ifBlank { other.make }, model = model.ifBlank { other.model },
        year = year.ifBlank { other.year }, release = release.ifBlank { other.release },
        number = number.ifBlank { other.number }, series = series.ifBlank { other.series },
        position = position.ifBlank { other.position }, sku = sku.ifBlank { other.sku },
        color = color.ifBlank { other.color }, kind = kind.ifBlank { other.kind },
        body = body.ifBlank { other.body }, engine = engine.ifBlank { other.engine },
        power = power.ifBlank { other.power }, speed = speed.ifBlank { other.speed },
        acceleration = acceleration.ifBlank { other.acceleration }, drive = drive.ifBlank { other.drive },
        notes = notes.ifBlank { other.notes }, factTitle = factTitle.ifBlank { other.factTitle },
        fact = fact.ifBlank { other.fact }, task = task.ifBlank { other.task },
        answer = answer.ifBlank { other.answer }, bonus = bonus.ifBlank { other.bonus },
        members = members.ifEmpty { other.members.take(60) },
        sources = refs,
        edition = if (supported) other.edition else edition,
        collectible = if (supported) other.collectible else collectible,
        evidence = if (supported) other.evidence else evidence
    )
}

val Car.hasEvidence get() = edition.isNotBlank() && collectible.isNotBlank() &&
    evidence.webAddress() && sources.any { it.url == evidence }

fun Car.withoutEvidence() = copy(edition = "", collectible = "", evidence = "")

fun Car.sameIdentity(other: Car) = listOf(make, model, year, release, number, series, position, sku, color, kind) ==
    listOf(other.make, other.model, other.year, other.release, other.number, other.series, other.position,
        other.sku, other.color, other.kind)

@Serializable
data class CatalogLinks(val records: List<Car>) {
    /** Treat attachments as data only. Require a matching PDF annotation for each Drive ID. */
    fun applyTo(cars: List<Car>, targets: Set<String>): List<Car> {
        val byNumber = records.groupBy { it.no }
        val byId = records.groupBy { it.id }
        return cars.map { car ->
            val record = byNumber[car.no]?.singleOrNull() ?: return@map car
            if (car.url.isNotBlank() || !record.id.matches(Regex("[a-zA-Z0-9_-]{10,120}")) ||
                byId[record.id]?.size != 1 || record.name.identity() != car.name.identity()) return@map car
            val link = "https://drive.google.com/file/d/${record.id}/view"
            if (link !in targets || cars.any { it.url.substringBefore('?') == link }) car
            else car.copy(url = link)
        }
    }
}
