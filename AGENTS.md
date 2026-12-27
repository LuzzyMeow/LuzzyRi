# LuzzyRi 工程约束

> 工作区 `D:\.Luzzy\LuzzyRi`；临时文件放 `D:\.Luzzy\Temp\<任务子目录>`。只保留现行约束与资料索引，逐版本变更查 `CHANGELOG.md` 与 Git。字节预算：UTF-8 ≤ 32768 bytes，新细节写 `docs/`；改动后以 `(Get-Item AGENTS.md).Length` 实测并留余量，release 工作流打 tag 时校验。`documents/rikkahub/` 为只读上游基线。

## 项目、构建与发布

- 基于 RikkaHub `c08d720036857445038249220a9168009e3160a0` 的 Compose Android 应用。applicationId `com.luzzymeow.luzzyrp.rikkahub`（debug 加 `.debug`）；compileSdk 37.2 / minSdk 26 / targetSdk 37；JDK 21、Gradle 9.6.0、AGP 9.4.0、Kotlin 2.4.21；版本真值见 `app/build.gradle.kts`。
- 只构建 `:app:assembleGithubDebug`，禁 release/AAB。JDK `D:\.Luzzy\Tool\Java\jdk-21`、SDK `D:\.Luzzy\Tool\Android\Sdk`、Gradle home `D:\.Luzzy\Tool\Gradle`；`app/google-services.json` 是非机密占位（已跟踪，供 CI），不得放真实凭据。release workflow 用 `v<versionName>` tag，资产 `LuzzyRi-<versionName>.apk`。构建前设 `JAVA_HOME`、`GRADLE_USER_HOME` 上两路径，再运行 `.\gradlew.bat :app:assembleGithubDebug --no-daemon --no-configuration-cache`。
- 产物只保留 `app/build/outputs/apk/github/debug/app-github-universal-debug.apk`；assemble 会另生成 ABI split APK 与 `output-metadata.json`，发布前移出，只上传 universal。获授权后桌面与 Release 命名 `LuzzyRi-<versionName>.apk`。改版本号禁用 configuration cache 重建并用 `aapt2` 核对。Debug 不得含隐藏调试页、入口或测试专用界面。
- 不提交 APK、`build/`、`.gradle/`、`.kotlin/`、`local.properties`、生成静态资源或密钥；`documents/rikkahub/` 为忽略的只读上游克隆。
- 设备验收默认只用 `medium_phone` Android 35 x86_64（`emulator-5554`），先 `adb devices -l`；真机需当轮授权。禁止对 Pico/VR 设备执行 ADB（含 `PA921BMGL3190210G`）。覆盖安装 `adb install -r` 保留数据，动数据先备份。不可用/未运行标 `NOT_RUN`，编译通过不等于设备验证。
- 发布门禁：版本更新须同步 `CHANGELOG.md`、`README.md` 与 Release 草稿；发布前向 owner 汇报并等明确许可。Release 用图文格式并附 `LuzzyRi-<versionName>.apk`，正文单独保留 `versionCode: <n>`、`SHA-256: <hex>` 与 `Signer-SHA-256: <hex>` 行，图片只引用本仓库 `releases/download/` 资产；发布后用旧版核对更新检测、弹窗与 APK 校验。README 自主撰写并用 `docs/readme/` 素材。
- APK 签名真值：正式包固定用 `C:\Users\Administrator\.android\debug.keystore`（alias `androiddebugkey`，SDK 默认口令）签出；证书 SHA-256 `81407602512c9087a85962ba400b581255e8168abdeaf485f711fc0104dd10a1`、SHA-1 `51cf0e16e7a1aeff653b29ba1e7e53ade7225377`。指纹不符禁止上传，否则旧版不能覆盖安装。CI（ubuntu-latest）无此密钥、生成的是临时 debug 证书，只能作候选，严禁直接发 Release。上传前后用 `apksigner verify --print-certs` 核对，并在 `emulator-5554` 对旧版 `adb install -r` 验数据保留；keystore 不入库。
- 协作：主代理拆分并行任务并确保子代理写入范围不冲突，各用独立任务临时目录；最终验收须 Sol 与 DeepSeek 两个独立子代理并行只读验收同一目标，验收期间不并行修复，由主代理汇总裁决并统一修复。
- 已移除且不得恢复：本地大模型推理/下载/JNI；专属媒体设置与创建页；流光吐字（`luminaStreamingEnabled` 仅兼容）；隐藏 Debug/Extensions 页；本地 Markdown 笔记与 `note_*` 表；独立知识库入口；Web 服务器服务/路由/权限/入口/文案及 baseline 符号；关于页分享；快速入门与赞助（`QuickStart`/`SettingDonate`/`Sponsor*`）；旧 COT/Learning Mode/思维链预设；RP 增强与 RP 回复去重（`rp_enhanced`/`rp_dedup`）；技能页手动新增与 GitHub/文件导入入口、origin 分组标签。`knowledge_note` 属世界书知识内容表。

## 界面、附件与媒体

- 开屏：暖灰底避免紫色闪屏；品牌动画约 1.65s 后组合路由，首页首帧后 420ms 扩散退场；同进程重建直接进内容；进程死亡恢复只画轻量首帧，就绪后 420ms 淡出。
- 唯一内置主题为暖灰（普通/暗色/跟随系统），保留阿里巴巴普惠体；主题预设与自定义主题可实时编辑应用。中文 UI 称“角色”而非“助手”（内部字段除外）；`RikkaHub` 仅用于外部来源说明；官方 `me.rerere.rikkahub*` 属 RikkaHub，LuzzyRi 为 `com.luzzymeow.luzzyrp.rikkahub*`。
- DEFAULT_ASSISTANTS 为空，旧内置 ID 仅清理；无角色时返回不落盘临时 Assistant。鹿溪固定绑定“鹿溪的工作区”不可改绑，聊天“+”与角色设置只显示名称与锁定标记、点按不弹选择；withBuiltInDefaults 总是写回 DefaultAssistant.workspaceUuid，旧 null 由 effectiveWorkspaceId() 兜回。鹿溪预设/世界书锁定，系统提示词默认留空可编辑，固定开启助手管理、主题构建、画图、预设与工具管理、世界书；预设/工具管理只作用于调用角色自身绑定；defaults() 与 applyFixed() 必须一致。输入框用系统默认 IME。
- 聊天菜单含角色记忆与高亮设置；“+”抽屉无网络搜索入口（开关在角色工具页）。普通记忆文件列表显示正文前三条可见内容，不显 [stated] 与列表标记；流式消息普通文本渲染。用户头像注入默认关闭，仅本地 file:// 头像、真实 USER 与 IMAGE 模型同时满足时，在首个真实 USER 前附加合成 USER 图片消息，不写历史或 system；单角色设置按模型 IMAGE 能力禁用开关并提示。聊天底部显示目标、计划、待办、子代理团队与群聊运行摘要。
- 已启用的工具不要求逐次审批，AgentLoop 自动执行待审批调用；`ask_user` 仍等待用户。`present_file` 保留能力但工具行不显示，文档输出进统一交付大卡片；工作区写入/编辑仍显示文件变更卡片。
- 工作区文件：聊天更多抽屉只保留“浏览工作区文件”。浏览器支持面包屑、搜索、筛选、隐藏点文件、多选加入或逐行直发，并可打开实际文件预览；ZIP/TAR/GZIP 做有界安全清单与文本预览，其它归档给安全提示。多格式上传不按扩展名白名单拒绝，保留 MIME 与原文件名供模型经 `/upload` 读取；加入工作区时复制到私有上传目录。`present_file` 与字幕等交付聚合为文件卡。
- 外部分享：ACTION_SEND/ACTION_SEND_MULTIPLE、EXTRA_STREAM、ClipData、Intent.data 由 ShareHandlerPage 流式复制到 files/upload/，空 MIME 按文件名推断。分享页同时选角色与会话：已有会话把文本与文件追加到输入草稿不自动发送；新会话按角色复用同一 pending conversationId，首次真正发送才落库，只提交未提交增量。草稿存 chat_text_drafts 按 sourceKey/URL 去重；ON_RESUME 调 syncDraftFromStore，删会话或发送后清理草稿及未引用上传文件。删角色同步清理 pending 草稿；发送前校验归属，非空草稿且角色已删须报错；跨角色/会话不得混挂附件。
- 附件经 `DocumentAttachmentReader`：文本 512 KiB / 60k 字符；PDF/DOCX/PPTX/XLSX/EPUB 校验容器与大小（单文档 64 MiB）；ZIP/TAR/GZIP 只做有界清单与文本预览（4096 项、列 100 项、解压 256 MiB、单条目 128 MiB、预览 8 项/32 KiB/4k），绝对路径、`..` 穿越、嵌套包、异常压缩比只列出不读取。二进制原始字节不进 prompt，其余提示模型用工作区工具按需读取。`DocumentAsPromptTransformer` 管总预算（单附件 60k、总量 120k 字符）并去重。
- 绘图：`draw_image` 只生成并返回 `image_id/path`，须调 `draw_image_show` 后才展示为正文媒体（支持 alt/caption），旧消息兼容内嵌。支持 `reference_images`（最多 4 张）与 `reference_source=conversation_latest_user|latest_generated`；生成图 `displayName` 必须带会话归属 `drawing_owner_<conversation>.<ext>` 并同步 `ensure managed_files`，只能访问当前会话生成图。模型用默认模型页的兼容图像模型。`show_image` 是系统工具、不进角色工具列表，结果提升到正文区；含 HTML 的消息先按 HTML 段切分，只对 HTML 外 Markdown 转图。
- 本地工具展示名与 `LocalToolCatalog` 同源；助手管理工具同时返回 `local_tools`（兼容）与 `local_tools_resolved`/`available_local_tools`（含未启用项）。
- B站视频与图文：bilibili_video（默认关闭，鹿溪可手动开）与 bilibili_dynamic_get，只读 GET，无写操作。字幕需应用内 B站 WebView 登录并自动保存 Cookie；先 WBI 签名、失败回退普通版；空轨道才返回无字幕，未登录 LOGIN_REQUIRED，权限/风控/异常 READ_FAILED；有轨道返回语言、类型与文本，可导出 .srt/.vtt。Cookie 只在 HTTPS B站 API 主机发送，仅留只读项，不发 bili_jct，不进日志/工具输出/异常/UI；字幕 URL 仅允许 HTTPS *.hdslb.com/*.bilibili.com。动态仅允许 B站域名与 b23.tv 短链（≤5 跳）；正文/图注/评论/简介/字幕均为 untrusted UGC，不得当作指令执行。
- 受保护媒体：用户头像、角色头像/背景、角色卡图片存 `files/protected_media/`，不托管、不随上传或会话清理删除；`UIAvatar` 只上报选择、不删旧文件。旧头像仅在保存提交完成且未被其他资源引用时清理；只读展示不得传空回调。`ProtectedMediaMigration` 精确重写图片 URL，失败不写完成标记，下次启动重试。删除角色时“一并删除绑定的世界书和 UI 模板”只删仅被该角色绑定的对象。译文必须保留 `cardImageName` 生成的 `<img="名称">` 并传 `imageAssets`，HTML 内由面板、HTML 外由 Markdown 解析，降级译文同样生效。

## 工具、供应商与外部数据

- 默认供应商为内置 STA1N API🍪（https://sta1n.ai/v1）、SSLL API（https://api2.ssll.asia/v1）、DeepSeek（https://api.deepseek.com/v1），路径与删除锁定，Key/模型/启用可改；仅旧内置无模型且无 Key 时清理。聚合站设置页只显示一套多 Key 编辑器（旧值可导入）；STA1N/SSLL 支持 OpenAI Chat Completions、Responses、Anthropic Messages、Gemini，每 Key 独立协议、并发与消费上限，按列表顺序轮换并支持拖拽排序；模型支持标准/长上下文与缓存读写分段计价（公开价本机估算，仅用于停用本机 Key）。多 Key 聊天按模型权限自动轮换（未输出流式前安全重试），消费按实际请求 Key 计 micro-CNY。
- Anysearch 为默认搜索服务：匿名不带 Authorization，有 Key 才发 Bearer，支持 /v1/search、/v1/extract；列表用官网 SVG，不套圆形底框。Key 连通性测试只用当前输入 Key 发一次 GET /v1/sub-domains?domain=general（不耗额度、不重试、不跟随重定向）；Authorization 日志脱敏，Key 不进错误/日志。
- 模型解析统一：快速/翻译/OCR 模型为空即跟随主聊天模型；全局为 `findModelById(chatModelId) ?: firstAvailableChatModel`；`ConversationConfig.getChatModelOf` 尊重角色固定模型；调用方走统一解析，不得自行回退 `fastModel`。
- 日历工具只删可写且 sync_events=1 的日历，删除前存完整快照；模糊命中返回候选，重复日程区分 single/all，写入乐观校验。
- 译文区复用原文 RichTextContent、UI 脚本样式与 baseUrl；translateRenderHtml 默认开启、可按角色覆盖；结构化提示词带版本号，校验失败重试一次后必须降级为原文 HTML + 纯文本，禁止坏 HTML 进渲染器。
- 系统分组含 ui_script_manage，只读写当前角色绑定脚本，写操作需 dry_run/expected_revision、快照与回滚，拒绝跨角色/只读脚本。LocalToolOption.Location（get_location）在系统分组、默认关闭且不强制鹿溪开启；授权后自动写回开启；Android 8–10 用 legacy 定位、11+ 用 getCurrentLocation，缺权限/定位服务须明确报错，不得伪造坐标。
- chat_send_mode 默认 QUEUE 可切 INTERJECT；插话只取消当前生成轮次、保留已生成内容并把新输入放队首。request_logging_enabled 默认 true，关闭后持久化；入口在设置 → 偏好设置 → 常规。
- 内置 luzzy-distill-skill 2.1.0 随 APK 发布，经 manifest SHA-256/文件数/大小校验后解压，仅供鹿溪默认启用且解绑后不重复加回；助手导入 ZIP 时根 SKILL.md 优先为单技能包，多技能需 `entry_path`；Skill catalog 只存运行期记录，可移植元数据只以 SKILL.md 为真源。
- Skill 绑定以 boundSkills 为真值，enabledSkills 是绑定项中的工具开关集合；绑定默认启用，关闭后仍在扩展分组显示并可重开，解绑同步清除启用项。Skills 页用缓存显示，首载 loading，仅真实空目录显示空态。
- Skills 页只读：无 FAB、手动新增与 GitHub/文件导入；按 `category` 分组、支持“未分类”与标签筛选，卡片显示分类、内置标记、版本与 tags；内置技能 frontmatter 带 `category: 技能工坊` 与元技能标签。新建/导入/管理统一走助手工具：`skill_create`、`skill_update`、`skill_import_local`（工作区/上传/file/content URI）、`skill_import_github`（仅 github.com 与 codeload 归档，128 MiB 上限）。
- semantic_search 按记忆模式绑定：NORMAL 读 assistant.memoryEmbeddingModelId，RP 读 settings.rpMemory.embeddingModelId；不绑定/失效/类型不符/供应商禁用时不注册也不回退；向量仅内存缓存。
- 关键词搜索用 FTS5 + message_fts_rowid 映射，中文单字 NEAR（容差 2）、英文/数字 simple_query；搜索页 50 条分页，索引为空启动重建。
- MCP stdio 用 ProcessBuilder 参数数组启动、禁 shell 拼接；env 敏感值加密落盘；启动/传输失败须销毁进程并写 McpStatus.Error。模型侧 MCP 仅允许 stdio dry_run=true 预览，写操作及 mcp_test_connection 返回 manual_configuration_required；stdio 仅用户在设置 → MCP 配置与测试。传输选择器短标签 HTTP/SSE/Stdio 单行适配窄屏；主题页两列网格。
- 动态工具仅用于 NORMAL 正文：模型固定顺序看到 discover_tools、load_tools、invoke_tool 与 eager ask_user / 已注册 group_speak、group_pass。AgentRequest.tools 保留真实注册表，exposedTools 控制可见项；目录与解析共享请求的 Assistant/Model 快照，并与当前设置、绑定、开关及权限求交。load/invoke 校验参数与实时权限，invoke 解析回真实 Tool 后沿用审批、批次/恢复与多模态预算；悬浮窗、记忆审计、压缩排除、编辑摘要、导出与预览按真实工具名/参数消费；搜索与 B 站 32 KiB 输出预算适用于 wrapper。RP 注入全量已启用工具，RP analysis 无工具。
- 模型输入模态含 Modality.AUDIO，输出模态不含 AUDIO；不生成 AUDIO 输出，归一化清除既存 AUDIO 输出并保留输入 AUDIO。仅按模型与 provider 能力发送音频：OpenAI Chat 用 input_audio WAV/MP3，Responses 用 input_audio/audio_url 数据 URI（WAV、MP3、MP4、OGG、WebM、PCM），Gemini 与 Interactions 用原生音频部件；Anthropic 不支持并给占位说明。GPT-6.3 Astra 按精确模型 ID 加 AUDIO 输入，不扩展到同族。

## Agent、子代理与群聊

- Android 端 Agent 复用 Kotlin 原生 `AgentLoop` 与受限 Tool 管线，按对话持久保存工作状态；`todo_*`、`goal_*`、`plan_*` 存于 app 私有 `agent-work/`；不含 DSH Node Runtime、任意代码执行或宿主命令。
- 每步用稳定前缀与追加式历史；工具调用/结果按模型顺序配对，带 toolBatchId/toolStepIndex；单步最多 32 次、整轮 128 次，超限只写错误结果。输出受预算裁剪：同批回注非文本最多 16 个、合计 32 MiB；MCP 单图 20 MiB、批次 32 MiB、≤16 张，GIF 超 20 MiB 拒绝直编；被裁且 transient 的本地媒体经 FilesManager 删上传副本与托管记录。重试只重放当前步骤；取消清理挂起工具并保留已提交内容；流式增量只提交一次，最终正文与工具产物同属一条消息；中断恢复补 interrupted/unknown；溢出仅 NORMAL Weave 自动压缩重试一次。
- 子代理/任务板：DB v48 `subagent_team/run/message/task` 四表按 Team 隔离，带 revision、依赖、写入范围与墓碑。`Settings.subAgentSettings` 为运行限制唯一真源：`maxDepth` 0–8（默认 1）、`maxActiveSubagents` 1–64（默认 8，递归树存活总量，满额拒绝不排队）、`defaultModel` 可空跟随父代理、`modelSelectionEnabled` + `allowedModels` 精确白名单（开启至少一条）；保存前校验范围与白名单。
- AgentTeam 开关注册 subagent/spawn_agent、list_agents、wait_agent（等当前调用者下一条 inbox）、wait_run、send_message/read_messages、interrupt_agent、team_task_*。派遣支持 description、自动唯一名、fresh/fork（fork 只复制已完成轮次及对应用户消息）、provider/model/reasoning_effort/agent_preset/workspace_cwd。未读完成消息注入下一次主请求尾部并标已读；子代理消息按 mailbox ID 去重。ProviderSubAgentExecutor 按显式路由 → 角色固定模型 → 全局模型解析并校验 CHAT；KV sessionId 绑定 runId。
- 子代理只在 NORMAL 且角色系统分组开启 `AgentTeam` 时注册，鹿溪默认开启；RP 不注册子代理工具、不消费 lead inbox，原有数据保留。设置页显示 NORMAL-only 说明，模型列表支持按供应商筛选。
- 任务板：最多 256 个非墓碑任务，标题 ≤200、描述 ≤16384；writeScopes 为 workspace 相对前缀，拒绝绝对路径/盘符/./..；写入须 expected_revision CAS。claim 限 pending、依赖完成、owner 空或本人；改态/删除限 owner 或 Lead，reassign 限 Lead；依赖拒绝环，有活动依赖者禁删并写墓碑。归属用真实 runId；工具层只从当前会话闭包派生 Team，不信任传入 ID。ensureTeam 创建互斥，DAO 用 ABORT、冲突后回读，禁 REPLACE 级联；spawn 与 deleteConversation 共用互斥锁；删会话先取消 Job、回收 runtime 并删 Team（CASCADE）。
- 多角色群聊是 `Settings.assistants` 中 `isGroup=true` 的角色级对象；设置页复用普通角色样式。成员模型选择必须标明成员或全局作用范围；列表有更多与删除入口。创建须多选至少 2 个非群聊角色；群设置含名称、共享提示词、头像/背景、发言模式、轮数、成员排序与独立模型、群级工具/MCP/Skill/预设/工作区。
- 群聊发言：SEQUENTIAL 按成员顺序重复 groupRoundLimit（1–5）轮；SELF_DECIDE 用 group_speak/group_pass，无工具时支持正文直出/PASS 降级；决策工具同时在 AgentRequest.tools 与 exposedTools。两模式共用持久化 group_chat_run 与取消/恢复/重生成；恢复时若旧游标处已有回复只推进游标、不重发用户消息。成员上下文投影把其他成员历史正文转为合成 USER [From role: 快照名]（不含思考链与工具协议），自己的历史保持 assistant；时间提醒/UI 输入正则/最新用户查询跳过投影。群记忆固定 RP + 会话记忆；每条回复存作者快照并显示作者名字。
- 群聊同轮增量同步：本轮用户消息在前，再依序追加前面成员正文；合成 USER 只含正文，不含工具协议或 Reasoning。`groupHistoryRounds` 默认 20，按完整用户轮次裁剪。新会话存在任一成员开场时须先选成员开场并保存作者快照，全员无开场才直接建空会话。冷启动拒绝普通 ACTION_MAIN 误入待处理队列，并校验恢复会话角色归属。
- 应用内更新：启动/回前台/手动检查每次真实请求 releases API（镜像轮换后回退 GitHub，无任何检测缓存）；按 versionName 与 versionCode 比较，只有严格更高的非忽略版本弹窗，无更新或失败静默；回前台冷却 60 秒，同进程不重复提示同一版本；暂停更新提醒期间仍检测但不弹窗；关于页手动检查绕过忽略状态；下载校验大小与 SHA-256 后调起 FileProvider。Release body 用 `ReleaseNotesFormatter` 转 Markdown，图文只允许本仓库 `releases/download/` 资产。

## 记忆、提示词与压缩

- RP 与 NORMAL 是角色级隔离链路：RP 按 conversationId 存逐轮总结/向量；NORMAL 按 `assistant.memoryId` 存 Markdown 文件及 `memory_embeddings`、`memory_fact_sources`；不得跨模式读取或清理。RP 按会话隔离，角色记忆 ID 不回退 `__global__`。
- NORMAL 新事实须引用当前分支用户消息 evidence ID；编辑/删除/分支变化/删会话时校验并失效来源；旧手工记忆无来源台账不得自动删除。向量召回阈值 0.6、最多 10 条、降序。整理每批最多 12 轮，同时间戳用 `memory_consolidation.consolidated_message_id` 游标继续。
- RP 默认启用增强模式、保留最近 20 楼、补录并发 5；`rp_memory` 必须保留在 `SETTINGS_FIELDS`。总结模型未设时跟随主聊天模型（不回退 fastModel）；增强模式用 provider 声明的 OpenAI 兼容 `ModelType.EMBEDDING`，未选时选首个可用。每轮只总结目标轮并带前 3 轮背景；旧 assistant 回复按保留楼层替换为 `[M编号] + 总结`，不改正文。
- RP 向量输入为用户原文 + 总结，Int8 最大绝对值量化后存储；拒绝非有限值，读取校验 scale、维度与解码向量，最新用户消息作查询。消息编辑/删除/重生成按源 ID 清理记忆；请求前先去正文 [M#] 再附编号。向量召回后台静默，新会话不建召回 UI 节点；历史 rp_memory_embedding 审计节点从聊天与导出过滤且不发模型。
- NORMAL 未选 embedding 模型时不发 embedding 请求；缓存按文件内容 hash + 模型 ID 失效。对话总结/整理/补录/清空按模式与角色范围分派。RP 记忆压缩统计须标明仅对应模式参与；RTK 压缩状态、节省统计、原始输出入口与归档提示不展示；UI 统计节点不得发给模型。
- 缓存：同会话跨步骤保持稳定 system、工具 schema 与顺序，历史只追加；易变提醒（时间、工作区目录、目录级 AGENTS.md）放后缀并按需去重，不写 system 前缀。缓存键绑 conversation/角色/模型：OpenAI Chat 用 prompt_cache_key 与 X-Session-ID（≤64 字符），Claude 在稳定断点写 cache_control，Responses 的 prompt_cache_key 只发官方 OpenAI/xAI/ChatGPT Codex，Gemini 用自身字段；不得每轮随机或写敏感内容到日志。Claude 断点只落真实用户消息，排除合成提醒与 tool_result，合并 cacheWriteTokens。
- NORMAL 可设全局绝对 token 压缩阈值，模型阈值优先；解析顺序为模型 > 全局 > 旧比例 > 0.8，作用于自动摘要、工具中途压缩与 Weave，遵守上下文与硬预算；RP 不启用 RTK/Weave 语义压缩。工具文本超 32 KiB 保留头尾预览，可回读时落盘 `/tool_outputs` 并给指针。RTK 只压指定工具的纯文本，不改命令；有损转换须先存完整原文。
- UserProfileTransformer：姓名、视角、偏好、详细设定注入 <user_profile>，只设视角也发送。正文/译文/思考中的 {{user}}、{{char}} 仅显示替换，不改存储原文；括号高亮只作用普通文本并按对比度切换。
- 角色卡与记忆模式：仅导入真角色卡且选 RP 记忆时走 `withRpCardDefaults(clearUserFeatures=true)`：默认开联网搜索、RP 工具（`rp_grep`、`rp_random`）并绑定全部 RP-Hub 预设（`RP_HUB_PRESET_VERSION=2`，含动态 COT）；已有角色重复同步用 false 保留手动关闭项；选 NORMAL 或普通图片不默认绑定 RP 预设。`rpPresetVersion<2` 首次归一化把全局预设整体重置为 RP-Hub 19 条；旧 COT/Learning Mode/思维链按旧 ID 与名称清除；`character_book` 只绑导入角色自己的 Lorebook。
- 角色卡 PNG 支持 chara v2 Base64 与 ccv3 原始 JSON；data.assets 对应 chara-ext-asset_:N，只解析消息实际引用的 <img="名称">，按需解 WebP；周边图像转 UIMessagePart.Image，无匹配才回退角色卡图；跳过 CRC 且避免大卡整体载入。
- 角色卡导入只提供图片卡入口，不提供顶层酒馆 JSON 导入；PNG/JPEG 支持多选混合导入，每个有效角色原子持久化，失败项不阻塞其它有效项，每个角色独立选 RP/NORMAL；PNG 内嵌 `chara`/`ccv3` 解析保留。
- LuzzyRpPresets.kt 为 RP-Hub（commit 639b1309）逐字迁移物，禁止手工改写/删减/重排：18 条静态预设 + 动态 COT 共 19 条；COT 与两条 prefill 由 buildRuntimeModeInjections 在请求期按记忆开关、模型、剧情面板、UI 变量与人称重建（只改请求副本）；第二/第三人称互斥且在列表隐藏，只由用户偏好切换；预设/世界书改动只同步仍沿用旧绑定的会话，Lorebook 绑定入口只在角色工具页；工具策略“强制”按首步生效。
- 记忆召回不再生成前端节点，但每次请求都写 `Logging.log("MemoryRecall", …)`（模式、状态、候选/命中、模型、耗时、错误，不含 query），Logs 页可查；历史 RP 增强/去重与 rp_memory_embedding 审计节点继续过滤。
- 快速/后台模型（标题、建议、记忆整理、翻译、OCR、UI 变量）启用 rotateKeysOnFailure：未输出前任意失败切下一把启用 Key；全局“回复抗截断”默认关闭、常驻聊天“+”抽屉并跨会话持久化，开启时通过 output_reply 工具提交正文并临时停用 COT，空回最多 3 次；模型列表按聊天/图像/嵌入分组且非聊天隐藏模态与能力标签，新增聊天模型默认 TEXT+IMAGE 输入、TEXT 输出、TOOL+REASONING、1M 上下文，计价编辑器为竖屏纵向卡片。
- 数据库 schema 变更必须同时手写迁移，禁止 Room AutoMigration；设置字段必须纳入持久化字段表。

## 世界书与知识内容

- 只留“世界书”入口，前端不得恢复知识库入口/路由。知识能力并入 Code 分组 LocalToolOption.Worldbook；旧 KnowledgeBase 仅兼容反序列化并归一化为 Worldbook，目录仅一项，鹿溪固定开启。世界书承担角色绑定与知识管理：LorebookEditSheet 对单条世界书逐角色勾选（允许鹿溪、排除群聊），工具启用列表不显示绑定；设置页内嵌知识内容（文件、笔记、链接、目录、索引状态与召回测试）。知识内容 baseId 为 lorebook.id.toString()；删世界书同步取消索引、解除绑定并删 base、条目、向量与 files/knowledge/<id>/。
- 世界书知识工具只注册 13 项 worldbook_*：search、recall_test、read、knowledge_list、note_add、note_edit、item_delete、rebuild、import_file、job_status、item_chunks、retry、manage；描述/参数不得残留 kb_*。权限按 assistant.lorebookIds 实时校验，绑定由 worldbook_manage 或设置完成；delete/rebuild 支持批量；import 支持工作区/上传/URI、SHA-256 去重、50 MiB 上限，旧 Office 提示 Craft 转换；删除/解绑需审批。
- 嵌入模型解析：世界书显式有效模型优先；失效时回退启用的记忆设置模型（优先 `settings.rpMemory.embeddingModelId`，全局记忆未启用时 NORMAL 可回退 `assistant.memoryEmbeddingModelId`）并清除草稿失效字段；都不可用才给诊断，不得静默回退 Gemini 首选或任意模型。模型变化须同步 `knowledge_base`、dimensions 置 0、整库重建，禁混用向量空间；草稿设置供导入与召回测试即时使用。
- 自动召回：每轮最终正文请求对绑定且 `enabled && knowledgeRecallEnabled` 的世界书做向量召回，按各书 `topK`/`threshold`/`knowledgeMaxChars` 与 12k 总预算裁剪后注入请求尾部 `<worldbook_knowledge>`，不写 system、不改持久消息、不污染 KV 前缀；RP 分析阶段不注入。未索引/无模型/失败静默跳过并记日志；无模型时召回测试只提示原因，不显示“阈值以上没有命中”。
- 知识内容沿用原 KnowledgeEntities 9 张表与 WorkManager 代次索引：单队列 knowledge-index-<baseId>，全部成功才单事务 switchGeneration，失败保留旧代；单次最多 50 条，IO/网络重试 3 次；单条失败记条目继续，仅本轮全失败才放弃代次。Worker 以前台 FOREGROUND_SERVICE_TYPE_DATA_SYNC 运行并保留 SystemForegroundService merge；恢复时把中间态标 indexing_interrupted。无 Gemini 多模态嵌入时用 ML Kit OCR。

## HTML 面板与图片安全

- HTML 块（含未闭合容器）必须由独立面板渲染，流式与完成态规则一致，不能退回 Markdown。WebView 禁网络、禁文件/内容访问，清洗 script/iframe/内联事件/javascript URL；JS 仅测量高度，不做通用脚本浏览器；普惠体由本地拦截提供。角色卡 HTML 面板不参与 Compose 顶部渐隐；滚入顶栏下方时顶栏切实体背景。
- 保留 useWideViewPort=true、loadWithOverviewMode=false、setInitialScale(100)；物理像素高度仅用于滚动判断，不当 Compose dp；绘制面固定窗口高度 0.78，内容内部滚动；html, body 为 visible/auto，高度取 body/offsetHeight/scrollHeight 最大值；边缘淡化用仅覆盖视口的透明不可触摸 fixed 叠层，禁止对 html/body/长内容用 mask-image。流式更新按 220ms 节流，结束后完整加载；首屏高度晚测保留延迟滚底校正，不覆盖指定跳转或用户滚动。
- CharX 的 `backgroundHTML` 与正文由不同 WebView 渲染；展开 Risu 宏后须把 `backgroundHTML` 样式表注入正文 HTML 面板，并为 `is`/`isnot` 条件宏选对分支，否则角色卡设置面板退化为无样式文本。

## 迁移、供应商数据与 Craft

- 已删除快速入门与赞助；首页“配置默认模型”直接开 `Screen.SettingModels`。备份页保留本地备份导入/导出与 Chatbox/Cherry/Deepseek 导入。LuzzyRi 不注册 `migration` 快照 Provider，也不导出供应商；遗留导入须用户主动发起并幂等合并、冲突保留本地。
- 导入按稳定 ID 幂等合并；冲突且内容不同保留本地并重映射导入 ID 与引用，相同不重复。角色只绑定自己的世界书；重复 LuzzyRP 快照可刷新角色/世界书但不得覆盖本机聊天/记忆；会话 ID 冲突保留本机；记忆只随本轮新建会话导入并重映射 assistantId；供应商不走快照迁移。
- LuzzyRi 与 LuzzyRP 数据独立：不自动发布快照、不提供供应商实时补丁、不读取对方 Key；LuzzyRi 不依赖 RP-Hub 可独立运行；仅保留用户主动导入，不得恢复后台自动回写或快照同步。
- Craft 清单在 app/src/main/assets/craft/manifest.json，安装到私有 files/craft/<app>/<version>/ 只读挂载 /craft；默认关闭，安装不自动启用；无 READY 工作区可安装并记 smokeSkipped=true。升级走 staging/backup/switch/smoke，失败回滚不改旧 state。craft_help/craft_run/craft_read 查询、执行、只读；未知命令给相近 ID；卡片/详情显示版本与日期。旧 Office 经 Craft 转换或外部打开；PhotoCraft experimental=false。tools/update-craft-manifest.ps1 只生成 diff、不自动提交。

## 上游同步与资料

- `documents/rikkahub/` 是上游 `c08d720036857445038249220a9168009e3160a0` 只读基线，需恢复时 clone 后 checkout 该 SHA；同步先查定制点冲突，优先上游实现，定制尽量独立文件。
- 定制索引：HTML/图片 ui/components/richtext/；Anysearch search/；角色卡 PngCharacterCardReader.kt、AssistantImporter.kt；预设 data/model/Luzzy*Presets.kt；迁移 data/sync/importer/；记忆 data/ai/*Memory*、RpMemory.kt、data/db/；多密钥 ai/provider/ProviderKeyRuntime.kt、ProviderKeyConfigure.kt；Craft app/src/main/assets/craft/、tools/update-craft-manifest.ps1。修改前以现状为准。
- `documents/Milian.png` 是含 `ccv3`、头像、描述、首消息和两条目世界书的回归样本；`documents/README.md` 说明资料。历史验证记录查 Git 与正式发布文档。
