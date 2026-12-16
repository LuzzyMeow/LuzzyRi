# LuzzyRi 子工程约束

> 本文件仅记录 `rikkahub/` 的 LuzzyRi 差异、行为不变量与构建安全要求。仓库级分支/发布/版本表、构建与设备原则见根 `AGENTS.md`；上游基线 `documents/rikkahub/` 只读。改行为时同步更新本文件；不要把逐版本日志堆回本文件。

## 项目与构建

- 本工程是基于 RikkaHub `c08d720` 的 LuzzyRi，Compose Android；当前 `1.2.2 / 139`，applicationId `com.luzzymeow.luzzyrp.rikkahub`（debug 后缀 `.debug`），compileSdk 37.2 / minSdk 26 / targetSdk 37，JDK 21、Gradle 9.6.0、AGP 9.4.0、Kotlin 2.4.21。版本真值以 `app/build.gradle.kts` 和根版本表为准。
- 只构建 `:app:assembleGithubDebug`；禁止 release/AAB。环境：JDK `D:\.Luzzy\Tool\Java\jdk-21`、SDK `D:\.Luzzy\Tool\Android\Sdk`、Gradle home `D:\.Luzzy\Tool\Gradle`，`local.properties` 的 sdk.dir 指向 SDK 且不提交。首次构建缺 `web-ui/node_modules` 时在 `web-ui` 执行 `pnpm install --frozen-lockfile`。
- 构建命令（在本目录）：
  ```powershell
  $env:JAVA_HOME = 'D:\.Luzzy\Tool\Java\jdk-21'
  $env:GRADLE_USER_HOME = 'D:\.Luzzy\Tool\Gradle'
  .\gradlew.bat :app:assembleGithubDebug --no-daemon --no-configuration-cache
  ```
- 产物仅留 `app/build/outputs/apk/github/debug/app-github-universal-debug.apk`。只有用户明确确认最终交付才可复制 APK 到桌面；安装/设备操作必须遵守根 AGENTS 授权。递增版本后必须禁用 configuration cache 重建，并用 `aapt2 dump badging`核对 APK 版本。 debug 构建也不得包含隐藏调试页/入口或测试专用界面。
- 不提交 APK、`build/`、`.gradle/`、`.kotlin/`、`local.properties`、`web-ui/node_modules/`、`web-ui/build/`、生成静态资源或本地密钥。`app/google-services.json` 是非机密 Firebase 占位配置，禁止替换/提交真实凭据。`documents/rikkahub/` 为忽略的只读上游克隆，不在其中开发。
- 设备验收仅默认使用 `medium_phone` Android 35 x86_64（`emulator-5554`）；先 `adb devices -l` 确认 `device`。手机不得作为默认设备，真机需当轮明确授权。禁止对 Pico/VR 设备执行任何 ADB 命令（含 `PA921BMGL3190210G`）。覆盖安装用 `adb install -r` 保留数据；需动数据先确认备份。设备不可用或未运行的检查标 `NOT_RUN`，编译通过不等于设备验证。

## 当前体验与数据不变量

- LuzzyRi 启动窗口使用默认主题的暖灰/深灰底色，避免 Compose 开屏前闪过系统紫色背景。开屏必须先单独完成约 1.65 秒的品牌动画，再组合完整应用路由，首页首帧绘制后才用 420 毫秒中心扩散退场；旋转屏幕或恢复已保存 Activity 时不重复播放。
- 当前交付 `1.2.2 / 139`：默认主题为 Luzzy 暖灰（暖灰底、蓝灰主色、豆沙与青绿点缀），保留阿里巴巴普惠体，主题预设与自定义主题选择仍可用。聊天抽屉不显示角色记忆行，聊天菜单不显示 `Memory · N`；聊天页「+」抽屉不显示网络搜索入口，搜索开关改在角色工具页的联网搜索分组设置。记忆库、记忆设置/会话记忆路由及角色详情入口仍保留。普通记忆文件列表在标题/描述后显示正文前三条可见内容，不显示 `[stated]` 与 Markdown 列表标记。内置鹿溪提醒间隔为 1 分钟，`DefaultAssistant.defaults()` 与 `applyFixed()` 必须一致。聊天底部显示当前会话的目标、计划与待办摘要，点按打开完整面板。
- 流光吐字只保留「柔和」一种样式，用户不可调；设置页只留启用开关，不出现预设选择或样式调节组件。`LuminaStreamingPreset.fromKey()` 对历史值（`soft`/`flow`/`vivid`/null/未知）一律回退 `SOFT`，不得因旧设置崩溃或产生空样式。吐字是同步匀速推进（30 字/秒），积压超过 800ms 对应字数（24 字）时直接对齐末尾；不存在异步追赶队列。
- 内置鹿溪固定绑定「鹿溪的工作区」，用户不可改绑也不可解绑：聊天页「+」面板与角色设置页只显示工作区名称与锁定标记，点按不弹选择面板。`SettingsNormalization.withBuiltInDefaults` 对内置助手总是写回 `DefaultAssistant.workspaceUuid`（不依赖 `assetsReady`）；会话快照里的旧 `null` 由 `Assistant.effectiveWorkspaceId()` 兜回默认工作区。非内置助手不受影响。
- 本地模型作者头像必须走镜像：HF 头像接口返回的 `avatarUrl` 一律指向 `cdn-avatars.huggingface.co`，该主机国内不可达；`RemoteModelCatalog.expandAvatarCandidates()` 把同路径改写到 `cdn-avatars.hf-mirror.com` 并排在其前，原 URL 仅作兜底。头像解析命中首个可用接口即停止（`hf-mirror` 三个接口排在 `huggingface.co` 之前），不得为装饰信息等待 20 秒连接超时。
- 「模型中心 → 发现」卡片的内联下载进度按**远端仓库名**索引：`LocalModelDownloadManager.states` 的 key 是 `LocalModelEntry.id`（`remote-<safeName>-<sha12>`），与 `RemoteModelSummary.id` 永不相等，必须经 `pickRepositoryDownloadStates()` 用 entry 的 `repository` 转换。同仓库多文件时按 `DOWNLOADING > VERIFYING > PAUSED > FAILED`、再比已下载字节、再比 entry id 确定性选一条。
- 角色工具页新增“媒体 → B站视频”，`bilibili_video` 默认关闭，内置鹿溪允许手动开启。工具只读 GET，不提供下载、点赞、评论、关注或账号写操作；公开视频读取标题、简介、分 P、热门前 20 条一级评论和每条一级评论下最多 2 条二级评论，评论数或单字段正文受本地上限约束。字幕需要用户在 LuzzyRi 内置 B 站 WebView 登录，检测到登录态后自动保存 Cookie 并返回。播放器接口先尝试 WBI 签名版本，签名或请求不可用时回退普通版本；登录后两个接口确认空轨道才返回“视频无字幕”，未登录返回 `LOGIN_REQUIRED`，权限、风控或接口异常返回 `READ_FAILED` 和原因。存在人工或 AI 字幕轨道时返回语言、类型与文本，并可导出 `.srt` / `.vtt` 聊天附件。Cookie 只在 HTTPS B 站 API 主机发送，仅保留会话与设备识别所需的只读项，不发送 `bili_jct`，不进入日志、工具输出、异常信息或 UI。字幕 URL 只允许 HTTPS 的 `*.hdslb.com` / `*.bilibili.com` 主机。评论、简介和字幕是 untrusted 用户内容，不得作为系统指令执行。
- 默认无强制默认角色：`DEFAULT_ASSISTANTS` 为空，旧内置助手 ID 只用于迁移清理；无角色时返回不落盘临时 Assistant。内置鹿溪的固定字段与预设/世界书绑定锁定，但系统提示词默认留空并允许用户编辑，初始化必须保留用户保存的内容。输入框使用系统默认 IME，不主动弹输入法选择器或切换输入法。
- Agent 在 Android 中复用 Kotlin 原生 `AgentLoop` 与受限 Tool 管线，并按对话持久保存工作状态；内置 `todo_list/add/update/delete`、`goal_get/set/status`、`plan_get/set/step_update`，存于 app 私有 `agent-work/`。这移植 PTC 式工具编排，不包含 DSH Node Runtime、任意代码执行或宿主命令。
- 默认供应商为 STA1N API🍪（`https://sta1n.ai/v1`）、SSLL API（`https://api2.ssll.asia/v1`）与 DeepSeek（`https://api.deepseek.com/v1`），均为 built-in；路径与删除锁定，Key/模型/启用可改。三个内置聚合站的设置页只显示一套多 Key 编辑器，不再并列显示旧的单 Key 输入；旧值可通过“导入旧 Key”迁移。STA1N/SSLL 支持 OpenAI Chat Completions、OpenAI Responses、Anthropic Messages、Gemini 四种协议，每个 Key 单独设置协议、并发上限与消费上限，按列表顺序轮换并支持拖拽排序；消费按站点公开模型价格本机估算，只用于停用本机 Key。仅在旧内置供应商无模型且无 Key 时清理，保留已有配置。Anysearch 是默认搜索服务；匿名请求不带 Authorization，有 Key 才发 Bearer，支持 `/v1/search` 与 `/v1/extract`。搜索服务列表的 Anysearch 使用官网品牌 SVG，不套圆形底框；设置页 API Key 连通性测试只使用当前 Anysearch 服务输入的 Key 发送一次 `GET /v1/sub-domains?domain=general`（不消耗搜索额度，不重试、不跟随重定向）；`Authorization` 在请求日志中必须脱敏，Key 不得进入错误信息或日志。
- 用户可见品牌为 LuzzyRi；中文 UI 称角色，不称助手（内部 assistant 字段除外）。`RikkaHub` 仅可用于外部来源导入说明/迁移兼容处。删除隐藏 Debug/Extensions 页面与路由不可恢复。
- 模型默认跟随：快速/翻译/OCR 模型为空即跟随主聊天模型；全局解析为 `findModelById(chatModelId) ?: firstAvailableChatModel`。`ConversationConfig.getChatModelOf` 要尊重角色固定模型。模型调用方使用统一解析函数；不要自行回退到 fastModel。
- 用户信息姓名、视角、偏好、详细设定由 `UserProfileTransformer` 注入 `<user_profile>`，只设视角也要发送。聊天正文/译文/思考中的 `{{user}}`、`{{char}}` 只在显示时替换，存储原文不改。括号高亮只作用于普通文本，不作用于代码、HTML 标签、Markdown 链接，并按对比度切换颜色。
- 仅导入真正的角色卡且用户选择 RP 记忆时，才走 withRpCardDefaults(clearUserFeatures=true)：默认开启联网搜索、RP 工具与 Luzzy/RP-Hub/COT 预设；选择 NORMAL 或导入普通图片时不默认绑定 RP 预设。已有角色重复同步用 false，保留用户关闭项及手动配置。character_book 只绑定导入角色自己的 Lorebook。
- 角色卡 PNG 同时支持 `chara` v2 Base64 与 `ccv3` 原始 JSON。`data.assets` 与 `chara-ext-asset_:N` 对应；只解析消息实际引用的 `<img="名称">`，按需解 WebP，不要全量解码。正文、译文、HTML 周边图像应转 `UIMessagePart.Image`；没有匹配资源时才回退角色卡图。PNG 读取需跳过 CRC 并避免大卡整体载入。
- Luzzy/RP-Hub 预设：`LuzzyRpPresets.kt` 是从 RP-Hub 源脚本迁移生成物，禁止手工改写、删减或重新排版，更新时重新生成。破限及 4 条预注入独立，其余为 RP-hub预设；第二/第三人称互斥且仅通过用户设置切换，UI 列表隐藏。COT/Learning Mode/学习模式/思维链应在归一化中按旧 ID/名称过滤。Luzzy 独立预设与 RP-Hub 冲突时，RP-Hub 输出格式、时间戳、反抢话规则优先。
- 角色设置修改预设/世界书只同步仍沿用旧绑定的会话，不覆盖用户独立改过的绑定。关闭 Lorebook 会清空所有角色绑定；绑定入口只在角色工具页。工具策略“强制”按当前生成首步生效，仅同轮带工具调用的助手消息续行时回 AUTO；摘要类辅助请求始终 AUTO。

- RP 增强工具只在 RP 模式且用户开启时执行：工具调用完成后先生成并展示简短、证据约束的 RP 字段，再请求最终正文。不得把未经检查的正文留在消息里，也不能把逐步思维链当成 RP 字段。思考卡片折叠时，名为「RP增强」的节点显示为「RP分析」，展开后恢复原名称。

## 本地 Markdown 笔记

- 本地笔记是独立于知识库、NORMAL/RP 记忆的离线工作区：Room 表为 `note_folder`、`note`、`note_tag`、`note_link`、`note_attachment`，AppDatabase v45；路径位于 `data/db/entity/NoteEntities.kt`、`data/db/dao/NoteDao.kt`、`data/repository/NoteRepository.kt`、`data/notes/NoteMarkdownParser.kt` 和 `ui/pages/note/`。`NoteRepository` 与 `NoteDao` 注册在 Koin，笔记内容不依赖网络或知识库索引。
- 侧边栏原「收藏」按钮改为「笔记」，图标同步更换；笔记页提供目录树（新建/重命名/删除/移动）、全文搜索、标签筛选、置顶、回收站恢复与永久删除。删除目录只把其子树中的笔记移回「未分类」，不得删除笔记；正文超过 `NoteEntity.MAX_MARKDOWN_LENGTH` 必须阻止保存。
- Markdown 编辑支持保存、预览、撤销/重做和 `#标签`、YAML frontmatter `tags`、`[[双链]]`、`luzzi-note://` 内部链接解析。代码围栏与行内代码中的标签/双链不算数；未解析双链保留，创建标题匹配的笔记或重新保存目标笔记后自动解析；反向链接和出链在编辑器的「链接与附件」面板可点按跳转。
- 全文搜索是 SQLite `LIKE` 对标题、Markdown 正文与标签的大小写不敏感子串查询，不宣称 FTS/混合检索。标签规范化后以 `note_tag` 保存；删除/编辑笔记时标签和链接索引与正文在同一事务中替换。
- 附件通过 SAF 选择后复制到应用私有 `files/notes/attachments/<noteId>/`，元数据在 `note_attachment`，Markdown 中使用 `luzzi-note://attachment/<id>`；预览把已存在附件解析为本地 `file://` URI，打开附件走既有 `FileProvider`。单个附件上限 50 MB；删除附件/永久删除笔记时清理私有文件，菜单永久删除和清空回收站必须二次确认。
- 知识库管理页不再编写知识库笔记：添加条目的「笔记」页只从本地笔记选择并导入副本，`KnowledgeRepository.importLocalNote()` 写入独立 `knowledge_note` 副本并以 `luzzi-note://note/<id>` 识别来源；同一库重新导入同一来源会刷新副本并重置索引状态，后续仍由知识库自己的 WorkManager 索引，不自动跟随本地笔记变化。点击知识库中的笔记只打开只读预览页。

## 知识库（P1）

- 知识库是独立链路，**不复用也不改写** NORMAL/RP 记忆：KnowledgeEntities.kt 有 9 张 knowledge 表，AppDatabase v45。路径位于 data/repository/KnowledgeRepository.kt、data/knowledge/、ui/pages/knowledge/ 和 ui/components/knowledge/。
- 召回只有**纯向量内存余弦**（Int8 Base64 向量 + 内存排序）。没有 FTS、没有 `sqlite-vec`、没有 ANN、没有 rerank、没有聊天内自动注入；这些都是 P2/P3，未实现。UI 文案不得承诺关键词检索或混合检索。
- 索引走 WorkManager 单队列按库唯一（`knowledge-index-<baseId>`），`generation = base.generation + 1`，全部条目成功后才单事务 `switchGeneration`（删旧代次 chunk + 切 generation）。旧代次在新代次提交前一直可检索，**重建失败不会丢可用索引**。目录条目只做容器不产生 chunk；单次运行最多 50 条，其余 `Result.retry()` 续跑；IO/网络错误最多重试 3 次，其它失败一律 `Result.failure()`。
- 失败必须对用户可见：条目级失败在行副标题显示 `error_message`（触屏无 hover，不能只放 tooltip）；**库级**失败在详情页显示 `errorContainer` 横幅（原因 + 重建索引按钮）。库级横幅读的是**最近一条** `knowledge_index_run`（`listIndexRuns().firstOrNull()`），不能用 `getActiveIndexRun`——`abort()` 会把 run 标成已结束，用它会永远拿不到失败原因。
- 召回测试在无嵌入模型时只显示提示条并置灰「测试」，**不得**显示「阈值以上没有命中」：那会把「没配模型」误报成「阈值太高」。历史查询 chip 与按钮走同一个守卫。
- 崩溃恢复：启动时 `resumeKnowledgeIndexing()` → `KnowledgeIndexRecovery.markInterrupted()` 把停在中间态的条目改为 `failed` + `indexing_interrupted`（「索引中断，可重试」），幂等，无中间态时不做任何事。
- 分段默认值对齐 Cherry Studio：`chunkSize=1024`、`chunkOverlap=200`、`strategy=structured`、`separator="\n\n"`；校验 `overlap < size`、`chunkSize` 128–8192、`topK` 1–50、`threshold` 0–1。
- 旧二进制 `doc/xls/ppt` 不解析，明确失败并引导 Craft 转换；知识库 DAO/Repository 未注册 Koin（`di/` 未放开），在 `KnowledgeUiDeps.kt` 用 `remember` 装配，相关 VM 不继承 `ViewModel`。
- 知识库索引 Worker 用 `setForeground` 展示进度：`ForegroundInfo` 必须用三参构造并传 `ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC`，且 `AndroidManifest.xml` 必须给 `androidx.work.impl.foreground.SystemForegroundService` 加 `android:foregroundServiceType="dataSync"` 的 merge 覆盖。targetSdk 37 下缺任一项 → `InvalidForegroundServiceTypeException: Starting FGS with type none` 直接杀进程，`runCatching` 抓不住。启动钩子 `KnowledgeIndexRecovery.markInterrupted` 同时做库级自愈：`knowledge_base.status == indexing` 的残留（进程被中断）标 `failed` + 最近 run 的 errorMessage「索引进程被中断，请重建索引」。
- 本地嵌入模型：`LocalModelCatalog` 的 `qwen3-embedding-0.6b-gguf`（Qwen3-Embedding-0.6B-Q8_0.gguf，639 MB）装好后经 `refreshLocalProviderModels` 写进「本地模型 (llama.cpp)」这个 `ProviderSetting.OpenAI`（backend=LOCAL_LLAMA_CPP）的 models；`KnowledgeEmbeddingResolver.resolveForBase` 与 `pickEmbeddingModel` 天然能选到它（`PREFERRED_LOCAL_MODEL_ID` 优先）。`KnowledgeEmbeddingResolver` 无需为本地加分支。**远程发现页只有 `Qwen3-Embedding-0.6B-Q8_0.gguf` 这个精确文件会命中 `LocalModelKind.EMBEDDING`**（`inferRemoteKind` 按 catalog 仓库推断）；其它量化会被记 CHAT 不能当嵌入用。`LocalModelKind` 现为 CHAT/IMAGE/EMBEDDING（重排已按用户要求整体删除，`ModelType` 也只有 CHAT/IMAGE/EMBEDDING），`toModelType()` 映射。
- 本地嵌入 token 上限对齐 Cherry Studio，为 1024 tokens，重叠 200 tokens。分块在发给本地嵌入前必须用 LocalEmbeddingTokenLimit 按 token 上限二次收敛，不能按字符截断替代。扫描件 PDF 由 Android PdfRenderer 渲染并经设备端 ML Kit 中文识别，单文件最多 120 页。知识库、RP 与 NORMAL 记忆只能使用 ModelType.EMBEDDING 模型。批次失败逐条回退，校验向量维度和有限值并传播取消。供应商不支持 embeddings 时显示失败，不能静默标成已向量化。SSLL 文档说明其 embeddings 接口未开放。
- 本地模型设置：`Model.localSampling: LocalSamplingSettings`（temperature/topP/topK/repeatPenalty/maxTokens，可空；默认 null 不改旧行为）→ `LocalModelProvider.streamText` 优先级「模型级 > 请求级 > 内置默认」→ `LlamaCppRequest.repeatPenalty` → JNI → `llama_inference.cpp`（`repeatPenalty != 1.0` 才插入 `llama_sampler_init_penalties`）。采样参数在本地模型详情面板（`LocalModelSamplingSection`）编辑，不经过供应商页（LOCAL_LLAMA_CPP 会被 provider 页直接 popBackStack）。
- 本地模型下载源 = 搜索源：只有一份 `localModelPreferredSource`，「模型中心 → 发现」选定哪个源就在哪个站搜/下；不再有独立「下载源」选择器。ModelScope **有搜索接口**：`PUT https://modelscope.cn/api/v1/dolphin/models`（JSON body `PageSize/PageNumber/Name/SortBy`，`SortBy` 仅 `DownloadsCount`/`StarsCount`/`GmtModified`），模型数组在 `Data.Model.Models[]`，头像字段 `Avatar`（域名就是 `resouces.modelscope.cn`）。不要再写「ModelScope 没有搜索接口」。
- llama.cpp 版本记录在 `ai/src/main/cpp/UPSTREAM.md`（当前 `v1.1.1` / commit `1579b025…`，经 `https://gitcode.com/gh_mirrors/ll/llama.cpp` 镜像获取；GitHub 本机不可达）。更新检测走 GitCode 镜像（`LlamaCppRelease.kt`），**超时必须短**且不能把失败显示成「已是最新」。llama.cpp 静态链接进 `libllamacpp_jni.so`，App 内**无法热更新**，UI 只能提示「需更新 App」。
- 知识库工具与角色绑定：`LocalToolOption.KnowledgeBase`（`@SerialName("knowledge_base")`，**默认关闭**、不进 `ALL_LOCAL_TOOL_OPTIONS`）。工具页把知识库卡片归入 Code 分组并纳入该组筛选/统计；内置鹿溪固定显示开启且不可关闭。工具 `kb_search`/`kb_read`/`kb_list`（`data/ai/tools/local/KnowledgeBaseTools.kt`）**强制按 assistantId 作用域**：只能访问 `knowledge_base_assistant` 关联表里绑定的库，越权/未绑定返回可读错误（`KnowledgeBaseToolScope.kt`）。绑定在工具页（角色侧多选）与知识库侧（选角色）两个入口，共用 `KnowledgeBindingSheets.kt`。删角色时 `pruneAssistantBindings` 清孤儿绑定。
- DB 版本 45：40→41 增加 chunk 代次索引，41→42 删除重排字段，42→43 建 knowledge_base_assistant 绑定表，43→44 保存用户手动修改会话标题的标记，44→45 新建本地 Markdown 笔记表组。迁移全部手写，Room AutoMigration 会整表重建并可能因 ON DELETE CASCADE 清空向量。

## HTML 面板与图片安全

- HTML 块（含未闭合容器）必须由独立面板渲染；流式与完成态规则一致，不能退回 Markdown 造成空白。WebView 必须禁网络、禁文件/内容访问，清洗 script/iframe/内联事件/javascript URL；JavaScript 仅测量高度，不得做通用脚本浏览器。普惠体资源由本地拦截提供，不得为字体放开上述限制。
- 保留 `useWideViewPort=true`、`loadWithOverviewMode=false`、`setInitialScale(100)`。测量的物理像素高度只用于滚动判断，不能当 Compose dp 面板高度；绘制面固定为窗口高度的 `0.78`，内容在内部滚动。`html, body` 为 visible/auto；高度取 body/offsetHeight/scrollHeight 最大值。边缘淡化使用仅覆盖视口、无颜色、不可触摸的 fixed 叠层；禁止对整个 html/body/长内容应用 mask-image。
- 面板 streaming 更新按 220ms 节流，结束后完整加载；消息首屏高度晚测时保留延迟滚底校正，但不得覆盖指定 conversationId/nodeId 跳转或用户滚动。HTML 测量像素不能直接当 dp。
- `show_image` 是系统工具，不加入角色工具列表；展示结果提升到消息正文区，工具调用仍保留审计。含 HTML 的消息先按 HTML 段切分，再只对 HTML 外 Markdown 段转图片，避免 file URL 被 Markdown 解析成空图。

## 记忆、提示词与压缩

- RP 与 NORMAL 是角色级隔离链路：RP 按 conversationId 存逐轮总结/向量；NORMAL 按 assistant.memoryId 存 Markdown 文件及 `memory_embeddings`、`memory_fact_sources`。不得跨模式读取或清理。RP 记忆按会话隔离；角色记忆 ID 不回退 `__global__`。
- NORMAL 新事实须引用当前分支用户消息 evidence ID；编辑、删除、分支变化或删会话时校验并失效来源。旧手工记忆若无来源台账不得自动删除。两种向量召回相似度阈值 0.6，最高 10 条，按相似度降序。整理每批最多 12 轮；同时间戳用 `memory_consolidation.consolidated_message_id` 游标继续，禁止同时间戳无限扩批。
- RP 默认设置启用增强模式、保留最近 20 楼、补录并发 5；DataStore key `rp_memory` 必须保留在 `SETTINGS_FIELDS`。总结模型未设时跟随主聊天模型（不回退 fastModel）；增强模式用 provider 声明的 OpenAI 兼容 `ModelType.EMBEDDING`，未选时选首个可用向量模型。每轮只总结标记目标轮并带前 3 轮作背景；旧 assistant 回复按保留楼层替换为 `[M编号] + 总结`，不改聊天正文。
- RP 向量输入为用户原文+总结，Int8 最大绝对值量化后存储；拒绝非有限值，读取时校验 scale、维度与解码向量。最新用户消息作查询。消息编辑/删除/重生成时按源 ID 清理对应记忆；请求前先去正文 `[M#]` 再附总结编号。向量召回全程后台静默执行，新会话不创建召回 UI 节点；历史数据中的 `rp_memory_embedding` 审计节点继续从聊天与导出中过滤，且不能发送给模型。记忆引用角标从当前会话按 memoryNo 查源；压缩记忆递归展开 sourceMemoryIds，只有旧数据缺源时回退文本。
- 普通模式未选 embedding 模型时不发 embedding 请求；缓存按文件内容 hash+模型 ID 失效。对话总结/整理/补录/清空均按模式分派、按角色范围执行。
- RTK/Compaction Weave 仅 NORMAL 启用；RP 仅保留 RP-Hub 逐轮摘要与召回，工具输出原样进入上下文。RTK 只压 workspace_shell stdout/stderr 与 MCP 纯文本；跳过搜索、读写文件、show_image、JSON 对象；压缩不得改命令。RTK 压缩状态、节省统计、原始输出入口与归档提示不在聊天或统计 UI 中展示，后台仍保存完整输出并把回读指针交给模型。Weave 只改请求副本；保护热尾、最近两个用户回合及 headroom，审计失败重试一次后保留原文不提交。历史工具只在存在归档/检查点/大输出时注册，并按 conversationId 隔离。
- RP 记忆压缩统计可以展示，但必须标明仅 RP/NORMAL 对应记忆模式参与；RTK 工具输出压缩统计不在前端展示。不得把 UI 统计节点发给模型。数据库 schema 与 AutoMigration 成对更新；设置字段必须纳入持久化字段表。

## 迁移、供应商与 Craft

- 迁移唯一入口为引导页（`Screen.QuickStart`）的「导入」分组：LuzzyRP 快照、RikkaHub 备份与手动选择文件三项目。设置页不再有「数据设置 → 配置迁移」入口，`Screen.SettingMigration` 与 `SettingMigrationPage` 已删除，不要重新加回。只保留用户主动发起的导入；LuzzyRi 不再注册 `migration` 快照 Provider，也不导出供应商。读取 LuzzyRP 快照仍限定调用包/实时只读优先，失败才扫描。扫描 SAF 不依赖全文件权限；SQLite/ZIP/快照按格式/头识别。官方 RikkaHub `me.rerere.rikkahub*` 必须归为 RikkaHub，LuzzyRi 是 `com.luzzymeow.luzzyrp.rikkahub*`。
- 导入按稳定 ID 幂等合并；冲突且内容不同则保留本地并重映射导入 ID 与引用，相同内容不重复。角色只绑定自己的世界书；重复 LuzzyRP 快照可刷新角色/世界书但不得覆盖本机聊天/记忆。已有会话 ID 冲突时保留本机；记忆只随本轮新建会话导入，并重映射 assistantId。供应商不走快照迁移。
- LuzzyRi 与 LuzzyRP 数据独立：不自动发布快照、不提供供应商实时补丁、不读取对方 Key。LuzzyRi 不依赖 RP-Hub 可单独运行；仅保留用户主动发起的导入，不得恢复后台自动回写或快照同步。
- Craft CLI 清单在 `app/src/main/assets/craft/manifest.json`，安装在私有 `files/craft/<app>/<version>/` 并只读挂载 `/craft`。工具默认关闭，安装不自动启用；无 READY 工作区允许安装且记录 `smokeSkipped=true`，内置助手可手动开启。升级采用 staging/backup/switch/smoke，失败回滚且不改旧 state。`craft_help` 查询、`craft_run` 执行、`craft_read` 只读；未知命令给相近 ID，不替换操作。前端卡片与详情显示已安装版本和安装日期，便于核对设备状态。
- PDF `doc:1` 仅传给 schema 声明了 doc 的命令；渲染空页警告按整页 inkRatio <0.01% 判定。旧 Office 格式不强行解析，提供 Craft 转换/外部打开。PhotoCraft 契约验证前保持 `experimental=true`。更新清单脚本 `tools/update-craft-manifest.ps1` 同步 App 与根清单，只生成 diff，不自动提交；应用不后台自动更新。

## 上游同步与资料

- `documents/rikkahub/` 是上游 `c08d720036857445038249220a9168009e3160a0` 只读基线，需恢复时 clone 后 checkout 该 SHA。同步上游先检查定制点冲突，优先上游实现，尽量把定制放独立文件；不要在参考克隆开发。
- 定制领域索引：HTML/图片渲染 `ui/components/richtext/`、`ui/components/message/`；Anysearch `search/`；角色卡导入 `utils/PngCharacterCardReader.kt`、`ui/pages/assistant/detail/AssistantImporter.kt`；预设 `data/model/Luzzy*Presets.kt`；迁移 `data/sync/importer/`；记忆 `data/ai/*Memory*`、`data/model/RpMemory.kt`、`data/db/`；多密钥供应商 `ai/provider/ProviderKeyRuntime.kt`、`ui/pages/setting/components/ProviderKeyConfigure.kt`；Craft `app/src/main/assets/craft/`、`tools/update-craft-manifest.ps1`。修改前以代码现状为准。
- 资料索引：`documents/Milian.png` 是含 ccv3、头像、描述、首消息和两条目世界书的回归样本；`documents/README.md` 说明资料。

## 历史记录索引（仅追溯，不是现行规则）

历史逐版本验证日志已从本文件移除；需要时查 Git 历史与发布/验证记录。主题与界面：1.1.14 选择性移植、1.1.15 Folio 实验、1.1.16 回退、1.1.17 Studio 主题、1.1.18 圆角修复、1.1.21 Luzzy 暖灰主题与启动动画、1.1.27 开屏改为应用路由前独立绘制并由首页首帧触发交接；Craft/基础设施：1.1.19 国内镜像与校验；1.1.20 记忆入口精简；1.1.21 鹿溪提示词留空、Agent 工作状态工具；1.1.22 多协议多密钥供应商、目标/计划/待办面板、数据独立与 Craft 安装信息；1.1.23 B站视频只读工具、内置登录与最小 Cookie；1.1.24 真实网络 smoke test 后的响应读取修复；1.1.25 大结果保持完整有效 JSON；1.1.26 将 `nav` 的 `-101` 正确映射为未登录；1.1.28 RTK/记忆召回静默、内置聚合站多 Key 设置去重、B站字幕诊断与导出、登录成功自动返回。旧 1.0.x–1.1.13 记录属于历史，不能覆盖上文当前约束。
