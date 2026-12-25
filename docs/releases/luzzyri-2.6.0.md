# LuzzyRi 2.6.0 · 创作工作室与 TRPG 内核首发

![LuzzyRi 2.6.0 · 雾港来信](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.0/luzzyri-v2.6.0-hero.jpg)

> **一张图开工，一座雾港入戏。**
>
> v2.6.0 把独立绘图工作室带到侧边栏，同时交付更轻的 NORMAL 首轮工具暴露、玻璃质感交互与 TRPG 本地规则引擎的 G1 内部主链。绘图能力现在有自己的工作台；TRPG 的骰面、状态与结算则由本机规则掌舵。

## ✦ 绘图工作室

- 文生图、参考图图生图，提示词编辑/增强与模型原生增强分开呈现。
- 分辨率、画幅与数量随当前模型能力显示；不支持的参数不塞进请求。
- 同一工作台浏览任务与成图，支持取消、重试、恢复、放大预览、保存图库和安全分享。
- “筒灯”保留为可开关的顶部聚焦照明预设，原 prompt 始终可编辑。

## ◇ 更轻的聊天与更顺手的交互

- NORMAL 首轮将文件、Skill、子代理、Craft 和音频转写等工具收敛到发现/加载/执行接口；RP 维持原工具定义路径。
- 空输入发送为助手继续，不新增空白用户节点；普通 Agent 工具不再重复确认，显式用户批准与高影响操作不变。
- PNG 与独立 JSON 角色卡共用导入入口，单文件失败不影响多选中的其它文件。
- 输入区采用暖灰玻璃层和轻弹簧反馈；Agent 前台工作或录音时可保持屏幕常亮，并可在设置中关闭任务常亮。
- 绘图工具成功卡片可安全预览私有生成图，阻断越界路径与伪装 MIME。

## ⟡ TRPG · 本地规则优先

v2.6.0 按既定 D31-B 交付 **G1 内部主链**，不是公开完整版：

- v48→v51 手写 Room 迁移，独立保存故事修订、PC、Save、Turn、请求 attempt、封存回执、append-only Commit 与 checkpoint。
- 单请求 OpenAI Chat 路径、冻结路由、严格 SSE 终帧、预算与 lease/CAS；协议失败不提交世界状态。
- 本地 D20 规则计算骰检、effect、资源、章节与结局；模型只能在公开选项中提案，并返回明确非权威旁白。
- 请求只拿公开投影，不含隐藏旗标、未揭线索、隐藏任务/NPC 或本地私密状态。
- G2 编辑器/装备内容、G3 成长领取/洗点/记忆与 fork 体验、完整备份/恢复、G4 公布与端到端 provider 验收仍是后续工作。

## 下载与校验

| 项目 | 内容 |
|---|---|
| APK | [LuzzyRi-2.6.0.apk](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.0/LuzzyRi-2.6.0.apk) |
| 版本 | 2.6.0 |
| 构建 | 211 |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub.debug` |
| 最低系统 | Android 8.0 / API 26 |
| 文件大小 | 156,409,145 bytes |

versionCode: 211

SHA-256: 2c834a9818716c7bc64ae44e53d6fcb26c5dbfce5ad919d93c2765389b070f33

## 验收记录

- **单元测试**：`app` 1,901 tests + `ai` 460 tests（327 suites），0 failures / 0 errors，1 个可选归档测试 skip。
- **模拟器**：`medium_phone` Android 15 API 35 x86_64 上 TRPG Room 迁移/guard 测试 3/3 与 Image Studio Compose UI 测试 4/4 通过；覆盖 18 张表、v48→v51 schema/索引/外键、约束/不可变 guard 及工作室关键交互。
- **安装烟测**：本地候选 APK 对 `emulator-5554` 覆盖安装并启动，进程持续存活；最近 2,000 条 logcat 未见应用 FATAL/ANR。CI APK 因与模拟器现存应用签名不同而拒绝覆盖安装；为保护模拟器数据未卸载，CI APK 启动验收为 `NOT_RUN`。
- **正式 Release APK**：GitHub Actions universal 构建，156,409,145 bytes，SHA-256 `2c834a9818716c7bc64ae44e53d6fcb26c5dbfce5ad919d93c2765389b070f33`；下载回核后 aapt2 核对 versionCode 211、versionName 2.6.0、targetSdk 37、arm64-v8a/x86_64。
- **本地独立候选包**：158,308,874 bytes，SHA-256 `7cbd1b5ac6f19b8619a894e851c428b22cefee9f55d8fdda4857bd42a4f35846`。CI 与本地构建字节不一致，正式校验值以 CI 实际上传资产为准。
- 尚未完成的真实 Provider 在线请求、长档 SLO、完整 G2–G4 UI 与发布后旧版更新验证均标为 `NOT_RUN`。一次 Gradle connected-test 任务枚举到 A9210/Pico 后立即中止；没有显式针对该序列发出 `adb` 命令，但设备级探测/安装是否已发生不可确认，详情见测试证据。
- 不生成 release APK 或 AAB；APK 只上传 universal 资产。
