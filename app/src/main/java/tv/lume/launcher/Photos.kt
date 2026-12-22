package tv.lume.launcher

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Pictures on the device, for use as a background. */
object Photos {
    class Photo(val uri: Uri, val name: String)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    fun allowed(context: Context) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The newest forty. */
    fun list(context: Context): List<Photo> = runCatching {
        val out = ArrayList<Photo>()
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(images, arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME), null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")
            ?.use { while (it.moveToNext() && out.size < 40) out += Photo(ContentUris.withAppendedId(images, it.getLong(0)), it.getString(1).orEmpty()) }
        out
    }.getOrDefault(emptyList())

    fun thumbnail(context: Context, photo: Photo, width: Int, height: Int, onReady: (Bitmap) -> Unit) = io.execute {
        runCatching { cover(context, photo.uri, width, height) }.getOrNull()?.let { main.post { onReady(it) } }
    }

    /** Crops the picture to the screen, dims it until text can be read anywhere on it, and keeps the result. */
    fun use(context: Context, photo: Photo, onDone: (Boolean) -> Unit) = io.execute {
        val ok = runCatching {
            val screen = context.resources.displayMetrics
            val width = screen.widthPixels.coerceAtMost(1920)
            val picture = cover(context, photo.uri, width, width * screen.heightPixels / screen.widthPixels)
            val small = Bitmap.createScaledBitmap(picture, 48, 27, true)
            val pixels = IntArray(48 * 27).also { small.getPixels(it, 0, 48, 0, 0, 48, 27) }.sortedBy(Tone::luminance)
            val bright = pixels[(pixels.size * 0.98f).toInt()]
            val veil = Tone.veil(bright)
            Canvas(picture).drawColor((veil * 255).toInt() shl 24)
            val lively = Colours.of(small)
            Http.write(Walls.photoFile(context), ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray())
            Prefs(context).run {
                this.photo = intArrayOf(Tone.mix(pixels[pixels.size / 4], Tone.BLACK, maxOf(veil, 0.6f)), Tone.mix(bright, Tone.BLACK, veil), lively[0], lively[1])
                background = Walls.PHOTO
            }
        }.isSuccess
        main.post { onDone(ok) }
    }

    /** Fills [width] x [height], trimming what doesn't fit. A plain bitmap that can be drawn on. */
    private fun cover(context: Context, uri: Uri, width: Int, height: Int): Bitmap {
        val source = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = maxOf(width / info.size.width.toFloat(), height / info.size.height.toFloat()).coerceAtMost(1f)
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        }
        val scale = maxOf(width / source.width.toFloat(), height / source.height.toFloat())
        val w = (width / scale).toInt(); val h = (height / scale).toInt()
        val x = (source.width - w) / 2; val y = (source.height - h) / 2
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(source, Rect(x, y, x + w, y + h), Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
}
