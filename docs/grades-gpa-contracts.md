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

## 2. 江苏大学正方教务 V9.0 实测对接规则（`ZfAcademicParser.kt` & `AcademicRepository.kt`）

1. **全本科成绩**：`POST /cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm={gradesCode}`，提交 `xnm=""`、`xqm=""` 自动分页拉取本科至今全部已修成绩。
2. **「其他课程」（计划外课程）**：
   - 从 SSO 菜单自动发现 `xsxy`（如 `clickMenu('N105515','/xsxy/xsxyqk_cxXsxyqkIndex.html',...)`）；
   - `GET /xsxy/xsxyqk_cxXsxyqkIndex.html?gnmkdm={auditCode}&layout=default` 提取隐藏表单参数（`xh_id`, `cjlrxn`, `cjlrxq`, `bkcjlrxn`, `bkcjlrxq`, `xscjcxkz`, `cjcxkzzt`, `cjztkz`, `cjzt`, `fromXh_id`）；
   - `POST /xsxy/xsxyqk_cxJxzxjhxfyqKcxx.html?gnmkdm={auditCode}` 携带 `xfyqjd_id=qtkcxfyq` 获取计划外「其他课程」JSON 数组，提取 `KCH`（兼容 `kch`）并与全量成绩按课程号精准匹配；
   - 若学业情况接口暂不可用，不阻断成绩展示，自动降级为 `AuditClassificationSource.FALLBACK_KEYWORD_ONLY` 并在 UI 展示温和提示。

## 3. 状态流与事件（`AcademicContracts.kt` & `GradeGpaCalculator.kt`）

- `AcademicUiState.Content.gradesState: GradesUiState` 完整承载成绩页状态（五态覆盖 + 动态范围 + 三组自动 GPA + 口径/筛选/排序 + 自定义算分模式与实时汇总）。
- 新增成绩专属事件（均不触发课表学期切换、小组件或提醒重算）：
  - `RefreshGrades`、`RetryGradesAfterVpnConflict`、`IgnoreGradesVpnConflictAndRetry`
  - `SelectGradesScope(scope)`
  - `SetGpaAttemptPolicy(policy)`（默认 `FIRST_ATTEMPT` 保研首考口径，支持 `HIGHEST_GRADE` / `ALL_ATTEMPTS`）
  - `SetGradeFilterPreset(preset)`、`SetGradeSortMode(mode)`、`SetGradeSearchQuery(query)`
  - `SetCustomGpaMode(enabled)`、`ToggleCustomGpaCourse(recordKey)`、`ApplyCustomGpaPreset(preset)`（退出自定义模式即清空临时勾选集合）
