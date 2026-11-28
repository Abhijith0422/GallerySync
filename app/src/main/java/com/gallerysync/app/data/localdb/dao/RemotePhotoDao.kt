package com.gallerysync.app.data.localdb.dao

import androidx.annotation.Keep
import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gallerysync.app.data.localdb.entities.Photo
import com.gallerysync.app.data.localdb.entities.RemotePhoto
import kotlinx.coroutines.flow.Flow

data class TopicAlbumCount(
    @androidx.room.ColumnInfo(name = "topicName") val topicName: String,
    @androidx.room.ColumnInfo(name = "count") val count: Int
)

@Keep
@Dao
interface RemotePhotoDao {
    // Default queries now filter by ACTIVE status
    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' ORDER BY uploadedAt DESC")
    fun getAllPagingSource(): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' ORDER BY uploadedAt DESC")
    fun getAllFlow(): Flow<List<RemotePhoto>>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE'")
    suspend fun getAll(): List<RemotePhoto>

    // Unfiltered queries (for backup/migration purposes)
    @Query("SELECT * FROM remote_photos")
    suspend fun getAllIncludingDeleted(): List<RemotePhoto>

    @Query("SELECT COUNT(*) FROM remote_photos WHERE status = 'ACTIVE'")
    fun getTotalCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM remote_photos WHERE status = 'ACTIVE'")
    suspend fun getCount(): Int

    @Query("SELECT SUM(fileSize) FROM remote_photos WHERE status = 'ACTIVE'")
    fun getTotalSizeFlow(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(vararg remotePhotos: RemotePhoto)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIfNotExists(vararg remotePhotos: RemotePhoto)

    @Query("DELETE FROM remote_photos")
    suspend fun clearAll()

    @Query("DELETE FROM remote_photos WHERE remoteId IN (:remoteIds)")
    suspend fun deleteByRemoteIds(remoteIds: List<String>)

    @Query("DELETE FROM remote_photos WHERE remoteId = :remoteId")
    suspend fun delete(remoteId: String)

    @Query("DELETE FROM remote_photos WHERE uploadedAt < :timestamp")
    suspend fun deleteOlderThan(timestamp: Long)

    @Query("SELECT * FROM remote_photos WHERE remoteId = :remoteId")
    suspend fun getById(remoteId: String): RemotePhoto?

    @Query("UPDATE remote_photos SET thumbnailCached = :cached WHERE remoteId = :remoteId")
    suspend fun updateThumbnailCached(remoteId: String, cached: Boolean)

    // For "delete backed up photos" feature
    @Query(
        "SELECT p.* FROM photos p INNER JOIN remote_photos rp ON p.remoteId = rp.remoteId WHERE p.remoteId IS NOT NULL AND rp.status = 'ACTIVE'"
    )
    suspend fun getBackedUpPhotosOnDevice(): List<Photo>

    @Query("SELECT remoteId FROM remote_photos WHERE status = 'ACTIVE'")
    suspend fun getAllRemoteIds(): List<String>

    // ── New queries for multi-device & dedup ──

    @Query("SELECT * FROM remote_photos WHERE contentHash = :hash AND status = 'ACTIVE' LIMIT 1")
    suspend fun getByContentHash(hash: String): RemotePhoto?

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' ORDER BY uploadedAt DESC")
    fun getActivePagingSource(): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'DELETED' ORDER BY deletedAt DESC")
    fun getDeletedPagingSource(): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'DELETED' ORDER BY deletedAt DESC")
    fun getDeletedFlow(): Flow<List<RemotePhoto>>

    @Query("SELECT COUNT(*) FROM remote_photos WHERE status = 'DELETED'")
    fun getDeletedCountFlow(): Flow<Int>

    @Query("SELECT COALESCE(SUM(fileSize), 0) FROM remote_photos WHERE status = 'DELETED'")
    fun getDeletedTotalSizeFlow(): Flow<Long>

    @Query("UPDATE remote_photos SET status = 'DELETED', deletedAt = :deletedAt, deletedByDevice = :deletedByDevice WHERE remoteId = :remoteId")
    suspend fun softDelete(remoteId: String, deletedAt: Long = System.currentTimeMillis(), deletedByDevice: String? = null)

    @Query("UPDATE remote_photos SET status = 'ACTIVE', deletedAt = NULL, deletedByDevice = NULL WHERE remoteId = :remoteId")
    suspend fun restore(remoteId: String)

    @Query("SELECT * FROM remote_photos WHERE uploadedByDevice = :deviceId AND status = 'ACTIVE'")
    suspend fun getByDeviceId(deviceId: String): List<RemotePhoto>

    @Query("SELECT DISTINCT topicName FROM remote_photos WHERE topicName IS NOT NULL AND status = 'ACTIVE' ORDER BY topicName")
    fun getDistinctTopicNames(): Flow<List<String>>

    @Query("SELECT topicName, COUNT(*) as count FROM remote_photos WHERE topicName IS NOT NULL AND topicName != '' AND status = 'ACTIVE' GROUP BY topicName ORDER BY count DESC")
    fun getTopicAlbumsFlow(): Flow<List<TopicAlbumCount>>

    @Query("SELECT * FROM remote_photos WHERE (topicName IS NULL OR topicName = '') AND status = 'ACTIVE'")
    suspend fun getAllWithoutTopic(): List<RemotePhoto>

    @Query("UPDATE remote_photos SET topicName = :topicName WHERE remoteId = :remoteId")
    suspend fun updateTopicNameDirect(remoteId: String, topicName: String)

    @Query("SELECT COUNT(*) FROM remote_photos WHERE status = 'ACTIVE' AND mediaType != 'VIDEO'")
    fun getPhotosOnlyCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM remote_photos WHERE status = 'ACTIVE' AND mediaType = 'VIDEO'")
    fun getVideosOnlyCountFlow(): Flow<Int>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND mediaType != 'VIDEO' ORDER BY uploadedAt DESC")
    fun getPhotosOnlyPagingSource(): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND mediaType != 'VIDEO' ORDER BY uploadedAt DESC")
    fun getPhotosOnlyFlow(): Flow<List<RemotePhoto>>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND mediaType = 'VIDEO' ORDER BY uploadedAt DESC")
    fun getVideosOnlyPagingSource(): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND mediaType = 'VIDEO' ORDER BY uploadedAt DESC")
    fun getVideosOnlyFlow(): Flow<List<RemotePhoto>>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND topicId = :topicId ORDER BY uploadedAt DESC")
    fun getByTopicPagingSource(topicId: Long): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND topicName = :topicName ORDER BY uploadedAt DESC")
    fun getByTopicNamePagingSource(topicName: String): PagingSource<Int, RemotePhoto>

    @Query("SELECT * FROM remote_photos WHERE status = 'ACTIVE' AND topicName = :topicName ORDER BY uploadedAt DESC")
    fun getByTopicNameFlow(topicName: String): Flow<List<RemotePhoto>>

    @Query("SELECT topicId FROM remote_photos WHERE topicName = :topicName AND topicId IS NOT NULL AND status = 'ACTIVE' LIMIT 1")
    suspend fun getTopicIdByName(topicName: String): Long?

    @Query("SELECT remoteId FROM remote_photos WHERE status = 'ACTIVE' AND topicName = :topicName")
    suspend fun getRemoteIdsByTopicName(topicName: String): List<String>

    @Query("SELECT * FROM remote_photos WHERE localId = :localId LIMIT 1")
    suspend fun getByLocalId(localId: String): RemotePhoto?

    @Query("SELECT * FROM remote_photos WHERE fileName = :fileName AND fileSize = :fileSize AND status = 'ACTIVE' LIMIT 1")
    suspend fun getByFileNameAndSize(fileName: String, fileSize: Long): RemotePhoto?
}
