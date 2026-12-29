package ru.jagernau.garage

internal data class CardStory(
    val title: String, val fact: String, val taskTitle: String, val task: String,
    val answerTitle: String, val answer: String, val extraTitle: String, val extra: String
)

/** Derive a question only from data visible on this card. Never save a generated
 * exercise as a historic fact or infer a rare variant from its annual number. */
internal fun cardStory(car: Car, rows: List<CardRow>, release: Release?): CardStory {
    val index = rows.indexOfFirst { it.current }
    val neighbor = if (index >= 0 && rows.size <= 14) rows.getOrNull(index + 1) ?: rows.getOrNull(index - 1) else null
    val hasNumbers = car.position.contains('/') && car.number.contains('/')
    val (heading, fact) = when {
        car.fact.isNotBlank() -> "История машины" to car.fact
        hasNumbers -> "Зачем машине два номера?" to
            "Найди на упаковке ${car.number} и ${car.position}. Первый номер ищи в списке за год, а второй показывает место машины в серии ${car.series}."
        car.engine.isNotBlank() -> "Что под капотом?" to
            "У настоящей ${car.name} двигатель ${car.engine}. Посмотри, какие детали мотора удалось разглядеть на миниатюре."
        else -> "Узнаешь по силуэту?" to
            "Посмотри на ${car.name} сбоку. Проведи пальцем от капота до багажника. Где самая высокая точка? Попробуй нарисовать этот контур одной линией."
    }
    val quiz = when {
        neighbor != null -> {
            val side = if (index == rows.lastIndex) "выше" else "ниже"
            listOf("Маша, найди соседку", "Какая машинка стоит на одну строку $side нашей?",
                "Проверь по таблице", listOf(neighbor.name, neighbor.number, neighbor.position)
                    .filter { it.isNotBlank() }.joinToString("   /   "))
        }
        car.sku.isNotBlank() -> listOf("Маша, запомни код", "Закрой артикул ладонью. Какие у него последние два знака?",
            "Сверим с упаковкой", "В конце кода ${car.sku} стоят ${car.sku.takeLast(2)}.")
        else -> listOf("Маша, проверь память", "Закрой фото и назови три приметы машинки.",
            "Проверка", "Открой фото. Сравни форму фар, рисунок на кузове и цвет колес. Что запомнилось точнее всего?")
    }
    val (extraTitle, extra) = when {
        car.bonus.isNotBlank() -> "Еще один факт" to car.bonus
        car.hasEvidence -> "О выпуске • ${car.edition}" to car.collectible
        release?.superListed == true || release?.posterTH == true -> "Как проверить выпуск" to
            "У ${release.label} есть версия ${if (release.superListed) "Super Treasure Hunt" else "Treasure Hunt"}. Сверь метки на самой машинке. У разных вариантов может быть один номер."
        release != null && release.versions.size > 1 -> "Один номер, разные версии" to
            "В справочнике для ${release.label} есть несколько вариантов. Обрати внимание на цвет кузова и дисков. Сверь артикул с упаковкой."
        rows.size > 1 -> "Игра для двоих" to
            "Папа выбирает одну машинку из списка и читает ее название по буквам с конца. Попробуй угадать модель. Теперь поменяйтесь ролями."
        else -> "В мастерской" to
            "Поставь ${car.name} на лист бумаги и обведи машинку. Придумай свой рисунок на крыше и гоночный номер."
    }
    val custom = car.task.isNotBlank()
    return CardStory(car.factTitle.ifBlank { heading }, fact,
        car.taskTitle.ifBlank { if (custom) "Задание для Маши" else quiz[0] },
        car.task.ifBlank { quiz[1] },
        car.answerTitle.ifBlank { if (car.answer.isNotBlank()) "Ответ" else if (custom) "Игра в гараже" else quiz[2] },
        car.answer.ifBlank { if (custom) "Покажи папе, что удалось заметить. А теперь пусть он загадает свою деталь." else quiz[3] },
        extraTitle, extra)
}
