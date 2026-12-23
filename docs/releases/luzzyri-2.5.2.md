<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.2/LuzzyRi-2.5.2-hero.png" alt="LuzzyRi 2.5.2 · RP-Hub 全面对齐，技能交给助手" width="100%">
</p>

# LuzzyRi 2.5.2 · RP-Hub 全面对齐，技能交给助手

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。2.5.2 把预设体系整体迁移到 RP-Hub，删除旧预设与 RP 增强/去重链路，把记忆召回转成后台日志，补齐快速模型多 Key 轮换、Gemini 抗截断、模型分组与竖屏计价，并把技能的创建与导入交给助手工具。

版本 2.5.2，日期 2026-12-23。

## 2.5.2 更新要点

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.2/LuzzyRi-2.5.2-features.png" alt="LuzzyRi 2.5.2 更新功能示意" width="100%">
</p>

- **RP-Hub 预设逐字迁移**：`LuzzyRpPresets.kt` 由 RP-Hub `639b1309` 生成，删除全部旧预设与 `LuzzyExtraPresets`，保留 18 条静态预设与 1 条动态 COT 共 19 条。第二/第三人称互斥且只由用户切换，导入角色卡不覆盖手动选择。
- **RP 角色默认全开**：绑定 RP 记忆的角色默认启用全部 19 条预设，可逐项关闭；`RP_HUB_PRESET_VERSION = 2` 的首次归一化整体重置全局预设，已有 RP 角色补绑全部预设并保留手动关闭项，NORMAL 角色只清理旧预设 ID。
- **删除 RP 增强与 RP 回复去重**：`rp_enhanced`、`rp_dedup` 不再注册，RP 分析 14 字段与去重重写链路、设置项、思考链节点与字符串资源一并移除；历史相关节点继续从聊天与导出中过滤，且不发给模型。
- **记忆召回日志化**：不再生成前端召回节点，每次请求写 `MemoryRecall` 后台日志，记录模式、状态、候选/命中数、模型、耗时与错误，不包含 query 原文，可在 Logs 页检索。
- **快速模型多 Key 轮换**：标题、建议、记忆整理、翻译、OCR 与 UI 变量等快速/后台调用在尚未输出内容前失败时自动切换下一个 Key，已输出后不重试。
- **Gemini 抗截断**：通过 `output_reply` 工具提交正文并按 JSON `content` 增量还原真实流式；容忍截断、拒绝混用工具、完全空回最多重试 3 次。仅当主模型为 Gemini 时在聊天“+”抽屉显示开关，状态持久化。
- **模型列表分组与默认值**：供应商模型按聊天、图像、嵌入三组展示并支持组内排序；图像/嵌入模型不再显示输入/输出模态与工具、推理标签。新增聊天模型默认输入文本+图片、输出文本、启用工具与推理、上下文 1M。
- **计价编辑器竖屏化**：改为纵向卡片，宽度足够时两列、窄屏单列，缓存写入按 TTL 全宽展示，无横向滚动。
- **技能列表与助手工具**：移除手动新增/导入入口与旧 origin 分组标签，按 SKILL.md frontmatter 的 `category` 分组、`tags` 筛选，卡片显示分类、内置标记、版本与标签；内置 `luzzy-distill-skill` 2.1.0 带分类与标签。
- **助手技能工具**：新增 `skill_import_local`、`skill_import_github`，支持 dry_run 预览、覆盖、绑定与回滚；助手启用技能工具后可编写新技能、导入 GitHub 或本地技能包，并管理自身绑定。

## 下载

| 项目 | 内容 |
|---|---|
| APK | LuzzyRi-2.5.2.apk（通用 GitHub debug APK，arm64-v8a 与 x86_64） |
| 版本 | 2.5.2 |
| 包名 | com.luzzymeow.luzzyrp.rikkahub.debug |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 155,606,853 bytes |
| SHA-256 | c5a1d5747bf666cb75fb4818ba6231fe1328e63f7d3590e058a52839b19bff43 |

versionCode: 209

SHA-256: c5a1d5747bf666cb75fb4818ba6231fe1328e63f7d3590e058a52839b19bff43

## 验证

- **单元测试与构建**：执行 `:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug --no-daemon --no-configuration-cache --console=plain`，BUILD SUCCESSFUL，用时 1 分 10 秒（299 tasks，25 executed）。共 2,263 项（app 1,810、ai 453），0 失败、0 errors、1 skip。skip 为 `DeepSeekImporterTest` 的可选真实归档测试，环境变量 `DEEPSEEK_IMPORT_TEST_ARCHIVE` 未设置。
- **aapt2**：核对 package `com.luzzymeow.luzzyrp.rikkahub.debug`、versionCode 209、versionName 2.5.2、minSdk 26、targetSdk 37。
- **APK**：最终通用 Debug APK 为 155,606,853 bytes，SHA-256 为 `c5a1d5747bf666cb75fb4818ba6231fe1328e63f7d3590e058a52839b19bff43`；assemble 产生的 ABI split 与 `output-metadata.json` 已移出，只保留 universal。
- **设备 QA（Android 15 / API 35 模拟器 `emulator-5554`，`adb install -r` 保留数据）**：安装 Success，启动 2.5.2/209，冷启动 COLD 3733 ms；模型列表按聊天/图像/嵌入分组，非聊天模型仅显示类型标签；新增聊天模型默认文本+图片输入、文本输出、工具、推理与 1M；主模型为 `gemini-2.5-flash` 时“+”抽屉显示 Gemini 抗截断开关并能开/关；预设页显示 17 条可见预设（共 18 条静态预设与 1 条动态 COT，第二/第三人称互斥）；技能列表无新增/导入入口，分类“技能工坊”、标签“元技能/技能创作/技能蒸馏”、内置标记与文件数正常；RP 角色工具页无 RP 增强与 RP 去重入口；模型计价在竖屏下为纵向卡片，开关与 TTL 字段可编辑。

### NOT_RUN

- 真实模型对话、真实 Gemini 端到端抗截断请求、快速模型真实多 Key 失败换钥（无可用 Key/额度）。
- 真实聊天中记忆召回节点隐藏与 Logs 页 `MemoryRecall` 记录（同上，无可用请求）。
- 非 Gemini 主模型隐藏抗截断开关（设备仅配置一个聊天模型，逻辑由单元测试覆盖）。
- 助手工具真实导入本地/GitHub 技能包与回滚。
- 中文 UI、暗色主题、横屏与小屏、大字体布局。
- 真机、release APK/AAB。

## 说明与状态

本次只构建 GitHub debug APK，不生成 release APK 或 AAB。图文素材与 APK 均为本 Release 附件。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.2/LuzzyRi-2.5.2-banner.png" alt="LuzzyRi 2.5.2" width="100%">
</p>
