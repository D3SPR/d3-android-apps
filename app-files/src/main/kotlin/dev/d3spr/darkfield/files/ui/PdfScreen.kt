package dev.d3spr.darkfield.files.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.d3spr.darkfield.design.Darkfield
import dev.d3spr.darkfield.design.DarkfieldSpace
import dev.d3spr.darkfield.design.components.DarkfieldTopBar
import dev.d3spr.darkfield.design.components.Band
import dev.d3spr.darkfield.design.components.BandText
import dev.d3spr.darkfield.design.components.Tag
import dev.d3spr.darkfield.files.data.Entry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The PDF viewer: pages down a column on Darkfield black, the page number in
 * the band like a cut-out's hero. Rendering is Android's own PdfRenderer
 * (PDFium inside), one page at a time on IO, since PdfRenderer allows only
 * one open page.
 */
@Composable
fun PdfScreen(vm: FilesViewModel, e: Entry) {
    val c = Darkfield.colors
    BackHandler { vm.pdf = null }
    val doc = remember(e.loc) { runCatching { PdfDoc(File(e.loc.path)) } }
    DisposableEffect(doc) { onDispose { doc.getOrNull()?.close() } }
    val list = rememberLazyListState()
    val page by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }

    Column(Modifier.fillMaxSize().background(c.frame).statusBarsPadding().navigationBarsPadding()) {
        DarkfieldTopBar(e.name, strong = "pdf", end = {
            Tag("open with", onClick = { vm.open(e, chooser = true) })
            Tag("close", onClick = { vm.pdf = null })
        })
        val d = doc.getOrNull()
        if (d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BandText(doc.exceptionOrNull()?.message ?: "can't open this pdf", strong = "error")
            }
            return@Column
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val widthPx = with(LocalDensity.current) { (maxWidth - DarkfieldSpace.edge * 2).roundToPx() }
            LazyColumn(
                Modifier.fillMaxSize(), state = list,
                verticalArrangement = Arrangement.spacedBy(DarkfieldSpace.gap),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(DarkfieldSpace.edge),
            ) {
                items(d.count) { i -> PageView(d, i, widthPx) }
            }
        }
        Band(Modifier.padding(vertical = 10.dp), end = { BandText("edit tools need pdfium · coming") }) {
            Text("$page", color = c.accent, style = Darkfield.type.rowNumber)
            BandText(" / ${d.count}")
        }
    }
}

@Composable
private fun PageView(d: PdfDoc, index: Int, widthPx: Int) {
    val ratio = d.ratio(index)
    val bitmap by produceState<ImageBitmap?>(null, index, widthPx) { value = d.render(index, widthPx) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(DarkfieldSpace.radiusTight)).background(Darkfield.colors.zone),
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        if (b != null) Image(b, "page ${index + 1}", Modifier.fillMaxSize())
        else BandText("${index + 1}")
    }
}

private class PdfDoc(file: File) {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val lock = Mutex()
    private val ratios = FloatArray(renderer.pageCount) { 0f }
    val count get() = renderer.pageCount

    fun ratio(i: Int): Float {
        if (ratios[i] == 0f) synchronized(this) {
            renderer.openPage(i).use { ratios[i] = it.width.toFloat() / it.height }
        }
        return ratios[i]
    }

    suspend fun render(i: Int, width: Int): ImageBitmap = withContext(Dispatchers.IO) {
        lock.withLock {
            synchronized(this@PdfDoc) {
                renderer.openPage(i).use { p ->
                    val h = (width.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                    val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b.asImageBitmap()
                }
            }
        }
    }

    fun close() { runCatching { renderer.close() }; runCatching { fd.close() } }
}
