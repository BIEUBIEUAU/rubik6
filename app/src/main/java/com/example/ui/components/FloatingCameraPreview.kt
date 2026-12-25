package com.example.ui.components

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.camera.CameraManager
import com.example.camera.CameraUiStatus
import com.example.camera.VideoRecordingManager
import com.example.data.PipCorner
import com.example.data.PipLayoutConfig
import com.example.data.PipSizePreset
import com.example.data.VideoQualityOption
import com.example.ui.theme.BorderFocus
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.OnNeonDark
import com.example.ui.theme.RecordAmber
import com.example.ui.theme.SignalRed
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-width CameraX stage supporting CameraX 1.5.0 ConcurrentCamera dual-video composition:
 *   - Primary layer: full view
 *   - Secondary layer: draggable/snappable 4-corner hand/cube PiP with independent size & live hardware zoom
 */
@Composable
fun DualCameraStage(
    cameraManager: CameraManager,
    videoManager: VideoRecordingManager,
    cameraStatus: CameraUiStatus,
    videoQuality: VideoQualityOption,
    dualCameraEnabled: Boolean,
    dualSwapPrimary: Boolean,
    pipLayout: PipLayoutConfig,
    secondaryZoomLinear: Float,
    secondaryZoomRatio: Float,
    isRunning: Boolean,
    onToggleDualMode: () -> Unit,
    onSwapPrimary: () -> Unit,
    onPipLayoutChanged: (PipLayoutConfig) -> Unit,
    onSecondaryZoomChanged: (Float) -> Unit,
    onHidePreview: () -> Unit,
    onTurnOffCamera: () -> Unit,
    onStagePressDown: () -> Unit = {},
    onStageRelease: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    var adjustMode by remember { mutableStateOf(false) }
    var draftLayout by remember(pipLayout) { mutableStateOf(pipLayout.clamped()) }
    var draftZoom by remember(secondaryZoomLinear) { mutableFloatStateOf(secondaryZoomLinear.coerceIn(0f, 1f)) }

    LaunchedEffect(isRunning) {
        if (isRunning) adjustMode = false
    }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    // Bind strictly once per foreground start and unbind on stop/destroy.
    // CameraManager deduplicates identical configs so dragging doesn't rebind until release.
    DisposableEffect(lifecycleOwner, videoQuality, dualCameraEnabled, dualSwapPrimary, pipLayout) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    cameraManager.bindCamera(
                        lifecycleOwner = lifecycleOwner,
                        previewView = previewView,
                        qualityOption = videoQuality,
                        dualCameraEnabled = dualCameraEnabled,
                        dualSwapPrimary = dualSwapPrimary,
                        pipLayout = pipLayout,
                        secondaryLinearZoom = secondaryZoomLinear,
                        onBeforeUnbind = { videoManager.stopStraySessionImmediately() },
                    )
                }
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                    cameraManager.unbind { videoManager.stopStraySessionImmediately() }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cameraManager.unbind { videoManager.stopStraySessionImmediately() }
        }
    }

    val isRecording = cameraStatus is CameraUiStatus.Recording
    val isDualActive = when (cameraStatus) {
        is CameraUiStatus.Ready -> cameraStatus.isDualActive
        is CameraUiStatus.Recording -> cameraStatus.isDualActive
        else -> false
    }
    val fallbackReason = (cameraStatus as? CameraUiStatus.Ready)?.dualFallbackReason
    val recordingSupported = (cameraStatus as? CameraUiStatus.Ready)?.recordingSupported ?: true

    var recElapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(cameraStatus) {
        if (cameraStatus is CameraUiStatus.Recording) {
            while (true) {
                recElapsedSec = ((SystemClock.elapsedRealtimeNanos() - cameraStatus.startedAtNanos) / 1_000_000_000L)
                    .coerceAtLeast(0L)
                delay(250L)
            }
        } else {
            recElapsedSec = 0L
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "rec_pulse_stage")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "rec_alpha_stage",
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("dual_camera_stage"),
        shape = RoundedCornerShape(20.dp),
        color = SurfaceCard,
        border = BorderStroke(
            width = if (isRecording) 2.dp else if (adjustMode) 1.5.dp else 1.dp,
            color = when {
                isRecording -> SignalRed
                adjustMode -> NeonCyan
                else -> BorderFocus
            },
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val stageWpx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
            val stageHpx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp)),
            )

            // Touch pad layer excluding HUD bars (disabled while user is adjusting PiP!)
            if (!adjustMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 42.dp, bottom = if (isRunning) 0.dp else 52.dp)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = true)
                                onStagePressDown()
                                waitForUpOrCancellation()
                                onStageRelease()
                            }
                        },
                )
            }

            // Active normalized box for label & drag handle
            val activeLayout = if (adjustMode) draftLayout else pipLayout
            val rect = activeLayout.toNormalizedRect()
            val pipLeftPx = rect[0] * stageWpx
            val pipTopPx = rect[1] * stageHpx
            val pipWpx = rect[2] * stageWpx
            val pipHpx = rect[3] * stageHpx

            // Interactive drag-to-position outline when CĂN GÓC mode is active
            if (adjustMode && !isRunning) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(pipLeftPx.roundToInt(), pipTopPx.roundToInt()) }
                        .size(
                            width = with(density) { pipWpx.toDp() },
                            height = with(density) { pipHpx.toDp() },
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(NeonCyan.copy(alpha = 0.14f))
                        .border(2.dp, NeonCyan, RoundedCornerShape(10.dp))
                        .pointerInput(stageWpx, stageHpx) {
                            detectDragGestures(
                                onDragEnd = {
                                    onPipLayoutChanged(draftLayout.clamped())
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    // Convert pixel drag delta to NDC delta (X: +right, Y: +up)
                                    val dxNdc = (dragAmount.x / stageWpx) * 2f
                                    val dyNdc = -(dragAmount.y / stageHpx) * 2f
                                    draftLayout = draftLayout.copy(
                                        offsetX = draftLayout.offsetX + dxNdc,
                                        offsetY = draftLayout.offsetY + dyNdc,
                                    ).clamped()
                                },
                            )
                        }
                        .testTag("pip_drag_frame"),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.68f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.OpenWith, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(14.dp))
                            Text(
                                text = "Kéo vị trí",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = TextPrimary,
                            )
                        }
                    }
                }
            } else if (isDualActive) {
                // Compact label sitting just inside the bottom-left corner of the active secondary PiP
                val tagTopDp = with(density) { (pipTopPx + pipHpx).toDp() }
                val tagLeftDp = with(density) { pipLeftPx.toDp() }
                val placeAbove = rect[1] + rect[3] > 0.72f
                Box(
                    modifier = Modifier
                        .offset(
                            x = (tagLeftDp + 4.dp).coerceAtLeast(6.dp),
                            y = if (placeAbove) (with(density) { pipTopPx.toDp() } - 22.dp).coerceAtLeast(36.dp)
                            else (tagTopDp + 3.dp),
                        )
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color.Black.copy(alpha = 0.64f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    val zoomTag = if (secondaryZoomRatio > 1.05f) String.format(Locale.US, " %.1fx", secondaryZoomRatio) else ""
                    Text(
                        text = (if (dualSwapPrimary) "TRƯỚC" else "TAY/CUBE") + zoomTag,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JetBrainsMonoFamily,
                        ),
                        color = NeonCyan,
                    )
                }
            }

            if (cameraStatus is CameraUiStatus.Error) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.82f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.Videocam, contentDescription = null, tint = SignalRed, modifier = Modifier.size(28.dp))
                    Text(
                        text = cameraStatus.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // Top status bar: REC badge + Dual/Single status + honest fallback notice
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.68f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (isRecording) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .alpha(pulseAlpha)
                                    .clip(CircleShape)
                                    .background(SignalRed)
                            )
                            Text(
                                text = String.format(Locale.US, "REC %02d:%02d", recElapsedSec / 60, recElapsedSec % 60),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.sp),
                                color = TextPrimary,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isDualActive) NeonGreen else NeonCyan)
                            )
                            Text(
                                text = if (isDualActive) "KÉP • ${videoQuality.code}" else "ĐƠN • ${videoQuality.code}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.sp),
                                color = TextPrimary,
                            )
                        }
                    }
                }

                if (!recordingSupported && !isRunning) {
                    Surface(
                        color = RecordAmber.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RecordAmber.copy(alpha = 0.55f)),
                    ) {
                        Text(
                            text = "Chỉ xem trước (thiếu codec quay)",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = RecordAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                } else if (!isDualActive && fallbackReason != null && dualCameraEnabled && !isRunning) {
                    Surface(
                        color = RecordAmber.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RecordAmber.copy(alpha = 0.55f)),
                    ) {
                        Text(
                            text = "Máy chưa hỗ trợ cam kép",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = RecordAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    Surface(
                        color = Color.Black.copy(alpha = 0.58f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = if (isDualActive) {
                                if (dualSwapPrimary) "Chính: Sau • Phụ: Trước" else "Chính: Trước • Phụ: Sau"
                            } else {
                                if (cameraManager.usingFrontCamera) "Camera trước" else "Camera sau"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = TextPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // On-screen Quick Adjust Panel (4 corners + size presets + live secondary zoom)
            AnimatedVisibility(
                visible = adjustMode && !isRunning,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 8.dp, end = 8.dp, bottom = 54.dp),
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.84f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().testTag("pip_adjust_panel"),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Row 1: 4 quick corners
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            PipCorner.entries.forEach { corner ->
                                val target = draftLayout.snappedToCorner(corner)
                                val isClose = abs(draftLayout.offsetX - target.offsetX) < 0.08f &&
                                    abs(draftLayout.offsetY - target.offsetY) < 0.08f
                                Surface(
                                    onClick = {
                                        draftLayout = target
                                        onPipLayoutChanged(target)
                                    },
                                    color = if (isClose) NeonCyan.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(0.8.dp, if (isClose) NeonCyan else Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pip_corner_${corner.code}"),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = corner.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = if (isClose) NeonCyan else TextPrimary,
                                        )
                                    }
                                }
                            }
                        }

                        // Row 2: Size presets + Done button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Cỡ:", style = MaterialTheme.typography.labelSmall, color = TextPrimary.copy(alpha = 0.7f))
                            PipSizePreset.entries.forEach { preset ->
                                val isSel = abs(draftLayout.scaleX - preset.scaleX) < 0.04f
                                Surface(
                                    onClick = {
                                        val resized = draftLayout.resizedTo(preset)
                                        draftLayout = resized
                                        onPipLayoutChanged(resized)
                                    },
                                    color = if (isSel) NeonGreen.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(0.8.dp, if (isSel) NeonGreen else Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pip_size_${preset.code}"),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = if (isSel) NeonGreen else TextPrimary,
                                        )
                                    }
                                }
                            }
                            Surface(
                                onClick = { adjustMode = false },
                                color = NeonCyan,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(48.dp).testTag("pip_adjust_done_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = "Xong", tint = OnNeonDark, modifier = Modifier.size(16.dp))
                                    Text("Xong", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = OnNeonDark)
                                }
                            }
                        }

                        // Row 3: Live hardware zoom slider for the secondary hand/cube lens
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.ZoomIn, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
                            Text(
                                text = String.format(Locale.US, "%.1fx", secondaryZoomRatio),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = NeonCyan,
                                modifier = Modifier.width(34.dp),
                            )
                            Slider(
                                value = draftZoom,
                                onValueChange = { z ->
                                    draftZoom = z
                                    cameraManager.updateSecondaryZoom(z)
                                },
                                onValueChangeFinished = {
                                    onSecondaryZoomChanged(draftZoom)
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = NeonCyan,
                                    activeTrackColor = NeonCyan,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                ),
                                modifier = Modifier.weight(1f).testTag("pip_zoom_slider"),
                            )
                        }
                    }
                }
            }

            // Bottom quick controls
            if (!isRunning) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.56f)),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onToggleDualMode,
                        modifier = Modifier.weight(1f).testTag("camera_toggle_dual_button"),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Cameraswitch,
                                contentDescription = "Bật/tắt chế độ camera kép",
                                tint = if (dualCameraEnabled) NeonGreen else TextPrimary,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(
                                text = if (dualCameraEnabled) "KÉP" else "ĐƠN",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                color = if (dualCameraEnabled) NeonGreen else TextPrimary,
                            )
                        }
                    }
                    IconButton(
                        onClick = { adjustMode = !adjustMode },
                        modifier = Modifier.weight(1f).testTag("camera_adjust_pip_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Chỉnh vị trí, cỡ và zoom camera phụ",
                            tint = if (adjustMode) NeonCyan else TextPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onSwapPrimary,
                        modifier = Modifier.weight(1f).testTag("camera_swap_lens_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FlipCameraAndroid,
                            contentDescription = "Đổi camera chính/phụ",
                            tint = NeonCyan,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onHidePreview,
                        modifier = Modifier.weight(1f).testTag("camera_hide_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VisibilityOff,
                            contentDescription = "Ẩn khung camera",
                            tint = TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onTurnOffCamera,
                        modifier = Modifier.weight(1f).testTag("camera_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Tắt camera",
                            tint = SignalRed,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}
