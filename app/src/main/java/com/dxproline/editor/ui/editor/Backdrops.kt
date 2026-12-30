package com.dxproline.editor.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.dxproline.editor.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** The picture of the user behind the text. The app keeps a small copy, so the original may be deleted or moved. */
internal object Backdrops {
    /** Longest side of the copy. It is enough for a phone and takes at most 10 MB of memory. */
    const val SIDE = 1600
    private fun file(context: Context) = File(context.filesDir, "background.jpg")

    suspend fun load(context: Context): ImageBitmap? = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file(context).path)?.asImageBitmap() }

    /** Null when it is no picture or it could not be kept. The app that gives the picture may also answer with any exception. */
    @SuppressLint("ExifInterface") // The one from AndroidX would be another library only for the turn of a photo.
    suspend fun take(context: Context, uri: Uri): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            fun <T> read(use: (java.io.InputStream) -> T): T? = context.contentResolver.openInputStream(uri)?.use(use)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            read { BitmapFactory.decodeStream(it, null, size) }
            if (size.outWidth <= 0 || size.outHeight <= 0) return@withContext null
            val longest = maxOf(size.outWidth, size.outHeight)
            val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(maxOf(1, longest / SIDE)) }
            val raw = read { BitmapFactory.decodeStream(it, null, options) } ?: return@withContext null
            // A camera often saves a picture lying on its side or mirrored and only writes how to turn it.
            val turn = try {
                read { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL) }
            } catch (_: IOException) { null }
            val part = minOf(1f, SIDE.toFloat() / maxOf(raw.width, raw.height))
            val matrix = Matrix().apply {
                postScale(part, part)
                when (turn) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90, android.media.ExifInterface.ORIENTATION_TRANSPOSE -> postRotate(90f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_180, android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> postRotate(180f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_270, android.media.ExifInterface.ORIENTATION_TRANSVERSE -> postRotate(270f)
                }
                if (turn in listOf(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL, android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL, android.media.ExifInterface.ORIENTATION_TRANSPOSE, android.media.ExifInterface.ORIENTATION_TRANSVERSE)) postScale(-1f, 1f)
            }
            val ready = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            val target = file(context)
            val fresh = File(target.path + ".new")
            val kept = fresh.outputStream().use { ready.compress(if (ready.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, it) } && fresh.renameTo(target)
            // Transparent places stay so in a PNG. In a JPEG they would be black.
            if (kept) BitmapFactory.decodeFile(target.path)?.asImageBitmap() else null
        } catch (_: IOException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null } finally { File(file(context).path + ".new").delete() }
    }
}

/** Lies under the text in a layer of its own, so scrolling does not draw it again. */
@Composable
internal fun BackdropLayer(modifier: Modifier) {
    if (appearance.backdrop == Backdrop.PLAIN) return
    val window = LocalWindowInfo.current.containerSize
    Canvas(modifier.graphicsLayer { clip = true }) {
        val strength = appearance.strength / 100f
        val step = 22.dp.toPx()
        val area = size
        when (appearance.backdrop) {
            Backdrop.PLAIN -> {}
            Backdrop.DOTS -> drawPoints(buildList {
                var y = step / 2
                while (y < area.height) { var x = step / 2; while (x < area.width) { add(Offset(x, y)); x += step }; y += step }
            }, PointMode.Points, Accent, 3.dp.toPx(), StrokeCap.Round, alpha = strength)
            Backdrop.GRID -> drawPoints(buildList {
                var y = step; while (y < area.height) { add(Offset(0f, y)); add(Offset(area.width, y)); y += step }
                var x = step; while (x < area.width) { add(Offset(x, 0f)); add(Offset(x, area.height)); x += step }
            }, PointMode.Lines, Accent, 1f, alpha = strength)
            // It fills the whole window, so the keyboard covers a part of it instead of moving it.
            Backdrop.PICTURE -> picture?.let {
                val part = maxOf(maxOf(window.width.toFloat(), size.width) / it.width, maxOf(window.height.toFloat(), size.height) / it.height)
                val shown = IntSize((it.width * part).roundToInt(), (it.height * part).roundToInt())
                drawImage(it, dstOffset = IntOffset(((size.width - shown.width) / 2).roundToInt(), 0), dstSize = shown, alpha = strength)
            }
        }
    }
}
