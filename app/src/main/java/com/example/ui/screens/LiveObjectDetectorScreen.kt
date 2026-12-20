package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.core.performance.UiPerformanceTier
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.DetectionBox
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.theme.VaultTheme
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-time on-device Live Visual Object Detection screen backed by Jetpack CameraX
 * and the user's installed `.tflite` (SSD MobileNet / YOLO) or `.onnx` (YOLO) detector.
 *
 * Strictly gated: camera analysis activates ONLY when a real detection model is installed
 * and loaded — never displays fake or simulated bounding boxes.
 * Automatically throttles frame rate based on the device's [UiPerformanceTier] so both
 * low-end and flagship phones stay responsive without overheating or jank.
 */
@Composable
fun LiveObjectDetectorScreen(
    detectionModels: List<InstalledModelEntity>,
    activeDetectorModelId: String?,
    detectorStatus: String,
    isLoadingModel: Boolean,
    onSelectModel: (InstalledModelEntity) -> Unit,
    onAnalyzeFrame: (Bitmap, Float) -> Result<List<DetectionBox>>,
    onOpenHubForDetection: () -> Unit,
    onOpenVault: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = VaultTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val perf = LocalUiPerformanceProfile.current

    BackHandler { onClose() }

    val minIntervalMs = remember(perf.tier) {
        when (perf.tier) {
            UiPerformanceTier.TIER_ULTRA_LITE -> 333L // ~3 FPS ultra-cool
            UiPerformanceTier.TIER_LOW -> 240L      // ~4 FPS anti-lag
            UiPerformanceTier.TIER_BALANCED -> 125L // ~8 FPS smooth
            UiPerformanceTier.TIER_HIGH -> 66L      // ~15 FPS flagship
        }
    }

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPerm = granted
    }

    var useFrontCamera by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var scoreThreshold by remember { mutableFloatStateOf(0.40f) }
    var liveBoxes by remember { mutableStateOf<List<DetectionBox>>(emptyList()) }
    var lastLatencyMs by remember { mutableLongStateOf(0L) }
    var liveFps by remember { mutableFloatStateOf(0f) }
    var frameCounter by remember { mutableIntStateOf(0) }
    var analyzerError by remember { mutableStateOf<String?>(null) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }

    val modelLoaded = activeDetectorModelId != null && detectionModels.any { it.id == activeDetectorModelId }

    LaunchedEffect(detectionModels, activeDetectorModelId) {
        if (activeDetectorModelId == null && detectionModels.isNotEmpty() && !isLoadingModel) {
            onSelectModel(detectionModels.first())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("live_detector_back_btn"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back to Studio",
                        tint = colors.inkPrimary,
                    )
                }
                Column {
                    Text(
                        text = "Live Object Vision",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = if (modelLoaded) {
                            "${perf.tier.label} · ${1000L / minIntervalMs} FPS cap"
                        } else {
                            "Requires real .tflite / .onnx detector"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.slateSecondary,
                    )
                }
            }
            if (modelLoaded && hasCameraPerm) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(
                        onClick = {
                            torchEnabled = !torchEnabled
                            runCatching { activeCamera?.cameraControl?.enableTorch(torchEnabled) }
                        },
                        modifier = Modifier.testTag("live_detector_torch_btn"),
                    ) {
                        Icon(
                            imageVector = if (torchEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                            contentDescription = "Toggle flashlight",
                            tint = if (torchEnabled) colors.accentTeal else colors.inkPrimary,
                        )
                    }
                    IconButton(
                        onClick = {
                            useFrontCamera = !useFrontCamera
                            torchEnabled = false
                        },
                        modifier = Modifier.testTag("live_detector_flip_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Cameraswitch,
                            contentDescription = "Switch camera",
                            tint = colors.inkPrimary,
                        )
                    }
                }
            }
        }

        // Model selector strip (when models are installed)
        if (detectionModels.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(detectionModels, key = { it.id }) { model ->
                    val selected = model.id == activeDetectorModelId
                    Surface(
                        onClick = { onSelectModel(model) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) colors.actionBg else colors.sandSurface,
                        border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live_detector_model_${model.id}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        ) {
                            Text(
                                text = model.displayName.take(26),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = if (selected) colors.actionFg else colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Main viewport: strictly gated behind real model + camera permission
        when {
            detectionModels.isEmpty() -> {
                CreamCard(modifier = Modifier.fillMaxWidth().testTag("live_detector_empty_card")) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CenterFocusWeak,
                            contentDescription = "No detection model",
                            tint = colors.mutedCaption,
                            modifier = Modifier.size(48.dp),
                        )
                        Text(
                            text = "No Object Detection Model Installed",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "Live camera detection only turns on when a real SSD MobileNet (.tflite) or YOLO (.onnx / .tflite) detector is downloaded and loaded locally.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.slateSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GunmetalButton(
                                text = "Find Detector Models",
                                onClick = onOpenHubForDetection,
                                modifier = Modifier.weight(1f).testTag("live_detector_find_hub_btn"),
                            )
                            TextButton(
                                onClick = onOpenVault,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("live_detector_open_vault_btn"),
                            ) {
                                Text("Open Vault")
                            }
                        }
                    }
                }
            }

            !hasCameraPerm -> {
                CreamCard(modifier = Modifier.fillMaxWidth().testTag("live_detector_permission_card")) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VideocamOff,
                            contentDescription = "Camera permission required",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = "Camera Access Needed",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        Text(
                            text = "Frames stay 100% on-device in memory for real-time detection and are never saved or uploaded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.slateSecondary,
                            textAlign = TextAlign.Center,
                        )
                        GunmetalButton(
                            text = "Allow Camera",
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier.fillMaxWidth().testTag("live_detector_allow_cam_btn"),
                        )
                    }
                }
            }

            else -> {
                val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
                val busyFlag = remember { AtomicBoolean(false) }
                var lastRunTimeMs by remember { mutableLongStateOf(0L) }
                var fpsWindowStartMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                var fpsWindowFrames by remember { mutableIntStateOf(0) }

                DisposableEffect(Unit) {
                    onDispose {
                        runCatching { analysisExecutor.shutdown() }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black)
                        .testTag("live_detector_viewport"),
                ) {
                    val previewView = remember {
                        PreviewView(context).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
                    }

                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )

                    LaunchedEffect(useFrontCamera, modelLoaded, isPaused, minIntervalMs, scoreThreshold) {
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                        cameraProviderFuture.addListener({
                            runCatching {
                                val provider = cameraProviderFuture.get()
                                provider.unbindAll()

                                val preview = Preview.Builder().build().also {
                                    it.setSurfaceProvider(previewView.surfaceProvider)
                                }

                                val selector = if (useFrontCamera) {
                                    CameraSelector.DEFAULT_FRONT_CAMERA
                                } else {
                                    CameraSelector.DEFAULT_BACK_CAMERA
                                }

                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                                    .build()

                                analysis.setAnalyzer(analysisExecutor) { proxy ->
                                    try {
                                        if (isPaused || !modelLoaded) return@setAnalyzer
                                        val now = System.currentTimeMillis()
                                        if (now - lastRunTimeMs < minIntervalMs) return@setAnalyzer
                                        if (!busyFlag.compareAndSet(false, true)) return@setAnalyzer
                                        lastRunTimeMs = now
                                        try {
                                            val plane = proxy.planes[0]
                                            val bmp = Bitmap.createBitmap(
                                                proxy.width,
                                                proxy.height,
                                                Bitmap.Config.ARGB_8888,
                                            )
                                            bmp.copyPixelsFromBuffer(plane.buffer)
                                            val rot = proxy.imageInfo.rotationDegrees
                                            val oriented = if (rot != 0 || useFrontCamera) {
                                                val m = Matrix().apply {
                                                    if (rot != 0) postRotate(rot.toFloat())
                                                    if (useFrontCamera) postScale(-1f, 1f)
                                                }
                                                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                                                    if (it !== bmp) bmp.recycle()
                                                }
                                            } else bmp

                                            val t0 = System.currentTimeMillis()
                                            val res = onAnalyzeFrame(oriented, scoreThreshold)
                                            val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                                            oriented.recycle()

                                            res.fold(
                                                onSuccess = { boxes ->
                                                    fpsWindowFrames++
                                                    val elapsedWin = System.currentTimeMillis() - fpsWindowStartMs
                                                    val computedFps = if (elapsedWin >= 600L) {
                                                        val f = fpsWindowFrames * 1000f / elapsedWin
                                                        fpsWindowStartMs = System.currentTimeMillis()
                                                        fpsWindowFrames = 0
                                                        f
                                                    } else liveFps
                                                    ContextCompat.getMainExecutor(context).execute {
                                                        liveBoxes = boxes
                                                        lastLatencyMs = dt
                                                        liveFps = computedFps
                                                        frameCounter++
                                                        analyzerError = null
                                                    }
                                                },
                                                onFailure = { err ->
                                                    ContextCompat.getMainExecutor(context).execute {
                                                        analyzerError = err.message ?: "Detection error"
                                                    }
                                                },
                                            )
                                        } finally {
                                            busyFlag.set(false)
                                        }
                                    } finally {
                                        proxy.close()
                                    }
                                }

                                activeCamera = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    selector,
                                    preview,
                                    analysis,
                                )
                            }.onFailure { err ->
                                analyzerError = "Camera bind failed: ${err.message ?: err.javaClass.simpleName}"
                            }
                        }, ContextCompat.getMainExecutor(context))
                    }

                    // Live Bounding-Box Overlay Canvas
                    val boxAccent = colors.accentTeal
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        for (box in liveBoxes) {
                            val left = box.leftNorm * size.width
                            val top = box.topNorm * size.height
                            val right = box.rightNorm * size.width
                            val bottom = box.bottomNorm * size.height
                            val w = (right - left).coerceAtLeast(4f)
                            val h = (bottom - top).coerceAtLeast(4f)
                            drawRoundRect(
                                color = boxAccent,
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(10f, 10f),
                                style = Stroke(width = 4f),
                            )
                        }
                    }

                    // Top live HUD pill
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.65f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Videocam,
                                contentDescription = "Live detection active",
                                tint = if (isPaused) Color.LightGray else colors.accentTeal,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = when {
                                    isLoadingModel -> "Loading detector…"
                                    isPaused -> "Paused"
                                    else -> String.format(
                                        Locale.US,
                                        "%d objects · %d ms · %.1f fps",
                                        liveBoxes.size,
                                        lastLatencyMs,
                                        liveFps,
                                    )
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                        }
                    }

                    // Bottom detected labels strip
                    if (liveBoxes.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(liveBoxes.take(6)) { box ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color.Black.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, colors.accentTeal),
                                ) {
                                    Text(
                                        text = "${box.label} ${(box.confidence * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Controls card
                CreamCard {
                    val statusLine = analyzerError ?: detectorStatus
                    if (statusLine.isNotBlank()) {
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (analyzerError != null) colors.blockedFg else colors.slateSecondary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Confidence threshold: ${(scoreThreshold * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary,
                        )
                        Surface(
                            onClick = { isPaused = !isPaused },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isPaused) colors.actionBg else colors.sandSurface,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("live_detector_pause_btn"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                                    contentDescription = if (isPaused) "Resume detection" else "Pause detection",
                                    tint = if (isPaused) colors.actionFg else colors.inkPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (isPaused) "Resume" else "Pause",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isPaused) colors.actionFg else colors.inkPrimary,
                                )
                            }
                        }
                    }
                    Slider(
                        value = scoreThreshold,
                        onValueChange = { scoreThreshold = it },
                        valueRange = 0.20f..0.85f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.actionBg,
                            activeTrackColor = colors.actionBg,
                            inactiveTrackColor = colors.sandSurface,
                        ),
                    )
                }
            }
        }
    }
}
