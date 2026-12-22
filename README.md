<h1 align="center">LuzzyRi</h1>

<p align="center">
  <img src="docs/readme/banner.png" alt="LuzzyRi" width="100%"><br>
  <strong>Android 上的 AI 聊天、多角色群聊与个人知识世界书</strong><br>
  连接多家模型，管理角色、记忆、Skill、工作区与按需工具。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-2.5.1-566b76?style=for-the-badge" alt="版本 2.5.1">
  <img src="https://img.shields.io/badge/build-208-788d85?style=for-the-badge" alt="构建 208">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0 及以上">
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/license-MITNC--1.0-477e9b?style=for-the-badge" alt="MITNC-1.0">
</p>

<p align="center">
  <a href="#功能一览">功能一览</a> ·
  <a href="#聊天与角色">聊天与角色</a> ·
  <a href="#记忆与世界书知识">记忆与世界书知识</a> ·
  <a href="#工作区工具与创作">工作区与创作</a> ·
  <a href="#画图与-b-站">画图与 B 站</a> ·
  <a href="#音频输入与上下文压缩">音频与压缩</a> ·
  <a href="#下载">下载</a> ·
  <a href="CHANGELOG.md">更新日志</a>
</p>

---

## LuzzyRi 2.5.1 · 群聊对齐，音频可选

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。你可以连接兼容服务商聊天，导入角色卡，管理 RP 会话记忆与 NORMAL 角色记忆，创建多角色群聊，并使用世界书、Skill、工作区、子代理、Craft、画图和 B 站只读工具。

**2.5.1（构建 208）** 将群聊设置整理为与单助手一致的分组首页和二级页，显示并编辑真实群标签，修正预设、技能、快捷消息与工作区入口；模型输入模态始终提供 Text、Image、Audio，Audio 可保存，输出仍只有 Text 与 Image。v2.5.0 的动态工具、群聊同轮上下文与开场、Skill 绑定、多 Key 和更新检测等能力继续保留。完整变化见 [CHANGELOG.md](CHANGELOG.md)。

### 2.5.1 更新要点

- **群聊设置对齐**：使用头部、基础/能力/内容工具/高级 CardGroup 首页和基础设定、提示词、记忆、成员、MCP、本地工具二级页，保留群聊已有字段和行为；记忆页可滚动，历史仍按完整用户轮次保留且默认 20 轮。
- **真实标签与编辑**：头部显示与群聊匹配的实际标签，基础设定可编辑并同步群聊标签数据。
- **内容工具直达与工作区**：预设、技能、快捷消息分别直达 Prompts、Skills、QuickMessages；工作区打开绑定弹层，并从选择列表过滤内置默认工作区，避免绑定被清空。
- **输入模态**：Text、Image、Audio 三项始终可选，与供应商、协议和密钥无关；Audio 选择可保存并在模型列表显示。FlowRow + FilterChip 在窄屏换行，选中项有对勾。输出仍只有 Text、Image。

### 2.5.0 基线

2.5.0 加入 NORMAL 动态工具发现、群聊同轮上下文与成员开场选择、Skill 绑定、用户头像图片输入、工作区预览和多格式上传、音频输入能力与绝对 token 压缩阈值，并补齐多 Key 轮换、分段计价、性能优化和无缓存更新检测。历史验证、APK 与发布记录见 [CHANGELOG.md](CHANGELOG.md) 和 [v2.5.0 发布说明](docs/releases/luzzyri-2.5.0.md)。

## 功能一览

| 区域 | 当前能力 |
|---|---|
| **聊天与角色** | 流式聊天、RP 分析与去重、排队/插话、Markdown/HTML、CharX、角色卡多选导入、用户头像图片输入、世界书、预设、分支、翻译与朗读。 |
| **子代理团队** | 子代理仅在 NORMAL 且角色系统分组开启时可用；fresh/fork、收件箱、消息、中断、模型白名单、深度/并行限制、共享任务板和持久化。 |
| **多角色群聊** | 顺序/自判断发言、每成员供应商与模型、同轮正文同步、20 轮完整用户历史、成员开场选择、群级工具/Skill/MCP/预设/工作区与作者快照。 |
| **模型与服务商** | 内置 STA1N API🍪、SSLL API、DeepSeek；OpenAI Chat/Responses、Anthropic Messages、Gemini；多 Key、每 Key 协议/并发/消费上限、供应商筛选与音频输入模态。 |
| **双模式记忆** | RP 按会话保存逐轮总结与召回，NORMAL 按角色管理 Markdown 记忆与来源证据；模型/全局自定义压缩阈值、补录、召回测试与 Weave 溢出恢复。 |
| **世界书与知识内容** | 世界书内绑定角色并管理文件/笔记/链接/目录、索引和召回；13 个 `worldbook_*` 工具、OCR、多模态嵌入与自动召回。独立知识库入口已并入世界书。 |
| **工作区与工具** | 文件浏览、真实文件预览、多格式上传、文件变更与交付卡片；7 个 Craft CLI 工具、日历、UI 脚本、位置、语义搜索、Skill 文件工具与 MCP stdio。 |
| **画图与 B 站** | `draw_image` 文生图/图生图（参考图或最近生成图），`draw_image_show` 显式嵌入正文；B 站只读视频/字幕/评论/弹幕/搜索、动态、Opus 图文、专栏与配图多模态读取。 |
| **外部文件分享** | 从其他 Android 应用分享单个或多个文件/压缩包，先暂存到私有目录；分享页可选角色与会话，已有会话追加草稿、不自动发送，新会话按角色复用同一 pending 槽位；支持泛化 MIME、失败原因与重试、按来源去重与连续分享。 |
| **上下文缓存** | 同一会话跨步骤稳定 system、工具 schema 与追加式历史；OpenAI `prompt_cache_key`/`X-Session-ID`、Claude 真实用户消息稳定断点与 `cacheWriteTokens`，解析各协议 cached tokens 并在界面显示“已缓存”。 |
| **Agent 工作状态** | 内置目标、计划与待办工具（`goal_*`、`plan_*`、`todo_*`），按会话保存；聊天底部显示摘要并打开完整面板。 |
| **外观与交互** | Luzzy 暖灰主题（浅色/深色/跟随系统）、阿里巴巴普惠体、自定义主题、品牌开屏、括号高亮、启动与手动检查更新、应用内下载校验。 |
| **数据与安全** | 私有空间存储；头像/角色卡 `protected_media` 隔离；API Key 与 Authorization 脱敏；HTML WebView 沙箱；不可信内容隔离；保留备份导入导出，Web 服务器与赞助入口已移除。 |

## 聊天与角色

LuzzyRi 支持 OpenAI Chat Completions 与 Responses、Google Gemini、Anthropic Messages 等接口。STA1N 与 SSLL 的内置配置支持按 API Key 选择协议，并可设置并发和消费限制。可接入其他符合相应协议的服务商。

导入角色卡后，可以使用角色描述、首条消息与角色卡资源。PNG 角色卡同时支持 `chara` v2 Base64 与 `ccv3` 原始 JSON，并按消息实际引用的 `<img="名称">` 按需解码角色卡资源；也可以导入 CharX 设定卡与 UI 脚本。选择 RP 记忆时，应用按角色卡导入规则提供预设与工具默认值：**RP 增强工具默认关闭**，副标题提示“仅推荐指令遵循强/参数量大的模型开启”，已有角色手动开启的状态会被保留。旧版 COT/思维链/学习模式预设统一删除并在归一化时清理。

**RP 增强内部的「RP回复去重」**默认关闭，需先开启 RP 增强后再单独启用，不注册为新的顶层工具。启用后会在生成前读取当前分支近期已接受回复的结构模式并追加短临时约束，最终正文保持真实流式输出，生成后先做低成本检测（字词、短语、完整句、句式、动作链、段落结构与已完成信息重释），仅在智能/完整模式的灰区或完整候选按需调用当前有效 RP 记忆嵌入模型确认（未显式选择时只读回退到首个可用嵌入模型）；支持智能、轻量、完整三种模式，默认阈值 0.70、最多重写 1 次，并可配置历史条数、向量调用上限与“生成后检测与重写”。重写会给出具体问题和必须保留的剧情/角色事实，失败时放行原创或选择质量更高候选；检测和重写状态在折叠思考链的「RP去重」节点中始终可见。向量缓存绑定会话、分支、消息、模型与文本 hash，只存在内存中，不写入长期记忆；记忆关闭或模型不可用时自动降级基础检测。

RP 模式提供可见的“RP分析”字段：首个请求携带 14 项分析指令并锁定只输出分析；不足 14 项时清除本次尝试并自动重试一次；分析轮剥离正文输出模式注入并保留角色卡、世界书、记忆与自定义模式注入；校验通过后的正文阶段恢复完整预设与输出转换。

鹿溪是应用提供的默认角色之一，固定绑定“鹿溪的工作区”，并固定开启助手管理、主题构建、画图工具、预设与工具管理、世界书和 B 站视频与图文等能力；其系统提示词默认留空并允许用户编辑。应用没有强制默认角色，旧内置助手 ID 只用于迁移清理。

聊天工具调用使用应用内受限工具管线：工作区文件操作、搜索、MCP、世界书知识、子代理与创作工具均受当前角色启用项和数据绑定范围控制。工具调用按发生顺序显示为可折叠活动时间线；助手管理工具会同时返回内部 key 与前端实际展示名称，模型向用户说明开关位置时可使用与设置页一致的名称。

NORMAL 记忆模式按需发现工具，RP 继续直接提供已启用工具的完整定义。用户资料开关允许在模型支持 IMAGE 时，把本地用户头像临时放在首条真实用户消息之前供模型识别；该图片不进入聊天历史。

## 记忆与世界书知识

**RP 与 NORMAL 是两套独立记忆模式。** RP 记忆按会话保存逐轮总结与可选向量，默认保留最近 20 楼、补录并发 5；NORMAL 记忆按角色保存 Markdown 记忆及其来源证据。启用嵌入模型后可进行相似度召回；没有可用的嵌入模型时不会把记忆标记为已向量化。RP 与 NORMAL 的召回、整理、补录与清空按模式隔离。

世界书知识内容与角色记忆分开存储。2.4.1 起原知识库能力并入世界书：前端不再有独立知识库入口，知识内容保存在对应世界书的「知识内容」分区中，权限来自 `assistant.lorebookIds`，工具只保留 `worldbook_*` 一套。索引任务由 WorkManager 在后台执行：整轮索引成功后才切换到新一代索引，失败时保留先前可用的索引；单个条目失败不会阻塞其它条目；中断任务在重启或下次启动时自动恢复并标记。支持纯向量余弦召回，可按世界书设置 Top K 与相似度阈值，并在每轮最终正文请求尾部自动注入相关片段（RP 分析阶段不注入）。

文档与文档型办公文件解析后按文本分块建立索引；图片在无 Gemini 多模态嵌入时通过本地 ML Kit OCR 回退；选用 Gemini Developer API 的 `gemini-embedding-2` 时，PDF 页面与图片会以多模态分片建立视觉向量。嵌入模型绑定会在保存与索引前校验：失效时给出明确原因、列出可用模型并自动预选回退；模型变化会升级为整库重建，避免混用不同向量空间。知识库单文件导入上限为 50 MiB。

世界书知识工具覆盖完整生命周期：`worldbook_search`、`worldbook_recall_test`、`worldbook_read`、`worldbook_knowledge_list`、`worldbook_note_add`、`worldbook_note_edit`、`worldbook_item_delete`、`worldbook_rebuild`、`worldbook_import_file`、`worldbook_job_status`、`worldbook_item_chunks`、`worldbook_retry`、`worldbook_manage`。所有工具按角色当前世界书绑定实时校验；召回测试会显示真实诊断，不会把“没有嵌入模型”误报成“阈值以上没有命中”。旧知识库迁移后，其嵌入模型若已失效会自动回退到记忆设置模型并触发重建。

## 工作区、工具与创作

- **工作区**：支持工作目录管理、文件浏览/预览/分享、终端与工作目录选择；鹿溪固定绑定“鹿溪的工作区”且界面不可改绑。工作区工具与聊天文件操作受工作区边界与角色开关约束。
- **聊天文件选择器**：聊天更多抽屉只保留“浏览工作区文件”；文件行可打开真实内容预览，支持常见文档、图片、音视频与安全归档预览。可多选不同格式上传，保留 MIME 和原文件名，模型可查看并通过 `/upload` 工作区工具读取。
- **文件卡片**：工作区写入/编辑使用文件变更卡片；`present_file`、字幕导出等交付统一聚合为“已交付 N 个文件”大方框卡片（折叠/展开、预览、保存、分享），不再在消息底部堆叠绿色小气泡。
- **Craft 离线创作**：提供 GridCraft（表格）、WordCraft（文档）、PdfCraft（PDF）、DeckCraft（演示）、PhotoCraft（图片）、FilmCraft（视频）与 SoundCraft（音频）7 个工具；安装到应用私有目录并只读挂载，升级失败回滚；默认关闭、按角色手动启用。
- **PhotoCraft 统一入口**：2.4.0 起与其他 Craft 工具共用清单安装、升级、状态卡片与 CLI 执行，不再有专属桌面后端目录配置；保留 `info`、`convert`、`run`、`batch` 及只读适配命令。
- **技能与 MCP**：绑定 Skill 与启用开关分开管理；关闭后仍可从角色扩展分组重新启用，解绑后清除启用关系。技能页缓存可用目录并显示首载 loading。完整内置 `luzzy-distill-skill` 2.1.0 默认绑定鹿溪。MCP 支持 HTTP/SSE 与本地 stdio 子进程，stdio 由用户在设置 → MCP 手动配置，模型侧仅可 `dry_run` 预览。
- **系统工具**：位置获取默认关闭、授权后按需读取 GPS（兼容 Android 8–10 与 11+）；语义搜索按角色记忆模式复用 NORMAL 角色嵌入模型或 RP 记忆嵌入模型；图生图、日历删除恢复、UI 脚本管理与技能管理按角色开关。
- **Agent 工作状态**：目标、计划、待办工具按会话保存在应用私有 `agent-work/`，聊天底部显示当前摘要并可打开完整面板。
- **子代理与任务板**：只有 NORMAL 角色在系统分组开启子代理工具后才能派遣、收件箱等待、发消息、中断和访问任务板；鹿溪默认开启，RP 不注册工具也不消费 inbox。设置页支持供应商筛选、深度、活跃上限、默认模型与模型白名单。
- **多角色群聊**：群聊成员按顺序同步同轮正文并保留完整用户轮次历史；新会话有开场时由用户选成员开场。支持独立成员模型与明确的成员模型选择、群级工具/Skill/预设/工作区、取消/恢复/重生成、作者快照及列表直接删除。

## 画图与 B 站

**画图**使用默认模型页配置的兼容图像模型。`draw_image` 支持文生图与图生图：可传 `reference_images`（最多 4 张）或 `reference_source=conversation_latest_user|latest_generated`。它只生成并保存图片，返回 `image_id`、路径、MIME 与体积，不自动嵌入回复；模型随后调用 `draw_image_show`（可附带替代文本与图注）后，图片才作为助手回复正文内容展示，支持预览、打开、保存与分享。旧消息中的 `draw_image` 仍保留自动内嵌兼容。

**B 站工具**均为只读：支持视频信息、WBI 播放器接口字幕（登录后使用内置 WebView 登录并自动保存最小 Cookie）、评论、弹幕、搜索，以及 2.0.0 新增的动态、Opus 图文与专栏读取工具 `bilibili_dynamic_get`。该工具支持动态 ID、`t.bilibili.com`、`opus`、`read/cv` 与 `b23.tv` 短链，返回正文、转发原动态、话题、互动统计与配图元数据；`include_images=true` 时下载并缩放前若干张配图作为多模态内容提供给模型。正文、图注、评论、字幕等外部内容均按不可信输入处理。

## 音频输入与上下文压缩

模型输入模态始终可选择文字、图片和音频，Audio 可保存并持久化，且不按供应商、协议或密钥隐藏选择项。实际音频请求仍依模型目录能力与供应商协议启用；GPT-6.3 Astra 使用 OpenAI Responses 原生音频输入，Claude 不支持时保持明确的不可用提示。模型输出模态仅有文字和图片。用户上传音频经文件编码器识别格式和 MIME，再通过支持该模态的 provider 序列化。

压缩阈值以 token 数配置。有效值优先取模型单独设置，再取全局自定义阈值，然后回退兼容旧比例与 `0.8`。该阈值用于自动摘要、工具调用中途压缩与 NORMAL Weave；RP 保持自身逐轮摘要，不运行这套压缩。

## 下载

当前发布包名为 `LuzzyRi-2.5.1.apk`，versionCode 为 `208`，已发布于 [GitHub Releases v2.5.1](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.5.1)。最终通用 Debug APK 为 155,827,065 bytes，SHA-256 为 `54de5ff2f8c2b659f51955ac25351c255cf1ea26c3f7802c4d51e10c4ff7350b`。

验证命令为 `:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug --no-daemon --no-configuration-cache --rerun-tasks --console=plain`，退出码 0，用时 4 分 27 秒（267.85 秒，299 tasks executed）。共 2,287 项（app 1,848、ai 439），2,286 通过、0 失败、0 errors、1 个可选真实归档测试因 `DEEPSEEK_IMPORT_TEST_ARCHIVE` 未设置而 skip。aapt2 核对 package `com.luzzymeow.luzzyrp.rikkahub.debug`、versionCode 208、versionName 2.5.1、minSdk 26、targetSdk 37、debuggable 和 arm64-v8a/x86_64。

最终 APK（54DE…350B，155,827,065 bytes）在 Android 15 / API 35 en-US 模拟器上覆盖安装 2.2 秒且保留数据，冷启动 COLD 3356 ms，更新检查 releases GET 200 且无弹窗；logcat FATAL/ANR/crash 均为 0，pid 4265 未变化。最终构建上确认群聊头部只显示真实标签 QA Tag 与成员摘要，Workspace 卡保留绑定 QA V251 Workspace，单助手首页与群聊聊天页正常；Tools、Presets、Agent Skills（luzzy-distill-skill v2.1.0）和 Quick Messages 四入口均进入预期页面。最终 APK 未重跑标签编辑、工作区选择弹层过滤操作、记忆页滚动、成员页/删除弹窗和模态选项交互。中间候选（7157…9888，155,827,145 bytes）验证这些群聊设置/模态场景，但四入口整体错位；修复前基线（2FFA…A1222，155,824,917 bytes）验证 Audio 保存持久化、输出模态和控件布局等，相关结论均不归到最终 APK。中间候选导航错位已在最终构建修复并复测。真实模型/音频请求、成员增删排序、中文/大字体/主题/横屏小屏及实际删除等仍未覆盖，详见 [v2.5.1 发布说明](docs/releases/luzzyri-2.5.1.md)。v2.5.0 历史发布与验证记录仍见 [v2.5.0 发布说明](docs/releases/luzzyri-2.5.0.md)。

## 数据、导入与安全

- 数据默认保存在本机应用私有空间（Room 数据库、DataStore 与应用私有文件）；API Key、Authorization 在日志/错误中脱敏，Cookie 不进入日志、工具输出、异常或 UI。
- 用户头像、角色头像/背景、角色图片与角色卡图片保存在 `files/protected_media/`，不进入文件管理托管列表，清理上传文件或会话不会误删；更换头像只保留当前图片。旧版 `upload/` 中的相关图片在启动时幂等迁移并重写引用。
- 备份页保留本地备份导入/导出与 Chatbox、Cherry Studio、DeepSeek 导入；已移除「快速入门」「赞助」、Web 服务器设置和「关于 → 分享」入口。关于页提供手动检查更新。删除角色时勾选「一并删除」会清理仅属于该角色的世界书与 UI 脚本，共享资源保留。
- 数据库 v48 手写迁移：46→47 删除已下线本地笔记表，47→48 新增 `group_chat_run` 并扩展子代理运行字段；既有会话、角色、世界书、知识内容与设置覆盖安装兼容。LuzzyRi 不注册 `migration` 快照 Provider，也不自动回写或读取 LuzzyRP 的 Key。
- HTML 面板由独立 WebView 渲染并禁用网络、文件/内容访问，清洗脚本、内联事件与危险 URL；字体由本地资源提供，不放开沙箱。
- 应用包含的 Firebase 配置文件为非机密占位，分析与崩溃采集默认关闭；不保留隐藏 Debug/Extensions 页面或测试专用界面。

## 界面预览

<p align="center">
  <img src="docs/readme/screenshot-home.png" alt="LuzzyRi 聊天首页" width="100%">
</p>

<p align="center">
  <img src="docs/readme/icon.png" alt="LuzzyRi 应用图标" width="112">
</p>

<p align="center">
  <img src="docs/readme/theme-warm-gray.png" alt="LuzzyRi 暖灰主题" width="48%">
  <img src="docs/readme/theme-warm-gray-dark.png" alt="LuzzyRi 暖灰暗色主题" width="48%">
</p>

<p align="center"><sub>暖灰浅色与暖灰深色主题</sub></p>

<p align="center">
  <img src="docs/readme/architecture.svg" alt="LuzzyRi 产品功能与数据流示意图" width="100%">
</p>

<p align="center"><sub>产品与数据流示意图（非应用界面截图）</sub></p>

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
| `workspace/`、`terminal/` | 工作区与终端能力 |
| `docs/` | 项目文档、工具协议与 README 视觉素材 |
| `CHANGELOG.md` | 版本更新日志与首版本功能清单 |

## 许可与致谢

LuzzyRi 以 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE) 授权。项目基于 RikkaHub 上游并包含 LuzzyRi 定制；上游代码与第三方组件保留其各自原始许可与署名。感谢上游项目与所有开源依赖的作者。
