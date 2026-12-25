package uk.deprec.drsmobile

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.media.FaceDetector
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.util.UnstableApi
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Hands the cover art to Android Auto and the system as square JPEGs: Android Auto squeezes other shapes into a square in its lists.
 * Exported read-only; only pictures the app has looked up itself can be requested (by id, see [Artwork.uri]).
 */
@UnstableApi
class ArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only")
        val id = uri.lastPathSegment ?: throw FileNotFoundException(uri.toString())
        val file = try {
            (context!!.applicationContext as DrsApp).artwork.squareFile(id)
        } catch (e: IOException) {
            null // offline and not cached
        } ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
}

object SquareArt {
    const val SIZE = 512

    /** Start of a [side]-long window within [length] that puts [focus] at [share] of the window, as far as the edges allow. */
    fun window(length: Int, side: Int, focus: Float, share: Float): Int = (focus - side * share).roundToInt().coerceIn(0, length - side)

    fun make(data: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        val small = minOf(opts.outWidth, opts.outHeight)
        if (small <= 0) return null
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (small / (opts.inSampleSize * 2) >= SIZE) opts.inSampleSize *= 2
        val src = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (isLogo(src)) {
            // Logos and drawings with a transparent background: show all of it on white.
            val scale = SIZE * 0.84f / maxOf(src.width, src.height)
            val w = (src.width * scale).toInt()
            val h = (src.height * scale).toInt()
            canvas.drawBitmap(src, null, Rect((SIZE - w) / 2, (SIZE - h) / 2, (SIZE + w) / 2, (SIZE + h) / 2), paint)
        } else {
            val side = minOf(src.width, src.height)
            val face = if (src.width == src.height) null else face(src)
            val x = if (face != null) window(src.width, side, face.x, 0.5f) else (src.width - side) / 2
            // Without a detected face: people's heads are near the top of a portrait photo.
            val y = if (face != null) window(src.height, side, face.y, 0.4f) else ((src.height - side) * 0.15f).toInt()
            canvas.drawBitmap(src, Rect(x, y, x + side, y + side), Rect(0, 0, SIZE, SIZE), paint)
        }
        return out
    }

    private fun isLogo(b: Bitmap) = b.hasAlpha() &&
        listOf(0 to 0, b.width - 1 to 0, 0 to b.height - 1, b.width - 1 to b.height - 1).count { (x, y) -> Color.alpha(b.getPixel(x, y)) < 128 } >= 2

    /** Point between the eyes of the largest face, or null. */
    private fun face(src: Bitmap): PointF? {
        val scale = minOf(1f, 480f / maxOf(src.width, src.height))
        val w = ((src.width * scale).toInt() / 2 * 2).coerceAtLeast(2) // the detector needs an even width and RGB_565
        val h = (src.height * scale).toInt().coerceAtLeast(2)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        Canvas(b).drawBitmap(src, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val faces = arrayOfNulls<FaceDetector.Face>(5)
        FaceDetector(w, h, faces.size).findFaces(b, faces)
        val best = faces.filterNotNull().filter { it.confidence() >= FaceDetector.Face.CONFIDENCE_THRESHOLD }.maxByOrNull { it.eyesDistance() } ?: return null
        return PointF().also { best.getMidPoint(it); it.set(it.x * src.width / w, it.y * src.height / h) }
    }
}
