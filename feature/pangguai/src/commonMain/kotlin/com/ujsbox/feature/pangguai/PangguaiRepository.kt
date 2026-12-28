package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.SecureStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

class PangguaiRepository internal constructor(
    private val api: QiekjApiClient,
    private val store: PangguaiDeviceStore,
    secure: SecureStorage,
    orderPollDelayMillis: Long = 1_500L,
) {
    constructor(
        api: QiekjApiClient,
        secure: SecureStorage,
        cache: NamespacedCacheStore,
        orderPollDelayMillis: Long = 1_500L,
    ) : this(api, DefaultPangguaiDeviceStore(secure, cache), secure, orderPollDelayMillis)

    private val lock = Mutex()
    private val auth = MutableStateFlow<PangguaiAuthState>(PangguaiAuthState.SignedOut)
    val authState = auth.asStateFlow()
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    internal val state = screen.asStateFlow()
    private val plan = MutableStateFlow(LaundryReminderPlan(false, emptyList()))
    internal val reminderPlan = plan.asStateFlow()

    private var lastRefresh = 0L
    private var revision = 0L
    private var restored = false
    private var pendingScan: String? = null
    private var offline = false
    private var balanceFailure: DomainError? = null
    private var notice: String? = null
    private var handoff: PangguaiHandoff? = null
        set(value) {
            field?.revoke()
            field = value
        }

    private val orderCoordinator = PangguaiOrderCoordinator(
        api = api,
        store = store,
        secure = secure,
        lock = lock,
        isSignedIn = { auth.value == PangguaiAuthState.SignedIn },
        now = ::now,
        publish = { msg -> publish(msg ?: notice) },
        onReminderPlanUpdated = { plan.value = it },
        onInvalidateRefreshClock = { lastRefresh = 0L },
        handleFailure = ::handleFailure,
        orderPollDelayMillis = orderPollDelayMillis,
        diagnostics = api.diagnostics,
    )

    private fun now() = Clock.System.now().toEpochMilliseconds()

    internal suspend fun handle(event: PangguaiUiEvent, active: () -> Boolean = { true }) {
        if (orderCoordinator.isOrderAction(event)) {
            orderCoordinator.handleOrderEvent(
                event = event,
                active = active,
                onBeforeOrderStarted = {
                    revision++
                    handoff = null
                },
            )
            return
        }
        handleLocal(event)
        // Like a direct scan, a resumed scan must release the repository lock before loading modes.
        if (event is PangguaiUiEvent.VerifySmsLogin && active()) loadPendingCatalog()
    }

    internal suspend fun loadPendingCatalog() = orderCoordinator.loadPendingCatalog()

    internal suspend fun checkSelectedPrice(option: LaundryServiceOption) = orderCoordinator.checkSelectedPrice(option)

    // Don't queue periodic work behind an explicit scan or logout. All deadlines use absolute time.
    internal fun tick() {
        if (!lock.tryLock()) return
        try {
            if (screen.value is PangguaiUiState.Content) publish()
        } finally {
            lock.unlock()
        }
    }

    // Slow background reads must not freeze the countdown or block cancellation. A user
    // event (in particular sign-out or account change) invalidates the entire in-flight read.
    internal suspend fun pollIfDue() {
        if (!lock.tryLock()) return
        val version = revision
        val bindings = store.saved
        val account = try {
            if (auth.value != PangguaiAuthState.SignedIn || screen.value !is PangguaiUiState.Content ||
                now() - lastRefresh in 0L until 29_000L || store.devices().isEmpty()
            ) return
            store.readAccount() ?: return
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            handleFailure(failure)
            return
        } finally {
            lock.unlock()
        }
        try {
            val sample = api.readDevices(account.token, bindings, includeRecent = true)
            lock.withLock { if (version == revision) applyRefresh(sample, null) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lock.withLock { if (version == revision) handleFailure(failure) }
        }
    }

    suspend fun signOut() = lock.withLock {
        revision++
        signOutLocked()
    }

    private suspend fun signOutLocked() {
        pendingScan = null
        // Keep pending merchant orders across an ordinary sign-out.
        store.deleteAccount()
        reset()
        auth.value = PangguaiAuthState.SignedOut
    }

    private suspend fun handleLocal(event: PangguaiUiEvent) = lock.withLock {
        revision++
        try {
            if (orderCoordinator.visible != null && event !is PangguaiUiEvent.DismissCheckout &&
                event != PangguaiUiEvent.SignOut && event !is PangguaiUiEvent.VerifySmsLogin &&
                event != PangguaiUiEvent.Refresh
            ) return@withLock
            when (event) {
                PangguaiUiEvent.SignOut -> signOutLocked()
                is PangguaiUiEvent.SendSmsCode -> {
                    api.sendSms(event.phone)
                    auth.value = PangguaiAuthState.CodeSent
                }
                is PangguaiUiEvent.VerifySmsLogin -> {
                    val newAccount = PangguaiAccount(event.phone, api.login(event.phone, event.code))
                    reset()
                    store.writeAccount(newAccount)
                    refresh(newAccount)
                    pendingScan?.let { raw ->
                        pendingScan = null
                        if (orderCoordinator.visible == null) bindDevice(raw)
                    }
                }
                PangguaiUiEvent.Refresh -> store.readAccount()?.let { refresh(it) } ?: run {
                    reset()
                    auth.value = PangguaiAuthState.SignedOut
                }
                is PangguaiUiEvent.BindDeviceByQr -> bindDevice(event.qrContent)
                is PangguaiUiEvent.DebugSetState -> Unit
                else -> if (auth.value == PangguaiAuthState.SignedIn) edit(event)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            handleFailure(failure)
        }
    }

    private suspend fun handleFailure(failure: Exception) {
        handoff = null
        orderCoordinator.catalog = null
        val error = failure.domainError()
        if (error is DomainError.AuthExpired) {
            store.deleteAccount()
            reset()
        }
        auth.value = PangguaiAuthState.Error(error)
        screen.value = PangguaiUiState.Error(error)
    }

    private fun reset() {
        orderCoordinator.reset()
        handoff = null
        api.clearSamples()
        plan.value = store.reset()
        lastRefresh = 0
        restored = false
        offline = false
        balanceFailure = null
        notice = null
        screen.value = PangguaiUiState.Empty
    }

    private suspend fun restore(account: PangguaiAccount) {
        if (restored) return
        orderCoordinator.restore(account.phone)
        val result = store.restore(now())
        plan.value = result.plan
        offline = result.offline
        restored = true
    }

    private fun saveTimers(list: List<LaundryTimer>, now: Long = now()) {
        store.saveTimers(list, now)?.let { plan.value = it }
    }

    private fun syncTimers() {
        store.syncTimers(now())?.let { plan.value = it }
    }

    private fun publish(message: String? = notice, refreshing: Boolean = false) {
        notice = message
        val now = now()
        val timed = store.devices().map { device ->
            val timer = store.timers.firstOrNull { it.deviceId == device.deviceId }
            device.atTime(now).copy(reminder = timer?.ui(now))
        }
        if (handoff?.expired == true) handoff = null
        val visibleCatalog = orderCoordinator.buildVisibleCatalog(timed, handoff)
        screen.value = PangguaiUiState.Content(
            timed,
            store.recent.balance,
            offline,
            message,
            refreshing,
            handoff,
            visibleCatalog,
            payment = orderCoordinator.visible,
            pendingPayment = orderCoordinator.hidden,
        )
    }

    private fun edit(event: PangguaiUiEvent) {
        if (orderCoordinator.handleSimulatedOrCheckoutEdit(event) { handoff = null }) return
        if (event is PangguaiUiEvent.HandoffResult) {
            if (event.handoff !== handoff) return
            handoff = null
            val message = if (event.opened) {
                // The next foreground poll checks for new history. Never infer a purchase or start a timer.
                lastRefresh = 0L
                "已尝试打开支付宝，如未进入设备页请用支付宝「扫一扫」。"
            } else {
                "未能打开支付宝，请确认已安装支付宝，或用支付宝扫一扫扫描机身码。"
            }
            if ((screen.value as? PangguaiUiState.Content)?.catalog?.handoff === event.handoff) {
                orderCoordinator.catalogHandoffNotice = message
            }
            return publish(message)
        }
        if (event is PangguaiUiEvent.RemoveSavedDevice || event is PangguaiUiEvent.LinkDevice ||
            event is PangguaiUiEvent.RenameDevice
        ) handoff = null
        when (event) {
            is PangguaiUiEvent.OpenCatalog -> {
                val device = store.devices().firstOrNull { !it.isLocalOnly && it.deviceId == event.deviceId } ?: return
                if (orderCoordinator.catalog?.deviceId == event.deviceId && orderCoordinator.catalog?.loading == true) return
                orderCoordinator.beginCatalog(device)
                publish()
            }
            PangguaiUiEvent.CloseCatalog -> {
                orderCoordinator.catalog = null
                publish()
            }
            is PangguaiUiEvent.SelectService -> {
                val cur = orderCoordinator.catalog ?: return
                if (cur.options.none { it === event.option } || (cur.selected === event.option && cur.checkingPrice)) return
                orderCoordinator.catalog = cur.copy(selected = event.option, checkingPrice = false, priceNotice = null)
                publish()
            }
            is PangguaiUiEvent.StartModeTimer -> {
                val cur = orderCoordinator.catalog ?: return
                if (cur.selected !== event.option || event.option.pickupMinutes !in 1..240) return
                if (store.timers.any { it.deviceId == cur.deviceId && it.endMillis > now() }) return
                orderCoordinator.catalog = null
                edit(PangguaiUiEvent.StartReminder(cur.deviceId, true, event.option.pickupMinutes))
            }
            is PangguaiUiEvent.RemoveSavedDevice -> {
                if (orderCoordinator.catalog?.deviceId == event.deviceId) orderCoordinator.catalog = null
                saveTimers(store.timers.filterNot { it.deviceId == event.deviceId })
                store.saveDevices(store.saved.filterNot { it.deviceId == event.deviceId })
                publish("已移除保存的设备及其提醒")
            }
            is PangguaiUiEvent.RenameDevice -> {
                val name = event.name.trim()
                if (name.length !in 1..32 || name.any { it.isISOControl() }) return publish("请输入 1 至 32 个字符的设备名称")
                val device = store.devices().find { it.deviceId == event.deviceId } ?: return
                store.pin(device.copy(name = name))
                saveTimers(store.timers.map { if (it.deviceId == event.deviceId) it.copy(name = name) else it })
                publish("已保存设备名")
            }
            is PangguaiUiEvent.LinkDevice -> {
                val local = store.saved.find { it.deviceId == event.deviceId && it.isLocalOnly } ?: return
                val target = store.devices().find { it.deviceId == event.targetId && !it.isLocalOnly } ?: return
                link(local, target)
            }
            is PangguaiUiEvent.StartReminder -> {
                val device = store.devices().find { it.deviceId == event.deviceId } ?: return
                val nowMs = now()
                val timer = LaundryTimer.start(device, event.isPickup, event.minutes, nowMs)
                    ?: return publish("暂无有效的剩余时间，请刷新或手动输入 1 至 240 分钟。")
                val others = store.timers.filter { it.endMillis > nowMs && it.deviceId != device.deviceId }
                if (others.size >= 20) return publish("提醒数量已达上限，请先取消不需要的提醒。")
                if (!device.isSaved) store.pin(device)
                saveTimers(others + timer, nowMs)
                publish(if (timer.endMillis - nowMs <= 3 * MINUTE_MS) "预计不足 3 分钟，请现在准备。" else "已设置提醒，实际结束时间以设备为准。")
            }
            is PangguaiUiEvent.CancelReminder -> {
                saveTimers(store.timers.filterNot { it.deviceId == event.deviceId })
                publish("已取消提醒")
            }
            else -> Unit
        }
    }

    private fun link(local: LaundryDeviceSummary, target: LaundryDeviceSummary, scanned: Boolean = false) {
        when (val result = store.linkLocalToOnline(local, target, now())) {
            is PangguaiDeviceStore.LinkResult.Rejected -> publish(result.message)
            is PangguaiDeviceStore.LinkResult.Linked -> {
                result.plan?.let { plan.value = it }
                if (scanned) orderCoordinator.beginCatalog(result.device)
                publish(result.device.atTime(now()).scanNotice("已关联：${target.name}"))
            }
        }
    }

    private suspend fun bindDevice(raw: String) {
        handoff = null
        orderCoordinator.catalog = null
        val account = store.readAccount() ?: run {
            pendingScan = raw.takeIf { it.length <= 2048 }
            auth.value = PangguaiAuthState.Error(DomainError.AuthExpired("请先短信登录胖乖账号"))
            return
        }
        pendingScan = null
        restore(account)
        auth.value = PangguaiAuthState.SignedIn
        if (orderCoordinator.visible != null) return publish()
        val key = PangguaiQrParser.scanKey(raw)
        if (key != null) {
            val known = store.saved.firstOrNull { it.scanKey == key }
                ?: store.recent.devices.orEmpty().singleOrNull { it.scanKey == key }
            val device = known ?: LaundryDeviceSummary(
                key,
                "胖乖设备 · ${key.takeLast(6).uppercase()}",
                false,
                null,
                isLocalOnly = true,
                scanKey = key,
            )
            val number = PangguaiQrParser.stickerNumber(raw)
            if (device.isLocalOnly && number != null) return resolveSticker(account, raw, number, device)
            store.pin(device)
            handoff = PangguaiQrParser.alipayHandoff(raw, device.name)
            orderCoordinator.beginCatalog(device)
            val success = if (known == null) "已识别机身码。可命名并手动计时，或关联列表中的同一台在线设备。"
                else "已识别：${device.name}"
            return publish(device.atTime(now()).scanNotice(success))
        }
        val id = PangguaiQrParser.extractGoodsId(raw) ?: return publish("未识别到有效的胖乖设备二维码，请扫描机身贴纸。")
        val result = readForRefresh { api.deviceDetails(account.token, id) }
        val device = result.value ?: return publish(when (val reason = result.error) {
            is DomainError.ParseFailure -> reason.userMessage
            DomainError.Timeout -> "设备查询超时，请稍后重试。"
            else -> "设备绑定失败，请稍后重试。"
        })
        val previous = store.saved.firstOrNull { it.deviceId == id }
        val local = store.saved.firstOrNull { it.isLocalOnly && it.scanKey == device.scanKey }
        if (local != null) return link(local, device, scanned = true)
        store.pin(device.copy(scanKey = device.scanKey ?: previous?.scanKey))
        syncTimers()
        orderCoordinator.beginCatalog(device)
        publish(device.scanNotice("已绑定设备：${device.name}"))
    }

    private suspend fun resolveSticker(account: PangguaiAccount, raw: String, number: String, local: LaundryDeviceSummary) {
        publish("正在查询机身码对应的设备…", refreshing = true)
        val key = local.scanKey
        fun fallback(error: DomainError?) {
            store.pin(local)
            handoff = PangguaiQrParser.alipayHandoff(raw, local.name)
            val reason = when (error) {
                DomainError.Timeout -> "查询超时"
                DomainError.NetworkUnavailable -> "网络不可用"
                is DomainError.ParseFailure -> "设备信息不完整"
                else -> "未能查询在线设备"
            }
            publish("已识别机身码，$reason。仅保存在本机，可手动计时或重新扫码。")
        }
        val scanned = readForRefresh { api.scanSticker(account.token, number) }.let { it.value ?: return fallback(it.error) }
        val previous = store.devices().firstOrNull { it.deviceId == scanned.deviceId }
        if (previous?.scanKey != null && previous.scanKey != key) return publish("该设备已关联其他机身码，请核对设备。")
        val details = if (scanned.needsDetails) readForRefresh { api.deviceDetails(account.token, scanned.deviceId) } else null
        if (details?.error != null) return fallback(details.error)
        val fresh = details?.value
        if (fresh?.scanKey != null && fresh.scanKey != key) return publish("机身码与设备详情不符，请核对设备。")
        val status = if (fresh == null || (scanned.statusKnown && !fresh.statusKnown)) scanned else fresh
        val name = previous?.takeIf { it.isSaved }?.name
            ?: scanned.name.takeUnless { it == "胖乖设备 ${scanned.deviceId}" } ?: previous?.name ?: status.name
        val category = (fresh?.withCategoryFallback(scanned) ?: scanned).withCategoryFallback(previous)
        val target = status.copy(
            name = name,
            scanKey = key,
            locationLabel = status.locationLabel.ifBlank { scanned.locationLabel },
            categoryLabel = category.categoryLabel,
            categoryCode = category.categoryCode,
        )
        handoff = PangguaiQrParser.alipayHandoff(raw, name)
        if (local.isSaved) return link(local, target, scanned = true)
        store.pin(target)
        syncTimers()
        orderCoordinator.beginCatalog(target)
        publish(target.scanNotice("已识别：$name"))
    }

    private suspend fun refresh(account: PangguaiAccount) {
        auth.value = PangguaiAuthState.SignedIn
        restore(account)
        val interactive = screen.value is PangguaiUiState.Content
        if (!interactive && store.devices().isEmpty()) screen.value = PangguaiUiState.Loading else publish(refreshing = true)
        val sample = api.readDevices(account.token, store.saved, includeRecent = interactive)
        val balance = readForRefresh { api.balance(account.token) }
        applyRefresh(sample, balance)
        if (!interactive && sample.history.value.orEmpty().any { it.needsDetails && it.deviceId !in sample.details }) {
            lastRefresh = 0L
        }
    }

    private fun applyRefresh(sample: DeviceSample, balance: SyncRead<String?>?) {
        if (balance != null) balanceFailure = balance.error
        val merged = store.mergeRefresh(sample.history, sample.details, balance, balanceFailure != null, now())
        merged.plan?.let { plan.value = it }
        offline = merged.offline
        lastRefresh = now()
        publish(syncNotice(sample.history.error ?: sample.details.values.firstNotNullOfOrNull { it.error }, balanceFailure))
    }

    private fun syncNotice(devices: DomainError?, balance: DomainError?): String? {
        val error = devices ?: balance ?: return null
        val subject = when {
            devices == null -> "余额"
            balance == null -> "设备列表"
            else -> "设备列表和余额"
        }
        val reason = when (error) {
            DomainError.Timeout -> "同步超时"
            DomainError.NetworkUnavailable -> "因网络问题未同步"
            is DomainError.ParseFailure -> "数据格式异常"
            else -> "暂时无法同步"
        }
        return "$subject$reason，请稍后刷新。"
    }
}
