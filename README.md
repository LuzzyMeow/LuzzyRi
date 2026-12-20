<h1 align="center">LuzzyRi</h1>

<p align="center">
  <strong>Android 上的 AI 聊天、角色工作空间与个人知识库</strong><br>
  把多家模型、角色卡、双模式记忆、独立知识库、本地 Markdown 笔记与可扩展工具放在同一处。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-2.4.0-566b76?style=for-the-badge" alt="版本 2.4.0">
  <img src="https://img.shields.io/badge/build-205-788d85?style=for-the-badge" alt="构建 205">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0 及以上">
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/license-AGPL--3.0-477e9b?style=for-the-badge" alt="AGPL-3.0">
</p>

<p align="center">
  <a href="#功能一览">功能一览</a> ·
  <a href="#聊天与角色">聊天与角色</a> ·
  <a href="#记忆与知识库">记忆与知识库</a> ·
  <a href="#markdown-笔记">Markdown 笔记</a> ·
  <a href="#工作区工具与创作">工作区与创作</a> ·
  <a href="#画图与-b-站">画图与 B 站</a> ·
  <a href="#下载">下载</a> ·
  <a href="CHANGELOG.md">更新日志</a>
</p>

---

## LuzzyRi 2.4.0 · 子代理成队，笔记成书

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。你可以连接兼容服务商进行聊天，导入角色卡，分别管理 RP 会话记忆与普通角色记忆，在独立知识库中整理和检索资料，用本地 Markdown 笔记记录想法，并通过工作区、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.4.0（构建 205）完成 19 项常规更新**：新增子代理派遣、多 Agent 群聊与共享任务板，均为完整前后端能力；笔记前后端对齐 Antheia-MD 并适配手机，提供块级所见即所得编辑、可直接输入的表格网格，统一提示块、图片、公式、Mermaid 与编辑/源码/分栏/阅读模式；技能清单升级并内置完整 `luzzy-distill-skill`，绑定鹿溪默认启用；补齐图生图、位置获取、语义搜索、MCP stdio、角色级联清理、译文角色卡图片、发送模式与 PhotoCraft 统一 Craft CLI，同时收紧 Agent Loop、KV 缓存与 RTK/上下文压缩。2.3.0 的日历删除/恢复、译文 HTML、UI 脚本管理、启动更新与 PhotoCraft 全部保留，完整版本变化见 [CHANGELOG.md](CHANGELOG.md)。

### 2.4.0 更新要点

- **子代理团队**：`spawn_agent` / `wait_agent` / `send_message` / `interrupt_agent` 与共享任务板（CAS、依赖 DAG、写入范围提示），聊天页含团队摘要条、成员、群聊与任务看板。
- **Antheia 笔记**：暖纸/深灰双主题令牌、H1–H6 层级与分割线、提示块、可点任务、右对齐表格横向滚动与复制/CSV、块级所见即所得编辑、单元格表格网格、图片预览、公式、Mermaid 与手机分栏策略。
- **技能与工具升级**：技能 catalog、多层元数据编辑、内容寻址历史、完整内置 `luzzy-distill-skill` 2.1.0；新增图生图、位置获取（系统分组默认关闭）、`semantic_search`（严格绑定记忆嵌入模型）。
- **Agent Loop / KV / RTK**：工具批次边界、单步 32/本轮 128 调用预算、中断工具恢复、Claude 真实用户缓存断点与 `cacheWriteTokens`、RTK 有损压缩必须落盘、32 KiB 模型工具输出预算与 Weave 阈值修复。
- **体验与设置**：新增「排队发送 / 插话发送」开关；请求日志默认开启并持久化；主题多列网格；删除快速入门与赞助页；更新 B 站/知识库副标题；空白 MCP 可删并支持 stdio。
- **媒体与安全**：头像/角色卡图片迁入受保护媒体目录，不受文件清理影响；删除角色真正级联清理独占世界书/UI 模板；译文正确显示角色卡图片正则；PhotoCraft 与其他 Craft 统一走清单 CLI。

## 功能一览

| 区域 | 当前能力 |
|---|---|
| **聊天与角色** | 流式聊天、RP 分析、RP 增强内部的 RP 回复去重、排队/插话发送、思考与工具调用时间线、Markdown/代码块/表格/HTML 面板、译文 HTML 保真与角色卡图片正则、CharX 设定卡与条件宏、角色卡 v2 / CharX 导入、世界书、预设、对话分支、消息编辑/重试/朗读/翻译。 |
| **子代理团队** | `spawn_agent` 派遣、等待、点对点/广播消息、中断；成员列表、可选目标的群聊与共享任务板（编辑/依赖/负责人/认领/完成/重开/删除），删除会话时回收团队，完整前后端与持久化。 |
| **模型与服务商** | 内置 STA1N API🍪、SSLL API、DeepSeek；支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 等协议；多 API Key、每 Key 协议/并发/消费上限、拖拽轮换与本机消费估算；自定义供应商与默认模型跟随。 |
| **双模式记忆** | RP 按会话保存逐轮总结与召回，NORMAL 按角色管理 Markdown 记忆与来源证据；整理、补录、召回测试、记忆引用角标与压缩记忆展开；Weave 分条统计与溢出恢复。 |
| **独立知识库** | 文档/PDF/图片 OCR 与多模态嵌入、后台代次索引、崩溃恢复、失败重试与库级诊断；`kb_import_file`、`kb_job_status`、`kb_item_chunks`、`kb_retry`、`kb_library_manage` 等 13 个知识库工具；嵌入模型校验/回退/自动预选。 |
| **本地 Markdown 笔记** | Antheia-MD 风格阅读与块级所见即所得编辑：当前块源码、其余实时排版；提示块、可点任务、表格横滚与单元格网格编辑/复制/CSV、图片预览、公式、Mermaid、折叠详情；目录、标签、全文搜索、双链、附件、撤销重做、修订与回收站；支持文件/文件夹导入与 ZIP 备份。 |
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

鹿溪是应用提供的默认角色之一，固定绑定“鹿溪的工作区”，并固定开启助手管理、主题构建、画图工具、预设与工具管理、知识库和 B 站视频与图文等能力；其系统提示词默认留空并允许用户编辑。应用没有强制默认角色，旧内置助手 ID 只用于迁移清理。

聊天工具调用使用应用内受限工具管线：工作区文件操作、搜索、MCP、知识库与创作工具均受当前角色启用项和数据绑定范围控制。工具调用按发生顺序显示为可折叠活动时间线；助手管理工具会同时返回内部 key 与前端实际展示名称，模型向用户说明开关位置时可使用与设置页一致的名称。

## 记忆与知识库

**RP 与 NORMAL 是两套独立记忆模式。** RP 记忆按会话保存逐轮总结与可选向量，默认保留最近 20 楼、补录并发 5；NORMAL 记忆按角色保存 Markdown 记忆及其来源证据。启用嵌入模型后可进行相似度召回；没有可用的嵌入模型时不会把记忆标记为已向量化。RP 与 NORMAL 的召回、整理、补录与清空按模式隔离。

知识库与角色记忆分开存储。索引任务由 WorkManager 在后台执行：整轮索引成功后才切换到新一代索引，失败时保留先前可用的索引；单个条目失败不会阻塞其它条目；中断任务在重启或下次启动时自动恢复并标记。知识库支持纯向量余弦召回，可设置 Top K 和相似度阈值；不宣称关键词/混合检索或自动注入每轮聊天。

文档与文档型办公文件解析后按文本分块建立索引；图片在无 Gemini 多模态嵌入时通过本地 ML Kit OCR 回退；选用 Gemini Developer API 的 `gemini-embedding-2` 时，PDF 页面与图片会以多模态分片建立视觉向量。嵌入模型绑定会在保存与索引前校验：失效时给出明确原因、列出可用模型并自动预选回退；模型变化会升级为整库重建，避免混用不同向量空间。知识库单文件导入上限为 50 MiB。

知识库工具覆盖完整生命周期：`kb_list`、`kb_read`、`kb_search`、`kb_recall_test`、`kb_note_add`、`kb_note_edit`、`kb_item_delete`、`kb_rebuild`、`kb_import_file`、`kb_job_status`、`kb_item_chunks`、`kb_retry`、`kb_library_manage`。所有 `kb_*` 工具按角色当前绑定实时校验；召回测试会显示真实诊断，不会把“没有嵌入模型”误报成“阈值以上没有命中”。

## Markdown 笔记

笔记保存在应用本地数据库与私有附件目录中，不要求联网。阅读与预览对齐 Antheia-MD 的排版和配色：16sp/24sp 正文、736dp 版心、H1/H2 分割线、五类提示块、可点击任务框、圆角表头与横向滚动、列对齐与长文本换行、代码高亮/复制、公式、260dp 自适应 Mermaid、折叠详情以及等比图片预览/加载失败提示。编辑页采用块级所见即所得：当前块显示 Markdown 源码并聚焦，其余块实时排版；表格进入可直接输入的单元格网格，支持 Tab 切换、增删行列，阅读态可复制或导出 CSV。编辑器还支持标签、目录管理、全文子串搜索、`[[双链]]`、反向链接、附件、撤销/重做、修订恢复和回收站；手机提供编辑/源码/阅读切换，宽屏（≥720dp 且高 ≥480dp）可开启分栏。支持 Markdown 文件或文件夹导入，并可通过 ZIP 备份导出和恢复笔记。

笔记与知识库保持独立。将笔记导入知识库会创建知识库副本，之后由知识库自己的索引任务处理；本地笔记的后续修改不会自动同步到该副本。

## 工作区、工具与创作

- **工作区**：支持工作目录管理、文件浏览/预览/分享、终端与工作目录选择；鹿溪固定绑定“鹿溪的工作区”且界面不可改绑。工作区工具与聊天文件操作受工作区边界与角色开关约束。
- **聊天文件选择器**：聊天“+”抽屉默认只显示一行“浏览工作区文件 · 共 N 项 · /workspace”；点击进入二级面板，可逐层浏览目录、按文件名搜索、按类型筛选、切换隐藏点文件、多选后添加至对话或直接添加单个文件。
- **文件卡片**：工作区写入/编辑使用文件变更卡片；`present_file`、字幕导出等交付统一聚合为“已交付 N 个文件”大方框卡片（折叠/展开、预览、保存、分享），不再在消息底部堆叠绿色小气泡。
- **Craft 离线创作**：提供 GridCraft（表格）、WordCraft（文档）、PdfCraft（PDF）、DeckCraft（演示）、PhotoCraft（图片）、FilmCraft（视频）与 SoundCraft（音频）7 个工具；安装到应用私有目录并只读挂载，升级失败回滚；默认关闭、按角色手动启用。
- **PhotoCraft 统一入口**：2.4.0 起与其他 Craft 工具共用清单安装、升级、状态卡片与 CLI 执行，不再有专属桌面后端目录配置；保留 `info`、`convert`、`run`、`batch` 及只读适配命令。
- **技能与 MCP**：技能包支持多层 metadata 编辑、catalog、内容寻址历史与分页文件工具；完整内置 `luzzy-distill-skill` 2.1.0 并默认绑定鹿溪，ZIP 导入优先根 `SKILL.md` 不拆散嵌套资料。MCP 支持 HTTP/SSE 与本地 stdio 子进程，空白配置也可删除；stdio 由用户在设置 → MCP 手动配置，模型侧仅可 `dry_run` 预览以防启动任意本地进程。
- **系统工具**：位置获取默认关闭、授权后按需读取 GPS（兼容 Android 8–10 与 11+）；语义搜索按角色记忆模式复用 NORMAL 角色嵌入模型或 RP 记忆嵌入模型；图生图、日历删除恢复、UI 脚本管理与技能管理按角色开关。
- **Agent 工作状态**：目标、计划、待办工具按会话保存在应用私有 `agent-work/`，聊天底部显示当前摘要并可打开完整面板。
- **子代理团队**：主代理可派遣、等待、向子代理发送消息或中断；子代理可访问共享任务板并参与群聊；聊天底部团队摘要条提供成员、群聊与任务板完整面板。

## 画图与 B 站

**画图**使用默认模型页配置的兼容图像模型。`draw_image` 支持文生图与图生图：可传 `reference_images`（最多 4 张）或 `reference_source=conversation_latest_user|latest_generated`。它只生成并保存图片，返回 `image_id`、路径、MIME 与体积，不自动嵌入回复；模型随后调用 `draw_image_show`（可附带替代文本与图注）后，图片才作为助手回复正文内容展示，支持预览、打开、保存与分享。旧消息中的 `draw_image` 仍保留自动内嵌兼容。

**B 站工具**均为只读：支持视频信息、WBI 播放器接口字幕（登录后使用内置 WebView 登录并自动保存最小 Cookie）、评论、弹幕、搜索，以及 2.0.0 新增的动态、Opus 图文与专栏读取工具 `bilibili_dynamic_get`。该工具支持动态 ID、`t.bilibili.com`、`opus`、`read/cv` 与 `b23.tv` 短链，返回正文、转发原动态、话题、互动统计与配图元数据；`include_images=true` 时下载并缩放前若干张配图作为多模态内容提供给模型。正文、图注、评论、字幕等外部内容均按不可信输入处理。

## 数据、导入与安全

- 数据默认保存在本机应用私有空间（Room 数据库、DataStore 与应用私有文件）；API Key、Authorization 在日志/错误中脱敏，Cookie 不进入日志、工具输出、异常或 UI。
- 用户头像、角色头像/背景、角色图片与角色卡图片保存在 `files/protected_media/`，不进入文件管理托管列表，清理上传文件或会话不会误删；更换头像只保留当前图片。旧版 `upload/` 中的相关图片在启动时幂等迁移并重写引用。
- 备份页保留本地备份导入/导出与 Chatbox、Cherry Studio、DeepSeek 导入；设置页已移除「快速入门」与「赞助」入口及相关页面。删除角色时勾选「一并删除」会清理仅属于该角色的世界书与 UI 脚本，共享资源保持不动。
- 数据库 v46 手写迁移仅新增子代理团队表组，既有笔记、知识库、会话与设置覆盖安装兼容；LuzzyRi 不注册 `migration` 快照 Provider，也不自动回写或读取 LuzzyRP 的 Key。
- HTML 面板由独立 WebView 渲染并禁用网络、文件/内容访问，清洗脚本、内联事件与危险 URL；字体由本地资源提供，不放开沙箱。
- 应用包含的 Firebase 配置文件为非机密占位，分析与崩溃采集默认关闭；不保留隐藏 Debug/Extensions 页面或测试专用界面。

## 界面预览

<p align="center">
  <img src="docs/readme/icon.png" alt="LuzzyRi 应用图标" width="112">
</p>

<p align="center">
  <img src="docs/readme/theme-warm-gray.png" alt="暖灰浅色主题" width="240">
  <img src="docs/readme/theme-warm-gray-dark.png" alt="暖灰深色主题" width="240">
  <img src="docs/readme/notes-preview.png" alt="Markdown 笔记预览" width="240">
</p>

<p align="center"><sub>暖灰浅色、暖灰深色与 Markdown 笔记预览</sub></p>

<p align="center">
  <img src="docs/readme/architecture.svg" alt="LuzzyRi 产品功能与数据流示意图" width="100%">
</p>

<p align="center"><sub>产品与数据流示意图（非应用界面截图）</sub></p>

## 下载

当前版本为 **2.4.0，versionCode 205**，提供 Android Debug APK（包名 `com.luzzymeow.luzzyrp.rikkahub`，调试包后缀 `.debug`）。本地产物位于 `app/build/outputs/apk/github/debug/app-github-universal-debug.apk`。

- APK 大小：159,621,565 字节（约 152.2 MiB / 159.6 MB，包含内置 48 MB 的技能包）
- SHA-256：`D4F93721B4F5BD77FDE583C491BBE239E9AB50C7886478E42D981B69E5ECB2EB`

最终验证：`:ai:testDebugUnitTest` 382 项、`:app:testGithubDebugUnitTest` 1,610 项，合计 1,992 项，0 失败、1 项既有跳过；`:app:assembleGithubDebug` 成功，`aapt2` 核对 versionCode 205 / versionName 2.4.0、native-code `arm64-v8a` `x86_64`。模拟器实测记录见 [CHANGELOG.md](CHANGELOG.md)。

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
| `app/` | Android 应用界面、聊天、角色、记忆、知识库、笔记、工作区与本地工具 |
| `ai/` | 模型接口与 AI 调用逻辑 |
| `document/`、`search/`、`speech/`、`mediagen/` | 文档解析、搜索、语音与媒体能力模块 |
| `workspace/`、`terminal/`、`web/` | 工作区、终端与 Web 能力 |
| `docs/` | 项目文档、工具协议与 README 视觉素材 |
| `CHANGELOG.md` | 版本更新日志与首版本功能清单 |

## 许可与致谢

LuzzyRi 以 [GNU Affero General Public License v3.0](LICENSE) 授权。项目基于 RikkaHub 上游并包含 LuzzyRi 定制。感谢上游项目与所有开源依赖的作者。
