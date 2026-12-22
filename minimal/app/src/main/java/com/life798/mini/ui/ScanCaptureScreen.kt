package com.life798.mini.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.life798.mini.R
import com.life798.mini.core.AppLog
import com.life798.mini.core.CameraController
import com.life798.mini.scan.WxQrEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 全屏扫码二级路由（SCAN_CAPTURE）。
 *
 * - 进入本路由才自动申请权限并开相机；离开/退后台/识别成功立即断开相机并关灯；
 * - 回前台且仍在栈顶（本页仍在组合中）才自动重启相机；
 * - 预览铺满屏幕（FILL_CENTER），分析整帧 1280×720，每帧必须 `proxy.close()`；
 * - 不画小取景框/方框，只用全屏柔和光带上下扫动；光带不拦截触摸、不遮控件；
 * - 识别成功后先关相机/灯，再由上层把 SCAN_CAPTURE 出栈并进入目标页。
 */
@Composable
fun ScanCaptureScreen(
    onBack: () -> Unit,
    onDecoded: (String) -> ScanTarget?,
    onScanned: (ScanTarget) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MiuixTheme.colorScheme
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    val scanning by CameraController.scanning.collectAsState()

    var permissionGranted by remember { mutableStateOf(hasCameraPermission(context)) }
    var showPermissionPanel by remember { mutableStateOf(!permissionGranted) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    /** null = 相机尚未绑定；false = 已确认无闪光灯；true = 可用 */
    var torchAvailable by remember { mutableStateOf<Boolean?>(null) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }

    // 跨线程标志：用 AtomicBoolean，避免在分析线程里读 Compose State
    val alive = remember { AtomicBoolean(true) }
    val handling = remember { AtomicBoolean(false) }
    val camLock = remember { Mutex() }

    val previewView = if (permissionGranted && !finished) remember(context, permissionGranted) {
        PreviewView(context).apply {
            // FILL_CENTER：铺满屏幕、无黑边；分析始终是完整帧
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    } else null

    fun disableTorchNow() {
        val cam = cameraRef
        if (cam != null) runCatching { cam.cameraControl.enableTorch(false) }
        if (torchOn) AppLog.i("Scan", "手电筒关闭")
        torchOn = false
    }

    fun toggleTorch() {
        if (torchAvailable != true) return
        val cam = cameraRef ?: return
        val next = !torchOn
        runCatching { cam.cameraControl.enableTorch(next) }
            .onSuccess {
                torchOn = next
                AppLog.i("Scan", "手电筒${if (next) "开启" else "关闭"}")
            }
            .onFailure {
                torchOn = false
                AppLog.w("Scan", "手电筒切换失败: ${it.message}")
            }
    }

    fun startCameraIfPossible() {
        if (finished) return
        val granted = hasCameraPermission(context)
        permissionGranted = granted
        if (!granted) {
            showPermissionPanel = true
            return
        }
        showPermissionPanel = false
        handling.set(false)
        if (!CameraController.isScanning()) CameraController.beginScanning()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionGranted = granted
        if (granted) {
            showPermissionPanel = false
            permanentlyDenied = false
            AppLog.i("Scan", "相机权限已授予")
            startCameraIfPossible()
        } else {
            showPermissionPanel = true
            val activity = context as? Activity
            permanentlyDenied = activity != null &&
                !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
            AppLog.w("Scan", "相机权限被拒绝 永久=$permanentlyDenied")
        }
    }

    // 进入路由：有权限自动开相机；没权限请求一次权限（拒绝后页面提供重试/去设置）
    LaunchedEffect(Unit) {
        AppLog.i("Scan", "进入扫码全屏页 权限=${hasCameraPermission(context)}")
        if (hasCameraPermission(context)) {
            startCameraIfPossible()
        } else {
            showPermissionPanel = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 退后台释放相机与手电；回前台且本页仍在栈顶才重启
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!finished) {
                        AppLog.i("Scan", "扫码页退到后台，释放相机与手电")
                        disableTorchNow()
                        CameraController.release("扫码页退到后台")
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (finished) return@LifecycleEventObserver
                    startCameraIfPossible()
                    AppLog.i(
                        "Scan",
                        "扫码页回到前台，权限=${hasCameraPermission(context)} " +
                            "scanning=${CameraController.isScanning()}"
                    )
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        alive.set(true)
        onDispose {
            alive.set(false)
            val cam = cameraRef
            if (cam != null) runCatching { cam.cameraControl.enableTorch(false) }
            CameraController.release("离开扫码页")
            analysisExecutor.shutdown()
            AppLog.i("Scan", "离开扫码页，相机与手电已释放")
        }
    }

    val currentOnDecoded by rememberUpdatedState(onDecoded)
    val currentOnScanned by rememberUpdatedState(onScanned)

    // 相机绑定：与旧扫码页共用同一套 CameraX / WxQrEngine 分析管线
    LaunchedEffect(previewView, scanning) {
        if (previewView == null || !scanning) return@LaunchedEffect
        val provider = awaitCameraProvider(context)
        if (finished || !CameraController.isScanning()) {
            AppLog.i("Scan", "等待 provider 期间已释放，放弃绑定")
            return@LaunchedEffect
        }
        camLock.withLock {
            if (finished || !CameraController.isScanning() || CameraController.isBound()) return@withLock

            val previewSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1920, 1080),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val analysisSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(previewSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(analysisSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(analysisExecutor) { proxy ->
                if (handling.get()) {
                    proxy.close()
                    return@setAnalyzer
                }
                try {
                    val text = WxQrEngine.decode(proxy)
                    if (text.isNullOrBlank()) return@setAnalyzer
                    if (!handling.compareAndSet(false, true)) return@setAnalyzer
                    AppLog.i("Scan", "识别到: ${text.take(100)} 解码=${WxQrEngine.lastDecodeMs}ms")
                    mainHandler.post {
                        if (!alive.get() || finished) {
                            handling.set(false)
                            return@post
                        }
                        val target = currentOnDecoded(text)
                        if (target != null) {
                            // 成功：先关灯、关相机，再由上层把 SCAN_CAPTURE 出栈并进目标页
                            disableTorchNow()
                            CameraController.release("识别成功")
                            finished = true
                            currentOnScanned(target)
                        } else {
                            handling.set(false)
                        }
                    }
                } catch (t: Throwable) {
                    handling.set(false)
                    AppLog.w("Scan", "识别失败: ${t.message}")
                } finally {
                    // 必须关，否则 KEEP_ONLY_LATEST 的管线会永久卡死
                    proxy.close()
                }
            }

            provider.unbindAll()
            val camera = provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis
            )
            cameraRef = camera
            val hasFlash = camera.cameraInfo.hasFlashUnit()
            torchAvailable = hasFlash
            if (!hasFlash) {
                torchOn = false
                AppLog.i("Scan", "设备无闪光灯，手电不可用")
            } else {
                AppLog.i("Scan", "设备有闪光灯，手电可用")
            }
            CameraController.markBound(provider) {
                // 任何路径释放相机都先关灯，再同步断开两条管线
                runCatching { camera.cameraControl.enableTorch(false) }
                runCatching { analysis.clearAnalyzer() }
                runCatching { preview.setSurfaceProvider(null) }
            }

            if (!CameraController.isScanning()) {
                CameraController.release("绑定后已被释放")
                return@withLock
            }
            val info = analysis.resolutionInfo?.resolution
            AppLog.i(
                "Scan",
                "预览已就绪 分析分辨率=${info?.let { "${it.width}x${it.height}" } ?: "未知"} " +
                    "预览容器=${previewView.width}x${previewView.height}"
            )
        }
    }

    fun leaveCapture() {
        if (finished) return
        finished = true
        disableTorchNow()
        CameraController.release("返回首页")
        onBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        if (permissionGranted && previewView != null) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )
            // 全屏柔和光带：无 pointerInput，不拦截触摸；放在控件之前，不遮控件
            ScanLightBand(modifier = Modifier.fillMaxSize())

            // 顶栏：左上 Miuix 返回，状态栏留白
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = { leaveCapture() },
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    color = cs.surface,
                    contentColor = cs.onSurface,
                    shadowElevation = 2.dp,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MiuixIcons.Back,
                            contentDescription = "返回扫描首页",
                            tint = cs.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            // 底部提示与手电：navigationBarsPadding
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                shape = RoundedCornerShape(18.dp),
                color = cs.surface,
                contentColor = cs.onSurface,
                shadowElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "将设备二维码置于画面内",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "支持慧生活798 用水设备、胖乖洗衣机、胖乖饮水机/淋浴",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = cs.onSurfaceVariantSummary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        when (torchAvailable) {
                            false -> Text(
                                text = "无闪光灯",
                                fontSize = 12.sp,
                                color = cs.onSurfaceVariantSummary,
                                maxLines = 1,
                            )

                            null -> TorchButton(
                                enabled = false,
                                on = false,
                                onClick = {},
                            )

                            true -> TorchButton(
                                enabled = true,
                                on = torchOn,
                                onClick = { toggleTorch() },
                            )
                        }
                    }
                    if (torchAvailable == false) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "当前设备没有闪光灯，无法开启手电筒",
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            // 权限被拒 / 尚未授权：可恢复重试（重新授权 + 去系统设置）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Surface(
                    onClick = { leaveCapture() },
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    color = cs.surface,
                    contentColor = cs.onSurface,
                    shadowElevation = 0.dp,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MiuixIcons.Back,
                            contentDescription = "返回扫描首页",
                            tint = cs.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "需要相机权限",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (permanentlyDenied) {
                        "相机权限已被拒绝：可点「重新授权」重试，或到系统设置中开启后返回。"
                    } else {
                        "扫码需要使用相机，请允许访问相机后再继续。"
                    },
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        showPermissionPanel = true
                        if (hasCameraPermission(context)) {
                            startCameraIfPossible()
                        } else {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("重新授权", fontSize = 15.sp)
                }
                Spacer(Modifier.height(10.dp))
                Surface(
                    onClick = { openAppSettings(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = cs.surfaceContainer,
                    contentColor = cs.onSurface,
                    shadowElevation = 0.dp,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("去系统设置", fontSize = 15.sp, color = cs.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun TorchButton(
    enabled: Boolean,
    on: Boolean,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val bg = when {
        on -> cs.primary
        else -> cs.surfaceContainer
    }
    val fg = when {
        on -> cs.onPrimary
        enabled -> cs.onSurface
        else -> cs.onSurfaceVariantSummary.copy(alpha = 0.4f)
    }
    Surface(
        modifier = Modifier.size(48.dp),
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        shadowElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .toggleable(
                    value = on,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { if (enabled) onClick() },
                )
                .semantics {
                    stateDescription = if (on) "手电筒已开启" else "手电筒已关闭"
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_flashlight),
                contentDescription = when {
                    !enabled -> "手电筒不可用"
                    on -> "手电筒已开启，点击关闭"
                    else -> "手电筒已关闭，点击开启"
                },
                tint = fg,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ScanLightBand(modifier: Modifier = Modifier) {
    // 扫描线实现参考开源项目 https://github.com/ccwccw123/android-qrcode 的
    // CustomViewFinderView.onDraw：
    // - LinearGradient 水平渐变（两端浅、中间亮），位置 0f / 0.5f / 1f；
    // - 扫描线厚度 1dp，每 16ms 下移 3dp，超过画面高度回到 0 重新开始；
    // - 只绘制一条扫描线，不画取景框/遮罩，不拦截触摸。
    val density = androidx.compose.ui.platform.LocalDensity.current
    val stepPx = with(density) { 3.dp.toPx() }
    val lineHeight = with(density) { 1.dp.toPx() }
    var heightPx by remember { mutableIntStateOf(0) }
    var scanLinePosition by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastFrame = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val elapsedMs = (now - lastFrame) / 1_000_000f
            lastFrame = now
            if (heightPx <= 0) continue
            // 与源码一致：每 16ms 移动 3dp（按实际帧间隔折算，保证速度恒定）
            scanLinePosition += stepPx * (elapsedMs / 16f)
            if (scanLinePosition > heightPx) scanLinePosition = 0f
        }
    }

    Canvas(
        modifier = modifier.onSizeChanged { heightPx = it.height }
    ) {
        val y = scanLinePosition.coerceIn(0f, size.height)
        val lineColors = listOf(
            Color.White.copy(alpha = 0.35f),
            Color.White.copy(alpha = 0.95f),
            Color.White.copy(alpha = 0.35f),
        )
        drawRect(
            brush = Brush.horizontalGradient(
                colors = lineColors,
                startX = 0f,
                endX = size.width,
            ),
            topLeft = Offset(0f, y),
            size = ComposeSize(size.width, lineHeight),
        )
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private suspend fun awaitCameraProvider(context: Context): ProcessCameraProvider =
    suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

internal fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        AppLog.w("Scan", "无法打开应用设置: ${it.message}")
    }
}
