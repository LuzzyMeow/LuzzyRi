<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.0/LuzzyRi-2.4.0-hero.png" alt="LuzzyRi 2.4.0 · 子代理成队，笔记成书" width="100%">
</p>

# LuzzyRi 2.4.0 · 子代理成队，笔记成书

**LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。** 你可以连接兼容服务商进行聊天，导入角色卡，分别管理 RP 会话记忆与普通角色记忆，在独立知识库中整理和检索资料，用本地 Markdown 笔记记录想法，并通过工作区、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.4.0（构建 205）完成 19 项常规更新。** 本版本新增完整的子代理派遣、多 Agent 群聊与共享任务板；笔记前后端对齐 Antheia-MD 并强化手机适配；技能体系升级并内置完整 `luzzy-distill-skill`；同时补齐图生图、位置获取、语义搜索、MCP stdio、角色级联清理、译文角色卡图片、发送模式，统一 PhotoCraft 与其他 Craft 工具的安装与执行方式，并继续收紧 Agent Loop、KV 上下文缓存与 RTK/上下文压缩。2.3.0 的日历删除/恢复、译文 HTML、UI 脚本管理、启动更新与 PhotoCraft 能力全部保留。

---

## 2.4.0 更新了什么

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.0/LuzzyRi-2.4.0-features.png" alt="LuzzyRi 2.4.0 十九项更新全景" width="100%">
</p>

<p align="center"><sub>2.4.0 更新全景（自制示意图，非应用截图）</sub></p>

- **子代理团队（第 18 项）**：主代理可 `spawn_agent`、`wait_agent`、`send_message`、`read_messages`、`interrupt_agent`，并用共享任务板创建、认领、编辑、设置依赖、完成、重开与删除任务。任务板使用 `expected_revision` CAS、拒绝依赖环并提示写入范围重叠；聊天页提供团队摘要条、成员状态、群聊消息与任务看板，面板自动跳过半展开态以完整显示输入栏。
- **Antheia 笔记（第 19 项）**：笔记阅读/预览统一为 Antheia-MD 的暖纸/深灰配色与排版——16sp/24sp 正文、736dp 版心、H1/H2 分割线、五类提示块、可点任务框、圆角表头与横向滚动、列对齐与长文本换行、代码高亮/复制、公式、260dp 自适应 Mermaid、折叠详情与等比图片预览；编辑页实现块级所见即所得（当前块显示源码、其余块实时排版）与可直接输入的表格单元格网格（Tab 切换、增删行列），阅读态表格支持复制与 CSV 导出。新增宽屏分栏条件（≥720dp 且高 ≥480dp）与底部字符/行列/换行状态栏，手机端保持编辑/源码/阅读切换。
- **Agent Loop、KV 与 RTK（第 16、17 项）**：工具调用带批次/步骤元数据并严格按模型顺序配对；新增单步 32 次、整轮 128 次工具调用上限；中断恢复补齐 `interrupted/unknown` 工具结果；上下文溢出在 NORMAL Weave 模式自动压缩重试一次。Claude 缓存断点仅落真实用户消息，解析合并 `cacheWriteTokens`。RTK 仅处理 `workspace_shell` 与 `mcp__*` 文本，有损压缩必须先落盘 `/tool_outputs`，搜索/B站结果向模型回注前按 32 KiB 裁剪但 UI 与历史保留全量。
- **技能与工具（第 4、7、8、12 项）**：技能支持 catalog、多层 metadata 树、内容寻址历史与 `skill_file_list/read/apply`，随包内置完整 `luzzy-distill-skill` 2.1.0（2019 文件 / 65,860,402 字节）并默认绑定鹿溪，手工 ZIP 导入优先根 `SKILL.md`；`draw_image` 支持最多 4 张参考图与 `conversation_latest_user` / `latest_generated` 图生图，生成图按会话隔离并同步托管登记；`semantic_search` 按角色记忆模式跟随记忆设置（NORMAL 角色嵌入 / RP 全局嵌入），未绑定不注册；系统分组新增默认关闭的 `get_location` GPS 工具（兼容 Android 8–10），授权返回后自动写回开启。
- **设置与体验（第 2、3、5、6、15 项）**：设置 → 偏好设置 → 常规新增「排队发送 / 插话发送」；请求日志默认开启并持久化；主题多列网格排版；删除快速入门与赞助页/路由/弹窗；更新 B 站与知识库工具副标题。
- **媒体、连接与安全（第 1、9、10、11、13、14 项）**：头像与角色卡图片进入 `protected_media` 隔离目录，旧数据启动时结构化迁移且失败不写完成标记；清理前检查共享引用，更换头像只保留当前图片；删除角色时真正级联清理独占世界书与 UI 模板；译文正确渲染角色卡图片正则；PhotoCraft 与其他 Craft 统一走清单 CLI；MCP 支持 stdio 并修复空白配置无法删除，stdio 仅允许用户在设置页配置（模型侧只可 `dry_run` 预览），启动失败会销毁进程并写 Error。

## 2.4.0 本次更新

1. **子代理派遣、多 Agent 群聊与共享任务板**：数据库 v46 手写迁移新增 `subagent_team`、`subagent_run`、`subagent_message`、`subagent_task`；`SubAgentCoordinator` 按 Team 信号量调度（默认并发 2 / 总运行 8 / 深度 1 / 64 步 / 10 分钟），支持 fresh 与 fork 上下文、取消与进程恢复；`ProviderSubAgentExecutor` 复用原生 `runAgent`；子代理持有以真实 runId 归属的 `team_*` 协作工具；前端提供摘要条、成员、群聊与任务板。
2. **笔记对齐 Antheia-MD 与手机适配**：新增 `AntheiaNoteTheme.kt`、`AntheiaNoteMarkdown.kt`、`NoteMarkdownBlocks.kt`、`NoteLiveEditor.kt` 与 `NoteLiveTableEditor.kt`，统一亮暗色语义色与 Antheia 排版；编辑态按顶层块拆分，当前块显示源码、其余块实时排版；表格网格可直接编辑、Tab 跳格、增删行列，阅读态可复制 TSV 与导出 CSV；图片等比展示、失败提示与点击原图；Mermaid 使用 640 视口自适应；`NoteMarkdownParser` 新增忽略代码围栏的任务勾选与统计；列表/编辑/预览页统一令牌。
3. **Agent Loop 对齐 DSH PTC**：新增 `toolBatchId`/`toolStepIndex`，协议组装按批次边界分组；单步/本轮工具调用预算（32/128）；自动压缩先裁剪消息条数再判断 Weave，并纳入刚执行完的工具输出估算；上下文溢出恢复；中断工具补结果。
4. **KV 缓存优化**：Claude `cache_control` 定位到真实用户消息，排除合成提醒与 tool_result；解析并合并 `cacheWriteTokens`；既有 OpenAI `prompt_cache_key`、`X-Session-ID` 与 Responses host 能力判断保持不变。
5. **RTK 与上下文压缩**：RTK 白名单与 UTF-8 字节统计；无落盘能力或落盘失败不做有损压缩；搜索/B站等工具结果按 32 KiB 预算裁剪模型副本；Weave 仅在达到预算阈值后执行 mask/snip，条目级统计与恢复可用。
6. **Skill 清单、内置技能与工具升级**：`SkillCatalogStore`、多层 frontmatter/metadata、4 页签编辑器与 5 页签详情、冲突导入、历史回滚、文件分片工具；内置 `luzzy-distill-skill` ZIP 校验 SHA-256/文件数/大小后原子解压，鹿溪默认启用且尊重用户解绑。
7. **图生图、位置与语义搜索**：`draw_image` 参考图参数与图生图链路、会话归属与同步托管登记；`get_location` 系统工具、权限回写与 Android 8–10 定位；`semantic_search` 按 NORMAL/RP 角色记忆模式绑定嵌入模型、分块与内存向量缓存；关键词搜索使用 FTS5 rowid 映射索引、中文 NEAR、启动自动重建与 50 条分页。
8. **发送模式、设置与文案**：`chatSendMode` 默认排队、插话取消当前生成并把新消息置前；请求日志默认开启并持久化；主题两列网格；删除快速入门与赞助；更新 B 站/知识库副标题。
9. **媒体、角色与连接修复**：`protected_media` 存储、结构化重写迁移与共享引用安全清理；头像只保留当前文件；角色删除清理独占绑定并回收子代理团队；译文角色卡图片正则渲染；空白 MCP 顶部可删除；MCP stdio 配置与运行、模型侧写入门禁与失败进程清理；PhotoCraft 统一 Craft CLI。
10. **文档与验证**：更新 `CHANGELOG.md`、`AGENTS.md`、中英文 README、`docs/tool-management.md`、本发布说明与三张 2.4.0 示意图，记录最终单测、构建、模拟器实测与未验证边界。

## 下载与安装

| 项目 | 内容 |
|---|---|
| 安装包 | `LuzzyRi-2.4.0.apk`（Android Debug APK，通用架构 arm64-v8a + x86_64） |
| 版本 | 2.4.0（versionCode 205） |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub`（调试构建后缀 `.debug`） |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 159,621,565 字节（约 152.2 MiB / 159.6 MB） |
| SHA-256 | `D4F93721B4F5BD77FDE583C491BBE239E9AB50C7886478E42D981B69E5ECB2EB` |

安装：下载 APK 后在 Android 设备上允许“安装未知应用”并安装。2.3.0 及更早版本可直接覆盖安装并保留本地数据，仍建议升级前自行备份。版本号由 2.3.0 升至 2.4.0（构建 205），数据库从 v45 升级到 v46，仅新增子代理团队表组；旧版头像与角色卡图片会在启动时迁移到受保护媒体目录并重写引用。APK 体积增大主要来自随包内置的 48 MB 完整技能包。

## 验证

- **单元测试**：`:ai:testDebugUnitTest` 382 项、`:app:testGithubDebugUnitTest` 1,610 项，合计 1,992 项，0 失败、1 项既有跳过。覆盖发送模式设置与插话判定、图生图参考图/会话归属隔离与托管登记、语义搜索按 NORMAL/RP 角色模式解析与未绑定不注册、FTS 中文 NEAR 与 rowid 索引、MCP stdio schema/模型侧所有路径写入门禁/配置密钥、技能 frontmatter/catalog/ZIP 根技能发现、受保护媒体结构化重写与引用保护、Room 45→46 迁移、RTK 白名单/落盘/UTF-8 预算、Agent Loop 工具配额/批次与缓存断点、子代理跨 Team 拒绝/会话删除清理/并发限额/幂等 Team 创建/任务板 CAS、Antheia 块解析/表格模型/任意行列操作与 CSV、提示块/任务/公式等。
- **构建核对**：`:app:assembleGithubDebug --no-daemon --no-configuration-cache` 成功；`aapt2 dump badging` 确认 `versionCode=205`、`versionName=2.4.0`、native-code `arm64-v8a` `x86_64`。
- **笔记实测**（模拟器 Android 35 x86_64）：Antheia 提示块、长文本换行与右对齐表格横向滚动、表格复制/CSV 导出入口、任务勾选、折叠详情、图片加载/原图查看/返回保持滚动位置、暗色主题、笔记搜索、手机横屏隐藏分栏、宽屏分栏与 260dp Mermaid 均正常；编辑页实测点击段落切换为源码块、其他块保持排版，点击表格进入单元格网格，焦点格源码编辑、Tab 跳到下一格并输入，点击图片只打开原图预览。
- **图生图实测**：真实图像模型先生成红苹果，再以 `reference_source=latest_generated` 生成绿苹果；两次 `draw_image_show` 均作为正文媒体展示，未出现重复大图。
- **子代理实测**：真实模型调用 `spawn_agent` 后经 `wait_agent` 完成，团队成员页显示 Completed，群聊出现完成报告；任务板新建、认领、完成、删除全链路成功。
- **位置实测**：模拟器注入上海坐标，授权后位置工具开关自动写回开启；`get_location` 返回 `31.230398, 121.473698`（精度约 5m），测试后恢复默认关闭。
- **设置与工具实测**：设置页无快速入门/赞助；排队/插话可切换并持久化；请求日志默认开启、关闭后持久化；主题双列卡片正常；技能页显示内置 `luzzy-distill-skill` 2.1.0（2019 文件 / 62.8 MB）；B 站与知识库副标题已更新；空白 MCP 可删除并显示 Stdio 字段；PhotoCraft 卡片统一显示未安装状态与大小。
- **已知边界**：技能元数据树写入/ZIP 冲突导入、MCP stdio 真实子进程握手、受保护媒体清理与删除角色级联的模拟器手工操作标 `NOT_RUN`（由单测/静态审查覆盖）；真机与多供应商实际网络/计费标 `NOT_RUN`；模拟器旧 HTML 面板会话生成时仍偶发 `libhwui.so` RenderThread 原生 SIGSEGV（2.2.0/2.3.0 同环境存在），真机 GPU 路径标 `NOT_RUN`。
- **多轮独立审查后补强**：子代理会话删除清理与并发互斥、Team 事务式幂等创建（禁止 REPLACE 覆盖级联）、stdio MCP 模型侧所有写入/试连路径均拒绝且失败路径销毁进程并写 Error、语义搜索按角色记忆模式绑定、受保护媒体共享引用保护与结构化迁移（头像仅在保存提交后清理旧文件）、Skill ZIP 根技能优先、Android 8–10 定位、子代理角色上下文/workspace_cwd 工具重建/群聊定向与 mailbox 游标去重/任务板编辑依赖改派、笔记块级所见即所得、表格任意行列增删/对齐与 CSV、Mermaid 自适应高度及完整展开均已落地并通过回归测试。

## 说明与链接

- 本次发布同时附带自制示意图（非应用截图）：`LuzzyRi-2.4.0-banner.png`、`LuzzyRi-2.4.0-hero.png`、`LuzzyRi-2.4.0-features.png`。
- 完整功能清单与验证记录见仓库 [CHANGELOG.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.0/CHANGELOG.md)；行为不变量见 [AGENTS.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.0/AGENTS.md)；工具协议见 [docs/tool-management.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.0/docs/tool-management.md)；UI 脚本排查见 [docs/ui-script-audit-2.3.0.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.0/docs/ui-script-audit-2.3.0.md)，PhotoCraft 当前契约见 [docs/photocraft.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.0/docs/photocraft.md)。
- 本版本沿用 2.0.0 的功能范围与边界：不包含本地大模型推理（llama.cpp / MNN 已退役）、独立媒体创作设置页与隐藏调试入口。2.4.0 已移除快速入门与赞助页。
- LuzzyRi 以 GNU Affero General Public License v3.0 授权，基于 RikkaHub 上游并包含 LuzzyRi 定制。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.0/LuzzyRi-2.4.0-banner.png" alt="LuzzyRi 2.4.0" width="100%">
</p>
