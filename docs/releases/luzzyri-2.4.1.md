<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-hero.png" alt="LuzzyRi 2.4.1 · 群聊成局，知识入书" width="100%">
</p>

# LuzzyRi 2.4.1 · 群聊成局，知识入书

**LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。** 你可以连接兼容服务商进行聊天，导入角色卡，创建多助手多角色群聊，分别管理 RP 会话记忆与普通角色记忆，在世界书中绑定角色并导入文件建立可嵌入召回的知识内容，并通过工作区、子代理团队、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.4.1（构建 206）完成三项小更新、两项重大更新与一次知识架构合并。** 本版本上线多助手多角色群聊；子代理与共享任务板按 DeepSeek Harness 架构补齐，并新增子代理设置页；世界书与知识库合并，删除前端知识库入口，只保留世界书工具；更新弹窗改为 Markdown 图文并走全镜像轮换；MCP 传输标签适配窄屏；笔记功能按计划彻底移除。2.4.0 的技能、图生图、语义搜索、位置、MCP stdio、日历、译文 HTML、UI 脚本、PhotoCraft 等能力全部保留。

---

## 2.4.1 更新了什么

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-features.png" alt="LuzzyRi 2.4.1 更新全景" width="100%">
</p>

<p align="center"><sub>2.4.1 更新全景（自制示意图，非应用截图）</sub></p>

- **多助手多角色群聊**：在角色清单中新建群聊（至少 2 名成员），层级等同于角色；默认使用首个成员的群聊头像与背景，可修改群名、共享提示词、头像、背景、发言模式、轮数、每成员独立供应商与模型、群级工具/MCP/Skill/预设/工作区，隐藏自定义请求设置。成员自身头像、提示词、UI 模板与世界书在群聊中不被改写，单独使用不受影响；群聊固定使用 RP 会话记忆。
- **两种发言模式**：顺序发言按成员顺序轮流；智能体自行判断为成员注入 `group_speak` / `group_pass`，由模型决定发言或 `PASS`，PASS 不产生空消息。其他成员的发言在上下文中投影为 `[From role: 名称]` 的合成 USER 参考消息，隐藏其思考链与工具细节，避免复读或抢话。
- **DSH 风格子代理与共享任务板**：支持 `subagent` / `wait_agent` / `wait_run` / `list_agents` / `send_message` / `interrupt_agent` 与共享任务板 `team_task_*`；深度、并行上限、默认模型、精确模型白名单与每步/超时/累计 token 预算可设置或透传；终态子代理可被 `send_message` 唤醒续接；任务板支持 CAS、owner/Lead 权限、依赖环拒绝与写入范围重叠提示。聊天页右上角的团队快捷按钮已移除，团队摘要条与 todo/目标同级呈现。
- **世界书 × 知识库合并**：删除前端知识库入口与页面，只保留世界书设置与 13 项 `worldbook_*` 工具。单条世界书勾选角色即完成绑定并同步旧会话；设置页内嵌知识内容分区，可导入文件/笔记/链接/目录、查看索引状态、重建与召回测试；嵌入模型默认跟随记忆设置并在显式模型失效时自动回退重建；自动召回注入最终正文尾部；删除世界书同步取消索引并清理知识内容，不会被启动迁移复活。
- **小更新**：更新弹窗支持 Markdown/图文分段渲染，图片与文字同源且按全部镜像轮换后回退 GitHub；MCP HTTP/SSE/Stdio 短标签适配窄屏；彻底删除笔记页、路由、编辑器/预览/附件/选择器、知识库本地笔记导入与 `note_*` 表（DB 46→47）。

## 2.4.1 本次更新

1. **多助手多角色群聊**：数据库 v48 新增 `group_chat_run` 持久化运行态；`GroupChatExecutor` 负责顺序/自判断发言、取消、恢复、单条回复重新生成保留其余轮次、作者快照与删除会话时取消等待；成员回复带 `finishedAt` 并保留工具/媒体等非思考链部件，确保 RP 记忆整理与富内容展示。旧预发布群成员标记启动时从 `presetMessages` 迁出至 `Assistant.groupMemberIds`。
2. **子代理对齐 DSH**：新增 `Settings.subAgentSettings`（递归深度 0–8、活跃上限 1–64、默认模型路由、精确模型白名单）；`ProviderSubAgentExecutor` 跟踪累计 token 预算；`SubAgentCoordinator` 在取消/中断路径以 `NonCancellable` 写终态，并支持 `send_message` 唤醒终态子代理生成后续 run；新增子代理设置页与完整团队工具集，任务板与 todo/目标同级。
3. **世界书吸收知识库**：删除独立知识库页面/路由；`worldbook_*` 仅按 `assistant.lorebookIds` 校验权限；世界书页支持角色绑定并同步旧会话快照，内嵌知识内容导入与召回测试；嵌入模型默认跟随记忆设置，失效显式模型自动清除并重建；世界书删除时取消对应索引任务、清理数据库与目录文件。
4. **更新弹窗图文**：Release 正文按 Markdown 分段渲染，图片加载使用与 APK 下载一致的镜像列表轮换 + GitHub 官网兜底，只接受白名单 HTTPS release 资产地址，响应限 8 MiB 并限制缓存总字节。
5. **MCP 窄屏与笔记移除**：MCP 传输名称改短标签；本地笔记相关 UI、路由、编辑器/预览/附件、笔记选择器、知识库导入副本、备份/测试引用与数据表全部删除，DB 46→47 迁移；数据库 47→48 再新增群聊运行表并扩展子代理运行字段。
6. **审查与补强**：由 DeepSeek 与 GPT Sol 两个独立子代理并行只读审查本轮改动，修复群聊删除竞态与重新生成截断、群聊回复缺完成时间、终态子代理消息不唤醒、取消状态未落库、世界书绑定不同步旧会话与删除后复活、更新弹窗图片无上限等高优先级问题，并补回归用例。

## 下载与安装

| 项目 | 内容 |
|---|---|
| 安装包 | `LuzzyRi-2.4.1.apk`（Android Debug APK，通用架构 arm64-v8a + x86_64） |
| 版本 | 2.4.1（versionCode 206） |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub`（调试构建后缀 `.debug`） |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 159,559,877 字节（约 152.2 MiB / 159.6 MB） |
| SHA-256 | `C8A60BC6F6683218B9F842449379B21A73CB5D481FB25810A687749939648E00` |

安装：下载 APK 后在 Android 设备上允许“安装未知应用”并安装。2.4.0 及更早版本可直接覆盖安装并保留本地数据，仍建议升级前自行备份。版本号由 2.4.0 升至 2.4.1（构建 206），数据库由 v46 升至 v48；旧知识库会在启动时迁移为同名世界书并保留角色绑定，旧群聊预发布数据自动迁移。

## 验证

- **单元测试**：`:app:testGithubDebugUnitTest` 1,623 项、`:ai:testDebugUnitTest` 382 项，合计 2,005 项，0 失败、1 项既有跳过。覆盖群聊成员存储与投影、子代理终态唤醒/取消落库/模型续接、世界书迁移与嵌入模型回退、更新弹窗策略与图片白名单等回归用例。
- **构建核对**：`:app:assembleGithubDebug --no-daemon --no-configuration-cache` 成功；`aapt2 dump badging` 确认 `versionCode=206`、`versionName=2.4.1`、native-code `arm64-v8a` `x86_64`。
- **模拟器实测**（Android 35 x86_64，`emulator-5554`）：新建多角色群聊（鹿溪 + 莱昂哈特），验证默认头像/背景取首成员、设置页完整项、顺序发言与自判断（含全员 PASS 无空消息）、作者头像/名字正确且不复读投影、消息重生成；鹿溪会话真实模型调用 `subagent` 与 `wait_run` 完成且创建共享任务，底部摘要条与任务板三页签正常；旧知识库 `ScanKB` 等迁移为同名世界书并保留条目与分块，切换记忆嵌入模型后自动跟随、失效显式模型自动清除并重建，召回测试返回真实命中；设置页无笔记/知识库入口，子代理设置页可设置，MCP 传输短标签单行无溢出。
- **已知边界**：Operit2/openhanako 的群聊对齐与 DSH 子代理对齐基于本地研究材料及源码摘录，未运行上游插件/Node Runtime；旧知识库分组数据仍在库中但无前端入口；群聊成员非文本结构化部件沿用通用消息组件渲染，画图/工作区群聊端到端标 `NOT_RUN`；真机与多供应商计费/弱网未测；更新弹窗端到端需等待 v2.4.1 Release 上线后可验证。

## 说明与链接

- 本次发布同时附带自制示意图（非应用截图）：`LuzzyRi-2.4.1-hero.png`、`LuzzyRi-2.4.1-features.png`、`LuzzyRi-2.4.1-banner.png`。
- 完整功能清单与验证记录见仓库 [CHANGELOG.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.1/CHANGELOG.md)；行为不变量见 [AGENTS.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.1/AGENTS.md)；工具协议见 [docs/tool-management.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.4.1/docs/tool-management.md)。
- 沿用 2.0.0 以来的边界：不包含本地大模型推理（llama.cpp / MNN 已退役）、独立媒体创作设置页与隐藏调试入口；快速入门、赞助与本地笔记已移除。
- LuzzyRi 以 GNU Affero General Public License v3.0 授权，基于 RikkaHub 上游并包含 LuzzyRi 定制。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-banner.png" alt="LuzzyRi 2.4.1" width="100%">
</p>
