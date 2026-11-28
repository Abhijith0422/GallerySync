package com.gallerysync.app.player.datasource

/**
 * Metadata descriptor for an individual video chunk used during streaming playback.
 *
 * @property index 0-based chunk sequence index
 * @property startOffset Starting byte offset of this chunk in the virtual concatenated media file
 * @property endOffsetExclusive Ending byte offset (exclusive) in the virtual concatenated media file
 * @property sizeBytes Size of this chunk in bytes (endOffsetExclusive - startOffset)
 * @property telegramFileId Telegram bot API file_id for resolving and downloading this chunk
 * @property sha256 Optional SHA-256 integrity hash
 */
data class StreamingChunkInfo(
    val index: Int,
    val startOffset: Long,
    val endOffsetExclusive: Long,
    val sizeBytes: Long,
    val telegramFileId: String,
    val sha256: String = ""
)
