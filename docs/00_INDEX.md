# 文档索引

LuzzyRi 项目文档入口（README「项目结构」中声明的 `docs/00_INDEX.md`）。

- 路径相对于 `docs/` 目录。
- 状态：`生效` = 与当前代码一致、可据此实现；`设计稿` = 已评审但未实现；`待发布` = 最终构建已完成，素材、发布授权或正式发布尚未完成；`历史` = 仅追溯。
- 本索引不收录自身，不收录纯图片资源目录（`img/`、`readme/`、`sponsors/`）中的单张图片。

## 架构与开发

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `references/chat-generation-pipeline.md` | 架构 | 从用户发送消息到 AI 回复完成的完整数据流：`ChatService` / `ConversationSession` / `GenerationHandler` / 输入输出 Transformer 的核心类与阶段 | 生效 | chat, pipeline, transformer |
| `dynamic-tools.md` | 架构 | NORMAL 动态工具发现的调研来源、固定 meta-tools 设计、检索/加载/调用、审批与恢复、RP gate、缓存影响和验证方法 | 生效 | tools, agent, normal, rp, cache |
| `knowledge-base-design.md` | 设计 | 知识库后端历史设计：Room 表、解析与分段、向量召回、WorkManager 代次索引与诊断。2.4.1 起知识内容并入世界书，前端入口已删除；当前行为见 `AGENTS.md` 与代码 | 历史（已合并入世界书） | knowledge-base, rag, room, embedding, worldbook |
| `knowledge-base-ui.md` | 设计 | 知识库前端历史设计。2.4.1 起入口/列表/详情页已删除，知识内容分区位于世界书设置内；当前 UI 见 `ui/components/knowledge/WorldbookKnowledgeSection.kt` | 历史（已合并入世界书） | knowledge-base, compose, ui, navigation, worldbook |
| `tool-management.md` | 协议 | 对话内世界书（含世界书知识内容）、Skill、MCP、助手、主题构建与 B 站工具的参数语义、字段可空性、分页、版本冲突、脱敏、删除恢复和错误码 | 生效 | tools, worldbook, knowledge, skill, mcp, assistant, theme, bilibili |
| `photocraft.md` | 工具契约 | PhotoCraft 现行 Craft 清单安装、Rootfs CLI、`craft_read` / `craft_run` 映射及验证边界 | 生效 | craft, photocraft |
| `photocraft-2.3.0.md` | 工具契约 | PhotoCraft 2.3.0 专属后端路径与 CLI 记录；2.4.0 起被统一 Craft 接入取代 | 历史 | craft, photocraft |
| `ui-script-audit-2.3.0.md` | 审查记录 | UI 脚本读写竞态、背景资源、CharX 查找和交互提交问题的修复审查 | 历史 | ui-script, audit, performance |

## TRPG

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `trpg/v2.6.1-complete-chain.md` | 范围与证据 | v2.6.1 TRPG 完整单机游戏链、聊天页同款界面迁移、更新下载与实机验证记录 | 生效 | trpg, 2.6.1, evidence |
| `trpg/v2.6.0-g1-scope.md` | 历史边界 | v2.6.0 TRPG G1 内部主链交付范围（v2.6.1 已扩展为完整游戏链） | 历史 | trpg, g1, scope |
| `trpg/v2.6.0-test-evidence.md` | 历史证据 | v2.6.0 单测、迁移与设备烟测记录 | 历史 | trpg, g1, evidence |

## 发布说明

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `releases/luzzyri-2.6.1.md` | 发布说明 | v2.6.1 雾港全链跑团、聊天页同款 TRPG UI、多线程后台更新下载与旧版签名恢复 | 待发布 | release, 2.6.1 |
| `releases/luzzyri-2.6.0.md` | 发布说明 | v2.6.0 绘图工作室、玻璃交互与 TRPG 内部主链；该版本的 Release 已由 owner 删除，签名问题在 2.6.1 修正 | 历史 | release, 2.6.0 |
| `releases/luzzyri-2.5.3.md` | 发布说明 | v2.5.3 表情标签映射、快速模型多 Key 与通用回复保护 | 已发布 | release, 2.5.3 |
| `releases/luzzyri-2.5.2.md` | 发布说明 | v2.5.2 RP-Hub 预设迁移、RP 增强/去重删除、快速模型换钥、Gemini 抗截断、模型分组与助手技能工具 | 已发布 | release, 2.5.2 |
| `releases/luzzyri-2.5.1.md` | 发布说明 | v2.5.1 群聊设置对齐、输入模态与最终 APK 定向设备复测记录 | 已发布 | release, 2.5.1 |
| `releases/luzzyri-2.5.0.md` | 发布说明 | v2.5.0 更新摘要、图文附件、versionCode/APK 哈希（含 2026-12-22 更新检测去缓存同版本热修）及设备复验记录 | 已发布 | release, 2.5.0 |
| `releases/luzzyri-2.4.1.md` | 发布说明 | v2.4.1 群聊、子代理与世界书知识合并的发布说明及验证记录 | 历史 | release, 2.4.1 |
| `releases/luzzyri-2.4.0.md` | 发布说明 | v2.4.0 技能、子代理、工作区与 Craft 更新说明 | 历史 | release, 2.4.0 |
| `releases/luzzyri-2.3.0.md` | 发布说明 | v2.3.0 日历、译文 HTML、UI 脚本与 PhotoCraft 说明 | 历史 | release, 2.3.0 |
| `releases/luzzyri-2.2.0.md` | 发布说明 | v2.2.0 外部分享、归档解析与上下文缓存说明 | 历史 | release, 2.2.0 |

## 参考资料

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `readme/` | 资源 | README 使用的 banner、架构图与首页截图 | 生效 | readme, assets |
| `img/` | 资源 | 功能展示截图（聊天、模型、供应商、角色、桌面端） | 生效 | screenshots |
| `sponsors/` | 资源 | 赞助商 logo | 生效 | sponsors |
| `donate.png`、`icon.png` | 资源 | 应用图标与赞助二维码 | 生效 | assets |
