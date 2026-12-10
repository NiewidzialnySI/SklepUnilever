package shopunilever.dominik.pl.ui.nowosci

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import shopunilever.dominik.pl.firebase.ProduktNowosci
import shopunilever.dominik.pl.firebase.SerwisNowosci
import shopunilever.dominik.pl.firebase.SnapshotNowosci
import shopunilever.dominik.pl.firebase.StanNowosci
import shopunilever.dominik.pl.nowosci.MarkiUnilever
import shopunilever.dominik.pl.nowosci.NowosciHarmonogram
import shopunilever.dominik.pl.nowosci.OfertaSklepu
import shopunilever.dominik.pl.nowosci.RankingCen
import shopunilever.dominik.pl.nowosci.SerwisPorownaniaCen
import shopunilever.dominik.pl.nowosci.SklepSieciowy
import shopunilever.dominik.pl.ui.theme.TloAmoled
import shopunilever.dominik.pl.ui.components.SzkloKarta
import shopunilever.dominik.pl.ui.theme.AkcentMorski
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.Blad
import shopunilever.dominik.pl.ui.theme.Sukces
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TekstNaAkcencie
import shopunilever.dominik.pl.ui.theme.TloWarstwa
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Usuwa białe tło studyjne (v3): FG-protect + Sobel + erozja maski + soft feather.
 * Bez ML (~80MB) — edge-aware flood jak hausdraft/tate, chroni białe opakowania.
 */
private fun usunBialeTlo(zrodlo: Bitmap): Bitmap {
    val w = zrodlo.width
    val h = zrodlo.height
    if (w <= 0 || h <= 0) return zrodlo
    // Zdjęcie już z przezroczystym tłem (cutout PNG/WebP ze sklepu) —
    // ponowne wycinanie tylko pogarsza krawędzie. Zostaw oryginał.
    if (zrodlo.hasAlpha()) {
        val przezroczysteRogi = listOf(
            ((zrodlo.getPixel(0, 0) ushr 24) and 0xFF),
            ((zrodlo.getPixel(w - 1, 0) ushr 24) and 0xFF),
            ((zrodlo.getPixel(0, h - 1) ushr 24) and 0xFF),
            ((zrodlo.getPixel(w - 1, h - 1) ushr 24) and 0xFF)
        ).count { it <= 8 }
        if (przezroczysteRogi >= 2) return zrodlo
    }
    // Erozja/dylatacja maski jest liczona w pikselach: na miniaturce 280px
    // dwa przebiegi zjadają jasne opakowania. Małe zdjęcia: jeden przebieg.
    val krokiMaski = if (minOf(w, h) >= 600) 2 else 1
    val wynik = zrodlo.copy(Bitmap.Config.ARGB_8888, true) ?: return zrodlo
    val px = IntArray(w * h)
    wynik.getPixels(px, 0, w, 0, 0, w, h)
    val n = px.size
    val oryg = px.copyOf()

    fun oddajOryginal(): Bitmap {
        if (wynik !== zrodlo) wynik.recycle()
        return zrodlo
    }

    val luma = FloatArray(n)
    for (i in 0 until n) {
        val c = px[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        luma[i] = r * 0.299f + g * 0.587f + b * 0.114f
    }

    val edge = FloatArray(n)
    val edgeStop = 42f
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            val i = y * w + x
            val gx =
                -luma[i - w - 1] + luma[i - w + 1] +
                    -2f * luma[i - 1] + 2f * luma[i + 1] +
                    -luma[i + w - 1] + luma[i + w + 1]
            val gy =
                -luma[i - w - 1] - 2f * luma[i - w] - luma[i - w + 1] +
                    luma[i + w - 1] + 2f * luma[i + w] + luma[i + w + 1]
            edge[i] = kotlin.math.sqrt(gx * gx + gy * gy)
        }
    }

    var fg = BooleanArray(n)
    for (i in 0 until n) {
        val c = px[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        val chroma = maxOf(r, g, b) - minOf(r, g, b)
        if (luma[i] < 205f || chroma > 38 || (luma[i] < 240f && edge[i] > 55f)) {
            fg[i] = true
        }
    }
    fun dilateFg(src: BooleanArray): BooleanArray {
        val out = BooleanArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = y * w + x
                if (src[p]) {
                    out[p] = true
                    continue
                }
                var hit = false
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        if (src[ny * w + nx]) {
                            hit = true
                            break
                        }
                    }
                    if (hit) break
                }
                out[p] = hit
            }
        }
        return out
    }
    repeat(krokiMaski) { fg = dilateFg(fg) }

    data class Klaster(var sr: Int, var sg: Int, var sb: Int, var n: Int)
    val clusters = ArrayList<Klaster>(8)
    val perimeter = maxOf(1, 2 * (w + h) - 4)
    val step = maxOf(1, perimeter / 512)

    fun dopiszProbe(i: Int) {
        val c = px[i]
        if (((c ushr 24) and 0xFF) < 16) return
        if (luma[i] < 232f) return
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        if (maxOf(r, g, b) - minOf(r, g, b) > 22) return
        var best: Klaster? = null
        var bestD = Int.MAX_VALUE
        for (cl in clusters) {
            val cr = cl.sr / cl.n
            val cg = cl.sg / cl.n
            val cb = cl.sb / cl.n
            val d = (r - cr) * (r - cr) + (g - cg) * (g - cg) + (b - cb) * (b - cb)
            if (d < bestD) {
                bestD = d
                best = cl
            }
        }
        if (best != null && bestD <= 28 * 28 * 3) {
            best.sr += r
            best.sg += g
            best.sb += b
            best.n += 1
        } else if (clusters.size < 6) {
            clusters.add(Klaster(r, g, b, 1))
        }
    }

    var x = 0
    while (x < w) {
        dopiszProbe(x)
        dopiszProbe((h - 1) * w + x)
        x += step
    }
    var y = 0
    while (y < h) {
        dopiszProbe(y * w)
        dopiszProbe(y * w + w - 1)
        y += step
    }
    if (clusters.isEmpty()) return oddajOryginal()
    val reps = clusters.map { intArrayOf(it.sr / it.n, it.sg / it.n, it.sb / it.n) }

    val thrHard2 = 12 * 12 * 3
    val thrSoft2 = 26 * 26 * 3

    fun distBg2(i: Int): Int {
        val c = px[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        var best = Int.MAX_VALUE
        for (rep in reps) {
            val dr = r - rep[0]
            val dg = g - rep[1]
            val db = b - rep[2]
            val d = dr * dr + dg * dg + db * db
            if (d < best) best = d
        }
        return best
    }

    fun moznaFlood(i: Int): Boolean {
        if (fg[i]) return false
        if (((px[i] ushr 24) and 0xFF) < 16) return true
        if (luma[i] < 228f) return false
        if (edge[i] >= edgeStop) return false
        return distBg2(i) <= thrSoft2
    }

    val rogi = intArrayOf(0, w - 1, (h - 1) * w, (h - 1) * w + w - 1)
    if (rogi.count { moznaFlood(it) } < 2) return oddajOryginal()

    var maskaTla = BooleanArray(n)
    val kolejka = ArrayDeque<Int>(n / 4)

    fun sprobuj(i: Int) {
        if (i < 0 || i >= n || maskaTla[i] || !moznaFlood(i)) return
        maskaTla[i] = true
        kolejka.add(i)
    }
    for (xi in 0 until w) {
        sprobuj(xi)
        sprobuj((h - 1) * w + xi)
    }
    for (yi in 0 until h) {
        sprobuj(yi * w)
        sprobuj(yi * w + w - 1)
    }
    while (kolejka.isNotEmpty()) {
        val i = kolejka.removeFirst()
        val xx = i % w
        if (xx > 0) sprobuj(i - 1)
        if (xx + 1 < w) sprobuj(i + 1)
        if (i >= w) sprobuj(i - w)
        if (i + w < n) sprobuj(i + w)
    }

    fun erodeBg(src: BooleanArray): BooleanArray {
        val out = BooleanArray(n)
        for (yy in 0 until h) {
            for (xx in 0 until w) {
                val p = yy * w + xx
                if (!src[p]) continue
                var ok = true
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = xx + dx
                        val ny = yy + dy
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        if (!src[ny * w + nx]) {
                            ok = false
                            break
                        }
                    }
                    if (!ok) break
                }
                out[p] = ok
            }
        }
        return out
    }
    repeat(krokiMaski) { maskaTla = erodeBg(maskaTla) }

    var removed = 0
    for (i in 0 until n) if (maskaTla[i]) removed++
    val ratio = removed.toFloat() / n
    if (ratio < 0.03f || ratio > 0.88f) return oddajOryginal()

    for (i in 0 until n) {
        if (!maskaTla[i] || fg[i]) continue
        val d2 = distBg2(i)
        when {
            d2 <= thrHard2 -> px[i] = 0
            d2 <= thrSoft2 -> {
                val t = ((kotlin.math.sqrt(d2 / 3.0) - 12.0) / (26.0 - 12.0))
                    .coerceIn(0.0, 1.0)
                val a = (255 * t).toInt().coerceIn(0, 255)
                px[i] = (a shl 24) or (px[i] and 0x00FFFFFF)
            }
            else -> maskaTla[i] = false
        }
    }

    val przezrDoRamki = BooleanArray(n)
    val q2 = ArrayDeque<Int>(w + h)
    fun seedPrzez(i: Int) {
        if (i < 0 || i >= n || przezrDoRamki[i]) return
        if ((px[i] ushr 24) > 8) return
        przezrDoRamki[i] = true
        q2.add(i)
    }
    for (xi in 0 until w) {
        seedPrzez(xi)
        seedPrzez((h - 1) * w + xi)
    }
    for (yi in 0 until h) {
        seedPrzez(yi * w)
        seedPrzez(yi * w + w - 1)
    }
    while (q2.isNotEmpty()) {
        val i = q2.removeFirst()
        val xx = i % w
        if (xx > 0) seedPrzez(i - 1)
        if (xx + 1 < w) seedPrzez(i + 1)
        if (i >= w) seedPrzez(i - w)
        if (i + w < n) seedPrzez(i + w)
    }
    for (i in 0 until n) {
        if ((px[i] ushr 24) <= 8 && !przezrDoRamki[i]) {
            px[i] = oryg[i] or (0xFF shl 24)
        }
    }

    wynik.setPixels(px, 0, w, 0, 0, w, h)
    if (wynik !== zrodlo) zrodlo.recycle()
    return przytnijPrzezroczyste(wynik)
}

/** Usuwa puste (przezroczyste) marginesy po flood-fill — mniej dziury nad/pod produktem. */
private fun przytnijPrzezroczyste(zrodlo: Bitmap): Bitmap {
    val w = zrodlo.width
    val h = zrodlo.height
    if (w <= 2 || h <= 2) return zrodlo
    val px = IntArray(w * h)
    zrodlo.getPixels(px, 0, w, 0, 0, w, h)

    var minX = w
    var minY = h
    var maxX = -1
    var maxY = -1
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            if ((px[row + x] ushr 24) > 8) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
    }
    if (maxX < minX || maxY < minY) return zrodlo

    val pad = 4
    minX = (minX - pad).coerceAtLeast(0)
    minY = (minY - pad).coerceAtLeast(0)
    maxX = (maxX + pad).coerceAtMost(w - 1)
    maxY = (maxY + pad).coerceAtMost(h - 1)
    val cw = maxX - minX + 1
    val ch = maxY - minY + 1
    if (cw >= w - 2 && ch >= h - 2) return zrodlo

    val wyciety = Bitmap.createBitmap(zrodlo, minX, minY, cw, ch)
    if (wyciety !== zrodlo) zrodlo.recycle()
    return wyciety
}

/** Cache zdjęć limitowany BAJTAMI (nie liczbą sztuk) — bezpieczny na słabszych urządzeniach (np. Redmi Note 8T). */
private object CacheObrazowNowosci {
    private const val MAX_BAJTOW = 24 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BAJTOW) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    fun pobierz(url: String): Bitmap? = cache.get(url)

    fun zapisz(url: String, bitmap: Bitmap) {
        cache.put(url, bitmap)
    }
}

/** Potęga 2 najbliższa docelowej — zgodnie z zaleceniem Google (Loading bitmaps). */
private fun samplePotega2(outW: Int, outH: Int, reqW: Int, reqH: Int): Int {
    var sample = 1
    var w = outW
    var h = outH
    while (w / 2 >= reqW && h / 2 >= reqH && sample < 32) {
        w /= 2
        h /= 2
        sample *= 2
    }
    return sample
}

private suspend fun pobierzObrazNowosci(
    adres: String,
    docelowaSzerokoscPx: Int = 900,
    docelowaWysokoscPx: Int = 900
): Bitmap? = withContext(Dispatchers.IO) {
    if (!SerwisNowosci.czyPoprawnyUrlObrazu(adres) || adres.isBlank()) return@withContext null
    // Osobny klucz dla miniatury karty i dla powiększenia (lightbox).
    val kluczCache = "edgeCutout4:${docelowaSzerokoscPx}x${docelowaWysokoscPx}:$adres"
    CacheObrazowNowosci.pobierz(kluczCache)?.let { return@withContext it }

    var polaczenie: HttpURLConnection? = null
    try {
        val url = URL(adres)
        if (!url.protocol.equals("https", true)) return@withContext null
        polaczenie = url.openConnection() as HttpURLConnection
        polaczenie.instanceFollowRedirects = true
        polaczenie.connectTimeout = 10_000
        polaczenie.readTimeout = 15_000
        if (polaczenie.responseCode !in 200..299) return@withContext null

        val max = 5L * 1024L * 1024L
        if (polaczenie.contentLengthLong > max) return@withContext null

        val bytes = polaczenie.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var suma = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                suma += n
                if (suma > max) return@withContext null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val granica = if (docelowaSzerokoscPx >= 1600) 2400 else
            maxOf(docelowaSzerokoscPx, docelowaWysokoscPx)
        val sample = samplePotega2(
            bounds.outWidth, bounds.outHeight,
            docelowaSzerokoscPx, docelowaWysokoscPx
        ).coerceAtMost(32)
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                // Bez skalowania do gęstości ekranu — inaczej dekoder
                // dodatkowo rozmywa obraz przed dopasowaniem do widoku.
                inScaled = false
                inDensity = 0
            }
        ) ?: return@withContext null
        // Zabezpieczenie przed bardzo dużym oryginałem (lightbox 2400px).
        val ograniczony = if (maxOf(decoded.width, decoded.height) > granica) {
            val skala = granica.toFloat() / maxOf(decoded.width, decoded.height)
            val nw = (decoded.width * skala).toInt().coerceAtLeast(1)
            val nh = (decoded.height * skala).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val bitmap = usunBialeTlo(ograniczony)
        CacheObrazowNowosci.zapisz(kluczCache, bitmap)
        bitmap
    } catch (_: Exception) {
        null
    } finally {
        polaczenie?.disconnect()
    }
}

@Composable
private fun LightboxNowosciHiRes(
    adres: String,
    opis: String,
    onZamknij: () -> Unit
) {
    var bitmapHi by remember(adres) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(adres) {
        bitmapHi = pobierzObrazNowosci(
            adres,
            docelowaSzerokoscPx = 1800,
            docelowaWysokoscPx = 1800
        )
    }
    val aktualna = bitmapHi
    if (aktualna != null) {
        LightboxNowosci(bitmap = aktualna, opis = opis, onZamknij = onZamknij)
    } else {
        Dialog(
            onDismissRequest = onZamknij,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable { onZamknij() },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = AkcentNeon)
            }
        }
    }
}

@Composable
private fun LightboxNowosci(
    bitmap: Bitmap,
    opis: String,
    onZamknij: () -> Unit
) {
    var skala by remember { mutableFloatStateOf(1f) }
    var przesuniecieX by remember { mutableFloatStateOf(0f) }
    var przesuniecieY by remember { mutableFloatStateOf(0f) }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        skala = (skala * zoomChange).coerceIn(1f, 5f)
        if (skala > 1f) {
            przesuniecieX += panChange.x
            przesuniecieY += panChange.y
        } else {
            przesuniecieX = 0f
            przesuniecieY = 0f
        }
    }

    Dialog(
        onDismissRequest = onZamknij,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable { onZamknij() },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = opis,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .graphicsLayer {
                            scaleX = skala
                            scaleY = skala
                            translationX = przesuniecieX
                            translationY = przesuniecieY
                        }
                        .transformable(state = transformState)
                )
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = opis,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Dotknij, aby zamknąć · uszczypnij, aby powiększyć",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ObrazProduktuNowosci(
    produkt: ProduktNowosci,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(produkt.obrazUrl) { mutableStateOf<Bitmap?>(null) }
    var ladowanie by remember(produkt.obrazUrl) { mutableStateOf(true) }
    var pokazLightbox by remember { mutableStateOf(false) }

    LaunchedEffect(produkt.obrazUrl) {
        bitmap = pobierzObrazNowosci(produkt.obrazUrl)
        ladowanie = false
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(140.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> {
                val bmp = bitmap ?: return@Box
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = produkt.nazwa,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clickable { pokazLightbox = true },
                    contentScale = ContentScale.Fit
                )
            }
            ladowanie -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(26.dp),
                    color = AkcentNeon,
                    strokeWidth = 2.dp
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Inventory2,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = TekstDrugi
                    )
                }
            }
        }
    }

    val adresAktualny = produkt.obrazUrl
    if (pokazLightbox && adresAktualny.isNotBlank()) {
        LightboxNowosciHiRes(
            adres = adresAktualny,
            opis = listOf(produkt.marka, produkt.nazwa)
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            onZamknij = { pokazLightbox = false }
        )
    }
}

@Composable
private fun LogoSklepu(
    sklep: SklepSieciowy,
    modifier: Modifier = Modifier,
    rozmiar: androidx.compose.ui.unit.Dp = 28.dp
) {
    Box(
        modifier = modifier
            .size(rozmiar)
            .clip(CircleShape)
            .background(sklep.kolorCompose()),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = sklep.skrot,
            color = Color.White,
            fontSize = (rozmiar.value * 0.42f).sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PanelRankinguSieci(
    cenaSklepuGrosze: Long?,
    ranking: RankingCen,
    ladowanie: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
            .background(TloWarstwa)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        when {
            ladowanie -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = AkcentNeon,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Szukam…", color = TekstDrugi, fontSize = 12.sp)
                }
            }
            ranking.oferty.isEmpty() -> {
                Text(
                    text = "Brak cen sieci",
                    color = TekstDrugi,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }
            else -> {
                ranking.oferty.forEach { oferta ->
                    // Ile oszczędzasz w firmowym vs ta sieć (gdy firmowy tańszy).
                    val oszczedzasz = if (
                        cenaSklepuGrosze != null &&
                        cenaSklepuGrosze > 0L &&
                        oferta.cenaGrosze > cenaSklepuGrosze
                    ) {
                        oferta.cenaGrosze - cenaSklepuGrosze
                    } else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LogoSklepu(oferta.sklep, rozmiar = 22.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = oferta.cenaTekst,
                            color = TekstGlowny,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (oszczedzasz != null) {
                            Text(
                                text = "−${SerwisPorownaniaCen.formatujGrosze(oszczedzasz)}",
                                color = Sukces,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WierszPorownaniaCeny(
    produkt: ProduktNowosci
) {
    var ranking by remember(produkt.id) { mutableStateOf<RankingCen?>(null) }
    var ladowanie by remember(produkt.id) { mutableStateOf(true) }
    var ladowaniePelne by remember { mutableStateOf(false) }
    var pokazRanking by remember { mutableStateOf(false) }
    var szerokoscKafelkaPx by remember { mutableIntStateOf(0) }
    val gestosc = LocalDensity.current

    LaunchedEffect(produkt.id, produkt.nazwa, produkt.cenaGrosze) {
        ladowanie = true
        pokazRanking = false
        ranking = SerwisPorownaniaCen.szukajSzybko(produkt)
        ladowanie = false
    }

    LaunchedEffect(produkt.id, pokazRanking) {
        if (!pokazRanking) return@LaunchedEffect
        if (ranking == null || (ranking?.oferty?.size ?: 0) < 2) {
            ladowaniePelne = true
            val pelny = SerwisPorownaniaCen.szukajRankingu(produkt, pelny = true)
            if (pelny != null) ranking = pelny
            ladowaniePelne = false
        }
    }

    val najtansza: OfertaSklepu? = ranking?.najtansza
    val cenaSklepu = produkt.cenaTekst.ifBlank { "—" }
    val oszcz = ranking?.oszczednoscFirmowy(produkt.cenaGrosze)
    val rynekTanszy = ranking?.oIleTaniejNaRynku(produkt.cenaGrosze)
    val zaoszczedzone = when {
        ladowanie || najtansza == null -> null
        rynekTanszy != null && rynekTanszy > 0 -> rynekTanszy
        oszcz != null && oszcz > 0 -> oszcz
        else -> null
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(TloWarstwa)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = "Sklep firmowy",
                color = TekstDrugi,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = cenaSklepu,
                color = TekstGlowny,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .onSizeChanged { szerokoscKafelkaPx = it.width }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (pokazRanking) AkcentNeon.copy(alpha = 0.16f) else TloWarstwa
                    )
                    .clickable(enabled = !ladowanie) { pokazRanking = !pokazRanking }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (zaoszczedzone != null) {
                    Text(
                        text = "−${SerwisPorownaniaCen.formatujGrosze(zaoszczedzone)}",
                        color = Sukces,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (najtansza != null) {
                            LogoSklepu(najtansza.sklep, rozmiar = 16.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Storefront,
                                contentDescription = null,
                                tint = TekstDrugi,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = when {
                                ladowanie -> "Szukam…"
                                najtansza != null -> najtansza.sklep.etykieta
                                else -> "Sieci"
                            },
                            color = TekstDrugi,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = if (zaoszczedzone != null) 52.dp else 0.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when {
                            ladowanie -> "…"
                            najtansza != null -> najtansza.cenaTekst
                            else -> "brak danych"
                        },
                        color = if (najtansza != null) TekstGlowny else TekstDrugi,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Popup NAD kafelkiem (TopEnd + ujemny offset) — bez reflow.
            if (pokazRanking) {
                var wysokoscPopupuPx by remember { mutableIntStateOf(160) }
                Popup(
                    alignment = Alignment.TopEnd,
                    offset = IntOffset(0, -wysokoscPopupuPx),
                    onDismissRequest = { pokazRanking = false },
                    properties = PopupProperties(focusable = true)
                ) {
                    Box(
                        modifier = Modifier
                            .width(
                                with(gestosc) { szerokoscKafelkaPx.toDp() }.coerceAtLeast(140.dp)
                            )
                            .onSizeChanged { size ->
                                if (size.height > 0) wysokoscPopupuPx = size.height
                            }
                    ) {
                        PanelRankinguSieci(
                            cenaSklepuGrosze = produkt.cenaGrosze,
                            ranking = ranking ?: RankingCen(oferty = emptyList()),
                            ladowanie = ladowaniePelne &&
                                (ranking?.oferty?.isEmpty() ?: true)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrescProduktuNowosci(produkt: ProduktNowosci) {
    ObrazProduktuNowosci(produkt = produkt)

    Spacer(modifier = Modifier.height(8.dp))

    Text(
        text = produkt.marka.uppercase(Locale.getDefault()).ifBlank { " " },
        color = AkcentNeon,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.height(16.dp)
    )
    Spacer(modifier = Modifier.height(4.dp))

    Text(
        text = produkt.nazwa,
        color = TekstGlowny,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.height(44.dp)
    )

    Spacer(modifier = Modifier.height(8.dp))
    WierszPorownaniaCeny(produkt = produkt)
}

@Composable
private fun FiltryMarekNowosci(
    marki: List<String>,
    wybrana: String,
    onWybrana: (String) -> Unit
) {
    val wszystkie = listOf("Wszystkie") + marki
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(wszystkie, key = { it }) { marka ->
            val aktywna = marka == wybrana
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (aktywna) AkcentNeon else TloWarstwa
                    )
                    .clickable { onWybrana(marka) }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text(
                    text = marka,
                    color = if (aktywna) TekstNaAkcencie else TekstDrugi,
                    fontSize = 12.sp,
                    fontWeight = if (aktywna) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun NaglowekWewnatrzKafelka(
    liczba: Int,
    czyNadajnik: Boolean,
    odswiezanie: Boolean,
    onOdswiez: () -> Unit,
    marki: List<String>,
    wybranaMarka: String,
    onWybranaMarka: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AkcentMorski.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.NewReleases,
                contentDescription = null,
                tint = AkcentMorski,
                modifier = Modifier.size(22.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "NOWOŚCI",
                color = AkcentNeon,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = when {
                    liczba <= 0 -> "Brak produktów"
                    else -> "Nowe produkty w sklepie"
                },
                color = TekstGlowny,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (czyNadajnik) {
            IconButton(
                onClick = onOdswiez,
                modifier = Modifier.size(40.dp)
            ) {
                if (odswiezanie) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = AkcentNeon,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Odśwież nowości",
                        tint = AkcentNeon,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(AkcentNeon)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = liczba.toString(),
                color = TekstNaAkcencie,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (marki.isNotEmpty()) {
        Spacer(modifier = Modifier.height(10.dp))
        FiltryMarekNowosci(
            marki = marki,
            wybrana = wybranaMarka,
            onWybrana = onWybranaMarka
        )
    }
}

@Composable
private fun ZawartoscNowosci(
    snapshot: SnapshotNowosci,
    czyNadajnik: Boolean,
    odswiezanie: Boolean,
    onOdswiez: () -> Unit
) {
    var wybranaMarka by remember { mutableStateOf("Wszystkie") }
    val produktyZMarkami = remember(snapshot) {
        snapshot.produkty.map { p ->
            val marka = MarkiUnilever.rozpoznaj(p.marka, p.nazwa)
            if (marka == p.marka) p else p.copy(marka = marka)
        }
    }

    val marki = remember(produktyZMarkami) {
        MarkiUnilever.filtrujListe(produktyZMarkami.map { it.marka })
    }

    LaunchedEffect(marki) {
        if (wybranaMarka != "Wszystkie" && wybranaMarka !in marki) {
            wybranaMarka = "Wszystkie"
        }
    }

    val produkty = remember(produktyZMarkami, wybranaMarka) {
        produktyZMarkami.filter {
            wybranaMarka == "Wszystkie" || it.marka.equals(wybranaMarka, ignoreCase = true)
        }
    }

    val pagerState = rememberPagerState(pageCount = { produkty.size.coerceAtLeast(1) })
    LaunchedEffect(wybranaMarka) {
        if (produkty.isNotEmpty()) pagerState.scrollToPage(0)
    }

    SzkloKarta(modifier = Modifier.fillMaxWidth(), padding = 12.dp) {
        NaglowekWewnatrzKafelka(
            liczba = produkty.size,
            czyNadajnik = czyNadajnik,
            odswiezanie = odswiezanie,
            onOdswiez = onOdswiez,
            marki = marki,
            wybranaMarka = wybranaMarka,
            onWybranaMarka = { wybranaMarka = it }
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (produkty.isEmpty()) {
            Text(
                text = "Brak produktów tej marki",
                color = TekstDrugi,
                fontSize = 13.sp
            )
        } else {
            // Stała wysokość — bez skoków przy swipe między produktami.
            HorizontalPager(
                state = pagerState,
                pageSpacing = 12.dp,
                beyondViewportPageCount = 0,
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(292.dp)
            ) { index ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    TrescProduktuNowosci(produkt = produkty[index])
                }
            }
        }
    }
}

@Composable
fun SekcjaNowosci(
    modifier: Modifier = Modifier,
    czyNadajnik: Boolean = false
) {
    val kontekst = LocalContext.current
    var stan by remember { mutableStateOf<StanNowosci>(StanNowosci.Ladowanie) }
    var odswiezanie by remember { mutableStateOf(false) }

    // Klucz po UID snapshotu: po sparowaniu rodziny UID pracownika zmienia się
    // z pustego/własnego na właściwy — flow musi wystartować od nowa, inaczej
    // dalej słucha pustego węzła sprzed parowania (poprawka Nowości u rodziny).
    // WAŻNE: bez remember{} — remember(kontekst) trzymał pierwszy UID przez
    // całą sesję kompozycji i restart nigdy nie następował po sparowaniu.
    val kluczUid = SerwisNowosci.uidNadajnika(kontekst)
    LaunchedEffect(kontekst, kluczUid) {
        stan = StanNowosci.Ladowanie
        SerwisNowosci.obserwuj(kontekst).collectLatest { stan = it }
    }

    LaunchedEffect(odswiezanie) {
        if (odswiezanie) {
            delay(4_000)
            odswiezanie = false
        }
    }

    val odswiez = {
        odswiezanie = true
        NowosciHarmonogram.odswiezTeraz(kontekst)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (val aktualny = stan) {
            is StanNowosci.Ladowanie -> {
                SzkloKarta {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = AkcentNeon,
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Ładowanie nowości…",
                            color = TekstDrugi,
                            fontSize = 13.sp
                        )
                    }
                }
            }
            is StanNowosci.Dane -> ZawartoscNowosci(
                snapshot = aktualny.snapshot,
                czyNadajnik = czyNadajnik,
                odswiezanie = odswiezanie,
                onOdswiez = odswiez
            )
            is StanNowosci.BrakDanych -> {
                SzkloKarta {
                    NaglowekWewnatrzKafelka(
                        liczba = 0,
                        czyNadajnik = czyNadajnik,
                        odswiezanie = odswiezanie,
                        onOdswiez = odswiez,
                        marki = emptyList(),
                        wybranaMarka = "Wszystkie",
                        onWybranaMarka = {}
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Nowości pojawią się po pierwszej synchronizacji.",
                        color = TekstDrugi,
                        fontSize = 13.sp
                    )
                }
            }
            is StanNowosci.Blad -> {
                val poprzedni = aktualny.ostatniSnapshot
                if (poprzedni != null) {
                    ZawartoscNowosci(
                        snapshot = poprzedni,
                        czyNadajnik = czyNadajnik,
                        odswiezanie = odswiezanie,
                        onOdswiez = odswiez
                    )
                    Text(
                        text = "Nie udało się pobrać aktualnych danych.",
                        color = Blad,
                        fontSize = 12.sp
                    )
                } else {
                    SzkloKarta {
                        NaglowekWewnatrzKafelka(
                            liczba = 0,
                            czyNadajnik = czyNadajnik,
                            odswiezanie = odswiezanie,
                            onOdswiez = odswiez,
                            marki = emptyList(),
                            wybranaMarka = "Wszystkie",
                            onWybranaMarka = {}
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Nie udało się pobrać nowości.",
                            color = Blad,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}
