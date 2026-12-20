<h1 align="center">LuzzyRi</h1>

<p align="center">
  <strong>Android 上的 AI 聊天、多角色群聊与个人知识世界书</strong><br>
  把多家模型、角色卡、双模式记忆、世界书知识、子代理团队与可扩展工具放在同一处。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-2.4.1-566b76?style=for-the-badge" alt="版本 2.4.1">
  <img src="https://img.shields.io/badge/build-206-788d85?style=for-the-badge" alt="构建 206">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0 及以上">
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/license-AGPL--3.0-477e9b?style=for-the-badge" alt="AGPL-3.0">
</p>

<p align="center">
  <a href="#功能一览">功能一览</a> ·
  <a href="#聊天与角色">聊天与角色</a> ·
  <a href="#记忆与世界书知识">记忆与世界书知识</a> ·
  <a href="#工作区工具与创作">工作区与创作</a> ·
  <a href="#画图与-b-站">画图与 B 站</a> ·
  <a href="#下载">下载</a> ·
  <a href="CHANGELOG.md">更新日志</a>
</p>

---

## LuzzyRi 2.4.1 · 群聊成局，知识入书

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。你可以连接兼容服务商进行聊天，导入角色卡，创建多助手多角色群聊，分别管理 RP 会话记忆与普通角色记忆，在世界书中绑定角色并导入文件建立可嵌入召回的知识内容，并通过工作区、子代理团队、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.4.1（构建 206）完成三项小更新、两项重大更新与一次知识架构合并**：多助手多角色群聊上线，层级等同角色、支持顺序发言与成员自行判断、每成员独立供应商与模型，并固定使用 RP 会话记忆；子代理与共享任务板后端对齐 DeepSeek Harness，新增 DSH 风格子代理设置页，聊天页右上角三个团队快捷按钮移除，摘要条与 todo/目标同级；世界书与知识库合并，删除前端知识库入口，知识工具统一并入世界书（`worldbook_*`），支持按世界书绑定角色、导入文件、默认跟随记忆嵌入模型与自动召回；更新弹窗支持 Markdown 与镜像轮换图文；MCP HTTP/SSE/Stdio 标签适配窄屏；笔记功能按计划彻底移除（UI、路由、附件、导入、备份/测试与数据库表）。2.4.0 的技能、图生图、语义搜索、位置、MCP stdio、日历、译文 HTML、UI 脚本、PhotoCraft 等能力保留，完整变化见 [CHANGELOG.md](CHANGELOG.md)。

### 2.4.1 更新要点

- **多助手多角色群聊**：角色清单内新建（≥2 个角色），默认继承首个成员头像/背景，可设群名称、共享提示词、头像/背景、发言模式、轮数、成员模型、群级工具/MCP/Skill/预设/工作区；成员私有头像、提示词、UI 模板和世界书保持不变；顺序与成员自判断（`group_speak` / `group_pass`）两模式共用持久化 run、取消、恢复、重生成与作者快照。
- **子代理对齐 DSH**：新增 `Settings.subAgentSettings`（递归深度 0–8、活跃上限 1–64、默认模型路由、精确模型白名单开关）；`subagent` / `wait_agent` / `wait_run` / `list_agents` / `send_message` / `interrupt_agent` 与 `team_task_*` 完整工具集；fresh/fork 上下文、任务 description、推理强度、preset、workspace_cwd、运行列持久化、共享任务板 256 任务上限与 owner/Lead CAS 规则；新增设置页，底部团队摘要条与 todo/目标同级。
- **世界书知识融合**：删除前端知识库入口与页面，只保留世界书设置与 `worldbook` 工具；单条世界书直接勾选绑定角色，设置页内嵌知识内容分区，支持导入文件/笔记/链接、索引状态、重建与召回测试；嵌入模型默认跟随记忆设置（`rpMemory.embeddingModelId` / NORMAL 角色嵌入），旧迁移失效显式模型自动回退并重建；自动召回注入最终正文尾部；旧知识库迁移为同名世界书并保留绑定。
- **小更新**：更新弹窗使用完整 Markdown 渲染 Release 图文，文字与图片同源，图片按全部镜像轮换后回退 GitHub；MCP 传输名称改短标签适配窄屏；彻底删除笔记页面/路由/编辑器/附件/选择器/导入/备份/测试与 `note_*` 数据表（DB 46→47）。
- **数据与兼容**：数据库升级至 v48（47→48 新增 `group_chat_run` 并扩展子代理运行字段）；覆盖安装保留会话、角色、世界书、知识内容与设置；旧知识库自动迁移为世界书，旧知识绑定迁入角色 `lorebookIds`，旧预发布群成员标记自动迁出 `presetMessages`。

## 功能一览

| 区域 | 当前能力 |
|---|---|
| **聊天与角色** | 流式聊天、RP 分析、RP 增强内部的 RP 回复去重、排队/插话发送、思考与工具调用时间线、Markdown/代码块/表格/HTML 面板、译文 HTML 保真与角色卡图片正则、CharX 设定卡与条件宏、角色卡 v2 / CharX 导入、世界书、预设、对话分支、消息编辑/重试/朗读/翻译。 |
| **子代理团队** | 对齐 DSH：`subagent` 派遣、`wait_agent` 收件箱、`wait_run` 结果等待、点对点/广播消息、中断；fresh/fork、模型白名单、默认模型、并行/深度限制、任务板（owner/Lead 权限、CAS、依赖 DAG、分页、墓碑）与持久化；新增子代理设置页。 |
| **多角色群聊** | 群聊为角色级对象，角色清单新建 ≥2 角色；顺序/成员自判断两模式；默认群头像背景取首成员；每成员独立供应商/模型；群级工具/MCP/Skill/预设/工作区；成员保留各自头像、提示词、UI 模板与世界书；RP 会话记忆；取消/恢复/重生成/删除。 |
| **模型与服务商** | 内置 STA1N API🍪、SSLL API、DeepSeek；支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 等协议；多 API Key、每 Key 协议/并发/消费上限、拖拽轮换与本机消费估算；自定义供应商与默认模型跟随。 |
| **双模式记忆** | RP 按会话保存逐轮总结与召回，NORMAL 按角色管理 Markdown 记忆与来源证据；整理、补录、召回测试、记忆引用角标与压缩记忆展开；Weave 分条统计与溢出恢复。 |
| **世界书与知识内容** | 世界书设置内直接绑定角色、导入文件/笔记/链接/目录、查看索引状态与召回测试；13 个 `worldbook_*` 知识工具；文档/PDF/图片 OCR 与多模态嵌入、后台代次索引、失败诊断；嵌入模型默认跟随记忆设置，无模型/失效有明确诊断；自动召回注入最终正文尾部。 |
| **工作区与工具** | 工作区文件浏览/选择器；文件变更与“已交付”卡片；7 个 Craft 离线创作工具统一走清单 CLI（含 PhotoCraft）；日历删除/恢复；UI 脚本管理；位置获取、语义搜索、技能文件工具、MCP stdio；本地工具展示名同源。 |
| **画图与 B 站** | `draw_image` 文生图/图生图（参考图或最近生成图），`draw_image_show` 显式嵌入正文；B 站只读视频/字幕/评论/弹幕/搜索、动态、Opus 图文、专栏与配图多模态读取。 |
| **外部文件分享** | 从其他 Android 应用分享单个或多个文件/压缩包，先暂存到私有目录；分享页可选角色与会话，已有会话追加草稿、不自动发送，新会话按角色复用同一 pending 槽位；支持泛化 MIME、失败原因与重试、按来源去重与连续分享。 |
| **上下文缓存** | 同一会话跨步骤稳定 system、工具 schema 与追加式历史；OpenAI `prompt_cache_key`/`X-Session-ID`、Claude 真实用户消息稳定断点与 `cacheWriteTokens`，解析各协议 cached tokens 并在界面显示“已缓存”。 |
| **Agent 工作状态** | 内置目标、计划与待办工具（`goal_*`、`plan_*`、`todo_*`），按会话保存；聊天底部显示摘要并打开完整面板。 |
| **外观与交互** | Luzzy 暖灰主题（浅色/深色/跟随系统，多主题网格）、阿里巴巴普惠体、自定义主题构建工具、品牌开屏动画、括号高亮、聊天背景与用户短气泡自适应、启动检查更新与应用内下载。 |
| **数据与安全** | 私有空间存储；头像/角色卡 `protected_media` 隔离；API Key 与 Authorization 脱敏；HTML 面板 WebView 沙箱；不可信外部内容隔离；备份导入导出保留，已移除快速入门/赞助页。 |

## 聊天与角色

LuzzyRi 支持 OpenAI Chat Completions 与 Responses、Google Gemini、Anthropic Messages 等接口。STA1N 与 SSLL 的内置配置支持按 API Key 选择协议，并可设置并发和消费限制。可接入其他符合相应协议的服务商。

导入角色卡后，可以使用角色描述、首条消息与角色卡资源。PNG 角色卡同时支持 `chara` v2 Base64 与 `ccv3` 原始 JSON，并按消息实际引用的 `<img="名称">` 按需解码角色卡资源；也可以导入 CharX 设定卡与 UI 脚本。选择 RP 记忆时，应用按角色卡导入规则提供预设与工具默认值：**RP 增强工具默认关闭**，副标题提示“仅推荐指令遵循强/参数量大的模型开启”，已有角色手动开启的状态会被保留。旧版 COT/思维链/学习模式预设统一删除并在归一化时清理。

**RP 增强内部的「RP回复去重」**默认关闭，需先开启 RP 增强后再单独启用，不注册为新的顶层工具。启用后会在生成前读取当前分支近期已接受回复的结构模式并追加短临时约束，最终正文保持真实流式输出，生成后先做低成本检测（字词、短语、完整句、句式、动作链、段落结构与已完成信息重释），仅在智能/完整模式的灰区或完整候选按需调用当前有效 RP 记忆嵌入模型确认（未显式选择时只读回退到首个可用嵌入模型）；支持智能、轻量、完整三种模式，默认阈值 0.70、最多重写 1 次，并可配置历史条数、向量调用上限与“生成后检测与重写”。重写会给出具体问题和必须保留的剧情/角色事实，失败时放行原创或选择质量更高候选；检测和重写状态在折叠思考链的「RP去重」节点中始终可见。向量缓存绑定会话、分支、消息、模型与文本 hash，只存在内存中，不写入长期记忆；记忆关闭或模型不可用时自动降级基础检测。

RP 模式提供可见的“RP分析”字段：首个请求携带 14 项分析指令并锁定只输出分析；不足 14 项时清除本次尝试并自动重试一次；分析轮剥离正文输出模式注入并保留角色卡、世界书、记忆与自定义模式注入；校验通过后的正文阶段恢复完整预设与输出转换。

鹿溪是应用提供的默认角色之一，固定绑定“鹿溪的工作区”，并固定开启助手管理、主题构建、画图工具、预设与工具管理、世界书和 B 站视频与图文等能力；其系统提示词默认留空并允许用户编辑。应用没有强制默认角色，旧内置助手 ID 只用于迁移清理。

聊天工具调用使用应用内受限工具管线：工作区文件操作、搜索、MCP、世界书知识、子代理与创作工具均受当前角色启用项和数据绑定范围控制。工具调用按发生顺序显示为可折叠活动时间线；助手管理工具会同时返回内部 key 与前端实际展示名称，模型向用户说明开关位置时可使用与设置页一致的名称。

## 记忆与世界书知识

**RP 与 NORMAL 是两套独立记忆模式。** RP 记忆按会话保存逐轮总结与可选向量，默认保留最近 20 楼、补录并发 5；NORMAL 记忆按角色保存 Markdown 记忆及其来源证据。启用嵌入模型后可进行相似度召回；没有可用的嵌入模型时不会把记忆标记为已向量化。RP 与 NORMAL 的召回、整理、补录与清空按模式隔离。

世界书知识内容与角色记忆分开存储。2.4.1 起原知识库能力并入世界书：前端不再有独立知识库入口，知识内容保存在对应世界书的「知识内容」分区中，权限来自 `assistant.lorebookIds`，工具只保留 `worldbook_*` 一套。索引任务由 WorkManager 在后台执行：整轮索引成功后才切换到新一代索引，失败时保留先前可用的索引；单个条目失败不会阻塞其它条目；中断任务在重启或下次启动时自动恢复并标记。支持纯向量余弦召回，可按世界书设置 Top K 与相似度阈值，并在每轮最终正文请求尾部自动注入相关片段（RP 分析阶段不注入）。

文档与文档型办公文件解析后按文本分块建立索引；图片在无 Gemini 多模态嵌入时通过本地 ML Kit OCR 回退；选用 Gemini Developer API 的 `gemini-embedding-2` 时，PDF 页面与图片会以多模态分片建立视觉向量。嵌入模型绑定会在保存与索引前校验：失效时给出明确原因、列出可用模型并自动预选回退；模型变化会升级为整库重建，避免混用不同向量空间。知识库单文件导入上限为 50 MiB。

世界书知识工具覆盖完整生命周期：`worldbook_search`、`worldbook_recall_test`、`worldbook_read`、`worldbook_knowledge_list`、`worldbook_note_add`、`worldbook_note_edit`、`worldbook_item_delete`、`worldbook_rebuild`、`worldbook_import_file`、`worldbook_job_status`、`worldbook_item_chunks`、`worldbook_retry`、`worldbook_manage`。所有工具按角色当前世界书绑定实时校验；召回测试会显示真实诊断，不会把“没有嵌入模型”误报成“阈值以上没有命中”。旧知识库迁移后，其嵌入模型若已失效会自动回退到记忆设置模型并触发重建。

## 工作区、工具与创作

- **工作区**：支持工作目录管理、文件浏览/预览/分享、终端与工作目录选择；鹿溪固定绑定“鹿溪的工作区”且界面不可改绑。工作区工具与聊天文件操作受工作区边界与角色开关约束。
- **聊天文件选择器**：聊天“+”抽屉默认只显示一行“浏览工作区文件 · 共 N 项 · /workspace”；点击进入二级面板，可逐层浏览目录、按文件名搜索、按类型筛选、切换隐藏点文件、多选后添加至对话或直接添加单个文件。
- **文件卡片**：工作区写入/编辑使用文件变更卡片；`present_file`、字幕导出等交付统一聚合为“已交付 N 个文件”大方框卡片（折叠/展开、预览、保存、分享），不再在消息底部堆叠绿色小气泡。
- **Craft 离线创作**：提供 GridCraft（表格）、WordCraft（文档）、PdfCraft（PDF）、DeckCraft（演示）、PhotoCraft（图片）、FilmCraft（视频）与 SoundCraft（音频）7 个工具；安装到应用私有目录并只读挂载，升级失败回滚；默认关闭、按角色手动启用。
- **PhotoCraft 统一入口**：2.4.0 起与其他 Craft 工具共用清单安装、升级、状态卡片与 CLI 执行，不再有专属桌面后端目录配置；保留 `info`、`convert`、`run`、`batch` 及只读适配命令。
- **技能与 MCP**：技能包支持多层 metadata 编辑、catalog、内容寻址历史与分页文件工具；完整内置 `luzzy-distill-skill` 2.1.0 并默认绑定鹿溪，ZIP 导入优先根 `SKILL.md` 不拆散嵌套资料。MCP 支持 HTTP/SSE 与本地 stdio 子进程，空白配置也可删除；stdio 由用户在设置 → MCP 手动配置，模型侧仅可 `dry_run` 预览以防启动任意本地进程。
- **系统工具**：位置获取默认关闭、授权后按需读取 GPS（兼容 Android 8–10 与 11+）；语义搜索按角色记忆模式复用 NORMAL 角色嵌入模型或 RP 记忆嵌入模型；图生图、日历删除恢复、UI 脚本管理与技能管理按角色开关。
- **Agent 工作状态**：目标、计划、待办工具按会话保存在应用私有 `agent-work/`，聊天底部显示当前摘要并可打开完整面板。
- **子代理与任务板**：主代理可派遣 fresh/fork 子代理、等待收件箱或指定 run 结果、发送消息或中断；子代理可访问共享任务板并参与协作；聊天底部团队摘要条与 todo/目标摘要同级，提供成员、群聊与任务板完整面板；设置页提供 DSH 对齐的深度、活跃上限、默认模型与白名单配置。
- **多角色群聊**：在角色清单新建群聊并多选至少两个角色，使用顺序发言或成员自行判断；支持独立成员模型、群级工具/技能/预设/工作区与 RP 会话记忆；运行摘要条显示当前发言成员与进度，可停止/继续；群聊消息保留作者头像与名字快照。

## 画图与 B 站

**画图**使用默认模型页配置的兼容图像模型。`draw_image` 支持文生图与图生图：可传 `reference_images`（最多 4 张）或 `reference_source=conversation_latest_user|latest_generated`。它只生成并保存图片，返回 `image_id`、路径、MIME 与体积，不自动嵌入回复；模型随后调用 `draw_image_show`（可附带替代文本与图注）后，图片才作为助手回复正文内容展示，支持预览、打开、保存与分享。旧消息中的 `draw_image` 仍保留自动内嵌兼容。

**B 站工具**均为只读：支持视频信息、WBI 播放器接口字幕（登录后使用内置 WebView 登录并自动保存最小 Cookie）、评论、弹幕、搜索，以及 2.0.0 新增的动态、Opus 图文与专栏读取工具 `bilibili_dynamic_get`。该工具支持动态 ID、`t.bilibili.com`、`opus`、`read/cv` 与 `b23.tv` 短链，返回正文、转发原动态、话题、互动统计与配图元数据；`include_images=true` 时下载并缩放前若干张配图作为多模态内容提供给模型。正文、图注、评论、字幕等外部内容均按不可信输入处理。

## 数据、导入与安全

- 数据默认保存在本机应用私有空间（Room 数据库、DataStore 与应用私有文件）；API Key、Authorization 在日志/错误中脱敏，Cookie 不进入日志、工具输出、异常或 UI。
- 用户头像、角色头像/背景、角色图片与角色卡图片保存在 `files/protected_media/`，不进入文件管理托管列表，清理上传文件或会话不会误删；更换头像只保留当前图片。旧版 `upload/` 中的相关图片在启动时幂等迁移并重写引用。
- 备份页保留本地备份导入/导出与 Chatbox、Cherry Studio、DeepSeek 导入；设置页已移除「快速入门」与「赞助」入口及相关页面。删除角色时勾选「一并删除」会清理仅属于该角色的世界书与 UI 脚本，共享资源保持不动。
- 数据库 v48 手写迁移：46→47 删除已下线本地笔记表，47→48 新增 `group_chat_run` 并扩展子代理运行字段；既有会话、角色、世界书、知识内容与设置覆盖安装兼容。LuzzyRi 不注册 `migration` 快照 Provider，也不自动回写或读取 LuzzyRP 的 Key。
- HTML 面板由独立 WebView 渲染并禁用网络、文件/内容访问，清洗脚本、内联事件与危险 URL；字体由本地资源提供，不放开沙箱。
- 应用包含的 Firebase 配置文件为非机密占位，分析与崩溃采集默认关闭；不保留隐藏 Debug/Extensions 页面或测试专用界面。

## 界面预览

<p align="center">
  <img src="docs/readme/icon.png" alt="LuzzyRi 应用图标" width="112">
</p>

<p align="center">
  <img src="docs/readme/theme-warm-gray.png" alt="暖灰浅色主题" width="240">
  <img src="docs/readme/theme-warm-gray-dark.png" alt="暖灰深色主题" width="240">
</p>

<p align="center"><sub>暖灰浅色与暖灰深色主题</sub></p>

<p align="center">
  <img src="docs/readme/architecture.svg" alt="LuzzyRi 产品功能与数据流示意图" width="100%">
</p>

<p align="center"><sub>产品与数据流示意图（非应用界面截图）</sub></p>

## 下载

当前版本为 **2.4.1，versionCode 206**，提供 Android Debug APK（包名 `com.luzzymeow.luzzyrp.rikkahub`，调试包后缀 `.debug`）。本地产物位于 `app/build/outputs/apk/github/debug/app-github-universal-debug.apk`。

- APK 大小：159,559,877 字节（约 152.2 MiB / 159.6 MB，包含内置 48 MB 的技能包）
- SHA-256：`C8A60BC6F6683218B9F842449379B21A73CB5D481FB25810A687749939648E00`

最终验证：`:ai:testDebugUnitTest` 382 项、`:app:testGithubDebugUnitTest` 1,623 项，合计 2,005 项，0 失败、1 项既有跳过；`:app:assembleGithubDebug` 成功，`aapt2` 核对 versionCode 206 / versionName 2.4.1、native-code `arm64-v8a` `x86_64`。模拟器实测记录见 [CHANGELOG.md](CHANGELOG.md)。

最低系统版本为 Android 8.0（API 26）。

## 开发

项目使用 Jetpack Compose、Kotlin、JDK 21、Gradle 9.6.0 与 Android Gradle Plugin 9.4.0。当前项目维护的构建入口为 `:app:assembleGithubDebug`。

```bash
git clone https://github.com/LuzzyMeow/LuzzyRi.git
cd LuzzyRi
./gradlew :app:assembleGithubDebug --no-daemon --no-configuration-cache
```

Windows 环境使用 `gradlew.bat`。机器上若未配置 Android SDK 路径，可在本地 `local.properties` 指定 SDK 目录。

| 目录 | 内容 |
|---|---|
| `app/` | Android 应用界面、聊天、角色、多角色群聊、记忆、世界书、子代理、工作区与本地工具 |
| `ai/` | 模型接口与 AI 调用逻辑 |
| `document/`、`search/`、`speech/`、`mediagen/` | 文档解析、搜索、语音与媒体能力模块 |
| `workspace/`、`terminal/`、`web/` | 工作区、终端与 Web 能力 |
| `docs/` | 项目文档、工具协议与 README 视觉素材 |
| `CHANGELOG.md` | 版本更新日志与首版本功能清单 |

## 许可与致谢

LuzzyRi 以 [GNU Affero General Public License v3.0](LICENSE) 授权。项目基于 RikkaHub 上游并包含 LuzzyRi 定制。感谢上游项目与所有开源依赖的作者。
