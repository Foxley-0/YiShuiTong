package com.life798.mini.hellobike.net

import com.life798.mini.BuildConfig
import com.life798.mini.hellobike.core.*
import com.life798.mini.hellobike.model.*
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/** Wire adapters for the bicycle service protocol. Adapted from CaiXiaoTong 6a222995. */
internal object HellobikeProtocol {
    // Login certificate fingerprint, encoded with the trailing newline.
    const val ApkSignHash = "zkrFhoDpIPlkKlif+uTNtL1EYctTSHr7vJ/GE641gE4=\n"
    const val LbsAppKey = "oho_ride_mobile_page"
    const val LbsSigningKey = "eabd21e6da6fa1c0f0d6621c2f498a7a"
    const val NativePaymentSdkVersion = "1.55.0"
    const val NativeVersion = "7.0.75"
    const val NativeChannel = "a0010005"
    const val RideH5Version = "7.0.70"
    private val timestampFormat = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT)
        .withZone(ZoneId.systemDefault())
    private val rideActions = setOf("user.tw.order.check", "user.ride.order.status",
        "tw.bike.unlock.page.basic.info", "user.ride.pre.ride", "user.ride.create", "ride.hub.pre.close",
        "user.tw.ride.check", "user.ride.pause.verify", "user.ride.pause", "user.ride.resume")
    private val payActions = setOf("com.alphapay.getPayChannel", "com.alphapay.paymentOrder.pay", "com.alphapay.facade.orderSingleQuery")
    fun endpoint(action: String): String = when {
        action == "user.account.login" -> "https://api.hellobike.com/auth"
        action in setOf("user.account.sendCodeV3", "user.account.slideCaptcha") -> "https://api.hellobike.com/api"
        action == "hello.lbs.code.regeo" -> "https://hello-location-based-services.hellobike.com/api?$action"
        action in setOf("tw.bike.finish.trade.status.check", "user.artemis.pay.page.order.detail") -> "https://bike.hellobike.com/api"
        action == "user.ride.bikeCheck" -> "https://bike.hellobike.com/api"
        action in setOf("student.audit.info", "student.card.get.v3", "tw.standard.preOrder", "tw.ridecard.user.list", "tw.ridecard.commodity") -> "https://bike.hellobike.com/api"
        action in payActions -> "https://api.hellobike.com/api"
        action in rideActions -> {
            val host = if (action.startsWith("user.tw.") || action == "user.ride.order.status") "ebike" else "bike"
            val path = when (action) {
                "user.ride.pre.ride", "tw.bike.unlock.page.basic.info" -> "/api/$action"
                "user.ride.create", "ride.hub.pre.close" -> "/api?$action"
                else -> "/api"
            }
            "https://$host.hellobike.com$path"
        }
        else -> throw HellobikeException("不支持的哈啰业务")
    }
    fun rideFields(account: HellobikeAccount) = jsonObjectOf("token" to account.token,
        "ticket" to account.ticket.takeIf(String::isNotBlank), "systemCode" to account.systemCode,
        "version" to NativeVersion, "h5Version" to RideH5Version, "appName" to "AppHelloMiniBrand",
        "from" to "h5", "sourceMarkup" to "ohoSaaS")
    // BikeRideCheckApiModel extends native BaseApiModel; it has no H5 or bizType fields.
    fun rideCheckFields(account: HellobikeAccount) = jsonObjectOf("token" to account.token,
        "ticket" to account.ticket.takeIf(String::isNotBlank), "systemCode" to account.systemCode,
        "version" to NativeVersion, "clientId" to account.clientId)
    fun cardFields(account: HellobikeAccount, myCards: Boolean = false, studentAudit: Boolean = false) = jsonObjectOf(
        "token" to account.token, "ticket" to account.ticket.takeIf(String::isNotBlank), "from" to "h5",
        "version" to if (myCards) "7.0.75" else "7.0.65", "systemCode" to if (studentAudit) JsonPrimitive(63) else JsonPrimitive("62"),
        "osSystemCode" to if (myCards) null else 62, "platform" to if (myCards) JsonPrimitive(4) else JsonPrimitive("0"),
        "os" to if (myCards) "Android" else null)
    fun nativePaymentFields(account: HellobikeAccount) = jsonObjectOf("token" to account.token,
        "ticket" to account.ticket.takeIf(String::isNotBlank), "systemCode" to account.systemCode, "version" to NativeVersion,
        "clientId" to account.clientId, "currentSdkOS" to "Android", "currentSdkVersion" to NativePaymentSdkVersion)
    fun lbsFields(position: HellobikePosition, timestamp: Long, signingKey: String = LbsSigningKey): JsonObject {
        val arg0 = jsonObjectOf("locations" to jsonArrayOf(listOf(jsonObjectOf("lat" to position.lat, "lng" to position.lng))), "extensions" to "all")
        val signature = md5Hex(arg0.toString() + timestamp + signingKey)
        return jsonObjectOf("appName" to "AppHelloBikeMainH5", "version" to "7.0.30", "releaseVersion" to "7.0.30",
            "from" to "h5", "systemCode" to "62", "arg0" to arg0.toString(), "method" to "reGeoCodingSearch",
            "arg1" to jsonObjectOf("appKey" to LbsAppKey, "signature" to signature, "src" to "SMALL_PROGRAM", "timestamp" to timestamp))
    }
    fun scanRequestId(userGuid: String, bikeNo: String, timestamp: Long): String {
        val date = timestampFormat.format(Instant.ofEpochMilli(timestamp))
        return "${userGuid}_${bikeNo}_${date}_mini_${Random.nextInt(10_000).toString().padStart(4, '0')}"
    }
    // Official response text is user-facing data. Do not redact, truncate or rewrite it.
    // PreRideCreateResult uses cause/causeContent; P10 uses causeDesc.
    fun message(data: JsonObject, includeEnvelope: Boolean = false): String? {
        fun lines(value: JsonObject, vararg keys: String) = keys.mapNotNull { value.hbText(it)?.takeIf(String::isNotBlank) }.distinct()
        val notices = data.arrayOrNull("notices").orEmpty().mapNotNull { it as? JsonObject }
            .flatMap { lines(it, "warnTitle", "warnContent") }
        val popup = data.objectOrNull("popup")?.let { lines(it, "title", "subTitle") }.orEmpty()
        val text = lines(data, "cause", "causeContent", "causeDesc") + popup + notices
        return text.distinct().takeIf { it.isNotEmpty() }?.joinToString("\n")
            ?: lines(data, "msg", "resultMessage").firstOrNull()
            ?: if (includeEnvelope) data.hbText("_officialResponseMessage")?.takeIf(String::isNotBlank) else null
    }
    fun missingReason(action: String, data: JsonObject): String =
        "$action：服务端未提供原因" + (data.hbInt("causeType")?.let { "（causeType=$it）" } ?: "")
    private val moneyPattern = Regex("[0-9]{1,10}([.][0-9]{1,6})?")
    fun money(value: String): String? {
        if (!value.matches(moneyPattern)) return null
        val amount = value.toBigDecimalOrNull() ?: return null
        return amount.setScale(maxOf(2, amount.scale())).toPlainString()
    }
    fun closeReading(data: JsonObject, commit: Boolean = false): HellobikeCloseReading {
        val cause = data.hbInt("causeType") ?: throw HellobikeException("还车结果尚未确认，请刷新订单")
        val cloudMessage = message(data)
        // This endpoint is P10. Its H5 consumer branches on causeType, independently of state/status.
        val processing = cause in setOf(1101, 1108)
        if (cause == 1100) return HellobikeCloseReading(false, false, cloudMessage, completed = true)
        if (commit && processing) return HellobikeCloseReading(true, false, cloudMessage)
        if (processing) return HellobikeCloseReading(true, false, cloudMessage)
        // The type selects a transport. Accompanying keys/penalty text do not themselves
        // reject the server's standard P10 return result.
        val unsupported = data.hbInt("type")?.let { it != 1 } == true
        if (unsupported) throw HellobikeException(cloudMessage ?: missingReason("ride.hub.pre.close", data), officialRequired = true)
        if (cause in setOf(1102, 1103))
            return HellobikeCloseReading(false, true, cloudMessage, skipConfirmation = data.hbBoolean("skipConfirm") == true)
        val detail = cloudMessage ?: missingReason("ride.hub.pre.close", data)
        throw HellobikeException(detail, officialRequired = cause !in setOf(1104, 1105, 1106, 1107))
    }
}

class HellobikeApi internal constructor(
    private val client: HttpTransport,
    private val log: (warning: Boolean, message: String) -> Unit,
    private val now: () -> Long = ::currentTimeMillis,
    private val elapsed: () -> Long = ::monotonicMillis,
    private val apkSignHash: String = HellobikeProtocol.ApkSignHash,
    private val userAgent: () -> String = { "" },
    private val ssid: () -> String = { randomUuid().replace("-", "") },
    private val alipayInstalled: () -> Boolean = { false },
    private val clientIp: () -> String = { "" },
) : HellobikeService {
    private val loginSsid by lazy { ssid() }
    private val returnLock = ReentrantLock()
    private var lastReturnOrder: String? = null
    private var lastReturnOperation: Int? = null
    private fun firstReturnOperation(account: HellobikeAccount, order: String, operation: Int): Int = returnLock.withLock {
        val key = "${account.userGuid}:$order"
        if (lastReturnOrder != key) { lastReturnOrder = key; lastReturnOperation = null }
        val first = if (lastReturnOperation != null && lastReturnOperation != operation) 1 else 0
        lastReturnOperation = operation
        first
    }
    private val requestSequence = AtomicLong()

    // 仅记录固定的接口名和状态码。响应消息可能包含手机号、定位或支付凭据。
    private fun actionShortName(action: String): String = action.substringAfterLast('.')
    private fun logEvent(e: HellobikeException, fallbackAction: String): String? {
        val name = actionShortName(e.action ?: fallbackAction)
        e.authSignal.let {
            if (it == HellobikeAuthSignal.Http401Unparseable) return "http_401_unparseable@$name"
            if (it == HellobikeAuthSignal.Http401MissingCode) return "http_401_missing_code@$name"
        }
        val businessCode = e.businessCode
        if (businessCode != null && businessCode != 0) return "biz_${businessCode}@$name"
        return null
    }
    private suspend fun request(action: String, fields: JsonObject, probeBikeCheck: Boolean = false): JsonObject = withContext(Dispatchers.IO) {
        val requestId = requestSequence.incrementAndGet()
        val started = System.nanoTime()
        var status: Int? = null
        var code: Int? = null
        var resultStatus: Int? = null
        fun record(event: String, warning: Boolean = false) {
            if (!warning && !BuildConfig.DEBUG) return
            val message = buildString {
                append("hellobike-").append(action).append(" #").append(requestId).append(' ').append(event)
                status?.let { append(" HTTP=").append(it) }
                code?.let { append(" code=").append(it) }
                resultStatus?.let { append(" resultStatus=").append(it) }
                append(' ').append((System.nanoTime() - started) / 1_000_000).append("ms")
            }
            log(warning, message)
        }
        record("请求开始")
        try {
            val body = fields.withField("action", action)
            val plain = action == "hello.lbs.code.regeo"
            val endpoint = HellobikeProtocol.endpoint(action)
            val response = client.post(endpoint, action, body.toString(),
                if (plain) "text/plain; charset=utf-8" else "application/json; charset=utf-8")
            status = response.status
            val isSuccessful = response.status in 200..299
            val envelope = runCatching { parseObject(response.text) }.getOrNull()
                ?: throw HellobikeException(
                    if (response.status == 401) "哈啰账号登录已失效，请重新登录"
                    else if (isSuccessful) "哈啰返回内容异常，请刷新状态" else "连接哈啰失败，请稍后重试",
                    loginExpired = response.status == 401, rejected = response.status == 401,
                    authSignal = if (response.status == 401) HellobikeAuthSignal.Http401Unparseable else HellobikeAuthSignal.None,
                    action = action, httpStatus = response.status)
            code = envelope.hbInt("code")
            if (response.status == 401 && code == null) {
                throw HellobikeException("哈啰账号登录已失效，请重新登录", loginExpired = true, rejected = true,
                    authSignal = HellobikeAuthSignal.Http401MissingCode, action = action, httpStatus = response.status)
            }
            resultStatus = envelope.hbInt("resultStatus").takeIf { action.startsWith("com.alphapay.") }
            val message = envelope.hbText("msg")?.takeIf(String::isNotBlank)
                ?: envelope.hbText("resultMessage")?.takeIf(String::isNotBlank)
                ?: HellobikeProtocol.message(envelope.objectOrNull("data") ?: envelope)
                ?: "$action：服务端未提供原因（code=$code）"
            if (code in setOf(103, -10003)) {
                throw HellobikeException(message, loginExpired = true, rejected = true,
                    authSignal = if (code == 103) HellobikeAuthSignal.Biz103 else HellobikeAuthSignal.BizMinus10003,
                    action = action, httpStatus = response.status, businessCode = code)
            }
            if (!isSuccessful) throw HellobikeException(message, rejected = true,
                action = action, httpStatus = response.status, businessCode = code)
            if (action == "user.ride.bikeCheck" && code != null) {
                if (code != 0) return@withContext if (probeBikeCheck) JsonObject(mapOf("__bikeCheckCode" to JsonPrimitive(code))) else JsonObject(emptyMap())
                if (envelope["data"] == null || envelope["data"] == JsonNull)
                    return@withContext JsonObject(emptyMap())
            }
            if (code == null && resultStatus == null)
                throw HellobikeException(message, action = action, httpStatus = response.status, businessCode = resultStatus)
            if (code != null && code != 0 || resultStatus != null && resultStatus != 0 || code == null && resultStatus != 0) {
                val errors = listOfNotNull(code, resultStatus).filter { it != 0 }.distinct()
                val paymentQuoteChanged = action == "com.alphapay.paymentOrder.pay" && errors.singleOrNull() in setOf(201, 20000)
                throw HellobikeException(message, rejected = true, paymentQuoteChanged = paymentQuoteChanged,
                    action = action, httpStatus = response.status, businessCode = errors.firstOrNull())
            }
            val data = envelope.objectOrNull("data") ?: if (action in rideActionsWithEmptyData)
                JsonObject(emptyMap()) else throw HellobikeException("$action：响应缺少 data",
                action = action, httpStatus = response.status, businessCode = code)
            val responseMessage = envelope.hbText("msg") ?: envelope.hbText("resultMessage")
            val result = if (responseMessage != null) data.withField("_officialResponseMessage", responseMessage) else data
            record("请求完成")
            result
        } catch (e: CancellationException) {
            record(if (e is TimeoutCancellationException) "请求超时" else "请求取消")
            throw e
        } catch (e: IOException) {
            val timeout = e is InterruptedIOException
            record(if (timeout) "请求超时" else "网络异常", warning = true)
            throw HellobikeException(if (timeout) "连接哈啰超时，请刷新状态" else "连接哈啰失败，请检查网络后刷新状态",
                action = action)
        } catch (e: Exception) {
            val event = (e as? HellobikeException)?.let { logEvent(it, action) } ?: when {
                status?.let { it !in 200..299 } == true -> "HTTP 失败"
                e is HellobikeException && (e.rejected || e.officialRequired) -> "业务失败"
                else -> "响应异常"
            }
            record(event, warning = true)
            throw e
        }
    }
    private val rideActionsWithEmptyData = setOf("user.ride.pre.ride", "user.ride.create", "user.ride.order.status",
        "tw.bike.unlock.page.basic.info", "user.tw.ride.check", "user.tw.order.check",
        "user.ride.pause.verify", "user.ride.pause", "user.ride.resume")
    private fun auth(phone: String, region: HellobikeRegion?, clientId: String): JsonObject {
        if (!phone.matches(Regex("1[0-9]{10}"))) throw HellobikeException("请输入正确的手机号")
        return jsonObjectOf("mobile" to phone, "systemCode" to "62", "version" to HellobikeProtocol.NativeVersion, "clientId" to clientId,
            "cityCode" to region?.takeIf { it.valid }?.cityCode, "adCode" to region?.takeIf { it.valid }?.adCode,
            "intlAreaCode" to "86", "locale" to "zh-CN")
    }
    override suspend fun sendCode(phone: String, region: HellobikeRegion?, clientId: String, offset: Int?, challenge: String?): HellobikeSmsResult {
        if (offset != null && offset !in 0..4096) throw HellobikeException("滑块位置无效，请刷新验证图片")
        val fields = auth(phone, region, clientId).withField("source", 0).withField("captcha", offset?.toString()).withField("challenge", challenge)
        val data = request("user.account.sendCodeV3", fields)
        // SwipeCaptchaManager.sendCodeV3 handles captchaType=1 before ok; the
        // checkSwipeCaptcha response succeeds only when ok is true.
        if (offset == null && data.hbInt("captchaType") == 1) return HellobikeSmsResult(true, data.hbText("challenge"))
        if (data.hbBoolean("ok") == true) return HellobikeSmsResult()
        throw HellobikeException(HellobikeProtocol.message(data, includeEnvelope = true)
            ?: HellobikeProtocol.missingReason("user.account.sendCodeV3", data), rejected = true)
    }
    override suspend fun slider(phone: String, region: HellobikeRegion?, clientId: String): HellobikeSlider {
        val data = request("user.account.slideCaptcha", auth(phone, region, clientId).withField("source", 0))
        fun decode(key: String): Triple<ByteArray, Int, Int> {
            val encoded = data.hbText(key)?.takeIf { it.length <= 3_000_000 } ?: throw HellobikeException("验证图片无效，请刷新")
            val raw = if (encoded.startsWith("data:image/")) encoded.substringAfter(',') else encoded
            val bytes = try { Base64.getMimeDecoder().decode(raw) } catch (_: IllegalArgumentException) { throw HellobikeException("验证图片无效，请刷新") }
            val (width, height) = platformImageDimensions(bytes)
                ?: throw HellobikeException("验证图片无效，请刷新")
            if (width !in 1..4096 || height !in 1..4096 || width.toLong() * height > 4_000_000)
                throw HellobikeException("验证图片尺寸异常，请刷新")
            return Triple(bytes, width, height)
        }
        val (background, bgWidth, bgHeight) = decode("bigImage")
        val (piece, pieceWidth, pieceHeight) = decode("smallImage")
        val y = data.hbInt("locationY") ?: throw HellobikeException("验证图片缺少位置信息")
        if (pieceWidth >= bgWidth || y < 0 || y + pieceHeight > bgHeight)
            throw HellobikeException("验证图片不匹配，请刷新")
        return HellobikeSlider(background, piece, y, bgWidth, bgHeight, pieceWidth, pieceHeight)
    }
    override suspend fun login(phone: String, code: String, region: HellobikeRegion?, clientId: String, loginGuid: String): HellobikeAccount {
        if (!code.matches(Regex("[0-9]{4,8}"))) throw HellobikeException("请输入短信验证码")
        val data = request("user.account.login", auth(phone, region, clientId).withField("code", code)
            .withField("appChannel", HellobikeProtocol.NativeChannel).withField("ssid", loginSsid)
            .withField("loginGuid", loginGuid).withField("apkSignHash", apkSignHash))
        // LoginCheckImpl.Ea completes login before broadcasting unavailableMobile;
        // neither this field nor needRebindMobile is a login rejection here.
        val token = data.hbText("token")?.takeIf(String::isNotBlank) ?: throw HellobikeException("user.account.login：响应缺少 token")
        val guid = data.hbText("guid")?.takeIf(String::isNotBlank) ?: throw HellobikeException("user.account.login：响应缺少 guid")
        return HellobikeAccount(phone, token, guid, clientId, data.hbText("ticket").orEmpty())
    }
    override suspend fun region(position: HellobikePosition): HellobikeRegion {
        val data = request("hello.lbs.code.regeo", HellobikeProtocol.lbsFields(position, now()))
        val component = data.objectOrNull("data")?.arrayOrNull("reGeoCodesList")?.objectOrNull(0)?.objectOrNull("addressComponent")
            ?: throw HellobikeException("暂时无法确认所在地区，请稍后重新检查车辆")
        val region = HellobikeRegion(component.hbText("cityCode").orEmpty(), component.hbText("adCode").orEmpty(),
            listOf(component.hbText("city")?.takeIf(String::isNotBlank) ?: component.hbText("province").orEmpty(),
                component.hbText("district").orEmpty()).filter(String::isNotBlank).joinToString(" "))
        if (!region.valid) throw HellobikeException("定位未返回有效地区，请稍后重新检查车辆")
        return region
    }
    override suspend fun checkAccount(account: HellobikeAccount) {
        // Only the envelope's official token-expiry codes matter to account status.
        // Ride fields and ordinary business results belong to ride discovery.
        request("user.ride.bikeCheck", HellobikeProtocol.rideCheckFields(account))
    }
    override suspend fun accountCheck(account: HellobikeAccount): HellobikeAuthCheck {
        return try {
            val data = request("user.ride.bikeCheck", HellobikeProtocol.rideCheckFields(account), probeBikeCheck = true)
            if (data.containsKey("__bikeCheckCode")) HellobikeAuthCheck.Indeterminate else HellobikeAuthCheck.Valid
        } catch (e: CancellationException) { throw e }
        catch (e: HellobikeException) {
            if (e.authSignal != HellobikeAuthSignal.None) HellobikeAuthCheck.Invalid else HellobikeAuthCheck.Indeterminate
        } catch (_: Exception) { HellobikeAuthCheck.Indeterminate }
    }
    override suspend fun checkRide(account: HellobikeAccount): HellobikeRideReading {
        val data = request("user.ride.bikeCheck", HellobikeProtocol.rideCheckFields(account))
        val info = data.objectOrNull("ride")?.objectOrNull("order") ?: return HellobikeRideReading.NoRide
        val guid = info.hbText("orderGuid")
            ?.takeIf(String::isNotBlank) ?: throw HellobikeException("骑行状态缺少订单标识，请刷新")
        val status = info.hbInt("status") ?: throw HellobikeException("骑行状态缺少订单状态，请刷新")
        return HellobikeRideReading.Ride(guid, info.hbText("bikeNo").orEmpty(), status, userGuid = info.hbText("userGuid"))
    }
    override suspend fun ridingInfo(account: HellobikeAccount): HellobikeRideReading {
        // Official riding page: adaptTwRideCheckToBikeOrder maps originGuid to orderGuid.
        val data = ride("user.tw.ride.check", account, jsonObjectOf("bizType" to 0))
        val info = data.objectOrNull("rideInfo")?.takeIf { it.isNotEmpty() } ?: return HellobikeRideReading.NoRide
        // runBikeRidingInfo tests nonempty rideInfo and FINISH; it does not require
        // originGuid or rideStatus to exist before displaying the returned ride.
        val guid = info.hbText("originGuid").orEmpty()
        val status = info.hbInt("rideStatus")
        return HellobikeRideReading.Ride(guid, data.objectOrNull("bikeInfo")?.hbText("bikeNo").orEmpty(), status,
            userGuid = info.hbText("userGuid"), temporaryLockSupported = data.arrayOrNull("rideFunctionSettings").orEmpty()
                .any { (it as? JsonObject)?.hbInt("type") == 0 })
    }
    private fun location(region: HellobikeRegion, position: HellobikePosition): JsonObject {
        if (!region.valid || !position.fresh(elapsed())) throw HellobikeException("定位数据不完整，请重新获取位置")
        return jsonObjectOf("lat" to position.lat.toString(), "lng" to position.lng.toString(), "cityCode" to region.cityCode, "adCode" to region.adCode)
    }
    private suspend fun ride(action: String, account: HellobikeAccount, fields: JsonObject) =
        request(action, JsonObject(HellobikeProtocol.rideFields(account) + fields))
    override suspend fun inspectBike(account: HellobikeAccount, bikeNo: String, region: HellobikeRegion, position: HellobikePosition): HellobikePrecheck {
        val page = ride("tw.bike.unlock.page.basic.info", account, JsonObject(location(region, position) +
            jsonObjectOf("bikeNo" to bikeNo, "bikeShowNo" to bikeNo, "businessType" to 0, "pageVersion" to 2,
                "userLat" to position.lat, "userLng" to position.lng)))
        return HellobikePrecheck(bikeNo, "", page.objectOrNull("ridePriceInfo")?.hbText("priceRule").orEmpty(),
            elapsed(), region, position, notice = HellobikeProtocol.message(page))
    }
    override suspend fun prepare(account: HellobikeAccount, bikeNo: String, region: HellobikeRegion, position: HellobikePosition): HellobikePrecheck {
        val scanId = HellobikeProtocol.scanRequestId(account.userGuid, bikeNo, now())
        val pre = ride("user.ride.pre.ride", account, JsonObject(location(region, position) + jsonObjectOf("bikeNo" to bikeNo, "isHandleTag" to true,
            "scanReqId" to scanId, "scan_req_id" to scanId, "model" to 0, "force" to 1, "platform" to 0,
            "scanEntrance" to 1, "openBluetooth" to 1, "bleStatus" to 0, "locationStatus" to 1, "pageVersion" to 2, "mode" to 0, "bizType" to 0,
            "userConfirmContinueRide" to false)))
        val skip = pre.objectOrNull("skipConfirmResult")
        // Official executor 1 means the server has already issued the unlock in pre-ride.
        val skipConfirmation = skip?.hbBoolean("canSkip") == true
        val serverUnlock = skipConfirmation && skip.hbInt("executor") == 1
        val order = if (serverUnlock) pre.hbText("rideGuid") else pre.hbText("orderGuid")
        // The official server executor starts checking rideGuid directly, before the
        // ordinary confirmation guards. Never lose an already accepted server unlock.
        if (serverUnlock) {
            // autoUnlock forwards scanRes.rideGuid as supplied. It does not discover
            // an originGuid through the riding-page API when this field is absent.
            val rideGuid = order.orEmpty()
            return HellobikePrecheck(pre.hbText("bikeNo") ?: bikeNo, rideGuid, pre.hbText("priceRule").orEmpty(),
                elapsed(), region, position, scanId, notice = HellobikeProtocol.message(pre), serverUnlockStarted = true, skipConfirmation = true)
        }
        val cause = pre.hbInt("causeType")
        // New H5 isBlockedByPreCheck, distinct from the native S() fallback.
        if (pre.hbBoolean("result") == false && cause in setOf(1204, 1235, 1231, 1109, 1115))
            throw HellobikeException(HellobikeProtocol.message(pre, includeEnvelope = true)
                ?: HellobikeProtocol.missingReason("user.ride.pre.ride", pre), rejected = true)
        // Native-app H5 handles these through direct navigation, risk authentication,
        // recommendation/modals or BLE. This app must hand them back to the official
        // flow rather than pretending they were ordinary informational notices.
        val needsOfficialFlow = pre.hbInt("canFaceRecognition")?.let { it != 0 } == true ||
            pre.hbBoolean("canFaceRecognition") == true || cause in setOf(1420, 1421, 1215) ||
            pre.hbInt("popupPromptType") == 3 ||
            !skipConfirmation && (pre.objectOrNull("directGoto") != null ||
                pre.objectOrNull("recommendProperties") != null || pre.arrayOrNull("popups").orEmpty().isNotEmpty() ||
                pre.arrayOrNull("notices").orEmpty().any { (it as? JsonObject)?.hbInt("warnType") in setOf(1429, 1213, 1227, 1237) } ||
                pre.hbBoolean("result") != true && cause in setOf(1130, 1136, 309, 1109, 1119, 1120, 1115, 30012))
        if (needsOfficialFlow) throw HellobikeException(HellobikeProtocol.message(pre, includeEnvelope = true)
            ?: "user.ride.pre.ride：返回了当前应用尚未接入的官方交互，服务端未提供提示", officialRequired = true)
        // wxHandler's ordinary false result opens a blocking notice. Only the
        // official client-skip path goes directly to onConfirmUnlock and its guard.
        if (pre.hbBoolean("result") != true && !skipConfirmation)
            throw HellobikeException(HellobikeProtocol.message(pre, includeEnvelope = true)
                ?: HellobikeProtocol.missingReason("user.ride.pre.ride", pre), rejected = true)
        return HellobikePrecheck(pre.hbText("bikeNo") ?: bikeNo, order.orEmpty(), pre.hbText("priceRule").orEmpty(),
            elapsed(), region, position, scanId, notice = HellobikeProtocol.message(pre), skipConfirmation = skipConfirmation,
            userConfirmContinueRide = pre.hbBoolean("result") == true && pre.hbInt("unpaidEntranceMode") in setOf(2, 3))
    }
    override suspend fun create(account: HellobikeAccount, precheck: HellobikePrecheck, position: HellobikePosition): String {
        if (precheck.serverUnlockStarted) return precheck.orderGuid
        if (precheck.scanReqId.isBlank()) throw HellobikeException("尚未完成扫码检查，请重新检查车辆")
        if (!precheck.fresh(elapsed())) throw HellobikeException("车辆检查数据不完整，请重新检查")
        val data = ride("user.ride.create", account, JsonObject(location(precheck.region, position) + jsonObjectOf("bikeNo" to precheck.bikeNo,
            "model" to 0, "mode" to 0, "force" to 1, "rideLicenseforce" to 1,
            // onConfirmUnlock stores scan_req_id for tracking; parseBikeParams
            // reads the absent scanReqId/orderGuid properties and JSON omits them.
            "platform" to 2, "connectBluetooth" to false, "insurePlanType" to -1,
            "userConfirmContinueRide" to precheck.userConfirmContinueRide)))
        // parseResult adopts rideId when present and starts order.status even when
        // it is absent. A successful envelope is not rejected by a made-up ID rule.
        return data.hbText("rideId").orEmpty()
    }
    override suspend fun orderState(account: HellobikeAccount, rideGuid: String): HellobikeOrderReading {
        val data = ride("user.ride.order.status", account, jsonObjectOf("rideGuid" to rideGuid.takeIf(String::isNotBlank), "bizType" to 1))
        return HellobikeOrderReading(data.hbInt("rideStatus"), data.hbInt("subStatus"),
            HellobikeProtocol.message(data))
    }
    override suspend fun orderEnded(account: HellobikeAccount, rideGuid: String): Boolean = orderState(account, rideGuid).ended
    override suspend fun verifyTemporaryLock(account: HellobikeAccount, session: HellobikeSession,
        position: HellobikePosition, region: HellobikeRegion): Int? {
        val data = ride("user.ride.pause.verify", account, JsonObject(location(region, position) + jsonObjectOf("bikeNo" to session.bikeNo)))
        when (data.hbInt("result")) {
            0 -> return data.hbInt("canPauseTime")?.takeIf { it > 0 }
            1 -> throw HellobikeException(HellobikeProtocol.message(data) ?: "临时锁车次数已用完", rejected = true)
            2 -> throw HellobikeException(HellobikeProtocol.message(data) ?: "禁停区内无法进入临时锁车", rejected = true)
            else -> throw HellobikeException(HellobikeProtocol.message(data) ?: "暂时无法确认能否临时锁车，请重试", rejected = true)
        }
    }
    override suspend fun temporaryLock(account: HellobikeAccount, session: HellobikeSession,
        position: HellobikePosition, region: HellobikeRegion, unlock: Boolean) {
        val action = if (unlock) "user.ride.resume" else "user.ride.pause"
        ride(action, account, JsonObject(location(region, position) + jsonObjectOf("bikeNo" to session.bikeNo)))
        // Request completion is not lock completion; LoopRideState queries the actual status.
    }
    override suspend fun temporaryLockState(account: HellobikeAccount, session: HellobikeSession,
        position: HellobikePosition, region: HellobikeRegion): Int {
        // LoopRideState sends bizType and the current location, without an order ID.
        val data = ride("user.tw.order.check", account, JsonObject(location(region, position) + jsonObjectOf("bizType" to 0)))
        return data.hbInt("rideStatus") ?: throw HellobikeException("临时锁车状态尚未确认，请重新查询")
    }
    override suspend fun preClose(account: HellobikeAccount, session: HellobikeSession, position: HellobikePosition, region: HellobikeRegion,
        poll: Boolean, commit: Boolean): HellobikeCloseReading {
        val operation = if (commit) 2 else 0
        val data = ride("ride.hub.pre.close", account, JsonObject(location(region, position) + jsonObjectOf("orderGuid" to session.rideGuid,
            "bikeNo" to session.bikeNo, "operateType" to operation,
            "firstOperate" to firstReturnOperation(account, session.rideGuid, operation), "poll" to if (poll) 1 else 0,
            "hasIllegalEdu" to false, "locRepTime" to now())))
        return HellobikeProtocol.closeReading(data, commit)
    }
    private fun billFields(account: HellobikeAccount, session: HellobikeSession) =
        JsonObject(HellobikeProtocol.rideFields(account) + jsonObjectOf("cityCode" to session.region?.cityCode,
            "rideGuid" to session.rideGuid, "tradeId" to session.tradeId))
    override suspend fun paymentTradeStatus(account: HellobikeAccount, session: HellobikeSession): HellobikeTradeStatus {
        val data = request("tw.bike.finish.trade.status.check", JsonObject(billFields(account, session) +
            jsonObjectOf("adCode" to session.region?.adCode, "tenantId" to "t_cn_hb")))
        return when (data.hbInt("status")) {
            10 -> HellobikeTradeStatus.Preparing
            20 -> HellobikeTradeStatus.Ready
            else -> HellobikeTradeStatus.Unknown
        }
    }
    override suspend fun payDetail(account: HellobikeAccount, session: HellobikeSession): HellobikePayDetail {
        val data = request("user.artemis.pay.page.order.detail", billFields(account, session))
        val info = data.objectOrNull("orderInfo") ?: throw HellobikeException("费用信息尚未生成，请稍后刷新")
        val amount = info.hbText("payAmount")?.let(HellobikeProtocol::money)
        val payStatus = info.hbText("payStatus")
        val status = when (payStatus) { "SUCCESS" -> HellobikeSettlement.Paid; "CLOSED" -> HellobikeSettlement.Closed; else -> HellobikeSettlement.Unknown }
        val base = HellobikePayDetail(data.hbText("rideGuid") ?: session.rideGuid, data.hbText("tradeId").orEmpty(), amount, status)
        if (status != HellobikeSettlement.Unknown) return base
        if (data.hbInt("bizType")?.let { it != 0 } == true) return base.copy(unsupported = HellobikeProtocol.message(data)
            ?: "当前应用尚未接入返回的费用业务类型（bizType=${data.hbInt("bizType")}）")
        val list = info.arrayOrNull("unpaidPayList") ?: return base.copy(unsupported = "费用信息不完整，请在哈啰核对")
        val unpaid = list.filterNot { (it as? JsonObject)?.hbText("payStatus") in setOf("SUCCESS", "CLOSED") }
        if (unpaid.isEmpty()) return base
        val orders = unpaid.map { item ->
            val entry = item as? JsonObject ?: throw HellobikeException("费用项目格式异常，请在哈啰核对", officialRequired = true)
            val guid = entry.hbText("payNo") ?: throw HellobikeException("费用缺少付款标识，请在哈啰核对", officialRequired = true)
            val price = entry.hbText("payPrice")?.let(HellobikeProtocol::money) ?: throw HellobikeException("付款金额异常，请在哈啰核对", officialRequired = true)
            // Ordinary H5 payList uses payNo. tradeId -> orderId belongs to its separate merged-payment helper.
            HellobikePayOrder(guid, price)
        }
        if (orders.map { it.guid }.distinct().size != orders.size) throw HellobikeException("账单付款项目重复，请刷新费用")
        return base.copy(settlement = HellobikeSettlement.Pending, orders = orders)
    }
    override suspend fun payChannels(account: HellobikeAccount, session: HellobikeSession, detail: HellobikePayDetail): List<HellobikePayOption> {
        if (detail.settlement != HellobikeSettlement.Pending || detail.orders.isEmpty()) return emptyList()
        return standardPayChannels(account, session.region, detail.orders, detail.amount, "1", "407")
    }
    private suspend fun standardPayChannels(account: HellobikeAccount, region: HellobikeRegion?, orders: List<HellobikePayOrder>,
        totalAmount: String?, businessType: String, scene: String): List<HellobikePayOption> {
        val single = orders.singleOrNull()
        val fields = HellobikeProtocol.nativePaymentFields(account)
        val data = request("com.alphapay.getPayChannel", JsonObject(fields + jsonObjectOf(
            "businessType" to businessType, "scene" to scene, "adCode" to region?.adCode, "cityCode" to region?.cityCode,
            "amount" to "", "waitPayGuid" to single?.guid, "orderId" to single?.orderId?.takeIf(String::isNotBlank),
            "alipayInstallFlag" to if (alipayInstalled()) "1" else "0",
            "clientStyleType" to "", "locale" to "zh-CN",
            "voucherNos" to if (single == null) jsonArrayOf(orders.map { it.guid }) else null,
            "actionOrigin" to "StandardCashier", "tenantId" to "t_cn_hb")))
        fun leafChannels(item: JsonElement): List<JsonElement> {
            val entry = item as? JsonObject ?: return emptyList()
            val children = entry.arrayOrNull("subChannelList")
            return if (children.isNullOrEmpty()) listOf(entry)
            else children.flatMap(::leafChannels)
        }
        val options = data.arrayOrNull("channelList")?.flatMap { leafChannels(it) }?.mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            val code = entry.hbText("channelCode")?.takeIf { it in HellobikeSupportedChannels } ?: return@mapNotNull null
            val name = when (code) { "001" -> "支付宝"; "003" -> "哈啰余额"; else -> "银联" }
            val amount = entry.hbText("realAmount")?.let(HellobikeProtocol::money) ?: totalAmount ?: return@mapNotNull null
            // Signing is an optional route for these ordinary channels. B0 manual selection
            // does not require an agreement; our ordinary route leaves signing unchecked.
            // PayTypeBean.isBalanceEnough falls back to accountBalance when the flag is absent.
            val balanceEnough = entry.hbBoolean("balanceEnough")
                ?: PlatformDecimal.parseOrNull(entry.hbText("accountBalance") ?: "0")?.let { it >= PlatformDecimal.parse(amount) }
                ?: false
            val reason = when {
                code == "003" && !balanceEnough -> entry.hbText("balanceText")?.takeIf(String::isNotBlank)
                    ?: HellobikeProtocol.message(entry) ?: "哈啰余额不足"
                else -> null
            }
            HellobikePayOption(LifePayChannel(code, name, reason == null, false, reason), amount,
                entry.hbText("marketingActivityId"), entry.hbText("marketingType"), entry.hbText("channelOperationInfoExt"),
                entry.objectOrNull("extension") ?: JsonObject(emptyMap()),
                JsonObject(listOf("promoType", "payProjectGuid", "frontPageId", "hasBundleSaleInfo", "creditModel",
                    "alipayOperationInfo", "preConsultId", "channelComposeInfo", "composeInfo", "businessLineCode")
                    .mapNotNull { key -> (entry[key] ?: data[key])?.takeUnless { it == JsonNull }?.let { key to it } }.toMap()),
                defaultSelected = entry.hbBoolean("enableSelect") == true)
        }?.let { rows ->
            val counts = rows.groupingBy { it.channel.method }.eachCount()
            rows.mapIndexed { index, option -> if (counts[option.channel.method]!! > 1)
                option.copy(selectionId = "${option.channel.method}:$index") else option }
        }.orEmpty()
        // PayChannelDataTransfer.f/m/p: explicit default, enableSelect preference,
        // then d() falls back to the first channel that passes the balance check.
        val defaultSetting = data.objectOrNull("extraInfos")?.get("defaultChannelSetting")
        val defaultChannel = (defaultSetting as? JsonObject
            ?: (defaultSetting as? JsonPrimitive)?.contentOrNull?.let { text ->
                runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            })?.hbText("defaultChannel")
        val available = options.filter { it.channel.available == true }
        val initial = available.firstOrNull { it.channel.method == defaultChannel }
            ?: available.firstOrNull { it.defaultSelected } ?: available.firstOrNull()
        return options.map { it.copy(defaultSelected = it === initial) }
    }
    override suspend fun pay(account: HellobikeAccount, session: HellobikeSession, orders: List<HellobikePayOrder>, option: HellobikePayOption): HellobikePayComponent {
        return standardPay(account, session.region, orders, option, "1", requestAmount = option.amount)
    }
    private suspend fun standardPay(account: HellobikeAccount, region: HellobikeRegion?, orders: List<HellobikePayOrder>,
        option: HellobikePayOption, businessType: String, requestAmount: String,
        signingFields: JsonObject = JsonObject(emptyMap())): HellobikePayComponent {
        val signing = signingFields.isNotEmpty() && option.channel.method == "102"
        if ((!signing && option.channel.method !in HellobikeSupportedChannels) || option.channel.available != true || option.channel.needsOpen == true ||
            orders.isEmpty()) throw HellobikeException("付款条件已变化，请刷新费用")
        val fields = HellobikeProtocol.nativePaymentFields(account)
        val data = request("com.alphapay.paymentOrder.pay", JsonObject(fields + option.nativeFields + jsonObjectOf(
            "amount" to (Json.parseToJsonElement(requestAmount) as JsonPrimitive),
            "channel" to option.channel.method, "businessType" to businessType,
            "combinedWith" to "[]", "clientIP" to clientIp(), "locale" to "zh-CN",
            "orders" to jsonArrayOf(orders.map { jsonObjectOf("guid" to it.guid,
                "amount" to (Json.parseToJsonElement(it.amount) as JsonPrimitive), "type" to "1",
                "businessType" to it.businessType, "orderId" to it.orderId.takeIf(String::isNotBlank)) }).toString(),
            "adCode" to region?.adCode, "cityCode" to region?.cityCode, "actionOrigin" to "StandardCashier",
            "marketingActivityId" to option.marketingActivityId, "marketingType" to option.marketingType,
            "channelOperationInfoExt" to option.channelOperationInfoExt, "extension" to option.extension) + signingFields))
        val returnedOrders = data.arrayOrNull("orders")?.map { item ->
            val entry = item as? JsonObject ?: throw HellobikeException("付款订单返回异常，请查询结果")
            val guid = entry.hbText("guid") ?: throw HellobikeException("付款订单缺少标识，请查询结果")
            val original = orders.firstOrNull { it.guid == guid }
            val amount = entry.hbText("amount")?.let(HellobikeProtocol::money) ?: original?.amount ?: option.amount
            val business = entry.hbText("businessType") ?: original?.businessType ?: businessType
            val id = entry.hbText("orderId") ?: original?.orderId.orEmpty()
            HellobikePayOrder(guid, amount, id, business)
        } ?: orders
        val channel = data.hbText("channel") ?: throw HellobikeException("付款渠道尚未确认，请查询结果")
        val payload = data.objectOrNull("credential")?.hbText("params")?.takeIf { it.length <= 262_144 }
        return HellobikePayComponent(channel, data.hbText("status").orEmpty(), returnedOrders,
            data.objectOrNull("extension") ?: option.extension, payload)
    }
    override suspend fun studentAudit(account: HellobikeAccount): HellobikeStudentAudit {
        val data = request("student.audit.info", HellobikeProtocol.cardFields(account, studentAudit = true).withField("userNewId", 0))
        return HellobikeStudentAudit(data.hbInt("authState"), data.hbInt("userType"))
    }
    private fun cardLocation(region: HellobikeRegion?, position: HellobikePosition?) = jsonObjectOf(
        "cityCode" to region?.cityCode.orEmpty(), "adCode" to region?.adCode.orEmpty(),
        "lat" to position?.lat?.toString().orEmpty(), "lng" to position?.lng?.toString().orEmpty())
    override suspend fun userCards(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?,
        businessType: Int, page: Int): HellobikeUserCardPage {
        require(businessType in 1..2 && page >= 0)
        val data = request("tw.ridecard.user.list", JsonObject(HellobikeProtocol.cardFields(account, myCards = true) +
            cardLocation(region, position) + jsonObjectOf("businessType" to businessType, "pageStart" to page, "pageSize" to 2, "originTag" to 1)))
        val cards = data.arrayOrNull("rideCards").orEmpty().map { value ->
            val card = value as? JsonObject ?: throw HellobikeException("我的卡列表格式异常，请重试")
            HellobikeUserCard(card.hbText("cardGuid") ?: throw HellobikeException("我的卡响应缺少 cardGuid"),
                card.hbInt("businessType") ?: businessType, card.hbText("name").orEmpty(), card.hbInt("remainDay"),
                card.hbInt("status"), card.hbText("expireSecond")?.toLongOrNull(), card.hbText("desc").orEmpty(),
                renewable = card.hbInt("status") == 0 && card.hbInt("canOperateType") != 0 &&
                    data.hbBoolean(if (businessType == 1) "hasBikePackage" else "hasEvBikePackage") == true)
        }
        return HellobikeUserCardPage(cards, data.hbBoolean("hasNext") == true)
    }
    override suspend fun campusProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?): HellobikeCampusProducts {
        val data = request("student.card.get.v3", JsonObject(HellobikeProtocol.cardFields(account) + cardLocation(region, position) +
            jsonObjectOf("needOptPromo" to true)))
        val products = data.arrayOrNull("cardInfoList").orEmpty().flatMapIndexed { groupIndex, groupValue ->
            val group = groupValue as? JsonObject ?: throw HellobikeException("校园卡商品列表格式异常，请重试")
            group.arrayOrNull("packages").orEmpty().mapIndexed { index, value ->
                val item = value as? JsonObject ?: throw HellobikeException("校园卡商品格式异常，请重试")
                val price = (item.objectOrNull("actualPrice")?.hbText("finalPrice") ?: item.hbText("purchasePrice"))
                    ?.let(HellobikeProtocol::money) ?: throw HellobikeException("校园卡商品响应缺少有效价格")
                val words = item.arrayOrNull("marketingWords").orEmpty().mapNotNull { (it as? JsonObject)?.hbText("wordsValue") }
                HellobikeCampusProduct("$groupIndex:$index", item.hbText("showName").orEmpty(), price,
                    (listOfNotNull(item.hbText("commodityDesc")) + words).distinct().joinToString("\n"),
                    item, group.hbText("tabTitle") ?: group.hbText("headTitle").orEmpty())
            }
        }
        return HellobikeCampusProducts(data.hbText("moduleTitle") ?: "校园骑行卡", products)
    }
    override suspend fun preOrderCard(account: HellobikeAccount, product: HellobikeCampusProduct, region: HellobikeRegion?,
        position: HellobikePosition?): HellobikeCardPurchase {
        if (!product.purchasable) throw HellobikeException(product.unavailableReason ?: "商品信息不完整，请刷新商品")
        val item = product.raw
        val actual = item.objectOrNull("actualPrice") ?: throw HellobikeException("商品价格信息不完整，请刷新商品")
        val packageGuid = item.hbText("packageGuid") ?: throw HellobikeException("商品标识不完整，请刷新商品")
        val biz = jsonObjectOf("channelCode" to item.hbInt("channelCode"), "businessType" to item.hbInt("businessType"),
            "totalPrice" to actual.hbText("finalPrice"), "packageList" to jsonArrayOf(listOf(jsonObjectOf(
                "category" to 1, "packageGuid" to packageGuid, "actualPrice" to actual,
                "pendingInfos" to item.arrayOrNull("pendingInfos"), "sendAccount" to "",
                "payChannelDiscountInfo" to if (product.campus) JsonObject(emptyMap()) else null))))
        val data = request("tw.standard.preOrder", JsonObject(HellobikeProtocol.cardFields(account) +
            (if (product.campus) JsonObject(emptyMap()) else jsonObjectOf("fromTwoWheel" to true)) +
            jsonObjectOf("bizContent" to biz, "packagePlatform" to "0", "adCode" to region?.adCode.orEmpty(), "cityCode" to region?.cityCode.orEmpty(),
                "location" to jsonObjectOf("lat" to position?.lat, "lng" to position?.lng))))
        val business = data.hbText("businessType") ?: throw HellobikeException("预下单响应缺少 businessType，请在哈啰核对订单")
        val scene = data.hbText("businessScene") ?: throw HellobikeException("预下单响应缺少 businessScene，请在哈啰核对订单")
        val amount = data.hbText("totalAmount")?.let(HellobikeProtocol::money) ?: throw HellobikeException("预下单响应缺少有效金额，请在哈啰核对订单")
        val orders = data.arrayOrNull("orderGoPayList").orEmpty().map { value ->
            val order = value as? JsonObject ?: throw HellobikeException("预下单订单格式异常，请在哈啰核对订单")
            HellobikePayOrder(order.hbText("payNo") ?: throw HellobikeException("预下单响应缺少 payNo，请在哈啰核对订单"),
                order.hbText("payPrice")?.let(HellobikeProtocol::money) ?: throw HellobikeException("预下单响应缺少 payPrice，请在哈啰核对订单"),
                order.hbText("paymentId") ?: throw HellobikeException("预下单响应缺少 paymentId，请在哈啰核对订单"),
                order.hbText("businessType") ?: business)
        }
        if (orders.isEmpty()) throw HellobikeException("预下单响应缺少付款订单，请在哈啰核对订单")
        val signingFields = if (product.signingRequired) {
            val period = if (data.hbInt("paySignType") == 1 && data.hbText("periodType") != null &&
                data.hbText("periodNum") != null && data.hbText("maxDeductAmount") != null) jsonObjectOf(
                "period_type" to data["periodType"], "period" to data.hbText("periodNum"), "single_amount" to data["maxDeductAmount"]).toString() else null
            jsonObjectOf("creditModel" to "normal", "actionOrigin" to "RidecardBuying", "periodRuleParams" to period,
                "returnUrl" to "${BuildConfig.APPLICATION_ID}://hellobike-pay/paysign/success",
                "requestFromUrl" to "${BuildConfig.APPLICATION_ID}://hellobike-pay/paysign/fail")
        } else JsonObject(emptyMap())
        return HellobikeCardPurchase(product.name, orders, amount, business, scene, region, signingFields = signingFields)
    }
    override suspend fun cardPayChannels(account: HellobikeAccount, purchase: HellobikeCardPurchase): List<HellobikePayOption> =
        if (purchase.signingFields.isNotEmpty()) listOf(HellobikePayOption(LifePayChannel("102", "支付宝", true, false), purchase.amount))
        else standardPayChannels(account, purchase.region, purchase.orders, purchase.amount, purchase.businessType, purchase.scene)
    override suspend fun payCard(account: HellobikeAccount, purchase: HellobikeCardPurchase, orders: List<HellobikePayOrder>, option: HellobikePayOption): HellobikePayComponent {
        // ConfirmPayHelper.b/c preserves StandardCashierRequest.payMoney/payList and sends
        // marketing identifiers separately. The selected quote is separate display data;
        // returned order amounts stay as provided by the payment service.
        return standardPay(account, purchase.region, purchase.orders, option, purchase.businessType,
            signingFields = purchase.signingFields, requestAmount = purchase.amount)
    }
    override suspend fun ordinaryProducts(account: HellobikeAccount, region: HellobikeRegion?, position: HellobikePosition?): List<HellobikeCampusProduct> {
        val data = request("tw.ridecard.commodity", JsonObject(HellobikeProtocol.cardFields(account) + cardLocation(region, position) +
            jsonObjectOf("version" to "7.0.75", "channelCodes" to jsonArrayOf(listOf(101000)), "needOptPromo" to true,
                "filterParams" to jsonObjectOf("filterCoBranded" to true))))
        return data.arrayOrNull("packageGroups").orEmpty().flatMapIndexed { groupIndex, value ->
            val group = value as? JsonObject ?: throw HellobikeException("骑行卡商品格式异常")
            if (group.hbInt("businessType") != 1) return@flatMapIndexed emptyList()
            group.arrayOrNull("packages").orEmpty().mapIndexed { index, packageValue ->
                val item = packageValue as? JsonObject ?: throw HellobikeException("骑行卡商品格式异常")
                val actual = item.objectOrNull("actualPrice")
                // Fall back to purchasePrice only when actualPrice is absent.
                // An existing actualPrice without finalPrice represents zero.
                val price = (if (actual == null) item.hbText("purchasePrice") else actual.hbText("finalPrice") ?: "0")
                    ?.let(HellobikeProtocol::money)
                    ?: throw HellobikeException("骑行卡商品缺少有效价格")
                val pricedActual = actual?.takeIf { it.hbText("finalPrice") != null }
                    ?: JsonObject(actual.orEmpty() + jsonObjectOf("finalPrice" to price))
                val raw = JsonObject(jsonObjectOf("channelCode" to group.hbInt("channelCode"), "businessType" to group.hbInt("businessType"),
                    "canBuy" to group.hbInt("canBuy")) + item + jsonObjectOf("actualPrice" to pricedActual))
                HellobikeCampusProduct("ordinary:$groupIndex:$index", item.hbText("showName").orEmpty(), price,
                    item.hbText("commodityDesc").orEmpty(), raw, campus = false)
            }
        }
    }
    override suspend fun paymentPaid(account: HellobikeAccount, order: HellobikePayOrder, extension: JsonObject) =
        queryPayment(account, order, extension)
    override suspend fun cardPaymentPaid(account: HellobikeAccount, order: HellobikePayOrder, extension: JsonObject) =
        queryPayment(account, order, extension)
    private suspend fun queryPayment(account: HellobikeAccount, order: HellobikePayOrder, extension: JsonObject): Boolean {
        val fields = JsonObject(HellobikeProtocol.nativePaymentFields(account) - "currentSdkVersion")
        val data = request("com.alphapay.facade.orderSingleQuery", JsonObject(fields + jsonObjectOf(
            "guid" to order.guid, "orderId" to order.orderId.takeIf(String::isNotBlank), "businessType" to order.businessType, "extension" to extension)))
        // BasePayModule checks the response status for the exact requested payment ID.
        // businessId and order amount are not extra settlement conditions in that flow.
        val status = data["payStatus"] as? JsonPrimitive
        // QueryOrderData exposes an int. The consumer checks its parsed value,
        // without imposing another rule on the original JSON token's representation.
        return status?.intOrNull == 1
    }
}

internal class PlatformDecimal private constructor(private val value: java.math.BigDecimal, val scale: Int) : Comparable<PlatformDecimal> {
    fun setScale(targetScale: Int): PlatformDecimal = PlatformDecimal(
        if (targetScale >= scale) value.setScale(targetScale) else value.setScale(targetScale, java.math.RoundingMode.HALF_UP),
        targetScale)
    fun toPlainString(): String = value.setScale(scale).toPlainString()
    override fun compareTo(other: PlatformDecimal): Int = value.compareTo(other.value)
    companion object {
        fun parse(raw: String): PlatformDecimal = PlatformDecimal(java.math.BigDecimal(raw), raw.substringAfter('.', "").length)
        fun parseOrNull(raw: String): PlatformDecimal? = runCatching { parse(raw) }.getOrNull()
        val ZERO = PlatformDecimal(java.math.BigDecimal.ZERO, 0)
    }
}

internal fun JsonObject.hbText(key: String): String? = (get(key) as? JsonPrimitive)?.takeUnless { it == JsonNull }
    ?.content?.takeIf(String::isNotBlank)
internal fun JsonObject.hbInt(key: String): Int? = (get(key) as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("-?[0-9]+")) }?.toIntOrNull()
internal fun JsonObject.hbBoolean(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
