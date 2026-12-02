package com.mihomoturbo.phone.ui.subscriptions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Size
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 轻量化二维码扫码页（基于 CameraX + ZXing Core，支持闪光灯与相册选图识别）。
 */
@Composable
fun QrScannerScreen(
    onCodeScanned: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = MihomoTheme.colors
    val coroutineScope = rememberCoroutineScope()
    val currentOnCodeScanned by rememberUpdatedState(onCodeScanned)
    val currentOnClose by rememberUpdatedState(onClose)

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val deliveredOnce = remember { AtomicBoolean(false) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    SyncQrFullscreenDialogSystemBars(isDark = hasCameraPermission || colors.isDark)
    var permissionRequested by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var decodingGallery by remember { mutableStateOf(false) }

    val deliverScanResult: (String) -> Unit = remember {
        { rawText ->
            val trimmed = rawText.trim()
            if (trimmed.isNotEmpty() && deliveredOnce.compareAndSet(false, true)) {
                mainHandler.post {
                    currentOnCodeScanned(trimmed)
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
        if (!granted) {
            statusError = null
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            decodingGallery = true
            statusError = null
            val decoded = withContext(Dispatchers.Default) {
                decodeQrFromGalleryUri(context, uri)
            }
            decodingGallery = false
            if (!decoded.isNullOrBlank()) {
                deliverScanResult(decoded)
            } else {
                statusError = "未在所选图片中识别到有效二维码，请更换清晰图片重试"
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(statusError) {
        if (statusError != null) {
            delay(3600L)
            statusError = null
        }
    }

    BackHandler(onBack = { currentOnClose() })

    if (!hasCameraPermission) {
        QrPermissionDeniedView(
            decodingGallery = decodingGallery,
            statusError = statusError,
            onRequestPermission = {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            },
            onOpenAppSettings = {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            },
            onPickFromGallery = {
                galleryLauncher.launch("image/*")
            },
            onClose = { currentOnClose() },
            modifier = modifier,
        )
        return
    }

    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, hasCameraPermission, previewView) {
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        var activeProvider: ProcessCameraProvider? = null
        var disposed = false

        val listener = Runnable {
            if (disposed) return@Runnable
            runCatching {
                val cameraProvider = cameraProviderFuture.get()
                activeProvider = cameraProvider

                val cameraSelector = when {
                    cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    }
                    else -> {
                        cameraError = "未检测到可用摄像头，可直接点击右上角从相册选图识别"
                        return@runCatching
                    }
                }

                val preview = Preview.Builder()
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                val analyzer = QrYuvAnalyzer(
                    isDelivered = { deliveredOnce.get() },
                    onDecoded = deliverScanResult,
                )
                imageAnalysis.setAnalyzer(analysisExecutor, analyzer)

                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    preview,
                    imageAnalysis,
                )
                boundCamera = camera
                hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                cameraError = null
            }.onFailure {
                cameraError = "无法启动相机预览，请返回重试或改用相册选图识别"
            }
        }

        cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed = true
            runCatching {
                if (torchEnabled) {
                    boundCamera?.cameraControl?.enableTorch(false)
                }
            }
            boundCamera = null
            hasFlashUnit = false
            torchEnabled = false
            runCatching { activeProvider?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF09090B)),
    ) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize(),
        )

        ScannerReticleOverlay(
            modifier = Modifier.fillMaxSize(),
        )

        // 顶部半透明操作栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ScannerOverlayActionButton(
                icon = MihomoIcons.ChevronLeft,
                contentDescription = "返回",
                onClick = { currentOnClose() },
            )

            Text(
                text = "扫一扫",
                color = Color(0xFFF4F4F5),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScannerOverlayActionButton(
                    icon = MihomoIcons.Image,
                    contentDescription = "从相册识别",
                    enabled = !decodingGallery,
                    onClick = { galleryLauncher.launch("image/*") },
                )

                if (hasFlashUnit) {
                    ScannerOverlayActionButton(
                        icon = MihomoIcons.Flashlight,
                        contentDescription = if (torchEnabled) "关闭闪光灯" else "开启闪光灯",
                        active = torchEnabled,
                        onClick = {
                            val next = !torchEnabled
                            torchEnabled = next
                            boundCamera?.cameraControl?.enableTorch(next)
                        },
                    )
                }
            }
        }

        // 底部引导文案与解码状态反馈
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp)
                .align(Alignment.BottomCenter),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (decodingGallery) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC111114))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.6.dp,
                        color = Color(0xFF60A5FA),
                    )
                    Text(
                        text = "正在识别相册图片中的二维码...",
                        color = Color(0xFFF4F4F5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            val bannerText = cameraError ?: statusError
            AnimatedVisibility(
                visible = !bannerText.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                if (!bannerText.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xE618181C))
                            .border(1.dp, Color(0xFFFB7185).copy(alpha = 0.40f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MihomoIcons.AlertCircle,
                            contentDescription = null,
                            tint = Color(0xFFFB7185),
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = bannerText,
                            color = Color(0xFFF4F4F5),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Text(
                text = "将订阅链接、节点或配置二维码置于取景框内",
                color = Color(0xFFD4D4D8),
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x99111114))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .clickable(
                        enabled = !decodingGallery,
                        role = Role.Button,
                        onClick = { galleryLauncher.launch("image/*") },
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = MihomoIcons.Image,
                    contentDescription = null,
                    tint = Color(0xFFF4F4F5),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "从相册选择二维码图片",
                    color = Color(0xFFF4F4F5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun ScannerOverlayActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = if (active) Color(0xFF3B82F6).copy(alpha = 0.28f) else Color(0x99111114)
    val borderColor = if (active) Color(0xFF60A5FA).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.16f)
    val tint = if (active) Color(0xFF60A5FA) else Color(0xFFF4F4F5)

    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun ScannerReticleOverlay(
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "qrScanLine")
    val scanProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "scanLineY",
    )

    val accentColor = Color(0xFF60A5FA)

    Canvas(modifier = modifier) {
        val frameSize = minOf(size.width * 0.68f, size.height * 0.42f, 256.dp.toPx())
        val left = (size.width - frameSize) / 2f
        val top = (size.height - frameSize) / 2f - 20.dp.toPx()
        val right = left + frameSize
        val bottom = top + frameSize
        val cornerRadiusPx = 12.dp.toPx()

        // 外部克制半透明遮罩（中间镂空取景区域）
        val scrimPath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    rect = Rect(left, top, right, bottom),
                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                ),
            )
        }
        drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.56f))

        // 1dp 细线取景框
        drawRoundRect(
            color = Color.White.copy(alpha = 0.32f),
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
        )

        // 四角克制 L 形精密标线
        val cornerLen = 22.dp.toPx()
        val cornerStroke = 2.dp.toPx()
        val inset = 1.dp.toPx()
        val cLeft = left - inset
        val cTop = top - inset
        val cRight = right + inset
        val cBottom = bottom + inset

        // 左上
        drawLine(accentColor, Offset(cLeft, cTop + cornerLen), Offset(cLeft, cTop), cornerStroke, StrokeCap.Round)
        drawLine(accentColor, Offset(cLeft, cTop), Offset(cLeft + cornerLen, cTop), cornerStroke, StrokeCap.Round)
        // 右上
        drawLine(accentColor, Offset(cRight - cornerLen, cTop), Offset(cRight, cTop), cornerStroke, StrokeCap.Round)
        drawLine(accentColor, Offset(cRight, cTop), Offset(cRight, cTop + cornerLen), cornerStroke, StrokeCap.Round)
        // 左下
        drawLine(accentColor, Offset(cLeft, cBottom - cornerLen), Offset(cLeft, cBottom), cornerStroke, StrokeCap.Round)
        drawLine(accentColor, Offset(cLeft, cBottom), Offset(cLeft + cornerLen, cBottom), cornerStroke, StrokeCap.Round)
        // 右下
        drawLine(accentColor, Offset(cRight - cornerLen, cBottom), Offset(cRight, cBottom), cornerStroke, StrokeCap.Round)
        drawLine(accentColor, Offset(cRight, cBottom), Offset(cRight, cBottom - cornerLen), cornerStroke, StrokeCap.Round)

        // 细微扫描光束线
        val lineInset = 12.dp.toPx()
        val lineY = top + lineInset + (frameSize - lineInset * 2f) * scanProgress
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    accentColor.copy(alpha = 0.85f),
                    Color.Transparent,
                ),
                startX = left + lineInset,
                endX = right - lineInset,
            ),
            start = Offset(left + lineInset, lineY),
            end = Offset(right - lineInset, lineY),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun QrPermissionDeniedView(
    decodingGallery: Boolean,
    statusError: String?,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onPickFromGallery: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.rootBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.insetBg)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MihomoIcons.ChevronLeft,
                    contentDescription = "返回",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = "扫一扫",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(20.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.insetBg)
                            .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MihomoIcons.QrCode,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Text(
                        text = "需要相机权限进行扫码",
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )

                    Text(
                        text = "授予相机权限后可直接扫描订阅链接、代理节点或 VPN 配置二维码；您也可以无需相机权限直接从相册选图识别。",
                        color = colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )

                    if (!statusError.isNullOrBlank()) {
                        MihomoInlineBanner(
                            text = statusError,
                            tone = SemanticTone.Rose,
                            icon = MihomoIcons.AlertCircle,
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    MihomoButton(
                        text = "授予相机权限",
                        onClick = onRequestPermission,
                        variant = MihomoButtonVariant.Primary,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    MihomoButton(
                        text = "从相册识别二维码",
                        onClick = onPickFromGallery,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Image,
                        loading = decodingGallery,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MihomoButton(
                            text = "系统权限设置",
                            onClick = onOpenAppSettings,
                            variant = MihomoButtonVariant.Ghost,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                        MihomoButton(
                            text = "返回",
                            onClick = onClose,
                            variant = MihomoButtonVariant.Ghost,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private class QrYuvAnalyzer(
    private val isDelivered: () -> Boolean,
    private val onDecoded: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    private val reader = createQrReader()
    private var yBuffer: ByteArray = ByteArray(0)

    override fun analyze(imageProxy: ImageProxy) {
        try {
            if (isDelivered()) return
            val width = imageProxy.width
            val height = imageProxy.height
            if (width <= 0 || height <= 0 || imageProxy.planes.isEmpty()) return

            val yPlane = imageProxy.planes[0]
            val requiredSize = width * height
            if (yBuffer.size != requiredSize) {
                yBuffer = ByteArray(requiredSize)
            }

            copyLumaPlane(
                plane = yPlane,
                width = width,
                height = height,
                output = yBuffer,
            )

            val source = PlanarYUVLuminanceSource(
                yBuffer,
                width,
                height,
                0,
                0,
                width,
                height,
                false,
            )

            val decoded = decodeLuminanceSource(reader, source)
            if (!decoded.isNullOrBlank()) {
                onDecoded(decoded)
            }
        } catch (_: Throwable) {
            // 单帧解码异常忽略，等待下一帧
        } finally {
            reader.reset()
            imageProxy.close()
        }
    }
}

private fun copyLumaPlane(
    plane: ImageProxy.PlaneProxy,
    width: Int,
    height: Int,
    output: ByteArray,
) {
    val buffer = plane.buffer
    buffer.rewind()
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride

    if (pixelStride == 1 && rowStride == width) {
        buffer.get(output, 0, width * height)
        return
    }

    val rowBuffer = ByteArray(rowStride)
    var outOffset = 0
    for (row in 0 until height) {
        val remaining = buffer.remaining()
        if (remaining <= 0) break
        val bytesToRead = minOf(rowStride, remaining)
        buffer.get(rowBuffer, 0, bytesToRead)
        if (pixelStride == 1) {
            val copyLen = minOf(width, bytesToRead)
            System.arraycopy(rowBuffer, 0, output, outOffset, copyLen)
            outOffset += width
        } else {
            var col = 0
            while (col < width && col * pixelStride < bytesToRead) {
                output[outOffset + col] = rowBuffer[col * pixelStride]
                col++
            }
            outOffset += width
        }
    }
}

private fun createQrReader(): MultiFormatReader {
    val hints = mapOf<DecodeHintType, Any>(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )
    return MultiFormatReader().apply {
        setHints(hints)
    }
}

private fun decodeLuminanceSource(
    reader: MultiFormatReader,
    source: LuminanceSource,
): String? {
    val hybridResult = runCatching {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull()
    if (!hybridResult.isNullOrBlank()) return hybridResult

    reader.reset()
    val globalResult = runCatching {
        reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
    }.getOrNull()
    if (!globalResult.isNullOrBlank()) return globalResult

    reader.reset()
    return runCatching {
        val inverted = source.invert()
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(inverted))).text
    }.getOrNull()
}

private fun decodeQrFromGalleryUri(context: Context, uri: Uri): String? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    } ?: return null

    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    val maxDim = 1600
    while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
        sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }

    val bitmap = resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, decodeOpts)
    } ?: return null

    return try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)
        val reader = createQrReader()
        try {
            decodeLuminanceSource(reader, source)
        } finally {
            reader.reset()
        }
    } catch (_: Throwable) {
        null
    } finally {
        bitmap.recycle()
    }
}

@Composable
private fun SyncQrFullscreenDialogSystemBars(isDark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        dialogWindow.setDimAmount(0f)
        dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        dialogWindow.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        dialogWindow.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = dialogWindow.attributes
            attrs.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            dialogWindow.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            dialogWindow.isStatusBarContrastEnforced = false
            dialogWindow.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            dialogWindow.statusBarColor = AndroidColor.TRANSPARENT
            @Suppress("DEPRECATION")
            dialogWindow.navigationBarColor = AndroidColor.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(dialogWindow, view)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }
}
