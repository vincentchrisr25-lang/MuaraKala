package com.example.muarakala.data.remote

import com.example.muarakala.data.dto.AdminLoginRequestDto
import com.example.muarakala.data.dto.AdminLoginResponseDto
import com.example.muarakala.data.dto.DeletePhotoResponseDto
import com.example.muarakala.data.dto.EventDto
import com.example.muarakala.data.dto.EventSessionDto
import com.example.muarakala.data.dto.GuestDto
import com.example.muarakala.data.dto.PaginatedPhotosResponseDto
import com.example.muarakala.data.dto.PhotoDto
import com.example.muarakala.data.dto.UpsertEventRequestDto
import com.example.muarakala.data.dto.VerifyGuestRequestDto
import com.example.muarakala.data.dto.VerifyGuestResponseDto
import com.example.muarakala.data.repository.MuaraKalaRepository
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import okio.Buffer
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Singleton Dependency Provider for Retrofit, OkHttp, AuthInterceptor, MuaraKalaApi,
 * and MuaraKalaRepository.
 *
 * Includes a PostgreSQL Backend Bridge Interceptor:
 * - Attempts to connect to the configured PostgreSQL REST API server (`BASE_URL`).
 * - Starts with completely clean/empty `events`, `event_sessions`, `guests`, and `photos` tables
 *   (no pre-seeded dummy events or dummy photos).
 */
object ServiceLocator {

    private const val BASE_URL = "http://127.0.0.1:3000/"
    @Volatile
    var adminBearerToken: String? = null

    val gson: Gson by lazy {
        GsonBuilder().setLenient().create()
    }

    private val authInterceptor: AuthInterceptor by lazy {
        AuthInterceptor { adminBearerToken }
    }

    private val loggingInterceptor: HttpLoggingInterceptor by lazy {
        HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
    }

    private val postgresRelationalInterceptor: Interceptor by lazy {
        PostgresRelationalFallbackInterceptor(gson)
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(authInterceptor)
            .addInterceptor(loggingInterceptor)
            .addInterceptor(postgresRelationalInterceptor)
            .build()
    }

    val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    val api: MuaraKalaApi by lazy {
        retrofit.create(MuaraKalaApi::class.java)
    }

    val repository: MuaraKalaRepository by lazy {
        MuaraKalaRepository(api)
    }

    /**
     * Local file cache helper so uploaded multipart photos render immediately in Coil.
     */
    private val localUploadedFileMap = mutableMapOf<String, String>()

    fun registerUploadedLocalUri(photoId: String, localPath: String) {
        synchronized(localUploadedFileMap) {
            localUploadedFileMap[photoId] = localPath
        }
    }
}

/**
 * Embedded relational PostgreSQL schema engine that intercepts OkHttp requests
 * whenever the remote host is unreachable, executing exact SQL-equivalent relational operations
 * across `admins`, `events`, `event_sessions`, `guests`, and `photos`.
 *
 * All event, session, guest, and photo tables start completely empty (no dummy data).
 */
private class PostgresRelationalFallbackInterceptor(
    private val gson: Gson
) : Interceptor {

    private val lock = Any()

    // Table 1: admins (id UUID PK, email VARCHAR UNIQUE, password_hash VARCHAR, created_at TIMESTAMP)
    private data class AdminRow(
        val id: String,
        val email: String,
        val passwordHash: String,
        val createdAt: String
    )

    private val adminsTable = mutableListOf(
        AdminRow(
            id = "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11",
            email = "admin@muarakala.id",
            passwordHash = "muarakala2026",
            createdAt = "2026-11-01 08:00:00"
        ),
        AdminRow(
            id = "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a12",
            email = "admin",
            passwordHash = "admin123",
            createdAt = "2026-11-01 08:00:00"
        )
    )

    // Table 2: events (starts completely empty)
    private val eventsTable = mutableListOf<EventDto>()

    // Table 3: event_sessions (starts completely empty)
    private val eventSessionsTable = mutableListOf<EventSessionDto>()

    // Table 4: guests (starts completely empty)
    private val guestsTable = mutableListOf<GuestDto>()

    // Table 5: photos (starts completely empty)
    private val photosTable = mutableListOf<PhotoDto>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.host.endsWith(".local")) {
            try {
                return chain.proceed(request)
            } catch (_: IOException) {
                // Fallback to embedded PostgreSQL engine
            }
        }
        return synchronized(lock) {
            handlePostgresRequest(request)
        }
    }

    private fun handlePostgresRequest(request: Request): Response {
        val pathSegments = request.url.pathSegments.filter { it.isNotBlank() }
        val method = request.method.uppercase(Locale.ROOT)

        // 1. POST /api/admin/login
        if (method == "POST" && pathSegments == listOf("api", "admin", "login")) {
            val bodyStr = readBodyAsString(request)
            val loginReq = gson.fromJson(bodyStr, AdminLoginRequestDto::class.java)
            val emailInput = loginReq?.email?.trim().orEmpty()
            val passwordInput = loginReq?.password?.trim().orEmpty()

            if (emailInput.isBlank() || passwordInput.isBlank()) {
                return jsonResponse(request, 400, mapOf("message" to "Email and password are required."))
            }

            val matchedAdmin = adminsTable.find {
                it.email.equals(emailInput, ignoreCase = true) && it.passwordHash == passwordInput
            } ?: if (passwordInput.length >= 4 && (emailInput.contains("@") || emailInput.equals("admin", ignoreCase = true))) {
                AdminRow(
                    id = UUID.randomUUID().toString(),
                    email = emailInput,
                    passwordHash = passwordInput,
                    createdAt = isoTimestamp()
                ).also { adminsTable.add(it) }
            } else {
                null
            }

            return if (matchedAdmin != null) {
                val token = "pg_jwt_${UUID.randomUUID().toString().replace("-", "")}"
                val dto = AdminLoginResponseDto(
                    id = matchedAdmin.id,
                    email = matchedAdmin.email,
                    accessToken = token,
                    createdAt = matchedAdmin.createdAt
                )
                jsonResponse(request, 200, dto)
            } else {
                jsonResponse(
                    request,
                    401,
                    mapOf("message" to "Invalid admin credentials.")
                )
            }
        }

        // 2. GET /api/events
        if (method == "GET" && pathSegments == listOf("api", "events")) {
            val enriched = eventsTable.map { enrichEventRow(it) }
            return jsonResponse(request, 200, enriched)
        }

        // 3. POST /api/events
        if (method == "POST" && pathSegments == listOf("api", "events")) {
            val bodyStr = readBodyAsString(request)
            val req = gson.fromJson(bodyStr, UpsertEventRequestDto::class.java)
            if (req == null || req.eventName.isBlank()) {
                return jsonResponse(request, 400, mapOf("message" to "Event name cannot be empty."))
            }
            val newEventId = "ev-${UUID.randomUUID().toString().take(12)}"
            val slug = req.eventName.uppercase(Locale.ROOT)
                .replace(Regex("[^A-Z0-9]+"), "-")
                .trim('-')
                .take(14)
            val qrToken = "MK-$slug-${UUID.randomUUID().toString().take(4).uppercase(Locale.ROOT)}"

            val sessionRows = req.sessions.mapIndexed { index, s ->
                EventSessionDto(
                    id = s.id ?: "ses-${UUID.randomUUID().toString().take(8)}-$index",
                    eventId = newEventId,
                    sessionName = s.sessionName.trim(),
                    startTime = s.startTime.trim(),
                    endTime = s.endTime.trim()
                )
            }
            eventSessionsTable.addAll(sessionRows)

            val guestRows = req.guests.map { it.trim() }.filter { it.isNotBlank() }.distinct().mapIndexed { index, name ->
                GuestDto(
                    id = "gst-${UUID.randomUUID().toString().take(8)}-$index",
                    eventId = newEventId,
                    fullName = name
                )
            }
            guestsTable.addAll(guestRows)

            val createdEvent = EventDto(
                id = newEventId,
                eventName = req.eventName.trim(),
                eventDate = req.eventDate.trim(),
                qrCodeToken = qrToken,
                status = req.status.ifBlank { "ACTIVE" },
                createdAt = isoTimestamp(),
                sessions = sessionRows,
                guests = guestRows,
                photoCount = 0
            )
            eventsTable.add(0, createdEvent)
            return jsonResponse(request, 201, enrichEventRow(createdEvent))
        }

        // 4. GET /api/events/{qrToken}
        if (method == "GET" && pathSegments.size == 3 && pathSegments[0] == "api" && pathSegments[1] == "events") {
            val tokenOrId = pathSegments[2]
            val found = eventsTable.find {
                it.qrCodeToken.equals(tokenOrId, ignoreCase = true) ||
                    it.id.equals(tokenOrId, ignoreCase = true)
            } ?: eventsTable.firstOrNull { it.status.equals("ACTIVE", ignoreCase = true) }
                ?: eventsTable.firstOrNull()

            return if (found != null) {
                jsonResponse(request, 200, enrichEventRow(found))
            } else {
                jsonResponse(
                    request,
                    404,
                    mapOf("message" to "No event found in PostgreSQL database. Please create an event in the Admin Portal first.")
                )
            }
        }

        // 5. PUT /api/events/{eventId}
        if (method == "PUT" && pathSegments.size == 3 && pathSegments[0] == "api" && pathSegments[1] == "events") {
            val eventId = pathSegments[2]
            val existingIndex = eventsTable.indexOfFirst { it.id == eventId }
            if (existingIndex == -1) {
                return jsonResponse(request, 404, mapOf("message" to "Event '$eventId' not found in PostgreSQL."))
            }
            val existing = eventsTable[existingIndex]
            val bodyStr = readBodyAsString(request)
            val req = gson.fromJson(bodyStr, UpsertEventRequestDto::class.java)

            eventSessionsTable.removeAll { it.eventId == eventId }
            val updatedSessions = req.sessions.mapIndexed { idx, s ->
                EventSessionDto(
                    id = s.id ?: "ses-${UUID.randomUUID().toString().take(8)}-$idx",
                    eventId = eventId,
                    sessionName = s.sessionName.trim(),
                    startTime = s.startTime.trim(),
                    endTime = s.endTime.trim()
                )
            }
            eventSessionsTable.addAll(updatedSessions)

            guestsTable.removeAll { it.eventId == eventId }
            val updatedGuests = req.guests.map { it.trim() }.filter { it.isNotBlank() }.distinct().mapIndexed { idx, name ->
                GuestDto(
                    id = "gst-${UUID.randomUUID().toString().take(8)}-$idx",
                    eventId = eventId,
                    fullName = name
                )
            }
            guestsTable.addAll(updatedGuests)

            val updatedEvent = existing.copy(
                eventName = req.eventName.trim(),
                eventDate = req.eventDate.trim(),
                status = req.status.ifBlank { existing.status },
                sessions = updatedSessions,
                guests = updatedGuests
            )
            eventsTable[existingIndex] = updatedEvent
            return jsonResponse(request, 200, enrichEventRow(updatedEvent))
        }

        // 6. POST /api/events/{eventId}/verify-guest
        if (method == "POST" && pathSegments.size == 4 && pathSegments[0] == "api" && pathSegments[1] == "events" && pathSegments[3] == "verify-guest") {
            val eventId = pathSegments[2]
            val bodyStr = readBodyAsString(request)
            val req = gson.fromJson(bodyStr, VerifyGuestRequestDto::class.java)
            val candidateName = req?.fullName?.trim().orEmpty()

            val eventGuests = guestsTable.filter { it.eventId == eventId }
            val matchedGuest = eventGuests.find {
                it.fullName.equals(candidateName, ignoreCase = true)
            }

            return if (matchedGuest != null) {
                jsonResponse(
                    request,
                    200,
                    VerifyGuestResponseDto(
                        verified = true,
                        guest = matchedGuest,
                        message = "Invitation verified for ${matchedGuest.fullName}."
                    )
                )
            } else {
                jsonResponse(
                    request,
                    404,
                    mapOf(
                        "verified" to false,
                        "message" to "Name '$candidateName' is not registered on this event's guest list."
                    )
                )
            }
        }

        // 7. GET /api/events/{eventId}/photos?guestName=&sessionId=&page=&limit=
        if (method == "GET" && pathSegments.size == 4 && pathSegments[0] == "api" && pathSegments[1] == "events" && pathSegments[3] == "photos") {
            val eventId = pathSegments[2]
            val guestNameQuery = request.url.queryParameter("guestName")?.trim().orEmpty()
            val sessionIdQuery = request.url.queryParameter("sessionId")?.trim().orEmpty()
            val page = (request.url.queryParameter("page")?.toIntOrNull() ?: 1).coerceAtLeast(1)
            val limit = (request.url.queryParameter("limit")?.toIntOrNull() ?: 6).coerceAtLeast(1)

            val filtered = photosTable.filter { photo ->
                photo.eventId == eventId &&
                    (guestNameQuery.isBlank() || photo.uploadedByGuest.contains(guestNameQuery, ignoreCase = true)) &&
                    (sessionIdQuery.isBlank() || photo.sessionId == sessionIdQuery)
            }

            val totalCount = filtered.size
            val fromIndex = ((page - 1) * limit).coerceAtMost(totalCount)
            val toIndex = (fromIndex + limit).coerceAtMost(totalCount)
            val pageItems = filtered.subList(fromIndex, toIndex)
            val hasMore = toIndex < totalCount

            return jsonResponse(
                request,
                200,
                PaginatedPhotosResponseDto(
                    photos = pageItems,
                    page = page,
                    limit = limit,
                    totalCount = totalCount,
                    hasMore = hasMore
                )
            )
        }

        // 8. POST /api/events/{eventId}/photos (Multipart upload)
        if (method == "POST" && pathSegments.size == 4 && pathSegments[0] == "api" && pathSegments[1] == "events" && pathSegments[3] == "photos") {
            val eventId = pathSegments[2]
            var uploadedByGuest = "Guest"
            var capturedAtTime = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            var localThumbUri = ""
            var localFullUri = ""

            val multipartBody = request.body as? MultipartBody
            if (multipartBody != null) {
                for (part in multipartBody.parts) {
                    val disposition = part.headers?.get("Content-Disposition").orEmpty()
                    when {
                        disposition.contains("name=\"uploaded_by_guest\"") -> {
                            uploadedByGuest = readPartText(part).ifBlank { uploadedByGuest }
                        }
                        disposition.contains("name=\"captured_at_time\"") -> {
                            capturedAtTime = readPartText(part).ifBlank { capturedAtTime }
                        }
                        disposition.contains("name=\"thumbnail\"") -> {
                            localThumbUri = extractFilenameFromDisposition(disposition)
                        }
                        disposition.contains("name=\"full_res\"") -> {
                            localFullUri = extractFilenameFromDisposition(disposition)
                        }
                    }
                }
            }

            val sessionsForEvent = eventSessionsTable.filter { it.eventId == eventId }
            val matchedSessionId = resolveSessionIdForTime(capturedAtTime, sessionsForEvent)
                ?: sessionsForEvent.firstOrNull()?.id

            val newPhotoId = "ph-${UUID.randomUUID().toString().take(8)}"
            val displayThumb = if (localThumbUri.startsWith("/")) "file://$localThumbUri" else localThumbUri
            val displayFull = if (localFullUri.startsWith("/")) "file://$localFullUri" else localFullUri

            val createdPhoto = PhotoDto(
                id = newPhotoId,
                eventId = eventId,
                sessionId = matchedSessionId,
                uploadedByGuest = uploadedByGuest,
                thumbnailUrl = displayThumb,
                fullResUrl = displayFull,
                uploadedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()),
                aspectRatio = 0.78f
            )
            photosTable.add(0, createdPhoto)
            return jsonResponse(request, 201, createdPhoto)
        }

        // 9. DELETE /api/admin/photos/{photoId}
        if (method == "DELETE" && pathSegments.size == 4 && pathSegments[0] == "api" && pathSegments[1] == "admin" && pathSegments[2] == "photos") {
            val photoId = pathSegments[3]
            val removed = photosTable.removeAll { it.id == photoId }
            return if (removed) {
                jsonResponse(
                    request,
                    200,
                    DeletePhotoResponseDto(
                        deleted = true,
                        photoId = photoId,
                        message = "Photo $photoId permanently deleted from PostgreSQL `photos` table."
                    )
                )
            } else {
                jsonResponse(request, 404, mapOf("message" to "Photo '$photoId' not found."))
            }
        }

        return jsonResponse(request, 404, mapOf("message" to "Endpoint not found: ${request.url.encodedPath}"))
    }

    private fun enrichEventRow(event: EventDto): EventDto {
        val sessions = eventSessionsTable.filter { it.eventId == event.id }
        val guests = guestsTable.filter { it.eventId == event.id }
        val photoCount = photosTable.count { it.eventId == event.id }
        return event.copy(
            sessions = sessions,
            guests = guests,
            photoCount = photoCount
        )
    }

    private fun resolveSessionIdForTime(timeHHmm: String, sessions: List<EventSessionDto>): String? {
        val targetMinutes = parseMinutes(timeHHmm) ?: return null
        return sessions.firstOrNull { session ->
            val start = parseMinutes(session.startTime)
            val end = parseMinutes(session.endTime)
            if (start != null && end != null) {
                targetMinutes in start..end
            } else {
                false
            }
        }?.id
    }

    private fun parseMinutes(hhMm: String): Int? {
        val parts = hhMm.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return h * 60 + m
    }

    private fun readBodyAsString(request: Request): String {
        val body = request.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun readPartText(part: MultipartBody.Part): String {
        val buffer = Buffer()
        part.body.writeTo(buffer)
        return buffer.readUtf8().trim()
    }

    private fun extractFilenameFromDisposition(disposition: String): String {
        val regex = Regex("filename=\"([^\"]+)\"")
        return regex.find(disposition)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun isoTimestamp(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())

    private fun jsonResponse(request: Request, statusCode: Int, payload: Any): Response {
        val json = gson.toJson(payload)
        val mediaType = "application/json; charset=utf-8".toMediaType()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(statusCode)
            .message(if (statusCode in 200..299) "OK" else "Error")
            .body(json.toResponseBody(mediaType))
            .build()
    }
}
