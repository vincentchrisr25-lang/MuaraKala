package com.example.muarakala.ui.widgets

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.muarakala.model.Photo
import com.example.muarakala.ui.theme.BorderStrokeGray
import com.example.muarakala.ui.theme.CharcoalGray
import com.example.muarakala.ui.theme.DangerCrimson
import com.example.muarakala.ui.theme.InterFontFamily
import com.example.muarakala.ui.theme.JetBrainsMonoFontFamily
import com.example.muarakala.ui.theme.MutedSilver
import com.example.muarakala.ui.theme.ObsidianBlack
import com.example.muarakala.ui.theme.PlayfairDisplayFontFamily
import com.example.muarakala.ui.theme.PureWhite
import com.example.muarakala.ui.theme.ScrimOverlay

/**
 * Permanent Bottom Watermark Banner (`"MuaraKala | Taken By [Username]"`)
 * overlaid on a subtle dark bottom gradient across all gallery thumbnails, lightboxes, and previews.
 */
@Composable
fun PermanentBottomWatermarkOverlay(
    guestName: String,
    modifier: Modifier = Modifier,
    compact: Boolean = true
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        ObsidianBlack.copy(alpha = 0.72f),
                        ObsidianBlack.copy(alpha = 0.94f)
                    )
                )
            )
            .padding(
                horizontal = if (compact) 10.dp else 16.dp,
                vertical = if (compact) 8.dp else 14.dp
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.8.dp)
                    .background(PureWhite.copy(alpha = 0.35f))
            )
            Spacer(modifier = Modifier.height(if (compact) 4.dp else 6.dp))
            Text(
                text = "MuaraKala | Taken By ${guestName.ifBlank { "Guest" }}",
                fontFamily = PlayfairDisplayFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = if (compact) 11.sp else 14.sp,
                color = PureWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Masonry Staggered Grid Photo Card used in:
 * - `EventGalleryScreen` (Guest Gallery: strictly NO delete button)
 * - `AdminGalleryScreen` (Admin Moderation Gallery: ONLY circular dark translucent Delete trash icon on top-right)
 */
@Composable
fun MasonryWatermarkedPhotoCard(
    photo: Photo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showAdminDeleteOnlyButton: Boolean = false,
    onAdminDeleteClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(10.dp)
    val safeAspect = photo.aspectRatio.coerceIn(0.65f, 1.15f)
    // Subtle editorial monochrome contrast filter for remote stock photos
    val monochromeMatrix = ColorMatrix().apply { setToSaturation(0.18f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(safeAspect)
            .clip(shape)
            .background(CharcoalGray, shape)
            .border(1.dp, BorderStrokeGray, shape)
            .clickable(enabled = !showAdminDeleteOnlyButton, onClick = onClick)
    ) {
        AsyncImage(
            model = photo.thumbUrl,
            contentDescription = photo.watermarkText,
            contentScale = ContentScale.Crop,
            colorFilter = if (photo.thumbUrl.startsWith("http")) {
                ColorFilter.colorMatrix(monochromeMatrix)
            } else {
                null
            },
            modifier = Modifier.fillMaxSize()
        )

        // Only overlay Compose watermark if the thumbnail file doesn't already have it burned in
        if (!photo.thumbUrl.contains("muarakala_")) {
            PermanentBottomWatermarkOverlay(
                guestName = photo.guestName,
                compact = true,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Screen 13 Admin Moderation ONLY: Circular dark translucent Delete (Trash Can) icon button on top-right
        if (showAdminDeleteOnlyButton && onAdminDeleteClick != null) {
            IconButton(
                onClick = onAdminDeleteClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(ObsidianBlack.copy(alpha = 0.78f), CircleShape)
                    .border(1.dp, BorderStrokeGray, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete Photo",
                    tint = PureWhite,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Dark Overlay Upload Confirmation Modal shown immediately after taking a photo:
 * Shows the captured photo preview with the bottom watermark `MuaraKala | Taken By [Guest Name]`
 * already rendered, asking: `"Upload this photo to MuaraKala? It will also be saved to your device."`
 */
@Composable
fun PhotoUploadConfirmationModal(
    watermarkedPreviewBitmap: Bitmap,
    guestName: String,
    isUploading: Boolean,
    promptMessage: String = "Upload this photo to MuaraKala? It will also be saved to your device.",
    confirmButtonText: String = "Yes, Upload & Save",
    discardButtonText: String = "Discard Photo",
    onConfirmUpload: () -> Unit,
    onDiscard: () -> Unit
) {
    Dialog(
        onDismissRequest = { if (!isUploading) onDiscard() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ScrimOverlay)
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CharcoalGray, RoundedCornerShape(14.dp))
                    .border(1.dp, BorderStrokeGray, RoundedCornerShape(14.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Preview of captured photo with permanent bottom watermark already burned into watermarkedPreviewBitmap
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.82f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianBlack)
                        .border(1.dp, BorderStrokeGray, RoundedCornerShape(10.dp))
                ) {
                    Image(
                        bitmap = watermarkedPreviewBitmap.asImageBitmap(),
                        contentDescription = "Watermarked Preview by $guestName",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = promptMessage,
                    fontFamily = InterFontFamily,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = PureWhite,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                SolidWhitePillButton(
                    text = confirmButtonText,
                    onClick = onConfirmUpload,
                    isLoading = isUploading
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlineMonochromePillButton(
                    text = discardButtonText,
                    onClick = onDiscard,
                    enabled = !isUploading,
                    borderColor = BorderStrokeGray,
                    textColor = MutedSilver
                )
            }
        }
    }
}

/**
 * Admin Photo Deletion Confirmation Modal (`"Delete This Photo?"`) on `AdminGalleryScreen` (Screen 13).
 * Calls `DELETE /api/admin/photos/{photoId}` to permanently remove the photo from PostgreSQL.
 */
@Composable
fun AdminDeletePhotoConfirmationModal(
    photo: Photo,
    isDeleting: Boolean,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = { if (!isDeleting) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CharcoalGray, RoundedCornerShape(14.dp))
                .border(1.dp, BorderStrokeGray, RoundedCornerShape(14.dp))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Delete This Photo?",
                fontFamily = PlayfairDisplayFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = PureWhite
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "This will permanently remove the photo taken by ${photo.guestName} from the PostgreSQL event database.",
                fontFamily = InterFontFamily,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MutedSilver,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, BorderStrokeGray, RoundedCornerShape(8.dp))
            ) {
                AsyncImage(
                    model = photo.thumbUrl,
                    contentDescription = photo.watermarkText,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (!photo.thumbUrl.contains("muarakala_")) {
                    PermanentBottomWatermarkOverlay(
                        guestName = photo.guestName,
                        compact = true,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlineMonochromePillButton(
                    text = "Cancel",
                    onClick = onDismiss,
                    enabled = !isDeleting,
                    borderColor = BorderStrokeGray,
                    textColor = MutedSilver,
                    modifier = Modifier.weight(1f)
                )
                SolidWhitePillButton(
                    text = "Delete",
                    onClick = onConfirmDelete,
                    isLoading = isDeleting,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
