package com.ujsbox.feature.quzhi

import kotlinx.serialization.json.JsonObject

/** Inputs produced by the vendor integration for this account and this specific BLE session. */
internal class BleRateRequest(val deviceId: String, val macAddress: String, val mainType: Int, val subType: Int,
    val protocolType: String, val randomNumber: String, val signature: String)
internal class BleUploadRequest(val record: String, val protocolType: String, val randomNumber: String, val signature: String)
internal class BleRateAuthorization(val vendorOrder: String?, val downData: ByteArray)
internal class BleUploadReceipt(val order: String, val clearAuthorization: String?)

internal suspend fun QzxyCloudClient.authorizeBluetooth(auth: LoginSession, request: BleRateRequest): BleRateAuthorization {
    require(request.mainType in 0..255 && request.subType in 0..255 && request.signature.isNotBlank())
    val result = post("order/downRate/bluetooth/rateOrder", auth, mapOf(
        "xfModel" to "0", "deviceId" to request.deviceId, "macAddress" to request.macAddress,
        "bigTypeId" to request.mainType.toString(), "smallTypeId" to request.subType.toString(),
        "macType" to byteArrayOf(request.mainType.toByte(), request.subType.toByte()).toHexString(),
        "randomNumber" to request.randomNumber, "protocolType" to request.protocolType, "signature" to request.signature
    )) as? JsonObject ?: invalidData()
    if (result.text("accountId") != auth.accountId) invalidData()
    return BleRateAuthorization(result.text("orderNo"), result.text("downData")?.hexToByteArray() ?: invalidData())
}
internal suspend fun QzxyCloudClient.uploadBluetooth(auth: LoginSession, device: String, order: String, request: BleUploadRequest): BleUploadReceipt {
    require(request.record.isNotBlank() && request.signature.isNotBlank())
    val result = post("order/upload/bluetooth/data", auth, mapOf("xfData" to request.record, "randomNumber" to request.randomNumber,
        "protocolType" to request.protocolType, "signature" to request.signature)) as? JsonObject ?: invalidData()
    if (result.text("orderAccountId") != auth.accountId || result.text("deviceSnCode") != device || result.text("orderNo") != order) invalidData()
    return BleUploadReceipt(order,result.text("clData"))
}
