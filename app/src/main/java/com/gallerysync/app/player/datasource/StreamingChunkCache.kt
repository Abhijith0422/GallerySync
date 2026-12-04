package com.gallerysync.app.player.datasource

import android.content.Context
import android.util.Log
import com.gallerysync.app.data.restoration.TelegramDownloadResult
import com.gallerysync.app.data.restoration.TelegramFileDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/**
 * Bounded sliding-window chunk cache for ExoPlayer video streaming.
 *
 * Enforces a small local footprint in [cacheDir] (max 2-3 chunks, ~40-60 MB).
 * Provides thread-safe synchronous retrieval for ExoPlayer's loader thread
 * and asynchronous background prefetching for seamless playback across chunk boundaries.
 */
class StreamingChunkCache(
    val cacheDir: File,
    private val downloader: TelegramFileDownloader = TelegramFileDownloader.defaultInstance,
    private val maxCachedChunks: Int = 3
) {
    private val mutex = Mutex()
    private val accessOrder = LinkedHashMap<String, Long>()
    private val downloadingJobs = mutableMapOf<String, Job>()
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    init {
        cacheDir.mkdirs()
    }

    private fun getChunkKey(mediaId: String, chunkIndex: Int): String {
        val safeMediaId = mediaId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return "${safeMediaId}_chunk_$chunkIndex"
    }

    private fun getChunkFile(mediaId: String, chunkIndex: Int): File {
        return File(cacheDir, "${getChunkKey(mediaId, chunkIndex)}.bin")
    }

    /**
     * Synchronously returns the verified cached file for [chunk], downloading it if necessary.
     * Invoked from ExoPlayer's loader thread (background).
     */
    fun getOrFetchChunkFile(
        mediaId: String,
        chunk: StreamingChunkInfo,
        botToken: String
    ): File = runBlocking(Dispatchers.IO) {
        val key = getChunkKey(mediaId, chunk.index)
        val file = getChunkFile(mediaId, chunk.index)

        mutex.withLock {
            if (file.exists() && file.length() == chunk.sizeBytes) {
                accessOrder[key] = System.currentTimeMillis()
                return@runBlocking file
            }
        }

        downloadChunkInternal(mediaId, chunk, botToken, file, key)

        mutex.withLock {
            accessOrder[key] = System.currentTimeMillis()
            enforceCacheLimit(setOf(key))
        }

        if (!file.exists() || file.length() != chunk.sizeBytes) {
            throw IOException("Failed to obtain chunk ${chunk.index} for media '$mediaId' (expected ${chunk.sizeBytes} bytes, got ${file.length()})")
        }

        file
    }

    /**
     * Asynchronously prefetches [chunk] in the background if not already cached.
     */
    fun prefetchChunk(
        mediaId: String,
        chunk: StreamingChunkInfo,
        botToken: String
    ) {
        val key = getChunkKey(mediaId, chunk.index)
        val file = getChunkFile(mediaId, chunk.index)

        if (file.exists() && file.length() == chunk.sizeBytes) {
            return
        }

        scope.launch {
            try {
                downloadChunkInternal(mediaId, chunk, botToken, file, key)
                mutex.withLock {
                    accessOrder[key] = System.currentTimeMillis()
                    enforceCacheLimit(setOf(key))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Prefetch failed for chunk ${chunk.index}: ${e.message}")
            }
        }
    }

    private suspend fun downloadChunkInternal(
        mediaId: String,
        chunk: StreamingChunkInfo,
        botToken: String,
        destinationFile: File,
        key: String
    ) {
        val existingJob = mutex.withLock { downloadingJobs[key] }
        if (existingJob != null && existingJob.isActive) {
            existingJob.join()
            return
        }

        val job = scope.launch {
            val result = downloader.downloadToFile(
                botToken = botToken,
                fileId = chunk.telegramFileId,
                destinationFile = destinationFile,
                expectedSizeBytes = chunk.sizeBytes,
                expectedSha256 = chunk.sha256.takeIf { it.isNotBlank() }
            )
            when (result) {
                is TelegramDownloadResult.Success -> {
                    Log.d(TAG, "Successfully downloaded streaming chunk ${chunk.index} (${result.bytesRead} bytes)")
                }
                else -> {
                    Log.e(TAG, "Failed downloading streaming chunk ${chunk.index}: $result")
                }
            }
        }

        mutex.withLock {
            downloadingJobs[key] = job
        }

        try {
            job.join()
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                mutex.withLock {
                    downloadingJobs.remove(key)
                }
            }
        }
    }

    private fun enforceCacheLimit(protectedKeys: Set<String>) {
        if (accessOrder.size <= maxCachedChunks) return

        val entries = accessOrder.entries.sortedBy { it.value }
        for ((k, _) in entries) {
            if (accessOrder.size <= maxCachedChunks) break
            if (k in protectedKeys) continue

            val file = File(cacheDir, "$k.bin")
            if (file.exists()) {
                file.delete()
                Log.d(TAG, "Evicted cached stream chunk: $k")
            }
            accessOrder.remove(k)
        }
    }

    /**
     * Clears cached stream files. If [mediaId] is specified, only that media's chunks are deleted.
     */
    fun clear(mediaId: String? = null) {
        scope.launch {
            mutex.withLock {
                if (mediaId == null) {
                    cacheDir.listFiles()?.forEach { it.delete() }
                    accessOrder.clear()
                } else {
                    val safeMediaId = mediaId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val prefix = "${safeMediaId}_chunk_"
                    val toRemove = accessOrder.keys.filter { it.startsWith(prefix) }
                    for (k in toRemove) {
                        File(cacheDir, "$k.bin").delete()
                        accessOrder.remove(k)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "StreamingChunkCache"

        @Volatile
        private var instance: StreamingChunkCache? = null

        fun getInstance(context: Context): StreamingChunkCache {
            return instance ?: synchronized(this) {
                instance ?: StreamingChunkCache(
                    File(context.applicationContext.cacheDir, "stream_cache")
                ).also { instance = it }
            }
        }
    }
}
