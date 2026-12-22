<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.1/LuzzyRi-2.5.1-hero.png" alt="LuzzyRi 2.5.1 · 群聊对齐，音频可选" width="100%">
</p>

# LuzzyRi 2.5.1 · 群聊对齐，音频可选

LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。2.5.1 将群聊设置整理为与单助手一致的首页分组和二级页，显示并编辑真实群标签，修正群聊内容工具与工作区入口；模型输入模态始终提供 Text、Image、Audio，Audio 选择可保存。v2.5.0 的群聊同轮上下文、成员开场、动态工具、Skill 绑定、多 Key 轮换和更新检测继续保留。

版本 2.5.1，日期 2026-12-22。已发布为 v2.5.1 Release。

## 2.5.1 更新要点

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.1/LuzzyRi-2.5.1-features.png" alt="LuzzyRi 2.5.1 更新功能示意" width="100%">
</p>

- **群聊设置对齐**：采用头像、名称、真实标签与摘要头部，基础、能力、内容工具和高级 CardGroup 首页，以及基础设定、提示词、记忆、成员、MCP、本地工具二级页。保留群聊原有字段和行为，包括共享提示词、发言模式与轮数、完整用户轮次历史、成员模型覆盖或跟随、排序与多选添加、聊天记录、删除确认和工作区绑定。存在任一成员开场候选时须先选择成员开场，全员无开场才直接建空会话。
- **真实标签与编辑**：只显示 settings.assistantTags 中与群聊 tags 匹配的标签；基础设定可编辑群标签并同步两处数据。
- **内容工具入口**：预设直达 Prompts，技能直达 Skills，快捷消息直达 QuickMessages；工作区入口打开绑定弹层，本地工具仍进入群专属 Tool List。工作区选择列表过滤内置默认工作区，避免选择后被归一化清空。
- **输入模态**：Text、Image、Audio 始终可选，不受供应商、协议或密钥设置门控；Audio 可勾选、保存并在模型列表显示。FlowRow 与 FilterChip 支持窄屏换行，选中项显示对勾。输出模态仍只有 Text、Image，清除 AUDIO 输出。

## 下载

| 项目 | 内容 |
|---|---|
| APK | LuzzyRi-2.5.1.apk（通用 GitHub debug APK，arm64-v8a 与 x86_64） |
| 版本 | 2.5.1 |
| 包名 | com.luzzymeow.luzzyrp.rikkahub.debug |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 155,827,065 bytes |
| SHA-256 | 54de5ff2f8c2b659f51955ac25351c255cf1ea26c3f7802c4d51e10c4ff7350b |

versionCode: 208

SHA-256: 54de5ff2f8c2b659f51955ac25351c255cf1ea26c3f7802c4d51e10c4ff7350b

## 验证

- **单元测试与构建**：执行 `:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug --no-daemon --no-configuration-cache --rerun-tasks --console=plain`，exit 0，用时 4m27s（267.85 秒，299 tasks executed）。共 2,287 项（app 1,848、ai 439），2,286 通过、0 失败、0 errors、1 skip。`DeepSeekImporterTest` 的可选真实归档假设测试因未设置 `DEEPSEEK_IMPORT_TEST_ARCHIVE` 而跳过。
- **aapt2**：核对 versionCode 208、versionName 2.5.1、包名 com.luzzymeow.luzzyrp.rikkahub.debug、minSdk 26、targetSdk 37、debuggable，以及 native-code arm64-v8a、x86_64。
- **APK**：最终通用 Debug APK 为 155,827,065 bytes，SHA-256 为 `54de5ff2f8c2b659f51955ac25351c255cf1ea26c3f7802c4d51e10c4ff7350b`。
- **最终 APK（54DE…350B，155,827,065 bytes）设备 QA**：Android 15 / API 35 en-US 模拟器覆盖安装 2.2 秒且保留数据，版本 2.5.1/208；冷启动 COLD 3356 ms；更新检查 releases GET 200 且无弹窗；logcat FATAL/ANR/crash 为 0、pid 4265 未变化，均 PASS。群聊头部仅显示真实标签 QA Tag 与成员摘要；Workspace 卡仍显示绑定的 QA V251 Workspace；单助手首页与群聊聊天页正常。四入口均落到预期页面：Tools → Tool List（27 tools enabled），Presets → Presets，Agent Skills → Agent Skills（luzzy-distill-skill v2.1.0），Quick Messages → Quick Messages。
- **前序候选 QA 归因**：中间候选 APK（7157…9888，155,827,145 bytes）上验证无标签时无固定 chips、TagsInput 新增 QA Tag 并持久化、默认工作区过滤与 QA V251 Workspace 绑定持久化、记忆页滚动、成员页与删除确认弹窗、模态 Text/Image/Audio 选项和交互、单助手与群聊聊天页 PASS；四入口整体错位 FAIL，该问题已在最终 APK 修复并通过上项复测。修复前 APK（2FFA…A1222，155,824,917 bytes）上验证模态三选项显示、Audio 保存持久化（SSLL 与临时 Claude 供应商）、输出仅 Text/Image、控件无挤压、群聊旧页面基线、单助手回归、更新检测协议与手动检查 PASS。以上候选/基线结果不记为最终 APK 的复测。

### NOT_RUN

- 真机、release APK/AAB 构建及发布后更新检测验证。
- 真实模型对话、群聊多成员生成、音频端到端 provider 请求。
- 标签编辑、工作区选择弹层过滤操作、记忆页滚动、成员页/删除确认弹窗、模态选项与交互未在最终 APK 上重跑，仅由前序候选构建覆盖。
- 成员排序、移除、添加和模型覆盖选择的实际操作；设备没有可用模型。
- 中文 UI 文案、大字体或长译文下模态控件布局、暗色主题、横屏与小屏。
- 标签移除与颜色选择、基础设定字段再次编辑、群聊头像/背景切换、本地工作区执行和 SSH 工作区。
- 冷启动/空会话恢复、开场流程、真实消息发送，以及实际删除群聊或工作区。

## 说明与状态

本次只构建 GitHub debug APK，不生成 release APK 或 AAB。已发布为 [v2.5.1 Release](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.5.1)，图文素材与 APK 均为本 Release 附件。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.1/LuzzyRi-2.5.1-banner.png" alt="LuzzyRi 2.5.1" width="100%">
</p>
