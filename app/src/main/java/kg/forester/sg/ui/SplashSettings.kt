package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ImagePlus
import com.composables.icons.lucide.Lucide
import kg.forester.sg.R
import kg.forester.sg.data.BrandLogos
import kg.forester.sg.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** «Экран загрузки»: what each value of Settings.splashMode is called. */
internal val splashModes = listOf(
    "random" to "Случайная", "carpulse" to "Стандартная", "route" to "Неоновый маршрут", "subaru" to "Авто: Subaru или логотип марки",
    "car" to "Логотип машины", "custom" to "Своя картинка", "name" to "Только название",
)

/** Small copies of the start-up pictures for the settings: 240 px wide, read off the main thread two at a time, kept. */
private object SplashThumbs {
    private const val WIDTH_PX = 240
    private val cache = android.util.LruCache<String, ImageBitmap>(8)
    private val gate = Semaphore(2)

    fun cached(key: String): ImageBitmap? = cache.get(key)

    suspend fun load(ctx: Context, id: String, key: String): ImageBitmap? = cache.get(key) ?: gate.withPermit {
        withContext(Dispatchers.IO) { runCatching { read(ctx, id) }.getOrNull()?.asImageBitmap()?.also { cache.put(key, it) } }
    }

    private fun read(ctx: Context, id: String): Bitmap? {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val b = when (id) {
            SplashArt.CARPULSE -> BitmapFactory.decodeResource(ctx.resources, R.drawable.splash_carpulse_land, opts)
            SplashArt.OWN -> BrandLogos.custom(ctx, "splash")?.let { BitmapFactory.decodeFile(it, BitmapFactory.Options().apply { inSampleSize = 4 }) }
            else -> ctx.assets.open(SplashArt.path(id)).use { BitmapFactory.decodeStream(it, null, opts) }
        } ?: return null
        if (b.width <= WIDTH_PX) return b
        return Bitmap.createScaledBitmap(b, WIDTH_PX, (b.height * WIDTH_PX / b.width).coerceAtLeast(1), true).also { if (it !== b) b.recycle() }
    }
}

/**
 * Настройки → «Внешний вид» → «Экран загрузки»: the mode, and under «Случайная» the pictures it picks from, each with a
 * tick (one at least stays on), plus a tile for the driver's own picture.
 */
@Composable
internal fun SplashSettings(splash: String, pickPicture: (String) -> Unit) {
    val ctx = LocalContext.current
    val s = Repo.settings
    ChoiceRow("Экран загрузки", splashModes, splash) { k ->
        if (k == "custom" && BrandLogos.custom(ctx, "splash") == null) pickPicture("brand:splash") else s.splashMode = k
    }
    when (splash) {
        "custom" -> {
            Spacer(Modifier.height(8.dp))
            PicturePreview(BrandLogos.custom(ctx, "splash")) { pickPicture("brand:splash") }
        }
        // "car": its line («Сейчас: …») stays where it was, under this in BrandSettings
        "random" -> {
            Spacer(Modifier.height(8.dp))
            T("Каждый запуск — другая картинка из отмеченных. Снимите галочку, чтобы картинка не показывалась", 12.sp, C.Sub)
            Spacer(Modifier.height(8.dp))
            SplashPool(pickPicture)
        }
    }
}

@Composable
private fun SplashPool(pickPicture: (String) -> Unit) {
    val ctx = LocalContext.current
    val s = Repo.settings
    BrandLogos.version.collectAsState().value
    val own = BrandLogos.custom(ctx, "splash")
    val on = SplashArt.enabled(s.splashPool, own != null)
    val tiles = SplashArt.ids + SplashArt.OWN
    BoxWithConstraints {
        val perRow = (maxWidth / 170.dp).toInt().coerceIn(2, 4)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { id ->
                        val name = if (id == SplashArt.CARPULSE) "CarPulse" else if (id == SplashArt.OWN) "Своя картинка" else SplashArt.pic(id)?.name ?: id
                        Box(Modifier.weight(1f)) {
                            if (id == SplashArt.OWN && own == null) AddOwnTile { pickPicture("brand:splash") }
                            else PoolTile(id, own.orEmpty(), name, id in on) {
                                s.splashPool = SplashArt.toggled(s.splashPool, id, own != null)
                            }
                        }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (own != null) {
        Spacer(Modifier.height(6.dp))
        Chip("Другая своя картинка", false, { pickPicture("brand:splash") })
    }
}

@Composable
private fun PoolTile(id: String, ownPath: String, name: String, on: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    val key = if (id == SplashArt.OWN) "own|$ownPath" else id
    val pic by produceState(SplashThumbs.cached(key), key) { value = SplashThumbs.load(ctx, id, key) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(C.idleFill(C.CardHi))
            .border(if (on) 2.dp else 1.dp, if (on) C.activeEdge(C.Violet) else C.Border, shape)
            .tapClickable(onClick = onToggle).padding(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
            pic?.let { Image(it, null, Modifier.fillMaxSize().alpha(if (on) 1f else 0.45f), contentScale = ContentScale.Crop) }
            // the tick: filled while the picture is in the pool
            Box(
                Modifier.align(Alignment.TopEnd).padding(5.dp).size(26.dp).clip(CircleShape)
                    .background(if (on) C.Violet else Color.Black.copy(alpha = 0.55f)).border(1.5.dp, Color.White.copy(alpha = if (on) 0f else 0.7f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (on) Icon(Lucide.Check, null, tint = C.OnAccent, modifier = Modifier.size(16.dp)) }
        }
        Spacer(Modifier.height(5.dp))
        FitText(name, 13.sp, Modifier.fillMaxWidth(), if (on) C.Text else C.Sub, FontWeight.Medium)
    }
}

@Composable
private fun AddOwnTile(onPick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(C.idleFill(C.CardHi)).border(1.dp, C.Border, shape).tapClickable(onClick = onPick).padding(6.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))
                .background(Brush.verticalGradient(listOf(C.shade(0.25f), C.shade(0.4f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(Lucide.ImagePlus, null, tint = C.Sub, modifier = Modifier.size(30.dp)) }
        Spacer(Modifier.height(5.dp))
        FitText("+ своя", 13.sp, Modifier.fillMaxWidth(), C.Sub, FontWeight.Medium)
    }
}
