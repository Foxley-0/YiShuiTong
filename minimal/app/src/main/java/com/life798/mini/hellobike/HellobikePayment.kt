package com.life798.mini.hellobike

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.life798.mini.LifeUnionPayContract
import com.life798.mini.hellobike.core.HellobikeViewModel
import com.life798.mini.hellobike.core.LifePaymentLaunch
import com.alipay.sdk.app.PayTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HellobikeEffects(model: HellobikeViewModel, riding: Boolean, cards: Boolean, returnCount: Int) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val state by model.state.collectAsState()
    val cardState by model.cards.state.collectAsState()
    DisposableEffect(model) {
        model.initialize(false)
        onDispose { model.environment(false) }
    }
    LaunchedEffect(model, active, riding, cards) {
        model.environment(active)
        model.pageVisible(riding)
        model.cards.pageVisible(cards)
    }
    LaunchedEffect(model, state.restoring, model.restorationOwner, active, riding, cards, state.selectedSessionId, state.loadingDevice) {
        if (!state.restoring) {
            model.bindPresentation("life798", false, 0L)
            model.resumePresentation(active && (riding || cards), active, riding && !state.loadingDevice)
        }
    }
    LaunchedEffect(model, returnCount) {
        if (returnCount > 0) model.paymentLinkReturned()
    }
    PermissionRequest(model, state.locationPermissionRequest, resumed)
    PaymentRequest(state.paymentLaunch, resumed, model::claimPayment, model::paymentReturned)
    PaymentRequest(cardState.paymentLaunch, resumed, model.cards::claimPayment, model.cards::paymentReturned)
}

@Composable
private fun PermissionRequest(model: HellobikeViewModel, request: Long?, resumed: Boolean) {
    val activity = LocalActivity.current ?: return
    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    var pending by rememberSaveable { mutableStateOf<Long?>(null) }
    fun complete(settings: Boolean) {
        val id = pending ?: return
        pending = null
        val granted = permissions.any { ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED }
        val blocked = !granted && (settings || permissions.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) })
        model.locationPermissionReturned(id, granted, blocked)
    }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { complete(false) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { complete(true) }
    LaunchedEffect(request, resumed) {
        if (!resumed || request == null || !model.claimLocationPermission(request)) return@LaunchedEffect
        pending = request
        try {
            if (model.locationSettingsOpening(request)) {
                settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
            } else runtime.launch(permissions)
        } catch (_: Exception) {
            complete(false)
        }
    }
}

@Composable
private fun PaymentRequest(
    request: LifePaymentLaunch?,
    resumed: Boolean,
    claim: (Long) -> Boolean,
    returned: (Long, String?) -> Unit,
) {
    val activity = LocalActivity.current ?: return
    var unionId by rememberSaveable { mutableStateOf<Long?>(null) }
    val union = rememberLauncherForActivityResult(LifeUnionPayContract()) { result ->
        val id = unionId ?: return@rememberLauncherForActivityResult
        unionId = null
        returned(id, result?.takeIf { it.requestId == id }?.status)
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(request?.id, resumed) {
        if (!resumed || request == null || !claim(request.id)) return@LaunchedEffect
        // Claiming clears the launch event. The SDK call must outlive this effect.
        if (request.method == "52") {
            unionId = request.id
            try {
                union.launch(request)
            } catch (_: Exception) {
                unionId = null
                returned(request.id, "launch_failed")
            }
        } else if (request.method == "13") {
            scope.launch {
                var status: String? = null
                try {
                    status = withContext(Dispatchers.IO) { PayTask(activity).payV2(request.payload, true)?.get("resultStatus") }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    status = "launch_failed"
                } catch (_: LinkageError) {
                    status = "launch_failed"
                } finally {
                    returned(request.id, status)
                }
            }
        } else returned(request.id, "launch_failed")
    }
}
