package com.ujsbox.app.ui.card

import androidx.lifecycle.ViewModel
import com.ujsbox.feature.card.CardRechargeLaunchPlan
import com.ujsbox.feature.card.CardWebAuthPlan

/**
 * Activity-scoped ViewModel retaining one-shot WebView handoff state across configuration changes
 * (such as screen rotation) so neither auth nor recharge plans can be re-launched after recreation
 * and checkout order IDs / WeChat handoff flags are never lost.
 */
internal class CardLaunchGuardViewModel : ViewModel() {
    data class AuthRuntimeState(
        val planId: Int,
        var started: Boolean = false,
        var settled: Boolean = false,
    )

    data class RechargeRuntimeState(
        val planId: Int,
        var started: Boolean = false,
        var webBootstrapped: Boolean = false,
        var handedToWechat: Boolean = false,
        var capturedOrderId: String? = null,
        var settled: Boolean = false,
    )

    private val authStates = mutableMapOf<Int, AuthRuntimeState>()
    private val rechargeStates = mutableMapOf<Int, RechargeRuntimeState>()
    @Volatile
    var lastCleanupOutcome: CardProfileCleanupOutcome? = null
        private set
    @Volatile
    var cleanupFailureCount: Int = 0
        private set

    fun recordCleanupOutcome(outcome: CardProfileCleanupOutcome) {
        lastCleanupOutcome = outcome
        if (outcome == CardProfileCleanupOutcome.WIPE_FAILED) {
            cleanupFailureCount += 1
        }
    }

    fun planIdentity(plan: Any): Int = System.identityHashCode(plan)

    fun authState(plan: CardWebAuthPlan): AuthRuntimeState {
        val id = planIdentity(plan)
        return authStates.getOrPut(id) { AuthRuntimeState(planId = id) }
    }

    fun isAuthPlanSettled(plan: CardWebAuthPlan): Boolean = authState(plan).settled

    fun tryStartAuth(plan: CardWebAuthPlan): Boolean {
        val state = authState(plan)
        if (state.started || state.settled) return false
        state.started = true
        return true
    }

    fun markAuthPlanSettled(plan: CardWebAuthPlan): Boolean {
        val state = authState(plan)
        if (state.settled) return false
        state.settled = true
        return true
    }

    fun rechargeState(plan: CardRechargeLaunchPlan): RechargeRuntimeState {
        val id = planIdentity(plan)
        return rechargeStates.getOrPut(id) { RechargeRuntimeState(planId = id) }
    }

    fun tryStartRecharge(plan: CardRechargeLaunchPlan): Boolean {
        val state = rechargeState(plan)
        if (state.started || state.webBootstrapped || state.handedToWechat || state.settled) return false
        state.started = true
        return true
    }

    fun recordCheckoutOrderId(plan: CardRechargeLaunchPlan, orderId: String) {
        val state = rechargeState(plan)
        if (!state.settled) {
            state.capturedOrderId = orderId
        }
    }

    fun markRechargeBootstrapped(plan: CardRechargeLaunchPlan): Boolean {
        val state = rechargeState(plan)
        if (state.webBootstrapped || state.handedToWechat || state.settled) return false
        state.webBootstrapped = true
        return true
    }

    fun tryBeginWechatHandoff(plan: CardRechargeLaunchPlan): Boolean {
        val state = rechargeState(plan)
        if (state.handedToWechat || state.settled) return false
        state.handedToWechat = true
        return true
    }

    fun rollbackWechatHandoff(plan: CardRechargeLaunchPlan) {
        val state = rechargeState(plan)
        if (!state.settled) {
            state.handedToWechat = false
        }
    }

    fun settleRecharge(plan: CardRechargeLaunchPlan): Pair<Boolean, String?> {
        val state = rechargeState(plan)
        if (state.settled) return false to null
        state.settled = true
        return true to state.capturedOrderId
    }

    fun pruneStalePlans(activeAuth: CardWebAuthPlan?, activeRecharge: CardRechargeLaunchPlan?) {
        val activeAuthId = activeAuth?.let(::planIdentity)
        authStates.keys.retainAll { it == activeAuthId }
        val activeRechargeId = activeRecharge?.let(::planIdentity)
        rechargeStates.keys.retainAll { it == activeRechargeId }
    }
}
