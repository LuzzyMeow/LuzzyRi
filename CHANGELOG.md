# 更新日志

本文件记录 LuzzyRi 的版本变化。版本号与构建号的真值位于 `app/build.gradle.kts`。

## 2.6.2 — 2026-12-28 · 灯塔亮了（构建 213）

- 调整 69 个注册目的地及共用窗口。聊天与跑团共用输入、消息和抽屉，调整明暗主题、磨砂和玻璃的分层以及关闭特效时的实体底。加入自定义主题名称和字号编辑、聊天样例与权限状态。详见[界面核对表](docs/ui/v2.6.2-coverage.md)。
- 普通记忆文件保存与删除校验版本，指定会话的 RP 补录和清空遵守归属。世界书与 UI 脚本的角色绑定随编辑确认写回。改进群成员模型范围提示、翻译、备份、文件和日志筛选，工作区加入可点路径、未保存确认及私钥遮盖。
- 调整模型、语音、搜索、MCP、Craft、技能和子代理设置。移动搜索服务顺序时保留当前服务，搜索服务与 MCP 凭据默认遮盖。
- 冒险手记新增记录页。兼容历史剧本中跨章节重复的选项标识，新发布保留严格校验。同名信号只影响当前章节，仍需满足其他条件。单连接下载在收到首字节前暂停也可继续。
- 2.6.1 应用内下载如闪退，可用浏览器下载本版通用 APK 覆盖安装。当前版本的设备与视觉验收为 NOT_RUN。

- 跑团行动绑定玩家选择。规划请求只携带当前选项和对应检定，本地校验提案、目标、掷骰记录和存档状态。失败消耗回合但不授予成功效果。读信与巷子探索共同解锁灯塔，第二章才可等到黎明。兼容旧版雾港故事和已抵达灯塔的存档。
- 章节奖励与回合一并提交。修复不同章节互相占用重玩奖励、零额记录占用首通资格及超过 1,000 条提交的旧存档遗漏补账。保留角色成长、分支来源、记忆隔离和旧投影。
- 修复并发下载时速度采样崩溃、断点进度回退、慢连接阻塞暂停和冷启动通知命令丢失。首次下载请求通知权限。展开通知可暂停、继续或取消，失败可重试，点击完成通知可回到安装页。
- 更新检测跳过草稿和预发布。安装包大小与 SHA-256 均须通过校验。保留旧版 APK 签名和 v2.6.1 发布记录。
- [图文发布说明](docs/releases/luzzyri-2.6.2.md) · [测试记录](docs/trpg/v2.6.2-verification.md)

## 2.6.1 — 2026-12-27 · 雾港全链跑团、聊天页同款界面与高速更新下载（构建 212）

### 概览
- TRPG 从内部 G1 主链升级为完整单机游戏链：故事卡库/编辑器/发布、持久角色创建与成长/洗点、多存档/分支/删除、完整回合与结局、冒险手记、本档记忆与中断恢复。
- TRPG 游戏页直接迁移到聊天页 UI：共用抽屉、背景、顶栏胶囊、`ChatMessage` 消息流与 `ChatInput`；TRPG 与图像生成入口统一收进侧边 Menu。
- 应用内更新下载升级为 HTTP Range 分段并发（4–8 线程）、逐段镜像轮换、断点续传，并加入前台服务与通知栏进度/暂停/取消。
- 修复真实网关 usage/工具增量兼容、checkRef 超长、预留估算、可恢复回合续跑、PC 账本回写、JSON null 解析等阻断问题。
- 恢复旧版签名 `814076…10a1`，修正 v2.6.0 CI 临时证书导致的覆盖安装签名不一致；CI 改为只产出候选包，正式 Release 使用本地旧签名 APK。
- 版本升至 `2.6.1` / `212`；只构建 GitHub debug APK，不生成 release APK 或 AAB。

### 1. TRPG 聊天页同款界面
- 新增共享 `ChatPageChrome`（顶栏胶囊、自适应抽屉、`ChatMessageListContainer` 消息列表容器），聊天页与 TRPG 游戏页共用同一套字体、内边距、间距、顶部渐隐、消息流与抽屉组件。
- 行动选项置于 `ChatInput` 上方并沿用建议回复胶囊样式；检定/章节变化以通知卡片呈现，旁白为助手消息；冒险手记以底部面板承载八个页签。
- TRPG 与绘图工作室入口移入侧边栏 Menu，设置页不再显示 TRPG 入口。
- 职业、天赋、弱点、套组、技能、难度、线索、结局、资源变化与回合阶段统一中文显示。

### 2. TRPG 完整游戏链
- 故事卡库：校验规范 JSON、预览、保存草稿、发布新修订；发布修订驱动新存档。
- 角色库：新建 PC、成长账本、属性/技能升级、洗点（退款与手续费）、归档与历史。
- 存档：新建、继续、从当前进度分支（复制当前提交点状态为独立 BASE 并显示分叉来源）、删除。
- 回合：完整主线行动、D20 检定、章节/结局判定、提交后幂等奖励写入、结局通知。
- 记忆与恢复：本档记忆写入/清空；`INTERRUPTED`/`RETRYABLE_FAILED` 回合可在游戏页继续或放弃；路由 hash 不再依赖时间戳。

### 3. 更新下载
- `UpdateSegmentPlan` 按体积切分 4–8 段，小包单连接；`SegmentedTransfer` 逐段并发、镜像轮换、`Content-Range` 校验与单流回退。
- 分段偏移持久化，暂停、进程重启与网络恢复后断点续传；完成后校验大小与 SHA-256。
- `UpdateDownloadForegroundService` 以 data-sync 前台服务维护通知栏进度/速度/来源，通知栏可直接暂停或取消。

### 4. 修复
- `usage: null` / 非标准 usage → `USAGE_INVALID`；后续 tool-call 增量 `name: null`/空串 → `TOOL_NAME_INVALID`。
- `checkRef` 缩短到 32 字符内；`AvailableOptions` 附带服务端预计算 `checkDefId`/`checkRef`。
- 预留估算加入 1.25× 保守校准；计划已完成但超预留时使用本地叙事降级提交。
- `insertPcRevision` 使用最新 `ledger_head_seq`，修复升级/洗点触发 `invalid TRPG PC update`。
- 公共回合解析忽略 JSON null；重复提交使用独立 actionId 并防抖；自由输入不再映射到首个选项。
- 独立验收后追加修复：故事草稿修订链与已发布指针、连续洗点与历史退款排除、按 rewardUnit 去重与幂等补账、按存档持久化模型、单流下载断点续传、共享抽屉壳层、通知栏保留与继续动作、分段镜像回退、活动回合输入锁定与取消竞态、200 回合以上分页加载。

### 5. 验证与 NOT_RUN
- 单元测试：app 269 suites / 1,915 tests，ai 62 suites / 463 tests；0 failures / 0 errors；1 skip。
- 模拟器 `medium_phone` Android 15 API 35 x86_64：完整主线至结局、中断续跑、成长/洗点、故事修订发布、分支/删除、冒险手记与记忆；v2.5.3 → 2.6.1 覆盖安装验签与数据保留。
- NOT_RUN：真实镜像带宽对比基准、低 API/横屏/TalkBack、10,000 回合 SLO；发布后旧版更新检测与通知栏下载复验结果见 `docs/trpg/v2.6.1-complete-chain.md` 与发布说明。

## 2.6.0 — 2026-12-25 · 绘图工作室、玻璃交互与 TRPG 内部主链（构建 211）

### 概览
- 新增侧边栏独立绘图工作室：文生图/图生图、模型能力适配、提示词增强、筒灯预设、历史画布、取消/重试/恢复、保存与分享。
- NORMAL 对话首轮只暴露工具发现/加载/调用与必要 eager 工具；保留已授权工具执行注册表，并加入首轮定义负担可观测指标。
- 角色卡 PNG/顶层 JSON 共用导入流程；空输入可请求助手续写并复用既有回复节点；Agent 绘图不再重复确认，成功结果可安全预览。
- 默认暖灰界面启用玻璃输入层与轻量弹簧反馈；设置支持 Agent 前台运行时保持屏幕常亮，录音期间继续保持。
- TRPG Room 升至 v51，建立独立 Save/Turn/Attempt/Commit/Checkpoint 数据层、save-scoped 记忆栅栏、fork 与成长账本结构，并提供 v48→v51 手写迁移。
- 接入单请求 OpenAI Chat TRPG 端口、严格 SSE 终帧解析、受限工具、私有状态投影、故事卡/PC/存档本地规则 reducer；按既定 D31-B，本次 TRPG 范围为 G1 内部主链，不宣称公开完整版。
- 更新至 `2.6.0` / `211`；只构建 GitHub debug APK，不生成 release APK 或 AAB。

### 1. 绘图工作室与生成结果
- 新增独立图像创作页，使用现有 `MediaGenerationManager`、会话记录与托管文件，不复制第二套生成队列。
- 根据模型能力展示分辨率、比例、批量数量与图生图选项；提示词可手动精修、应用本地增强或调用供应商原生增强。
- 画布可查看任务进度和历史输出；支持取消、失败重试、恢复未完成项、系统图库保存与受限 FileProvider 分享。
- “筒灯”以可撤销的顶部聚焦照明提示词预设呈现，不代表 Cherry Studio 原生能力，也不改变原提示词以外的生成设置。

### 2. 聊天、工具与角色卡
- NORMAL 模式首轮按需暴露 `discover_tools`、`load_tools`、`invoke_tool` 和 eager 工具；执行侧依旧使用实时授权注册表。新增首轮工具定义字符数、描述和 schema 计量事件。
- 发送空输入只触发继续生成，不添加空白 USER 节点；NORMAL 从既有助手消息继续，RP 沿用当前会话上下文。
- JSON Character Card 文件受 4 MiB/64 层限制并识别 `chara`、`ccv3`、`chara_card_v2`、`chara_card_v3`；与 PNG/JPEG 多选逐项导入，坏文件不阻断有效文件。
- 普通 Agent 工具不再弹二次审批；`ask_user`、世界书删除/解绑及 MCP 手动配置/连接测试仍遵循原有交互与安全策略。
- 成功 `draw_image` 工具卡可从应用私有上传目录安全预览；路径逃逸、MIME/扩展名不符、过大文件均拒绝显示。

### 3. TRPG 内部主链
- Room v51 增加 18 张 TRPG 独立表；迁移按 v48→49→50→51 手写，包含 append-only、状态枚举、attempt 预算、fork lineage 和 memory epoch/floor SQL guards。
- 新增本地单人故事卡/Save/Turn runtime：冻结路由快照、每次物理请求单独 attempt、严格 SSE `[DONE]`、工具回执、唯一 lease、CAS commit 与本地叙事兜底。
- 固定 D20 v1 领域类型、属性/熟练/修正、骰检收据、封闭 effect、状态/物品/章节/结局与成长公式；模型只能选公开 action、申请本地骰检并返回非权威旁白。
- 请求使用白名单公开状态投影；不向模型发送隐藏旗标、未揭示线索、隐藏任务/NPC、私有事件及存储正文以外数据。
- 本次内部边界止于 D31-B 的 G1；故事编辑器/发布、完整地图与背包面板、持久成长领取/洗点、记忆召回 worker、完整备份资产恢复与公开 TRPG 发布均未交付。

### 4. 验证与范围
- 最终单元测试：app 265 suites / 1,901 项，ai 62 suites / 460 项；0 failures、0 errors、1 个可选真实归档测试 skip。
- `TrpgStorageMigrationTest` 3/3 与 `ImageStudioScreenTest` 4/4 在 `medium_phone` Android 15 API 35 x86_64 通过；迁移覆盖 Room schema/索引/外键和 append-only/级联 guard。
- 最终 `:app:testGithubDebugUnitTest`、`:ai:testDebugUnitTest` 与 `:app:assembleGithubDebug` 结果、APK 大小/SHA-256 见 `docs/trpg/v2.6.0-test-evidence.md` 和本版本发布说明。
- `TrpgStorageMigrationTest` 与 Image Studio instrumentation 最终用显式 `adb -s emulator-5554` 在 `medium_phone` Android 15 API 35 x86_64 验收。一次 Gradle connected-test 枚举到 A9210/Pico 后立即中止；未显式向该序列发 adb 命令，但设备级探测/安装是否发生不可确认，记 `NOT_RUN`，详见测试证据。
- 本次只构建 universal GitHub debug APK；不生成 release APK 或 AAB。

### NOT_RUN
- 低 API/TalkBack/横屏等设备矩阵、真实图库保存和系统分享端到端验收。
- TRPG 真实供应商请求、异常网络/代理重定向、真实 tokenizer/费用估算、10,000 回合与 96 MiB SLO。
- TRPG G2/G3/G4 内容创建、成长、记忆、备份与完整公开界面。
- 发布后旧版更新检测、弹窗、下载 SHA-256 与 APK 安装复核。

## 2.5.3 — 2026-12-24 · 图片标签映射修复，回复保护全模型可用（构建 210）

### 概览
- 修复角色卡多张表情资源按标签解析时的大小写与连续空白差异，名称含空格的标签独立映射，未命中时保持既有默认图片回退。
- 快速模型（含自动标题）继续使用多 Key 失败轮换，全部失败后返回带最后错误的诊断并脱敏 API Key。
- 回复抗截断改为通用 output_reply 工具式保护，开关常驻聊天“+”抽屉，全局持久化；首次升级使用新设置键并默认为关闭。
- 版本升至 `2.5.3` / `210`；只构建 GitHub debug APK，不生成 release APK 或 AAB。

### 1. 角色卡表情资源映射
- 对占位符标签保留精确匹配优先，无法精确命中时再按忽略大小写和连续空白归一化匹配角色卡资产名；标签内空格不删除。
- 多张资源各自解析为对应本地图片；未匹配标签继续回退角色背景/头像，若没有回退图则保留原占位符。
- PNG 角色卡内嵌资源别名解析同步使用名称匹配规则，避免大小写或首尾空白差异导致对应资源漏载。

### 2. 快速模型多 Key 轮换
- 自动标题使用快速模型参数，显式启用 `rotateKeysOnFailure`；建议、记忆整理、翻译、OCR 与 UI 变量调用共用该设置。
- 每个请求在尚未向调用方输出正文时逐个尝试可用 Key；所有 Key 失败时报告尝试次数和最后一个供应商错误，错误消息中的 Key 值脱敏。
- 增加快速模型全部 Key 均失败时的诊断与脱敏测试。

### 3. 通用回复抗截断
- 将 RP-Hub `output_reply` 提交协议从 Gemini 专属包装扩展为通用聊天 Provider 包装，Gemini、Claude 与 OpenAI 兼容的函数工具协议使用同一解码链路。
- 开关始终出现在聊天“+”抽屉，状态按全局设置保存，切换角色、会话及重启后保留。
- 首次升级使用新的 DataStore 键，旧 Gemini 专属键不迁移，首次默认关闭；开启后对聊天请求启用工具式回复并临时停用 COT。
- 保留增量 JSON 解码、截断 JSON 容忍、完全空回复最多重试 3 次与混用真实工具调用时的校验。

### 4. 验证与范围
- 图片标签单元测试覆盖不同标签、含空格标签、大小写/首尾/连续空白差异以及无匹配时默认图片回退。
- app 与 ai 单元测试及 GitHub Debug APK 构建均通过，用时 1 分 22 秒；app 1,814 项、ai 454 项，0 失败、0 errors、1 skip（可选 DeepSeek 归档未配置）。
- 通用 Debug APK 为 155,607,853 bytes，SHA-256 为 7b540da98ac1930404978e124ce5c1dcdd690a9b314a105ec64843d45fdeb7a7；aapt2 核对 versionCode 210、versionName 2.5.3、minSdk 26、targetSdk 37。
- 本地真实模型对话、供应商 Key 故障注入、多模型在线端到端截断请求和设备 UI 验收未执行。

## 2.5.2 — 2026-12-23 · RP-Hub 全面对齐，技能交给助手（构建 209）

### 概览
- 预设体系完全迁移 RP-Hub（commit `639b1309`）：删除全部旧预设，逐字迁移 18 条静态预设与 1 条动态 COT；绑定 RP 记忆的角色默认启用全部 19 条，第二/第三人称互斥仍由用户手动切换。
- 删除 RP 增强与 RP 回复去重整条链路，不再注册入口、设置、节点或字符串。
- 记忆召回不再生成前端节点，改为每次请求写 `MemoryRecall` 日志。
- 快速/后台模型支持多 Key 失败自动切换；回复保护使用通用 output_reply 工具协议，开关常驻聊天“+”抽屉并跨会话持久化。
- 模型列表按聊天/图像/嵌入分组，图像与嵌入模型隐藏模态与能力标签；新增聊天模型默认文本+图片输入、文本输出、工具、推理与 1M 上下文。
- 计价编辑器改为竖屏纵向卡片；技能列表移除手动新增与导入入口，创建/导入/管理交给助手工具。
- 版本升至 `2.5.2` / `209`；只构建 GitHub debug APK，不生成 release APK 或 AAB。

### 1. RP-Hub 预设整体迁移
- `LuzzyRpPresets.kt` 由 RP-Hub `639b1309` 一次性生成，禁止手工改写；删除 `LuzzyExtraPresets.kt` 与全部旧预设内容，运行时不再合并 Luzzy 独立预设。
- 18 条静态预设 + 动态 COT 共 19 条；第二人称/第三人称预设互斥，只由用户在预设页切换，导入角色卡不覆盖用户选择。
- `RP_HUB_PRESET_VERSION = 2`：旧数据首次归一化时整体重置全局预设，RP 角色绑定全部 19 条；已有角色重复同步保留用户手动关闭的项，非 RP 角色只清理旧预设 ID。
- 角色卡导入选择 RP 记忆时默认绑定全部 RP-Hub 预设（`withRpCardDefaults`），NORMAL 或普通图片不绑定。

### 2. 移除 RP 增强与 RP 回复去重
- 删除 `data/ai/dedup/`（7 个文件）、`RpDedup.kt`、`LuzzyExtraPresets.kt` 及相关测试；`rp_dedup` 不再出现在工具目录、设置、字符串或请求管线。
- `rp_enhanced` 仅保留反序列化兼容，归一化时移除；RP 分析（14 项字段）与去重重写逻辑一并删除，不再产生「RP增强」「RP分析」「RP去重」节点。
- 历史消息中的 RP 增强/分析/去重与 `rp_memory_embedding` 审计节点继续从聊天与导出中过滤，且不发给模型。

### 3. 记忆召回日志化
- `ChatRequestFactory` 不再创建记忆召回 Notice 节点；新增 `logMemoryRecall`，每次请求写 `Logging.log("MemoryRecall", …)`，记录模式、状态、候选/命中数、模型、耗时与错误，不包含 query 原文。
- 前端与导出不再出现记忆召回节点，Logs 页仍可检索召回记录。

### 4. 快速模型多 Key 轮换
- `TextGenerationParams.rotateKeysOnFailure` 控制后台请求换钥；标题生成、建议、记忆整理、翻译、OCR 与 UI 变量等快速模型调用全部开启。
- OpenAI Chat Completions 流式与非流式在尚未输出任何内容前失败时自动切换下一 Key；已输出后不重试，避免重复内容。

### 5. Gemini 抗截断
- 对照 RP-Hub 实现：注入 `output_reply` 工具，正文作为 JSON `content` 参数提交；有真实工具时使用 `toolChoice=REQUIRED` 并限定 `forcedToolName`。
- `GeminiAntiTruncationProvider` 增量解析流式 JSON，恢复真实流式正文；容忍截断的 JSON、混用工具拒绝、完全空回最多重试 3 次。
- 仅当全局开关开启且主模型 ID 为 Gemini 时启用；启用期间临时移除 COT 注入并在最后一条用户消息追加提醒。“+”抽屉按主模型显示开关，状态持久化。

### 6. 模型列表分组与默认值
- 供应商模型列表分为聊天、图像、嵌入三组，组内拖拽排序，计数与筛选保持；图像/嵌入模型不再显示输入/输出模态与工具/推理 ICON。
- 新增模型选择聊天类型时默认输入 TEXT+IMAGE、输出 TEXT、启用工具与推理、上下文 1M；编辑已有模型不覆盖用户配置。

### 7. 计价编辑器竖屏
- `ModelPricingEditor` 改为纵向卡片结构：≥260dp 双列、窄屏单列，缓存写入按 TTL 全宽展示，无横向滚动；开关、层级、TTL 增删与校验保持。

### 8. 技能列表与助手技能工具
- 技能列表移除新增/导入 FAB 与旧 origin 分组标签，按 SKILL.md frontmatter 的 `category` 分组并保留未分类；标签来自 frontmatter `tags`，卡片显示分类、内置标记、版本与标签。
- 内置 `luzzy-distill-skill` 2.1.0 的 SKILL.md 增加 `category: 技能工坊` 与三个标签，ZIP 与 manifest（SHA-256/文件数/大小）同步重建。
- 新增 `skill_import_local` 与 `skill_import_github` 工具：dry_run 预览、覆盖开关、绑定与回滚；助手启用技能工具后可编写新技能、导入 GitHub 或本地技能包并管理绑定。

### 9. 验证与范围
- `:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug`：BUILD SUCCESSFUL；app 1,810 项、ai 453 项，0 失败、0 errors、1 skip（`DEEPSEEK_IMPORT_TEST_ARCHIVE` 未设置）。
- 最终通用 Debug APK 为 155,606,853 bytes，SHA-256 为 c5a1d5747bf666cb75fb4818ba6231fe1328e63f7d3590e058a52839b19bff43；aapt2 核对 versionCode 209、versionName 2.5.2、minSdk 26、targetSdk 37。
- 设备验收与 NOT_RUN 明细见 `docs/releases/luzzyri-2.5.2.md`。
## 2.5.1 — 2026-12-22 · 群聊对齐，音频可选（构建 208）

### 概览
- 群聊设置改为与单助手一致的分组首页和二级页结构，保留群聊字段、成员管理、工具、工作区与聊天记录等已有能力。
- 模型输入模态始终提供 Text、Image、Audio，支持保存 Audio 选择；输出模态仍仅有 Text、Image。
- 修复群聊真实标签展示与编辑、预设/技能/快捷消息入口落点、内置默认工作区误选，以及设置二级页滚动布局。
- 版本升至 `2.5.1` / `208`。本版本只构建 GitHub debug APK，不生成 release APK 或 AAB；已发布为 [v2.5.1 Release](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.5.1)。

### 1. 群聊设置与入口
- 群聊设置由单页长表单改为与单助手同构的信息架构：头部显示头像、名称、匹配到的真实标签与摘要，首页按基础、能力、内容工具和高级分组，二级页提供基础设定、提示词、记忆、成员、MCP 与本地工具。
- 保留头像、名称、共享提示词、发言模式和轮数、默认 20 轮且按完整用户轮次保留的历史、固定 RP 会话记忆说明、隐藏成员字段说明、渐变与头像背景设置、成员模型覆盖或跟随、成员排序、多选添加及至少两名成员约束、聊天记录入口、删除确认与清理、工作区绑定。存在任一成员开场候选时须先选择成员开场，全员无开场才直接建空会话。
- 头部只显示 `settings.assistantTags` 中与群聊 `tags` 匹配的实际标签。基础设定可编辑群标签，并同步 `assistantTags` 与群聊 `tags`。
- 内容工具入口分别直达 Prompts、Skills 与 QuickMessages；工作区入口打开绑定弹层，能力分组的本地工具入口仍打开群专属 Tool List。工作区选择列表过滤内置默认工作区，避免归一化后绑定被清空。
- 二级页统一滚动与 Scaffold innerPadding 顺序，记忆页可滚动。

### 2. 模型输入模态
- 输入模态选择不再由供应商、协议或密钥门控，Text、Image、Audio 始终可选；Audio 选择可保存并持久化，在模型列表显示。
- 模态控件改为 FlowRow 与 FilterChip，选中项显示对勾并可在窄屏换行。输出模态仍只有 Text 与 Image，归一化会清除 AUDIO 输出。

### 3. 验证结果与范围
- 全量命令：`:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug --no-daemon --no-configuration-cache --rerun-tasks --console=plain`，退出码 0，用时 4 分 27 秒（267.85 秒，299 tasks executed）。共 2,287 项（app 1,848、ai 439），2,286 通过、0 失败、0 errors、1 skip。唯一 skip 是 `DeepSeekImporterTest` 的可选真实归档测试，环境变量 `DEEPSEEK_IMPORT_TEST_ARCHIVE` 未设置。
- aapt2 核对 package `com.luzzymeow.luzzyrp.rikkahub.debug`、versionCode 208、versionName 2.5.1、minSdk 26、targetSdk 37、debuggable，以及 arm64-v8a 和 x86_64。
- 最终通用 Debug APK 为 `155,827,065` bytes，SHA-256 为 `54de5ff2f8c2b659f51955ac25351c255cf1ea26c3f7802c4d51e10c4ff7350b`。
- **最终 APK（54DE…350B，155,827,065 bytes）**在 Android 15 / API 35 en-US 模拟器定向复测：覆盖安装 2.2 秒且保留数据、版本 2.5.1/208、冷启动 COLD 3356 ms、更新检查 releases GET 200 且无弹窗、logcat FATAL/ANR/crash 为 0 且 pid 4265 未变，均 PASS。群聊首页仅显示真实标签 QA Tag 与成员摘要、Workspace 卡显示已绑定 QA V251 Workspace、单助手首页和群聊聊天页正常；Tools→Tool List（27 tools enabled）、Presets→Presets、Agent Skills→Agent Skills（luzzy-distill-skill v2.1.0）、Quick Messages→Quick Messages 四入口均 PASS。
- **中间候选 APK（7157…9888，155,827,145 bytes）**验证无标签时无固定 chips、TagsInput 新增 QA Tag 并持久化、默认工作区过滤及自定义 QA V251 Workspace 绑定持久化、记忆页滚动、成员页/删除确认弹窗、输入模态选项与交互、单助手/群聊聊天页 PASS；四入口整体错位 FAIL。该导航问题在最终构建修正并由上述最终 APK 复测 PASS。标签编辑、工作区弹层过滤操作、记忆页滚动、成员页/删除弹窗及模态选项与交互均未在最终 APK 上重跑，不归为最终 APK 验收结果。
- **修复前 APK（2FFA…A1222，155,824,917 bytes）**基线验证模态 Text/Image/Audio 显示、Audio 保存持久化（SSLL 与临时 Claude 供应商）、输出仅 Text/Image、控件无挤压、群聊旧页面、单助手回归、更新检测协议与手动检查 PASS。该基线结论不归为最终 APK 复测。
- NOT_RUN：真机、release/AAB、真实模型对话/群聊生成/音频端到端请求、成员增删排序与模型覆盖实际操作、标签移除/颜色选择、基础设定字段再次编辑、群聊头像/背景切换、本地工作区执行或 SSH 工作区、中文 UI、大字体/长译文、暗色主题、横屏/小屏、开场恢复、真实消息发送及实际删除群聊/工作区。详见发布说明。

### 4. 说明
- v2.5.0 的动态工具、群聊同轮上下文与开场、Skill 绑定、分段计费、多 Key 轮换、性能优化、LOGO、MITNC 许可及无缓存更新检测继续保留，历史细节见本文件 2.5.0 章节。
- 当前仅构建 GitHub debug APK，未生成 release/AAB；已发布为 [v2.5.1 Release](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.5.1)。

## 2.5.0 — 2026-12-22 · 群聊同频，工具按需（构建 207）

### 概览
- NORMAL 模式加入固定三入口的动态工具发现；RP 继续按启用状态直接注入工具。
- 群聊同轮上下文同步、完整用户轮次裁剪和成员开场选择；补齐角色 Skill 绑定、用户头像图片输入、角色卡批量导入与工作区预览/上传。
- 新增音频输入模态与自定义压缩阈值；子代理限定 NORMAL 模式并受角色系统工具开关控制；关于页增加手动检查更新。
- 项目许可证更新为 MIT + NO CLAUDE License (MITNC-1.0)。
- STA1N/SSLL 多 Key 按列表顺序轮换，独立设置协议、并发与消费上限；模型定价支持标准/长上下文和缓存读写分段计价，消费按公开价格估算。群聊、历史与图片编码性能优化；更新 LuzzyRi LOGO。
- 版本升至 `2.5.0` / `207`。本版本只构建 `:app:assembleGithubDebug`，不构建 release/AAB。

### 1. 群聊上下文、开场与管理
- 群聊设置页采用与普通角色一致的组件样式；成员模型选择明确标识当前成员，群聊列表提供更多菜单与删除操作。
- 同一用户轮次中，每位成员依序看到用户消息及前面成员的本轮正文。投影只带正文文本，不带工具调用、工具结果或 Reasoning；作者快照保持稳定。
- `groupHistoryRounds` 默认保留 20 个完整用户轮次，不能从助手消息中间截断。新会话有成员开场候选时先由用户选择；仅当全员无开场时才直接创建空会话。开场支持文本与 HTML。
- SELF_DECIDE 的 `group_speak` / `group_pass` 同时进入 AgentRequest 执行注册表与模型可见列表；恢复时若回复已落库但游标尚未前进，会识别已提交回复并只推进游标。

### 2. Skill 绑定与技能页首帧
- `boundSkills` 表示角色绑定，`enabledSkills` 是角色可用工具页中的开关子集。绑定默认启用；关闭后仍在扩展分组显示并可重开；解绑后从工具页移除并同步清掉启用项。
- 技能页通过缓存/预热显示可用 Skill，首次加载使用 loading 状态，仅真实空目录显示空态。

### 3. NORMAL 动态工具
- 增加调研与正式设计文档。NORMAL 请求只暴露固定的 `discover_tools`、`load_tools`、`invoke_tool` 和 eager 例外；`AgentRequest.tools` 仍持有完整真实工具注册表。工具搜索确定性地从启用目录检索，加载 schema 后按最新角色设置、权限与参数 schema 校验再执行。
- 动态目录与调用解析使用本次请求的 Assistant / Model 快照，并与当前开关和授权求交；动态 wrapper 下游的引用、悬浮窗、记忆审计、预算、压缩、文件编辑摘要、导出和列表预览按真实工具名与参数处理。搜索与 B 站模型输出仍受 32 KiB 上限约束，持久化工具结果保留完整内容。
- 真实工具审批、工具批次配对、恢复、取消、多模态结果和 UI 工具名映射沿用 AgentLoop。RP 正文继续全量注册直接工具，RP analysis 仍传空工具列表。代表性 fixture token 对比与范围说明见 [docs/dynamic-tools.md](docs/dynamic-tools.md)。

### 4. 用户资料与角色卡导入
- 用户设置支持可选头像注入。开关默认关闭；仅本地 `file://` 头像、存在真实 USER 消息且选中模型支持 IMAGE 时，在首个真实 USER 前临时添加合成 USER 图片消息，不写入历史或 system。当前聊天模型不支持 IMAGE 时，相关入口禁用开关并显示模型能力提示；群聊无单一模型时保留通用说明。
- 角色卡导入不再提供顶层 JSON 导入；PNG/JPEG 移除前置 logo 并支持多选混合导入，每个角色独立选择 RP/NORMAL 记忆。角色卡 PNG 内部 `chara` / `ccv3` JSON 解析继续保留。

### 5. 工作区浏览与多格式上传
- 聊天更多抽屉只保留“浏览工作区文件”入口，文件浏览器可预览实际文件及常见媒体、办公文档和归档内容；ZIP/TAR/GZIP 预览有界扫描，异常条目安全提示。
- 多选上传允许文档、图片、压缩包和音视频等格式，不以文件类型白名单直接拒收。保留 MIME、原文件名和受管索引，让模型可查看附件并通过 `/upload` 工作区工具读取。

### 6. 子代理与设置入口
- 子代理工具仅在 NORMAL 模式且角色系统分组开关开启时注册，鹿溪默认开启；RP 不注册子代理工具且不消费 lead inbox。子代理设置提示 NORMAL-only，模型列表支持按供应商筛选。
- 删除 Web 服务器设置、服务、路由、依赖、相关权限入口和全部八种语言资源中的专属文案及本地网络权限文案；同时清理两份生成 baseline profile 中匹配符号。删除“关于 → 分享”，其它系统分享能力保留。关于页新增手动检查更新，沿用更新弹窗和下载校验链路。本地创作工具副标题改为单行省略。

### 7. 音频输入与压缩阈值
- 模型输入模态增加 `Modality.AUDIO`，模型设置、能力检测、音频附件、provider 路由和序列化兼容旧配置。GPT-6.3 Astra 的 OpenAI Responses 音频请求使用原生 `input_audio` 链路；OpenAI Chat、Gemini 与 Interactions 按已声明能力处理，Claude 不支持时给出明确降级，不臆造其它模型能力。
- AUDIO 只作为输入模态；模型目录、fallback 解析及设置归一化均从输出模态移除 AUDIO，同时保留输入 AUDIO。
- 新增全局及单模型绝对 token 压缩阈值。优先级为模型 > 全局 > 旧比例 > `0.8`，用于自动摘要、工具中途压缩和 NORMAL Weave；RP 不启用这些压缩。

### 8. 更新检查收尾
- 移除更新检测缓存（删除 `UpdateCachePolicy`/`UpdateCacheRecord` 与存储缓存方法，不再有 TTL 或负缓存）：启动、回到前台和关于页手动检查每次都会真实请求 GitHub Releases；只有严格更高的非忽略版本才弹窗，无更新或失败静默；回前台冷却 60 秒，同进程不重复提示同一版本；暂停更新提醒期间仍检测但不弹窗；关于页手动检查绕过忽略状态，启动与手动共享提示状态。2026-12-22 以同版本（2.5.0 / 207）热修重新构建并直接替换了本 Release 的 APK。

### 9. 验证结果
- 初始构建单测命令为 :app:testGithubDebugUnitTest :ai:testDebugUnitTest --no-daemon --no-configuration-cache --rerun-tasks --console=plain，退出码 0。共 2,289 项（app 1,850、ai 439），0 失败、0 errors、1 个依赖可选真实归档假设的 skip。更新检测去缓存热修改动了 UpdatePolicyTest，按 owner 指示未重跑单测，仅完成独立静态审查（Sol 复核通过、DeepSeek ACCEPT）、编译与模拟器冷启动核验。
- 构建命令为 :app:assembleGithubDebug --no-daemon --no-configuration-cache --console=plain，退出码 0（热修后重新构建 1m08s）；aapt2 核对 debug 包名、versionCode 207、versionName 2.5.0、minSdk 26、targetSdk 37。
- 热修后通用 Debug APK 为 `155,779,973` bytes，SHA-256 为 `e29bb3117abba95306772da7e39d587a572326a00109ae366b3847ff4a77df3c`（2.5.0 初始构建为 `156,492,003` bytes / `ceb6eabf…b145`）。
- 冷启动修复后在 emulator-5554 / medium_phone / Android 15 / API 35 / x86_64 复验：冷启动首次与重复、20 秒稳定、取消返回、选择开场建会话、切回普通角色，以及 ChatDrawer、顶部 New、History、Share 均 PASS，FATAL/ANR 为 0。qa_report_final.md 基于修复前 APK，其余场景未全部在最终 APK 上重跑。实际文件预览、真实群聊生成、计费消费、音频请求和真机为 NOT_RUN。
- 代表性 119-definition 动态工具 fixture 测得 `cl100k_base` 24,832→569 tokens、`o200k_base` 25,134→576 tokens，均减少 97.71%；22 个生产 schema builder 与 97 个 representative 项的测量边界及复现方法见 [docs/dynamic-tools.md](docs/dynamic-tools.md)，数值不代表完整运行期注册表精确计数。
- 发布说明在 [docs/releases/luzzyri-2.5.0.md](docs/releases/luzzyri-2.5.0.md)；v2.5.0 Release 已发布，hero、features、banner 三张图文附件与 APK 均为该 Release 资产。

### 10. 许可证
- `LICENSE` 替换为 MIT + NO CLAUDE License（MITNC-1.0，SPDX `LicenseRef-MITNC-1.0`），保留版权与第 2 节 NO CLAUDE 排除条款；README 许可证徽章与“许可与致谢”同步更新。基于 RikkaHub 上游的代码及第三方依赖继续保留其各自原始许可与署名。

## 2.4.1 — 2026-12-20 · 群聊成局，知识入书（构建 206）

### 概览
- 本版本完成三项小更新、两项重大更新（DSH 对齐的子代理与共享任务板、多助手多角色群聊）与一次知识架构合并（世界书吸收原知识库能力）。
- 版本升级为 `2.4.1` / `206`；数据库升级到 v48（46→47 删除本地笔记表，47→48 新增群聊运行表并扩展子代理运行字段）；覆盖安装保留会话、角色、世界书、知识内容与设置。
- 仅构建 `:app:assembleGithubDebug`，不构建 release/AAB。

### 1. 多助手多角色群聊（重大更新）
- 群聊复用角色层级（`Assistant.isGroup=true`），在角色清单中新建并多选至少 2 个角色；默认继承首个成员的群聊头像与背景，可在群聊设置中单独修改群名、共享提示词、头像、背景、发言模式、轮数、成员模型、工具/MCP/Skill/预设/工作区。
- 两种发言模式：`SEQUENTIAL` 按成员顺序发言；`SELF_DECIDE` 为每名成员注入 `group_speak` / `group_pass` 工具，由模型自行决定发言或保持沉默（`PASS` 不产生空消息）。
- 群聊设置隐藏自定义请求设置；成员自身的头像、提示词、绑定的 UI 模板与世界书保持原样且不在群聊内单独修改，助手单独使用不受影响。
- 群聊固定使用 RP 会话记忆模式；成员回复持久化 `finishedAt` 以便 RP 记忆整理；成员回复保留文本之外的工具活动、图片等结构化部件；其他成员的发言在成员上下文中投影为带 `[From role: 名称]` 的合成 USER 参考消息，不暴露其思考链，避免模型复读或抢话。
- 群聊运行态持久化在 `group_chat_run`，支持取消、恢复、单条成员回复重新生成（保留其余成员与后续轮次）、删除会话时取消并等待群聊任务收尾、作者快照与运行摘要条。
- 成员历史群聊标记迁移：`Assistant.groupMemberIds` 与 `presetMessages` 彻底分离；启动迁移把旧预发布数据从预设消息中迁出。

### 2. 子代理与共享任务板对齐 DeepSeek Harness（重大更新）
- 子代理设置页对齐 DSH：最大递归深度（0–8）、同树活跃子代理上限（1–64）、默认模型路由、允许 Agent 选择模型与精确 provider/model 白名单；角色级 `subagent` / `wait_agent` / `wait_run` / `list_agents` / `send_message` / `interrupt_agent` 与 `team_task_*` 完整工具集，并保留 `spawn_agent`、`task_*` 兼容别名。
- 每次派遣支持 `description`、`name`、`fresh/fork` 上下文、`provider/model/reasoning_effort`、`agent_preset`、`workspace_cwd`，并透传 `max_steps`、`timeout_ms`、`token_budget`；`token_budget` 作为运行累计预算门禁并以 `max_tokens` 终止。
- 子代理终态唤醒：`send_message` 指向已结束子代理时创建同 Team 的后续 run，以上一次 prompt 与最终结果续接上下文，原终态记录保留；取消/中断路径以 `NonCancellable` 落库终态，避免状态停在 RUNNING 占用并发额度。
- 共享任务板与 todo/目标组件同级呈现在聊天底部摘要条与面板中：支持创建、认领、释放、完成、重新打开、编辑、依赖、改派、删除；`expectedRevision` CAS、owner/Lead 权限、DAG 环拒绝、256 活动任务上限与写入范围重叠提示。
- 移除聊天页右上角的子代理/多 Agent 群聊/共享任务三个前端按钮；详情通过团队摘要条进入。

### 3. 世界书与知识库合并
- 删除前端独立知识库入口与页面/路由，只保留世界书设置与 `worldbook_*` 一套工具；原知识库能力（13 项 `worldbook_*` 工具）迁移到世界书作用域。
- 角色工具列表中的世界书工具不再显示绑定世界书；在世界书设置页对单条世界书勾选绑定角色即为绑定。绑定变更与启动迁移会同步仍沿用旧绑定的旧会话快照，保留用户单独修改过的会话绑定。
- 世界书设置内嵌「知识内容」分区：导入文件/笔记/链接/目录、索引状态、重建索引与召回测试；不要求先选择显式嵌入模型，默认跟随记忆设置中的嵌入模型（`rpMemory.embeddingModelId` / NORMAL 角色嵌入）；显式模型失效自动回退并重建，无可用模型时明确诊断。
- 自动召回注入每轮最终正文请求尾部（RP 分析阶段不注入）；删除世界书同步取消索引任务并清理对应知识库、向量与目录文件，且启动迁移不会复活用户已删除的世界书。
- 旧知识库启动迁移为同名世界书并保留角色绑定与嵌入配置；旧 `knowledge_base_assistant` 绑定迁移后清理。

### 4. 删除本地 Markdown 笔记
- 删除笔记页、路由、侧边栏入口、编辑器/预览/附件、笔记选择器、知识库从本地笔记导入与聊天笔记附件；删除 `note_*` 表、DAO/实体、解析器、仓储、备份与测试引用（DB 46→47）。

### 5. 更新弹窗 Markdown/图文与 MCP 窄屏
- 更新弹窗正文支持 Markdown 渲染与分段（标题/列表/代码/引用/图片/链接），移动端阅读舒适；Release 图文中的图片按全部 GitHub 镜像轮换（与更新下载相同候选顺序）后回退 GitHub 官网，仅允许本仓库 release 资产的 HTTPS 白名单地址，图片响应设 8 MiB 上限并按总字节数限制内存缓存。
- MCP 配置页 HTTP/SSE/Stdio 传输名称改为单行短标签，窄屏不再溢出。

### 6. 验证与边界
- 单元测试：`:app:testGithubDebugUnitTest` 1,623 项、`:ai:testDebugUnitTest` 382 项，合计 2,005 项，0 失败、1 项既有跳过。
- 构建核对：`:app:assembleGithubDebug`（`--no-daemon --no-configuration-cache`）成功；`aapt2 dump badging` 确认 `versionCode=206`、`versionName=2.4.1`、native-code `arm64-v8a` `x86_64`。
- 模拟器实测（Android 35 x86_64，`emulator-5554`）：多角色群聊（顺序与自判断、含 PASS、作者快照、重生成、设置页）、DSH 子代理（真实模型调用 `subagent`/`wait_run`/任务创建、底部摘要条与面板、子代理设置页）、世界书知识迁移与记忆嵌入跟随/自动回退/召回测试、更新弹窗图文与 MCP 窄屏均实际验证。
- 已知边界：DSH 的 preset 目录与权限策略仍是本实现的轻量对齐（未引入 DSH Node Runtime 或 host 进程）；Operit2/openhanako 群聊对齐基于本地研究材料总结的插件机制，未运行上游插件真机；旧知识库分组数据保留在库中但无前端入口；真机与多供应商计费/弱网未测；纯文本外的成员结构化部件在群聊中的显示按通用消息组件渲染，完整画图/工作区链路标 `NOT_RUN`。
## 2.4.0 — 2026-12-20 · 19 项常规更新（构建 205）

### 概览
- 本版本完成用户列出的 18 项常规更新，并纳入追加的第 19 项「笔记前后端与 Antheia-MD 前端显示效果对齐及手机适配」。
- 版本升级为 `2.4.0` / `205`；数据库升级到 v46（新增子代理团队表组），旧会话、笔记、记忆与设置保持覆盖安装兼容。
- 仅构建 `:app:assembleGithubDebug`，不构建 release/AAB。

### 1. PhotoCraft 统一 Craft CLI
- 删除 `PhotoCraftBackend.kt`、专属桌面后端目录解析与角色 Craft 页的 PhotoCraft 路径配置 UI；`CraftStore`/`CraftToolSection` 不再维护独立后端字段。
- PhotoCraft 与其他 Craft 工具统一从 Craft 清单安装、在私有目录只读挂载并通过 Rootfs CLI 执行；保留 `info`、`convert`、`run`、`batch` 等稳定命令语义，以及 `craft_read` 的 `layer.list`、`render`/`preview` 适配。

### 2. 生成中发送模式：排队发送 / 插话发送
- 设置 → 偏好设置 → 常规新增「生成中发送消息」，可选「排队发送」或「插话发送」，默认 `QUEUE`；字段 `chat_send_mode` 纳入持久化设置表。
- 排队发送：新消息进入会话收件箱，等待当前生成结束后按序发送。
- 插话发送：仅当会话正在生成且存在活动生成任务时，把新消息放到收件箱队首并取消当前生成；已生成内容由本轮收尾逻辑落库，随后立即派发新消息。

### 3. 鹿溪默认助手文案
- 将 B 站工具与知识库工具突兀的副标题改为自然、稳定的功能说明，同步中文与英文资源；保留鹿溪默认启用的锁定语义。

### 4. SKILL 清单管理、内置蒸馏技能与技能工具升级
- `SKILL.md` 支持 `license`、`compatibility`、`category`、`tags` 与任意嵌套 `metadata`；编辑支持深度合并、删除键、整块替换、未知顶层字段保留与换行符保留，并校验元数据深度、大小与类型。
- 新增 `SkillCatalogStore`：`files/skill_catalog/catalog.json`（schema v1）记录目录名、来源类别、去敏来源、导入时间、整包摘要与文件统计；缺失或损坏时可由目录扫描重建，纳入备份白名单。
- 包存储限额提升为磁盘包 5,000 文件 / 单文件 16 MiB / 总量 128 MiB；内联 JSON 包保持 200 文件 / 2 MiB 单文件 / 10 MiB 总量；历史与归档改用内容寻址去重，大包导出返回文件 API 提示。
- 随 APK 内置完整 `luzzy-distill-skill` 2.1.0（2019 文件、65,860,402 字节，ZIP 48,008,703 字节），manifest 校验 SHA-256、文件数、大小与可用空间，staging 完整校验后原子替换；失败保留旧目录且不写完成标记。
- 首次安装及旧用户升级时为鹿溪默认启用该内置技能并同步旧会话绑定；记录 `builtInSkillsSeen`，用户手动解绑后不重复加回，不覆盖其他技能选择。
- 技能列表新增搜索、来源/标签筛选与版本/大小/文件数展示；新增四页签编辑器（基础信息、多层 metadata 树、正文、原始 SKILL.md）和五页签详情（概览、元数据、文件、绑定、历史），支持冲突导入、二进制只读预览、历史回滚、内置技能复制为用户技能。
- 技能工具保留原工具名并补全导入、校验、导出、绑定/解绑；新增 `skill_file_list`、`skill_file_read`、`skill_files_apply`（分页读取、`dry_run`、`expected_revision`、历史快照与失败回滚）；`skill_validate` 支持 `default`/`agent-skills`/`luzzy-distill`，明确 Python 脚本仅静态检查、不执行（`python_scripts_run=false`）。

### 5. 删除设置页「快速入门」与「赞助」
- 删除 `QuickStart*`、`SettingDonatePage`、`Sponsor*`、`SponsorAPI` 及对应导航路由；设置页不再显示快速入门、赞助入口与启动次数触发的赞助弹窗。
- 首页「配置默认模型」入口改跳默认模型设置页。

### 6. 请求日志开关默认开启
- `Settings.requestLoggingEnabled` 默认值改为 `true`，继续通过 `request_logging_enabled` 持久化；用户关闭后重启保持关闭，并同步更新全局日志开关。

### 7. 画图工具新增图生图
- `draw_image` 新增 `reference_images`（数组，最多 4 张，支持 `image_id`、文件名、应用内路径）与 `reference_image` 单图别名；新增 `reference_source=conversation_latest_user`（最近一条用户消息的图片）与 `latest_generated`（本会话最近生成图）。
- 图生图请求走兼容图像模型的图片输入链路，返回 `mode=image_to_image` 与 `reference_count`；仍沿用「生成后由 `draw_image_show` 显式嵌入正文」的 2.2.0 不变量，不在生成时自动插入正文。

### 8. 会话搜索优化与语义搜索工具
- 关键词搜索：FTS5 索引新增 `message_fts_rowid` 映射表与索引，按会话增删不再全表扫描；中文按单字 NEAR 近邻匹配并移除标点干扰，英文/数字保留 `simple_query` 拼音与前缀能力。
- 搜索页启动时若索引为空自动重建，结果显示命中片段；结果分页每次 50 条并提供「加载更多」；`SearchVM` 与 `ConversationRepository` 支持 limit/offset。
- 新增系统/Code 分组 `semantic_search` 工具：按角色记忆模式跟随记忆设置绑定——`NORMAL` 读取角色 `memoryEmbeddingModelId`，`RP` 读取 `rpMemory.embeddingModelId`；未绑定、模型失效、非嵌入模型或供应商禁用时不注册工具并在角色工具页显示不可用原因，不回退；支持 `conversation` 与 `assistant_history`、limit 1–20。
- 语义检索按 720 字符/80 重叠、单消息最多 3 块、总量 160 块切分，批量嵌入（16/批）并仅在内存缓存 1024 条向量（不写长期记忆）；返回会话标题、消息 ID、角色、日期、摘要与相似度。

### 9. 用户头像与角色卡图片的受保护媒体隔离
- 新增 `protected_media/` 私有目录与 `FilesManager.createProtectedFileCopy`：用户头像、角色头像/背景、角色设定图片与角色卡图片不再写文件管理托管记录，清理聊天上传目录时会跳过受保护媒体。
- 启动时 `ProtectedMediaMigration` 将旧版 `upload/` 中的用户头像、角色头像/背景、角色图片资源、预设消息图片与消息内角色卡图片迁移到受保护目录，按 `UIMessagePart` 结构精确重写消息节点 URL 并清理旧上传副本与托管记录；读取/复制/重写任一步失败时不写完成标记，下次启动重试，迁移幂等。
- 用户更换头像时删除上一张受保护头像文件，只保留当前上传图片；角色卡导入和 CharX 图片资源改用受保护媒体存储。
- 受保护媒体清理前会检查是否仍被其他角色头像/背景、图片资源、预设消息或用户头像引用，共享文件不误删；角色删除、旧头像替换、背景替换与用户头像切换均先解除引用再安全删除。

### 10. 删除角色时一并清理世界书与 UI 模板
- 修复角色删除弹窗勾选「一并删除」后不生效：`AssistantVM.removeAssistant` 现在接收 `deleteLorebooks`/`deleteUiScripts`，在角色成功移除后清理仅绑定给该角色、未被其他角色共享的世界书与 UI 脚本。
- 同时清理被删 UI 脚本的目录、CharX 资源缓存、角色专属记忆文件、会话与角色文件；共享绑定保留，避免误删其他角色资源。

### 11. 译文同步渲染角色卡图片正则
- 新增 `buildTranslationSourceText`：翻译源文本保留正文并把带 `cardImageName` 元数据的图片还原为 `<img="名称">` 占位符。
- 译文区与降级译文复用原文的角色卡资源表与回退图片；HTML 面板内交由面板资源解析器处理，HTML 外的 Markdown 通过 `replaceCardImagesOutsideHtml` 转为应用可解析的图片，不再残留占位符或空白框。

### 12. 系统分组位置获取工具
- 新增 `get_location`（`LocalToolOption.Location`，系统分组）：使用 Android `LocationManager`，需要位置权限和系统定位服务，优先 GPS 与实时定位，失败时回退最近已知位置并标注 `source=live|last_known`。
- 返回经纬度、精度、海拔/速度/方向（可用时）、供应商与 UTC 时间；支持 `timeout_seconds` 3–30（默认 15）；错误码 `NO_PERMISSION`、`LOCATION_DISABLED`、`LOCATION_UNAVAILABLE`。
- 默认关闭且不强制内置鹿溪开启；角色工具页开关会在授予权限后自动写回开启状态，修复授权返回后仍需再次点击的问题。

### 13. 空白 MCP 配置可删除
- MCP 列表页顶部操作栏始终提供删除按钮，空白新配置也可直接删除并弹出二次确认，不再依赖列表项是否已有标题/地址。

### 14. MCP 支持 stdio 传输
- `McpServerConfig` 新增 `StdioTransportServer`（`command`、`args`、`env`、`cwd`）；设置页支持选择 Stdio 并编辑命令、参数、工作目录与环境变量，校验必填命令。
- 运行时用 `ProcessBuilder` 启动本机 MCP 子进程，通过 `StdioClientTransport` 连接标准输入输出，不使用 shell 拼接；断开或删除时销毁子进程（超时后强杀）。
- 连接键包含命令/参数/环境/目录；`env` 中疑似密钥的值使用既有 `McpSecretCodec` 加密落盘并在读取时解密。
- 模型侧 `mcp_create/update/copy/import/restore/test_connection` 的 schema 补齐 `stdio`、`command`、`args`、`env`、`cwd`；为防提示词注入启动任意本地命令，模型只能对 stdio 做 `dry_run=true` 预览，实际创建/修改/复制/导入/恢复或新草稿试连一律返回 `manual_configuration_required`，stdio 由用户在设置 → MCP 手动配置。
- 修复 stdio 启动失败路径：连接创建/传输初始化全部在异常保护内，启动后立即登记进程，构造或握手失败会销毁进程并把状态写入 `McpStatus.Error`，不再卡在 `Connecting` 或泄漏子进程。

### 15. 主题设置多主题排版
- 主题页改为两列网格卡片，选中态增加边框与底色；名称、色板圆点与单选标记分层排列，单卡片最小高度 88dp；标题与系统主题选择仍整行展示，多主题不再挤成单列长列表。

### 16. Agent Loop 对齐 DSH PTC 与 KV 缓存
- 工具调用附加 `toolBatchId`/`toolStepIndex` 元数据，协议组装严格按批次边界与模型返回顺序配对，避免跨步工具结果重排。
- 新增单步 32 次、本轮 128 次工具调用硬上限，超限调用不执行并返回明确错误结果；上下文溢出错误在 NORMAL Weave 模式自动压缩并重试一次。
- 崩溃恢复将中断的未完成工具补为 `interrupted/unknown` 保留历史；自动压缩阈值估算纳入刚执行完的工具输出并先裁剪消息条数再做 Weave，减少无效压缩。
- KV 缓存：Claude 的 `cache_control` 仅落在真实用户消息（排除时间/工作区/压缩指令等合成提醒及 tool_result 分组），解析并合并 `cache_creation_input_tokens`/`cacheWriteTokens`；OpenAI Chat Completions/Responses 既有缓存键、前缀稳定与 usage 透传保持不变。

### 17. RTK 工具压缩与上下文压缩核查优化
- RTK 收紧为仅处理 `workspace_shell` 与 `mcp__*` 纯文本输出，跳过搜索、读写文件、`show_image` 和 JSON 对象，防止改写技能/结构化结果；字节统计统一按 UTF-8，避免中文长度偏差。
- 有损压缩（进度折叠、重复去重、base64 省略、行/字节截断、命令过滤）必须有 `/tool_outputs` 落盘原文才执行；无法落盘或落盘失败时保持原文，不做不可回溯的有损压缩。
- 搜索/B站工具结果在会话与 UI 保留全量，发送模型前按 32 KiB 预算裁剪；Weave 仅在达到上下文阈值后执行 mask/snip，并记录按条目的统计与恢复路径；保留热尾与最近用户回合。

### 18. 子代理派遣、多 Agent 群聊与共享任务板
- 数据库 v46 手写迁移新增 `subagent_team`、`subagent_run`、`subagent_message`、`subagent_task` 四张表（含 revision、依赖、写入范围、任务墓碑、级联外键）。
- 新增主代理工具：`spawn_agent`、`list_agents`、`wait_agent`、`send_message`、`read_messages`、`interrupt_agent`、`task_create`、`task_list`、`task_get`、`task_update`、`task_delete`；子代理另持 `team_*` 协作工具并按真实 runId 记录发送者与任务负责人。
- `SubAgentCoordinator` 按 Team 提供并发信号量（默认并发 2、累计总运行 8、深度 1、单次最多 64 步、默认超时 10 分钟），支持 `fresh` 与 `fork` 上下文、进程中断恢复、取消和 `wait_agent` 阻塞等待；`spawn` 限额/重名检查与删除清理共用互斥锁，避免并发超卖。删除会话或删除角色级联会话时先取消运行 Job 并删除 Team，关联 run/message/task 由外键 CASCADE 清理。
- 任务板支持领取、释放、编辑、设置依赖、完成、重开、改派、删除；`expected_revision` CAS 并发校验、DAG 依赖环拒绝、写入范围重叠警告；同一 Team 串行保护；所有跨 Team wait/interrupt/task/message 访问受 Team 归属校验拒绝。
- `ProviderSubAgentExecutor` 复用原生 `runAgent` 链路并继承当前会话可下放工具；按 `request.modelId → 角色固定聊天模型 → 全局聊天模型` 解析并校验 CHAT 类型，注入角色 systemPrompt，KV `sessionId` 绑定具体 runId。子代理完成后写入 completion 消息。
- 前端：聊天页底部团队摘要条（成员/任务/未读）、成员列表（状态、模型、耗时、结果、中断）、群聊（全队广播或选择指定成员私信、未读、回复与任务板页签）、任务看板（新建、认领、完成、释放、重开、编辑标题/描述/写入范围、设置前置依赖、调整负责人、删除）；底部面板跳过半展开态以完整露出输入栏。

### 19. 笔记前后端对齐 Antheia-MD 与手机适配
- 新增 `AntheiaNoteTheme.kt`：亮/暗色正文、标题、引用、代码、表格、任务、提示块、强调色与语法色令牌；正文 16sp/24sp 行高、46em（736dp）版心、H1–H6 32/24/20/16/14/13.6sp、H1/H2 分割线、代码 13.6sp/20sp、表格 14sp/21sp 与 6dp 圆角。
- 新增 `AntheiaNoteMarkdown.kt` 作为笔记统一渲染器：支持标题层级、段落、粗体/斜体/删除线/下划线/高亮、行内代码、引用与 GitHub 风格 `[!NOTE]/[!TIP]/[!IMPORTANT]/[!WARNING]/[!CAUTION]` 提示块、有序/无序/可点任务列表、分隔线、折叠详情、公式、代码高亮与语言标签/复制按钮、Mermaid、图片与表格。
- 表格按内容估算列宽（106–260dp），保留右对齐等列对齐、单元格换行、圆角边框、表头底色与横向滚动提示，不再把长列压成窄条或直接裁列。
- 图片按可用宽度等比展示、不裁切，提供加载中、失败文案与点击原图查看；支持透明 PNG、长图/宽图与无障碍替代文本；Mermaid 在笔记内以 260dp 高度与 640 视口自适应宽度渲染，配色跟随 Antheia 主题。
- 任务框可在阅读/分栏视图直接勾选，`NoteMarkdownParser.toggleTaskCheckbox/countTaskCheckboxes` 忽略代码围栏并保留其余字符与 CRLF。
- 编辑页改为 Antheia 风格块级所见即所得：正文按顶层块拆分为 LazyColumn，当前块显示原始 Markdown 并自动聚焦，其余块实时用 `AntheiaNoteMarkdown` 排版；提供「编辑 / 源码 / 分栏 / 阅读」模式，源码仍保留完整编辑工具栏、双链补全、撤销重做与状态栏。
- 表格在编辑态渲染为可直接输入的网格：焦点单元格显示 Markdown 源码，其余单元格按行内样式渲染；Tab 跳到下一格、IME 下一项移动焦点，提供添加行/列与删除末行/末列；阅读态表格提供复制 TSV 与导出 CSV（UTF-8 BOM、引号转义）。
- 修复代码块复制对勾永不复位、重复内容 section 任务勾选错配，以及表格/单元格多项操作遮挡与手机窄屏按钮溢出；笔记列表、编辑页、预览页统一 Antheia 配色、7dp 圆角控件、搜索框与卡片层级；底部状态栏显示字符数、行列、换行格式。分栏视图仅在宽屏（≥720dp 且高 ≥480dp）提供，手机保持编辑/源码/阅读切换。

### 文档与版本
- 新增 2.4.0 三张 Release 示意图：`docs/readme/luzzyri-2.4.0-{banner,hero,features}.png`。
- 同步更新 `AGENTS.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md`、`docs/tool-management.md` 与本更新日志，并新增 `docs/releases/luzzyri-2.4.0.md`。

### 2.4.0 验证
- 单元测试：最终 `:ai:testDebugUnitTest` 382 项、`:app:testGithubDebugUnitTest` 1,610 项，合计 1,992 项，0 失败、1 项既有跳过（`:ai` 51 套件、`:app` 226 套件）。新增覆盖发送模式设置与插话判定、图生图参考图/会话归属隔离与托管登记、语义搜索按 NORMAL/RP 记忆模式解析与未绑定不注册、FTS 中文 NEAR 与 rowid 索引、MCP stdio schema/模型侧所有路径写入门禁/配置密钥、技能 frontmatter/catalog/ZIP 根技能发现、受保护媒体 JSON 精确重写与引用保护、Room 45→46 迁移 SQL、RTK 白名单/落盘/字节预算、Agent Loop 工具配额/批次与缓存断点、子代理跨 Team 拒绝/会话删除清理/并发限额/幂等 Team 创建/任务板 CAS、Antheia 块解析/表格模型/任意行列操作与 CSV、提示块/任务/公式等。
- 构建核对：`:app:assembleGithubDebug --no-daemon --no-configuration-cache` 成功；`aapt2 dump badging` 确认 `versionCode=205`、`versionName=2.4.0`、native-code `arm64-v8a` `x86_64`。
- 模拟器 `emulator-5554`（Android 35 x86_64）实测：
  - 笔记：阅读态提示块、右对齐表格与横向滚动、长备注换行、任务勾选、折叠详情、表格复制/CSV 导出入口、图片加载/原图查看/返回滚动位置、暗色主题、笔记搜索、宽屏分栏与手机横屏隐藏、260dp Mermaid 均正常；新编辑页实测点击段落切换为源码、其他块保持排版，点击表格进入单元格网格，焦点单元格源码编辑、Tab 跳到下一格并输入，顶栏出现 Done、未保存时 Save 可用，点击图片只打开原图预览而不误触发块编辑。
  - 图生图：真实图像模型先生成红苹果，再以 `reference_source=latest_generated` 生成绿苹果，两次 `draw_image_show` 均作为正文媒体展示且无重复大图。
  - 子代理：真实模型调用 `spawn_agent` 后 `wait_agent` 完成，团队成员页显示 Completed，群聊显示完成报告；任务板新建、认领、完成、删除均成功。
  - 位置：模拟器注入上海坐标，授权后开关自动写回开启；`get_location` 返回 `31.230398, 121.473698`（约 5m 误差）。测试后恢复关闭。
  - 设置与工具：Quickstart/Donate 已不存在；排队/插话可选并持久化；请求日志默认开启且关闭后持久化；主题两列卡片正常；技能页显示内置 `luzzy-distill-skill` 2.1.0、2019 文件/62.8 MB；B站/知识库文案更新；空白 MCP 可删除且显示 Stdio 字段；PhotoCraft 卡片与其他 Craft 统一显示未安装与大小。
- 独立静态审查（DeepSeek 与 GPT Sol）发现并已修复：子代理工具跨 Team 访问/中断/任务操作（全部 API 强制校验 Team 归属，工具层不再信任模型传入 ID）、画图结果跨会话互相引用与托管记录异步写竞态（新图托管 displayName 绑定会话，生成完成后同步确保 managed_files 已登记，`latest_generated`/`draw_image_show` 仅接受当前会话生成图与当前会话历史已引用旧图）、未绑定嵌入模型仍注册 `semantic_search`（按角色记忆模式同源解析，现不注册并在工具页显示不可用原因）、`ChatService.translateMessage` 漏传角色 `imageAssets`、笔记段落内图片被统一移到段尾（现按原始行内顺序拆分文字/图片节点）、快速入门/赞助多语言死资源残留（已清理 8 个语言目录共 472 条及 `luzzyrp_strings` 旧导入/赞助条目）。
- 第二轮独立审查后补强：删除会话/角色时取消子代理 Job 并删除 Team（级联清 run/message/task），`spawn` 与清理共用互斥锁；模型侧禁止写入/试连新 stdio MCP，仅允许 `dry_run` 预览，stdio 必须用户在设置页配置；MCP 连接启动失败销毁子进程并写 Error；语义搜索按 NORMAL 角色嵌入/RP 全局嵌入解析；受保护媒体按引用保护后删除、迁移改用结构化 URL 重写且失败不写完成标记；Skill ZIP 根 SKILL 优先、不再把嵌套资料拆成独立技能；Android 8–10 定位改用单次 legacy 请求；子代理执行注入角色模型/系统提示与 per-run session，前端补齐群聊成员目标选择与任务编辑/依赖/负责人操作；笔记新增块级所见即所得编辑、表格网格编辑/Tab/增删行列与复制/CSV 导出，修复重复 section 任务错配与代码复制状态复位。
- 第三轮独立复验后补强：模型侧 `mcp_test_connection` 对任何 stdio 配置（含已有配置与 overrides）一律返回 `manual_configuration_required`，不再借试连覆盖 `command/args`；`UIAvatar` 不再自行删除受保护图片，头像旧文件只在保存提交后且无共享引用时清理，只读展示入口不再传空回调；子代理 `workspace_cwd` 会按新目录重建工作区工具（含规范化相对/绝对路径的 `relativeToWorkspace`）；子代理 Team 创建改为互斥 + `ABORT` 插入并在冲突时回读，避免 `REPLACE` 级联清空已有运行/消息/任务；子代理群聊待处理消息改用派遣时 mailbox ID 基线判断，启动窗口与同毫秒消息不再漏投，进程恢复无基线时投递全部未读可见消息而不再按时间戳裁剪；笔记表格支持按焦点行/列表的上下左右插入、删除当前行列与列对齐循环，并补首行下方/末行下方用例；Mermaid 测量实际高度（修正 CSS 像素与 dp 换算）、超 260dp 可展开全部；新增 `docs/photocraft.md`，2.3.0 契约为历史文档。
- 已知边界：技能元数据树写入/ZIP 冲突导入、MCP stdio 真实子进程握手、受保护媒体清理与删除角色级联的模拟器手工验证标 `NOT_RUN`（由单测/静态审查覆盖）；`:ai` 与其他协议实际计费/网络请求标 `NOT_RUN`；`workspace` 模块的 Linux shell/SFTP 测试在 Windows 主机无法执行（既有环境限制，新增 `WorkspaceLayoutTest` 4 项通过）；模拟器旧 HTML 面板会话生成时仍偶发 `libhwui.so` 原生 SIGSEGV（2.2.0/2.3.0 同环境存在），真机 GPU 路径标 `NOT_RUN`。

## 2.3.0 — 2026-12-19 · 日历删除、译文 HTML、UI 脚本工具与 PhotoCraft（构建 204）

### 日历工具：删除与恢复
- 新增 `calendar_delete` / `calendar_restore` 与 `CalendarDeleteExecutor`、`CalendarProviderGateway`、`CalendarSnapshotStore`；支持 `event_id` 单个/数组、`begin`/`end`/`query` 精确匹配、`scope=single|all`、`dry_run`、`expected_title`/`expected_start`。
- 只允许写可写且 `sync_events=1` 的日历；只读日历返回 `READ_ONLY_CALENDAR` 且不产生任何写入。模糊命中多条返回候选与 `event_id`，不直接删除。
- 删除前保存完整快照（标题、起止、全天、日历名、描述）并返回 `snapshot_id`；恢复支持单个/批量与内联快照。重复日程 `single` 写入取消例外，`all` 删除系列。
- 工具行前端显示名：「日历 · 查询日程」「日历 · 新建日程」「日历 · 删除日程」「日历 · 恢复日程」。

### 译文 HTML 与结构化保真提示词
- 译文区改用与原文相同的 `RichTextContent`、UI 脚本样式、资源映射与 baseUrl；新增 `translate_render_html`（默认开启，可按角色覆盖）。
- 内置翻译提示词升级并带版本号：只翻自然语言文本节点，保留标签、属性、class/id/style、script/style、注释、URL、占位符、代码、数值与单位；人类可读属性值可翻。
- 新增结构校验：标签序列/数量、属性/class/id 集合、style/script、注释、占位符、资源与数值单位；失败自动重试一次，仍失败降级为原文 HTML + 纯文本译文并列并标注原因。
- 修复 Android ICU 不接受未转义 `}}` 导致的应用崩溃；修复 `12.50 IN STOCK` 被误判为“12.50 英寸”导致正常译文降级。
- HTML 面板译文改为结构校验通过后一次性提交，避免半截/坏 HTML 在译文区闪烁。

### UI 脚本管理工具与全链路排查
- 系统分组新增 `ui_script_manage`（`LocalToolOption.UiScriptManagement`）：`list/get/update/history/rollback/asset_list/asset_update`，支持 `dry_run`、`expected_revision`、历史快照与资源分页检索。
- 只读写绑定在当前助手名下的脚本；跨助手、内置/只读脚本写入拒绝；资源改名/替换/删除只接受明确资源名。
- `UiScript` 增加 `revision` 与 `readOnly`；旧数据缺字段按 1 处理。
- 修复：变量文件并发读写撕裂与损坏文件清空默认值、全局关闭后背景图/音频残留、数百资源线性扫描、面板按钮连点重复提交、单脚本异常拖垮整条消息、删除脚本历史残留。
- 新增 `docs/ui-script-audit-2.3.0.md`，按严重/一般/建议列出复现、期望/实际、修复与回归清单。

### 启动检查更新
- 新增 `utils/update/`：版本名 + versionCode 双比较、忽略版本、缓存 TTL、镜像轮换与 GitHub 官网兜底、URL/重定向白名单、SHA-256/大小校验、Range 续传。
- 启动后异步检查，不阻塞首屏；失败静默；同一版本每次进程最多提示一次；忽略后直到更高版本才再提示。
- 应用内下载显示进度/速度，支持断点续传与取消；校验通过后通过 FileProvider 调起安装器，失败提示重新下载。

### PhotoCraft 接入
- Craft 新增 PhotoCraft（图片），清单升级到真实稳定版 0.24.5，arm64/x86_64 资产 URL、大小与 SHA-256 均来自 GitHub Releases API。
- 真实 CLI 子命令为 `info/convert/run/batch/commands`；`layer.list` 是 `craft_read` 从 `info` JSON 解析的伪操作。
- `craft_read` 支持 `info`、`layer.list`、`render`/`preview`；`craft_run` 支持 `convert`、`batch` 与常规引擎命令；路径限定 `/workspace`。
- 后端目录默认 `D:\.Luzzy\Tool\.skills\luzzy-craft\PhotoCraft`，可在角色 Craft 详情页配置；Rootfs 自定义 CLI 需通过 `--version` 检查。
- 新增 `docs/photocraft-2.3.0.md`。

### 文档与版本
- 版本升级为 `2.3.0`，`versionCode 204`；同步更新 `AGENTS.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md`、`docs/tool-management.md`。
- 新增 `docs/releases/luzzyri-2.3.0.md` 与三张 Release 示意图。
- 仅构建 `:app:assembleGithubDebug`，不构建 release/AAB。

### 2.3.0 验证
- 单元测试：`:app:testGithubDebugUnitTest` 共 1,529 项、0 失败、1 跳过；新增覆盖翻译结构校验/降级/提示词版本、日历删除参数与快照、UI 脚本管理差异与资源名校验、更新版本/缓存/URL/摘要策略、PhotoCraft convert/batch 参数与清单摘要。
- 构建：`:app:assembleGithubDebug` 成功；`aapt2 dump badging` 确认 `versionCode=204`、`versionName=2.3.0`、native-code `arm64-v8a` `x86_64`。
- 模拟器 `emulator-5554`（Android 35 x86_64）：本地日历写入 4 条日程，鹿溪会话查询后删除 3 条，Provider 只剩 1 条；按 `snapshot_id` 恢复 1 条并以新 ID 重新插入，二次查询显示 2 条。只读日历删除返回 `READ_ONLY_CALENDAR`，Provider 事件与 `deleted` 未变化。工具行显示「日历 · 删除日程」「日历 · 恢复日程」。
- 译文实测：带 HTML 卡片的消息翻译后保持价格行、`IN STOCK`/「有库存」角标、分隔线与图片占位；验证了结构不通过时的降级面板。修复 Android ICU 未转义 `}}` 崩溃与 `12.50 IN STOCK` 误判英寸。模拟器长时间运行后切换角色/加载脚本背景仍会遇到 `libhwui` RenderThread 原生崩溃（2.2.0 同样存在）；真机标 `NOT_RUN`。
- UI 脚本管理：模拟器系统分组「UI Scripts」开关可启用；模型调用 `ui_script_manage` 将绑定脚本描述改为 `UI Tool Check 2.3.0`，修订号变为 2 并写入 `history/1.json`。第二次回滚请求被 RP 分析校验中止，设备回滚标 `NOT_RUN`；资源字节恢复由单测覆盖。
- 启动更新：用 203/2.2.0 临时构建对真实 v2.3.0 Release 实测弹窗（版本、104.7 MiB、时间、正文、来源 `gh-proxy.com`）、忽略版本后不再提示、Update now 下载页进度/速度、Pause/Continue、强杀后 319→503 KiB 续传与取消清理 `.part`；完整 104 MiB 下载与哈希失败安装标 `NOT_RUN`。
- PhotoCraft：Windows 0.24.3 真实 CLI 验证 `info`、`convert multi.psd → multi.png` 回读、`batch actions.json`；模拟器 Craft 卡片显示「Not installed · 198.5 MB」。模拟器 Rootfs 为 arm64 无法执行 x86_64 后端，安装后 PSD 预览标 `NOT_RUN`。

## 2.2.0 — 2026-12-18 · 外部分享会话化、压缩包安全解析与 KV 缓存（构建 203）

### 外部分享：角色 + 会话，多步聚合到同一草稿
- 分享目标页除角色外新增会话选择：可选择已有会话，把本次文本与文件追加到该会话输入草稿，不自动发送；也可选择新会话。
- 同一角色的“新会话”使用稳定的 pending conversationId，多次从外部应用分享始终追加到同一草稿，首次真正发送时才创建持久会话；`ChatDraftStore` 通过 `chat_text_drafts` 持久化草稿、附件与归属，进程重建后仍可复用。
- 草稿按 `sourceKey`/URL 去重，同源文件重复分享只保留一份并清理多余上传副本；坏文件独立失败、可重试，不阻断其他文件；文本按换行追加。
- 聊天页在 `ON_RESUME` 通过 `syncDraftFromStore` 合并外部新增文本/附件，解决同一 pending 会话被再次打开时输入框只显示旧附件的问题；发送后或删除会话时清理草稿与未被消息引用的上传文件。
- 角色与会话归属强校验：目标会话必须属于所选角色；不同角色使用独立 pending 槽位，避免附件误挂。
- 分享页收到新分享时只提交尚未提交的文本增量与附件，改选会话也不会重复挂载旧附件；staged 文件清理改到应用级 IO 作用域并处理在途导入，避免主线程删除和陈留文件。
- 删除角色时一并清理该角色的 pending 新会话草稿；发送已加载的 pending 会话前再次校验角色归属，角色被删除后明确报错而不静默换成当前角色。
- 发送前若 pending 角色已删除但草稿为空，释放失效指针并按普通新会话继续；只有草稿仍有附件/文本时才阻断，避免误卡住无归属内容的新消息。

### 压缩包与二进制附件：有界解析，不再整包进上下文
- 新增 `DocumentAttachmentReader`：统一按文件头/扩展名/MIME 分类，文本、PDF、DOCX/PPTX/XLSX/EPUB、ZIP/TAR/GZIP 与二进制分别处理。
- ZIP/TAR/GZIP 只输出有界元数据与文本预览：扫描 4096 项、列出最多 100 项、解压声明总量 256 MiB、单条目 128 MiB、预览最多 8 项/32 KiB/4k 字符；绝对路径、`..` 穿越、嵌套压缩包、异常压缩比只列出并标注，不读取/展开；损坏或加密条目给出明确原因。
- 普通文本按 512 KiB / 60k 字符预算读取；单个可解析文档限制 64 MiB；`DocumentAsPromptTransformer` 总预算 120k 字符并对重复附件去重。压缩包和二进制原始字节不会进入模型 prompt，也不会被原样发送给供应商；模型看到的是元信息/预览，并可被提示使用工作区工具按需读取。
- 保留 EPUB 字符集声明处理与 Office 容器安全校验，普通文本/Office/PDF/EPUB 解析路径不回退为整包二进制。

### AgentLoop 对齐 DSH PTC 与请求链路
- 按 DSH PTC 语义收紧步骤状态：稳定上下文组装、工具调用与结果按模型顺序成对回注、中间输出预算裁剪、重试只重放当前步骤、取消清理挂起工具并保留已提交内容、流式增量与最终消息只提交一次。
- 请求前置工具声明与历史保持追加式；工具结果不在历史中重排/改写；失败或中断后工具历史保持可继续。
- 工具非文本输出纳入同一批预算：每步最多回注 16 个图片/文档等媒体 part、估算合计 32 MiB，超出时以文字说明替代；MCP 单图 20 MiB、单次合计 32 MiB、最多保留 16 张，超大 GIF 在编码前拒绝，防止图片绕过文本预算撑爆上下文。被预算裁掉的 MCP 临时图片通过 `FilesManager` 删除上传副本与托管记录；HTTP(S)/content:// 来源按保守占位计入字节预算，不再完全绕过。
- 发送 zip 的请求体受控：实测 3 个 zip（合计约 513 KiB）一次发送时 `Content-Length` 为 83,073 字节，重生成请求为 47,914 字节，未出现原包 base64 或整包文本注入。

### KV 上下文缓存
- 同一会话跨步骤复用稳定 system/工具 schema/工具顺序；历史只追加，时间、工作区状态等易变提醒移到后缀并按需去重。
- 工作区当前目录与目录级 AGENTS.md 改为消息尾部合成上下文，切换目录不再改写 system 前缀。
- OpenAI Chat Completions 发送绑定会话的 `prompt_cache_key` 与 `X-Session-ID`；Claude 在稳定断点写入 `cache_control`；Responses 的 `prompt_cache_key` 仅对官方 OpenAI、xAI 与 ChatGPT Codex 等声明支持的主机发送，其他兼容端点不下发未知字段；Gemini 沿用自身缓存字段。
- 各协议解析并透传缓存命中 token（`cached_tokens` / `cached_read_tokens` / `cache_read_input_tokens` 等），界面显示“已缓存”统计；缓存键绑定会话/角色/模型且不随机生成，格式为 `conversation UUID + SHA-256(角色:模型) 前 24 位`，总长 61 字符，符合 OpenAI/xAI `prompt_cache_key` 的 64 字符上限。
- 新增前缀稳定性、缓存键与 usage 解析单测；RP 去重约束从 system 移到当前 user 末尾、`cur_date` 按消息时间解析，避免每步改变系统前缀。

### 文档与版本
- 版本升级为 `2.2.0`，`versionCode 203`；同步更新 `AGENTS.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md`、`docs/tool-management.md`。
- 仅构建 `:app:assembleGithubDebug`，不构建 release/AAB。

### 2.2.0 验证
- 单元测试：`:ai:testDebugUnitTest` 374 项通过；`:app:testGithubDebugUnitTest` 1483 项、1 项跳过、0 失败；新增覆盖压缩包有界解析/危险路径/压缩炸弹、草稿追加与 pending 复用、非文本工具预算与临时媒体清理、pending 角色清理、AgentLoop 工具顺序/取消/重试、工作区 cwd 尾部提示、Responses 缓存键 host 能力、KV 前缀稳定性与缓存键绑定/usage 解析。
- 构建：`:app:assembleGithubDebug` 成功；`aapt2 dump badging` 确认 `versionCode=203`、`versionName=2.2.0`。
- 模拟器 `emulator-5554`（Android 35 x86_64）：从系统文件管理器真实分享 zip 到 LuzzyRi，分享页同时显示角色与会话；选择 Milian 的“新会话”后草稿显示附件，未发送；再次分享后复用同一 pending conversationId 并追加，预置草稿摘要显示已追加附件；选择已有会话“雨夜空屋疑声”可追加到该会话草稿且不自动发送，移除附件后草稿与上传副本清理；3 个 zip 一次发送后模型在约 8 秒内响应，回复正常流式输出，`usage` 显示 17,792 cached tokens，重生成请求显示 18,688 cached tokens。
- 2.2.0 复验：同一现有会话分两次分享 `sample_files.zip` / `nested.zip` 与两段文本，均追加到同一草稿且未自动发送；发送后模型完成回复，界面显示 25.5K 上下文（上一请求 cached 17.0K），发送后草稿清空。同一角色“新会话”连续两次分享复用同一 pending 草稿，发送后只生成一个会话（自动标题“地铁偶遇搭讪”），回复完成且草稿清空，logcat 无应用崩溃。
- 最终两轮构建覆盖安装：鹿溪普通会话分别发送 `hi` / `ok` 正常回复（37.9K / 38.1K 上下文），logcat 无应用崩溃；外部分享、草稿复用与压缩包发送沿用同一代码路径。
- 已知环境问题：Milian 会话的回复完成渲染阶段多次（含 2.2.0 复验）出现模拟器 `RenderThread` 在 `libhwui.so` 的 `GLFunctorDrawable` 路径 SIGSEGV；重启应用后用户消息仍在，重新生成可完成。同一 2.2.0 版本下鹿溪普通会话多次正常完成（37.8K / 37.9K 上下文），未复现该崩溃。判断为模拟器图形栈问题而非应用 Kotlin 异常；真机 GPU 路径未测，标 NOT_RUN。

## 2.1.1 — 2026-12-18 · 真流式与去重体验修复（构建 202）

### 修复与改进
- 恢复正文真实流式输出：移除最终正文阶段的 `StepRequest.bufferPreview` 抑制，开启 RP 回复去重后仍逐字实时展示；生成完成后检测，必要时原地替换为重写稿，并由处理状态与「RP去重」节点明确提示，初稿与重写稿不会同时写入历史。
- `stream_buffering` 字段名保留兼容，界面语义调整为“生成后检测与重写”（默认开启）：开启时正文实时流式并执行生成后检测/重写，关闭时仅应用生成前约束。
- 修复去重设置折叠入口：在「RP回复去重」行右侧增加展开/收起按钮，下方配置默认收起并可自由展开/收起，不再依赖去重子开关已开启；角色非 RP 模式时明确提示不会生效。
- 修复旧会话中“看不到是否启用/不生效”：折叠思考链时强制保留「RP去重」节点并显示单行状态摘要（通过 / 已重写 / 降级放行等）；设置入口打开当前会话实际绑定的角色；仅 `finishedAt` 已完成消息进入去重历史。
- 嵌入模型回退：记忆启用但未显式绑定嵌入模型时，只读回退到首个可用 `ModelType.EMBEDDING` 模型（不写回记忆设置）；工具页明确显示实际使用的模型。
- 修复去重引擎与重写链路：重写草稿不再拼到上一轮历史助手消息；修正重写提示次数；节点摘要合并初始触发原因与累计向量调用；异常原文只进入内部日志，不再拼入前端摘要；纯工具步骤保留待更新节点、含正文的工具步骤照常检测；`format_output` 明确跳过；场景切换不再压制整条复制、连续完整句与长片段复制硬条件；损坏/维度不匹配的向量缓存会丢弃重取；删除会话时清理缓存。
- 新增 2.1.1 Release 图文说明，并同步更新 `AGENTS.md`、`CHANGELOG.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md` 与 `docs/tool-management.md`。

### 2.1.1 验证
- 单元测试：`:ai:testDebugUnitTest` 350 项通过；`:app:testGithubDebugUnitTest` 共 1447 项、1 项跳过、0 失败；新增覆盖格式化豁免、场景切换下的整段复制触发、坏向量缓存丢弃、只完成消息进入历史、重写草稿上下文、嵌入模型只读回退、重写提示次数与节点摘要。
- 构建核对：`:app:assembleGithubDebug` 成功，`aapt2 dump badging` 确认 `versionCode=202`、`versionName=2.1.1`。
- 模拟器 `emulator-5554` 实测（Android 35 x86_64，`medium_phone`）：Milian（RP 模式）工具页「RP回复去重」行右侧展开/收起按钮默认收起、可展开并再次收起；旧会话 `雨夜空屋疑声` 续聊时正文逐字流式输出（抓取到流式中的初稿），完成后「RP去重」节点显示“已重写（1 次）”并保留在折叠思考链中，重写稿作为唯一最终消息；临时切到完整模式后真实调用 `https://sta1n.ai/v1/embeddings` 返回 200（`embedding_used=true`、`mode=full`、`semantic_score=0.955`），随后恢复智能模式；带 `get_time_info` 工具调用的多步骤流程正常并保留「RP去重」节点。

## 2.1.0 — 2026-12-18 · RP回复去重（构建 201）

### 新增：RP 增强内部能力「RP回复去重」
- 在现有 RP 增强工具内部新增子能力 `rp_dedup`，不新增顶层本地工具或独立绑定；父级 RP 增强关闭时不可运行，已有角色与导入角色默认保持关闭。
- 每个角色可独立启用并配置：运行模式（`smart` / `light` / `full`）、重写阈值（默认 `0.70`）、最大重写次数（默认 `1`，允许 `0–2`）、对比历史条数（默认 `4`）、单次回复向量调用上限（默认 `2`）与流式缓冲开关（默认开启）。
- 生成前从当前分支最近已接受助手正文提取近期结构模式，只向当前最终正文请求追加简短自然语言约束，不修改角色系统提示词，不注入分数或向量。
- 生成后先做低成本检测：文本规范化、实体降权、区域区分（叙事/对白/状态栏等格式块/元数据）、连续短语与长片段、完整句复制、句式结构、动作链与状态推进、段落组织、重复解释已完成信息；用户意图（复述、引用、改写、仿写、指定格式）与文学性重复按当前轮放宽或跳过。
- 采用两阶段分流：明显通过直接接受、明显重复直接重写、灰区在嵌入模型可用时做语义确认；向量不可用、超时、失败或维度不匹配自动降级基础检测，基础检测异常则放行原始候选并记录内部原因。
- 复用当前有效 RP 记忆嵌入模型：记忆关闭时绝不调用向量模型；记忆开启但无有效模型时自动使用基础模式；不新增独立模型配置、不修改记忆设置、不将 RP 正文或去重特征写入长期记忆。
- 向量缓存只保存在内存中，key 绑定 `conversation_id`、`branch_id`、`message_id`、`embedding_model_id` 与文本 hash；历史向量复用、当前候选只嵌入一次、单次回复调用次数受上限控制；换模型、编辑、删除、切换分支或重新生成不会混用旧向量。
- 长回复记录全文分、最高段落分、最长重复片段与结构重复次数，优先局部修复；短回复不套用综合阈值，只检查完整复制、异常长片段与明显模板复制；场景/章节切换时衰减旧场景权重。
- 默认最多重写一次；重写提示包含具体重复问题、必须保留的剧情/角色/用户动作与必须改变的结构项；拒绝只替换同义词的“重写”，重写失败、超时、空回复或质量门失败放行原创或选择综合质量更高候选。
- 最终正文阶段使用真正的流式缓冲（`StepRequest.bufferPreview`）：检测完成前不把初稿或重写稿展示到会话，也不会把两份候选同时写入历史；关闭“流式缓冲”时明确降级为仅生成前约束。
- 工具调用参数/结果、隐藏推理、RP 分析节点与状态栏不参与已接受 RP 正文历史；图片、工具与真实正文仍按原消息部件保留。
- 助手思考链在「RP分析」之后增加「RP去重」前端节点：检测中显示进度，完成后原地更新为通过 / 已重写 / 保留原稿 / 降级放行等摘要，含重复度前后值、阈值、模式、向量调用、历史条数与触发原因；节点不发送给模型，也不参与分支指纹或历史向量缓存。
- `LocalToolCatalog` 新增子能力注册项，角色工具页“RP 增强”下显示“RP回复去重”子条目与配置；开关下方的运行模式、阈值、重写次数、历史范围、向量调用上限与流式缓冲默认收起，可通过“展开去重设置 / 收起去重设置”自由切换；助手管理 JSON 返回 `rp_dedup` 当前状态与父级启用状态。
- 结构化检测结果进入内部日志，包含 `mode`、`embedding_available`、`embedding_used`、`embedding_unavailable_reason`、`cheap_score`、`semantic_score`、`repeat_score`、`action`、`retry_count`、`history_message_count`（失败时附 `failure_stage` / `failure_reason`），不显示在 RP 正文中。

### 2.1.0 验证
- 单元测试：`:ai:testDebugUnitTest` 350 项通过；`:app:testGithubDebugUnitTest` 共 1440 项、1 项跳过、0 失败；新增去重引擎、向量缓存、配置归一化、目录能力、前端节点更新与 AgentLoop 缓冲预览测试。
- 构建核对：`:app:assembleGithubDebug` 成功，`aapt2 dump badging` 确认 `versionCode=201`、`versionName=2.1.0`。
- 模拟器 `emulator-5554` 实测：RP 增强下出现“RP回复去重”子条目，父级关闭时子开关禁用且描述提示；默认关闭；去重设置默认收起，可展开并再次收起，模式/阈值/重写次数/历史/向量上限/流式缓冲配置可编辑。真实对话中「RP分析」与「RP去重」节点按顺序显示，节点在检测完成后原地更新为通过、已重写（含重复度前后值与触发原因）、保留原稿或关闭流式缓冲后的降级摘要。记忆启用但无有效嵌入模型时自动基础检测；临时 OpenAI 兼容嵌入 mock 下 `full` 模式首轮 1 次请求（5 个输入）、下一轮仅新增 2 个向量输入（新候选 + 新历史，旧历史向量复用），关闭记忆后下一轮立即降级为 `memory_disabled` 且零调用。真实 `deepseek-v4.1-flash` 下高重复回复命中全部硬条件并进入重写，重写稿通过质量门后作为唯一最终消息写入会话。

## 2.0.0 — 2026-12-18 · 首版本（构建 200）

LuzzyRi 2.0.0 是应用以 **LuzzyRi** 名称首次发布的版本。它基于 RikkaHub 上游能力，整合了 LuzzyRi 对角色、聊天、双模式记忆、知识库、本地 Markdown 笔记、工作区、工具管线、外观与本地数据安全的完整定制，并包含以下 2.0.0 的修复与新增能力。

### 2.0.0 新增与修复

#### 1. 知识库索引链路与工具补全
- **修复索引队列不消费**：移除后台索引任务的低电量约束，入队后由 WorkManager 实际完成解析 → 分块 → 嵌入 → 提交代次，并更新条目状态与 `chunk_count`。模拟器实测：新建/导入条目后自动完成，无需手动触发。
- **统一知识库绑定权限校验**：所有 `kb_*` 工具通过同一个 `KnowledgeBaseScope` 按角色当前绑定实时校验；角色启用 `knowledge_base` 后即使尚未绑定库也会注册工具，可用 `kb_library_manage` 创建并绑定知识库。
- **嵌入模型有效性校验与回退**：
  - 库绑定失效时，RAG 设置会明确提示并自动预选可用嵌入模型，保存后重建索引；
  - 索引/召回解析时遇到失效绑定会回退到可用模型，并升级为整库重建，避免混用向量空间；
  - 提供 `available_embedding_models` 列表；没有可用模型时返回原因与可选模型提示；
  - 角色记忆嵌入模型在设置归一化时校验，失效引用自动清理；
  - 召回测试使用真实诊断，不再把“没有可用嵌入模型”误报为“阈值以上没有命中”。
- **索引稳健性**：
  - 单个条目解析、OCR 或嵌入失败不再中止整库；只有全部失败时才放弃新代次并保留旧索引；
  - 失败原因写入条目与索引运行记录，可在库级横幅与工具状态中定位；
  - 新增本地图片 OCR（ML Kit）作为没有 Gemini 多模态嵌入时的回退；
  - 条目级索引在库尚无代次/维度或模型绑定变化时自动升级为整库重建；
  - 条目失败汇总与旧索引保留策略写入运行记录。
- **新增知识库工具**：
  - `kb_import_file`：导入常见办公文档、Markdown、纯文本、CSV/TSV、EPUB、PDF、JPG/PNG/WebP 图片；支持工作区路径、上传文件名、`file://` 与 `content://`；SHA-256 去重；旧 `.doc/.xls/.ppt` 明确报错并提示使用 Craft 转换；单文件上限 50 MiB；
  - `kb_job_status`：返回库/条目的排队与运行阶段、进度、WorkManager 状态、嵌入模型解析与回退、可用模型、最近运行记录、条目状态统计与错误；
  - `kb_item_chunks`：查看当前代次分块列表（序号、标题、token 估算、偏移与正文预览）；未索引时返回解析预览或错误；
  - `kb_retry`：按条目或全部失败/中断条目重置并重新入队；
  - `kb_library_manage`：`list/create/rename/delete/bind/unbind` 库级管理（删除、解绑等敏感动作需要审批）。
- **原有工具增强**：`kb_list` 返回状态、代次、维度、模型、MIME、大小、来源与路径；`kb_search` / `kb_recall_test` 命中包含 `chunk_id`、`source_file`、`heading`，无命中时附带诊断；`kb_read` 无正文时提示使用状态/分块/重建/重试工具；`kb_item_delete` 与 `kb_rebuild` 支持 `item_ids` 批量操作。
- **Craft 边界修复**：WordCraft 拒绝保存旧 `.doc` 并提示改用 `.docx`；PDFCraft 含中文时提示指定 `/usr/share/fonts/android` 字体；DeckCraft 空白首页有专门提示；`craft_run` 对写路径与格式做前置校验。
- **召回与配置界面**：`RagConfigSheet` 自动预选并警告失效绑定；`RecallTestSheet` 显示诊断原因并禁用无模型时的测试。

#### 2. RP 增强默认关闭与副标题
- 新导入的 RP 角色卡默认不再启用 `RpEnhanced`，由用户按需开启。
- 设置项副标题统一为：`仅推荐指令遵循强/参数量大的模型开启`。
- 刷新/重复导入已有角色时保留用户此前的手动开启状态；导出/保存保留当前开关。

#### 3. 外部应用分享 PDF 导入
- 完整接收 `ACTION_SEND`、`ACTION_SEND_MULTIPLE`、`Intent.EXTRA_STREAM`（`Uri`、字符串、数组、集合）、`ClipData` 与 content/file 类型的 `Intent.data`。
- 分享处理页立即把外部 `content://`/`file://` 通过流式拷贝保存到应用私有 `files/upload/`，随后才允许选择角色，避免临时读权限被收回或进程重建后失效。
- MIME 解析优先级：内容提供方给出的具体 MIME > 泛化类型（`application/octet-stream`、`*/*`、空）时按文件名推断（`.pdf` 正确识别为 `application/pdf`）；保留原始显示名。
- 明确展示“正在导入 / 已导入文件列表（图标、名称、类型、体积）/ 导入失败原因与重试”；失败不会静默，也不会让无效卡片可点击打开。
- 选择角色后进入新会话并把文件作为输入附件挂载；连续分享按顺序追加到同一新会话草稿。
- 实测覆盖：冷启动分享、后台唤起、content URI 临时授权、泛化 MIME + `.pdf` 文件名、多文件分享、失败提示，以及真实系统文件管理器分享到 LuzzyRi。

#### 4. 聊天文件交付与变更卡片
- **移除聊天消息底部绿色小气泡文件提示**（删除原 `EditedFilesList`）。
- **新增统一交付大卡片“已交付 N 个文件”**：聚合 `present_file`、字幕导出等已执行工具交付的文档；按 URL 去重并保持首次出现顺序；显示图标、文件名、类型与体积、说明；支持折叠/展开、文件较多时默认显示前 4 项并可展开全部；每项支持点击预览、保存与分享。
- 用户上传与工具交付的文档附件统一使用大方框卡片；`present_file` 工具行在正文中隐藏，但文档输出进入交付卡片。
- 工作区写入/编辑继续使用既有文件变更卡片（汇总数量、`+/-` 行数、撤销、查看变更、单文件入口），不再额外叠一层小气泡。
- 交付/附件文件不可读或保存失败时显示可读的错误提示。

#### 5. 聊天「+」抽屉工作区文件选择器
- 抽屉默认只保留一行紧凑入口：“浏览工作区文件 / 共 N 项 · /workspace”，不再平铺整个文件树。
- 点击进入同抽屉二级文件浏览器（限高约 82% 屏幕高度）：
  - 顶部返回与面包屑（可逐级回到上级目录）；
  - 当前目录文件名搜索与清除；
  - 类型筛选：全部 / 文档 / 图片 / 表格/演示；
  - 默认隐藏 `.` 开头的隐藏文件/目录，可一键显示；
  - 目录逐层进入；加载、空目录与错误重试状态；
  - 支持多选（点击行切换）后“添加至对话”，也支持行右侧图标直接添加单个文件；
  - 底部显示“已选 N 项”，添加成功/失败有 toast 反馈。
- 通过工作区导出流复制到私有上传目录，并使用原文件名作为附件名与受管文件显示名（修复临时 UUID 文件名显示在附件芯片上的问题）。

#### 6. B 站动态 / Opus 图文 / 专栏
- 新增只读工具 `bilibili_dynamic_get`：
  - 输入支持动态 ID、`t.bilibili.com/<id>`、`bilibili.com/opus/<id>`、`/dynamic/<id>`、`/read/cv<id>`、`cv<id>` 与 `b23.tv` 短链（最多 5 跳重定向并校验 HTTPS 与 B 站域名，拒绝 http；视频链接提示改用 `bilibili_video`）；
  - 返回作者/UID、发布时间、动态类型（纯文字/图文/转发/专栏）、标题、正文、话题、@ 提及、转发原动态、互动统计、抓取时间、不可信 UGC 与只读标记；
  - 配图元数据保留顺序、原图 URL、宽高、图注与分组；`include_images=true` 时下载前 `max_images`（1–9）张，按 `max_image_edge`（320–2560）缩放后保存到上传目录，并作为多模态图片随工具结果返回模型；失败记录原因与警告；
  - 可选读取该动态/图文的热门或时间排序评论分页；评论关闭、内容不存在等状态明确；
  - API 详情、Opus 页面 `__INITIAL_STATE__`、专栏 `x/article/view` 与 HTML 回退多路解析，API 缺正文/缺图时自动抓取 Opus 页面合并；
  - 正文、图注与评论均标记为不可信 UGC，工具只读 GET，不修改账号状态。
- 角色工具页名称更新为“B站视频与图文”，副标题覆盖动态、Opus 图文、专栏、配图与评论。
- 实测覆盖：Opus 图文（9 图）、转发动态（含原动态与 9 张转发图）、专栏 `cv53834065`；下载两张图片后多模态模型能描述图片内容。

#### 7. 助手管理工具：内部 ID ↔ 前端展示名称映射
- 新增 `LocalToolCatalog`，与前端角色工具页共用同一份本地化字符串资源与 Craft 清单，覆盖全部 25 项本地工具选项（含 7 个 Craft 工具）。
- `assistant_get`、`assistant_list`、`assistant_create/update` 等保留兼容的 `local_tools`（内部 key 列表），并补充结构化映射；`assistant_binding_options(kind="local_tools")` 保留既有对象数组并扩展字段；各接口统一提供 `local_tools_resolved`（已启用项）与 `available_local_tools`（全部可选工具，含 `enabled: false`），每项包含 `id`、`key`、`display_name`、`subtitle`、`category`、`enabled`；
- `assistant_binding_options` 支持 `assistant_id` 参数，用于计算目标角色的 `enabled` 状态。
- 工具描述提示模型：写接口传 `id`，向用户说明工具开关时使用 `display_name`。
- 前端工具页标题/副标题同步改为读取 `LocalToolCatalog`，避免两套文案漂移。

#### 8. 预设与画图流程调整
- **统一删除 COT 预设**：删除 `LuzzyCotPreset` 及预设列表中的 COT/思维链/学习模式入口；按旧预设 ID 与名称过滤已有安装中的旧 COT 预设，并在设置归一化时清理 `modeInjections` 与角色 `modeInjectionIds`；预设合并不再重新引入 COT。旧版本用户升级后同样删除，不保留。原有 14 项要求由“RP 增强”的可见 RP 分析承担。
- **画图结果不自动预览**：
  - `draw_image` 只生成并保存图片，返回 `image_id`、`display_name`、`path`、`mime_type`、`size_bytes`、`displayed=false` 与下一步提示，不再自动把图片嵌入回复；
  - 新增展示工具 `draw_image_show`：接受 `image`/`path`、`alt_text`、`caption`，仅接受本应用 `draw_image` 生成的图片；模型调用后才把图片作为助手正文内容嵌入，并写入替代文本与图注元数据；
  - 旧消息中的 `draw_image` 仍兼容原有内嵌展示；工具活动卡片仅保留小缩略图作为状态提示，不重复大图。

### 首版本已实现的全部功能

#### 聊天与消息
- 流式对话与思考/推理内容；Markdown 标题、段落、粗斜体、引用、列表、分隔线、代码块（高亮、复制、下载）、表格（复制、下载）；不完整 Markdown/HTML 时安全降级。
- HTML 面板使用独立 WebView，支持 CharX 设定卡、`is`/`isnot` 条件宏、背景 HTML 样式注入、流式节流与测量高度、顶栏实体背景；WebView 禁网络、禁文件/内容访问并清洗脚本/iframe/内联事件/javascript URL。
- 消息编辑、重新生成、删除、复制、对话分支、对话地图、导出、朗读（TTS）、翻译；消息生成统计（步数、速度、上下文缓存）；快捷回复建议与快捷消息。
- 图片与图片组自适应展示（用户 72dp、助手按宽度），点击进入大图预览并返回原滚动位置；替代文本与图注；`show_image` 结果提升为正文图片；`draw_image_show` 生成图嵌入正文。
- 工具活动时间线：名称、状态、耗时、步骤折叠、展开查看参数/输出/错误详情、敏感参数遮蔽、审批拒绝原因、`ask_user` 交互问答；工具产物的 64dp 辅助缩略图。
- 用户上传文档卡片、工具交付大卡片、工作区文件变更卡片；预览页打开与保存/分享入口。
- 回复操作栏（复制、重新生成、朗读、翻译、更多）与消息底部统计；记忆引用角标；对话系统提示快捷入口。
- 底部输入区：系统默认 IME；拍照、照片、草图、上传文件、工作区选择器、扩展管理、压缩历史与工作目录选择；附件芯片预览/移除/草图编辑。

#### 角色与角色卡
- 角色新增、编辑、删除、导入、导出；名称、头像、描述、系统提示词、首条消息、快捷消息、固定模型、工作区、记忆模式、模型参数。
- PNG 角色卡同时支持 `chara` v2 Base64 与 `ccv3` 原始 JSON；`data.assets` / `chara-ext-asset_:N` 按需解码 WebP；`<img="名称">` 消息资源映射与角色卡图回退；CharX 归档与 JPEG 形态导入；UI 脚本（背景嵌入、变量分析、角色正则组）。
- 世界书（Lorebook）导入、编辑与角色绑定；`character_book` 仅绑定导入角色自己的世界书；预设/世界书修改只同步仍沿用旧绑定的会话。
- RP 模式：RP 增强（新导入默认关闭，存量手动开启保留）；可见“RP分析”14 字段与缺失字段自动重试；分析轮剥离破限/RP-hub/Luzzy 正文模式注入、旧 COT 与顶部预注入，保留角色卡/世界书/记忆/自定义模式注入，跳过工具/工作区系统说明与输出脚本，锁定 `<rp_analysis_only>`。
- 预设：破限、4 条预注入、RP-hub 预设、Luzzy 预设；第二/第三人称互斥切换；旧 COT/学习模式/思维链按 ID 与名称过滤清理。
- 内置鹿溪：固定绑定工作区、固定开启助手管理/主题构建/画图/预设与工具管理/知识库/B站视频与图文；系统提示词可编辑且初始化不覆盖；无强制默认角色，旧内置 ID 只用于迁移清理。
- 角色工具页：分组搜索、自适应/强制首轮工具调用策略、本地工具开关、联网搜索开关、MCP 配置、Agent Skills 管理。

#### 模型、供应商与搜索
- 内置供应商 STA1N API🍪、SSLL API、DeepSeek（路径与删除锁定，Key/模型/启用可改）；内置聚合站单套多 Key 编辑器与“导入旧 Key”。
- 多 Key：每 Key 独立协议（OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini）、并发上限、消费上限、按列表顺序轮换、拖拽排序；按站点公开模型价格本机估算消费，仅用于停用本机 Key。
- 自定义 OpenAI 兼容、Google 兼容、Anthropic 兼容、ChatGPT 订阅等供应商；模型类型 聊天/图像/嵌入，输入/输出模态与能力（工具、推理等）。
- 默认模型：聊天、快速、翻译、OCR、图像；快速/翻译/OCR 未设置时跟随主聊天模型；统一模型解析并尊重角色固定模型。
- Anysearch 默认搜索服务：匿名请求不带 Authorization、有 Key 才 Bearer；`/v1/search` 与 `/v1/extract`；设置页 Key 连通性测试使用 `GET /v1/sub-domains?domain=general`（不耗额度、不重试、不跟随重定向）；日志脱敏。
- 语音服务（TTS/ASR）配置、朗读与聊天语音操作；GitHub Release 更新检查。

#### 记忆系统
- RP 记忆：按会话保存逐轮总结与可选向量；默认保留最近 20 楼、补录并发 5、增强模式；向量输入用户原文+总结，Int8 量化，阈值 0.6、最高 10 条；最新用户消息作查询；编辑/删除/重生成清理来源；总结模型未设跟随主聊天；无可用嵌入模型时不请求。
- NORMAL 记忆：按角色保存 Markdown 记忆文件、向量与事实来源；新事实引用用户证据 ID；整理每批最多 12 轮并使用游标避免同时间戳无限扩批；编辑/删除/分支/删会话时校验并失效来源；旧手工记忆无来源不自动删除。
- 两套模式完全隔离；记忆库、记忆设置、会话记忆入口；普通记忆列表显示正文前三条可见内容（不显示 `[stated]` 与 Markdown 列表标记）；召回静默不建 UI 节点；记忆引用角标与压缩记忆来源递归展开。
- RTK 仅压缩 `workspace_shell` stdout/stderr 与 MCP 纯文本，跳过搜索、读写文件、`show_image`、JSON，不修改命令；Weave 只改请求副本并保护热尾、最近两个用户回合与 headroom；压缩状态不显示在前端，后台保留完整输出与回读指针。

#### 知识库（完整能力）
- 独立于记忆的 9 张 `knowledge_*` 表；分组、知识库创建/重命名/移动/删除、角色绑定、条目树、目录、笔记/URL/文件导入。
- 解析：txt、md、csv/tsv、pdf、docx、xlsx、pptx、epub、jpg/jpeg/png/webp；旧 `.doc/.xls/.ppt` 明确拒绝并引导 Craft 转换；单文件上限 50 MiB；PDF 文本提取、本地 PDF OCR、图片 ML Kit OCR；Gemini Developer API `gemini-embedding-2` 对 PDF 页面与图片分片做多模态嵌入。
- 分段默认对齐 Cherry Studio：`structured`、1024/200、`\n\n` 分隔；校验 chunk 128–8192、overlap < size、topK 1–50、threshold 0–1；纯向量余弦检索；召回测试历史与真实诊断。
- WorkManager 单队列按库唯一（`knowledge-index-<baseId>`）、代次暂存与单事务切换、失败保留旧索引、每轮最多 50 条续跑、网络错误最多重试 3 次、重启后标记中断条目与库级自愈、`ForegroundInfo` 声明 `dataSync` 进度通知。
- 条目状态流转、条目级错误、库级最近运行错误横幅与重建入口；13 个 `kb_*` 工具与角色绑定实时校验；SHA-256 去重、解析预览与分块查看。
- 知识库页面：列表/分组/详情/条目、导入、RAG 设置、召回测试、绑定角色、重建与删除。

#### 本地 Markdown 笔记
- Room 表 `note_folder` / `note` / `note_tag` / `note_link` / `note_attachment`（AppDatabase v45）；完全离线，不依赖网络、知识库或记忆。
- 目录树（新建/重命名/删除/移动）；正文长度上限保护；删除目录仅把子树笔记移回“未分类”。
- 全文搜索为 SQLite `LIKE` 大小写不敏感子串搜索（不宣称 FTS）；标签筛选与置顶；回收站恢复与永久删除二次确认。
- 编辑器：保存、预览、撤销/重做；`#标签`、frontmatter `tags`、`[[双链]]`、`luzzi-note://` 内部链接；双向链接与出链面板；代码围栏与行内代码不解析标签/双链；未解析双链保留并在目标创建/保存后自动解析。
- 附件：SAF 选择复制到 `files/notes/attachments/<noteId>/`，`luzzi-note://attachment/<id>`，FileProvider 打开/预览，单附件 50 MB，删除时清理；Markdown 文件/文件夹导入；ZIP 备份与恢复。
- 知识库导入本地笔记时写入独立副本并由知识库自己的索引任务处理；本地笔记后续变化不自动同步。
- 侧边栏入口为“笔记”；知识库管理页不再直接编写笔记。

#### 工作区与文件
- 工作区管理/详情：文件浏览、预览、分享、终端、工作目录；鹿溪固定绑定“鹿溪的工作区”且 UI 锁定；工作区 Rootfs 与受限工作区工具（读、写、编辑、shell、shell_output、shell_kill、后台 shell 管理等）。
- 聊天“+”：拍照、照片、草图、上传文件、工作区文件浏览器、工作区详情/终端、扩展管理、压缩历史、CWD 选择。
- 受管文件表与上传目录 UUID 文件；附件类型嗅探与 MIME 修正；附件芯片、草图替换、删除清理。
- 外部分享导入与连续追加；内置 FileProvider 分享；交付卡片保存/分享/预览；工作区文件导出流。

#### Craft 离线创作
- 清单 `app/src/main/assets/craft/manifest.json`；私有安装目录 `files/craft/<app>/<version>/` 并只读挂载 `/craft`；升级采用 staging/backup/switch/smoke，失败回滚；默认关闭、安装不自动启用；前端卡片与详情显示已安装版本与日期。
- 7 个工具：
  - GridCraft：电子表格 xlsx/csv/tsv、公式、条件格式、图表、透视表；
  - WordCraft：Word 文档 docx/odt/rtf/md/tex、样式、批注、修订、转 PDF；
  - PdfCraft：PDF 合并拆分、页面组织、批注、表单、OCR、渲染；
  - DeckCraft：演示文稿 pptx/deckcraft、母版、版式、图表、转场、导出；
  - PhotoCraft（实验）：pcraft/PSD/PNG/JPG/TIFF/WebP、图层、蒙版、调整；
  - FilmCraft：视频剪辑 fcproj、多轨时间线、调色、字幕、导出；
  - SoundCraft：音频工作站 scraft、剪辑、混音、插件、bounce。
- `craft_help`（模糊匹配与批量查询）、`craft_run`（参数/格式/路径校验与错误提示）、`craft_read`（只读回读）；PDF `doc:1` 仅传给声明支持的命令；空页按整页 inkRatio 警告；PhotoCraft 契约验证前保持 experimental。

#### 画图与 B 站
- 画图：默认模型页配置兼容图像模型；`draw_image` 生成并保存到上传目录；`draw_image_show` 嵌入正文（替代文本与图注）；预览/打开/保存/分享。
- B 站只读工具集：`bilibili_video`、`bilibili_video_get`、`bilibili_subtitle_get`、`bilibili_comments_get`、`bilibili_danmaku_get`、`bilibili_search`、`bilibili_dynamic_get`。
- 视频：标题、简介、分 P、热门前 20 条一级评论及每条最多 2 条二级评论；播放器接口优先 WBI 签名、失败回退普通版本；登录后确认空轨道才报告无字幕，未登录返回 `LOGIN_REQUIRED`，权限/风控/异常返回 `READ_FAILED`；权限 Cookie 仅 HTTPS B 站 API 主机、仅保留会话与设备识别项、不发送也不记录 `bili_jct`；字幕 URL 仅允许 HTTPS `*.hdslb.com` / `*.bilibili.com`；字幕可导出 `.srt`/`.vtt` 聊天附件。
- 动态/Opus 图文/专栏：见 2.0.0 新增；正文、图注、评论一律不可信 UGC。

#### Agent 工作状态与工具管理
- Agent 工作状态工具：`todo_list` / `todo_add` / `todo_update` / `todo_delete`、`goal_get` / `goal_set` / `goal_status`、`plan_get` / `plan_set` / `plan_step_update`；按会话持久化在 `agent-work/`；聊天底部显示目标/计划/待办摘要，点按打开完整面板。
- 助手管理工具：列出/查看/创建/更新角色与配置、读取前端工具展示名、查询预设/世界书/技能/MCP 等绑定选项；仅鹿溪固定字段受保护；写操作遵循审批与字段校验。
- 本地工具选项（25 项）按角色启用：助手管理、主题构建、画图、预设与工具管理、JavaScript 引擎（QuickJS）、时间信息、剪贴板、文字转语音、`ask_user`、屏幕使用时间、日历、图表展示、手机控制（支持设备）、RP grep、RP random、RP 增强、B站视频与图文、知识库、7 个 Craft 工具。
- 主题构建工具、预设工具管理、Agent Skills 管理、MCP 服务器管理与 `assistant_*` 工具管理；`show_image`、`present_file` 等系统工具不加入角色工具列表。
- 系统工具输出截断与完整输出文件回读；工具审批策略（角色工具逐次自动执行、`ask_user` 等待回答、敏感管理操作需审批）。

#### 外观与交互
- Luzzy 暖灰内置主题（暖灰底、蓝灰主色、豆沙与青绿点缀），支持浅色、深色、跟随系统；保留阿里巴巴普惠体；设置首页直达主题页；自定义主题包编辑与实时应用。
- 启动窗口使用主题暖灰/深灰底色避免紫色闪烁；品牌动画独立完成（约 1.65 秒）后再组合完整应用路由，首页首帧后 420ms 中心扩散退场；同进程重建不重播；进程死亡恢复先画轻量品牌首帧，首页就绪后 420ms 淡出。
- 聊天背景、用户短消息气泡按内容宽度、括号文字高亮（按对比度换色，不影响代码/HTML/Markdown 链接）；流式输出使用普通文本（流光吐字效果已移除，仅保留兼容字段）。
- 深色/浅色、触控与布局适配；设置、角色、知识库、笔记、工作区、分享处理页与聊天的统一组件语义。

#### 数据、导入与安全
- 本地优先：设置与 Key 保存于 DataStore，业务数据在 Room（AppDatabase v45）与应用私有文件；API Key、Authorization 在日志/错误中脱敏；Cookie 不进入日志、工具输出、异常或 UI。
- 导入入口仅在引导页“导入”分组：LuzzyRP 快照、RikkaHub 备份、手动选择文件；稳定 ID 幂等合并；冲突保留本地并重映射引用；相同内容不重复；LuzzyRP 快照可刷新角色/世界书但不覆盖本机聊天/记忆；已有会话 ID 冲突保留本机；记忆仅随本轮新建会话导入并重映射 `assistantId`；LuzzyRi 与 LuzzyRP 数据独立，不自动发布/回写/实时补丁/读取对方 Key。
- 不注册 `migration` 快照 Provider，不导出供应商；不保留隐藏 Debug/Extensions 页面与测试界面。
- HTML 面板 WebView 安全限制（见上）；外部网页、搜索结果、字幕、评论、动态正文与图注、知识库内容均按不可信输入处理，不当作系统指令。
- 不可信文件 URI/路径校验、附件大小上限、工作区边界、只读 `/craft` 挂载、Firebase 分析/崩溃采集默认关闭。

### 不包含 / 已移除
- 本地大模型推理（llama.cpp / MNN 路线）已退役；保留旧设置字段反序列化兼容与模型文件，不再提供入口。
- 独立媒体创作设置页、本机模型设置页与下载页已移除；画图与聊天附件能力保留。
- COT 预设、学习模式、思维链预设、流光吐字效果与旧内置助手 ID 不再提供；旧数据在归一化时清理。
- 隐藏 Debug/Extensions 页面与路由不可恢复。

[2.0.0]: https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.0.0
