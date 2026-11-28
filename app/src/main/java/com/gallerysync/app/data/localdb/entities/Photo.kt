package com.gallerysync.app.data.localdb.entities

import android.os.Parcelable
import androidx.annotation.Keep
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import kotlinx.parcelize.Parcelize

@Keep
@Parcelize
@Entity(
    tableName = "photos",
    indices = [
        Index(value = ["remoteId"]),
        Index(value = ["pathUri"], unique = true),
        Index(value = ["contentHash"]),
        Index(value = ["uploadStatus"])
    ]
)
data class Photo(
    @PrimaryKey val localId: String,
    @ColumnInfo val remoteId: String? = null,
    @ColumnInfo val photoType: String,
    @ColumnInfo val pathUri: String,
    @ColumnInfo val contentHash: String? = null,
    @ColumnInfo val uploadStatus: String = STATUS_NONE,
    @ColumnInfo val deviceId: String? = null,
    @ColumnInfo val lastUploadAttempt: Long? = null,
    @ColumnInfo val uploadRetryCount: Int = 0,
    @ColumnInfo val previewRemoteId: String? = null,
    @ColumnInfo(defaultValue = "IMAGE") val mediaType: String = "IMAGE",
    @ColumnInfo val width: Int? = null,
    @ColumnInfo val height: Int? = null,
    @ColumnInfo val duration: Long? = null
) : Parcelable {

    val isHolding: Boolean get() = uploadStatus == STATUS_HOLDING
    val isUploaded: Boolean get() = remoteId != null || uploadStatus == STATUS_DONE
    val isPending: Boolean get() = uploadStatus in listOf(STATUS_NONE, STATUS_FAILED) && remoteId == null
    val isVideoMedia: Boolean
        get() = mediaType.equals("VIDEO", ignoreCase = true) ||
            photoType.lowercase() in listOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v") ||
            listOf(".mp4", ".mkv", ".mov", ".webm", ".3gp", ".avi", ".m4v").any { pathUri.endsWith(it, ignoreCase = true) } ||
            remoteId?.startsWith("CHUNKED_") == true

    companion object {
        const val STATUS_NONE = "NONE"
        const val STATUS_HOLDING = "HOLDING"
        const val STATUS_UPLOADING = "UPLOADING"
        const val STATUS_DONE = "DONE"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_EXCEEDS_LIMIT = "EXCEEDS_LIMIT"
        const val STATUS_SOURCE_MISSING = "SOURCE_MISSING"

        @JvmStatic
        @JsonCreator
        fun create(
            @JsonProperty("localId") localId: String,
            @JsonProperty("remoteId") remoteId: String? = null,
            @JsonProperty("photoType") photoType: String,
            @JsonProperty("pathUri") pathUri: String,
            @JsonProperty("contentHash") contentHash: String? = null,
            @JsonProperty("uploadStatus") uploadStatus: String = STATUS_NONE,
            @JsonProperty("deviceId") deviceId: String? = null,
            @JsonProperty("lastUploadAttempt") lastUploadAttempt: Long? = null,
            @JsonProperty("uploadRetryCount") uploadRetryCount: Int = 0,
            @JsonProperty("previewRemoteId") previewRemoteId: String? = null,
            @JsonProperty("mediaType") mediaType: String = "IMAGE",
            @JsonProperty("width") width: Int? = null,
            @JsonProperty("height") height: Int? = null,
            @JsonProperty("duration") duration: Long? = null
        ): Photo = Photo(
            localId, remoteId, photoType, pathUri, contentHash, uploadStatus, deviceId,
            lastUploadAttempt, uploadRetryCount, previewRemoteId, mediaType, width, height, duration
        )
    }

    fun toRemotePhoto(): RemotePhoto {
        return RemotePhoto(
            remoteId = remoteId.toString(),
            photoType = photoType,
            fileName = pathUri.substringAfterLast('/'),
            fileSize = null,
            uploadedAt = System.currentTimeMillis(),
            thumbnailCached = false,
            localId = localId,
            contentHash = contentHash,
            uploadedByDevice = deviceId,
            previewRemoteId = previewRemoteId,
            mediaType = mediaType,
            width = width,
            height = height,
            duration = duration
        )
    }
}
