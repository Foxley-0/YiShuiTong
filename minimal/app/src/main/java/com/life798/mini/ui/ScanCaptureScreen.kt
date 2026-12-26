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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.life798.mini.R
import com.life798.mini.core.AppLog
import com.life798.mini.core.CameraController
import com.life798.mini.hellobike.model.HellobikeDeviceCode
import com.life798.mini.scan.WxQrEngine
import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 全屏扫码二级路由（SCAN_CAPTURE）。
 *
 * - 进入本路由才自动申请权限并开相机；离开/退后台/识别成功立即断开相机并关灯；
 * - 回前台且仍在栈顶（本页仍在组合中）才自动重启相机；
 * - 预览铺满屏幕（FILL_CENTER），分析整帧 1280×720，每帧必须 `proxy.close()`；
 * - 全屏柔和光带从上到下循环；光带不拦截触摸、不遮控件；
 * - 识别成功后先关相机/灯，再由上层把 SCAN_CAPTURE 出栈并进入目标页。
 */
@Composable
fun ScanCaptureScreen(
    onBack: () -> Unit,
    onDecoded: (String) -> ScanTarget?,
    onScanned: (ScanTarget) -> Unit,
    active: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MiuixTheme.colorScheme
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    // 手输时暂停解码。恢复时换一轮标记，丢弃打开面板前仍在解码或主线程排队的帧。
    val scanRound = remember { AtomicReference<Any?>(Any()) }

    val scanning by CameraController.scanning.collectAsState()

    var permissionGranted by remember { mutableStateOf(hasCameraPermission(context)) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    val currentActive by rememberUpdatedState(active)
    var finished by remember(active) { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    /** null = 相机尚未绑定；false = 已确认无闪光灯；true = 可用 */
    var torchAvailable by remember { mutableStateOf<Boolean?>(null) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var manualEntryVisible by remember { mutableStateOf(false) }

    val camLock = remember { Mutex() }

    // 相机在出栈时立即释放，取景布局保留到离场动画结束。权限分支只看真实授权状态。
    val previewView = if (permissionGranted && !cameraFailed) remember(context) {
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
        if (!currentActive || finished || manualEntryVisible || torchAvailable != true) return
        val cam = cameraRef ?: return
        val next = !torchOn
        runCatching { cam.cameraControl.enableTorch(next) }
            .onFailure {
                AppLog.w("Scan", "手电筒切换失败: ${it.message}")
            }
    }

    fun startCameraIfPossible() {
        if (finished || !currentActive) return
        val granted = hasCameraPermission(context)
        permissionGranted = granted
        cameraFailed = false
        if (!granted) return
        permanentlyDenied = false
        if (!CameraController.isScanning()) CameraController.beginScanning()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!currentActive || finished) return@rememberLauncherForActivityResult
        permissionGranted = granted
        if (granted) {
            permanentlyDenied = false
            AppLog.i("Scan", "相机权限已授予")
            startCameraIfPossible()
        } else {
            val activity = context as? Activity
            permanentlyDenied = activity != null &&
                !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
            AppLog.w("Scan", "相机权限被拒绝 永久=$permanentlyDenied")
        }
    }

    // 进入路由：有权限自动开相机；没权限请求一次权限（拒绝后页面提供重试/去设置）
    LaunchedEffect(active) {
        if (!active) {
            manualEntryVisible = false
            scanRound.set(null)
            disableTorchNow()
            CameraController.release("扫码页不在栈顶")
            return@LaunchedEffect
        }
        if (!manualEntryVisible) scanRound.compareAndSet(null, Any())
        AppLog.i("Scan", "进入扫码全屏页 权限=${hasCameraPermission(context)}")
        if (hasCameraPermission(context)) {
            startCameraIfPossible()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 退后台释放相机与手电；回前台且本页仍在栈顶才重启
    DisposableEffect(lifecycleOwner, active) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!finished && active) {
                        AppLog.i("Scan", "扫码页退到后台，释放相机与手电")
                        disableTorchNow()
                        CameraController.release("扫码页退到后台")
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (finished || !active) return@LifecycleEventObserver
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
        onDispose {
            scanRound.set(null)
            // 离场动画结束时可能已重新入栈，旧页面只释放自己绑定的相机。
            if (cameraRef != null || currentActive) CameraController.release("离开扫码页")
            analysisExecutor.shutdown()
            AppLog.i("Scan", "离开扫码页，相机与手电已释放")
        }
    }

    val currentOnDecoded by rememberUpdatedState(onDecoded)
    val currentOnScanned by rememberUpdatedState(onScanned)

    fun showManualEntry() {
        if (!currentActive || finished || manualEntryVisible) return
        scanRound.set(null)
        disableTorchNow()
        manualEntryVisible = true
    }

    fun finishScan(target: ScanTarget) {
        finished = true
        scanRound.set(null)
        manualEntryVisible = false
        disableTorchNow()
        CameraController.release("识别成功")
        currentOnScanned(target)
    }

    fun submitManualBikeCode(code: String): Boolean {
        if (!currentActive || finished || !manualEntryVisible) return false
        val target = currentOnDecoded("https://c3x.me/?n=" + Uri.encode(code))
        if (target != ScanTarget.HELLOBIKE) return false
        finishScan(target)
        return true
    }

    fun cameraUnavailable(error: Exception) {
        if (error is CancellationException) throw error
        cameraFailed = true
        CameraController.release("相机暂不可用")
        AppLog.w("Scan", "打开相机失败: ${error.javaClass.simpleName}")
    }

    // 相机绑定：与旧扫码页共用同一套 CameraX / WxQrEngine 分析管线
    LaunchedEffect(previewView, scanning, active) {
        if (previewView == null || !scanning || !active) return@LaunchedEffect
        val provider = try {
            awaitCameraProvider(context)
        } catch (error: Exception) {
            cameraUnavailable(error)
            return@LaunchedEffect
        }
        if (finished || !active || !CameraController.isScanning()) {
            AppLog.i("Scan", "等待 provider 期间已释放，放弃绑定")
            return@LaunchedEffect
        }
        camLock.withLock {
            if (finished || !active || !CameraController.isScanning() || CameraController.isBound()) return@withLock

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

            // 每次绑定独立处理识别结果，防止重新进入后旧分析器的回调触发跳转。
            val handling = AtomicBoolean(false)
            var detached = false
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                try {
                    val round = scanRound.get() ?: return@setAnalyzer
                    if (handling.get()) return@setAnalyzer
                    val text = WxQrEngine.decode(proxy)
                    if (text.isNullOrBlank()) return@setAnalyzer
                    if (!handling.compareAndSet(false, true)) return@setAnalyzer
                    mainHandler.post {
                        if (detached || round !== scanRound.get() || !currentActive ||
                            finished || !CameraController.isScanning()) {
                            handling.set(false)
                            return@post
                        }
                        AppLog.i("Scan", "识别到二维码，解码=${WxQrEngine.lastDecodeMs}ms")
                        val target = currentOnDecoded(text)
                        if (target != null) {
                            finishScan(target)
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

            val camera = try {
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (error: Exception) {
                detached = true
                analysis.clearAnalyzer()
                preview.setSurfaceProvider(null)
                cameraUnavailable(error)
                return@withLock
            }
            cameraRef = camera
            val hasFlash = camera.cameraInfo.hasFlashUnit()
            torchAvailable = hasFlash
            // enableTorch 的请求是异步的，图标只跟随相机实际返回的灯光状态。
            val torchObserver = Observer<Int> { torchOn = it == TorchState.ON }
            if (hasFlash) camera.cameraInfo.torchState.observe(lifecycleOwner, torchObserver)
            CameraController.markBound(provider) {
                // 任何路径释放相机都先关灯，再同步断开两条管线
                detached = true
                if (hasFlash) camera.cameraInfo.torchState.removeObserver(torchObserver)
                cameraRef = null
                torchAvailable = null
                torchOn = false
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
        // 与系统返回共用 pop() 的同步释放逻辑，避免返回被节流时误停相机。
        if (currentActive && !finished) onBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        if (previewView != null) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )
            // 只在工具和文字后方绘制静态渐变，中间识别区域保留原始亮度。
            Spacer(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(184.dp)
                    .background(remember { Brush.verticalGradient(listOf(Color(0xA0060D14), Color.Transparent)) }),
            )
            Spacer(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(286.dp)
                    .background(remember { Brush.verticalGradient(listOf(Color.Transparent, Color(0xC0060D14))) }),
            )
            if (active && scanning && !manualEntryVisible) {
                ScanLightBand(Modifier.fillMaxSize())
            }
        } else {
            // 即使拒绝相机权限，也可以手输单车码。
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(top = 76.dp, bottom = 124.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (cameraFailed) "相机暂不可用" else "需要相机权限",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = when {
                        cameraFailed -> "请重试，或点击右下角输入单车码。"
                        permanentlyDenied -> "请前往系统设置，允许一水通使用相机。"
                        else -> "扫码需要使用相机，请允许访问相机后再继续。"
                    },
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = cs.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        if (!currentActive || finished) return@Button
                        when {
                            hasCameraPermission(context) -> startCameraIfPossible()
                            permanentlyDenied -> openAppSettings(context)
                            else -> permissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).pressMotion(0.97f),
                ) {
                    val action = when {
                        cameraFailed -> "重试"
                        permanentlyDenied -> "去系统设置"
                        else -> "重新授权"
                    }
                    Text(action, fontSize = 15.sp)
                }
            }
        }
        ScanControls(
            cameraVisible = previewView != null,
            torchAvailable = torchAvailable,
            torchOn = torchOn,
            onBack = ::leaveCapture,
            onToggleTorch = ::toggleTorch,
            onManualEntry = ::showManualEntry,
        )
        ManualBikeSheet(
            show = manualEntryVisible && active,
            onSubmit = ::submitManualBikeCode,
            onDismiss = {
                manualEntryVisible = false
                if (currentActive && !finished) scanRound.compareAndSet(null, Any())
            },
        )
    }
}

private val controlBackground = Color(0x7310161E)
private val labelStyle = TextStyle(shadow = Shadow(Color(0x99000000), Offset(0f, 1f), 4f))

@Composable
private fun ScanControls(
    torchAvailable: Boolean?,
    torchOn: Boolean,
    onBack: () -> Unit,
    onToggleTorch: () -> Unit,
    onManualEntry: () -> Unit,
    cameraVisible: Boolean,
) {
    if (cameraVisible) {
        val view = LocalView.current
        val window = (LocalContext.current as? Activity)?.window
        DisposableEffect(view, window) {
            val bars = window?.let { WindowCompat.getInsetsController(it, view) }
            val lightStatus = bars?.isAppearanceLightStatusBars == true
            val lightNavigation = bars?.isAppearanceLightNavigationBars == true
            bars?.isAppearanceLightStatusBars = false
            bars?.isAppearanceLightNavigationBars = false
            onDispose {
                bars?.isAppearanceLightStatusBars = lightStatus
                bars?.isAppearanceLightNavigationBars = lightNavigation
            }
        }
    }
    val labelColor = if (cameraVisible) Color.White else MiuixTheme.colorScheme.onSurface
    val captionStyle = if (cameraVisible) labelStyle else TextStyle.Default
    Box(
        Modifier.fillMaxSize()
            .statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
            .padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.widthIn(min = 82.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(48.dp).pressMotion(0.92f)
                        .background(controlBackground, CircleShape)
                        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MiuixIcons.Back,
                        contentDescription = "返回扫描首页",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            if (cameraVisible) {
                val enabled = torchAvailable == true
                val background by animateColorAsState(
                    targetValue = if (torchOn) Color(0xFFFFDC80) else controlBackground,
                    animationSpec = tween(AppMotion.colorMs),
                    label = "torchSurface",
                )
                ScanTool(
                    modifier = Modifier.pressMotion(0.92f, enabled = enabled)
                        .toggleable(
                            value = torchOn,
                            interactionSource = null,
                            indication = null,
                            enabled = enabled,
                            role = Role.Switch,
                            onValueChange = { onToggleTorch() },
                        )
                        .semantics {
                            stateDescription = when {
                                !enabled -> "不可用"
                                torchOn -> "已开启"
                                else -> "已关闭"
                            }
                        },
                    label = "手电筒",
                    icon = R.drawable.ic_flashlight,
                    background = background,
                    tint = when {
                        torchOn -> Color(0xFF322711)
                        enabled -> Color.White
                        else -> Color.White.copy(alpha = 0.55f)
                    },
                    labelColor = if (enabled) Color.White else Color.White.copy(alpha = 0.55f),
                )
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 10.dp),
            horizontalAlignment = Alignment.End,
        ) {
            ScanTool(
                modifier = Modifier.pressMotion(0.92f).clickable(
                    interactionSource = null,
                    indication = null,
                    role = Role.Button,
                    onClick = onManualEntry,
                ),
                label = "输入单车码",
                icon = R.drawable.ic_scan_keyboard,
                labelColor = labelColor,
                style = captionStyle,
            )
            if (cameraVisible) {
                Spacer(Modifier.height(38.dp))
                Text(
                    text = "对准二维码，自动识别设备类型",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = Color.White.copy(alpha = 0.90f),
                    style = labelStyle,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 22.sp,
                    letterSpacing = 0.5.sp,
                )
            }
        }
    }
}

@Composable
private fun ScanTool(
    modifier: Modifier,
    label: String,
    icon: Int,
    labelColor: Color,
    style: TextStyle = labelStyle,
    background: Color = controlBackground,
    tint: Color = Color.White,
) {
    Column(
        modifier = modifier.widthIn(min = 82.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier.size(48.dp).background(background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = tint,
            )
        }
        Text(
            text = label,
            color = labelColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 19.sp,
            style = style,
        )
    }
}

@Composable
private fun ManualBikeSheet(
    show: Boolean,
    onSubmit: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun hideKeyboard() {
        keyboard?.hide()
        focus.clearFocus()
    }
    fun cancel() {
        if (!show) return
        hideKeyboard()
        onDismiss()
    }
    OverlayBottomSheet(
        show = show,
        title = "输入单车码",
        backgroundColor = cs.surfaceContainer,
        renderInRootScaffold = true,
        enableWindowDim = true,
        onDismissRequest = ::cancel,
    ) {
        var code by remember(show) { mutableStateOf("") }
        var failed by remember(show) { mutableStateOf(false) }
        val requester = remember { FocusRequester() }
        LaunchedEffect(show) {
            if (show) {
                requester.requestFocus()
                keyboard?.show()
            }
        }
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DigitTextField(
                value = code,
                onValueChange = {
                    code = it
                    failed = false
                },
                label = "请输入车身上的 10 位数字",
                maxLength = 10,
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
            )
            if (failed) {
                Text("暂时无法查询车辆，请稍后重试", color = cs.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = ::cancel, modifier = Modifier.weight(1f))
                val validCode = HellobikeDeviceCode.manual(code)
                Button(
                    onClick = {
                        if (show && validCode != null) {
                            failed = !onSubmit(validCode)
                            if (!failed) hideKeyboard()
                        }
                    },
                    enabled = show && validCode != null,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) { Text("确定") }
            }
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

    // 刷新时只修改 y，避免按屏幕刷新率反复创建渐变列表和着色器。
    val lineBrush = remember {
        Brush.horizontalGradient(
            0f to Color.White.copy(alpha = 0.35f),
            0.5f to Color.White.copy(alpha = 0.95f),
            1f to Color.White.copy(alpha = 0.35f),
        )
    }
    Canvas(
        modifier = modifier.onSizeChanged { heightPx = it.height }
    ) {
        val y = scanLinePosition.coerceIn(0f, size.height)
        drawRect(
            brush = lineBrush,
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
