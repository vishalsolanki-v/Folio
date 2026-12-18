package com.folio.app.core.fill

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.LruCache
import com.folio.app.core.image.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The user's signature, kept in Folio's private files when they ask Folio to remember it, and the pictures of
 * signatures taken from photos. Nothing leaves the phone: backups are off for the whole app.
 */
class SignatureStore(context: Context) {
    private val dir = File(context.filesDir, "signature")
    private val saved = File(dir, "saved.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val pictures = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** The remembered signature, or null. Blocking. */
    fun remembered(): Signature? = runCatching { json.decodeFromString(Signature.serializer(), saved.readText()) }.getOrNull()
        ?.takeIf { it !is PhotoSignature || File(dir, it.file).exists() }

    fun remember(signature: Signature) {
        dir.mkdirs()
        val temp = File(dir, "saved.json.new")
        temp.writeText(json.encodeToString(Signature.serializer(), signature))
        temp.renameTo(saved)
        // The old picture may still be on a page being filled: tidy() removes it when no draft uses it.
    }

    /** Whether Folio keeps any signature at all, remembered or left from a photo. */
    fun keepsAny(): Boolean = dir.list().orEmpty().isNotEmpty()

    /** Removes the remembered signature and every signature picture. */
    fun forget() {
        dir.deleteRecursively()
        pictures.evictAll()
    }

    /** Pictures from photos that no draft and no remembered signature needs any more. */
    fun tidy(inUse: Set<String>) {
        val keep = inUse + listOfNotNull((remembered() as? PhotoSignature)?.file)
        dir.listFiles { f -> f.name.startsWith(PHOTO) && f.name !in keep }?.forEach { it.delete() }
    }

    /** The picture of a [PhotoSignature], or null when it is gone. Blocking on first use. */
    fun picture(file: String): Bitmap? = pictures[file] ?: runCatching {
        BitmapFactory.decodeFile(File(dir, file).path)
    }.getOrNull()?.also { pictures.put(file, it) }

    /** Takes the signature out of a photo of it on paper. Null when no signature can be seen in it. */
    suspend fun fromPhoto(context: Context, uri: Uri): PhotoSignature? = withContext(Dispatchers.Default) {
        val photo = Pictures.loadWithin(context, uri, 2_000_000) ?: return@withContext null
        val w = photo.width; val h = photo.height
        val pixels = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        photo.recycle()
        val brightness = IntArray(pixels.size) { val c = pixels[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 }
        val found = PhotoInk.find(brightness, w, h) ?: return@withContext null
        val cw = found.right - found.left + 1
        val ch = found.bottom - found.top + 1
        val ink = IntArray(cw * ch) { i -> Color.argb(found.alpha[(found.top + i / cw) * w + found.left + i % cw], 0, 0, 0) }
        var picture = Bitmap.createBitmap(ink, cw, ch, Bitmap.Config.ARGB_8888)
        if (cw > MAX_WIDTH) picture = Bitmap.createScaledBitmap(picture, MAX_WIDTH, (ch * MAX_WIDTH / cw).coerceAtLeast(1), true)
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val name = "$PHOTO${System.currentTimeMillis()}.png"
            File(dir, name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            pictures.put(name, picture)
            PhotoSignature(name, aspect = picture.height.toFloat() / picture.width)
        }
    }

    private companion object {
        const val PHOTO = "photo-"
        const val MAX_WIDTH = 1200
    }
}
