<p align="center">
  <img src="docs/readme/banner.png" alt="LuzzyRi" width="100%">
</p>

<h1 align="center">LuzzyRi</h1>

<p align="center">
  <strong>Android 上的 AI 聊天、角色记忆与个人知识工作空间</strong><br>
  把多家模型、角色卡、记忆、知识库与本地 Markdown 笔记放在同一处。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.2.6-566b76?style=for-the-badge" alt="版本 1.2.6">
  <img src="https://img.shields.io/badge/build-143-788d85?style=for-the-badge" alt="构建 143">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0 及以上">
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/license-AGPL--3.0-477e9b?style=for-the-badge" alt="AGPL-3.0">
</p>

<p align="center">
  <a href="#功能一览">功能一览</a> ·
  <a href="#聊天与角色">聊天与角色</a> ·
  <a href="#记忆与知识库">记忆与知识库</a> ·
  <a href="#markdown-笔记">Markdown 笔记</a> ·
  <a href="#下载">下载</a> ·
  <a href="#开发">开发</a>
</p>

---

## LuzzyRi 1.2.6 · 143

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。你可以连接兼容服务商进行聊天，导入角色卡，分别管理 RP 会话记忆与普通角色记忆，并在独立知识库和本地笔记中整理资料。

<p align="center">
  <img src="docs/readme/icon.png" alt="LuzzyRi 应用图标" width="112">
</p>

<p align="center"><sub>产品与数据流示意图，非应用界面截图</sub></p>

<p align="center">
  <img src="docs/readme/architecture.svg" alt="LuzzyRi 产品功能与数据流示意图" width="100%">
</p>

## 界面预览

<p align="center">
  <img src="docs/readme/theme-warm-gray.png" alt="暖灰浅色主题" width="240">
  <img src="docs/readme/theme-warm-gray-dark.png" alt="暖灰深色主题" width="240">
  <img src="docs/readme/notes-preview.png" alt="Markdown 笔记预览" width="240">
</p>

<p align="center"><sub>暖灰浅色、暖灰深色与 Markdown 笔记预览</sub></p>

## 功能一览

| 区域 | 当前能力 |
|---|---|
| **聊天与角色** | 流式聊天、RP 分析、记忆召回与工具调用时间线、角色卡导入、CharX HTML 设定卡样式与条件宏、会话标题编辑与动态更新、对话分支。 |
| **模型与服务商** | 配置 OpenAI 兼容、Google、Anthropic 等服务；内置聚合服务支持多 API Key、协议选择、轮换与使用限制。模型能力按服务商配置提供。 |
| **RP 与普通记忆** | RP 模式按会话保存逐轮总结与召回，NORMAL 模式按角色管理记忆。支持记忆整理、召回测试，以及在聊天菜单中快速浏览角色或会话记忆。 |
| **知识库** | 导入文档、PDF、图片、网页内容及本地笔记副本，配置分段与嵌入模型，后台建立向量索引，并按库设置进行向量召回测试。角色可绑定知识库并使用受绑定范围约束的知识库工具。 |
| **本地 Markdown 笔记** | 离线编辑和预览 Markdown，管理目录、标签、搜索、双链、反向链接、附件、修订与回收站；支持 Markdown 文件/文件夹导入以及 ZIP 备份和恢复。 |
| **工具与工作区** | 按角色启用内置工具、搜索、MCP 与工作区能力。已启用工具可直接调用。工作区文件可在聊天抽屉中展开、预览和分享。 |
| **外观与交互** | Luzzy 暖灰主题，支持浅色与深色模式；括号文字高亮和可调聊天背景。 |
| **外部文件分享** | 可从其他 Android 应用发送单个或多个文件，并继续把后续分享追加到同一新会话草稿。 |
| **B 站视频工具** | 角色可启用只读视频信息与字幕读取，字幕需要在应用内登录，并可作为聊天附件导出。 |

## 聊天与角色

LuzzyRi 支持 OpenAI Chat Completions 与 Responses、Google Gemini、Anthropic Messages 等接口。STA1N 与 SSLL 的内置配置支持按 API Key 选择协议，并可设置并发和消费限制。可接入其他符合相应协议的服务商。

导入角色卡后，可以使用角色描述、首条消息和角色卡资源。选择 RP 记忆时，应用按角色卡导入规则提供相应预设和工具默认值。鹿溪是应用提供的默认角色之一，其固定工作区和部分默认工具遵循应用内的锁定规则。

聊天工具调用使用应用内受限工具管线。工作区文件操作、搜索、MCP 与知识库访问均受当前角色启用项和数据绑定范围控制。知识库内容、网页结果、字幕和其他外部文本作为不可信输入处理。

## 记忆与知识库

RP 与 NORMAL 是两套独立记忆模式。RP 记忆按会话保存逐轮总结与可选向量，NORMAL 记忆按角色保存 Markdown 记忆及其来源。启用嵌入模型后可进行相似度召回；没有可用的嵌入模型时不会把记忆标记为已向量化。

知识库与角色记忆分开存储。索引任务在后台执行，整轮索引成功后才切换到新一代索引，失败时保留先前可用的索引。知识库支持纯向量余弦召回，可设置 Top K 和相似度阈值。当前没有关键词/混合检索或重排功能，也不会自动把知识库召回注入每轮聊天。

文档和现代 Office 文件解析后按文本分块建立索引。选用 Gemini Developer API 的 gemini-embedding-2 后，超过 6 页或 12 MiB 的 PDF 逐页建立视觉向量，大尺寸 JPG、PNG 用重叠图块建立视觉向量。每个分片归入同一文件，全部完成后才切换索引。知识库单文件导入上限为 50 MiB。索引错误会显示在知识库或条目状态中。

## Markdown 笔记

笔记保存在应用本地数据库与私有附件目录中，不要求联网。编辑器支持 Markdown 正文、标签、目录管理、全文子串搜索、<code>[[双链]]</code>、反向链接、附件、撤销/重做、修订恢复和回收站。支持 Markdown 文件或文件夹导入，并可通过 ZIP 备份导出和恢复笔记。

笔记与知识库保持独立。将笔记导入知识库会创建知识库副本，之后需要由知识库自己的索引任务处理；本地笔记的后续修改不会自动同步到该副本。

## 下载

从 [GitHub Releases](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v1.2.6) 下载 **LuzzyRi-1.2.6.apk**。当前版本为 **1.2.6，versionCode 143**，提供 Android Debug APK。

最低系统版本为 Android 8.0（API 26）。

## 开发

项目使用 Jetpack Compose、Kotlin、JDK 21、Gradle 9.6.0 与 Android Gradle Plugin 9.4.0。当前项目维护的构建入口为 <code>:app:assembleGithubDebug</code>。

<pre><code>git clone https://github.com/LuzzyMeow/LuzzyRi.git
cd LuzzyRi
./gradlew :app:assembleGithubDebug --no-daemon --no-configuration-cache</code></pre>

Windows 环境使用 <code>gradlew.bat</code>。机器上若未配置 Android SDK 路径，可在本地 <code>local.properties</code> 指定 SDK 目录。

| 目录 | 内容 |
|---|---|
| <code>app/</code> | Android 应用界面、聊天、角色、记忆、知识库和笔记 |
| <code>ai/</code> | 模型接口与 AI 调用逻辑 |
| <code>document/</code>、<code>search/</code>、<code>speech/</code>、<code>mediagen/</code> | 文档解析、搜索、语音与媒体能力模块 |
| <code>workspace/</code>、<code>terminal/</code>、<code>web/</code> | 工作区、终端与 Web 能力 |
| <code>docs/</code> | 项目文档、图片与 README 视觉素材 |

## 许可与致谢

LuzzyRi 以 [GNU Affero General Public License v3.0](LICENSE) 授权。项目基于 RikkaHub 上游并包含 LuzzyRi 定制。
