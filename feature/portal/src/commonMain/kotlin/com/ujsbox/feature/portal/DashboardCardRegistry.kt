package com.ujsbox.feature.portal

enum class DashboardCardDensity { COMPACT, DETAILED }

data class DashboardCardSpec(
    val key: String,
    val title: String,
    val defaultVisible: Boolean = true,
    val supportsDensity: Boolean = true,
    val defaultDensity: DashboardCardDensity = DashboardCardDensity.DETAILED,
    val requiresCampusAccess: Boolean = true,
    val compactLabel: String = "简洁",
    val detailedLabel: String = "详细",
)

data class DashboardCard(
    val key: String,
    val title: String,
    val visible: Boolean = true,
    val density: DashboardCardDensity = DashboardCardRegistry.find(key)?.defaultDensity ?: DashboardCardDensity.DETAILED,
) {
    private val spec = DashboardCardRegistry.find(key)
    val supportsDensity = spec?.supportsDensity ?: false
    val requiresCampusAccess = spec?.requiresCampusAccess ?: false
    val compactLabel = spec?.compactLabel.orEmpty()
    val detailedLabel = spec?.detailedLabel.orEmpty()
}

object DashboardCardRegistry {
    val specs = listOf(
        DashboardCardSpec("academic", "今日课程", defaultDensity = DashboardCardDensity.COMPACT,
            compactLabel = "下一节课", detailedLabel = "全天列表"),
        DashboardCardSpec("volunteer", "志愿服务"),
        DashboardCardSpec("mail", "校园邮箱"),
        DashboardCardSpec("bus", "实时公交", supportsDensity = false, requiresCampusAccess = false),
        DashboardCardSpec("study", "去哪自习"),
        DashboardCardSpec("parcel", "驿站取件", supportsDensity = false, requiresCampusAccess = false),
        DashboardCardSpec("card", "校园卡"),
        DashboardCardSpec("bath", "洗浴热水", defaultVisible = false, supportsDensity = false, requiresCampusAccess = false),
    )
    private val byKey = specs.associateBy { it.key }
    internal fun find(key: String) = byKey[key]

    // First occurrence wins, including its visibility. Missing cards follow in registry order.
    internal fun restore(saved: String, withDensity: Boolean): List<DashboardCard> {
        val remaining = byKey.toMutableMap()
        return buildList {
            for (token in saved.split(',')) {
                val raw = token.trim()
                val key = raw.removePrefix("-").substringBefore(':')
                val spec = remaining.remove(key) ?: continue
                val density = if (withDensity && spec.supportsDensity) {
                    DashboardCardDensity.entries.find { it.name == raw.substringAfter(':', "") }
                } else null
                add(DashboardCard(key, spec.title, !raw.startsWith('-'), density ?: spec.defaultDensity))
            }
            for (spec in remaining.values) add(DashboardCard(spec.key, spec.title, spec.defaultVisible))
        }
    }
}
