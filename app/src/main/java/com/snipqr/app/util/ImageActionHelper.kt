package com.snipqr.app.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.snipqr.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object ImageActionHelper {

    private const val SHARED_DIR_NAME = "shared_snips"

    suspend fun copyBitmapToClipboard(context: Context, bitmap: Bitmap) {
        val uri = writeBitmapToCacheUri(context, bitmap, "clipboard_snip.png") ?: return
        withContext(Dispatchers.Main) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newUri(context.contentResolver, "Snip", uri)
            clipboard.setPrimaryClip(clip)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, R.string.msg_copied_image, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun copyTextToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.msg_copied_text, Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun shareBitmapWithoutSaving(context: Context, bitmap: Bitmap) {
        val fileName = "snip_share_${System.currentTimeMillis()}.png"
        val uri = writeBitmapToCacheUri(context, bitmap, fileName) ?: return

        withContext(Dispatchers.Main) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Snip", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, null).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        }
    }

    suspend fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
        val saved = withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Snip_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/Snips"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return@withContext false

                val completeValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(itemUri, completeValues, null, null)
                true
            } catch (_: Exception) {
                resolver.delete(itemUri, null, null)
                false
            }
        }

        if (saved) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.msg_saved_gallery, Toast.LENGTH_SHORT).show()
            }
        }
        return saved
    }

    private suspend fun writeBitmapToCacheUri(
        context: Context,
        bitmap: Bitmap,
        fileName: String
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, SHARED_DIR_NAME).apply { mkdirs() }
            cleanupStaleCacheFiles(dir)
            val targetFile = File(dir, fileName)
            FileOutputStream(targetFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanupStaleCacheFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith("snip_share_") && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
