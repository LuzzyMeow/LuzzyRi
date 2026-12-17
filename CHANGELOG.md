# 更新日志

本文件记录 LuzzyRi 的版本变化。版本号与构建号的真值位于 `app/build.gradle.kts`。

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
