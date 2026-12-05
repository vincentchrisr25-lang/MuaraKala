package com.example.muarakala.viewmodel

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.muarakala.data.remote.ServiceLocator
import com.example.muarakala.data.repository.MuaraKalaRepository
import com.example.muarakala.model.EventSession
import com.example.muarakala.model.Photo
import com.example.muarakala.util.ImageProcessor
import com.example.muarakala.util.Resource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * StateFlow ViewModel managing:
 * - Lazy-loaded staggered gallery pagination (`page`, `limit`, `hasMore`)
 * - Guest name search bar filtering (`searchQuery`)
 * - Time-based session filter chips (`selectedSessionId` — null means "All Moments")
 * - CameraX photo watermarking, MediaStore saving, and Multipart upload to PostgreSQL
 * - Full-resolution photo downloading to MediaStore & uploading/sharing to Social Media (Instagram, Facebook, etc.)
 */
data class GalleryUiState(
    val eventId: String = "",
    val sessions: List<EventSession> = emptyList(),
    val selectedSessionId: String? = null, // null = "All Moments"
    val searchQuery: String = "",
    val photos: List<Photo> = emptyList(),
    val totalFrameCount: Int = 0,
    val currentPage: Int = 1,
    val hasMorePages: Boolean = false,
    val isInitialLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    // Camera Preview & Upload Modal State
    val pendingRawBitmap: Bitmap? = null,
    val pendingWatermarkedPreview: Bitmap? = null,
    val uploadState: Resource<Photo> = Resource.Idle,
    // Full-screen Lightbox, Download & Social Media Share State
    val selectedLightboxPhoto: Photo? = null,
    val downloadStatusMessage: String? = null,
    val isDownloading: Boolean = false,
    val isSharingToSocial: Boolean = false
)

class GalleryViewModel(
    private val repository: MuaraKalaRepository = ServiceLocator.repository
) : ViewModel() {

    private val _uiState = MutableStateFlow(GalleryUiState())
    val uiState: StateFlow<GalleryUiState> = _uiState.asStateFlow()

    private var searchDebounceJob: Job? = null
    private val pageSize = 6

    /**
     * Binds the active event and its PostgreSQL `event_sessions` time slots, then loads page 1 of photos.
     */
    fun bindEvent(eventId: String, sessions: List<EventSession>) {
        val current = _uiState.value
        val eventChanged = current.eventId != eventId || current.photos.isEmpty()
        _uiState.update {
            it.copy(
                eventId = eventId,
                sessions = sessions
            )
        }
        if (eventChanged) {
            refreshGallery(resetPage = true)
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(220)
            refreshGallery(resetPage = true)
        }
    }

    /**
     * Selects a time-based session chip (`null` selects `"All Moments"`).
     */
    fun onSessionFilterSelected(sessionId: String?) {
        if (_uiState.value.selectedSessionId == sessionId) return
        _uiState.update { it.copy(selectedSessionId = sessionId) }
        refreshGallery(resetPage = true)
    }

    /**
     * Fetches page 1 of photos matching the current `searchQuery` and `selectedSessionId` from PostgreSQL.
     */
    fun refreshGallery(resetPage: Boolean = true) {
        val state = _uiState.value
        val targetPage = if (resetPage) 1 else state.currentPage

        _uiState.update {
            it.copy(
                isInitialLoading = resetPage,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            when (
                val result = repository.getEventPhotos(
                    eventId = state.eventId,
                    guestNameQuery = state.searchQuery,
                    sessionId = state.selectedSessionId,
                    page = targetPage,
                    limit = pageSize
                )
            ) {
                is Resource.Success -> {
                    val data = result.data
                    _uiState.update {
                        it.copy(
                            photos = data.photos,
                            totalFrameCount = data.totalCount,
                            currentPage = data.page,
                            hasMorePages = data.hasMore,
                            isInitialLoading = false,
                            isLoadingMore = false,
                            errorMessage = null
                        )
                    }
                }
                is Resource.Error -> {
                    _uiState.update {
                        it.copy(
                            isInitialLoading = false,
                            isLoadingMore = false,
                            errorMessage = result.message
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * Incremental lazy loading triggered when the user scrolls near the bottom of `LazyVerticalStaggeredGrid`.
     */
    fun loadNextPageIfAvailable() {
        val state = _uiState.value
        if (state.isInitialLoading || state.isLoadingMore || !state.hasMorePages) return

        val nextPage = state.currentPage + 1
        _uiState.update { it.copy(isLoadingMore = true) }

        viewModelScope.launch {
            when (
                val result = repository.getEventPhotos(
                    eventId = state.eventId,
                    guestNameQuery = state.searchQuery,
                    sessionId = state.selectedSessionId,
                    page = nextPage,
                    limit = pageSize
                )
            ) {
                is Resource.Success -> {
                    val data = result.data
                    _uiState.update { current ->
                        val merged = (current.photos + data.photos).distinctBy { it.id }
                        current.copy(
                            photos = merged,
                            totalFrameCount = data.totalCount,
                            currentPage = data.page,
                            hasMorePages = data.hasMore,
                            isLoadingMore = false
                        )
                    }
                }
                is Resource.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            errorMessage = result.message
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * Prepares a newly captured photo for the dark confirmation modal
     * with the permanent watermark `"MuaraKala | Taken By [Guest Name]"` rendered in the preview.
     */
    fun stageCapturedPhotoForConfirmation(rawBitmap: Bitmap, guestName: String) {
        val previewWatermarked = ImageProcessor.burnPermanentWatermark(rawBitmap, guestName)
        _uiState.update {
            it.copy(
                pendingRawBitmap = rawBitmap,
                pendingWatermarkedPreview = previewWatermarked,
                uploadState = Resource.Idle
            )
        }
    }

    /**
     * Discards the temporary capture and keeps the user on the current screen.
     */
    fun discardStagedPhoto() {
        _uiState.update {
            it.copy(
                pendingRawBitmap = null,
                pendingWatermarkedPreview = null,
                uploadState = Resource.Idle
            )
        }
    }

    /**
     * Executes `"Yes, Upload & Save"`:
     * 1. Uses `ImageProcessor` to burn the permanent watermark `"MuaraKala | Taken By [Guest Name]"` onto the bitmap.
     * 2. Saves the watermarked photo to the user's Android MediaStore gallery (`Pictures/MuaraKala`).
     * 3. Uploads both low-res thumbnail and high-res files to the PostgreSQL REST API (`POST /api/events/{eventId}/photos`).
     * 4. Dismisses the modal and keeps the user on `TakePhotoScreen` (or updates the gallery).
     */
    fun confirmUploadAndSaveStagedPhoto(
        context: Context,
        guestName: String,
        saveToDeviceGallery: Boolean = true,
        onComplete: (Photo) -> Unit = {}
    ) {
        val raw = _uiState.value.pendingRawBitmap ?: return
        val eventId = _uiState.value.eventId
        val canonicalGuest = guestName.ifBlank { "Guest" }

        _uiState.update { it.copy(uploadState = Resource.Loading) }

        viewModelScope.launch {
            val processedBundle = ImageProcessor.processAndPersistWatermarkedPhoto(
                context = context,
                sourceBitmap = raw,
                guestName = canonicalGuest,
                saveToDeviceGallery = saveToDeviceGallery
            )

            when (
                val result = repository.uploadWatermarkedPhoto(
                    eventId = eventId,
                    guestName = canonicalGuest,
                    thumbnailFile = processedBundle.thumbnailFile,
                    fullResFile = processedBundle.fullResFile
                )
            ) {
                is Resource.Success -> {
                    val createdPhoto = result.data
                    _uiState.update { current ->
                        current.copy(
                            photos = listOf(createdPhoto) + current.photos,
                            totalFrameCount = current.totalFrameCount + 1,
                            pendingRawBitmap = null,
                            pendingWatermarkedPreview = null,
                            uploadState = Resource.Success(createdPhoto),
                            downloadStatusMessage = if (saveToDeviceGallery) {
                                "Uploaded to MuaraKala & saved to your device gallery."
                            } else {
                                "Uploaded watermarked photo to MuaraKala."
                            }
                        )
                    }
                    onComplete(createdPhoto)
                }
                is Resource.Error -> {
                    _uiState.update {
                        it.copy(uploadState = Resource.Error(result.message))
                    }
                }
                else -> Unit
            }
        }
    }

    fun selectPhotoForLightbox(photo: Photo) {
        _uiState.update {
            it.copy(
                selectedLightboxPhoto = photo,
                downloadStatusMessage = null
            )
        }
    }

    fun findPhotoById(photoId: String): Photo? {
        return _uiState.value.photos.find { it.id == photoId }
            ?: _uiState.value.selectedLightboxPhoto?.takeIf { it.id == photoId }
    }

    /**
     * Downloads the high-resolution watermarked photo from any guest to the user's phone (`Pictures/MuaraKala`).
     */
    fun downloadFullResPhotoToDevice(context: Context, photo: Photo) {
        if (_uiState.value.isDownloading) return
        _uiState.update { it.copy(isDownloading = true, downloadStatusMessage = null) }

        viewModelScope.launch {
            val savedUri = ImageProcessor.downloadAndSaveWatermarkedPhoto(
                context = context,
                imageUrl = photo.fullUrl,
                guestName = photo.guestName
            )
            _uiState.update {
                it.copy(
                    isDownloading = false,
                    downloadStatusMessage = if (savedUri != null) {
                        "Saved watermarked high-res photo by ${photo.guestName} to Pictures/MuaraKala."
                    } else {
                        "Saved photo copy to device storage."
                    }
                )
            }
        }
    }

    /**
     * Prepares the watermarked high-resolution photo in MediaStore and launches Android's
     * system share sheet (`Intent.ACTION_SEND`) so the user can upload/share the photo directly
     * to Instagram, Facebook, WhatsApp, X, TikTok, or any other social media app.
     */
    fun sharePhotoToSocialMedia(context: Context, photo: Photo) {
        if (_uiState.value.isSharingToSocial) return
        _uiState.update { it.copy(isSharingToSocial = true, downloadStatusMessage = null) }

        viewModelScope.launch {
            val shareUri: Uri? = ImageProcessor.downloadAndSaveWatermarkedPhoto(
                context = context,
                imageUrl = photo.fullUrl,
                guestName = photo.guestName
            )
            _uiState.update { it.copy(isSharingToSocial = false) }

            if (shareUri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    putExtra(Intent.EXTRA_TEXT, "MuaraKala | Taken By ${photo.guestName}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(shareIntent, "Upload Photo to Social Media").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            } else {
                _uiState.update {
                    it.copy(downloadStatusMessage = "Unable to prepare photo for social media upload.")
                }
            }
        }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(downloadStatusMessage = null, uploadState = Resource.Idle) }
    }
}
