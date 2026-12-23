# LuzzyRi 2.5.3 · 表情映射修复，回复保护全模型可用

LuzzyRi 2.5.3 修复角色卡表情图片按名称解析的问题，补强自动标题等快速模型的多 Key 轮换，并将 output_reply 回复保护扩展到通用聊天模型。此次 Release 按用户要求发布纯文本说明，附件列表仅包含 APK。

版本 2.5.3，日期 2026-12-24。

## 更新要点

- **角色卡表情资源按名映射**：smiling、playful winking 与 giggling 等标签分别查找图库资源。精确名称优先，之后忽略大小写并把连续空白归一化匹配。未命中时沿用角色默认图片，没有默认图时保留原标签。
- **PNG 与 HTML 图片映射一致**：角色卡 PNG 内嵌资源别名也使用同一名称匹配规则；Markdown 图片、独立 HTML 面板和会话图片资源解析均共用按标签查找逻辑。
- **快速模型多 Key 轮换**：自动标题使用快速模型参数中的 rotateKeysOnFailure。当前 Key 失败时，在没有输出正文的前提下继续尝试下一把；所有 Key 失败时返回尝试次数和最后供应商错误，API Key 内容脱敏。
- **回复保护通用化**：将 Gemini 专属 Provider 包装改为通用 OutputReplyProvider。在支持函数工具的聊天协议中，模型通过 output_reply 的 content 参数提交最终正文，再由应用增量解码为正常流式消息。
- **全局持久开关**：聊天“+”抽屉始终显示“回复抗截断”开关。设置使用 chat_anti_truncation_enabled 全局保存，切换角色、会话和重启应用后保持；v2.5.2 的旧 Gemini 专属设置键不迁移，升级后首次关闭。
- **空回恢复**：完全空回最多重试 3 次；截断 JSON 尽可能保留已收齐正文，与真实工具调用混用时拒绝错误转换。

## 下载

| 项目 | 内容 |
|---|---|
| APK | [LuzzyRi-2.5.3.apk](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.3/LuzzyRi-2.5.3.apk) |
| 版本 | 2.5.3 |
| 包名 | com.luzzymeow.luzzyrp.rikkahub.debug |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 155,607,853 bytes |
| SHA-256 | 7b540da98ac1930404978e124ce5c1dcdd690a9b314a105ec64843d45fdeb7a7 |

versionCode: 210

SHA-256: 7b540da98ac1930404978e124ce5c1dcdd690a9b314a105ec64843d45fdeb7a7

## 验证

- **单元测试与构建**：执行 `:app:testGithubDebugUnitTest :ai:testDebugUnitTest :app:assembleGithubDebug --no-daemon --no-configuration-cache --console=plain`，BUILD SUCCESSFUL，用时 1 分 22 秒；共 2,268 项（app 1,814、ai 454），0 失败、0 errors、1 skip。skip 为 DeepSeekImporterTest 可选真实归档测试，环境变量 `DEEPSEEK_IMPORT_TEST_ARCHIVE` 未设置。
- **aapt2**：package `com.luzzymeow.luzzyrp.rikkahub.debug`、versionCode 210、versionName 2.5.3、minSdk 26、targetSdk 37。
- **APK**：通用 GitHub Debug APK 为 155,607,853 bytes，SHA-256 为 `7b540da98ac1930404978e124ce5c1dcdd690a9b314a105ec64843d45fdeb7a7`。
- **角色卡图片**：增加多标签独立映射、空格标签、大小写/首尾空白匹配和默认图片回退测试。
- **快速模型换钥**：增加快速请求所有 Key 失败时的最终错误保留和 API Key 脱敏测试；后台参数测试确认 rotateKeysOnFailure 已开启。
- **回复保护**：通用 Provider 流式解码、截断 JSON、混用工具与空回重试测试通过；新增 DataStore 键缺失时保持默认关闭的升级测试。
- **设备验收**：本次未执行设备安装与 UI 操作。

### NOT_RUN

- 本地多供应商真实 Key 失败轮换与真实自动标题生成。
- Gemini、Claude、OpenAI 兼容服务的在线回复保护端到端截断测试。
- 带有多张嵌入图片资产的真实角色卡安装与设备界面验收。
- 发布后旧版更新提示和自动下载校验。

## 说明

本版本只构建 GitHub debug APK，不构建 release APK 或 AAB。发布说明不嵌入图片，Release 资源列表仅提供 APK。
