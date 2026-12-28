package com.ujsbox.feature.card

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Clock

class CardViewModel internal constructor(
    private val repository: CardRepository?, dispatcher: CoroutineDispatcher,
) : ViewModel(CoroutineScope(SupervisorJob() + dispatcher)) {
    constructor(repository: CardRepository) : this(repository, Dispatchers.Main.immediate)
    constructor() : this(null, Dispatchers.Main.immediate)

    private val screen = MutableStateFlow<CardUiState>(CardUiState.Loading)
    private val badge = MutableStateFlow(CardHeadlineSnapshot())
    private val web = MutableStateFlow<CardWebAuthPlan?>(null)
    private val recharge = MutableStateFlow<CardRechargeLaunchPlan?>(null)
    val state: StateFlow<CardUiState> = screen.asStateFlow()
    val headline: StateFlow<CardHeadlineSnapshot> = badge.asStateFlow()
    val webAuthPlan: StateFlow<CardWebAuthPlan?> = web.asStateFlow()
    val rechargeLaunchPlan: StateFlow<CardRechargeLaunchPlan?> = recharge.asStateFlow()

    private enum class Part { MAIN, WEB, BILLS, PAYMENT, METER, PICKER, RULES, ORDER, BALANCE_ALERT, ELECTRIC_ALERT }
    private val jobs = mutableMapOf<Part, Job>()
    private var owner: Owner? = null
    private var api: CardApi? = null
    private var records = emptyList<CardRecord>()
    private var config: CardConfig? = null
    private var foreground = true
    private var modal = false
    private var methods = emptyList<PayMethod>()
    private var selectedMethod: String? = null
    private var desiredSection: CardSection = CardSection.OVERVIEW
    private val content get() = screen.value as? CardUiState.Content

    init {
        if (repository != null) viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { repository.owners }.collect { next ->
                    val revoked = next != null && repository.requiresAuthorization(next)
                    val switchedAccount = owner != null && next != null && owner != next
                    reset()
                    if (switchedAccount) desiredSection = CardSection.OVERVIEW
                    owner = next
                    render(if (next == null) CardUiState.SignedOut else CardUiState.Loading)
                    if (revoked) render(CardUiState.CardAuthRequired("请重新授权校园卡", true))
                    else if (next != null) refresh()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail(DomainError.Unknown("无法读取校园登录状态")) }
        }
    }
    private fun render(next: CardUiState) {
        screen.value = next
        badge.value = if (next is CardUiState.Content) CardHeadlineSnapshot(
            true, next.displayBalanceFen, next.isLowBalance, next.electricity.boundDorm?.title,
            next.electricity.remainingKwh, next.electricity.isLowElectricity, next.isFromCache,
        ) else CardHeadlineSnapshot()
    }
    private fun change(block: (CardUiState.Content) -> CardUiState.Content) {
        content?.let { render(block(it)) }
    }
    private fun electricity(block: (ElectricityUiState) -> ElectricityUiState) =
        change { it.copy(electricity = block(it.electricity)) }

    private fun cancel(part: Part) { jobs.remove(part)?.cancel() }
    private fun reset() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        modal = false
        methods = emptyList()
        selectedMethod = null
        records = emptyList()
        config = null
        api = null
        web.value = null
        recharge.value = null
    }
    override fun onCleared() {
        reset()
        render(CardUiState.SignedOut)
    }
    private fun fail(error: DomainError) {
        reset()
        render(when (error) {
            is DomainError.VpnConflict -> CardUiState.VpnConflict(error)
            is DomainError.AuthExpired -> if (repository?.owner() == null) CardUiState.SignedOut
                else CardUiState.CardAuthRequired("请通过学校网页完成校园卡授权", true)
            else -> CardUiState.Error(error)
        })
    }
    private fun runPart(part: Part, block: suspend (CardRepository, Owner) -> Unit) {
        val repo = repository ?: return
        val expected = owner ?: return
        cancel(part)
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                repo.check(expected)
                block(repo, expected)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                if (repo.owner() != expected) return@launch
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("校园卡操作失败，请稍后重试")
                when {
                    error is DomainError.AuthExpired || error is DomainError.VpnConflict -> fail(error)
                    part == Part.PAYMENT -> payment(PaymentCodeUiState.Error(error))
                    part == Part.BILLS -> change { it.copy(billsLoading = false, billsError = error) }
                    part == Part.METER -> electricity { it.copy(isLoading = false, error = error) }
                    part == Part.PICKER -> electricity { it.copy(picker = it.picker.copy(isLoading = false, error = error)) }
                    part == Part.ORDER -> change { it.copy(rechargeNotice = "订单状态待核对，请勿重复充值") }
                    part == Part.MAIN && content != null -> change {
                        it.copy(isRefreshing = false, isFromCache = true, inlineNotice = "刷新失败，当前显示上次同步数据")
                    }
                    part == Part.RULES -> change { it.copy(inlineNotice = "充值规则暂不可用，请以学校页面为准") }
                    part == Part.BALANCE_ALERT || part == Part.ELECTRIC_ALERT ->
                        change { it.copy(inlineNotice = "提醒设置未保存，请重试") }
                    else -> fail(error)
                }
            }
        }
        jobs[part] = job
        job.start()
    }

    private fun refresh(ignore: Boolean = false, supplied: String? = null) {
        if (owner == null) { render(CardUiState.SignedOut); return }
        closePayment()
        web.value = null
        if (content == null) render(CardUiState.Loading)
        else change { it.copy(isRefreshing = true, inlineNotice = null) }
        runPart(Part.MAIN) { repo, expected ->
            val cache = repo.stored(expected)
            if (content == null) cache.content()?.let { render(it.copy(section = desiredSection, isRefreshing = true)) }
            val connection = repo.connect(expected, ignore, supplied)
            val settings = connection.config()
            val latest = connection.cards(records)
            repo.check(expected)
            if (latest.isEmpty()) {
                repo.update(expected) { it.copy(summary = null, recent = emptyList(), syncedAt = null) }
                reset()
                render(CardUiState.Empty("未找到可用的校园卡"))
                return@runPart
            }
            val cards = latest.mapIndexed { index, card -> card.summary(settings.type, index.toString()) }
            val previous = content?.selectedCard?.id?.toIntOrNull()?.let { records.getOrNull(it) }
            val selected = cards.getOrNull(latest.indexOfFirst { it.account == previous?.account }) ?: cards.first()
            val now = Clock.System.now().toEpochMilliseconds()
            val saved = repo.update(expected) {
                it.copy(summary = selected.copy(maskedOwner = "", maskedNumber = ""), syncedAt = now)
            }
            repo.check(expected)
            api = connection
            config = settings
            records = latest
            val old = content ?: CardUiState.Content(cards, selected, section = desiredSection, electricity = saved.electricity())
            render(old.copy(cards = cards, selectedCard = selected, lowBalanceThresholdFen = saved.balanceThreshold,
                alertsEnabled = saved.balanceEnabled, lastSyncedEpochMillis = now, isFromCache = false,
                isRefreshing = false, inlineNotice = null))
            bills(1)
            meter()
            settings.feeItem?.let { fee ->
                runPart(Part.RULES) { _, _ ->
                    val rules = connection.rechargeRules(fee)
                    change { it.copy(cardRechargeRules = rules) }
                }
            }
        }
    }

    private fun bills(page: Int) {
        val connection = api ?: return
        val initial = content ?: return
        if (page > 1 && (!initial.hasMoreBills || initial.billsLoading)) return
        change { it.copy(billsLoading = true, billsError = null) }
        runPart(Part.BILLS) { repo, expected ->
            val result = connection.bills(page, initial.billFilter, initial.billMonth)
            if (page == 1 && initial.billFilter == BillDirectionFilter.ALL && initial.billMonth == null) {
                repo.update(expected) { it.copy(recent = result.bills.take(10).map { bill ->
                    bill.copy(orderId = "", description = "", payment = "", merchant = "")
                }) }
            }
            change { it.copy(bills = if (page == 1) result.bills else it.bills + result.bills,
                billsPage = page, hasMoreBills = result.hasMore, billsLoading = false) }
        }
    }

    private fun payment(next: PaymentCodeUiState) = change { it.copy(paymentCode = next) }
    private fun closePayment() {
        modal = false
        selectedMethod = null
        methods = emptyList()
        cancel(Part.PAYMENT)
        payment(PaymentCodeUiState.Hidden)
    }
    private fun openPayment() {
        val connection = api ?: return
        val limit = config?.codeRefreshSeconds ?: return
        val current = content ?: return
        if (!foreground || current.isFromCache || current.isRefreshing || current.isBlocked) return
        modal = true
        payment(PaymentCodeUiState.Loading)
        runPart(Part.PAYMENT) { repo, expected ->
            if (methods.isEmpty()) methods = connection.methods()
            val selected = methods.firstOrNull { it.choice.id == selectedMethod } ?: methods.firstOrNull()
                ?: invalid("暂无可用的付款方式")
            selectedMethod = selected.choice.id
            displayCodes(methods, selected, { connection.code(selected, limit) }) { next ->
                repo.check(expected)
                if (modal && foreground) payment(next)
            }
        }
    }

    private fun picker(selected: List<DormOption>) {
        val connection = api ?: return
        electricity { it.copy(picker = DormPickerUiState(true, selected, isLoading = true)) }
        runPart(Part.PICKER) { repo, expected ->
            if (selected.size < 4) {
                val choices = connection.options(selected)
                electricity { it.copy(picker = DormPickerUiState(true, selected, choices)) }
            } else {
                val dorm = DormBinding(selected[0], selected[1], selected[2], selected[3])
                cancel(Part.METER)
                val saved = repo.update(expected) {
                    if (it.dorm == dorm) it else it.copy(dorm = dorm, history = MeterHistory())
                }
                electricity { saved.electricity().copy(rules = it.rules) }
                meter()
            }
        }
    }
    private fun meter() {
        val connection = api ?: return
        val binding = content?.electricity?.boundDorm
        electricity { it.copy(isLoading = true, error = null) }
        runPart(Part.METER) { repo, expected ->
            if (binding != null) {
                val reading = connection.reading(binding)
                val now = Clock.System.now().toEpochMilliseconds()
                val saved = repo.update(expected) {
                    if (binding != it.dorm) it else it.copy(history = it.history.record(now, reading.remainingKwh!!))
                }
                if (binding != saved.dorm) return@runPart
                electricity { old ->
                    reading.copy(boundDorm = binding, lastCheckedEpochMillis = now, estimatedDaysRemaining = saved.history.estimate(),
                        lowElectricityThresholdKwh = saved.electricityThreshold, alertsEnabled = saved.electricityEnabled,
                        rules = old.rules, picker = old.picker, isLoading = true)
                }
            }
            val rules = connection.electricRules()
            electricity { it.copy(isLoading = false, rules = rules) }
        }
    }
    private fun openRecharge(kind: CardRechargeKind) {
        val current = content ?: return
        val connection = api ?: return
        if (current.isRefreshing || current.isFromCache || recharge.value != null) return
        if (kind == CardRechargeKind.ELECTRICITY && current.electricity.rechargeBlocked) {
            change { it.copy(rechargeNotice = "当前宿舍暂不可充值") }
            return
        }
        closePayment()
        runPart(Part.ORDER) { _, _ -> recharge.value = connection.rechargePlan(kind) }
    }
    private fun returned(event: CardUiEvent.OnRechargeReturned) {
        if (recharge.value?.kind != event.kind) return
        recharge.value = null
        val connection = api ?: return
        change { it.copy(rechargeNotice = "请核对最新余额与学校订单，勿重复充值") }
        if (event.kind == CardRechargeKind.CARD) refresh() else meter()
        val orderId = event.capturedOrderId ?: return
        runPart(Part.ORDER) { _, _ ->
            val notice = connection.reconcile(event.kind, orderId)
            change { it.copy(rechargeNotice = notice) }
        }
    }

    fun onEvent(event: CardUiEvent) {
        if (event is CardUiEvent.DebugSetState) {
            reset()
            desiredSection = CardSection.OVERVIEW
            render(preview(event.preset))
            return
        }
        if (event is CardUiEvent.SelectSection) {
            desiredSection = event.section
        }
        if (repository != null && repository.owner() != owner) {
            reset()
            render(CardUiState.SignedOut)
            return
        }
        when (event) {
            is CardUiEvent.DebugSetState -> Unit
            CardUiEvent.Refresh, CardUiEvent.RetryAfterVpnConflict -> refresh()
            CardUiEvent.IgnoreVpnConflictAndRetry -> refresh(ignore = true)
            CardUiEvent.StartWebAuth -> if (screen.value is CardUiState.CardAuthRequired) runPart(Part.WEB) { repo, current ->
                web.value = repo.webPlan(current)
            }
            CardUiEvent.CancelWebAuth -> {
                cancel(Part.WEB)
                web.value = null
            }
            is CardUiEvent.CompleteWebAuth -> if (web.value != null) {
                web.value = null
                refresh(supplied = event.token)
            }
            is CardUiEvent.SelectSection -> change { it.copy(section = event.section) }
            is CardUiEvent.SelectCard -> {
                closePayment()
                change { old -> old.cards.find { it.id == event.id }?.let { old.copy(selectedCard = it) } ?: old }
            }
            is CardUiEvent.SetBillFilter -> {
                change { it.copy(billFilter = event.filter, billMonth = event.month, bills = emptyList(),
                    billsPage = 0, hasMoreBills = false) }
                bills(1)
            }
            CardUiEvent.LoadMoreBills -> bills((content?.billsPage ?: 0) + 1)
            CardUiEvent.OpenPaymentCode -> openPayment()
            CardUiEvent.ClosePaymentCode -> closePayment()
            is CardUiEvent.SetPaymentCodeForeground -> {
                if (foreground == event.active) return
                foreground = event.active
                if (!foreground) {
                    cancel(Part.PAYMENT)
                    payment(PaymentCodeUiState.Hidden)
                } else if (modal) openPayment()
            }
            is CardUiEvent.SelectCodeMethod -> if (modal && methods.any { it.choice.id == event.id }) {
                selectedMethod = event.id
                openPayment()
            }
            is CardUiEvent.SetBalanceAlert -> if (event.thresholdFen >= 0) runPart(Part.BALANCE_ALERT) { repo, current ->
                repo.update(current) { it.copy(balanceEnabled = event.enabled, balanceThreshold = event.thresholdFen) }
                change { it.copy(alertsEnabled = event.enabled, lowBalanceThresholdFen = event.thresholdFen) }
            }
            is CardUiEvent.SetElectricityAlert -> if (event.thresholdKwh in 0.0..100000.0) runPart(Part.ELECTRIC_ALERT) { repo, current ->
                repo.update(current) { it.copy(electricityEnabled = event.enabled, electricityThreshold = event.thresholdKwh) }
                electricity { it.copy(alertsEnabled = event.enabled, lowElectricityThresholdKwh = event.thresholdKwh) }
            }
            CardUiEvent.RefreshElectricity -> meter()
            CardUiEvent.OpenDormPicker -> picker(emptyList())
            CardUiEvent.CloseDormPicker -> {
                cancel(Part.PICKER)
                electricity { it.copy(picker = DormPickerUiState()) }
            }
            is CardUiEvent.SelectDormOption -> {
                val state = content?.electricity?.picker ?: return
                val item = state.options.singleOrNull { it.id == event.id } ?: return
                if (state.isOpen && !state.isLoading && state.level < 4) picker(state.selected + item)
            }
            CardUiEvent.PreviousDormLevel -> content?.electricity?.picker?.takeIf { it.isOpen }?.let {
                picker(it.selected.dropLast(1))
            }
            CardUiEvent.UnbindDorm -> {
                cancel(Part.PICKER)
                runPart(Part.METER) { repo, current ->
                    val saved = repo.update(current) { it.copy(dorm = null, history = MeterHistory()) }
                    electricity { saved.electricity().copy(rules = it.rules) }
                }
            }
            is CardUiEvent.OpenRecharge -> openRecharge(event.kind)
            is CardUiEvent.OnRechargeReturned -> returned(event)
            CardUiEvent.DismissRechargeNotice -> change { it.copy(rechargeNotice = null) }
        }
    }
}

private fun preview(preset: CardPreset): CardUiState = when (preset) {
    CardPreset.LOADING -> CardUiState.Loading
    CardPreset.SIGNED_OUT -> CardUiState.SignedOut
    CardPreset.AUTH_REQUIRED -> CardUiState.CardAuthRequired("请通过学校网页完成校园卡授权", true)
    CardPreset.EMPTY -> CardUiState.Empty("未找到可用的校园卡")
    CardPreset.ERROR -> CardUiState.Error(DomainError.NetworkUnavailable)
    CardPreset.VPN_CONFLICT -> CardUiState.VpnConflict(DomainError.VpnConflict("请检查 VPN 或代理", true))
    CardPreset.CONTENT, CardPreset.LOW_BALANCE -> {
        val low = preset == CardPreset.LOW_BALANCE
        val balance = if (low) 1180L else 8620L
        val card = CardSummary("sample", "校园卡", "示**", "****0000", balance, balance, 0, 0, false)
        val dorm = DormBinding(DormOption("a", "本部"), DormOption("b", "一区"), DormOption("c", "1 栋"), DormOption("d", "101"))
        CardUiState.Content(listOf(card), card, bills = listOf(CardBill("sample", "学生食堂", "12:30", 1250,
            balance, BillDirectionFilter.EXPENSE, "餐饮", "学生食堂", "电子账户", "")),
            electricity = ElectricityUiState(dorm, if (low) 8.6 else 52.4, estimatedDaysRemaining = if (low) 2.1 else 12.5))
    }
}
