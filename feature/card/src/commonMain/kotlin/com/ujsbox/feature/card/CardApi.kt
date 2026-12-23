package com.ujsbox.feature.card

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.schoolauth.*
import io.ktor.client.network.sockets.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject

internal class CardApi(
    private val repository: CardRepository, private val client: IsolatedHttpClient, private val owner: Owner,
    private val token: String, private val signals: PlatformNetworkSignalProvider, private val ignore: Boolean,
) {
    private val session = repository.session
    private val tsm = "/berserker-app/ykt/tsm/"
    private var rejected = false

    private suspend fun request(path: String, fields: Map<String, String> = emptyMap(), form: Boolean = false): JsonObject {
        try {
            return (client.cookies as CampusFeatureCookies).withCardLease(owner.scope) {
                repository.check(owner)
                if (rejected || validToken(token) == null) expired()
                val url = session.resolveTargetUrl(YKT + path)
                if (!CardNavigationPolicy.isCardOrigin(url)) invalid()
                val params = fields + ("synAccessSource" to "h5")
                val response = client.client.request(url) {
                    header("synjones-auth", "bearer $token")
                    header("synAccessSource", "h5")
                    header(HttpHeaders.Accept, "application/json")
                    header(HttpHeaders.CacheControl, "no-store")
                    if (form) {
                        method = HttpMethod.Post
                        setBody(FormDataContent(parameters { params.forEach { (k, v) -> append(k, v) } }))
                    } else params.forEach { (k, v) -> parameter(k, v) }
                }
                val status = response.status.value
                if (status == 401) expired()
                if (status !in 200..299) throw CampusFailure(DomainError.HttpFailure(status, "校园卡服务暂不可用"))
                parseResponse(response.bodyAsText())
            }
        } catch (e: CancellationException) { throw e }
        catch (e: CampusFailure) {
            if (e.error is DomainError.AuthExpired) {
                rejected = true
                repository.invalidate(owner, token)
            }
            throw e
        } catch (e: IOException) {
            val verdict = VpnConflictProbe().assess(CampusReachabilityResult.UNREACHABLE, signals.currentSignal(), ignore)
            throw CampusFailure(when {
                verdict == VpnConflictVerdict.POSSIBLE_CONFLICT -> DomainError.VpnConflict("校园卡服务无法连接，请检查 VPN 或代理", true)
                e is HttpRequestTimeoutException || e is ConnectTimeoutException || e is SocketTimeoutException -> DomainError.Timeout
                else -> DomainError.NetworkUnavailable
            })
        }
    }

    suspend fun config() = parseConfig(request("/berserker-app/frontInfo", mapOf("type" to "h5")))
    suspend fun cards(known: List<CardRecord>): List<CardRecord> {
        val live = try { parseCards(request(tsm + "queryCard")) }
        catch (e: CampusFailure) {
            if (e.error is DomainError.AuthExpired || e.error is DomainError.VpnConflict) throw e
            emptyList()
        }
        val complete = live.mapNotNull { item ->
            if (item.number.isNotBlank() && item.accounts.isNotEmpty()) item
            else known.singleOrNull { it.account == item.account }?.withLiveBalance(item)
        }
        if (complete.isNotEmpty() && complete.size == live.size) return complete
        return parseCards(request(tsm + "getCampusCards")).map { record ->
            live.singleOrNull { it.account == record.account }?.let { record.withLiveBalance(it) } ?: record
        }
    }
    suspend fun bills(page: Int, filter: BillDirectionFilter, month: String?) =
        parseBills(request("/berserker-search/search/personal/turnover", billParams(page, filter, month)), page)
    suspend fun methods() = parseMethods(request(tsm + "codebarPayinfo"))
    suspend fun code(method: PayMethod, limit: Int) = parseCode(request(tsm + "batchGetBarCodeGet", method.fields), limit)
    private suspend fun rules(item: String) = request("/charge/feeitem/singleFeeitem", mapOf("feeitemid" to item))
    suspend fun rechargeRules(item: String) = parseRechargeRules(rules(item))
    suspend fun electricRules() = parseElectricRules(rules("408"))
    private suspend fun dorm(selected: List<DormOption>) = request("/charge/feeitem/getThirdData", dormFields(selected), true)
    suspend fun options(selected: List<DormOption>) = parseOptions(dorm(selected))
    suspend fun reading(binding: DormBinding) = parseElectricity(dorm(binding.options()))

    suspend fun rechargePlan(kind: CardRechargeKind): CardRechargeLaunchPlan {
        repository.check(owner)
        if (rejected || validToken(token) == null) {
            repository.invalidate(owner, token)
            expired()
        }
        val isCard = kind == CardRechargeKind.CARD
        val path = if (isCard) "/campus-card/cardRecharge/" else "/charge-app/?name=pays&id=408"
        val target = session.resolveTargetUrl(YKT + path)
        if (!CardNavigationPolicy.isCardOrigin(target)) invalid()
        val vpn = Url(target).host == GATEWAY
        return CardRechargeLaunchPlan(kind, if (isCard) "校园卡充值" else "宿舍电费充值",
            target, if (vpn) "https://$GATEWAY" else YKT, vpn, token, webHosts)
    }

    suspend fun reconcile(kind: CardRechargeKind, id: String): String {
        val unknown = "暂未确认支付结果，请在学校订单中核对，勿重复充值"
        if (!orderPattern.matches(id)) return unknown
        val order = request("/charge/order/personal_data", mapOf("orderid" to id))
            .rows("orderList").singleOrNull { it.str("orderid") == id } ?: return unknown
        val fee = order.str("feeitemid")
        if (fee.isNotEmpty() && (kind == CardRechargeKind.ELECTRICITY) != (fee == "408")) return unknown
        val amount = yuan(order.str("tranamt"))?.takeIf { it > 0 } ?: return unknown
        when (order.str("status")) {
            "0" -> return "订单待支付，请先核对原订单"
            "2" -> return "订单已超时，请核对扣款记录"
            "1" -> if (kind == CardRechargeKind.CARD) return "学校订单显示已支付，请核对校园卡余额"
            else -> return unknown
        }
        val rows = request("/charge/turnover/app_account",
            mapOf("feeitemid" to "408", "app_page" to "1", "app_row" to "10")).rows("accountList")
        for (row in rows.sortedByDescending { it.str("ORDERID") == id }.take(10)) {
            val ref = row.str("ORDERID")
            if (ref != id && (ref.isNotEmpty() || yuan(row.str("TRANAMT").ifBlank { row.str("AMOUNT") }) != amount)) continue
            val turnover = row.str("TURNOVERID").takeIf(orderPattern::matches) ?: continue
            val detail = request("/charge/turnover/appAccountDetail", mapOf("turnoverid" to turnover)).get("turnoverBean") as? JsonObject ?: continue
            val nested = detail["orderBean"] as? JsonObject ?: continue
            val item = detail.str("feeitemid").ifBlank { (detail["feeitemBean"] as? JsonObject)?.str("feeitemid").orEmpty() }
            if (item !in setOf("", "408") || detail.str("turnoverid") != turnover ||
                nested.str("orderid") != id || yuan(detail.str("tranamt")) != amount) continue
            when (nested.str("flag").getOrNull(1)) {
                '1' -> return "学校已确认电费入账"
                '2' -> return "已支付，电费入账失败，请联系学校核对，勿重复充值"
            }
        }
        return "已支付，电费入账待确认，请勿重复充值"
    }
}
