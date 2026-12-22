<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.0/LuzzyRi-2.5.0-hero.png" alt="LuzzyRi 2.5.0 · 群聊同频，工具按需" width="100%">
</p>

# LuzzyRi 2.5.0 · 群聊同频，工具按需

**LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。** 2.5.0 强化多角色群聊的开场与同轮上下文，加入 NORMAL 模式动态工具发现，补齐 Skill 绑定、用户头像输入、工作区预览和多格式上传，并扩展音频输入、压缩阈值与更新检查。

版本 `2.5.0`，`versionCode` 为 `207`。2026-12-22 同版本热修已直接替换本 Release 的 APK（仍为 2.5.0 / 207）：更新检测移除缓存，每次启动都重新请求 GitHub Releases。当前通用 Debug APK 为 155,779,973 bytes，SHA-256 为 `e29bb3117abba95306772da7e39d587a572326a00109ae366b3847ff4a77df3c`。

## 2.5.0 更新了什么

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.0/LuzzyRi-2.5.0-features.png" alt="LuzzyRi 2.5.0 更新功能示意" width="100%">
</p>

- **群聊上下文与开场**：群聊设置页样式、成员模型选择语义及列表更多/删除入口统一；每轮成员按顺序看到用户消息和前面成员本轮正文，工具与思考链不进入其他成员投影；跨轮历史按完整用户轮次保留，`groupHistoryRounds` 默认 20；新会话有开场候选时须选择成员开场，全员无开场才建立空会话。
- **Skill 绑定与技能页**：绑定关系决定角色扩展工具是否可见，已绑定但关闭的 Skill 可在工具页重新启用；解绑同步清除启用项。技能页使用缓存和加载状态，首次显示不会短暂落入空态。
- **NORMAL 动态工具**：固定 `discover_tools`、`load_tools`、`invoke_tool` 作为模型可见入口，完整工具注册表留在 AgentLoop 执行侧；搜索、加载、调用沿用权限校验、审批、恢复、多模态结果、工具批次与 UI 映射。RP 保持全量工具注入，RP analysis 仍无工具。
- **用户资料与角色卡**：用户头像可选随用户信息以图片输入注入支持 IMAGE 的模型，默认关闭且不写入历史；模型不支持 IMAGE 时开关禁用并显示明确能力提示。角色卡导入移除顶层酒馆 JSON 入口，PNG/JPEG 可多选，批次内每个角色独立选择 NORMAL 或 RP。
- **工作区与附件**：聊天更多抽屉只保留工作区文件浏览入口；文件行可打开真实预览，归档预览有界处理 ZIP/TAR/GZIP。多选上传支持文档、图片、音视频与归档，保留 MIME 和原文件名供模型查看及通过 `/upload` 工具读取。
- **子代理与设置**：子代理只在 NORMAL 模式并由角色系统分组开关启用，鹿溪默认开启；子代理模型列表可按供应商筛选。移除 Web 服务器设置、服务和关于页分享入口，并清除八种语言资源中的 Web 服务器/本地网络权限文案及两份生成 baseline profile 中的相关符号。关于页增加手动检查更新。本地创作工具副标题保持单行。
- **音频与压缩**：模型输入模态增加 AUDIO，模型输出模态过滤 AUDIO；GPT-6.3 Astra 的 Responses 音频输入走原生序列化，Claude 路径明确不支持音频输入。全局与单模型压缩阈值使用 tokens 设置，模型值优先于全局值，再回退旧比例与 `0.8`。
- **更新检查**：移除检测缓存，启动/回到前台/手动检查每次都会重新请求 GitHub Releases（Play 版跳过）；只有严格更高的非忽略版本才弹更新窗，无更新或失败静默；暂停更新提醒期间仍检测但不弹窗；回前台冷却 60 秒，同进程不重复提示同一版本；关于页手动检查绕过忽略状态，与启动弹窗共用提示状态。

## 修复后独立验收收尾

- 群聊 SELF_DECIDE 的 `group_speak` / `group_pass` 同时加入完整 AgentRequest 注册表与模型可见工具列表。取消恢复时若回复已经提交而游标仍指向旧成员，恢复逻辑识别该回复并推进游标，避免重复提交。
- 动态 wrapper 下游的引用、悬浮窗、记忆写入审计、模型输出预算、压缩排除、文件编辑摘要、导出及列表预览都按解析后的真实工具名和参数工作。搜索与 B 站模型输出保留 32 KiB 预算，持久化完整工具结果。目录和解析器共享请求 Assistant / Model 快照，并与当前权限和开关求交。
- 119-definition 代表性 fixture 的 `cl100k_base` token 计数为 24,832→569，`o200k_base` 为 25,134→576，均减少 97.71%。该 fixture 含 22 个生产 schema builder 和 97 个 representative schemas/prompts，不代表完整安装态运行期 registry 的精确 token 计数；测量与复现方法见 [动态工具文档](../dynamic-tools.md)。

## 下载

| 项目 | 内容 |
|---|---|
| APK | `LuzzyRi-2.5.0.apk`（通用 debug APK，arm64-v8a 与 x86_64） |
| 版本 | `2.5.0`（versionCode `207`） |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub.debug` |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 155,779,973 bytes |
| SHA-256 | `e29bb3117abba95306772da7e39d587a572326a00109ae366b3847ff4a77df3c` |

versionCode: 207

SHA-256: e29bb3117abba95306772da7e39d587a572326a00109ae366b3847ff4a77df3c

## 验证

- **单元测试**：全量命令 :app:testGithubDebugUnitTest :ai:testDebugUnitTest --no-daemon --no-configuration-cache --rerun-tasks --console=plain，退出码 0。共 2,289 项，app 1,850、ai 439，0 失败、0 errors、1 个依赖可选真实归档假设 skip。该记录对应 2.5.0 初始构建；更新检测去缓存热修改动了 UpdatePolicyTest，按 owner 指示未重跑单测，仅完成独立静态审查、编译与模拟器冷启动核验。
- **构建核对**：热修后执行 :app:assembleGithubDebug --no-daemon --no-configuration-cache（退出码 0，1m08s），并编译通过 :app:compileGithubDebugUnitTestKotlin。aapt2 核对 debug 包名、versionCode 207、versionName 2.5.0、minSdk 26、targetSdk 37。
- **APK 校验**：热修后通用 APK 为 155,779,973 bytes，SHA-256 为 `e29bb3117abba95306772da7e39d587a572326a00109ae366b3847ff4a77df3c`。
- **设备复验**：修复后 APK 在 emulator-5554 / medium_phone / Android 15 / API 35 / x86_64 上通过冷启动首次/重复、20 秒稳定、取消返回、开场创建会话、切回普通角色，以及 ChatDrawer、顶部 New、History、Share 场景，FATAL/ANR 为 0。qa_report_final.md 基于修复前 APK，其余设备场景未全部在最终 APK 上重跑。2026-12-22 热修 APK 在同一模拟器覆盖安装并冷启动进入主界面成功，无 FATAL/ANR。
- **NOT_RUN**：真机、release/AAB、真实群聊生成、计费消费、音频 provider 请求及外部分享发送后的模型链路；热修后全量单测重跑。

## 已知问题与未验证范围

- 暂无已确认的阻断性问题。设备范围仅完成冷启动与开场入口修复复验，qa_report_final.md 中其他界面路径没有全部在最终 APK 上复跑。
- 真机、真实群聊生成、计费消费、音频 provider 请求及外部分享发送后的模型链路尚未验证。

## 说明

本版本只构建 GitHub debug APK，不生成 release APK 或 AAB。覆盖安装前仍建议备份本地数据。已发布为 [v2.5.0 Release](https://github.com/LuzzyMeow/LuzzyRi/releases/tag/v2.5.0)，图文素材与 APK 均为本 Release 附件。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.0/LuzzyRi-2.5.0-banner.png" alt="LuzzyRi 2.5.0" width="100%">
</p>
