package com.gallerysync.app.utils

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.gallerysync.app.api.BotApi
import com.gallerysync.app.data.localdb.DbHolder
import com.gallerysync.app.data.localdb.entities.Photo
import com.gallerysync.app.data.restoration.RestorationStatus
import com.gallerysync.app.utils.coil.ImageLoaderModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(coil.annotation.ExperimentalCoilApi::class)
object MediaShareHelper {
    private const val TAG = "MediaShareHelper"
    private const val AUTHORITY_SUFFIX = ".provider"

    private fun getFileProviderAuthority(context: Context): String {
        return "${context.packageName}$AUTHORITY_SUFFIX"
    }

    private fun getShareCacheDir(context: Context): File {
        val dir = File(context.cacheDir, "share_cache")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun sanitizeFileName(id: String): String {
        return id.replace(Regex("[^a-zA-Z0-9_]"), "_").take(50)
    }

    /**
     * Verifies whether a local URI actually exists and can be opened for reading.
     * Prevents passing stale MediaStore IDs (after photo deletion) to the system sharesheet,
     * which causes SecurityException / RemoteException.
     */
    fun isLocalUriAccessible(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return try {
            val uri = uriString.toUri()
            if (uri.scheme == "content") {
                context.contentResolver.openInputStream(uri)?.use { true } ?: false
            } else {
                val file = File(uri.path ?: uriString)
                file.exists() && file.length() > 0L
            }
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Share a single photo or video (either local or cloud).
     */
    fun shareSingleMedia(
        context: Context,
        photo: Photo,
        isRemote: Boolean,
        scope: CoroutineScope
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                val isVideo = photo.isVideoMedia
                val mimeType = if (isVideo) "video/*" else "image/*"

                // 1. Check if local copy actually exists and is accessible
                val localPhoto = if (photo.remoteId != null) {
                    DbHolder.database.photoDao().getByRemoteId(photo.remoteId)
                } else null

                val candidateLocalPath = if (!isRemote) {
                    photo.pathUri.takeIf { isLocalUriAccessible(context, it) }
                        ?: localPhoto?.pathUri?.takeIf { isLocalUriAccessible(context, it) }
                } else {
                    // For cloud gallery, ONLY use local path if it ACTUALLY exists on device right now
                    localPhoto?.pathUri?.takeIf { isLocalUriAccessible(context, it) }
                        ?: photo.pathUri.takeIf { isLocalUriAccessible(context, it) }
                }

                if (candidateLocalPath != null) {
                    val uri = candidateLocalPath.toUri()
                    val shareUri = if (uri.scheme == "content") {
                        uri
                    } else {
                        val file = File(uri.path ?: candidateLocalPath)
                        FileProvider.getUriForFile(context, getFileProviderAuthority(context), file)
                    }
                    launchShareIntent(context, listOf(shareUri), mimeType)
                    return@launch
                }

                // 2. Cloud-only media: fetch from Coil disk cache, stream cache, or Telegram
                withContext(Dispatchers.Main) {
                    context.toastFromMainThread("Preparing media to share...")
                }

                val remoteId = photo.remoteId ?: photo.localId
                val ext = photo.photoType?.takeIf { it.isNotBlank() } ?: if (isVideo) "mp4" else "jpg"
                val cacheDir = getShareCacheDir(context)
                val targetFile = File(cacheDir, "share_${sanitizeFileName(remoteId)}.$ext")

                var fileReady = targetFile.exists() && targetFile.length() > 0L

                // Step A: Check Coil's shared disk cache first (already downloaded if viewed)
                if (!fileReady) {
                    try {
                        val diskCache = ImageLoaderModule.remoteImageLoader.diskCache
                        val candidateKeys = listOfNotNull(
                            "fid_${remoteId}_full",
                            "fid_${remoteId}",
                            photo.previewRemoteId?.let { "fid_${it}_full" },
                            photo.previewRemoteId?.let { "fid_${it}" }
                        )
                        for (key in candidateKeys) {
                            val snapshot = diskCache?.openSnapshot(key)
                            if (snapshot != null) {
                                snapshot.use { snap ->
                                    val cachedFile = snap.data.toFile()
                                    if (cachedFile.exists() && cachedFile.length() > 0L) {
                                        cachedFile.copyTo(targetFile, overwrite = true)
                                        fileReady = true
                                    }
                                }
                                if (fileReady) break
                            }
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Could not read from Coil disk cache: ${e.message}")
                    }
                }

                // Step B: Check stream cache only for non-chunked files (chunked .bin files are partial segments)
                if (!fileReady && !isVideo) {
                    val streamCacheDir = File(context.cacheDir, "stream_cache")
                    val matchingCached = streamCacheDir.listFiles { _, name ->
                        (remoteId.isNotBlank() && name.contains(remoteId)) ||
                        (photo.localId.isNotBlank() && name.contains(photo.localId))
                    }?.firstOrNull { it.length() > 0 }

                    if (matchingCached != null && matchingCached.exists()) {
                        matchingCached.copyTo(targetFile, overwrite = true)
                        fileReady = true
                    }
                }

                // Step C: Check if video was restored via VideoRestorationDao
                if (!fileReady && isVideo) {
                    val restoredJob = DbHolder.database.videoRestorationDao().getByRemoteId(remoteId)
                        ?: DbHolder.database.videoRestorationDao().getByBackupId(remoteId.removePrefix("CHUNKED_"))
                    if (restoredJob?.status == RestorationStatus.COMPLETED && isLocalUriAccessible(context, restoredJob.destinationUri)) {
                        val uri = restoredJob.destinationUri!!.toUri()
                        val shareUri = if (uri.scheme == "content") uri else {
                            val f = File(uri.path ?: restoredJob.destinationUri!!)
                            FileProvider.getUriForFile(context, getFileProviderAuthority(context), f)
                        }
                        launchShareIntent(context, listOf(shareUri), mimeType)
                        return@launch
                    }
                }

                // Step D: Download directly via BotApi if not chunked
                if (!fileReady) {
                    if (remoteId.startsWith("CHUNKED_")) {
                        withContext(Dispatchers.Main) {
                            context.toastFromMainThread("Please restore/download this chunked video to device before sharing.")
                        }
                        return@launch
                    }

                    val fileBytes = BotApi.getFile(remoteId)
                    if (fileBytes != null && fileBytes.isNotEmpty()) {
                        FileOutputStream(targetFile).use { it.write(fileBytes) }
                        fileReady = true
                    }
                }

                if (!fileReady || !targetFile.exists() || targetFile.length() == 0L) {
                    withContext(Dispatchers.Main) {
                        context.toastFromMainThread("Failed to prepare cloud media for sharing.")
                    }
                    return@launch
                }

                val shareUri = FileProvider.getUriForFile(
                    context,
                    getFileProviderAuthority(context),
                    targetFile
                )
                launchShareIntent(context, listOf(shareUri), mimeType)

            } catch (e: Exception) {
                Log.e(TAG, "Error sharing single media", e)
                withContext(Dispatchers.Main) {
                    context.toastFromMainThread("Could not share media: ${e.message}")
                }
            }
        }
    }

    /**
     * Share multiple photos or videos (either from Local Photos or Cloud Gallery).
     */
    fun shareMultipleMedia(
        context: Context,
        selectedIds: Set<String>,
        isRemote: Boolean,
        scope: CoroutineScope
    ) {
        if (selectedIds.isEmpty()) return

        scope.launch(Dispatchers.IO) {
            try {
                withContext(Dispatchers.Main) {
                    context.toastFromMainThread("Preparing ${selectedIds.size} items to share...")
                }

                val uris = mutableListOf<Uri>()
                var hasVideo = false
                var hasImage = false
                val cacheDir = getShareCacheDir(context)

                for (id in selectedIds) {
                    if (!isRemote) {
                        // Local ID
                        val photo = DbHolder.database.photoDao().getPhotoByLocalId(id)
                        if (photo != null && isLocalUriAccessible(context, photo.pathUri)) {
                            if (photo.isVideoMedia) hasVideo = true else hasImage = true
                            val uri = photo.pathUri.toUri()
                            val shareUri = if (uri.scheme == "content") {
                                uri
                            } else {
                                val file = File(uri.path ?: photo.pathUri)
                                FileProvider.getUriForFile(context, getFileProviderAuthority(context), file)
                            }
                            uris.add(shareUri)
                        }
                    } else {
                        // Remote ID
                        val remotePhoto = DbHolder.database.remotePhotoDao().getById(id)
                        val localPhoto = DbHolder.database.photoDao().getByRemoteId(id)
                        val isVideo = remotePhoto?.mediaType.equals("VIDEO", ignoreCase = true) ||
                                remotePhoto?.photoType?.lowercase() in listOf("mp4", "mkv", "mov", "webm", "3gp", "avi")
                        if (isVideo) hasVideo = true else hasImage = true

                        if (isLocalUriAccessible(context, localPhoto?.pathUri)) {
                            val uri = localPhoto!!.pathUri.toUri()
                            val shareUri = if (uri.scheme == "content") {
                                uri
                            } else {
                                val f = File(uri.path ?: localPhoto.pathUri)
                                FileProvider.getUriForFile(context, getFileProviderAuthority(context), f)
                            }
                            uris.add(shareUri)
                        } else {
                            val ext = remotePhoto?.photoType?.takeIf { it.isNotBlank() } ?: if (isVideo) "mp4" else "jpg"
                            val targetFile = File(cacheDir, "share_${sanitizeFileName(id)}.$ext")
                            var fileReady = targetFile.exists() && targetFile.length() > 0L

                            // Check Coil disk cache
                            if (!fileReady) {
                                try {
                                    val diskCache = ImageLoaderModule.remoteImageLoader.diskCache
                                    val candidateKeys = listOfNotNull(
                                        "fid_${id}_full",
                                        "fid_${id}",
                                        remotePhoto?.previewRemoteId?.let { "fid_${it}_full" },
                                        remotePhoto?.previewRemoteId?.let { "fid_${it}" }
                                    )
                                    for (key in candidateKeys) {
                                        val snapshot = diskCache?.openSnapshot(key)
                                        if (snapshot != null) {
                                            snapshot.use { snap ->
                                                val cached = snap.data.toFile()
                                                if (cached.exists() && cached.length() > 0L) {
                                                    cached.copyTo(targetFile, overwrite = true)
                                                    fileReady = true
                                                }
                                            }
                                            if (fileReady) break
                                        }
                                    }
                                } catch (e: Throwable) {
                                    Log.w(TAG, "Could not read from Coil disk cache: ${e.message}")
                                }
                            }

                            // Download via BotApi if not in cache and not chunked
                            if (!fileReady && !id.startsWith("CHUNKED_")) {
                                val bytes = BotApi.getFile(id)
                                if (bytes != null && bytes.isNotEmpty()) {
                                    FileOutputStream(targetFile).use { it.write(bytes) }
                                    fileReady = true
                                }
                            }

                            if (fileReady && targetFile.exists() && targetFile.length() > 0L) {
                                val shareUri = FileProvider.getUriForFile(
                                    context,
                                    getFileProviderAuthority(context),
                                    targetFile
                                )
                                uris.add(shareUri)
                            }
                        }
                    }
                }

                if (uris.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        context.toastFromMainThread("No items ready to share.")
                    }
                    return@launch
                }

                val mimeType = when {
                    hasVideo && hasImage -> "*/*"
                    hasVideo -> "video/*"
                    else -> "image/*"
                }

                launchShareIntent(context, uris, mimeType)

            } catch (e: Exception) {
                Log.e(TAG, "Error sharing multiple media", e)
                withContext(Dispatchers.Main) {
                    context.toastFromMainThread("Could not share items: ${e.message}")
                }
            }
        }
    }

    private suspend fun launchShareIntent(
        context: Context,
        uris: List<Uri>,
        mimeType: String
    ) = withContext(Dispatchers.Main) {
        if (uris.isEmpty()) return@withContext

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris[0])
                clipData = ClipData.newUri(context.contentResolver, "Shared Media", uris[0])
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                val clip = ClipData.newUri(context.contentResolver, "Shared Media", uris[0])
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val title = if (uris.size > 1) "Share ${uris.size} items" else "Share Media"
        val chooser = Intent.createChooser(intent, title).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}
