package studio.oferceramics.addpiece

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/**
 * Keeps a full-quality copy of the shop photos taken with the app's camera in
 * Pictures/Ofer Ceramics on the phone. With Google Photos backup on, that folder
 * is uploaded to Google Photos automatically. Photos picked from the gallery are
 * already on the phone, so they are not copied again.
 */
object PhoneGallery {
    const val FOLDER = "Ofer Ceramics"

    fun isTakenByApp(context: Context, uri: Uri) = uri.authority == "${context.packageName}.files"

    /** Returns how many photos were saved. Never throws: a failed copy mustn't spoil a publish. */
    fun saveShopPhotos(context: Context, photos: List<Uri>, slug: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0  // would need a storage permission; not worth it
        val resolver = context.contentResolver
        var saved = 0
        photos.forEachIndexed { i, uri ->
            if (!isTakenByApp(context, uri)) return@forEachIndexed
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$slug-${i + 1}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                try {
                    resolver.openInputStream(uri)!!.use { input ->
                        resolver.openOutputStream(target)!!.use { input.copyTo(it) }
                    }
                    resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                    saved++
                } catch (e: Exception) {
                    resolver.delete(target, null, null)
                    throw e
                }
            }
        }
        return saved
    }
}
