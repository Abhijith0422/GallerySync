package com.gallerysync.app.player.datasource

import android.content.Context
import android.net.Uri
import android.util.Log
import com.gallerysync.app.api.TelegramCatalogApi
import com.gallerysync.app.data.localdb.DbHolder
import com.gallerysync.app.data.localdb.entities.ChunkedBackup
import com.gallerysync.app.data.localdb.entities.Photo
import com.gallerysync.app.data.localdb.entities.RemotePhoto
import com.gallerysync.app.data.restoration.RestorationConfiguration
import com.gallerysync.app.data.restoration.VideoRestorationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves streaming metadata ([StreamingConfig]) for any cloud video.
 *
 * Supports both:
 * 1. Multi-chunk videos: Resolves chunk descriptors from Room DB or remote manifest.
 * 2. Single-file remote videos (< 20 MB): Resolves file size and fileId as a single chunk.
 */
object VideoStreamingResolver {

    private const val TAG = "VideoStreamingResolver"

    data class StreamingConfig(
        val mediaId: String,
        val totalSizeBytes: Long,
        val chunks: List<StreamingChunkInfo>,
        val streamUri: Uri
    )

    /**
     * Resolves the [StreamingConfig] for the given [photo] / [remotePhoto].
     * Returns `null` if the video metadata or chunks cannot be resolved.
     */
    suspend fun resolve(
        context: Context,
        photo: Photo,
        remotePhoto: RemotePhoto? = null,
        botToken: String
    ): StreamingConfig? = withContext(Dispatchers.IO) {
        val database = DbHolder.database
        val chunkedBackupDao = database.chunkedBackupDao()
        val remotePhotoDao = database.remotePhotoDao()

        val effectiveRemotePhoto = remotePhoto
            ?: photo.remoteId?.let { remotePhotoDao.getById(it) }
            ?: (if (photo.localId.isNotBlank()) remotePhotoDao.getByLocalId(photo.localId) else null)

        val candidateIds = listOfNotNull(
            photo.remoteId?.removePrefix("CHUNKED_")?.takeIf { it.isNotBlank() },
            photo.localId.takeIf { it.isNotBlank() },
            effectiveRemotePhoto?.localId?.takeIf { it.isNotBlank() },
            effectiveRemotePhoto?.remoteId?.takeIf { it.isNotBlank() }
        ).distinct()

        var chunkedBackup: ChunkedBackup? = null
        for (cid in candidateIds) {
            chunkedBackup = chunkedBackupDao.findMatchingBackup(cid)
            if (chunkedBackup != null) break
        }

        val isChunked = chunkedBackup != null ||
            photo.remoteId?.startsWith("CHUNKED_") == true ||
            effectiveRemotePhoto?.uploadType == "CHUNKED" ||
            ((effectiveRemotePhoto?.fileSize ?: 0L) > RestorationConfiguration.MAX_HOSTED_TELEGRAM_DOWNLOAD_BYTES)

        val mediaId = chunkedBackup?.backupId
            ?: photo.remoteId?.removePrefix("CHUNKED_")
            ?: effectiveRemotePhoto?.remoteId
            ?: photo.localId.takeIf { it.isNotBlank() }
            ?: "stream_${System.currentTimeMillis()}"

        if (isChunked) {
            val actualBackupId = chunkedBackup?.backupId ?: mediaId
            val manifest = try {
                VideoRestorationManager.defaultInstance.resolveManifest(
                    context = context,
                    backupId = actualBackupId,
                    botToken = botToken
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed resolving manifest for $actualBackupId: ${e.message}")
                null
            }

            if (manifest != null && manifest.chunks.isNotEmpty()) {
                val chunks = manifest.chunks.sortedBy { it.index }.map {
                    StreamingChunkInfo(
                        index = it.index,
                        startOffset = it.startOffset,
                        endOffsetExclusive = it.endOffsetExclusive,
                        sizeBytes = it.sizeBytes,
                        telegramFileId = it.telegramFileId,
                        sha256 = it.sha256
                    )
                }
                val totalSize = manifest.media.sizeBytes
                val uri = Uri.parse("gallerysync-stream://chunked/$mediaId?size=$totalSize")
                Log.i(TAG, "Resolved chunked streaming config for $mediaId: ${chunks.size} chunks, $totalSize bytes")
                return@withContext StreamingConfig(mediaId, totalSize, chunks, uri)
            }
        }

        // Single remote file (< 20 MB)
        val fileId = photo.remoteId ?: effectiveRemotePhoto?.remoteId
        if (!fileId.isNullOrBlank()) {
            var size = effectiveRemotePhoto?.fileSize ?: 0L
            if (size <= 0L) {
                try {
                    val fileInfo = TelegramCatalogApi.defaultInstance.getFile(botToken, fileId)
                    size = fileInfo.getOrNull()?.fileSize ?: 0L
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to query Telegram file size for $fileId: ${e.message}")
                }
            }

            if (size > 0L) {
                val chunk = StreamingChunkInfo(
                    index = 0,
                    startOffset = 0L,
                    endOffsetExclusive = size,
                    sizeBytes = size,
                    telegramFileId = fileId
                )
                val uri = Uri.parse("gallerysync-stream://single/$mediaId?size=$size")
                Log.i(TAG, "Resolved single-file streaming config for $mediaId: $size bytes")
                return@withContext StreamingConfig(mediaId, size, listOf(chunk), uri)
            }
        }

        Log.w(TAG, "Could not resolve streaming config for photo localId=${photo.localId}, remoteId=${photo.remoteId}")
        null
    }
}
