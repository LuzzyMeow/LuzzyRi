<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.3.0/LuzzyRi-2.3.0-hero.png" alt="LuzzyRi 2.3.0 · 日历删除、译文 HTML、UI 脚本工具与 PhotoCraft" width="100%">
</p>

# LuzzyRi 2.3.0 · 日历删除、译文 HTML、UI 脚本工具与 PhotoCraft

**LuzzyRi 是一款以本地数据管理为重点的 Android AI 应用。** 你可以连接兼容服务商进行聊天，导入角色卡，分别管理 RP 会话记忆与普通角色记忆，在独立知识库中整理和检索资料，用本地 Markdown 笔记记录想法，并通过工作区、Craft 离线创作工具、画图工具与 B 站只读工具完成更长链路的工作。

**2.3.0（构建 204）补齐六项能力与质量目标。** 日历工具组新增删除与恢复，删除前保存完整快照并拒绝只读日历；译文区复用原文的 HTML/UI 脚本渲染管线，内置提示词改为结构化保真翻译，结构校验失败自动重试并安全降级；系统分组新增 `ui_script_manage`，可读写当前助手绑定的 UI 脚本并支持历史回滚；启动时按镜像轮换检查 GitHub Release，应用内下载支持断点续传与哈希校验；Craft 新增 PhotoCraft，覆盖元信息、图层、转换、批处理与预览。2.2.0 的外部分享、压缩包安全解析、DSH PTC 与 KV 缓存全部保留。

---

## 2.3.0 更新了什么

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.3.0/LuzzyRi-2.3.0-features.png" alt="LuzzyRi 2.3.0 功能与链路更新全景" width="100%">
</p>

<p align="center"><sub>2.3.0 更新全景（自制示意图，非应用截图）</sub></p>

- **日历删除与恢复**：`calendar_delete` 支持按 `event_id` 单删/批量删、`begin`/`end`/`query` 精确匹配、`scope=single|all`、`dry_run` 与 `expected_title/expected_start` 乐观校验；只读日历直接拒绝且不写入；删除前返回完整快照，`calendar_restore` 可按 `snapshot_id` 恢复。工具行显示「日历 · 删除日程」「日历 · 恢复日程」，完成后默认折叠为摘要。
- **译文 HTML 保真**：译文区与原文共用 `RichTextContent`、UI 脚本样式、资源映射与 baseUrl；设置 → 翻译新增「译文渲染 HTML 面板」（默认开启，可按角色覆盖）。内置提示词带版本号，只翻译自然语言节点，保留标签、属性、class/id/style、script/style、注释、URL、占位符、数值与单位；翻译前后对比标签序列、class 集合、占位符与数值单位，失败重试一次后降级为原文 HTML + 纯文本译文并列，坏 HTML 不进入渲染器。
- **UI 脚本管理工具**：系统分组新增 `ui_script_manage`，可列出/读取绑定到当前助手的脚本，修改启用状态、变量系统与模式、重试、背景/音乐、Lua、交互 HTML、默认变量、背景 HTML、规则与资源（分页检索、重命名、替换、删除）；所有写操作支持 `dry_run`、`expected_revision`、历史快照与回滚；跨助手与只读脚本拒绝。
- **UI 脚本全链路排查**：修复变量文件并发读写撕裂、全局关闭后背景图残留、数百资源线性扫描、按钮连点重复提交、单个脚本异常拖垮整条消息、删除脚本历史残留等问题；输出分级问题清单与回归用例（`docs/ui-script-audit-2.3.0.md`）。
- **启动检查更新**：启动后异步检查，不阻塞首屏；按镜像列表轮换请求 Releases，全部失败回退 GitHub 官网；同时比较 versionName 与 versionCode；同版本每次启动最多提示一次，支持「忽略此版本」与缓存 TTL。应用内下载显示进度/速度，支持断点续传与取消，校验文件大小与 SHA-256 后通过 FileProvider 调起安装器。
- **PhotoCraft 接入**：Craft 新增图片工具，使用真实 CLI 子命令 `info`/`convert`/`run`/`batch`；`craft_read(op=info)` 读尺寸、通道、位深、色彩配置、DPI 与图层树，`layer.list` 把图层树压平，`render`/`preview` 生成 PNG 正文预览；`craft_run` 支持格式转换、缩放、色彩空间与批处理；后端目录可配置，未安装时 `craft_help` 返回具体原因。

## 2.3.0 本次更新

1. **日历写操作闭环**：新增 `CalendarProviderGateway`、删除执行器与快照存储；只允许写可写且同步的日历，模糊命中多条只返回候选；重复日程 `single` 写入取消例外、`all` 删除系列；返回删除前完整快照与 `snapshot_id`；恢复支持单个/批量与内联快照。
2. **翻译渲染管线统一**：`ChatMessageTranslation` 改用 `RichTextContent`，原文 HTML 与译文共用同一套面板、样式与资源解析；新增 `translate_render_html` 全局开关与助手级覆盖；降级时保留原文 HTML 并并列显示纯文本译文，标明原因。
3. **结构化保真翻译提示词**：默认提示词升级并带版本号；只翻自然语言文本节点，人类可读属性可翻，结构、数值、单位、占位符与代码原样保留；输出不加围栏/解释/译注。
4. **翻译结构校验**：新增 `HtmlTranslationValidator`，比较标签序列与数量、属性/class/id 集合、style/script、注释、占位符、资源引用与数值单位；失败自动重试一次，仍失败安全降级；修复 Android ICU 对未转义 `}}` 的拒绝，以及 `12.50 IN STOCK` 被误判为英寸的问题。
5. **UI 脚本读写工具**：新增 `UiScriptManagementTools` 与 `LocalToolOption.UiScriptManagement`；修订号与只读标记写入 `UiScript`；资源列表分页与按名检索；写前快照、回滚、并发冲突返回当前 revision。
6. **UI 脚本运行链路修复**：变量读写统一锁与原子持久化；背景/音频先展开变量再解析资源，受全局开关双重控制；资源索引缓存；按钮防重入；单脚本异常隔离；删除脚本清理历史。
7. **启动更新与应用内下载**：新增 `utils/update/` 版本/缓存/URL/下载协议/校验策略；镜像与官方资产域名白名单；版本名与 versionCode 双比较；忽略版本与缓存 TTL；下载支持 Range 续传、大小与 SHA-256 校验。
8. **PhotoCraft 后端与清单**：清单升级到真实稳定版 0.24.5，使用 GitHub API 核对 arm64/x86_64 资产大小与 SHA-256；归档 CLI 路径 `bin/photocraft-cli`；后端目录默认桌面路径、可配置 Rootfs 路径并做可达性/版本/ABI 诊断。
9. **文档与验证**：新增 `docs/ui-script-audit-2.3.0.md`、`docs/photocraft-2.3.0.md` 与 2.3.0 Release 图文；同步 `CHANGELOG.md`、`AGENTS.md`、`README.md`、`README_ZH_CN.md`、`README_ZH_TW.md`、`docs/tool-management.md`。

## 下载与安装

| 项目 | 内容 |
|---|---|
| 安装包 | `LuzzyRi-2.3.0.apk`（Android Debug APK，通用架构 arm64-v8a + x86_64） |
| 版本 | 2.3.0（versionCode 204） |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub`（调试构建后缀 `.debug`） |
| 最低系统 | Android 8.0（API 26），targetSdk 37 |
| 文件大小 | 108,774,628 字节（约 103.7 MB） |
| SHA-256 | `bda354b27f2a90480f4e4ab2527593add77d1cd45edc40d2c0f1ef8acc3e0ceb` |

安装：下载 APK 后在 Android 设备上允许“安装未知应用”并安装。2.2.0 及更早版本可直接覆盖安装并保留本地数据，仍建议升级前自行备份。版本号由 2.2.0 升至 2.3.0（构建 204），数据格式与已有会话保持兼容。

## 验证

- **单元测试**：`:app:testGithubDebugUnitTest` 共 1,529 项、0 失败、1 跳过。新增覆盖翻译结构校验/降级/提示词版本、日历删除参数与快照、UI 脚本管理差异与资源名校验、更新版本/缓存/URL/摘要策略、PhotoCraft convert/batch 参数与清单摘要。
- **构建核对**：`:app:assembleGithubDebug` 成功；`aapt2 dump badging` 确认 `versionCode=204`、`versionName=2.3.0`、native-code `arm64-v8a` `x86_64`。
- **日历实测**（模拟器 Android 35 x86_64）：本地日历写入 4 条日程后，在鹿溪会话中查询并删除 3 条，`calendar_delete` 成功返回快照，系统 CalendarProvider 中只保留 1 条；随后按 `snapshot_id` 恢复 1 条，重新插入为新 ID，二次查询显示 2 条。对只读日历执行删除返回 `READ_ONLY_CALENDAR`，Provider 中事件数量与 `deleted` 均未变化。工具行显示「日历 · 删除日程」「日历 · 恢复日程」。
- **译文实测**：带 HTML 卡片的消息（价格行 `USD 12.50`、`IN STOCK` 角标、分隔线与图片占位）翻译后保持同样版式与强调色，正文与角标正常译为「有库存」；另验证结构不通过时进入降级面板并显示原因。设备复测中发现并修复 Android ICU 不接受未转义 `}}` 的 `PatternSyntaxException`，以及 `12.50 IN STOCK` 被误判为英寸导致正常译文降级的问题。模拟器长时间运行后在切换角色/加载脚本背景时仍会遇到 `libhwui` RenderThread 原生崩溃（2.2.0 同样存在），真机 GPU 路径标 `NOT_RUN`。
- **UI 脚本管理**：模拟器系统分组显示「UI Scripts」开关；启用后模型成功调用 `ui_script_manage` 把绑定脚本描述改为 `UI Tool Check 2.3.0`，设置中修订号变为 2，并生成 `history/1.json` 快照。模型第二次请求回滚时被 RP 分析校验中止（工具调用写进分析轮），回滚设备路径标 `NOT_RUN`；差异字段、资源名校验、分页夹取与资源字节恢复由单测覆盖，权限边界与回滚由静态审查覆盖。
- **启动更新**：用 `versionCode 203 / 2.2.0` 的临时构建对真实 v2.3.0 Release 实测：弹窗显示版本 2.3.0、103.7 MiB、发布时间、Releases 正文与来源 `gh-proxy.com`；「Ignore this version」后重启不再提示；「Update now」打开下载页显示进度/速度、Pause/Continue，暂停并强杀进程后重新进入从 319 KiB 续传到 503 KiB，取消后 `.part` 文件被清理。完整 104 MiB 下载与哈希失败安装因镜像速度约 11 KiB/s 标 `NOT_RUN`。
- **PhotoCraft**：GitHub API 核对 0.24.5 两个 Linux 资产的大小与 SHA-256；用 Windows 0.24.3 CLI 实跑 `--help`、`info`、`convert multi.psd → multi.png`、`batch actions.json`，输出可被 `info` 回读；模拟器 Craft 卡片显示 PhotoCraft「Not installed · 198.5 MB」。模拟器 Rootfs 为 arm64，无法直接运行 x86_64 后端，安装后 PSD 预览标 `NOT_RUN`。

## 说明与链接

- 本次发布同时附带自制示意图（非应用截图）：`LuzzyRi-2.3.0-banner.png`、`LuzzyRi-2.3.0-hero.png`、`LuzzyRi-2.3.0-features.png`。
- 完整功能清单与验证记录见仓库 [CHANGELOG.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.3.0/CHANGELOG.md)；UI 脚本排查见 [docs/ui-script-audit-2.3.0.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.3.0/docs/ui-script-audit-2.3.0.md)；PhotoCraft 契约见 [docs/photocraft-2.3.0.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.3.0/docs/photocraft-2.3.0.md)；工具协议见 [docs/tool-management.md](https://github.com/LuzzyMeow/LuzzyRi/blob/v2.3.0/docs/tool-management.md)。
- 译文降级路径不会把未通过结构校验的 HTML 交给渲染器；`translate_render_html` 关闭时只看纯文本/Markdown 译文。
- 本版本沿用 2.0.0 的功能范围与边界：不包含本地大模型推理（llama.cpp / MNN 已退役）、独立媒体创作设置页与隐藏调试入口。
- LuzzyRi 以 GNU Affero General Public License v3.0 授权，基于 RikkaHub 上游并包含 LuzzyRi 定制。

<p align="center">
  <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.3.0/LuzzyRi-2.3.0-banner.png" alt="LuzzyRi 2.3.0" width="100%">
</p>
