package ru.jagernau.garage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CardReader(g: Garage, car: Car) {
    val context = LocalContext.current
    val close = { g.reading = null }
    BackHandler(onBack = close)
    val shopping = car.no == 0
    var back by rememberSaveable { mutableStateOf(false) }
    var large by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Top(if (shopping) "Находка" else "Карточка № ${car.serial()}", close) {
            if (!shopping) {
                TextButton(onClick = { close(); g.edit(car) }) { Text("Изменить", color = Lime) }
                TextButton(onClick = { g.pdf() }) { Text("PDF", color = Cream) }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Ink).padding(8.dp),
            contentAlignment = Alignment.Center) {
            val width = if (large) maxWidth * 1.8f else minOf(maxWidth, maxHeight * (2f / 3f))
            key(back) {
                val cars = g.cars
                val releases = g.releases
                var side by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                LaunchedEffect(car, cars, releases) {
                    side = withContext(Dispatchers.Default) {
                        runCatching {
                            GaragePrint.side(context, g.forDisplay(car), cars, releases, back)
                        }.getOrNull()
                    }
                    if (side == null) {
                        close()
                        g.message = "Не удалось показать карточку."
                    }
                }
                val bitmap = side
                if (bitmap == null) CircularProgressIndicator(color = Lime)
                else Image(bitmap.asImageBitmap(), if (back) "Оборот" else "Лицевая сторона",
                    Modifier.horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())
                        .width(width).aspectRatio(2f / 3f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { large = !large }, modifier = Modifier.weight(1f)) {
                Text(if (large) "Целиком" else "Крупнее")
            }
            MainButton(if (back) "К фото" else "На оборот", Modifier.weight(1.25f)) { back = !back }
        }
    }
}
