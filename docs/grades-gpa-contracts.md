# Grades & GPA Decoupling Contracts

本契约文档定义了成绩栏位与课表/考试彻底解耦后的 KMP 共享层数据模型、正方教务解析策略、状态机与双端消费约定。

## 1. 数据模型与向后兼容（`AcademicModels.kt`）

- `GradeItem` 新增字段全部提供默认值，保证历史本地缓存 JSON 无缝反序列化：
  - `recordKey: String = ""`（单条成绩记录稳定主键，解决多学期重修/补考同课程号冲突）
  - `academicYear: Int? = null`、`semesterCode: String? = null`（`"3"` 第一学期 / `"12"` 第二学期 / `"16"` 第三学期）
  - `courseNature: String = ""`（正方 `kcxzmc`，如 `必修课` / `选修课` / `校选修课`）
  - `courseCategory: String = ""`（正方 `kclbmc`，如 `通识教育必修` / `通识教育选修`）
  - `courseMark: String = ""`（正方 `kcbj`，如 `主修`）
  - `examNature: String = ""`（正方 `ksxz`，如 `正常考试` / `补考` / `重修`）
  - `isOutsidePlanOther: Boolean = false`（来自「学生学业情况查询」计划外 `qtkcxfyq` 节点）
  - `isSchoolElective: Boolean = false`（严格按 `kcxzmc` 匹配 `校选`/`公选`/`任选`，不误伤 `kclbmc="通识教育选修"` 的体育/计算机通识课）
  - `isInvalidated: Boolean = false`（正方 `cjsfzf == "是"`）
- `GradeBookSnapshot` 独立缓存于 `StorageNamespace.ACADEMIC` 下的 `grades.all.v1.$scope`，与按学期缓存的 `snapshot.v1.$scope.$year.$code` 互不干扰。
- `GradeBookSnapshot` 和 `GradesUiState` 均在构造函数末尾追加 `val evaluationNotice: GradeEvaluationNotice? = null`。历史快照按无提示读取。

```kotlin
@Serializable
data class GradeEvaluationNotice(
    val affectedTerms: List<String> = emptyList(),
    val queryBlocked: Boolean = false,
    val preservedCachedGrades: Boolean = false,
)
```

- `evaluationNotice != null` 表示正方提示学生尚未完成教学质量评价。双端在空列表和有成绩时都应提示完成评教后刷新。提示与网络错误、VPN 冲突、计划外课程分类降级分别展示。
- `affectedTerms` 只包含去重后的学年学期标签（如 `2026-2027学年1学期`），最多 16 项。没有可靠标签时使用通用文案。禁止将原始页面、错误文本或个人信息传给 UI 或诊断日志。
- `queryBlocked` 表示存在未开放查询等明确限制，或评教提示伴随错误响应。部分学期仍可能有成绩。仅有“未开放查询”时不生成评教提示。
- `preservedCachedGrades` 表示本次保留了全部或部分本地记录。此时 `cachedAtEpochMillis` 沿用被保留成绩的同步时间，时间未知时为 `null`。

## 2. 江苏大学正方教务 V9.0 实测对接规则（`ZfAcademicParser.kt` & `AcademicRepository.kt`）

1. **全本科成绩**：`POST /cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm={gradesCode}`，提交 `xnm=""`、`xqm=""` 自动分页拉取本科至今全部已修成绩。
2. **「其他课程」（计划外课程）**：
   - 从 SSO 菜单自动发现 `xsxy`（如 `clickMenu('N105515','/xsxy/xsxyqk_cxXsxyqkIndex.html',...)`）；
   - `GET /xsxy/xsxyqk_cxXsxyqkIndex.html?gnmkdm={auditCode}&layout=default` 提取隐藏表单参数（`xh_id`, `cjlrxn`, `cjlrxq`, `bkcjlrxn`, `bkcjlrxq`, `xscjcxkz`, `cjcxkzzt`, `cjztkz`, `cjzt`, `fromXh_id`）；
   - `POST /xsxy/xsxyqk_cxJxzxjhxfyqKcxx.html?gnmkdm={auditCode}` 携带 `xfyqjd_id=qtkcxfyq` 获取计划外「其他课程」JSON 数组，提取 `KCH`（兼容 `kch`）并与全量成绩按课程号精准匹配；
   - 若学业情况接口暂不可用，不阻断成绩展示，自动降级为 `AuditClassificationSource.FALLBACK_KEYWORD_ONLY` 并在 UI 展示温和提示。

### 评教受限时的全量成绩同步

1. 同步先尝试菜单中的成绩首页，找不到或不可用时尝试默认入口。GET 同时完成预加载，探测有总时限。临时网络错误和不可用入口不阻断 POST，登录失效、VPN 冲突和账号切换仍按原规则处理。按学期查询流程保持不变。
2. 首页和各页 POST 都可提供评教提示。已识别提示时，403 或无法解析的分页响应按本次全量查询受阻处理，避免残缺分页覆盖旧成绩。没有提示时保留原错误处理。
3. 返回空列表时，原有非空全量快照的成绩、计划外分类来源、课程号集合和时间戳原样保留，连同提示写回当前账号缓存。损坏的 JSON 不参与合并。无全量数据时，ViewModel 依次回退至内存成绩簿、当前学期成绩，仍无成绩时展示带提示的空态。
4. 部分成绩可用时，按学年和学期匹配受影响的旧记录，仅补回新结果中缺少的 `recordKey`，同键以新结果为准。没有可靠学期标签时不推测缺失记录。保留旧成绩时沿用旧时间戳。
5. 调整范围、筛选、排序、搜索和自定义 GPA 均保留提示。下一次无提示的成功同步会按新结果完整替换快照并清除旧提示。切换账号或重置调试状态清空原账号的内存成绩簿和提示。

## 3. 状态流与事件（`AcademicContracts.kt` & `GradeGpaCalculator.kt`）

- `AcademicUiState.Content.gradesState: GradesUiState` 完整承载成绩页状态（五态覆盖 + 动态范围 + 三组自动 GPA + 口径/筛选/排序 + 自定义算分模式与实时汇总）。
- 新增成绩专属事件（均不触发课表学期切换、小组件或提醒重算）：
  - `RefreshGrades`、`RetryGradesAfterVpnConflict`、`IgnoreGradesVpnConflictAndRetry`
  - `SelectGradesScope(scope)`
  - `SetGpaAttemptPolicy(policy)`（默认 `FIRST_ATTEMPT` 保研首考口径，支持 `HIGHEST_GRADE` / `ALL_ATTEMPTS`）
  - `SetGradeFilterPreset(preset)`、`SetGradeSortMode(mode)`、`SetGradeSearchQuery(query)`
  - `SetCustomGpaMode(enabled)`、`ToggleCustomGpaCourse(recordKey)`、`ApplyCustomGpaPreset(preset)`（退出自定义模式即清空临时勾选集合）
