package com.ghostshot.app.ui.swipe

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostshot.app.data.DeletionMode
import com.ghostshot.app.data.DetectedScreenshot
import com.ghostshot.app.data.GhostShotSettings
import com.ghostshot.app.data.ScheduledDeletion
import com.ghostshot.app.data.SettingsRepository
import com.ghostshot.app.deletion.DeletionOutcome
import com.ghostshot.app.deletion.DeletionScheduler
import com.ghostshot.app.deletion.ScreenshotDeleter
import com.ghostshot.app.detector.ScreenshotCatalog
import com.ghostshot.app.export.PdfExporter
import com.ghostshot.app.export.ShareHelper
import com.ghostshot.app.ui.common.BitmapCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

private enum class TriageAction {
    DELETE,
    TIMER_UP,
    TIMER_DOWN,
    KEEP
}

private data class SwipeHistoryEntry(
    val screenshot: DetectedScreenshot,
    val action: TriageAction
)

@Composable
fun SwipeSortScreen(
    settings: GhostShotSettings,
    waitingIds: Set<Long>,
    hasMediaPermission: Boolean,
    isActiveTab: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var screenshots by remember { mutableStateOf<List<DetectedScreenshot>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    val history = remember { mutableStateListOf<SwipeHistoryEntry>() }
    var reloadKey by remember { mutableIntStateOf(0) }

    // Holds the most recent DELETE item until the next action or exit so Undo works even in Permanent mode
    var pendingDeleteCommit by remember { mutableStateOf<DetectedScreenshot?>(null) }

    val presets = settings.activePresets
    val upPreset = presets.first()
    val downPreset = presets.getOrNull(1)
    val dateFormatter = remember {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    }

    suspend fun commitPendingDelete() {
        val toCommit = pendingDeleteCommit ?: return
        pendingDeleteCommit = null
        withContext(Dispatchers.IO) {
            val item = ScheduledDeletion(
                mediaId = toCommit.mediaId,
                mediaUri = toCommit.mediaUri.toString(),
                safTreeUri = toCommit.safTreeUri,
                displayName = toCommit.displayName,
                sizeBytes = toCommit.sizeBytes,
                deleteAtMillis = System.currentTimeMillis()
            )
            val outcome = ScreenshotDeleter.executeRemoval(context.applicationContext, item, settings.deletionMode)
            if (outcome == DeletionOutcome.DELETED) {
                SettingsRepository(context.applicationContext).recordDeletion(toCommit.sizeBytes)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val pending = pendingDeleteCommit
            if (pending != null) {
                pendingDeleteCommit = null
                CoroutineScope(Dispatchers.IO).launch {
                    val item = ScheduledDeletion(
                        mediaId = pending.mediaId,
                        mediaUri = pending.mediaUri.toString(),
                        safTreeUri = pending.safTreeUri,
                        displayName = pending.displayName,
                        sizeBytes = pending.sizeBytes,
                        deleteAtMillis = System.currentTimeMillis()
                    )
                    val outcome = ScreenshotDeleter.executeRemoval(
                        context.applicationContext,
                        item,
                        settings.deletionMode
                    )
                    if (outcome == DeletionOutcome.DELETED) {
                        SettingsRepository(context.applicationContext).recordDeletion(pending.sizeBytes)
                    }
                }
            }
        }
    }

    // Commit any staged delete when switching away from Swipe & Sort
    LaunchedEffect(isActiveTab) {
        if (!isActiveTab) {
            commitPendingDelete()
        }
    }

    LaunchedEffect(settings.screenshotFolderUri, hasMediaPermission, reloadKey) {
        isLoading = true
        screenshots = if (hasMediaPermission) {
            ScreenshotCatalog.loadUnsortedScreenshots(
                context = context.applicationContext,
                folderUriString = settings.screenshotFolderUri,
                excludeMediaIds = waitingIds
            )
        } else {
            emptyList()
        }
        currentIndex = 0
        history.clear()
        isLoading = false
    }

    // Prefetch upcoming 3 cards into BitmapCache so swipes have zero spinner flash
    LaunchedEffect(currentIndex, screenshots) {
        for (i in currentIndex until (currentIndex + 3).coerceAtMost(screenshots.size)) {
            val item = screenshots[i]
            launch {
                BitmapCache.loadUriBitmap(context.applicationContext, item.mediaUri, 800, 1400)
            }
        }
    }

    fun performAction(action: TriageAction) {
        val current = screenshots.getOrNull(currentIndex) ?: return
        scope.launch {
            commitPendingDelete()

            when (action) {
                TriageAction.DELETE -> {
                    pendingDeleteCommit = current
                }
                TriageAction.TIMER_UP -> {
                    withContext(Dispatchers.IO) {
                        DeletionScheduler.schedule(context.applicationContext, current, upPreset)
                    }
                }
                TriageAction.TIMER_DOWN -> {
                    val target = downPreset ?: upPreset
                    withContext(Dispatchers.IO) {
                        DeletionScheduler.schedule(context.applicationContext, current, target)
                    }
                }
                TriageAction.KEEP -> Unit
            }

            history.add(SwipeHistoryEntry(current, action))
            currentIndex++
        }
    }

    fun undoLast() {
        val last = history.removeLastOrNull() ?: return
        if (last.action == TriageAction.DELETE && pendingDeleteCommit?.mediaId == last.screenshot.mediaId) {
            pendingDeleteCommit = null
        } else if (last.action == TriageAction.TIMER_UP || last.action == TriageAction.TIMER_DOWN) {
            scope.launch(Dispatchers.IO) {
                DeletionScheduler.cancel(context.applicationContext, last.screenshot.mediaId)
            }
        }
        currentIndex = (currentIndex - 1).coerceAtLeast(0)
    }

    val total = screenshots.size
    val currentCard = screenshots.getOrNull(currentIndex)
    val nextCard = screenshots.getOrNull(currentIndex + 1)
    val progress = if (total > 0) (currentIndex.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Swipe & Sort",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { undoLast() },
                    enabled = history.isNotEmpty()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = "Undo last swipe",
                        tint = if (history.isNotEmpty()) {
                            MaterialTheme.colorScheme.onBackground
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        }
                    )
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            commitPendingDelete()
                            reloadKey++
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Reload screenshots",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Text(
                text = if (total == 0) "0 of 0" else "${(currentIndex + 1).coerceAtMost(total)} of $total",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
                currentCard == null -> {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DoneAll,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "All caught up!",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (total == 0) {
                                    "No unsorted screenshots found in your selected folder."
                                } else {
                                    "You sorted all $total screenshots."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                else -> {
                    // Render next card underneath for seamless instant transitions
                    if (nextCard != null) {
                        key(nextCard.mediaId) {
                            StaticPreviewCard(
                                screenshot = nextCard,
                                dateFormatter = dateFormatter,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = 0.96f
                                    scaleY = 0.96f
                                    alpha = 0.65f
                                }
                            )
                        }
                    }

                    key(currentCard.mediaId) {
                        SwipeableScreenshotCard(
                            screenshot = currentCard,
                            dateFormatter = dateFormatter,
                            upLabel = upPreset.shortLabel,
                            downLabel = downPreset?.shortLabel,
                            deletionMode = settings.deletionMode,
                            onSwipeAction = ::performAction,
                            onShare = {
                                ShareHelper.shareImage(context, currentCard.mediaUri)
                            },
                            onSavePdf = {
                                scope.launch {
                                    val saved = PdfExporter.saveScreenshotAsPdf(
                                        context.applicationContext,
                                        currentCard.mediaUri,
                                        currentCard.displayName
                                    )
                                    Toast.makeText(
                                        context,
                                        if (saved != null) "Saved PDF to Downloads/GhostShot" else "Failed to save PDF",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SwipeActionButton(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete",
                        tint = Color(0xFF3E181D)
                    )
                },
                containerColor = Color(0xFFF2B8B5),
                label = if (settings.deletionMode == DeletionMode.BIN) "Bin" else "Delete",
                hint = "← Swipe",
                enabled = currentCard != null,
                onClick = { performAction(TriageAction.DELETE) }
            )

            SwipeActionButton(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = upPreset.shortLabel,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                },
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                label = upPreset.shortLabel,
                hint = "↑ Swipe",
                enabled = currentCard != null,
                onClick = { performAction(TriageAction.TIMER_UP) }
            )

            if (downPreset != null) {
                SwipeActionButton(
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Timer,
                            contentDescription = downPreset.shortLabel,
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    label = downPreset.shortLabel,
                    hint = "↓ Swipe",
                    enabled = currentCard != null,
                    onClick = { performAction(TriageAction.TIMER_DOWN) }
                )
            }

            SwipeActionButton(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Keep",
                        tint = Color(0xFF0A2E14)
                    )
                },
                containerColor = Color(0xFF81D891),
                label = "Keep",
                hint = "Swipe →",
                enabled = currentCard != null,
                onClick = { performAction(TriageAction.KEEP) }
            )
        }
    }
}

@Composable
private fun StaticPreviewCard(
    screenshot: DetectedScreenshot,
    dateFormatter: DateFormat,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var bitmap by remember(screenshot.mediaUri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(screenshot.mediaUri) {
        bitmap = BitmapCache.loadUriBitmap(context.applicationContext, screenshot.mediaUri, 800, 1400)
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = bitmap
            if (bmp != null) {
                val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(20.dp))
                )
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    text = dateFormatter.format(Date(screenshot.dateAddedSeconds * 1000L)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun SwipeableScreenshotCard(
    screenshot: DetectedScreenshot,
    dateFormatter: DateFormat,
    upLabel: String,
    downLabel: String?,
    deletionMode: DeletionMode,
    onSwipeAction: (TriageAction) -> Unit,
    onShare: () -> Unit,
    onSavePdf: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember(screenshot.mediaUri) { mutableStateOf<Bitmap?>(null) }

    val offsetX = remember(screenshot.mediaId) { Animatable(0f) }
    val offsetY = remember(screenshot.mediaId) { Animatable(0f) }

    LaunchedEffect(screenshot.mediaUri) {
        bitmap = BitmapCache.loadUriBitmap(context.applicationContext, screenshot.mediaUri, 800, 1400)
    }

    val dragThreshold = 150f
    val previewAction by remember(downLabel) {
        derivedStateOf {
            val x = offsetX.value
            val y = offsetY.value
            when {
                abs(x) > abs(y) && x < -80f -> TriageAction.DELETE
                abs(x) > abs(y) && x > 80f -> TriageAction.KEEP
                abs(y) >= abs(x) && y < -80f -> TriageAction.TIMER_UP
                abs(y) >= abs(x) && y > 80f && downLabel != null -> TriageAction.TIMER_DOWN
                else -> null
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = offsetX.value
                translationY = offsetY.value
                rotationZ = (offsetX.value / 35f).coerceIn(-12f, 12f)
            }
            .pointerInput(screenshot.mediaId) {
                detectDragGestures(
                    onDragEnd = {
                        val x = offsetX.value
                        val y = offsetY.value
                        when {
                            abs(x) > abs(y) && x < -dragThreshold -> onSwipeAction(TriageAction.DELETE)
                            abs(x) > abs(y) && x > dragThreshold -> onSwipeAction(TriageAction.KEEP)
                            abs(y) >= abs(x) && y < -dragThreshold -> onSwipeAction(TriageAction.TIMER_UP)
                            abs(y) >= abs(x) && y > dragThreshold && downLabel != null -> {
                                onSwipeAction(TriageAction.TIMER_DOWN)
                            }
                            else -> {
                                val springSpec = spring<Float>(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                                scope.launch { offsetX.animateTo(0f, springSpec) }
                                scope.launch { offsetY.animateTo(0f, springSpec) }
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { offsetX.animateTo(0f) }
                        scope.launch { offsetY.animateTo(0f) }
                    }
                ) { change, dragAmount ->
                    change.consume()
                    scope.launch {
                        offsetX.snapTo(offsetX.value + dragAmount.x)
                        offsetY.snapTo(offsetY.value + dragAmount.y)
                    }
                }
            }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = bitmap
            if (bmp != null) {
                val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = screenshot.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(20.dp))
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onShare)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSavePdf)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.PictureAsPdf,
                            contentDescription = "Save as PDF",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            ) {
                Text(
                    text = dateFormatter.format(Date(screenshot.dateAddedSeconds * 1000L)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            previewAction?.let { action ->
                val (badgeText, badgeColor) = when (action) {
                    TriageAction.DELETE -> (if (deletionMode == DeletionMode.BIN) "MOVE TO BIN" else "DELETE") to Color(0xFFE57373)
                    TriageAction.KEEP -> "KEEP" to Color(0xFF81D891)
                    TriageAction.TIMER_UP -> upLabel.uppercase() to MaterialTheme.colorScheme.primary
                    TriageAction.TIMER_DOWN -> (downLabel ?: upLabel).uppercase() to MaterialTheme.colorScheme.primary
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = badgeColor,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp)
                ) {
                    Text(
                        text = badgeText,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeActionButton(
    icon: @Composable () -> Unit,
    containerColor: Color,
    label: String,
    hint: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = if (enabled) containerColor else containerColor.copy(alpha = 0.4f),
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onClick)
        ) {
            Box(contentAlignment = Alignment.Center) {
                icon()
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
