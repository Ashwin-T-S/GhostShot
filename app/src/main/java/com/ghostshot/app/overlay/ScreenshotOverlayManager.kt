package com.ghostshot.app.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.ghostshot.app.data.DetectedScreenshot
import com.ghostshot.app.data.DurationUnit
import com.ghostshot.app.data.TimerPreset
import com.ghostshot.app.deletion.DeletionScheduler
import com.ghostshot.app.export.PdfExporter
import com.ghostshot.app.export.ShareHelper
import com.ghostshot.app.ui.common.BitmapCache
import com.ghostshot.app.ui.theme.GhostShotTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Displays and manages the floating WindowManager pop-up when a new screenshot is detected.
 */
object ScreenshotOverlayManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRootView: FrameLayout? = null
    private var activeLifecycleOwner: OverlayLifecycleOwner? = null

    fun show(
        context: Context,
        screenshot: DetectedScreenshot?,
        presets: List<TimerPreset>
    ) {
        val appContext = context.applicationContext
        if (!Settings.canDrawOverlays(appContext)) return

        mainHandler.post {
            dismissInternal(appContext)

            val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val lifecycleOwner = OverlayLifecycleOwner().apply { onCreate() }

            val container = object : FrameLayout(appContext) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        dismiss(appContext)
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }.apply {
                setViewTreeLifecycleOwner(lifecycleOwner)
                setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                setViewTreeViewModelStoreOwner(lifecycleOwner)
            }

            val composeView = ComposeView(appContext).apply {
                setContent {
                    GhostShotTheme {
                        ScreenshotPopupContent(
                            context = appContext,
                            screenshot = screenshot,
                            presets = presets,
                            onSelectPreset = { preset ->
                                if (screenshot != null) {
                                    CoroutineScope(Dispatchers.IO).launch {
                                        DeletionScheduler.schedule(appContext, screenshot, preset)
                                    }
                                    Toast.makeText(
                                        appContext,
                                        "Scheduled to delete in ${preset.shortLabel}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        appContext,
                                        "Preview: would delete in ${preset.shortLabel}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                dismiss(appContext)
                            },
                            onKeep = {
                                dismiss(appContext)
                            },
                            onShareAndDelete = {
                                if (screenshot != null) {
                                    val oneHour = TimerPreset(
                                        id = -1,
                                        value = 1,
                                        unit = DurationUnit.HOURS,
                                        enabled = true
                                    )
                                    CoroutineScope(Dispatchers.IO).launch {
                                        DeletionScheduler.schedule(appContext, screenshot, oneHour)
                                    }
                                    dismiss(appContext)
                                    ShareHelper.shareImage(appContext, screenshot.mediaUri)
                                    Toast.makeText(
                                        appContext,
                                        "Sharing — scheduled to delete in 1 hour",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        appContext,
                                        "Preview: Share & delete in 1 hour",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    dismiss(appContext)
                                }
                            },
                            onShareOnly = {
                                if (screenshot != null) {
                                    dismiss(appContext)
                                    ShareHelper.shareImage(appContext, screenshot.mediaUri)
                                } else {
                                    Toast.makeText(appContext, "Preview: Share", Toast.LENGTH_SHORT).show()
                                    dismiss(appContext)
                                }
                            },
                            onSavePdf = {
                                if (screenshot != null) {
                                    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                                        val saved = PdfExporter.saveScreenshotAsPdf(
                                            appContext,
                                            screenshot.mediaUri,
                                            screenshot.displayName
                                        )
                                        val msg = if (saved != null) {
                                            "Saved PDF to Downloads/GhostShot"
                                        } else {
                                            "Failed to save PDF"
                                        }
                                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(appContext, "Preview: Save as PDF", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }

            container.addView(composeView)

            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            runCatching {
                lifecycleOwner.onStart()
                windowManager.addView(container, layoutParams)
                activeRootView = container
                activeLifecycleOwner = lifecycleOwner
            }.onFailure {
                lifecycleOwner.onDestroy()
            }
        }
    }

    fun dismiss(context: Context) {
        val appContext = context.applicationContext
        mainHandler.post {
            dismissInternal(appContext)
        }
    }

    private fun dismissInternal(appContext: Context) {
        val view = activeRootView ?: return
        val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        runCatching {
            windowManager.removeViewImmediate(view)
        }
        activeLifecycleOwner?.onDestroy()
        activeRootView = null
        activeLifecycleOwner = null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenshotPopupContent(
    context: Context,
    screenshot: DetectedScreenshot?,
    presets: List<TimerPreset>,
    onSelectPreset: (TimerPreset) -> Unit,
    onKeep: () -> Unit,
    onShareAndDelete: () -> Unit,
    onShareOnly: () -> Unit,
    onSavePdf: () -> Unit
) {
    var thumbnail by remember(screenshot?.mediaUri) { mutableStateOf<Bitmap?>(null) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        visible = true
    }

    LaunchedEffect(screenshot?.mediaUri) {
        val uri = screenshot?.mediaUri ?: return@LaunchedEffect
        thumbnail = BitmapCache.loadUriBitmap(context, uri, 420, 740)
    }

    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 0.58f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "scrimAlpha"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cardScale"
    )

    // Dimmed full-screen scrim; tapping outside dismisses ("Keep")
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onKeep
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        // Card consumes clicks so tapping inside doesn't trigger scrim dismissal
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    alpha = if (visible) 1f else 0f
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Left: Screenshot Thumbnail Preview
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .width(92.dp)
                            .height(162.dp)
                    ) {
                        val bmp = thumbnail
                        if (bmp != null) {
                            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = "Screenshot preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(18.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    }

                    // Right: Header + Prompt + Timer Chips
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "GhostShot",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Delete this screenshot after",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = onKeep,
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Keep screenshot",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (screenshot != null) {
                            Text(
                                text = screenshot.displayName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            maxItemsInEachRow = 2
                        ) {
                            presets.forEach { preset ->
                                Button(
                                    onClick = { onSelectPreset(preset) },
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier.weight(1f, fill = true)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Timer,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .size(14.dp)
                                    )
                                    Text(
                                        text = preset.shortLabel,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onKeep,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Keep")
                        }
                    }
                }

                // Bottom quick-actions row: Share & Delete, Share, Save as PDF
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = onShareAndDelete)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "Share & delete",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Deletes in 1 hour",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onShareOnly,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share screenshot",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = onSavePdf,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PictureAsPdf,
                            contentDescription = "Save as PDF",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
