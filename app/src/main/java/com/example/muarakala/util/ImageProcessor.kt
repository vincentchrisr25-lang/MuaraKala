package com.example.muarakala.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Bitmap manipulation & MediaStore utilities:
 * 1. Embeds permanent watermark "MuaraKala | Taken By [Username]" onto the bottom of captured/picked bitmaps.
 * 2. Generates both a low-resolution thumbnail File and a high-resolution JPEG File for Multipart PostgreSQL upload.
 * 3. Saves watermarked photos & generated QR codes to the user's Android MediaStore gallery.
 * 4. Generates high-contrast QR Code bitmaps using ZXing (`com.google.zxing:core`).
 */
object ImageProcessor {

    data class ProcessedPhotoBundle(
        val watermarkedBitmap: Bitmap,
        val thumbnailFile: File,
        val fullResFile: File,
        val savedMediaStoreUri: Uri?
    )

    /**
     * Decodes a Bitmap from a local File path while respecting EXIF orientation.
     */
    fun decodeBitmapWithExif(file: File, maxDimension: Int = 2048): Bitmap? {
        if (!file.exists()) return null
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOptions)

        var sampleSize = 1
        while (boundsOptions.outWidth / sampleSize > maxDimension ||
            boundsOptions.outHeight / sampleSize > maxDimension
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null

        return try {
            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val rotationDegrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            } else {
                rawBitmap
            }
        } catch (_: Exception) {
            rawBitmap
        }
    }

    /**
     * Decodes a Bitmap from a content `Uri` (e.g., picked via `ActivityResultContracts.PickVisualMedia`).
     */
    fun decodeBitmapFromUri(context: Context, uri: Uri, maxDimension: Int = 2048): Bitmap? {
        return try {
            val tempFile = File(context.cacheDir, "picked_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            decodeBitmapWithExif(tempFile, maxDimension)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Burns the permanent bottom watermark `"MuaraKala | Taken By [Username]"` onto a mutable copy
     * of [sourceBitmap] with a dark bottom gradient bar and subtle water-flow line accent.
     */
    fun burnPermanentWatermark(sourceBitmap: Bitmap, guestName: String): Bitmap {
        val width = sourceBitmap.width.coerceAtLeast(100)
        val height = sourceBitmap.height.coerceAtLeast(100)
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        // Draw original photo
        canvas.drawBitmap(sourceBitmap, 0f, 0f, null)

        // Draw bottom dark gradient backdrop for high-contrast watermark legibility
        val gradientHeight = (height * 0.14f).coerceAtLeast(72f)
        val gradientTop = height - gradientHeight
        val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                gradientTop,
                0f,
                height.toFloat(),
                intArrayOf(
                    Color.argb(0, 10, 10, 10),
                    Color.argb(185, 10, 10, 10),
                    Color.argb(235, 10, 10, 10)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, gradientTop, width.toFloat(), height.toFloat(), gradientPaint)

        // Draw subtle top rule line above watermark bar
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 255, 255)
            strokeWidth = (width * 0.0018f).coerceAtLeast(1.5f)
        }
        val horizontalPadding = width * 0.045f
        val barBaselineY = height - (height * 0.036f).coerceAtLeast(24f)

        // Configure watermark typography: "MuaraKala | Taken By [Username]"
        val watermarkText = "MuaraKala | Taken By ${guestName.ifBlank { "Guest" }}"
        val textSizePx = (width * 0.031f).coerceIn(22f, 64f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
            letterSpacing = 0.04f
        }

        val textBounds = Rect()
        textPaint.getTextBounds(watermarkText, 0, watermarkText.length, textBounds)

        // Draw decorative thin line above the watermark text
        val ruleY = barBaselineY - textBounds.height() - (textSizePx * 0.45f)
        canvas.drawLine(horizontalPadding, ruleY, width - horizontalPadding, ruleY, linePaint)

        // Draw main watermark text aligned left
        canvas.drawText(watermarkText, horizontalPadding, barBaselineY, textPaint)

        return result
    }

    /**
     * Full processing pipeline for "Yes, Upload & Save":
     * 1. Burns the permanent watermark `"MuaraKala | Taken By [Guest Name]"` onto the bitmap.
     * 2. Generates a low-resolution thumbnail File (`thumb_*.jpg`) and high-resolution File (`full_*.jpg`).
     * 3. Saves the high-resolution watermarked image into Android MediaStore (`Pictures/MuaraKala`).
     */
    suspend fun processAndPersistWatermarkedPhoto(
        context: Context,
        sourceBitmap: Bitmap,
        guestName: String,
        saveToDeviceGallery: Boolean = true
    ): ProcessedPhotoBundle = withContext(Dispatchers.IO) {
        val watermarkedFull = burnPermanentWatermark(sourceBitmap, guestName)

        // 1. Write High-Res JPEG File
        val timestamp = System.currentTimeMillis()
        val fullResFile = File(context.cacheDir, "muarakala_full_$timestamp.jpg")
        FileOutputStream(fullResFile).use { out ->
            watermarkedFull.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }

        // 2. Generate Low-Res Thumbnail Bitmap & File for Staggered Grid Lazy Loading
        val targetThumbWidth = 540
        val aspect = watermarkedFull.height.toFloat() / watermarkedFull.width.toFloat().coerceAtLeast(1f)
        val targetThumbHeight = (targetThumbWidth * aspect).toInt().coerceAtLeast(320)
        val thumbBitmap = Bitmap.createScaledBitmap(
            watermarkedFull,
            targetThumbWidth,
            targetThumbHeight,
            true
        )
        val thumbnailFile = File(context.cacheDir, "muarakala_thumb_$timestamp.jpg")
        FileOutputStream(thumbnailFile).use { out ->
            thumbBitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)
        }

        // 3. Save to Android MediaStore if requested
        val savedUri = if (saveToDeviceGallery) {
            saveBitmapToMediaStore(
                context = context,
                bitmap = watermarkedFull,
                displayName = "MuaraKala_${guestName.replace(" ", "_")}_$timestamp.jpg"
            )
        } else {
            null
        }

        ProcessedPhotoBundle(
            watermarkedBitmap = watermarkedFull,
            thumbnailFile = thumbnailFile,
            fullResFile = fullResFile,
            savedMediaStoreUri = savedUri
        )
    }

    /**
     * Saves any Bitmap to the device's public `Pictures/MuaraKala` album using `MediaStore`.
     */
    suspend fun saveBitmapToMediaStore(
        context: Context,
        bitmap: Bitmap,
        displayName: String = "MuaraKala_${System.currentTimeMillis()}.jpg"
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/MuaraKala"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val itemUri = resolver.insert(collectionUri, contentValues) ?: return@withContext null
            resolver.openOutputStream(itemUri)?.use { outputStream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, outputStream)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, contentValues, null, null)
            }
            itemUri
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Downloads a remote or local image URL, ensures the permanent `"MuaraKala | Taken By [Username]"`
     * watermark is burned onto it, and saves it to the user's phone gallery via MediaStore.
     */
    suspend fun downloadAndSaveWatermarkedPhoto(
        context: Context,
        imageUrl: String,
        guestName: String
    ): Uri? = withContext(Dispatchers.IO) {
        val rawBitmap: Bitmap? = try {
            when {
                imageUrl.startsWith("file://") -> {
                    val path = imageUrl.removePrefix("file://")
                    BitmapFactory.decodeFile(path)
                }
                imageUrl.startsWith("/") -> {
                    BitmapFactory.decodeFile(imageUrl)
                }
                else -> {
                    val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        doInput = true
                        connect()
                    }
                    connection.inputStream.use { input ->
                        BitmapFactory.decodeStream(input)
                    }
                }
            }
        } catch (_: Exception) {
            null
        }

        val baseBitmap = rawBitmap ?: createFallbackEditorialBitmap(guestName)
        val watermarked = if (imageUrl.contains("muarakala_full_")) {
            baseBitmap // Already burned during capture
        } else {
            burnPermanentWatermark(baseBitmap, guestName)
        }

        saveBitmapToMediaStore(
            context = context,
            bitmap = watermarked,
            displayName = "MuaraKala_${guestName.replace(" ", "_")}_${System.currentTimeMillis()}.jpg"
        )
    }

    /**
     * Generates a high-contrast monochrome QR Code bitmap for an event token using ZXing,
     * leaving a clean center area for the MuaraKala water-aperture emblem.
     */
    fun generateEventQrCodeBitmap(
        qrContent: String,
        sizePx: Int = 720
    ): Bitmap {
        val content = qrContent.ifBlank { "MK-KALA-SENJA-2026" }
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = bitMatrix.width
        val height = bitMatrix.height
        val pixels = IntArray(width * height)

        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (bitMatrix.get(x, y)) {
                    Color.rgb(10, 10, 10) // ObsidianBlack modules
                } else {
                    Color.WHITE           // PureWhite background
                }
            }
        }

        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    /**
     * Creates a stylized monochrome darkroom frame if the device is offline when downloading a remote URL.
     */
    fun createFallbackEditorialBitmap(guestName: String, width: Int = 1080, height: Int = 1350): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(22, 22, 24))

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawCircle(width / 2f, height / 2f, width * 0.28f, strokePaint)
        canvas.drawCircle(width / 2f, height / 2f, width * 0.18f, strokePaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("MuaraKala Archive Frame", width / 2f, height / 2f, titlePaint)
        return burnPermanentWatermark(bmp, guestName)
    }
}
