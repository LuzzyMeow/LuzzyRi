# 文档索引

LuzzyRi 项目文档入口（README「项目结构」中声明的 `docs/00_INDEX.md`）。

- 路径相对于 `docs/` 目录。
- 状态：`生效` = 与当前代码一致、可据此实现；`设计稿` = 已评审但未实现；`历史` = 仅追溯。
- 本索引不收录自身，不收录纯图片资源目录（`img/`、`readme/`、`sponsors/`）中的单张图片。

## 架构与开发

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `references/chat-generation-pipeline.md` | 架构 | 从用户发送消息到 AI 回复完成的完整数据流：`ChatService` / `ConversationSession` / `GenerationHandler` / 输入输出 Transformer 的核心类与阶段 | 生效 | chat, pipeline, transformer |
| `knowledge-base-design.md` | 设计 | 知识库后端历史设计：Room 表、解析与分段、向量召回、WorkManager 代次索引与诊断。2.4.1 起知识内容并入世界书，前端入口已删除；当前行为见 `AGENTS.md` 与代码 | 历史（已合并入世界书） | knowledge-base, rag, room, embedding, worldbook |
| `knowledge-base-ui.md` | 设计 | 知识库前端历史设计。2.4.1 起入口/列表/详情页已删除，知识内容分区位于世界书设置内；当前 UI 见 `ui/components/knowledge/WorldbookKnowledgeSection.kt` | 历史（已合并入世界书） | knowledge-base, compose, ui, navigation, worldbook |
| `tool-management.md` | 协议 | 对话内世界书（含世界书知识内容）、Skill、MCP、助手、主题构建与 B 站工具的参数语义、字段可空性、分页、版本冲突、脱敏、删除恢复和错误码 | 生效 | tools, worldbook, knowledge, skill, mcp, assistant, theme, bilibili |

## 参考资料

| 路径 | 类别 | 简述 | 状态 | 标签 |
|---|---|---|---|---|
| `readme/` | 资源 | README 使用的 banner、架构图与首页截图 | 生效 | readme, assets |
| `img/` | 资源 | 功能展示截图（聊天、模型、供应商、角色、桌面端） | 生效 | screenshots |
| `sponsors/` | 资源 | 赞助商 logo | 生效 | sponsors |
| `donate.png`、`icon.png` | 资源 | 应用图标与赞助二维码 | 生效 | assets |
