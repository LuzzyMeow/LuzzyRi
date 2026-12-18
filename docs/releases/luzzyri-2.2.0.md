<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.2.0/LuzzyRi-2.2.0-hero.png" alt="LuzzyRi 2.2.0 · 外部分享会话化与压缩包安全解析" width="100%">
</p>

# LuzzyRi 2.2.0 · 外部分享会话化、压缩包安全解析与 KV 缓存

**LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。** 你可以连接兼容服务商进行聊天，导入角色卡，分别管理 RP 会话记忆与普通角色记忆，在独立知识库中整理和检索资料，用本地 Markdown 笔记记录想法，并通过工作区、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.2.0（构建 203）是一次围绕输入链路与上下文效率的更新。** 外部分享现在可以同时选择角色与会话，多次分享会聚合到同一份草稿，选“新会话”也不会反复新建；压缩包与二进制附件改为有界解析，原始字节不再整包进入模型上下文；AgentLoop 按 DSH PTC 语义收紧了工具顺序、输出预算、重试与取消；KV 前缀缓存补齐了稳定前缀、缓存键与命中统计。2.1.x 的 RP 回复去重、2.0.0 的聊天、双模式记忆、独立知识库、本地笔记、工作区、Craft、画图与 B 站能力全部保留。

---

## 2.2.0 更新了什么

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.2.0/LuzzyRi-2.2.0-features.png" alt="LuzzyRi 2.2.0 功能与链路更新全景" width="100%">
</p>

<p align="center"><sub>2.2.0 更新全景（自制示意图，非应用截图）</sub></p>

- **外部分享可选会话**：分享页在角色之外新增会话选择。选已有会话时，本次文本与文件追加到该会话输入草稿，不自动发送；选新会话时，同一角色复用同一个 pending conversationId，多次分享持续追加，首次真正发送才创建持久会话。
- **草稿跨进程保留**：`ChatDraftStore` 把草稿、附件与归属写入 `chat_text_drafts`，应用重建后仍可复用；聊天页在 `ON_RESUME` 合并外部新增内容，发送后或删除会话时清理草稿与未被消息引用的上传文件。
- **压缩包不再整包进上下文**：新增 `DocumentAttachmentReader`，文本、PDF、Office、EPUB、ZIP/TAR/GZIP 与二进制按类型分别处理。压缩包只输出有界条目清单与文本预览，绝对路径、`..` 穿越、嵌套压缩包与异常压缩比只标注、不展开。
- **AgentLoop 对齐 DSH PTC**：工具调用与结果按模型返回顺序成对回注，中间输出受预算裁剪，重试只重放当前步骤，取消时清理挂起工具并保留已提交内容，流式增量与最终消息只提交一次。
- **KV 缓存更稳**：同一会话跨步骤复用稳定 system、工具 schema 与工具顺序；时间、工作区目录等易变信息移到消息后缀；OpenAI 发送绑定会话的 `prompt_cache_key`，Claude 在稳定断点写入 `cache_control`，各协议缓存命中 token 透传到界面。

## 2.2.0 本次更新

1. **外部分享：角色 + 会话，多步聚合到同一草稿**：分享目标页可自由选择角色和会话；已有会话把文本与文件追加到输入草稿，不自动发送；新会话按角色复用同一个 pending 槽位，避免每次分享都创建新会话。草稿按 `sourceKey`/URL 去重，同源文件重复分享只保留一份并清理多余上传副本，不同文件按顺序保留。坏文件独立失败、可重试，不阻断其他文件；文本按换行追加。角色与会话归属强校验，跨角色/会话不会混挂附件。分享页只提交尚未提交的增量，改选会话不会重复挂载旧附件。
2. **草稿持久化与清理**：`ChatDraftStore` 通过 `chat_text_drafts` 持久化草稿、附件、目标角色与会话；聊天页恢复时合并外部追加；删除角色时清理该角色的 pending 草稿；发送后清理草稿与未被消息引用的上传文件。pending 角色被删除时，空草稿释放失效指针并按普通新会话继续，只有仍有附件/文本时才明确阻断。
3. **压缩包与二进制附件有界解析**：ZIP/TAR/GZIP 扫描最多 4096 项、列出 100 项、解压声明总量 256 MiB、单条目 128 MiB、预览最多 8 项 / 32 KiB / 4k 字符；普通文本按 512 KiB / 60k 字符读取；单个可解析文档限制 64 MiB；`DocumentAsPromptTransformer` 总预算 120k 字符并对重复附件去重。压缩包和二进制原始字节不会进入模型 prompt，也不会被原样发送给供应商。
4. **AgentLoop 与工具输出预算**：每步请求使用稳定前缀与追加式历史；工具调用及结果按模型返回顺序成对追加；每步最多回注 16 个图片/文档等非文本 part，估算合计 32 MiB，超出以文字说明替代；MCP 单图 20 MiB、单次合计 32 MiB、最多保留 16 张，超大 GIF 在编码前拒绝；被预算裁掉的临时媒体通过 `FilesManager` 清理上传副本与托管记录。失败或中断后工具历史保持成对可继续，取消保留已交付内容。
5. **KV 上下文缓存**：工作区当前目录与目录级 `AGENTS.md` 改为消息尾部合成上下文，切换目录不再改写 system 前缀；时间、提醒等易变信息放后缀并按需去重；OpenAI Chat Completions 发送 `prompt_cache_key` 与 `X-Session-ID`，键为 conversation UUID + 角色/模型 SHA-256 前缀，总长不超过 64 字符；Responses 的缓存键只对官方 OpenAI、xAI 与 ChatGPT Codex 等声明支持的主机发送；Gemini 沿用自身缓存字段。
6. **缓存命中可观测**：各协议解析 `cached_tokens`、`cached_read_tokens`、`cache_read_input_tokens` 等 usage 并透传到界面统计；缓存键绑定会话/角色/模型且不随机生成，不打印密钥或敏感内容。RP 去重约束从 system 移到当前 user 末尾，避免每步改变系统前缀。
7. **文档、图文与验证**：同步更新 `CHANGELOG.md`、`AGENTS.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md`、`docs/tool-management.md`，新增 2.2.0 Release 图文与校验信息。

## 下载与安装

| 项目 | 内容 |
|---|---|
| 安装包 | `LuzzyRi-2.2.0.apk`（Android Debug APK，通用架构） |
| 版本 | 2.2.0（versionCode 203） |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub`（调试构建后缀 `.debug`） |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 109,397,610 字节（约 104.3 MB） |
| SHA-256 | `03099c804cb042e51b1a5093341f4ce0565215fb067a0a319b1e5d5476f4e9b0` |

安装：下载 APK 后在 Android 设备上允许“安装未知应用”并安装。2.1.x 及 2.0.0 用户可直接覆盖安装并保留本地数据，仍建议升级前自行备份。版本号由 2.1.1 升至 2.2.0（构建 203），数据格式与已有会话保持兼容。

## 验证

- **单元测试**：`:ai:testDebugUnitTest` 374 项通过；`:app:testGithubDebugUnitTest` 共 1,483 项、1 项跳过、0 失败。新增覆盖压缩包有界解析/危险路径/压缩炸弹、草稿追加与 pending 复用、非文本工具预算与临时媒体清理、pending 角色清理、AgentLoop 工具顺序/取消/重试、工作区 cwd 尾部提示、Responses 缓存键 host 能力、KV 前缀稳定性与缓存键绑定/usage 解析。
- **构建核对**：`:app:assembleGithubDebug` 成功，`aapt2 dump badging` 确认 `versionCode=203`、`versionName=2.2.0`。
- **模拟器实测**（Android 35 x86_64，`medium_phone`）：从系统文件管理器真实分享 zip 到 LuzzyRi，分享页同时显示角色与会话；选 Milian 的“新会话”后草稿显示附件但未发送，再次分享复用同一 pending conversationId 并追加；选已有会话“雨夜空屋疑声”可追加到该会话草稿且不自动发送，移除附件后草稿与上传副本一并清理。3 个 zip 一次发送后模型约 8 秒内响应，回复正常流式输出，`usage` 显示 17,792 cached tokens，重生成请求显示 18,688 cached tokens。
- **2.2.0 复验**：同一已有会话分两次分享 `sample_files.zip` / `nested.zip` 与两段文本，均追加到同一草稿且未自动发送；发送后模型完成回复，界面显示 25.5K 上下文（上一请求 cached 17.0K），发送后草稿清空。同一角色“新会话”连续两次分享复用同一 pending 草稿，发送后只生成一个会话（自动标题“地铁偶遇搭讪”），回复完成且草稿清空，logcat 无应用崩溃。
- **已知环境问题**：Milian 会话的回复完成渲染阶段多次出现模拟器 `RenderThread` 在 `libhwui.so` 的 `GLFunctorDrawable` 路径 SIGSEGV；重启应用后用户消息仍在，重新生成可完成。同一 2.2.0 版本下鹿溪普通会话多次正常完成（37.8K / 37.9K 上下文），未复现该崩溃。判断为模拟器图形栈问题而非应用 Kotlin 异常；真机 GPU 路径未测，标 `NOT_RUN`。

## 说明与链接

- 本次发布同时附带自制示意图（非应用截图）：`LuzzyRi-2.2.0-banner.png`、`LuzzyRi-2.2.0-hero.png`、`LuzzyRi-2.2.0-features.png`。
- 完整功能清单、升级说明与验证记录见仓库 [CHANGELOG.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.2.0/CHANGELOG.md)；项目介绍见 [README.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.2.0/README.md)；对话内工具协议见 [docs/tool-management.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.2.0/docs/tool-management.md)。
- 外部分享的“新会话”草稿只复用同一个 pending 槽位，首次发送才落库；不同角色使用独立槽位，不会互相混挂附件。压缩包只提供有界元信息与预览，模型需要具体内容时应通过工作区工具按需读取。
- 本版本沿用 2.0.0 的功能范围与边界：不包含本地大模型推理（llama.cpp / MNN 已退役）、独立媒体创作设置页与隐藏调试入口。
- LuzzyRi 以 GNU Affero General Public License v3.0 授权，基于 RikkaHub 上游并包含 LuzzyRi 定制。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.2.0/LuzzyRi-2.2.0-banner.png" alt="LuzzyRi 2.2.0" width="100%">
</p>
