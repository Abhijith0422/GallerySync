package com.gallerysync.app.player.datasource

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Media3 [DataSource] implementation that presents multiple remote Telegram chunks
 * as a continuous, seekable virtual file for progressive video playback in ExoPlayer.
 *
 * Features:
 * - On-demand chunk streaming: Only active and upcoming chunks are fetched.
 * - Sliding-window caching via [StreamingChunkCache].
 * - Random-access seek support: Maps any byte position to its corresponding chunk and intra-chunk offset.
 * - Seamless chunk boundary crossing: Transitions between sequential chunks without stalling audio/video decoders.
 * - Proactive prefetching: Initiates prefetching of Chunk (k+1) when Chunk k is partially read.
 */
class TelegramChunkedDataSource(
    private val chunkCache: StreamingChunkCache,
    private val mediaId: String,
    private val chunks: List<StreamingChunkInfo>,
    private val totalSizeBytes: Long,
    private val botToken: String
) : BaseDataSource(/* isNetwork = */ true) {

    private var currentDataSpec: DataSpec? = null
    private var currentPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    private var activeChunkIndex: Int = -1
    private var activeChunkFile: File? = null
    private var activeRaf: RandomAccessFile? = null
    private var lastPrefetchedChunkIndex: Int = -1

    init {
        require(chunks.isNotEmpty()) { "Chunks list must not be empty" }
        require(totalSizeBytes > 0L) { "totalSizeBytes must be positive" }
    }

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentDataSpec = dataSpec
        currentPosition = dataSpec.position
        Log.i(TAG, "open() called: pos=${dataSpec.position}, length=${dataSpec.length}, totalSize=$totalSizeBytes")

        if (currentPosition > totalSizeBytes) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            totalSizeBytes - currentPosition
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L || currentPosition >= totalSizeBytes) {
            return C.RESULT_END_OF_INPUT
        }

        val chunk = findChunkForPosition(currentPosition)
            ?: return C.RESULT_END_OF_INPUT

        ensureChunkOpen(chunk)

        val raf = activeRaf ?: throw IOException("Chunk RandomAccessFile is null")
        val intraChunkOffset = currentPosition - chunk.startOffset
        raf.seek(intraChunkOffset)

        val bytesAvailableInChunk = chunk.endOffsetExclusive - currentPosition
        val bytesToRead = minOf(length.toLong(), bytesAvailableInChunk, bytesRemaining).toInt()

        val bytesRead = raf.read(buffer, offset, bytesToRead)
        if (bytesRead == -1) {
            if (currentPosition < chunk.endOffsetExclusive) {
                throw EOFException("Premature EOF reading chunk ${chunk.index} at position $currentPosition (expected to read up to ${chunk.endOffsetExclusive})")
            }
            return C.RESULT_END_OF_INPUT
        }

        currentPosition += bytesRead
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= bytesRead
        }

        bytesTransferred(bytesRead)

        // Trigger prefetch for the next chunk when passing 40% of current chunk
        if (chunk.index + 1 < chunks.size && chunk.index != lastPrefetchedChunkIndex) {
            val chunkMidpoint = chunk.startOffset + (chunk.sizeBytes * 2 / 5)
            if (currentPosition >= chunkMidpoint) {
                lastPrefetchedChunkIndex = chunk.index
                val nextChunk = chunks[chunk.index + 1]
                chunkCache.prefetchChunk(mediaId, nextChunk, botToken)
            }
        }

        return bytesRead
    }

    private fun findChunkForPosition(position: Long): StreamingChunkInfo? {
        return chunks.find { position >= it.startOffset && position < it.endOffsetExclusive }
            ?: chunks.lastOrNull()?.takeIf { position == totalSizeBytes && it.sizeBytes > 0 }
    }

    private fun ensureChunkOpen(chunk: StreamingChunkInfo) {
        if (activeChunkIndex == chunk.index && activeRaf != null) {
            return
        }

        closeCurrentRaf()

        Log.i(TAG, "ensureChunkOpen: chunk=${chunk.index}, fileId=${chunk.telegramFileId}, size=${chunk.sizeBytes}")
        val file = chunkCache.getOrFetchChunkFile(mediaId, chunk, botToken)
        Log.i(TAG, "Chunk file ready: ${file.name}, length=${file.length()}")
        activeChunkFile = file
        activeRaf = RandomAccessFile(file, "r")
        activeChunkIndex = chunk.index
    }

    private fun closeCurrentRaf() {
        try {
            activeRaf?.close()
        } catch (_: Exception) {
        }
        activeRaf = null
        activeChunkFile = null
        activeChunkIndex = -1
    }

    override fun getUri(): Uri? = currentDataSpec?.uri

    override fun close() {
        closeCurrentRaf()
        if (opened) {
            opened = false
            transferEnded()
        }
        currentDataSpec = null
    }

    /**
     * Factory producing [TelegramChunkedDataSource] instances for Media3 media sources.
     */
    class Factory(
        private val chunkCache: StreamingChunkCache,
        private val mediaId: String,
        private val chunks: List<StreamingChunkInfo>,
        private val totalSizeBytes: Long,
        private val botToken: String
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return TelegramChunkedDataSource(chunkCache, mediaId, chunks, totalSizeBytes, botToken)
        }
    }

    companion object {
        private const val TAG = "TelegramChunkedDS"
    }
}
