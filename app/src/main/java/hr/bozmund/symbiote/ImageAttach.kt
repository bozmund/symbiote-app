package hr.bozmund.symbiote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.roundToInt

/**
 * A picture ready to send: re-encoded as JPEG, which drops EXIF (so a photo's
 * location never leaves the phone), plus a small preview for the composer.
 */
class Attachment(val id: String, val jpeg: ByteArray, val preview: ImageBitmap) {
    val base64: String get() = Base64.encodeToString(jpeg, Base64.NO_WRAP)
}

/**
 * Pictures from the phone to Pi. Bridge-run chats get them inline (Pi RPC
 * `images`); Konsole chats only take typed text, so the picture is stored on
 * mony (pi-bridge POST /images) and the message carries one attachment line
 * per picture, which symbiote opens with its read tool.
 */
object ImageAttach {
    const val MAX_SIDE = 1600
    const val MAX_ATTACHMENTS = 4
    private const val QUALITY = 85

    /** Size with the longest side at most [max], keeping the aspect ratio; never upscales. */
    fun scaledSize(w: Int, h: Int, max: Int = MAX_SIDE): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return 0 to 0
        val longest = maxOf(w, h)
        if (longest <= max) return w to h
        val f = max.toDouble() / longest
        return maxOf(1, (w * f).roundToInt()) to maxOf(1, (h * f).roundToInt())
    }

    /** Decodes [uri] (EXIF orientation applied), scales it and re-encodes it as JPEG. */
    suspend fun prepare(context: Context, uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (w, h) = scaledSize(info.size.width, info.size.height)
            decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        val (pw, ph) = scaledSize(bitmap.width, bitmap.height, 320)
        val preview = if (pw == bitmap.width && ph == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, pw, ph, true)
        Attachment(UUID.randomUUID().toString(), out.toByteArray(), preview.asImageBitmap())
    }

    /** JPEG/PNG/WebP bytes for display, decoded at roughly [max] px on the longest side. */
    fun decode(bytes: ByteArray, max: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= max) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }

    fun defaultMessage(count: Int): String = if (count == 1) "See the attached image." else "See the attached images."

    /** The line a Konsole message carries for one stored picture. */
    fun attachmentLine(path: String): String = "[Attached image from Jan's phone, open it with the read tool: $path]"

    private val LINE = Regex("^\\[Attached image from Jan's phone, open it with the read tool: (/\\S+)]$")

    /** A Konsole message's text without its attachment lines, and the stored pictures' ids (file names). */
    fun splitAttachments(text: String): Pair<String, List<String>> {
        val ids = ArrayList<String>()
        val kept = ArrayList<String>()
        for (line in text.lines()) {
            val m = LINE.matchEntire(line.trim())
            if (m != null) ids += m.groupValues[1].substringAfterLast('/') else kept += line
        }
        return kept.joinToString("\n").trim() to ids
    }
}
