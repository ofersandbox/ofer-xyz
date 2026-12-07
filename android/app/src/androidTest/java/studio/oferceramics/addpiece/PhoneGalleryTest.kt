package studio.oferceramics.addpiece

import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Runs on a phone or emulator: npm run app:install first, then ./gradlew connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class PhoneGalleryTest {
    @Test fun savesCameraPhotosToTheOferCeramicsFolderOnly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "photos").apply { mkdirs() }
        val bytes = byteArrayOf(-1, -40, -1, -32, 1, 2, 3, 4, -1, -39)   // tiny JPEG-shaped bytes
        val camera = File(dir, "test-shot.jpg").apply { writeBytes(bytes) }
        val cameraUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", camera)
        val galleryUri = Uri.parse("content://media/external/images/media/999999")  // picked from gallery: skipped
        val slug = "zz-test-${System.currentTimeMillis()}"

        assertEquals(1, PhoneGallery.saveShopPhotos(ctx, listOf(cameraUri, galleryUri), slug))

        val resolver = ctx.contentResolver
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?", arrayOf("$slug%"), null,
        )!!.use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals("Pictures/${PhoneGallery.FOLDER}/", c.getString(1))
            assertEquals("$slug-1.jpg", c.getString(2))
            val saved = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0).toString())
            assertEquals(bytes.toList(), resolver.openInputStream(saved)!!.use { it.readBytes() }.toList())
            resolver.delete(saved, null, null)
        }
        camera.delete()
    }
}
