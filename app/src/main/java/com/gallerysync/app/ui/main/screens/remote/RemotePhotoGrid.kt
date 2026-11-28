package com.gallerysync.app.ui.main.screens.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.navigation.NavController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import coil.size.Size

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.snapshotFlow
import com.gallerysync.app.data.mediastore.AlbumInfo
import com.gallerysync.app.ui.components.AlbumChipBar
import com.gallerysync.app.ui.components.DragSelectableLazyVerticalGrid
import com.gallerysync.app.ui.components.ExpressiveScrollbar
import com.gallerysync.app.R
import com.gallerysync.app.data.localdb.DbHolder
import com.gallerysync.app.data.localdb.entities.Photo
import com.gallerysync.app.data.localdb.entities.RemotePhoto
import com.gallerysync.app.ui.components.LoadAnimation
import com.gallerysync.app.ui.components.PhotoPageView
import com.gallerysync.app.ui.main.rememberGridState
import com.gallerysync.app.utils.coil.ImageLoaderModule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gallerysync.app.data.localdb.Preferences
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import com.gallerysync.app.ui.components.ExpressiveEmptyState
import com.gallerysync.app.ui.main.nav.Screens
import kotlinx.coroutines.yield

private const val TAG = "RemotePhotoGrid"

sealed class RemoteGridItem {
    data class PhotoItem(val photo: RemotePhoto, val originalIndex: Int) : RemoteGridItem()
    data class HeaderItem(val dateLabel: String, val id: String) : RemoteGridItem()
}

// Data class for remote date groups
data class RemoteDateGroup(
    val dateLabel: String,
    val photos: List<Pair<RemotePhoto, Int>>, // RemotePhoto with original index
    val sortKey: Long // For efficient sorting
)

// Optimized remote layout cache
data class RemoteLayoutCache(
    val normalGridItems: List<RemoteGridItem>,
    val dateGroupedItems: List<RemoteGridItem>,
    val idToNormalIndex: Map<String, Int>,
    val idToDateGroupedIndex: Map<String, Int>,
    val totalPhotos: Int,
    val lastUpdateTime: Long
)

// Function to format remote photo date with fallback
private fun formatRemotePhotoDate(timestamp: Long): String {
    if (timestamp <= 0L) return "Unknown Date"
    return try {
        val millis = if (timestamp < 10_000_000_000L) timestamp * 1000L else timestamp
        val now = java.util.Calendar.getInstance()
        val itemCal = java.util.Calendar.getInstance().apply { timeInMillis = millis }

        if (now.get(java.util.Calendar.YEAR) == itemCal.get(java.util.Calendar.YEAR) &&
            now.get(java.util.Calendar.DAY_OF_YEAR) == itemCal.get(java.util.Calendar.DAY_OF_YEAR)) {
            "Today"
        } else {
            now.add(java.util.Calendar.DAY_OF_YEAR, -1)
            if (now.get(java.util.Calendar.YEAR) == itemCal.get(java.util.Calendar.YEAR) &&
                now.get(java.util.Calendar.DAY_OF_YEAR) == itemCal.get(java.util.Calendar.DAY_OF_YEAR)) {
                "Yesterday"
            } else {
                java.text.SimpleDateFormat("EEE d - LLLL yyyy", java.util.Locale.getDefault()).format(java.util.Date(millis))
            }
        }
    } catch (e: Exception) {
        "Unknown Date"
    }
}

// Optimized function to group remote photos by date ensuring ALL photos are included
private fun groupRemotePhotosByDateOptimized(
    allPhotos: List<RemotePhoto>
): List<RemoteDateGroup> {
    val photosByDate = mutableMapOf<String, MutableList<Pair<RemotePhoto, Int>>>()

    for (i in allPhotos.indices) {
        val photo = allPhotos[i]
        val dateLabel = formatRemotePhotoDate(photo.uploadedAt)
        photosByDate.getOrPut(dateLabel) { mutableListOf() }.add(photo to i)
    }

    // Convert to sorted list of RemoteDateGroups (most recent first)
    return photosByDate.map { (dateLabel, photos) ->
        val sortKey = photos.maxOfOrNull {
            val raw = it.first.uploadedAt
            if (raw < 10_000_000_000L) raw * 1000L else raw
        } ?: 0L
        RemoteDateGroup(
            dateLabel = dateLabel,
            photos = photos.sortedByDescending {
                val raw = it.first.uploadedAt
                if (raw < 10_000_000_000L) raw * 1000L else raw
            },
            sortKey = sortKey
        )
    }.sortedByDescending { it.sortKey }
}

private fun createRemoteLayoutCache(
    allPhotos: List<RemotePhoto>
): RemoteLayoutCache {
    val normalGridItems = allPhotos.mapIndexed { index, photo ->
        RemoteGridItem.PhotoItem(photo, index)
    }

    val dateGroups = groupRemotePhotosByDateOptimized(allPhotos)
    val dateGroupedItems = mutableListOf<RemoteGridItem>()

    dateGroups.forEachIndexed { groupIndex, dateGroup ->
        dateGroupedItems.add(RemoteGridItem.HeaderItem(
            dateLabel = dateGroup.dateLabel,
            id = "header_${groupIndex}_${dateGroup.dateLabel}"
        ))
        dateGroup.photos.forEach { (photo, originalIndex) ->
            dateGroupedItems.add(RemoteGridItem.PhotoItem(photo, originalIndex))
        }
    }

    val idToNormalIndex = mutableMapOf<String, Int>()
    normalGridItems.forEachIndexed { index, item ->
        if (item is RemoteGridItem.PhotoItem) idToNormalIndex[item.photo.remoteId] = index
    }

    val idToDateGroupedIndex = mutableMapOf<String, Int>()
    dateGroupedItems.forEachIndexed { index, item ->
        if (item is RemoteGridItem.PhotoItem) idToDateGroupedIndex[item.photo.remoteId] = index
    }

    return RemoteLayoutCache(
        normalGridItems = normalGridItems,
        dateGroupedItems = dateGroupedItems,
        idToNormalIndex = idToNormalIndex,
        idToDateGroupedIndex = idToDateGroupedIndex,
        totalPhotos = allPhotos.size,
        lastUpdateTime = System.currentTimeMillis()
    )
}

@OptIn(ExperimentalAnimationApi::class, ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun RemotePhotosGrid(
    cloudPhotos: LazyPagingItems<RemotePhoto>? = null,
    allPhotos: List<RemotePhoto> = emptyList(),
    localPhotoMap: Map<String, String> = emptyMap(),
    onPhotoClick: (Int, RemotePhoto?) -> Unit,
    topicAlbums: List<AlbumInfo> = emptyList(),
    selectedTopicAlbumId: Long = -1L,
    onTopicAlbumSelected: (Long) -> Unit = {},
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    selectionMode: Boolean,
    selectedPhotos: Set<String>,
    onSelectionModeChange: (Boolean) -> Unit,
    onSelectedPhotosChange: (Set<String>) -> Unit,
    navController: NavController,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    lastViewedPhotoId: String? = null,
    clickedPhotoId: String? = null,
    savedIndex: Int = 0,
    savedOffset: Int = 0,
    onSaveScrollState: (String, Int, Int) -> Unit = { _, _, _ -> },
    onLastViewedPhotoConsumed: () -> Unit = {}
) {
    Log.e(TAG, "🎯 === REMOTE PHOTO GRID COMPOSING ===")
    val context = LocalContext.current

    val glideSelectionBehavior by Preferences.getStringFlow(Preferences.glideSelectionBehaviorKey, "Fixed").collectAsStateWithLifecycle()
    val thumbnailResolution = Preferences.getInt(Preferences.thumbnailResolutionKey, Preferences.defaultThumbnailResolution)
    var isScrollbarDragging by remember { mutableStateOf(false) }

    if (selectionMode) {
        BackHandler(enabled = true) {
            onSelectionModeChange(false)
            onSelectedPhotosChange(emptySet())
        }
    }

    fun toggleSelection(photoId: String) {
        val newSelectedPhotos = if (selectedPhotos.contains(photoId)) {
            selectedPhotos - photoId
        } else {
            selectedPhotos + photoId
        }
        onSelectedPhotosChange(newSelectedPhotos)
        if (newSelectedPhotos.isEmpty()) {
            onSelectionModeChange(false)
        }
    }

    // Responsive grid configuration (3-6 columns, default 4)
    val gridState = rememberGridState()
    val columns = gridState.columnCount.coerceIn(3, 6)
    val horizontalSpacing = 12.dp
    val verticalSpacing = 12.dp

    // Layout mode configuration
    val isDateGroupedLayout = gridState.isDateGroupedLayout

    // Create layout cache off-thread to prevent UI jank
    var layoutCache by remember { 
        mutableStateOf(RemoteLayoutCache(emptyList(), emptyList(), emptyMap(), emptyMap(), 0, 0L)) 
    }

    LaunchedEffect(allPhotos, isDateGroupedLayout) {
        withContext(Dispatchers.Default) {
            val newCache = createRemoteLayoutCache(allPhotos)
            withContext(Dispatchers.Main) {
                layoutCache = newCache
            }
        }
    }

    val currentLayoutItems = if (isDateGroupedLayout) layoutCache.dateGroupedItems else layoutCache.normalGridItems

    // Initialize scroll state with EXACT position if returning to the same photo
    val (initialIndex, initialOffset) = remember(lastViewedPhotoId, layoutCache, clickedPhotoId, savedIndex, savedOffset) {
        if (!lastViewedPhotoId.isNullOrEmpty() && layoutCache.totalPhotos > 0) {
            if (lastViewedPhotoId == clickedPhotoId) {
                // Return to EXACTLY where we left off
                savedIndex to savedOffset
            } else {
                // User swiped, find new index
                val indexMap = if (isDateGroupedLayout) layoutCache.idToDateGroupedIndex else layoutCache.idToNormalIndex
                val index = indexMap[lastViewedPhotoId] ?: -1
                val newIndex = if (index != -1) index else 0
                newIndex to 0
            }
        } else {
            0 to 0
        }
    }

    val lazyGridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = initialIndex, 
        initialFirstVisibleItemScrollOffset = initialOffset
    )

    // Create header-to-index map for lightning fast scrollbar label lookup
    var headerIndices by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var effectiveTotalRows by remember { mutableStateOf(0) }

    LaunchedEffect(currentLayoutItems, columns, isDateGroupedLayout) {
        withContext(Dispatchers.Default) {
            val indices = currentLayoutItems.mapIndexedNotNull { index, item ->
                if (item is RemoteGridItem.HeaderItem) index to item.dateLabel else null
            }

            val totalRows = if (isDateGroupedLayout) {
                var rowsCount = 0
                layoutCache.dateGroupedItems.forEach { item ->
                    if (item is RemoteGridItem.HeaderItem) {
                        rowsCount++
                    }
                }
                val photosCount = layoutCache.dateGroupedItems.count { it is RemoteGridItem.PhotoItem }
                rowsCount + kotlin.math.ceil(photosCount.toFloat() / columns).toInt()
            } else {
                kotlin.math.ceil(layoutCache.normalGridItems.size.toFloat() / columns).toInt()
            }

            withContext(Dispatchers.Main) {
                headerIndices = indices
                effectiveTotalRows = totalRows
            }
        }
    }

    // Sync scroll to last viewed photo (backup)
    LaunchedEffect(lastViewedPhotoId, layoutCache) {
        if (!lastViewedPhotoId.isNullOrEmpty() && layoutCache.totalPhotos > 0) {
            // Wait for layout to settle
            kotlinx.coroutines.delay(100)
            
            val index = if (isDateGroupedLayout) {
                layoutCache.idToDateGroupedIndex[lastViewedPhotoId] ?: -1
            } else {
                layoutCache.idToNormalIndex[lastViewedPhotoId] ?: -1
            }
            if (index != -1) {
                // Check visibility just for logging/debugging if needed, but we force scroll
                val visibleItems = lazyGridState.layoutInfo.visibleItemsInfo
                val isVisible = visibleItems.any { it.index == index }
                
                if (!isVisible) {
                    lazyGridState.scrollToItem(index)
                }
                // onLastViewedPhotoConsumed()
            }
        }
    }
    // Optimized prefetching for remote photos: Debounced to prevent main thread saturation
    LaunchedEffect(currentLayoutItems, isScrollbarDragging) {
        val prefetchDebounce = if (isScrollbarDragging) 100L else 150L
        
        snapshotFlow { lazyGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .debounce(prefetchDebounce)
            .collectLatest { lastIndex ->
                if (lastIndex == null || layoutCache.totalPhotos == 0) return@collectLatest
                
                withContext(Dispatchers.IO) {
                    try {
                        val prefetchRange = (lastIndex + 1)..(lastIndex + 40)
                        prefetchRange.forEach { index ->
                            if (index in currentLayoutItems.indices) {
                                yield() // Allow other background tasks to breathe
                                when (val item = currentLayoutItems[index]) {
                                    is RemoteGridItem.PhotoItem -> {
                                        val isVideo = item.photo.mediaType == "VIDEO"
                                        val previewFileId = if (isVideo) item.photo.previewRemoteId else (item.photo.previewRemoteId ?: item.photo.remoteId)
                                        if (previewFileId != null) {
                                            val fileIdData = com.gallerysync.app.utils.coil.FileIdData(previewFileId)
                                            val microRequest = ImageRequest.Builder(context)
                                                .data(fileIdData)
                                                .size(64, 64)
                                                .memoryCacheKey("fid_${previewFileId}_64")
                                                .diskCacheKey("fid_$previewFileId")
                                                .allowHardware(true)
                                                .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                                                .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                                .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                                .build()
                                            ImageLoaderModule.thumbnailImageLoader.enqueue(microRequest)

                                            // Prefetch full thumbnails for immediate next items
                                            if (index <= lastIndex + 10) {
                                                val thumbRequest = ImageRequest.Builder(context)
                                                    .data(fileIdData)
                                                    .size(180, 180)
                                                    .memoryCacheKey("fid_${previewFileId}_180")
                                                    .diskCacheKey("fid_$previewFileId")
                                                    .allowHardware(true)
                                                    .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                                                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                                    .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                                    .build()
                                                ImageLoaderModule.thumbnailImageLoader.enqueue(thumbRequest)
                                            }
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Remote prefetch error: ${e.message}")
                    }
                }
            }
    }

    val maxLineSpan = columns

    // Reset topic filter on back press
    BackHandler(selectedTopicAlbumId != -1L) {
        onTopicAlbumSelected(-1L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val isPagingLoading = cloudPhotos?.loadState?.refresh is LoadState.Loading
        if (isPagingLoading && allPhotos.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadAnimation()
            }
        } else if (allPhotos.isEmpty() && (!isPagingLoading || cloudPhotos == null)) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ExpressiveEmptyState(
                    icon = Icons.Rounded.Cloud,
                    title = "No cloud photos",
                    description = "Sync images to view your collection here anytime, anywhere.",
                    actionText = "Start Backup",
                    onActionClick = {
                        navController.navigate(Screens.Settings.route)
                    }
                )
            }
        } else {
            AlbumChipBar(
                albums = topicAlbums,
                selectedAlbumId = selectedTopicAlbumId,
                onAlbumSelected = onTopicAlbumSelected
            )

            val pullToRefreshState = rememberPullToRefreshState()
            val isRefreshing = cloudPhotos?.loadState?.refresh is LoadState.Loading && allPhotos.isNotEmpty()

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    if (!selectionMode) {
                        cloudPhotos?.refresh()
                    }
                },
                modifier = Modifier.fillMaxSize(),
                state = pullToRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullToRefreshState,
                        isRefreshing = isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                ExpressiveScrollbar(
                    lazyGridState = lazyGridState,
                    totalRows = effectiveTotalRows,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    onDraggingChange = { isDragging -> isScrollbarDragging = isDragging },
                    labelProvider = { index ->
                        val safeIndex = index.coerceIn(0, currentLayoutItems.size - 1)
                        
                        var low = 0
                        var high = headerIndices.size - 1
                        var result = "..."
                        
                        while (low <= high) {
                            val mid = (low + high) / 2
                            if (headerIndices[mid].first <= safeIndex) {
                                result = headerIndices[mid].second
                                low = mid + 1
                            } else {
                                high = mid - 1
                            }
                        }
                        result
                    }
                )
                DragSelectableLazyVerticalGrid(
                    lazyGridState = lazyGridState,
                    selectionEnabled = selectionMode,
                    glideSelectionBehavior = glideSelectionBehavior,
                    onItemSelectionChange = { key, isSelected ->
                        if (key is String && !key.startsWith("header_")) {
                            val photoId = key
                            val currentlySelected = selectedPhotos.contains(photoId)
                            if (isSelected != currentlySelected) {
                                toggleSelection(photoId)
                            }
                            if (!selectionMode && isSelected) {
                                onSelectionModeChange(true)
                            }
                        }
                    },
                    isItemSelected = { key ->
                        if (key is String && !key.startsWith("header_")) {
                            selectedPhotos.contains(key)
                        } else false
                    },
                    onDragSelectionEnd = {
                        if (selectedPhotos.isEmpty()) {
                            onSelectionModeChange(false)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .floatingToolbarVerticalNestedScroll(
                            expanded = expanded,
                            onExpand = { onExpandedChange(true) },
                            onCollapse = { onExpandedChange(false) },
                        ),
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing)
                ) {
                    items(
                        count = currentLayoutItems.size,
                        key = { index ->
                            when (val item = currentLayoutItems[index]) {
                                is RemoteGridItem.HeaderItem -> item.id
                                is RemoteGridItem.PhotoItem -> item.photo.remoteId
                            }
                        },
                        span = { index ->
                            when (currentLayoutItems[index]) {
                                is RemoteGridItem.HeaderItem -> GridItemSpan(maxLineSpan)
                                else -> GridItemSpan(1)
                            }
                        }
                    ) { index ->
                        when (val item = currentLayoutItems[index]) {
                            is RemoteGridItem.HeaderItem -> {
                                Text(
                                    text = item.dateLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 4.dp)
                                )
                            }
                            is RemoteGridItem.PhotoItem -> {
                                val isSelected = selectedPhotos.contains(item.photo.remoteId)
                                CloudPhotoItem(
                                    remotePhoto = item.photo,
                                    index = item.originalIndex,
                                    isSelected = isSelected,
                                    isScrollbarDragging = isScrollbarDragging,
                                    thumbnailResolution = thumbnailResolution,
                                    localPhotoMap = localPhotoMap,
                                    sharedTransitionScope = sharedTransitionScope,
                                    animatedVisibilityScope = animatedVisibilityScope,
                                    modifier = Modifier.clickable(
                                        onClick = {
                                            if (selectionMode) {
                                                toggleSelection(item.photo.remoteId)
                                            } else {
                                                onSaveScrollState(
                                                    item.photo.remoteId,
                                                    lazyGridState.firstVisibleItemIndex,
                                                    lazyGridState.firstVisibleItemScrollOffset
                                                )
                                                onPhotoClick(item.originalIndex, item.photo)
                                            }
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CloudPhotoItem(
    remotePhoto: RemotePhoto?,
    index: Int,
    isSelected: Boolean,
    isScrollbarDragging: Boolean = false,
    thumbnailResolution: Int = 150,
    localPhotoMap: Map<String, String> = emptyMap(),
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // Performance: Disable entrance animations during active scrollbar dragging
    val skipEntrance = isScrollbarDragging
    var isVisible by remember { mutableStateOf(skipEntrance) }
    
    if (!skipEntrance && !isVisible) {
        LaunchedEffect(Unit) {
            delay((index % 6) * 30L) // Stagger
            isVisible = true
        }
    }

    val animatedValues by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = if (!skipEntrance) tween(250) else snap(),
        label = "item_entrance"
    )

    // Local file / thumbnail fallback: 0 KB network cost and instant load
    val inMemoryLocalUri = remember(remotePhoto?.localId, remotePhoto?.remoteId, remotePhoto?.contentHash, localPhotoMap) {
        remotePhoto?.localId?.let { localPhotoMap[it] } 
            ?: remotePhoto?.remoteId?.let { localPhotoMap[it] }
            ?: remotePhoto?.contentHash?.let { localPhotoMap[it] }
    }
    var localResolvedUri by remember(remotePhoto?.localId, remotePhoto?.contentHash) { mutableStateOf(inMemoryLocalUri) }

    LaunchedEffect(remotePhoto?.localId, remotePhoto?.contentHash, inMemoryLocalUri) {
        if (localResolvedUri == null) {
            val found: String? = withContext(Dispatchers.IO) {
                if (remotePhoto?.localId != null) {
                    DbHolder.database.photoDao().getByLocalId(remotePhoto.localId)?.pathUri
                } else if (remotePhoto?.contentHash != null) {
                    DbHolder.database.photoDao().getByContentHash(remotePhoto.contentHash)?.pathUri
                } else null
            }
            if (found != null) {
                localResolvedUri = found
            }
        }
    }

    var localLoadFailed by remember(localResolvedUri ?: inMemoryLocalUri) { mutableStateOf(false) }
    val effectiveLocalUri = if (localLoadFailed) null else (localResolvedUri ?: inMemoryLocalUri)
    val isVideo = remotePhoto?.mediaType == "VIDEO" || 
        remotePhoto?.photoType?.lowercase() in listOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v") ||
        remotePhoto?.fileName?.let { name -> listOf(".mp4", ".mkv", ".mov", ".webm", ".3gp", ".avi", ".m4v").any { name.endsWith(it, ignoreCase = true) } } == true
    val fileId = if (isVideo) remotePhoto?.previewRemoteId else (remotePhoto?.previewRemoteId ?: remotePhoto?.remoteId)
    val hasThumbnail = effectiveLocalUri != null || fileId != null

    with(sharedTransitionScope) {
        Box(
            modifier = modifier
                .then(
                    if (!isScrollbarDragging) {
                        Modifier.sharedElement(
                            rememberSharedContentState(key = "photo_${remotePhoto?.remoteId}"),
                            animatedVisibilityScope = animatedVisibilityScope,
                            boundsTransform = { _, _ -> com.gallerysync.app.ui.theme.AnimationConstants.PremiumBoundsSpring }
                        )
                    } else Modifier
                )
                .aspectRatio(1f)
                .graphicsLayer {
                    val entrance = if (skipEntrance) 1f else animatedValues
                    scaleX = 0.92f + 0.08f * entrance
                    scaleY = 0.92f + 0.08f * entrance
                    translationY = (1f - entrance) * 15f
                }
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .then(
                    if (isSelected) Modifier.border(
                        6.dp, 
                        MaterialTheme.colorScheme.primary, 
                        RoundedCornerShape(16.dp)
                    ) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            if (remotePhoto != null) {
                if (isVideo && !hasThumbnail) {
                    // Video without thumbnail: display play button centered on container (no infinite loader)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Play Video",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                } else {
                    val imageRequest = remember(effectiveLocalUri, fileId) {
                        if (effectiveLocalUri != null) {
                            // Local fallback: load local image/video thumbnail with 0 network bytes
                            ImageRequest.Builder(context)
                                .data(effectiveLocalUri.toUri())
                                .size(180, 180)
                                .listener(
                                    onError = { _, _ ->
                                        localLoadFailed = true
                                    }
                                )
                                .allowHardware(true)
                                .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                                .crossfade(200)
                                .build()
                        } else {
                            // Remote fallback: fetch from Telegram disk cache or network
                            ImageRequest.Builder(context)
                                .data(fileId?.let { com.gallerysync.app.utils.coil.FileIdData(it) })
                                .size(180, 180)
                                .apply {
                                    if (fileId != null) {
                                        memoryCacheKey("fid_${fileId}_180")
                                        diskCacheKey("fid_$fileId")
                                    }
                                }
                                .allowHardware(true)
                                .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
                                .crossfade(200)
                                .build()
                        }
                    }

                    SubcomposeAsyncImage(
                        imageLoader = ImageLoaderModule.thumbnailImageLoader,
                        model = imageRequest,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = if (skipEntrance) 1f else animatedValues
                            },
                        contentDescription = stringResource(id = R.string.photo),
                        loading = {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                LoadAnimation(modifier = Modifier.size(36.dp))
                            }
                        },
                        error = {
                            if (isVideo) {
                                // Video whose thumbnail failed to load: show clean play button (NO infinite loader)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = CircleShape,
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "Play Video",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        },
                        success = {
                            SubcomposeAsyncImageContent()
                        }
                    )
                }

                // Video overlay badge if video has a thumbnail
                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Video",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                            val duration = remotePhoto?.duration
                            if (duration != null && duration > 0L) {
                                val durationText = com.gallerysync.app.data.mediastore.MediaStoreScanner.formatDuration(duration)
                                if (durationText.isNotEmpty()) {
                                    Text(
                                        text = durationText,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                // Distinguishing badge: On-Device vs Cloud-Only
                val isOnDevice = effectiveLocalUri != null
                if (isOnDevice) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f), CircleShape)
                            .size(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = "On Device",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f), CircleShape)
                            .size(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cloud,
                            contentDescription = "Cloud only",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                // Selection Tonal Overlay
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                )
            }
            
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .size(28.dp)
                        .border(2.dp, MaterialTheme.colorScheme.onPrimary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

// Helper function to find the current activity from the context
private fun Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
