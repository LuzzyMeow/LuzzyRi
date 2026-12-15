<p align="center">
  <img src="docs/readme/banner.png" alt="LuzzyRi banner" width="100%">
</p>

<h1 align="center">LuzzyRi</h1>

<p align="center">
  <b>本地优先的 Android AI 聊天与角色工作空间</b><br/>
  把远端大模型、本机 llama.cpp、角色记忆、工具调用与工作区放进同一个应用。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.2.1-7c3aed?style=for-the-badge" alt="version">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="android">
  <img src="https://img.shields.io/badge/Kotlin-2.4-7f52ff?style=for-the-badge&logo=kotlin&logoColor=white" alt="kotlin">
  <img src="https://img.shields.io/badge/Compose-Material%203-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="compose">
  <img src="https://img.shields.io/badge/llama.cpp-v1.1.1-000000?style=for-the-badge" alt="llama.cpp">
  <img src="https://img.shields.io/badge/License-AGPL--3.0-blue?style=for-the-badge" alt="license">
</p>

<p align="center">
  <a href="#功能亮点">功能</a> ·
  <a href="#本地推理-llamacpp">本地推理</a> ·
  <a href="#模型中心">模型中心</a> ·
  <a href="#截图">截图</a> ·
  <a href="#下载与安装">下载</a> ·
  <a href="#从源码构建">构建</a> ·
  <a href="#项目结构">结构</a>
</p>

---

## 截图

<p align="center">
  <img src="docs/readme/screenshot-home.png" alt="LuzzyRi 首页" width="320">
</p>

<p align="center"><sub>首页：默认助手「鹿溪」、模型配置、聊天历史、角色库与工作区</sub></p>

---

## 功能亮点

| 模块 | 你能做什么 |
|---|---|
| 💬 **多模型聊天** | 接入 OpenAI Chat / Responses、Gemini、Claude、ChatGPT 与任意兼容 API；多 Key 轮换、协议分发、流式输出、工具调用与推理等级 |
| 🧠 **本地推理（llama.cpp）** | 下载 GGUF 模型到本机离线推理：Qwen3 0.6B 等 20+ 聊天模型；支持流式、取消、释放；`Qwen3-Embedding 0.6B` 本地嵌入 |
| 🗂 **模型中心** | 类似 Model Hub 的界面：**发现**（搜索 hf-mirror 上的 GGUF 模型、查看量化文件/README/作者头像/各下载源可用性）与**本机**（已装模型、体积、删除、在聊天中使用） |
| ⬇️ **下载管理** | 多源回退 `hf-mirror → HuggingFace → ModelScope`；SHA-256 + 大小双校验；HTTP Range 断点续传；**暂停 / 继续 / 删除**；空间与本地写入错误分类保护 |
| 🪄 **Lumina 流光吐字** | 流式回复的流光渐变、入场模糊与光晕拖尾：字素级吐字（约 30 字/秒 + 1.2s 追赶上限）、柔和/流光/华彩三预设，可在 设置 → 偏好 → 界面 开关 |
| 🧾 **文件编辑卡片** | 聊天中同一条回复的所有文件写入/编辑聚合为「已编辑 N 个文件 +A −D」卡片：查看变更、逐文件增删、收起、撤销 |
| 🧠 **记忆系统** | `RP`（单会话逐轮总结）与 `NORMAL`（角色级记忆库）两种模式；NORMAL 支持自动整理（阈值 3 轮、120s 超时、5 分钟冷却、每小时上限 6 次，防后台死循环）与**嵌入召回 Top-K 搜索** |
| ✅ **动态验证** | 本地 backend 无需 API Key：用已安装的本地聊天模型（默认 `Qwen3.5-2B`）与本地嵌入模型做流式/范数/相似度验证 |
| 🧰 **工具 & 工作区** | 工作区读写/终端/搜索、MCP、本地工具（含 B 站视频字幕等）、默认助手「鹿溪」的固定工具策略 |
| 🔄 **更新检测** | 启动检查 `LuzzyMeow/LuzzyRi` 的 GitHub Releases：镜像轮换（`gh-proxy.com` 等）→ 直连回退；从 `LuzzyRi-<version>-debug.apk` 提取版本，仅更高版本弹窗，可忽略 24 小时 |
| 🎨 **外观** | Material 3 Expressive、动态取色与多套主题预设、对话背景、应用图标与提供商图标匹配 |

---

## 本地推理（llama.cpp）

<p align="center">
  <img src="docs/readme/architecture.svg" alt="LuzzyRi architecture" width="100%">
</p>

- **引擎**：`llama.cpp` 固定 `v1.1.1`（提交 `1579b02545274244eb159d204218d8dfab37baf0`），作为 git 子模块位于 `ai/src/main/cpp/third_party/llama.cpp`（GitCode 匿名镜像），以 NDK + CMake 3.22.1 静态链入 `libllamacpp_jni.so`，ABI 为 `arm64-v8a` 与 `x86_64`。
- **聊天**：GGUF 加载、`llama_chat_apply_template` 对话模板、逐 token 流式回调、取消（原子标志）与释放、上下文/线程参数；错误码映射到统一 `LlamaCppError`。
- **嵌入**：`Qwen3-Embedding-0.6B-Q8_0.gguf`（639,150,592 字节，`sha256 06507c7b…c3e439`）实测 **pooling = LAST (3)**（取自模型元数据）、**1024 维**、**L2 范数 ≈ 1**、同文本余弦相似度 **1.0**。
- **模型目录**：26 条 llama.cpp 聊天模型（如 `Qwen3 0.6B`、`Qwen3.5 0.8B/2B/4B`、`Qwen3 4B/8B`、`Qwen2.5-Coder` 系列、`Llama 3.2`、`Gemma 3`、`SmolLM` 系列等）+ `Qwen3 Embedding 0.6B`；每条固定仓库/版本/文件名/SHA-256/大小/许可证。
- **下载源**：默认 **hf-mirror → HuggingFace → ModelScope**，按条目使用各自仓库与 revision（HF/镜像用 `main`，ModelScope 用 `master`），失败自动回退下一个源。

---

## 模型中心

- **发现**：关键词搜索（hf-mirror `/api/models?search=…&filter=gguf`）、排序（推荐 / 最新）、详情面板：作者头像（组织/用户 avatar 接口 + 缓存 + 应用图标回退）、标签、下载/点赞、许可证、README 文本、GGUF 量化文件列表（体积/量化标签）、来源可用性（hf-mirror / HuggingFace / ModelScope）。宽屏左右分栏，窄屏底部弹层。
- **本机**：已安装聊天/嵌入模型列表（量化标签、体积、类型）；详情含安装路径、SHA-256、删除与「可在聊天中选择」提示。
- **下载管理**：顶栏下载入口带任务数；任务列表支持进度、**暂停/继续/删除**。暂停保留 `.part`，继续发送 `Range: bytes=<len>-` 续传（206 追加并续算 SHA-256；200 从头重下；416 同源重试）；只有双校验通过才落盘并写 `.verified` 指纹。

---

## 下载与安装

- 发布方式：**只提供 Debug APK**（与历史版本一致），命名 `LuzzyRi-<version>-debug.apk`（如 `LuzzyRi-1.2.1-debug.apk`），包含 `arm64-v8a` 与 `x86_64`。
- 在 [Releases](https://github.com/LuzzyMeow/LuzzyRi/releases) 页下载最新包安装即可；当前应用内版本：`1.2.1`（versionCode `138`）。
- 系统要求：Android 8.0（API 26）及以上；本地推理建议使用 `arm64-v8a` 真机并预留模型体积 + 运行内存。

---

## 从源码构建

前置：JDK 17+（本项目验证使用 JDK 21）、Android SDK（platform 37）、CMake 3.22.1、NDK 28.x（`llama.cpp` 编译需要）。

```bash
git clone --recurse-submodules git@github.com:LuzzyMeow/LuzzyRi.git
cd LuzzyRi
# 如克隆时未附加子模块：
git submodule update --init --recursive

# 构建 Debug APK（GitHub 渠道）
./gradlew :app:assembleGithubDebug
# 产物：app/build/outputs/apk/github/debug/app-github-universal-debug.apk（按 ABI 分包的 APK 也在同目录）

# 单元测试
./gradlew :app:testGithubDebugUnitTest :ai:testDebugUnitTest
```

> Windows 下使用 `gradlew.bat`；如本机没有默认 SDK/NDK 路径，请设置 `JAVA_HOME`、`ANDROID_HOME`（以及 NDK/CMake 路径）或本地 `local.properties`。

---

## 项目结构

| 路径 | 说明 |
|---|---|
| `app/` | Android 应用：Compose UI、聊天/模型中心/记忆/设置、下载与更新、工具页面、Koin 依赖注入 |
| `ai/` | AI 核心：Provider 抽象与远端实现、本地 `llama.cpp` JNI（`src/main/cpp`）、契约与测试 |
| `common/`、`document/`、`search/`、`speech/`、`mediagen/`、`oauth/`、`terminal/`、`workspace/`、`web/` | 公共工具、文档解析、搜索、语音、媒体生成、OAuth、终端、工作区与 Web 能力 |
| `ui/`、`material3/` | 共享 UI 主题与组件 |
| `web-ui/`、`tools/` | Web 管理界面与工具脚本 |
| `docs/` | 架构与开发文档（入口 `docs/00_INDEX.md`）及 README 资源（`docs/readme/`） |
| `.github/` | CI 工作流（每日构建 / 发布）与 Issue 模板 |

---

## 1.2.1 更新摘要

- 本地模型中心重构（发现/本机双 Tab、搜索与详情、头像、下载管理面板）
- 本地模型详情修正（仓库 revision 与文件 SHA-256 分离）、文件下载/暂停/继续链路
- 动态验证支持本地聊天 + 本地嵌入（免 API Key，默认 `Qwen3.5-2B`）
- 记忆页新增嵌入召回 Top-K 搜索；后台记忆整理防死循环（无进展即停、阈值 3、120s 超时、5 分钟冷却、每小时 6 次上限）
- 聊天页文件编辑聚合卡片（+A −D、查看变更、撤销、收起）
- 流式 **Lumina 流光吐字**（三预设、设置开关）
- 更新检测切到 `LuzzyMeow/LuzzyRi` Releases（镜像轮换 + 直连回退，仅更高版本弹窗）

---

## 致谢与许可

- 本项目源自并基于 **RikkaHub** 上游与 **LuzzyRP** 单仓拆分而来（LuzzyRP 仓库保留另一产品线）。
- 本地推理使用 [llama.cpp](https://github.com/ggml-org/llama.cpp)（MIT），通过 GitCode 匿名镜像固定版本获取。
- 模型下载优先使用 [hf-mirror.com](https://hf-mirror.com) 镜像，其次 HuggingFace 与 ModelScope。
- 本项目以 **GNU Affero General Public License v3.0 (AGPL-3.0)** 授权，详见 [LICENSE](LICENSE)。
