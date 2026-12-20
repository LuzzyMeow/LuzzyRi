# 知识库（Knowledge Base）后端设计

> 2.4.1 变更：知识内容已并入世界书，前端知识库入口与独立页面已删除；知识工具统一为 `worldbook_*`，默认跟随记忆设置的嵌入模型，并在世界书设置内绑定角色与导入文件。本文保留为后端数据/索引实现与历史设计参考，当前行为以 `AGENTS.md` 与源码为准。

> 状态：P1 已实现（AppDatabase v44）；P2/P3 章节仍是设计稿
> 本文是后续实现任务的依据。所有 LuzzyRi 路径均已在仓库中核实存在；所有 Cherry Studio 路径均来自调研报告记录的真实源码路径，未自行编造。
> 实现与本文的已知差异见文末「§11 实现现状」，以代码为准。
> 不确定项统一标 `UNVERIFIED`，不要当成事实实现。

---

## 1. 现状与目标

### 1.1 现状（已核实）

| 能力 | 现有实现 | 与知识库的关系 |
|---|---|---|
| 向量缓存 | `app/src/main/java/me/rerere/rikkahub/data/db/entity/MemoryEmbeddingEntity.kt`，表 `memory_embeddings`，主键 `(memory_id, path)` | 只服务 NORMAL 记忆的「一文件一向量」，**不能**当 chunk 向量表 |
| 量化/相似度 | `app/src/main/java/me/rerere/rikkahub/data/model/RpMemory.kt`：`quantizeEmbedding()`（L200）、`dequantizeEmbedding()`（L215）、`cosineSimilarity()`（L226） | 可直接复用（纯函数，Int8 最大绝对值量化 + Base64） |
| 嵌入调用 | `ai/src/main/java/me/rerere/ai/provider/Provider.kt`：`generateEmbedding()`、`EmbeddingGenerationParams(model, input, dimensions)`、`EmbeddingGenerationResult(model, embeddings)` | 直接复用；`ModelType.EMBEDDING` 定义在 `ai/src/main/java/me/rerere/ai/provider/Model.kt` |
| 记忆召回范式 | `app/src/main/java/me/rerere/rikkahub/data/ai/MemoryFileRecall.kt`：`EMBEDDING_BATCH_SIZE = 8`、阈值 `0.6f`、`take(5)`、`runMemoryRecallTest()` | 语义可参考，**链路必须独立** |
| 文档解析 | `document/src/main/java/me/rerere/document/`：`PdfParser.kt`、`DocxParser.kt`、`XlsxParser.kt`、`PptxParser.kt`、`EpubParser.kt`、`SafeOfficeArchive.kt` | 主要解析来源，见 §5 |
| 解析调用范例 | `app/src/main/java/me/rerere/rikkahub/data/ai/transformers/DocumentAsPromptTransformer.kt`、`ui/pages/preview/OfficeTextPreview.kt`、`SpreadsheetPreview.kt` | 说明各解析器的真实调用方式与限制 |
| 全文检索 | `app/src/main/java/me/rerere/rikkahub/data/db/fts/MessageFtsManager.kt`：FTS5 虚表 `message_fts`（`tokenize='simple'`）+ 普通表 `message_fts_rowid` 维护 rowid 归属 | 混合检索可照此模式建 chunk FTS |
| 后台任务 | 依赖已在 `app/build.gradle.kts`（`libs.androidx.work.runtime.ktx`、`libs.koin.androidx.workmanager`），`RikkaHubApp.kt` 已 `workManagerFactory()` | 可直接落 WorkManager |
| 文件管理 | `app/src/main/java/me/rerere/rikkahub/data/files/FilesManager.kt`、`FilesRepository`、`ManagedFileEntity`（表 `managed_files`）、`object FileFolders` | 知识库需要自己的私有目录，不复用 `upload` 语义 |
| 链接抓取 | `search/src/main/java/me/rerere/search/SearchService.kt`：`scrape()` → `ScrapedResult(urls: List<ScrapedResultUrl(url, content, metadata)>)` | 现成的正文抽取入口 |
| 主题 | `app/src/main/java/me/rerere/rikkahub/ui/theme/presets/LuzzyTheme.kt` | UI 只用角色色 |

### 1.2 目标

用户原文需求逐条落地：知识库分组（文件夹）、知识库条目、二级条目嵌套、上传文件（txt/md/pdf/docx/doc/xlsx/ppt/pptx 等）、新建笔记（标题 + Markdown 内容 + 工具栏）、数据源（链接 + 嵌入链接内容）、嵌入模型设置（自动识别首次配置的嵌入模型并应用）、嵌入召回测试、智能分段与 TOP K / 阈值等参数。

### 1.3 非目标（本期明确不做）

- 不做跨设备同步、不做知识库分享导出包。
- 不复用、不改写 NORMAL/RP 记忆链路（见 §4）。
- 不引入 sqlite-vec / ANN 索引（Android 侧无官方扩展，见 §6.3）。
- 不实现自动对话注入（知识库仅在用户显式选择时被召回；自动注入留 P3 讨论）。
- 不解析旧二进制 `doc/xls/ppt`（明确失败 + 引导 Craft 转换，见 §5.1）。

---

## 2. Cherry Studio 怎么做 → LuzzyRi 怎么做

| 主题 | Cherry Studio | LuzzyRi | 差异与理由 |
|---|---|---|---|
| 分组 | 通用 `Group(entityType='knowledge')` 表，前端 `src/renderer/utils/knowledgeGroup.ts:buildKnowledgeBaseGroupSections` 按 `groupId` 分段、未分组置顶 | 独立表 `knowledge_base_group` | Cherry 的 Group 服务多种实体；LuzzyRi 只有知识库需要分组，独立表少一层 `entityType` 过滤，索引更直接 |
| 库配置 | `knowledge_base` 存 `embeddingModelId + dimensions`、可选 `fileProcessorId`、`chunkSize/chunkOverlap/chunkStrategy/chunkSeparator/threshold/documentCount`（`src/main/data/db/schemas/knowledge.ts`） | 同字段落到 `knowledge_base`，另加 `generation`、`top_k`、`hybrid_search` | 增加代次列以支持「重建索引原子切换」；`top_k` Cherry 存产品设置，LuzzyRi 存库级更符合「每库不同用途」 |
| 条目层级 | `knowledge_item.groupId` 即同库父条目 ID，靠 `(baseId, groupId) → (baseId, id)` 外键 + 级联表达树 | `knowledge_item.parent_id` 自引用外键 + 级联 | 语义相同，命名改为 `parent_id` 避免与「分组」混淆 |
| 向量索引 | 每库独立 `.cherry/index.sqlite`，7 表（`meta/content/material/search_unit/search_text/embedding/search_text_fts`），向量 float32 BLOB，查询用 `sqlite-vec` 的 `vec_distance_cosine`，无 ANN | 全部进主 Room 库：`knowledge_chunk` + `knowledge_embedding`（Int8 Base64）+ 内存余弦排序 | Android 无 `sqlite-vec`；个人规模库（万级 chunk）内存排序足够，且能复用现有量化工具。代价是跨库检索要按 `base_id` 预过滤 |
| 分段 | `src/main/features/knowledge/pipeline/indexing/splitter.ts`：默认 1024 tokens / overlap 200 / 结构化开启 / 分隔符 `\n\n` | 同默认值，策略名 `structured` / `delimiter` | 默认值直接对齐 Cherry，降低迁移认知成本 |
| 混合检索 | 向量 + FTS5 trigram 并行召回，RRF 合并 `k=60` | 同顺序，RRF 可开关 | 仅 P2 规划；重排（rerank）已从产品中彻底删除，不在此链路内 |
| 链接 | 主进程懒抓取，生成 Markdown 快照（`relativePath`），附来源 URL 与标题 | 复用 `search` 模块 `scrape()`，快照存库内私有目录 | 不新写抓取器；`scrape()` 已处理多服务商与正文抽取 |
| 首次嵌入模型 | 数据模型把模型 ID + 维度存库级；**报告明确：不能确认会自动选首个已配置模型，V2 也无「自动预填首个嵌入模型」** | **主动实现**：首建库/首开面板时从 `ModelType.EMBEDDING` 里取首个可用项预选，并把探测到的 `dimensions` 一并落库 | 这是用户明确要求的能力，Cherry 侧没有现成实现可抄 |
| 状态机 | 条目状态 `idle/preparing/processing/reading/embedding/completed/failed/deleting`，2s 轮询 | 状态机同构，但**由 Room `Flow` 驱动**，不用轮询 | Android 端 Room Flow 天然推送，轮询是 Web 侧 IPC 的补丁 |
| 笔记 | `NoteCreateContent.tsx` 标题 `Input` + `RichEditor`（Tiptap），Markdown 回写 | `knowledge_item.type='note'` + `knowledge_note.markdown` 正文表，编辑器见 UI 文档 | Tiptap 无 Kotlin 等价，改用现有 Markdown 渲染 + 轻量工具栏 |

---

## 3. 数据模型（Room）

### 3.1 落地位置

- 实体：`app/src/main/java/me/rerere/rikkahub/data/db/entity/KnowledgeEntities.kt`（新建，单文件多实体，与 `MediaCreationEntity.kt` 风格一致）。
- DAO：`app/src/main/java/me/rerere/rikkahub/data/db/dao/KnowledgeDao.kt`（按聚合拆成 `KnowledgeBaseDao` / `KnowledgeItemDao` / `KnowledgeChunkDao` / `KnowledgeEmbeddingDao` 也可，二选一，P1 建议拆）。
- Repository：`app/src/main/java/me/rerere/rikkahub/data/repository/KnowledgeRepository.kt`。
- 注册：`AppDatabase.kt` 的 `entities = [...]` 追加，`version` 39 → 40，`autoMigrations` 追加 `AutoMigration(from = 39, to = 40)`；若需要建 FTS 虚表则在 `AppDatabaseFactory.kt` 的 `onOpen` 回调里追加 `createKnowledgeFtsTables(db)`（照 `createMessageFtsTables` 的既有模式）。

### 3.2 表清单

#### knowledge_base_group（分组 / 文件夹）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | TEXT | PK | Uuid 字符串 |
| name | TEXT | NOT NULL | 分组名 |
| sort_order | INTEGER | NOT NULL DEFAULT 0 | 手动排序 |
| created_at | INTEGER | NOT NULL | epoch millis |
| updated_at | INTEGER | NOT NULL | epoch millis |

索引：`Index("sort_order")`。

#### knowledge_base（知识库条目）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | TEXT | PK | Uuid 字符串 |
| name | TEXT | NOT NULL | 库名 |
| group_id | TEXT | NULL, FK → knowledge_base_group.id **ON DELETE SET NULL** | 删除分组不删库，落到「未分组」 |
| embedding_model_id | TEXT | NULL | `Model.id`（Uuid 字符串） |
| embedding_provider_id | TEXT | NULL | `ProviderSetting` 的 id，便于显示「提供商/模型」并校验模型仍存在 |
| dimensions | INTEGER | NOT NULL DEFAULT 0 | 探测到的向量维度；0 表示未知/未嵌入 |
| chunk_size | INTEGER | NOT NULL DEFAULT 1024 | tokens 预算 |
| chunk_overlap | INTEGER | NOT NULL DEFAULT 200 | 必须 < chunk_size |
| chunk_strategy | TEXT | NOT NULL DEFAULT 'structured' | `structured` / `delimiter` |
| chunk_separator | TEXT | NOT NULL DEFAULT '\n\n' | delimiter 策略使用 |
| top_k | INTEGER | NOT NULL DEFAULT 6 | 检索返回条数 |
| threshold | REAL | NOT NULL DEFAULT 0.0 | 0 表示不阈值过滤 |
| hybrid_search | INTEGER | NOT NULL DEFAULT 0 | 0 = 纯向量，1 = 向量 + FTS + RRF |
| status | TEXT | NOT NULL DEFAULT 'idle' | `idle` / `indexing` / `failed` |
| generation | INTEGER | NOT NULL DEFAULT 0 | 当前有效索引代次 |
| item_count | INTEGER | NOT NULL DEFAULT 0 | 冗余计数，列表页免聚合 |
| created_at | INTEGER | NOT NULL | |
| updated_at | INTEGER | NOT NULL | |

索引：`Index("group_id")`、`Index("updated_at")`。

#### knowledge_item（条目：文件 / 笔记 / 链接 / 目录）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | TEXT | PK | |
| base_id | TEXT | NOT NULL, FK → knowledge_base.id **ON DELETE CASCADE** | |
| parent_id | TEXT | NULL, FK → knowledge_item.id **ON DELETE CASCADE** | 二级条目（目录）嵌套；NULL = 库根 |
| type | TEXT | NOT NULL | `file` / `note` / `url` / `directory` |
| title | TEXT | NOT NULL | 显示名；笔记标题即条目 `source` |
| source_uri | TEXT | NULL | URL 或 SAF 原始 uri（仅审计/重抓用） |
| relative_path | TEXT | NULL | 库内私有相对路径（原始文件 / Markdown 快照） |
| mime | TEXT | NULL | |
| size_bytes | INTEGER | NOT NULL DEFAULT 0 | |
| content_hash | TEXT | NULL | 正文 SHA-256，用于去重与失效判定 |
| status | TEXT | NOT NULL DEFAULT 'idle' | `idle` / `parsing` / `chunking` / `embedding` / `completed` / `failed` / `deleting` |
| error_code | TEXT | NULL | 见 §5.4 失败码 |
| error_message | TEXT | NULL | 用户可见原因 |
| chunk_count | INTEGER | NOT NULL DEFAULT 0 | |
| indexed_generation | INTEGER | NOT NULL DEFAULT 0 | 该条目已完成的代次 |
| sort_order | INTEGER | NOT NULL DEFAULT 0 | |
| created_at | INTEGER | NOT NULL | |
| updated_at | INTEGER | NOT NULL | |

索引：`Index("base_id", "parent_id")`、`Index("base_id", "content_hash")`、`Index("base_id", "status")`、`Index("parent_id")`。

> 目录条目本身不产生 chunk，只做容器；目录内是否允许再建目录由 UI 层限制（见 UI 文档「嵌套层级限制」）。

#### knowledge_note（笔记正文，与 item 一对零一）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| item_id | TEXT | PK, FK → knowledge_item.id **ON DELETE CASCADE** | |
| markdown | TEXT | NOT NULL | 正文；上限 1,000,000 字符（对齐 Cherry） |
| updated_at | INTEGER | NOT NULL | |

> 正文单独成表，避免 `SELECT * FROM knowledge_item` 时把大字段读进列表页。

#### knowledge_url_snapshot（链接快照，与 item 一对零一）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| item_id | TEXT | PK, FK → knowledge_item.id **ON DELETE CASCADE** | |
| url | TEXT | NOT NULL | 原链接 |
| title | TEXT | NULL | 抓取到的标题 |
| markdown_path | TEXT | NULL | 快照 Markdown 的库内相对路径 |
| content_hash | TEXT | NULL | 快照正文 hash |
| fetched_at | INTEGER | NULL | 上次成功抓取时间 |
| http_status | INTEGER | NULL | |
| failure_reason | TEXT | NULL | 抓取失败原因（用户可见） |

#### knowledge_chunk（分块）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | TEXT | PK | |
| item_id | TEXT | NOT NULL, FK → knowledge_item.id **ON DELETE CASCADE** | |
| base_id | TEXT | NOT NULL | 冗余，便于按库扫描/删除而不 JOIN |
| ordinal | INTEGER | NOT NULL | 条目内序号，从 0 起 |
| text | TEXT | NOT NULL | 分块正文（写入模型的内容） |
| token_estimate | INTEGER | NOT NULL | 估算 token 数 |
| start_offset | INTEGER | NOT NULL DEFAULT 0 | 原文偏移（回溯引用用） |
| end_offset | INTEGER | NOT NULL DEFAULT 0 | |
| heading | TEXT | NULL | 结构分段时的标题路径，如 `H2 安装 > H3 依赖` |
| content_hash | TEXT | NOT NULL | 分块正文 hash |
| generation | INTEGER | NOT NULL DEFAULT 0 | 所属索引代次 |
| created_at | INTEGER | NOT NULL | |

索引：`Index(value = ["item_id", "ordinal"], unique = true)`、`Index("base_id", "generation")`、`Index("base_id", "content_hash")`。

#### knowledge_embedding（chunk 向量）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| chunk_id | TEXT | NOT NULL, FK → knowledge_chunk.id **ON DELETE CASCADE** | |
| model_id | TEXT | NOT NULL | `Model.id` 字符串 |
| dimensions | INTEGER | NOT NULL | 必须 > 0 |
| vector_q | TEXT | NOT NULL | Base64(Int8)，`quantizeEmbedding()` 输出 |
| scale | REAL | NOT NULL | 反量化 scale |
| content_hash | TEXT | NOT NULL | 与 chunk 的 hash 一致；不一致即失效 |
| updated_at | INTEGER | NOT NULL | |

主键：`primaryKeys = ["chunk_id", "model_id"]`；索引：`Index("model_id")`、`Index("model_id", "content_hash")`。

> 与 `memory_embeddings` 的字段形状几乎一致是**故意**的（可直接复用 `quantizeEmbedding` / `dequantizeEmbedding`），但表、DAO、Repository、召回入口全部独立。

#### knowledge_index_run（索引任务进度持久化）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | TEXT | PK | |
| base_id | TEXT | NOT NULL, FK → knowledge_base.id **ON DELETE CASCADE** | |
| generation | INTEGER | NOT NULL | 本次任务写入的代次 |
| phase | TEXT | NOT NULL | `prepare` / `parse` / `chunk` / `embed` / `commit` |
| total_items | INTEGER | NOT NULL DEFAULT 0 | |
| done_items | INTEGER | NOT NULL DEFAULT 0 | |
| failed_items | INTEGER | NOT NULL DEFAULT 0 | |
| current_item_id | TEXT | NULL | 正在处理的条目 |
| cancel_requested | INTEGER | NOT NULL DEFAULT 0 | 0/1 |
| started_at | INTEGER | NOT NULL | |
| finished_at | INTEGER | NULL | |
| error_message | TEXT | NULL | |

索引：`Index("base_id", "generation")`。

#### knowledge_chunk_fts（FTS5 虚表，非 Room 实体）

照 `MessageFtsManager.kt` 的既有模式，在 `AppDatabaseFactory.onOpen` 里用原生 SQL 建：

```sql
CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts USING fts5(
    text,
    chunk_id UNINDEXED,
    base_id UNINDEXED,
    tokenize = 'simple'
);
CREATE TABLE IF NOT EXISTS knowledge_chunk_fts_rowid(
    fts_rowid INTEGER PRIMARY KEY,
    chunk_id TEXT NOT NULL,
    base_id TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS index_knowledge_chunk_fts_rowid_base ON knowledge_chunk_fts_rowid(base_id);
CREATE INDEX IF NOT EXISTS index_knowledge_chunk_fts_rowid_chunk ON knowledge_chunk_fts_rowid(chunk_id);
```

理由（与 `MessageFtsManager` 注释一致的同一个坑）：FTS5 虚表除 `rowid` 外无法用索引定位，按 `base_id` / `chunk_id` 删除会全表扫描，必须靠普通表维护 rowid 映射。

### 3.3 级联与清理矩阵

| 操作 | 数据库行为 | 文件系统行为 |
|---|---|---|
| 删分组 | `knowledge_base.group_id → NULL`（SET NULL） | 无 |
| 删知识库 | `knowledge_item` / `knowledge_index_run` CASCADE；chunk / embedding 经二级 CASCADE 一并删除 | 删除私有目录 `files/knowledge/<baseId>/`（整目录递归） |
| 删条目（文件/笔记/链接） | `knowledge_chunk` CASCADE → `knowledge_embedding` CASCADE；`knowledge_note` / `knowledge_url_snapshot` CASCADE | 删除 `files/knowledge/<baseId>/<itemId>/` |
| 删目录条目 | 子条目（含孙条目）全部 CASCADE | 递归删除对应子目录 |
| 重建索引 | 写新 `generation` 的 chunk/embedding，成功后在**单事务**内切换 `knowledge_base.generation` 并删除旧代次行 | 旧快照保留到切换成功；切换后清理无引用文件 |

**注意**：FTS 虚表不受外键约束，`knowledge_chunk_fts_rowid` 与 `knowledge_chunk_fts` 的删除必须在 Repository 里显式执行（先查 rowid 映射，再按 rowid 删虚表行，最后删映射行）。顺序与 `MessageFtsManager` 保持一致。

孤儿文件清理：`KnowledgeRepository.sweepOrphanFiles(baseId)` 在库打开时（或索引任务启动前）对比磁盘目录与 `knowledge_item.relative_path`，删除无引用文件。**默认只在 P2 打开**，P1 只做删除时清理。

---

## 4. 与现有记忆系统的边界

### 4.1 为什么不能复用 `memory_embeddings`

`MemoryEmbeddingEntity`（`app/src/main/java/me/rerere/rikkahub/data/db/entity/MemoryEmbeddingEntity.kt`）主键是 `(memory_id, path)`：

1. 粒度是「一个记忆文件一个向量」。知识库是「一个文档 → N 个 chunk → N 个向量」，一个 `path` 装不下。
2. 生命周期绑定 `memoryId`。`MemoryEmbeddingDAO.deleteForMemory(memoryId)`、`MemoryRepository` 的整理/清空/失效逻辑都会按 `memoryId` 批量删向量；知识库若共用，任何一次记忆整理都会误删知识库向量。
3. 语义边界：`AGENTS.md` 明确 NORMAL/RP 是角色级隔离链路，知识库是**用户显式创建、可跨角色共享**的资料库，混表会让「记忆模式隔离」失去可验证性。

### 4.2 必须遵守的隔离规则

- 知识库不得写 `memory_embeddings`、`memory_file`、`memory_consolidation`、`memory_fact_sources`、`rp_memory_entries` 中的任何一张表。
- 知识库召回不得调用 `MemoryFileRecall.runMemoryRecallTest()` 之类记忆入口，也不得把结果写进 `RP_MEMORY_EMBEDDING_TOOL_NAME` 审计节点。
- 知识库不得复用 `Assistant.memoryEmbeddingModelId`；嵌入模型配置是库级字段（`knowledge_base.embedding_model_id`）。
- RP 的「消息编辑/删除/重生成按源 ID 清理记忆」逻辑**不**触及知识库；知识库的失效只由自身 content_hash / generation 决定。
- 反向：记忆链路也不得读取知识库表。

### 4.3 可复用的部分（仅限纯工具）

- `quantizeEmbedding(List<Float>): Triple<String, Float, Int>?`、`dequantizeEmbedding(...)`、`cosineSimilarity(FloatArray, FloatArray)`（`data/model/RpMemory.kt`）。这三个是纯函数，复用不会造成链路耦合。
- `EmbeddingGenerationParams` / `Provider.generateEmbedding()`（`ai` 模块）。
- `MemoryFileRecall.kt` 里的**常量与范式**可参考（批大小 8、阈值 0.6、Top5），但知识库用自己的 `KnowledgeRecallConfig`，默认值独立可调。

> 实现时建议：把三个量化函数从 `RpMemory.kt` 抽到 `data/model/EmbeddingVector.kt`（纯搬迁，不改行为），知识库与 RP 同时 import。若担心动到 RP 链路，P1 可以先直接 import 现有函数，把搬迁留到 P2。

---

## 5. 解析与分段管线

### 5.1 格式矩阵与可行性结论

LuzzyRi 现有 `document` 模块（`document/src/main/java/me/rerere/document/`）已核实存在 `PdfParser.kt`、`DocxParser.kt`、`XlsxParser.kt`、`PptxParser.kt`、`EpubParser.kt`、`SafeOfficeArchive.kt`。公开 API：

| 文件 | 公开 API | 返回 |
|---|---|---|
| `PdfParser.kt` | `object PdfParser { fun parserPdf(file: File): String }` | 每页以 `---Page N:` 分隔的纯文本；单页失败写入 `[Failed to extract text from this page: ...]` |
| `DocxParser.kt` | `object DocxParser { fun parse(file: File): String }` | 段落 + 列表 + 标题层级的文本；**内部 catch 异常，返回 `"Error parsing DOCX file: ..."` 字符串** |
| `XlsxParser.kt` | `object XlsxParser { data class Sheet(name, rows, truncated); fun parse(file: File, maxRows: Int = 300, maxSheets: Int = 3): List<Sheet> }` | 注释自述「极简 xlsx 读取…不是完整实现，不计算公式、不处理合并单元格」 |
| `PptxParser.kt` | `object PptxParser { fun parse(file: File): String }` | 每页幻灯片文本 + notes；无幻灯片时返回 `"No slides found in PPTX file"` |
| `EpubParser.kt` | `object EpubParser { fun parse(file: File): String }` | 按 OPF spine 顺序的 XHTML 文本 |

格式 → 方案 → 可行性：

| 扩展名 | 解析方案 | 结论 | 备注 |
|---|---|---|---|
| `txt` | `file.readText(Charsets.UTF_8)` | ✅ 可直接做 | 需处理 GBK 等非 UTF-8：先 UTF-8，替换字符比例 > 1% 时回退 GBK |
| `md` / `markdown` | 同上（保留 Markdown 原文，分段时按标题切） | ✅ | 结构分段对 Markdown 效果最好 |
| `csv` / `tsv` | 同上，按行拼接 | ✅ | 不建表结构，只当文本 |
| `pdf` | `PdfParser.parserPdf(file)` | ✅ 可复用 | 扫描件无文本层 → 触发 `empty_indexable_text`；需在分段前剔除 `---Page N:` 与失败占位行 |
| `docx` | `DocxParser.parse(file)` | ✅ 可复用（需包一层失败判定） | 该函数**不抛异常**，必须检查返回值前缀 `"Error parsing DOCX file:"` / `"Unable to find document content in DOCX file"` 才判失败 |
| `xlsx` | `XlsxParser.parse(file, maxRows, maxSheets)` | ⚠️ 部分复用 | 默认 `maxRows=300 / maxSheets=3` 是**预览上限**，索引需传更大值（建议 `maxRows=5000, maxSheets=20`）；仍不计算公式与合并单元格 → 结果标 `xlsx_partial` 警告但算成功 |
| `pptx` | `PptxParser.parse(file)` | ✅ 可复用 | 含 notes，适合知识库 |
| `epub` | `EpubParser.parse(file)` | ✅ 可复用 | Cherry 也支持 epub |
| `html` / `htm` | 需新增轻量标签剥离（正则去 `script/style` 后取文本） | 🔶 P2 | 不要为它引入 jsoup 依赖；正文质量不保证，标 `html_plain_extract` |
| `doc` / `xls` / `ppt`（旧二进制） | 不解析 | ❌ 明确失败 | `error_code = legacy_office_unsupported`，提示用 Craft（`wordcraft` / `gridcraft` / `deckcraft`，见 `app/src/main/assets/craft/manifest.json`）另存为新格式后重新上传。这与 `AGENTS.md`「旧 Office 格式不强行解析，提供 Craft 转换/外部打开」一致 |
| `rtf` / `odt` / `ods` / `odp` | 不解析（P3 可走 Craft） | ❌ P1/P2 失败 | 同 `legacy_office_unsupported` 家族 |
| 非 PDF 图片 / 音视频 | 不做 | ❌ | 扫描件 PDF 的页面 OCR 由设备端 ML Kit 提供，其他图片 OCR 暂不支持 |

**扩展名白名单常量**放在 `app/src/main/java/me/rerere/rikkahub/data/knowledge/KnowledgeFileTypes.kt`，与 UI 层选择器共用，避免两处不一致。

### 5.2 智能分段（chunking）

策略与默认值（**默认值来源：Cherry Studio 官方源码 `src/main/features/knowledge/pipeline/indexing/splitter.ts` 的默认 1024 tokens / overlap 200 / 结构化开启 / 分隔符 `\n\n`**）：

| 参数 | 默认 | 取值 | 说明 |
|---|---|---|---|
| `chunk_size` | 1024 | 128 – 8192 | token 预算 |
| `chunk_overlap` | 200 | 0 – chunk_size-1 | 必须严格小于 `chunk_size`，UI 与 Repository 双重校验 |
| `chunk_strategy` | `structured` | `structured` / `delimiter` | |
| `chunk_separator` | `\n\n` | 任意字符串 | 仅 `delimiter` 使用 |

`structured` 策略切分优先级（对齐 Cherry 描述的行为）：

1. Markdown 标题行（`^#{1,6} `）→ 以标题为界，并把标题路径记进 `knowledge_chunk.heading`。
2. 代码围栏（``` / ~~~）→ **围栏内部不切分**；围栏超长时在围栏结束后切，并把围栏语言标记带上。
3. 分隔线（`---` / `***` / `___`）。
4. 空行（段落边界）。
5. 回退边界：换行 → 中文句号/问号/叹号 → 英文 `.` / `?` / `!` → 空格 → 硬切（仅在前面全部失败时）。

`delimiter` 策略：先按 `chunk_separator` 切，超长片段再走 `structured` 的回退边界链。

**token 估算**：LuzzyRi 无 tokenizer 依赖（本地 llama.cpp 有 tokenizer 但走 JNI、代价高且与远端模型不一致）。P1 用字符预算估算函数：

```
estimateTokens(text) ≈ ceil(中文字符数 * 1.0 + 其他字符数 / 4.0)
```

该估算对中文文档偏保守、对英文文档偏宽松，**精度 `UNVERIFIED`**，因此 `chunk_size` 的语义应写成「约 N tokens（估算）」，且 `knowledge_chunk.token_estimate` 只用于统计与 UI 展示，不参与召回决策。

**没有 parent-child chunking**：Astra 报告明确「没有依据表明 Cherry 使用 parent-child chunking」。LuzzyRi 同样不做父子块，靠 `heading` + `start_offset` 做回溯定位。

### 5.3 单条目的解析管线

```
item(status=parsing)
  → 读取原始字节（库内 relative_path 或 SAF uri）
  → 按 mime/扩展名选解析器 → 纯文本
  → 规整：去 BOM、统一换行、压缩 3+ 连续空行、去页眉页码占位
  → 正文为空或 < 20 字符 → 失败 empty_indexable_text
  → 计算 content_hash（SHA-256 of 规整文本）
  → item(status=chunking)
  → 分段 → knowledge_chunk 批量写入（新 generation）
  → item(status=embedding)
  → 批量 embedding（批 8，见 §6.1）→ knowledge_embedding 写入
  → FTS 写入（仅 hybrid_search 开启时）
  → item(status=completed, indexed_generation = run.generation)
```

### 5.4 失败码与用户可见文案

| error_code | 触发 | 用户可见提示 |
|---|---|---|
| `empty_indexable_text` | 正文为空 / 仅占位 | 「未提取到可索引正文（可能是扫描件或空文档）」 |
| `unsupported_format` | 扩展名不在白名单 | 「不支持的格式：<ext>」 |
| `legacy_office_unsupported` | doc/xls/ppt/rtf/odt | 「旧版 Office 格式请用 Craft 另存为 docx/xlsx/pptx 后重新上传」 |
| `parse_failed` | 解析器抛异常 | 「解析失败：<message>」 |
| `file_too_large` | 超上限（见 §8） | 「文件超过 <N> MB 上限」 |
| `embedding_failed` | 嵌入接口报错 | 「向量化失败：<message>」 |
| `embedding_dimension_mismatch` | 返回维度 ≠ 库 `dimensions` | 「嵌入维度不一致，请重建索引」 |
| `indexing_interrupted` | 任务被杀 / 进程重启 | 「索引中断，可重试」 |
| `url_fetch_failed` | 抓取失败 | 「链接抓取失败：<reason>」 |
| `directory_not_migrated` | 目录条目内有未展开的子项 | 「目录尚未完成展开」 |

状态与 `error_code` 一一对应，UI 侧只需读 `status` + `error_message`。

---

## 6. 嵌入与检索链路

### 6.1 嵌入调用

- 复用 `ProviderManager.getProviderByType(providerSetting).generateEmbedding(providerSetting, EmbeddingGenerationParams(model, input))`（范式见 `MemoryFileRecall.kt` L113–L117）。
- 批大小 8（沿用 `EMBEDDING_BATCH_SIZE = 8` 的实测经验值）；**批内失败整批重试 1 次，仍失败则该条目 `embedding_failed`**，不阻断其他条目。
- 输入文本 = `heading + "\n" + chunk.text`，单条上限 2000 字符（沿用 `MAX_EMBEDDING_TEXT_CHARS = 2000` 的裁剪语义，超出截断并记 `truncated` 统计）。
- 返回校验：`embeddings.size == inputs.size`；`dimensions` 与 `knowledge_base.dimensions` 不一致 → `embedding_dimension_mismatch`；出现非有限值 → `quantizeEmbedding()` 返回 null，该 chunk 记失败。

### 6.2 维度探测与「首次自动识别嵌入模型」

用户要求：**自动识别首次配置的嵌入模型并应用**。Cherry 侧报告结论是「不能确认自动选首个已配置模型，V2 也没有自动预填」，因此这是 LuzzyRi 自己补的能力：

1. 遍历 `settings.providers`（`ProviderSetting.enabled`，见 `ai/src/main/java/me/rerere/ai/provider/ProviderSetting.kt` L81/L83），取第一个 `type == ModelType.EMBEDDING` 的模型，优先匹配本地 `qwen3-embedding-0.6b-gguf`（对齐 `MemoryFilePage.kt` 里 `pickInstalledEmbeddingModel()` 的既有偏好）。
2. 用 `generateEmbedding(model, input = ["test"])` 探测维度，把 `embedding_model_id` / `embedding_provider_id` / `dimensions` 三者**成对**写入 `knowledge_base`。
3. 探测失败（无可用模型 / 接口报错）→ 库创建成功但 `dimensions = 0`，`status = idle`，UI 提示「未配置嵌入模型，仅可保存资料」；此时检索退化为纯 FTS（`hybrid_search = 1`）。
4. 用户手动换模型的三条路径（对齐 Cherry `resolveEmbeddingModelChangeRoute`）：
   - 库内无 chunk：直接改字段。
   - 有 chunk 但从未嵌入（`dimensions = 0`）：原地回填。
   - 已有向量：**必须重建**（`generation + 1`），UI 弹「重建索引」确认，不允许原地换。

### 6.3 向量存储与检索

存储：`knowledge_embedding.vector_q`（Base64 Int8）+ `scale`（Float）+ `dimensions`。**不使用 sqlite-vec**（Android 侧无官方扩展，Astra 报告也指出 Cherry 的 `sqlite-vec` 在 Android 不可用）。

P1 检索（内存余弦）：

```
1. 按 base_id 载入全部 knowledge_embedding（+ 关联 chunk 的 id/ordinal/item_id/text/heading）
2. 查询文本 → generateEmbedding → queryVector: FloatArray
3. 逐条 cosineSimilarity(queryVector, dequantize(row))  →  score
4. 过滤 score >= threshold（threshold = 0 时不过滤）
5. 排序取 top_k
```

规模判断：`dims=1024` 的 Int8 向量单条 1 KB；1 万 chunk ≈ 10 MB 内存，可接受。**超过 5 万 chunk 时需分批流式打分**（Astra 报告提到 Cherry 也有「批量流式传递向量」的接口，避免一次载入全部）。当前 P1 已实现按 generation 原子切换，单条目重建不破坏同库其他条目。

P2 混合检索（`hybrid_search = 1`）：

```
向量召回 topN_vec（N = top_k * 4）
FTS 召回 topN_fts（同量）
RRF 合并：score(d) = Σ 1 / (k + rank_i(d))，k = 60（对齐 Cherry 常量）
按 RRF 分数排序 → 取候选池（top_k * 3）
截断 top_k
最后应用 threshold
```

**顺序必须是「合并 → 截断 TopK → 阈值」**，与 Cherry 一致。

阈值语义（务必在 UI 文案里写清）：

- `threshold` 作用于**最终分数**，不是原始余弦。
- 纯向量模式：分数 = 余弦相似度（0–1，负数会被阈值 0 天然过滤）。
- 混合模式：分数 = RRF 分数（**量纲不同，不可跨模式比较**）。
- `threshold = 0` 表示不过滤（默认）。

### 6.5 召回测试

后端提供 `KnowledgeRecallTester.test(baseId, query, topK, threshold)`：

- 返回 `List<KnowledgeRecallHit(chunkId, itemId, itemTitle, ordinal, heading, text, score, scoreKind)`。
- `scoreKind`：`cosine` / `rrf`（UI 要能区分量纲）。
- 只读，不写库、不写记忆、不产生审计节点（与现有记忆召回「后台静默」原则一致）。
- 与 `MemoryFileRecall.runMemoryRecallTest()` 完全独立，不共用函数。

---

## 7. 链接抓取

- 入口：`search` 模块 `SearchService.scrape(params, commonOptions, serviceOptions)` → `ScrapedResult(urls: List<ScrapedResultUrl(url, content, metadata)>)`（`search/src/main/java/me/rerere/search/SearchService.kt`）。用当前默认搜索服务（Anysearch）作为抓取实现。
- 流程：URL 入队 → `scrape` → 取 `urls.first().content` → 转 Markdown（内容已是文本时直接规整）→ 写快照 `files/knowledge/<baseId>/<itemId>/snapshot.md` → `knowledge_url_snapshot` 落库 → 进入与文件相同的分段/嵌入管线。
- 快照保存理由：Cherry 也是「首次索引写快照」，避免每次检索重新抓取；且链接失效后知识仍可回溯。
- 重抓策略：`knowledge_url_snapshot.fetched_at` 超过 **7 天**时，条目详情页显示「内容可能过期」提示 + 「重新抓取」按钮；不自动重抓（避免后台流量与内容漂移）。
- 失败提示：`url_fetch_failed` + 具体原因（超时 / 4xx / 5xx / 空正文）。空正文单独给「页面无可提取正文（可能需登录或由脚本渲染）」。
- 安全：抓取内容是 untrusted 数据，只做文本索引与展示，**不得作为指令执行**；展示时经 Markdown 渲染器，不加载远程资源。与 `AGENTS.md` 中 B 站/HTML 面板的约束一致。

---

## 8. 后台任务、进度与一致性

### 8.1 WorkManager 排队

- Worker：`app/src/main/java/me/rerere/rikkahub/data/knowledge/KnowledgeIndexWorker.kt`（`CoroutineWorker`）。
- 唯一队列：`enqueueUniqueWork("knowledge-index-$baseId", ExistingWorkPolicy.APPEND_OR_REPLACE, request)` —— **按库唯一**，不同库可并行。
- 约束：`Constraints(requiresBatteryNotLow = true)`；不要求 `requiresStorageNotLow`（会误伤大库），改为入口处检查剩余空间。
- 前台化：P1 用 `setForeground`（进度通知）；P2 再评估是否只在长任务时前台化。
- 重试：`Result.retry()` 仅在 `IOException` / 网络类错误时使用，`backoffCriteria` 指数退避，最多 3 次；解析类错误直接 `failure`（重试无意义）。

### 8.2 阶段与进度持久化

- 每个任务开始写一行 `knowledge_index_run`（`generation`、`phase = prepare`）。
- 每处理完一个条目：`done_items += 1`，`current_item_id = next`，同时更新 `knowledge_item.status`。**进度只写数据库，不写内存状态**，进程被杀后靠 `knowledge_index_run` 恢复展示。
- 进程重启后：`AppDatabase` 打开时把 `status in ('parsing','chunking','embedding')` 的条目批量改成 `failed` + `indexing_interrupted`（幂等，参考现有 `DatabaseMigrationTracker` 的启动钩子位置）。
- UI 进度 = `done_items / total_items` + 当前阶段名，Room `Flow` 直接驱动，**不轮询**。

### 8.3 重建索引的原子切换

```
run = create(generation = base.generation + 1)
base.status = indexing
for item in 库内 completed/failed 条目（跳过 deleting）:
    解析 → 分段 → 写 chunk(generation=run.generation) → 嵌入 → 写 embedding
    item.indexed_generation = run.generation, status = completed
成功后（单事务）:
    base.generation = run.generation
    base.status = idle
    base.dimensions = run.dimensions
    DELETE FROM knowledge_chunk WHERE base_id = ? AND generation < run.generation
    （embedding 随 CASCADE 删除；FTS 行按 rowid 显式删除）
失败 / 取消:
    DELETE chunk/embedding where generation = run.generation（清掉半成品）
    base.status = failed（generation 保持旧值，旧索引继续可用）
    run.phase = failed, error_message = ...
```

**关键点**：旧代次在新代次提交前一直可检索。这保证「重建失败不丢可用索引」。

### 8.4 删除与文件清理顺序

1. 标记 `item.status = 'deleting'`（UI 立刻从列表移除）。
2. 删 FTS 行（按 `knowledge_chunk_fts_rowid`）。
3. 删 `knowledge_item` 行（chunk/embedding/note/snapshot 靠 CASCADE）。
4. 删磁盘目录 `files/knowledge/<baseId>/<itemId>/`。
5. 更新 `knowledge_base.item_count`。

任何一步失败都记日志并继续后续步骤（先保证数据库一致，孤儿文件交给 P2 的 sweep）。

---

## 9. Android 端约束

| 约束 | 具体限制 | 处理 |
|---|---|---|
| 内存 | 单文件解析后文本上限 20 MB（约 2000 万字符） | 超限 `file_too_large`；解析大 PDF 时按页流式追加，避免 `readBytes()` 后二次全量拷贝（`PdfParser` 目前一次性 `file.readBytes()`，需在调用前用 `file.length()` 预检） |
| 文件大小 | 单文件 ≤ 50 MB | 选择器阶段就拒绝，避免拷进私有目录后才发现 |
| 单库 chunk 上限 | 建议 5 万 | 超过时检索分批流式打分（§6.3），并在 RAG 面板显示规模警告 |
| 解析库体积 | 不新增依赖 | `document` 模块只用 `net.sf.kxml:kxml2`（`document/build.gradle.kts`），无 PDFBox/POI，**不要为了 xlsx 完整性引入 POI** |
| 后台时长 | Android 12+ 前台服务限制 | WorkManager + `setForeground`，单任务超 10 分钟时主动分片（每片 50 条目后 `Result.retry()` 续跑） |
| 并发 | 嵌入并发上限 3；多 Key 时按每个 `(providerId, keyId)` 的 `maxConcurrency` 独立限流 | 见 `ai/src/main/java/me/rerere/ai/provider/ProviderKeyRuntime.kt` 的 `ConcurrencyGate`（L359 `gateFor`） |
| 存储位置 | `context.filesDir/knowledge/<baseId>/<itemId>/` | 私有目录，不占 `managed_files` 的 `upload` 语义 |
| 迁移 | `version 39 → 40`，`AutoMigration(39, 40)` | 新表全部可自动迁移；FTS 虚表在 `onOpen` 建（与 `message_fts` 同路径），**不写进 AutoMigration** |

---

## 10. 分期落地计划

### P1 —— 最小可用闭环（可验收）

**范围**：分组 + 库 + 文件/笔记条目 + 单级目录 + 解析（txt/md/pdf/docx/xlsx/pptx/epub）+ 结构分段 + 嵌入 + 纯向量召回 + 召回测试。

必须交付：

1. 6 张 Room 表（`knowledge_base_group` / `knowledge_base` / `knowledge_item` / `knowledge_note` / `knowledge_chunk` / `knowledge_embedding`）+ DAO + Repository，`AppDatabase` 版本 40。
2. 解析器分发 `KnowledgeParser`（复用 `document` 模块 + 失败判定包装）。
3. `KnowledgeChunker`（structured + delimiter）。
4. `KnowledgeEmbedder`（批 8、维度校验、Int8 量化）。
5. `KnowledgeIndexWorker`（按库唯一排队、进度持久化）。
6. `KnowledgeRecallTester`（内存余弦、threshold、top_k）。
7. 嵌入模型自动预选 + 维度探测（§6.2）。

验收标准：

- 上传一个 20 页 PDF，10 秒内（本地嵌入）或 60 秒内（远端）完成，条目状态到 `completed`，`chunk_count > 0`。
- 召回测试输入查询，返回 ≤ top_k 条命中，score 降序，`scoreKind = cosine`。
- 删除库后：`knowledge_item` / `chunk` / `embedding` 计数归零，磁盘目录消失。
- 杀进程后重进：进行中条目变 `failed / indexing_interrupted`，不残留 `parsing`。
- `memory_embeddings` 行数前后不变（隔离验证）。

**P1 不做**：链接抓取、混合检索、目录嵌套超过一级、FTS、孤儿文件 sweep、HTML 解析。

### P2 —— 链接与混合检索

1. `knowledge_url_snapshot` + `SearchService.scrape()` 抓取 + 快照保存 + 重抓按钮。
2. `knowledge_chunk_fts` + `knowledge_chunk_fts_rowid`，RRF `k=60` 合并。
3. 二级目录（`parent_id` 嵌套）与目录内批量操作。
4. 孤儿文件 sweep + 库级规模警告。
5. `xlsx` 完整读取（提高 maxRows/maxSheets，处理合并单元格取值）。

验收：开启 `hybrid_search` 后同一查询的召回结果包含纯向量模式漏掉的精确关键词命中；链接条目可重抓并更新 `fetched_at`。

### P3 —— 增强

1. `doc/xls/ppt/rtf/odt` 走 Craft 转换的引导式流程（`wordcraft` / `gridcraft` / `deckcraft`）。
2. HTML 正文抽取质量提升；可选 OCR（`pdfcraft` 已有 OCR 能力，见 `app/src/main/assets/craft/manifest.json`）。
3. 对话侧「显式选择知识库并注入」的检索入口（仅显式，不自动）。

---

## 11. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 解析质量（扫描 PDF、复杂表格） | 索引为空或噪声大 | `empty_indexable_text` 明确失败 + UI 提示；xlsx 标 `partial` 警告 |
| 换嵌入模型需全量重算 | 时间与 token 成本 | 强制走「重建索引」流程，UI 预估条目数并二次确认 |
| 库内删除与文件清理不一致 | 磁盘泄漏 / 库损坏 | DB 先删、文件后删、失败留 sweep |
| 本机向量扫描耗时 | 大库召回变慢 | 分批流式打分 + 库级规模上限提示 |
| 混合不同模型维度 | 检索结果错乱 | `(chunk_id, model_id)` 主键 + `dimensions` 校验 + `content_hash` 失效 |
| `DocxParser` 静默返回错误字符串 | 错误文本被当成正文入库 | 解析包装层必须做返回值前缀判定（§5.1） |
| FTS5 `tokenize='simple'` 对中文的分词效果 | 中文关键词召回差 | `MessageFtsManager` 已用「中文拆单字 + NEAR」规避，chunk FTS 复用同一查询构造逻辑 |

---

## 12. 待确认 / UNVERIFIED

| 条目 | 状态 | 说明 |
|---|---|---|
| Cherry 默认 TopK | `UNVERIFIED`（报告内两值并存） | 官方产品文档写起始值 6，类型定义常量 10。本文取 **6** 并标为 LuzzyRi 默认；实现时以 6 为默认、1–50 为范围 |
| token 估算精度 | `UNVERIFIED` | 无 tokenizer，字符预算估算；只用于展示与预算控制，不参与排序 |
| Cherry 是否自动预选首个嵌入模型 | `UNVERIFIED` | 报告结论「不能确认 / V2 无自动预填」，故 LuzzyRi 自行实现（§6.2） |
| FTS5 `simple` 分词器在中文知识库的实际召回质量 | `UNVERIFIED` | 需 P2 实测后决定是否换 `trigram` 或加单字 NEAR 查询 |
| 单库 chunk 上限 5 万是否足够 | `UNVERIFIED` | 需按真实使用规模校准 |
| SAF 递归目录规模上限 | `UNVERIFIED` | Android 端目录导入（P2）需实测 `DocumentFile` 递归性能 |
| 扫描 PDF 是否需要 OCR | `UNVERIFIED` | P1 明确失败；P3 可评估 `pdfcraft` 的 OCR 命令 |
| `xlsx` 提高 maxRows 后的内存表现 | `UNVERIFIED` | 需实测大表（10 万行）是否会 OOM |

---

## 13. 关键路径索引（实现时按此取文件）

| 用途 | 路径 |
|---|---|
| 数据库与迁移 | `app/src/main/java/me/rerere/rikkahub/data/db/AppDatabase.kt`、`AppDatabaseFactory.kt`、`data/db/migrations/` |
| 记忆向量表（只读参考，不改） | `app/src/main/java/me/rerere/rikkahub/data/db/entity/MemoryEmbeddingEntity.kt`、`data/db/dao/MemoryEmbeddingDAO.kt`、`data/repository/MemoryEmbeddingRepository.kt` |
| 量化与相似度 | `app/src/main/java/me/rerere/rikkahub/data/model/RpMemory.kt`（L200 / L215 / L226） |
| 嵌入调用范式 | `app/src/main/java/me/rerere/rikkahub/data/ai/MemoryFileRecall.kt`、`ai/src/main/java/me/rerere/ai/provider/Provider.kt`、`ai/src/main/java/me/rerere/ai/provider/Model.kt` |
| 模型解析 | `app/src/main/java/me/rerere/rikkahub/data/datastore/SettingsExt.kt`（`findModelById`）、`ui/components/ai/ModelList.kt`（`rememberModelListState` / `ModelSelector`） |
| 文档解析 | `document/src/main/java/me/rerere/document/{PdfParser,DocxParser,XlsxParser,PptxParser,EpubParser,SafeOfficeArchive}.kt` |
| 解析调用范例 | `app/src/main/java/me/rerere/rikkahub/data/ai/transformers/DocumentAsPromptTransformer.kt`、`ui/pages/preview/{OfficeTextPreview,SpreadsheetPreview,FilePreviewPage}.kt` |
| FTS5 模式 | `app/src/main/java/me/rerere/rikkahub/data/db/fts/MessageFtsManager.kt` |
| 文件管理 | `app/src/main/java/me/rerere/rikkahub/data/files/FilesManager.kt`、`data/repository/FilesRepository.kt` |
| 链接抓取 | `search/src/main/java/me/rerere/search/SearchService.kt` |
| WorkManager 依赖 | `app/build.gradle.kts`（`libs.androidx.work.runtime.ktx`、`libs.koin.androidx.workmanager`）、`RikkaHubApp.kt`（`workManagerFactory()`） |
| Craft 转换引导 | `app/src/main/assets/craft/manifest.json` |

---

## 14. 实现现状（P1 已落地，以此为准）

本节记录**代码实际行为**与上文设计的差异；冲突时以代码与本表为准。

| 主题 | 设计稿写法 | 实际实现 |
|---|---|---|
| 数据库版本 | version = 39 | version = 44。40 建知识库表；41 调整 chunk generation 索引；42 删除重排字段；43 新增 knowledge_base_assistant 绑定；44 保存用户手动修改会话标题标记。结构变更均使用手写迁移。 |
| 40→41 迁移 | 未涉及 | **必须手写**。Room 对「只改索引」生成的 AutoMigration 是整表重建（`CREATE _new` → `INSERT..SELECT` → `DROP` → `RENAME`）；`knowledge_embedding.chunk_id` 带 `ON DELETE CASCADE`，`DROP TABLE` 会把**所有向量静默级联删光**（chunk 还在、召回永远 0 命中、无报错）。`Migration_40_41` 只 `DROP INDEX` + `CREATE UNIQUE INDEX`，40 与 41 的 `createSql` 逐字相同，数据与向量均保留 |
| 41→42 迁移 | 重排两列（可选，设计稿 §6.4） | **已删除，只保留嵌入**。`rerank_model_id` / `rerank_enabled` 从 `knowledge_base` 移除；手写 `Migration_41_42` 用 `ALTER TABLE ... DROP COLUMN`（**不能**整表重建：`knowledge_item → knowledge_chunk → knowledge_embedding` 逐级 `ON DELETE CASCADE`，`DROP TABLE` 会静默清空全部向量；且 `PRAGMA foreign_keys=OFF` 在 Room 的事务内是 no-op）。应用自带 SQLite 3.50.4（`libsqlite3x.so`，非系统 SQLite），`DROP COLUMN` 在 API 26+ 全部可用。`ModelType.RERANK`、`Model.rerank`、`Rerank.kt`、本地模型 RERANK 类型、供应商重排表单与 RAG 面板的「重排模型 P3 开放」占位均已删除 |
| 代次原子性 | 「旧代次在新代次提交前一直可检索」 | 已兑现。条目级 chunk 删除一律按 `(item_id, generation)`，不再整条目全代次删；旧代次 chunk 保留到 `switchGeneration` 提交时统一清理 |
| 失败/取消回滚 | 只删本代次 chunk | `KnowledgeRepository.discardGeneration(baseId, generation)` 额外把 `indexed_generation == 该代次` 的条目回滚（在用代次仍有 chunk 的恢复 `completed` 并指回在用代次，否则 `idle`），避免下一轮同号代次把已完成条目永久跳过；遇到 `generation == base.generation`（已提交）直接返回 |
| 条目中间态 | `parsing` / `chunking` / `embedding` | 已兑现，实现在 `KnowledgeItemIndexer.indexItem`：`parsing` → `chunking` → `embedding` → `completed`，失败落 `failed`。**中间态一律不写 `indexedGeneration`**（保持旧值），只有 `completed` 才写目标代次——否则 `KnowledgeIndexPlanner` 的「同代次已完成即跳过」会把中途失败的条目误判成已完成，而它的 chunk 已被删掉，于是永远缺索引。三个中间态各多一次 `updateItem`（每条目最多 3 次），不做额外节流。`abort()` / 取消额外跑一次 `KnowledgeIndexRecovery.markInterrupted(itemDao, baseId)`：`discardGeneration` 只回滚 `indexed_generation == 本轮代次` 的条目，中间态不满足该条件，不补这一步条目会永远显示「向量化中」 |
| 前台进度通知 | `setForeground` | `ForegroundInfo` 必须三参 + `FOREGROUND_SERVICE_TYPE_DATA_SYNC`，且 manifest 给 `androidx.work.impl.foreground.SystemForegroundService` 声明 `foregroundServiceType="dataSync"`；缺任一项在 targetSdk 37 会抛 `InvalidForegroundServiceTypeException` 杀进程 |
| 检索能力 | §11 分期 | P1 只有纯向量内存余弦。**无 FTS、无混合检索、无聊天注入**；RAG 面板里「混合检索」只是 P2 占位说明，不是可交互开关。重排（rerank）已彻底删除 |
| 本地嵌入 token 收敛 | §5.2 只有 `chunkSize=1024`（估算 token） | **索引前再做一次 token 级收敛**（`LocalEmbeddingTokenLimit`）。原因：`chunkSize` 是估算 token，而本地 llama.cpp 真正受限的是 `nCtx = 2048`（`LlamaCppEmbeddingParams`），原生层 `llama_inference.cpp:288` 在 `tokenize 数 > llama_n_ctx` 时抛 `CONTEXT_OVERFLOW`。对齐 Cherry Studio（`ai/localModel/capabilities/embedding/limits.ts` 的 `LOCAL_EMBEDDING_MAX_INPUT_TOKENS=1024`、`LOCAL_EMBEDDING_MAX_OVERLAP_TOKENS=200`；`pipeline/indexing/localEmbeddingTokenLimit.ts` 的 `min(base.chunkSize, 1024)`；`pipeline/indexing/tokenLimit.ts` 的边界优先级 + `BOUNDARY_MIN_RATIO=0.5`）。LuzzyRi 侧预算 = `floor(min(chunkSize,1024) * 0.9) = 921`（`KnowledgeTokenizer.estimateTokens` 是近似，留 10% 安全余量），overlap = `min(chunkOverlap, 200, maxTokens-1)`。**只在 `ResolvedEmbeddingModel.isLocalLlamaCpp()` 时生效**，远程嵌入不做额外切分。`KnowledgeEmbedder.MAX_EMBEDDING_TEXT_CHARS=2000` 的字符截断降级为兜底（字符与 token 不是同一单位，2000 中文字符可达 2000–3000 tokens，正是 PDF 索引失败的根因） |
| 本地嵌入越界兜底 | 未涉及 | 残余的极端输入（每字符 1 token 的符号串，估算低估 4 倍）仍可能越界；`KnowledgeEmbedder` 把 `LocalModelProviderError.CONTEXT_OVERFLOW`（含 `CONTEXT_OVERFLOW` / `exceeds context window` 文案）映射成条目级 `embedding_context_overflow`（「分块超出本地嵌入模型上下文，请减小分段长度后重建索引」），不重试、不把原生异常字符串摊给用户 |
| 图片型 PDF（扫描件） | PdfParser 判断缺少文本层后，由 KnowledgeIndexWorker 调用 LocalPdfOcr 使用 PdfRenderer + ML Kit 中文识别 | P1 已实现，设备端离线 OCR，最多 120 页 | OCR 无结果落 ocr_failed，超页落 ocr_page_limit；模型及服务支持边界与普通文本嵌入相同 |
