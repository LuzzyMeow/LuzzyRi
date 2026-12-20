# 知识库（Knowledge Base）前端 / Compose 设计

> 2.4.1 变更：前端知识库入口、列表/详情页与独立路由已删除；知识内容导入、索引状态、召回测试与嵌入模型设置合并到世界书设置页的「知识内容」分区，工具页只保留世界书。本文保留为历史 UI 设计参考。

> 状态：P1 已实现（基线 LuzzyRi `1.2.1 / 138`）；P2/P3 交互仍是设计稿
> 后端/数据/管线设计见 [`docs/knowledge-base-design.md`](./knowledge-base-design.md)。
> 所有 LuzzyRi 路径均已核实存在；Cherry Studio 路径来自调研报告记录的真实源码路径。
> 不确定项标 `UNVERIFIED`。

---

## 1. 设计原则

1. **单栏导航**：Cherry 是「左导航 + 中详情 + 右侧两个抽屉」三栏；Android 手机宽度不支持，改为「列表页 → 详情页」两级路由，RAG 配置与召回测试改为 `ModalBottomSheet`。
2. **只用主题角色色**：颜色一律走 `MaterialTheme.colorScheme.*`，禁止硬编码十六进制。Luzzy 暖灰主题定义在 `app/src/main/java/me/rerere/rikkahub/ui/theme/presets/LuzzyTheme.kt`。
3. **状态由 Room Flow 驱动**：不轮询。Cherry 的 2s 轮询是 Web 侧 IPC 的补丁，Android 用 `Flow` + `collectAsStateWithLifecycle`。
4. **不造新范式**：复用现有 `CardGroup`、`SwipeToDelete`、`ItemActionMenu`、`ModalBottomSheet`、`MarkdownBlock`、`ReorderableDrag`。
5. **进度必须可见**：任何超过 1 秒的操作都要有行内进度或全局进度条，且失败必须有可读原因与重试入口。

---

## 2. 信息架构与路由

### 2.1 页面层级

```
知识库列表页 (KnowledgeBaseListPage)        ← 分组 + 库卡片，长按/菜单进入分组管理
  └─ 库详情页 (KnowledgeBaseDetailPage)      ← 条目列表（含目录下钻）
       ├─ 条目详情/预览 (KnowledgeItemDetailSheet 或子路由)
       ├─ 笔记编辑器 (KnowledgeNoteEditorPage) ← 新建/编辑笔记
       ├─ 添加条目 (AddKnowledgeItemSheet)     ← 文件 / 笔记 / 链接 / 目录 四 Tab
       ├─ RAG 配置 (RagConfigSheet)
       └─ 召回测试 (RecallTestSheet)
设置页 (SettingPage) → 知识库入口（可选，见 2.4）
```

### 2.2 Screen 登记方式（真实机制）

`app/src/main/java/me/rerere/rikkahub/RouteActivity.kt` 使用 **Navigation 3**：

- `sealed interface Screen : NavKey`（L775），每个 Screen 是 `@Serializable` 的 `data object` / `data class`。
- 路由表在 `entryProvider { ... }`（L409）内，形如：
  ```kotlin
  entry<Screen.AssistantMemory> { key ->
      AssistantMemoryPage(key.id)
  }
  ```
- 起始页由 `rememberNavBackStack(startScreen)`（L344）决定，当前固定为 `Screen.Chat`。

**新增 Screen（P1）**：

```kotlin
// 追加到 sealed interface Screen 内
@Serializable data object KnowledgeBaseList : Screen
@Serializable data class KnowledgeBaseDetail(val id: String) : Screen
@Serializable data class KnowledgeNoteEditor(
    val baseId: String,
    val itemId: String? = null,   // null = 新建
    val parentId: String? = null, // 新建时归属的目录
) : Screen
```

**新增路由条目（P1）**：

```kotlin
entry<Screen.KnowledgeBaseList> { KnowledgeBaseListPage() }
entry<Screen.KnowledgeBaseDetail> { key -> KnowledgeBaseDetailPage(baseId = key.id) }
entry<Screen.KnowledgeNoteEditor> { key ->
    KnowledgeNoteEditorPage(baseId = key.baseId, itemId = key.itemId, parentId = key.parentId)
}
```

注意：
- `Screen` 成员必须 `@Serializable`（与现有 `Screen.SettingMigration` 的约束一致）。
- **不要把知识库列表页做成新的启动页**；`startScreen` 保持 `Screen.Chat`。
- 若后续需要从会话内跳转（P3 显式注入），用 `navController.navigate(Screen.KnowledgeBaseDetail(id))`，与现有 `ChatDrawer` 的导航方式一致。

### 2.3 入口位置

主入口放在**聊天抽屉**（`app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatDrawer.kt`，`DrawerActions()` 内，L674 起的一串 `DrawerEntry`）。新增一条：

```kotlin
DrawerEntry(
    icon = HugeIcons.Book02,                 // 已在项目中使用，可确认存在
    text = stringResource(R.string.knowledge_base_title),
    onClick = { navController.navigate(Screen.KnowledgeBaseList) },
)
```

放在「历史记录」之后、「媒体创作」之前（用户查资料属于高频入口）。

辅助入口（P1 可选）：设置页 `SettingPage.kt` 的「内容与工具」分组下加一行，与 `Screen.Skills` / `Screen.Workspaces` 同级，方便从设置找到。

### 2.4 Tab / 抽屉 / 底部弹层的取舍

| Cherry 形态 | LuzzyRi 形态 | 理由 |
|---|---|---|
| 左 `BaseNavigator`（250px，可拖拽 220–360） | 全屏 `KnowledgeBaseListPage` | 手机无横向空间；列表页用 `LazyColumn` + 分组 `stickyHeader` |
| 中 `KnowledgePageDetailSection` | `KnowledgeBaseDetailPage` 全屏 | 同上 |
| 右 `PageSidePanel`（RAG 配置 / 召回测试） | `ModalBottomSheet`（`SheetState`，支持 `skipPartiallyExpanded = true` 全展开） | 项目已大量使用 `ModalBottomSheet`（`ui/components/ai/`、`ui/pages/setting/`） |
| `Accordion`（受控、记录「已折叠」） | `LazyColumn` + `AnimatedVisibility`，折叠态 `rememberSaveable` | 分组数量少，不需要虚拟化嵌套 |
| `SegmentedControl`（导入/新建） | `SecondaryScrollableTabRow`（项目已在 `ui/pages/extensions/workspace/WorkspaceTerminalPage.kt` 使用）或 `PagerTabs` | M3 原生；`PrimaryTabRow` 在项目里未见使用 |
| `Dialog`（创建库、添加条目） | `ModalBottomSheet`（手机）或 `AlertDialog`（单字段） | 一致性与可达性 |

---

## 3. Compose 组件清单

组件放在 `app/src/main/java/me/rerere/rikkahub/ui/pages/knowledge/`（页面）与 `ui/components/knowledge/`（可复用）。命名沿用项目风格（`XxxPage` / `XxxSheet` / `XxxCard` / `XxxRow`）。

### 3.1 页面与 ViewModel

| 组件 | 职责 | 持有状态 |
|---|---|---|
| `KnowledgeBaseListPage` | 库列表：分组分段、未分组置顶、新建/重命名/删除/移动分组 | `KnowledgeBaseListVM`：`groups: StateFlow<List<KnowledgeGroupUi>>`、`bases: StateFlow<List<KnowledgeBaseUi>>`、`collapsedGroupIds: Set<String>`（`rememberSaveable`）、`dialog: DialogState` |
| `KnowledgeBaseListVM` | 读 `knowledge_base_group` / `knowledge_base` 的 Flow；提供 CRUD | 无 UI 状态，纯数据 |
| `KnowledgeBaseDetailPage` | 条目列表 + 目录下钻 + 顶部操作（添加、RAG、召回测试、重建索引） | `KnowledgeBaseDetailVM`：`base: StateFlow<KnowledgeBaseUi?>`、`directoryStack: StateFlow<List<KnowledgeItemUi>>`（目录栈）、`items: StateFlow<PagingData<KnowledgeItemUi> 或 List<KnowledgeItemUi>>`、`run: StateFlow<KnowledgeIndexRunUi?>`、`selection: Set<String>`（批量）、`sheet: DetailSheet?` |
| `KnowledgeNoteEditorPage` | 笔记标题 + Markdown 正文 + 工具栏 + 预览 | `KnowledgeNoteEditorVM`：`title: String`、`markdown: String`、`isDirty: Boolean`、`saving: Boolean`、`previewMode: Boolean`、`error: String?` |

### 3.2 列表与行

| 组件 | 职责 | 状态 |
|---|---|---|
| `KnowledgeBaseCard` | 单库卡片：名称、条目数、嵌入模型名、状态徽标 | 无状态（props） |
| `KnowledgeGroupHeader` | 分组标题行：名称、数量、折叠箭头、菜单 | 折叠态由父级 `rememberSaveable` 持有 |
| `KnowledgeItemRow` | 条目行：类型图标、标题、副标题（大小/分块数/失败原因）、状态徽标、行内进度、`ItemActionMenu` | 无状态；进度来自 `item.status` + `run` |
| `KnowledgeItemRowSkeleton` | 索引中的骨架 + 百分比 | 无状态 |
| `KnowledgeStatusBadge` | 状态 → 颜色/文案映射（`idle/parsing/chunking/embedding/completed/failed/deleting`） | 无状态，纯函数 `statusStyle(status)` |
| `KnowledgeBreadcrumb` | 目录下钻的路径条（库名 > 目录A > 目录B），点击回退 | 无状态（props: `List<KnowledgeItemUi>`） |
| `KnowledgeBatchBar` | 多选状态下的底部操作条（删除、重建、移动） | 无状态 |
| `KnowledgeEmptyState` | 空库 / 空目录 / 无搜索结果 | 无状态 |

### 3.3 添加条目

| 组件 | 职责 | 状态 |
|---|---|---|
| `AddKnowledgeItemSheet` | 底部弹层容器，四 Tab | `AddItemVM`：`tab: AddItemTab`、`fileSelections: List<Uri>`、`urlInput: String`、`urlValidation: UrlValidation`、`submitting: Boolean`、`conflicts: List<Conflict>` |
| `AddFileTab` | SAF 多选 + 拖入（Android 无拖拽，改「从文件选择」/「从已上传文件选择」） | 无状态（回调上抛） |
| `AddNoteTab` | 标题输入 + 「去编辑器」按钮 | 无状态 |
| `AddUrlTab` | 多行 `OutlinedTextField`，按行/逗号切分，实时校验 http/https，分别列出 valid/invalid 计数 | 无状态 |
| `AddDirectoryTab` | 目录名输入（+ P2 的 SAF 目录导入） | 无状态 |
| `KnowledgeConflictDialog` | 同名/同 hash 冲突：重命名 / 替换 / 跳过 | 无状态 |

### 3.4 RAG 配置

| 组件 | 职责 | 状态 |
|---|---|---|
| `RagConfigSheet` | `ModalBottomSheet`，分区滚动：文件处理 → 嵌入 → 重排 → 检索 → 高级分段 | `RagConfigVM`：`draft: RagConfigDraft`（全部字段的本地副本）、`dirty: Boolean`、`saving: Boolean`、`validation: RagConfigErrors` |
| `RagEmbeddingSection` | 嵌入模型选择（`ModelSelector(type = ModelType.EMBEDDING)`）+ 维度显示 + 「未配置」提示 | 无状态 |
| `RagRerankSection` | 重排开关 + 模型选择 + 「可选」说明 | 无状态 |
| `RagRetrievalSection` | TopK 滑块（1–50，默认 6）、阈值滑块（0–1，仅重排开启时显示）、混合检索开关 | 无状态 |
| `RagChunkingSection` | 折叠区：智能分段开关（structured/delimiter）、分隔符输入、chunkSize / overlap 数字输入，`overlap < size` 实时校验 | 无状态 |
| `RagRebuildConfirmDialog` | 换嵌入模型时的重建确认（显示将重算的条目数） | 无状态 |

### 3.5 召回测试

| 组件 | 职责 | 状态 |
|---|---|---|
| `RecallTestSheet` | 底部弹层：搜索框 + 结果列表 + 历史 | `RecallTestVM`：`query: String`、`history: List<String>`（`rememberSaveable`，按 baseId 存 5 条）、`loading: Boolean`、`error: String?`、`hits: List<KnowledgeRecallHitUi>`、`lastRequestId: Long`（丢弃过期响应） |
| `RecallSearchBar` | 输入 + 搜索按钮 + 历史下拉；IME 保护（`KeyboardActions` + `ImeAction.Search`） | 无状态 |
| `RecallResultCard` | 来源条目名、`#chunkIndex`、分数（按 `scoreKind` 显示 `cosine 0.83` / `rrf 0.021` / `rerank 0.91`）、正文 2 行折叠、点击展开、复制 | 无状态 |
| `RecallEmptyState` | 未配置嵌入模型 / 无命中 / 出错三种态 | 无状态 |

### 3.6 笔记编辑器

| 组件 | 职责 | 状态 |
|---|---|---|
| `MarkdownToolbar` | 按 `TextRange` 插入 Markdown 语法（标题、粗体、斜体、删除线、代码、代码块、引用、无序/有序列表、链接、分隔线、撤销/重做） | 无状态；操作由 `TextFieldValue` 回调上抛 |
| `MarkdownEditField` | `BasicTextField`（`TextFieldState`）+ 等宽字体 + 行号（可选） | 状态由 VM 持有 |
| `MarkdownPreview` | 复用 `ui/components/richtext/Markdown.kt` 的 `MarkdownBlock` | 无状态 |

---

## 4. 交互细节

### 4.1 上传与解析进度

- 选择文件后**立即**插入行（`status = parsing`，标题 = 文件名），不等解析完成。
- 行内进度：
  - `parsing` / `chunking`：不确定进度 → `LinearProgressIndicator`（indeterminate）+ 文案「解析中」/「分段中」。
  - `embedding`：确定进度 → 用 `knowledge_index_run.done_items / total_items` 算库级百分比；条目级百分比 `UNVERIFIED`（Cherry 有 `knowledge.item.embedding_progress`，LuzzyRi P1 只做库级 + 条目内「第 i/n 块」文案）。
  - `completed`：徽标转主色，副标题显示 `N 个分块`。
- 库级进度条固定在 `KnowledgeBaseDetailPage` 顶部（`run != null` 时显示），显示 `phase` 中文名 + `done/total` + 「取消」。
- **批量上限 100/批**（对齐 Cherry 的批量上限），超过时 UI 分批提交并给累计进度。

### 4.2 失败与重试

- 失败行：`error` 色徽标 + 副标题直接显示 `error_message`（不要只放 tooltip，触屏无 hover）。
- 行点击展开详情：`error_code`、原始文件大小、可执行动作「重试」「删除」「用 Craft 转换」（仅 `legacy_office_unsupported`）。
- 「重试」= 重置 `status = idle` 并重新入队该条目（`enqueueUniqueWork` 按库，允许增量）。
- 重建索引按钮：仅当库 `status != indexing` 时可用；批量时自动跳过 `deleting` 条目并提示跳过数。
- 库级失败横幅：库 `status == failed` 时，详情页在库级进度行与面包屑之间显示 `errorContainer` 横幅，内容为「上次索引失败」+ 最近一条 `knowledge_index_run.error_message`，并带「重建索引」按钮。原因缺失时显示「没有记录失败原因。」而不是隐藏横幅——否则又会回到「失败了但界面什么都不说」。
  - 判断逻辑是纯函数 `knowledgeIndexFailureNotice(base, lastRun)`（`ui/pages/knowledge/KnowledgeUi.kt`），只有 `failed` 才返回非 null，可单测。
  - 最近一条 run 由 `KnowledgeBaseDetailVM.lastRun` 提供（`repository.listIndexRuns(baseId).firstOrNull()`，随条目 Flow 重读，不额外轮询）。**不能**用 `getActiveIndexRun`：`abort()` 会把 run 标成已结束，失败后它就返回 null，横幅永远不出现（这是已修复的真实缺陷）。

### 4.3 批量操作

- 长按行进入多选（`combinedClickable` + `detectTapGestures(onLongPress)`）。
- 选中态：顶部 AppBar 切换为「已选 N 项」+ 全选/取消，底部 `KnowledgeBatchBar` 提供「删除」「重建索引」「移动到目录」。
- `SwipeToDelete` 仍保留单行左滑删除（复用 `ui/components/ui/SwipeToDelete.kt`，其注释明确要求「删除入口仍应在 ItemActionMenu 里保留一份」，两边都要有）。
- 删除必须给 `Snackbar` 撤销（`SwipeToDelete` 的既有约定：滑到底立即删除，不做确认）。

### 4.4 二级目录下钻与返回

- `directoryStack` 是 `List<KnowledgeItemUi>`，只存目录条目。
- 点击目录行：`push` 到栈，列表改为 `parentId = 目录 id` 的条目；顶部显示 `KnowledgeBreadcrumb`。
- 返回：系统返回键与面包屑都要处理。**优先让系统返回键先弹栈**——通过 `BackHandler(enabled = directoryStack.isNotEmpty()) { vm.popDirectory() }`，栈空时才交给 Nav3 返回上一页。
- 切库 / 切 Screen 时清栈（对齐 Cherry 的 `baseNavigationVersion` 清栈行为）。
- **嵌套层级限制**：P1 只允许「库 → 目录 → 条目」一级目录；P2 放开到二级目录（`parent_id` 已支持无限层，UI 限制为 2 层并在第 2 层隐藏「新建目录」）。理由：返回栈与面包屑在手机窄屏上超过 2 层就不可读。

### 4.5 笔记编辑器与 Markdown 工具栏

- 布局：`Scaffold` + `TopAppBar`（返回、标题输入、保存、预览切换）+ 正文区 + 底部工具栏。
- 标题：`OutlinedTextField`，单行，必填（空则保存按钮禁用）。
- 正文：`BasicTextField`，`TextFieldState`，等宽字体（`FontFamily.Monospace`），行高 1.5。
- 工具栏（`MarkdownToolbar`）：横向可滚动的 `IconButton` 行，操作基于当前 `TextSelection`：
  - 有选区：包裹（`**`、`*`、`~~`、`` ` ``）或按行前缀（`# `、`- `、`1. `、`> `）。
  - 无选区：插入占位并选中占位文本（例如插入 `**粗体**` 后选中「粗体」）。
  - 「代码块」插入 ```` ```\n\n``` ```` 并把光标放在中间。
- 撤销/重做：`TextFieldState` 自带 undo/redo（`androidx.compose.foundation.text.input`，Compose BOM `2026.09.00` 提供），不要自己实现历史栈。若实测发现该 API 在当前版本不可用，退化为「不做撤销，只做预览切换」，不要手写多级历史栈。
- 预览：切换 `previewMode`，用 `MarkdownBlock` 渲染。**不加载远程图片**（与 HTML 面板的安全约束一致）。
- 自动保存：`onStop` 或返回时若有 `isDirty` 则保存并提示；不弹「是否放弃」对话框（除非用户主动返回且保存失败）。
- 正文上限 1,000,000 字符（对齐 Cherry）；超出时输入框拒绝继续输入并提示。

### 4.6 召回测试结果卡

- 输入框 `ImeAction.Search`，回车触发；输入法组合中不触发（`onPreviewKeyEvent` 判断 `composition != null`）。
- 请求带 `requestId`（自增 `Long`），返回时 `requestId != lastRequestId` 直接丢弃，避免快速连搜串结果。
- 结果卡显示：
  - 第一行：条目标题 + `#chunkIndex` + 分数徽标（按 `scoreKind` 用不同颜色角色：`cosine` → `primary`，`rrf` → `tertiary`，`rerank` → `secondary`）。
  - 第二行：`heading`（若有），`labelSmall`，`onSurfaceVariant`。
  - 正文：`maxLines = 2`，`overflow = TextOverflow.Ellipsis`；点击卡片切换 `maxLines`（展开/收起）。
  - 右下角：复制按钮（复制 `title + "#" + ordinal + "\n" + text`）。
- 顶部显示本次参数摘要：「TopK 6 · 阈值 0.3 · 混合检索 开 · 重排 关」，让用户知道当前口径（这是 Cherry 卡片缺的一环，LuzzyRi 补上）。
- 历史：按 `baseId` 存最近 5 条查询（`rememberSaveable`，不落库）。

### 4.7 RAG 参数面板

- 分区顺序固定：**文件处理 → 嵌入 → 重排 → 检索 → 高级分段**（与 Cherry 一致，用户迁移无认知成本）。
- 所有编辑写进 `draft`，底部「保存」才提交；离开时若有 `dirty` 弹确认。
- 校验（与后端双重校验）：
  - `chunkOverlap < chunkSize`，否则保存按钮禁用并红字提示。
  - `chunkSize` 范围 128–8192；`topK` 1–50；`threshold` 0.0–1.0。
  - 未选嵌入模型时，「检索」「召回测试」区显示提示条「未配置嵌入模型，暂时无法检索」。**不要**承诺关键词检索：P1 只有纯向量内存余弦，FTS/混合检索属 P2（见 `knowledge-base-design.md` §11），文案与实现必须一致。
  - 召回测试在无嵌入模型时：面板顶部已有提示条，「测试」按钮置灰，且结果区**不显示**「阈值以上没有命中」——那会把「没有模型」误报成「阈值太高」，诱导用户去调阈值。守卫同时覆盖历史查询 chip（它们也调用 `run()`）。
- 换嵌入模型：保存时若库已有向量，弹 `RagRebuildConfirmDialog`（显示将重算 N 个条目），确认后才写库并触发重建。

---

## 5. 视觉规范（Luzzy 暖灰主题）

### 5.1 只用角色色

主题真值：`app/src/main/java/me/rerere/rikkahub/ui/theme/presets/LuzzyTheme.kt`（`LUZZY_THEME_ID = "luzzy"`）。**禁止在知识库 UI 里写任何 `Color(0x...)`**。

| 用途 | 角色 |
|---|---|
| 页面底色 | `colorScheme.background` |
| 卡片 / 弹层 | `colorScheme.surfaceContainerLow`（卡片）/ `surfaceContainerHigh`（弹层） |
| 分组标题行 | `colorScheme.surfaceContainer`（比卡片深一档，形成层级） |
| 主操作按钮、选中态 | `colorScheme.primary` / `onPrimary` |
| 状态：completed | `colorScheme.primary` |
| 状态：indexing（进行中） | `colorScheme.tertiary` |
| 状态：failed | `colorScheme.error` |
| 状态：idle / deleting | `colorScheme.onSurfaceVariant` |
| 分数徽标 cosine / rrf / rerank | `primary` / `tertiary` / `secondary` |
| 分隔线 | `colorScheme.outlineVariant` |
| 次级文字 | `colorScheme.onSurfaceVariant` |

### 5.2 间距与层级

- 基础间距：`4 / 8 / 12 / 16 / 24 dp`，页面左右 padding 16 dp。
- 卡片：`CardGroup`（`ui/components/ui/CardGroup.kt`）用于设置类表单（RAG 面板）；列表行用单层 `Surface` + `cardGroupItemShape(index, count)` 做首尾圆角，避免每行一个独立卡片导致视觉碎片。
- 圆角：`MaterialTheme.shapes.large`（列表行）/ `shapes.extraLarge`（弹层）。
- 层级：列表页 → 分组（`surfaceContainer`）→ 库卡片（`surfaceContainerLow`）。**不超过 3 层底色差异**，靠 `outlineVariant` 细边框辅助。
- 图标：与项目一致使用 HugeIcons。已核实项目内使用过的图标名（可直接复用）：`Book02`（知识库入口）、`File02`、`Files02`、`Folder01`、`FolderAdd`、`Link01`、`Search01`、`Edit01`、`PencilEdit01`、`Tag01`、`FileAdd`、`FileEdit`、`FileImport`、`ScanText`。条目类型映射建议：`file → File02`、`note → FileEdit`（`HugeIcons` 无 Note 系图标，已核实）、`url → Link01`、`directory → Folder01`。`HugeIcons` 命名规则为 `<名><两位编号>`，同族不同编号都可选，以编译通过为准。

### 5.3 深色模式

- 不写任何颜色分支：`LuzzyTheme.kt` 已提供 `standardLight` / `standardDark` 两套 `ColorScheme`。
- 骨架屏、进度条同样用角色色（`surfaceContainerHighest` / `primary`）。

---

## 6. 性能与手势

### 6.1 长列表

- `LazyColumn` + `key = item.id` + `contentType = item.type`。**key 必须用 id**：若用 index，索引轮询/插入会导致行内状态（勾选、菜单展开）错位复用。
- 行高固定（约 64 dp 双行 / 56 dp 单行），避免 `Modifier.animateContentSize` 在大列表里造成抖动。
- chunk 正文 `maxLines = 2`，且**不要在行内 `remember` 大字符串派生值**（`derivedStateOf` 只用于轻量计算）。
- 分页：P1 用 Paging 3（依赖已在 `app/build.gradle.kts`：`libs.androidx.paging.runtime`、`libs.androidx.paging.compose`、`libs.androidx.room.paging`，版本 `paging = "3.5.3"`），游标按 `sort_order, created_at`；`loadMore` 由 `LazyListState` 距底 < 4 行触发。
- 分组折叠用 `AnimatedVisibility`，折叠时**不组合**子项（`if (expanded)` 而非 `Modifier.alpha(0f)`）。

### 6.2 大文件

- 选择器阶段就检查 `file.length() > 50 MB` 并拒绝，不要拷进私有目录后再失败。
- 解析进度：`parsing` 阶段对大 PDF 显示页码（后端按页流式追加，前端只显示 indeterminate，避免频繁跨进程更新）。
- 预览：条目详情只预览前 2000 字符 + 「查看完整内容」进入 `Screen.KnowledgeNoteEditor` 或系统打开。

### 6.3 嵌套层级

- P1 一级目录，P2 二级。理由见 §4.4。
- 面包屑超宽时横向滚动，不换行（换行会挤压列表空间）。

### 6.4 拖拽排序的 Android 取舍

- Cherry 用 `@dnd-kit` 做分组与库的拖拽排序。
- Android 侧：**P1 不做拖拽排序**，改为 `ItemActionMenu` 的「上移 / 下移」。理由：
  - `LazyColumn` 内拖拽需要 `ReorderableDrag`（项目已有 `ui/components/ui/ReorderableDrag.kt`，`longPressReorder()`），但它与「长按进入多选」的手势冲突。
  - 分组与库都可能很多，拖拽在长列表里体验差且实现成本高。
- P2 若要做：只在「分组内库列表」开启拖拽，且必须 `detectDragGesturesAfterLongPress`，并放弃该区域的长按多选（用行首复选框替代）。

### 6.5 手势冲突清单

| 冲突 | 处理 |
|---|---|
| 左滑删除 vs 横向滚动 | `SwipeToDelete` 已限制 `enableDismissFromStartToEnd = false`；行内不放置可横滑组件 |
| 长按多选 vs 长按拖拽 | P1 只保留长按多选 |
| 目录下钻 vs 系统返回 | `BackHandler(enabled = directoryStack.isNotEmpty())` |
| 弹层内滚动 vs 弹层拖拽关闭 | `ModalBottomSheet` 用 `skipPartiallyExpanded = true`，内部 `LazyColumn` 可滚动时不抢手势 |
| 编辑器输入 vs 工具栏点击 | 工具栏点击后手动 `focusRequester.requestFocus()` 恢复焦点 |

---

## 7. 文案与状态映射

状态 → 中文文案（放 `app/src/main/res/values-zh/`，新增 `strings_knowledge.xml`）：

| status | 文案 | 颜色角色 |
|---|---|---|
| `idle` | 待处理 | `onSurfaceVariant` |
| `parsing` | 解析中 | `tertiary` |
| `chunking` | 分段中 | `tertiary` |
| `embedding` | 向量化中 | `tertiary` |
| `completed` | 已就绪 | `primary` |
| `failed` | 失败 | `error` |
| `deleting` | 删除中 | `onSurfaceVariant` |

`error_code` → 文案映射见后端文档 §5.4；前端只负责展示 `error_message`，不在 UI 层重新拼错误语义。

---

## 8. 分期与 UI 交付

### P1 UI 范围

1. `Screen.KnowledgeBaseList` / `Screen.KnowledgeBaseDetail` / `Screen.KnowledgeNoteEditor` 三条路由 + 抽屉入口。
2. `KnowledgeBaseListPage`（分组分段、未分组置顶、CRUD、空态）。
3. `KnowledgeBaseDetailPage`（条目列表、一级目录下钻、面包屑、状态徽标、行内进度、失败原因、批量删除、重建索引入口）。
4. `AddKnowledgeItemSheet`（文件 / 笔记 / 链接 / 目录 四 Tab，链接校验）。
5. `KnowledgeNoteEditorPage` + `MarkdownToolbar` + 预览。
6. `RagConfigSheet`（嵌入模型自动预选、TopK、阈值、分段参数、校验）。
7. `RecallTestSheet`（搜索、结果卡、参数摘要、历史）。

P1 不做：拖拽排序、二级目录、SAF 目录递归导入、Craft 转换引导弹窗、HTML 正文预览。

### P2 UI 范围

二级目录、`SwipeToDelete` + 撤销 Snackbar 的完善、库级规模警告、链接「内容可能过期 / 重新抓取」、批量移动。

### P3 UI 范围

重排模型选择与「重排后阈值」说明、Craft 转换引导、对话内显式选择知识库。

---

## 9. 待确认 / UNVERIFIED

| 条目 | 状态 | 说明 |
|---|---|---|
| `TextFieldState` 的 undo/redo API 在当前 Compose BOM（`2026.09.00`）下的具体行为 | `UNVERIFIED` | `androidx.compose.foundation.text.input` 已在项目中使用（`ui/components/ui/TextArea.kt`），但项目内**未见** `undoState` 调用；需实测确认后决定用内置撤销还是放弃撤销 |
| 条目级嵌入进度百分比 | `UNVERIFIED` | Cherry 有共享缓存的条目级进度；LuzzyRi P1 只做库级 + 「第 i/n 块」，是否加条目级取决于 Worker 更新频率 |
| 手机窄屏下面包屑 + 多选 + 批量条的布局是否挤压 | `UNVERIFIED` | 需真机/模拟器 `medium_phone` 验收 |
| 分组折叠态是否需要在进程重启后保留 | `UNVERIFIED` | P1 用 `rememberSaveable`（跨配置变更保留，进程死亡不保留） |
| `knowledge` 相关字符串资源是否需要全部语种 | `UNVERIFIED` | 至少补 `values/` 与 `values-zh/`，其余语种缺省回落英文 |
| `SecondaryScrollableTabRow` 的 `minTabWidth` 参数在项目 Compose 版本下是否稳定 | `UNVERIFIED` | 项目已有使用（`WorkspaceTerminalPage.kt`），但需确认非实验 API |

---

## 10. 关键路径索引（实现时按此取文件）

| 用途 | 路径 |
|---|---|
| 路由与 Screen | `app/src/main/java/me/rerere/rikkahub/RouteActivity.kt`（`sealed interface Screen` L775、`entryProvider` L409、`rememberNavBackStack` L344） |
| 抽屉入口 | `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatDrawer.kt`（`DrawerActions()`） |
| 设置入口 | `app/src/main/java/me/rerere/rikkahub/ui/pages/setting/SettingPage.kt` |
| 主题 | `app/src/main/java/me/rerere/rikkahub/ui/theme/presets/LuzzyTheme.kt`、`ui/theme/PresetTheme.kt` |
| 表单卡片 | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/CardGroup.kt`（`item` / `formItem` / `switchItem` / `cardGroupItemShape`） |
| 左滑删除 | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/SwipeToDelete.kt` |
| 行菜单 | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/ItemActionMenu.kt`（`ItemAction` / `ItemActionMenu`） |
| 分页 Tab | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/PagerTabs.kt` |
| 拖拽（P2） | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/ReorderableDrag.kt`（`longPressReorder()`） |
| Markdown 渲染 | `app/src/main/java/me/rerere/rikkahub/ui/components/richtext/Markdown.kt`（`MarkdownBlock`）、`MaterialMarkdown.kt` |
| 模型选择 | `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ModelList.kt`（`rememberModelListState` / `ModelSelector` / `ModelListSheet`） |
| 记忆召回测试卡（形态参考，不复用逻辑） | `app/src/main/java/me/rerere/rikkahub/ui/pages/memory/MemoryFilePage.kt`（`MemoryRecallTestCard`，L371 起） |
| 记忆设置页（形态参考） | `app/src/main/java/me/rerere/rikkahub/ui/pages/setting/MemorySettingsPage.kt` |
| 多行输入 | `app/src/main/java/me/rerere/rikkahub/ui/components/ui/TextArea.kt` |
| 字符串资源 | `app/src/main/res/values/`、`app/src/main/res/values-zh/`（新增 `strings_knowledge.xml`） |
