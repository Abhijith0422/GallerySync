package com.gallerysync.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.gallerysync.app.player.datasource.StreamingChunkCache
import com.gallerysync.app.player.datasource.StreamingChunkInfo
import com.gallerysync.app.player.datasource.TelegramChunkedDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramChunkedDataSourceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var cacheDir: File
    private lateinit var chunkCache: StreamingChunkCache

    @Before
    fun setUp() {
        cacheDir = tempFolder.newFolder("stream_cache")
        chunkCache = StreamingChunkCache(cacheDir, maxCachedChunks = 5)
    }

    private fun createSyntheticChunkFile(mediaId: String, chunkIndex: Int, data: ByteArray) {
        val safeMediaId = mediaId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = File(cacheDir, "${safeMediaId}_chunk_$chunkIndex.bin")
        file.writeBytes(data)
    }

    @Test
    fun testSequentialReadAcrossChunkBoundaries() {
        val mediaId = "test_media_1"
        // 3 chunks of 100 bytes each = 300 total bytes
        val chunk0Data = ByteArray(100) { it.toByte() }
        val chunk1Data = ByteArray(100) { (100 + it).toByte() }
        val chunk2Data = ByteArray(100) { (200 + it).toByte() }

        createSyntheticChunkFile(mediaId, 0, chunk0Data)
        createSyntheticChunkFile(mediaId, 1, chunk1Data)
        createSyntheticChunkFile(mediaId, 2, chunk2Data)

        val chunks = listOf(
            StreamingChunkInfo(0, 0L, 100L, 100L, "fid_0"),
            StreamingChunkInfo(1, 100L, 200L, 100L, "fid_1"),
            StreamingChunkInfo(2, 200L, 300L, 100L, "fid_2")
        )

        val dataSource = TelegramChunkedDataSource(
            chunkCache = chunkCache,
            mediaId = mediaId,
            chunks = chunks,
            totalSizeBytes = 300L,
            botToken = "dummy_token"
        )

        val uri = Uri.parse("gallerysync-stream://chunked/$mediaId?size=300")
        val dataSpec = DataSpec(uri)
        val length = dataSource.open(dataSpec)
        assertEquals(300L, length)

        // Read all 300 bytes into a buffer using 64-byte chunks
        val fullReadBuffer = ByteArray(300)
        var totalBytesRead = 0
        val buffer = ByteArray(64)

        while (totalBytesRead < 300) {
            val toRead = minOf(buffer.size, 300 - totalBytesRead)
            val bytesRead = dataSource.read(buffer, 0, toRead)
            if (bytesRead == C.RESULT_END_OF_INPUT) break
            System.arraycopy(buffer, 0, fullReadBuffer, totalBytesRead, bytesRead)
            totalBytesRead += bytesRead
        }

        assertEquals(300, totalBytesRead)

        // Verify content integrity across boundary transitions
        for (i in 0 until 300) {
            assertEquals("Byte at position $i mismatch", i.toByte(), fullReadBuffer[i])
        }

        // Subsequent read should return END_OF_INPUT
        val endCheck = dataSource.read(buffer, 0, buffer.size)
        assertEquals(C.RESULT_END_OF_INPUT, endCheck)

        dataSource.close()
    }

    @Test
    fun testRandomAccessSeekingToTargetChunk() {
        val mediaId = "test_media_seek"
        val chunk0Data = ByteArray(100) { 10 }
        val chunk1Data = ByteArray(100) { 20 }
        val chunk2Data = ByteArray(100) { 30 }

        createSyntheticChunkFile(mediaId, 0, chunk0Data)
        createSyntheticChunkFile(mediaId, 1, chunk1Data)
        createSyntheticChunkFile(mediaId, 2, chunk2Data)

        val chunks = listOf(
            StreamingChunkInfo(0, 0L, 100L, 100L, "fid_0"),
            StreamingChunkInfo(1, 100L, 200L, 100L, "fid_1"),
            StreamingChunkInfo(2, 200L, 300L, 100L, "fid_2")
        )

        val dataSource = TelegramChunkedDataSource(
            chunkCache = chunkCache,
            mediaId = mediaId,
            chunks = chunks,
            totalSizeBytes = 300L,
            botToken = "dummy_token"
        )

        val uri = Uri.parse("gallerysync-stream://chunked/$mediaId?size=300")

        // Seek directly to position 250 in chunk 2
        val seekSpec = DataSpec(uri, 250L, 50L)
        val remaining = dataSource.open(seekSpec)
        assertEquals(50L, remaining)

        val buffer = ByteArray(50)
        val bytesRead = dataSource.read(buffer, 0, 50)
        assertEquals(50, bytesRead)
        // All bytes in chunk 2 are 30
        for (b in buffer) {
            assertEquals(30.toByte(), b)
        }

        dataSource.close()

        // Seek backward to position 15 in chunk 0
        val backSeekSpec = DataSpec(uri, 15L, 10L)
        val remainingBack = dataSource.open(backSeekSpec)
        assertEquals(10L, remainingBack)

        val backBuffer = ByteArray(10)
        val backRead = dataSource.read(backBuffer, 0, 10)
        assertEquals(10, backRead)
        for (b in backBuffer) {
            assertEquals(10.toByte(), b)
        }

        dataSource.close()
    }

    @Test
    fun testSeekOutOfBoundsThrowsException() {
        val mediaId = "test_oob"
        createSyntheticChunkFile(mediaId, 0, ByteArray(50))

        val chunks = listOf(
            StreamingChunkInfo(0, 0L, 50L, 50L, "fid_0")
        )

        val dataSource = TelegramChunkedDataSource(
            chunkCache = chunkCache,
            mediaId = mediaId,
            chunks = chunks,
            totalSizeBytes = 50L,
            botToken = "dummy_token"
        )

        val uri = Uri.parse("gallerysync-stream://chunked/$mediaId?size=50")
        val outOfBoundsSpec = DataSpec(uri, 100L, C.LENGTH_UNSET.toLong())

        try {
            dataSource.open(outOfBoundsSpec)
            fail("Expected DataSourceException when opening out-of-bounds position")
        } catch (_: DataSourceException) {
            // Expected
        }

        dataSource.close()
    }

    @Test
    fun testSingleChunkStreaming() {
        val mediaId = "single_remote"
        val payload = "Hello ExoPlayer Cloud Streaming".toByteArray()
        createSyntheticChunkFile(mediaId, 0, payload)

        val chunks = listOf(
            StreamingChunkInfo(0, 0L, payload.size.toLong(), payload.size.toLong(), "fid_single")
        )

        val dataSource = TelegramChunkedDataSource(
            chunkCache = chunkCache,
            mediaId = mediaId,
            chunks = chunks,
            totalSizeBytes = payload.size.toLong(),
            botToken = "dummy_token"
        )

        val uri = Uri.parse("gallerysync-stream://single/$mediaId?size=${payload.size}")
        dataSource.open(DataSpec(uri))

        val readBuf = ByteArray(payload.size)
        val count = dataSource.read(readBuf, 0, readBuf.size)
        assertEquals(payload.size, count)
        assertArrayEquals(payload, readBuf)

        dataSource.close()
    }

    @Test
    fun testLocalMediaUriValidatorWithStreamingUri() {
        val streamUri = Uri.parse("gallerysync-stream://chunked/video_123?size=5000000")
        val localContentUri = Uri.parse("content://media/external/video/media/456")
        val localFileUri = Uri.parse("file:///data/user/0/com.gallerysync.app/cache/video.mp4")
        val remoteHttpUri = Uri.parse("https://api.telegram.org/file/bot/video.mp4")

        // Streaming scheme validation
        assertTrue(LocalMediaUriValidator.isStreamingMediaUri(streamUri))
        assertTrue(LocalMediaUriValidator.isStreamingMediaUri(streamUri.toString()))
        assertFalse(LocalMediaUriValidator.isStreamingMediaUri(localContentUri))
        assertFalse(LocalMediaUriValidator.isStreamingMediaUri(remoteHttpUri))

        // Backward compatibility: isLocalMediaUri must NOT accept gallerysync-stream
        assertFalse(LocalMediaUriValidator.isLocalMediaUri(streamUri))
        assertTrue(LocalMediaUriValidator.isLocalMediaUri(localContentUri))
        assertTrue(LocalMediaUriValidator.isLocalMediaUri(localFileUri))

        // isPlaybackUri must accept both local content/file and streaming URIs
        assertTrue(LocalMediaUriValidator.isPlaybackUri(streamUri))
        assertTrue(LocalMediaUriValidator.isPlaybackUri(localContentUri))
        assertTrue(LocalMediaUriValidator.isPlaybackUri(localFileUri))
        assertFalse(LocalMediaUriValidator.isPlaybackUri(remoteHttpUri))

        // requirePlaybackUri
        val validStream = LocalMediaUriValidator.requirePlaybackUri(streamUri)
        assertEquals(streamUri, validStream)

        try {
            LocalMediaUriValidator.requirePlaybackUri(remoteHttpUri)
            fail("Expected IllegalArgumentException for remote http URI")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
