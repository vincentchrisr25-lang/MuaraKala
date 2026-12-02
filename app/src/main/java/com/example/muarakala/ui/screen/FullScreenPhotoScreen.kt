package com.example.muarakala.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.muarakala.model.Photo
import com.example.muarakala.ui.theme.BorderStrokeGray
import com.example.muarakala.ui.theme.CharcoalGray
import com.example.muarakala.ui.theme.InterFontFamily
import com.example.muarakala.ui.theme.MutedSilver
import com.example.muarakala.ui.theme.ObsidianBlack
import com.example.muarakala.ui.widgets.MonochromeAlertBanner
import com.example.muarakala.ui.widgets.MuaraKalaAmbientBackground
import com.example.muarakala.ui.widgets.MuaraKalaTopBar
import com.example.muarakala.ui.widgets.OutlineMonochromePillButton
import com.example.muarakala.ui.widgets.PermanentBottomWatermarkOverlay
import com.example.muarakala.ui.widgets.SolidWhitePillButton
import com.example.muarakala.viewmodel.GalleryViewModel

/**
 * Screen 6: Full-Screen Photo View / Lightbox (`FullScreenPhotoScreen.kt`)
 * - Top-left uniform borderless `← Back`; top-right `"Captured by [Username]"`.
 * - Loads the full original high-resolution image (`fullUrl`) with the permanent bottom watermark
 *   `MuaraKala | Taken By [Username]`.
 * - Bottom Dual-Button Stack:
 *   1. Top primary solid white pill button: `"Download Photo"` (downloads the high-res watermarked
 *      photo from any guest to the user's phone).
 *   2. Bottom secondary `1.dp` white/silver outline pill button directly underneath: `"Upload Photo"`
 *      (opens Android's native share chooser to upload/post the watermarked photo to social media
 *      such as Instagram, Facebook, WhatsApp, TikTok, X, etc.).
 * - STRICTLY NO delete button.
 */
@Composable
fun FullScreenPhotoScreen(
    photoId: String,
    currentGuestName: String,
    galleryViewModel: GalleryViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val galleryState by galleryViewModel.uiState.collectAsStateWithLifecycle()
    val canonicalCurrentGuest = currentGuestName.ifBlank { "Guest" }

    val activePhoto: Photo = galleryViewModel.findPhotoById(photoId)
        ?: galleryState.selectedLightboxPhoto
        ?: galleryState.photos.firstOrNull()
        ?: Photo(
            id = photoId,
            eventId = galleryState.eventId,
            sessionId = null,
            guestName = canonicalCurrentGuest,
            thumbUrl = "",
            fullUrl = "",
            createdAt = ""
        )

    val monochromeMatrix = ColorMatrix().apply { setToSaturation(0.18f) }

    MuaraKalaAmbientBackground(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBlack)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar: Uniform borderless ← Back on left; "Captured by [Username]" on right
            MuaraKalaTopBar(
                onBack = {
                    galleryViewModel.clearStatusBanner()
                    onBack()
                },
                rightAction = {
                    Text(
                        text = "Captured by ${activePhoto.guestName}",
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        color = MutedSilver
                    )
                }
            )

            // Center High-Resolution Watermarked Photo Frame
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CharcoalGray, RoundedCornerShape(14.dp))
                        .border(1.dp, BorderStrokeGray, RoundedCornerShape(14.dp))
                ) {
                    AsyncImage(
                        model = activePhoto.fullUrl,
                        contentDescription = activePhoto.watermarkText,
                        contentScale = ContentScale.Crop,
                        colorFilter = if (activePhoto.fullUrl.startsWith("http")) {
                            ColorFilter.colorMatrix(monochromeMatrix)
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Only overlay Compose watermark if the image file doesn't already have it burned in
                    if (!activePhoto.fullUrl.contains("muarakala_")) {
                        PermanentBottomWatermarkOverlay(
                            guestName = activePhoto.guestName,
                            compact = false,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }

                val statusMessage = galleryState.downloadStatusMessage
                if (!statusMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    MonochromeAlertBanner(
                        message = statusMessage,
                        isError = false
                    )
                }
            }

            // Bottom Dual-Button Stack (Strictly NO delete button)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // 1. Top primary solid white pill button: "Download Photo"
                SolidWhitePillButton(
                    text = "Download Photo",
                    leadingIcon = Icons.Outlined.Download,
                    isLoading = galleryState.isDownloading,
                    onClick = {
                        galleryViewModel.downloadFullResPhotoToDevice(
                            context = context,
                            photo = activePhoto
                        )
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 2. Bottom secondary 1.dp white/silver outline pill button directly underneath:
                // "Upload Photo" -> Shares/uploads the photo to social media (Instagram, Facebook, etc.)
                OutlineMonochromePillButton(
                    text = "Upload Photo",
                    leadingIcon = Icons.Outlined.Share,
                    enabled = !galleryState.isSharingToSocial,
                    onClick = {
                        galleryViewModel.clearStatusBanner()
                        galleryViewModel.sharePhotoToSocialMedia(
                            context = context,
                            photo = activePhoto
                        )
                    }
                )
            }
        }
    }
}
