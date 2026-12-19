# 更新日志

本文件记录 LuzzyRi 的版本变化。版本号与构建号的真值位于 `app/build.gradle.kts`。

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
