package com.ujsbox.core.common

import kotlinx.coroutines.flow.StateFlow

enum class ModuleCategory { SCHOOL, THIRD_PARTY }
enum class ModuleId(val key: String, val displayName: String, val category: ModuleCategory) {
    ACADEMIC("academic", "教务", ModuleCategory.SCHOOL),
    VOLUNTEER("volunteer", "志愿服务", ModuleCategory.SCHOOL),
    MAIL("mail", "校园邮箱", ModuleCategory.SCHOOL),
    PORTAL("portal", "校园门户", ModuleCategory.SCHOOL),
    CARD("card", "校园卡", ModuleCategory.SCHOOL),
    PANGGUAI("pangguai", "胖乖洗衣", ModuleCategory.THIRD_PARTY),
    QUZHI("quzhi", "趣智饮水", ModuleCategory.THIRD_PARTY),
    BATH("bath", "洗浴热水", ModuleCategory.THIRD_PARTY),
    BUS("bus", "实时公交", ModuleCategory.THIRD_PARTY),
    LIBRARY("library", "图书馆座位", ModuleCategory.THIRD_PARTY),
    PARCEL("parcel", "驿站取件", ModuleCategory.THIRD_PARTY),
    FEEDBACK("feedback", "意见反馈", ModuleCategory.THIRD_PARTY)
}
data class MaintenanceNotice(val title: String, val message: String, val originalServiceUrl: String?)
sealed interface ModuleAvailability {
    data object Active : ModuleAvailability
    data class Maintenance(val notice: MaintenanceNotice) : ModuleAvailability
}
interface CampusModuleEntry {
    val id: ModuleId
    val availability: StateFlow<ModuleAvailability>
}
sealed interface DomainError {
    data object NetworkUnavailable : DomainError
    data object Timeout : DomainError
    data class HttpFailure(val statusCode: Int, val userMessage: String) : DomainError
    data class ParseFailure(val userMessage: String) : DomainError
    data class AuthExpired(val userMessage: String) : DomainError
    data class VpnConflict(val userMessage: String, val canIgnore: Boolean) : DomainError
    data object BluetoothOff : DomainError
    data object BluetoothPermissionDenied : DomainError
    data class Unknown(val userMessage: String) : DomainError
}
