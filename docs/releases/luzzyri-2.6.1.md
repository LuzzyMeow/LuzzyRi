# LuzzyRi 2.6.1 · 雾港全链跑团与高速更新

![LuzzyRi 2.6.1 · 雾港入戏 全链跑团](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-hero.jpg)

> **雾港入戏，全链跑团。**
>
> v2.6.1 把 TRPG 从「本地规则内核」推进为一条可以从头玩到结局的完整游戏链，并把游戏页真正迁进聊天页：同一套抽屉、背景、顶栏、消息流与输入框。应用内更新也换上了 Range 分段并发、断点续传与通知栏后台进度，可随时暂停或取消。

## ✦ TRPG：完整游戏链，直接长在聊天页里

TRPG 不再另造一套仪表盘。游戏页直接复用聊天页的组件与交互：左上抽屉、角色背景、胶囊顶栏、`ChatMessageListContainer` 消息列表容器（聊天字体、内边距、间距与顶部渐隐）、消息气泡/通知与 `ChatInput` 输入区；行动选项沿用聊天「建议回复」的胶囊样式。TRPG 与绘图工作室统一收进侧边栏 **Menu**，不再占用设置页入口。

![聊天页同款的 TRPG 游戏页](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-trpg-game.jpg)

**一条从开局到结局都能走通的链路：**

- **故事卡库与编辑器**：校验规范 JSON、预览结构、保存草稿、发布新修订；已发布修订进入游玩，历史修订不可变。
- **持久角色**：新建角色（职业 / 属性 / 技能 / 天赋 / 弱点 / 起始套组）、跨存档成长余额、属性与技能升级、安全洗点（退款、手续费、重建构筑）、归档与账本审计。
- **存档与回合**：多存档、新建存档、从当前进度分支存档、删除存档；每个行动都会经过本地 D20 检定、公开选项提案、受限工具与 reducer 结算。
- **完整主线推进**：地点移动、线索揭示、状态变化、章节开启/结束与多结局；结局达成后锁定存档并显示结局通知。
- **冒险手记**：总览、地图、技能、背包、任务、线索、人物卡与记忆八个页签，收进底部面板，不打断聊天式主流程。
- **记忆与恢复**：写入本档记忆、清空本档记忆（递增 epoch 并清理派生行）；进程被杀或网络中断后保留未完成回合，可一键「继续回合」或「放弃回合」。

![冒险手记](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-adventure-sheet.jpg)

**本地规则掌舵，模型只做受控叙事。** 骰面、资源、章节、结局与成长账本全部由本机规则裁决；模型只看到公开状态投影，通过 `trpg_propose` / `trpg_check` 参与，不能改写世界状态。故事编辑器在保存修订后即可直接驱动新存档。

![故事卡编辑器](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-story-editor.jpg)

![达成结局](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-ending.jpg)

## ⟳ 更新下载：多线程分段 + 通知栏后台

- **Range 分段并发**：按 APK 体积切分为 4–8 个字节区间并并行下载，小包自动退回单连接，兼容不支持 Range 的镜像。
- **逐段镜像轮换**：每个分段独立选择镜像与回退，单个慢镜像不会拖住整体速度；下载地址仍然经过严格白名单校验。
- **断点续传**：每个分段的偏移量持久化，暂停、进程被杀或网络恢复后从上次位置继续，不重下整包。
- **前台服务与通知栏**：点击下载后立即进入后台下载，通知栏显示进度、速度与来源；通知栏可直接 **暂停 / 继续** 或 **取消**，暂停/完成/失败后保留通知。
- **完整校验**：下载完成后校验大小与 SHA-256，失败删除坏包，校验通过后才调起系统安装器。

![TRPG 与绘图入口收进侧边 Menu](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/luzzyri-v2.6.1-trpg-home.jpg)

## ✧ 本轮修复的真实问题

v2.6.1 在真实 OpenAI 兼容网关与真机流程中逐项修复了以下阻断：

- 网关返回 `usage: null` / 非标准 usage 时误报 `USAGE_INVALID`；现在宽松解析并归一化总量。
- 模型在后续 tool-call 增量中发送 `name: null` 或空字符串时误报 `TOOL_NAME_INVALID`；现在保留已声明的工具名。
- `checkRef` 超过领域 ID 32 字符上限导致检定 `CHECK_INVALID`；现已压缩到 32 字符内并加入回归测试。
- 规划模型没有拿到 `checkDefId` / `checkRef` 导致 `CHECK_REF_INVALID`；公开选项现在附带服务端预计算的检定引用。
- 预留估算缺少计划要求的 1.25× 保守校准，长对话后偶发 `RESERVATION_EXCEEDED`；现按保守口径预留，并在计划已完成时允许本地叙事降级提交。
- `RETRYABLE_FAILED` / `INTERRUPTED` 回合缺少可用续跑入口，且路由 hash 混入时间戳导致无法恢复；现在路由身份与时间戳解耦，游戏页提供「继续回合 / 放弃回合」。
- 角色升级时先写账本再回写旧 `ledger_head_seq`，触发数据库守卫 `invalid TRPG PC update`；现始终读取最新 PC 行。
- 公共回合解析把 JSON `null` 当成字符串 `"null"` 展示；现在正确忽略空值。
- 重复点击同一选项会命中旧失败回合；现在每次提交生成独立 actionId 并防抖。
- 自由输入不再冒充首个选项；仅接受已发布的公开选项，避免绕过规则。
- **故事草稿/修订指针**：新建故事直接进入编辑器并加载模板；保存草稿不再把已发布故事卡降级或导致内置故事冲突；新存档始终绑定最新已发布修订。
- **成长与奖励**：连续多次洗点不再永久失败，重建构筑会排除全部历史已退款项；奖励按 rewardUnit 独立占档，章节奖励不再被静默吞掉，进入存档/提交后自动幂等补账。
- **恢复与长档**：所选模型按存档持久化，重开后继续回合沿用原模型；未完成回合期间锁定输入与选项，取消生成会终止请求并忽略旧回合迟到结果；超过 200 回合可点「加载更早回合」分页回看。
- **下载鲁棒性**：单流/回退模式同样持久化分段偏移；单镜像不支持 Range 只淘汰该镜像；`Content-Range` 校验已知总大小；暂停/完成/失败保留通知并支持「继续」。

## 🔐 沿用旧版签名

v2.6.0 由 CI 临时 debug 证书签名，与既有安装的证书不同，导致覆盖安装提示「签名不同」。**v2.6.1 恢复使用旧版固定 debug 密钥签名**，CI 现在只产出候选构建，不再直接生成 Release 资产：

- 证书 SHA-256：`81407602512c9087a85962ba400b581255e8168abdeaf485f711fc0104dd10a1`
- 证书 SHA-1：`51cf0e16e7a1aeff653b29ba1e7e53ade7225377`
- 上传前后用 `apksigner verify --print-certs` 核对；并在 `emulator-5554` 上用已发布的 v2.5.3 安装包执行 `adb install -r` 升级到 2.6.1，确认签名一致且本地存档/数据保留。

## 下载与校验

| 项目 | 内容 |
|---|---|
| APK | [LuzzyRi-2.6.1.apk](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.1/LuzzyRi-2.6.1.apk) |
| 版本 | 2.6.1 |
| 构建 | 212 |
| 包名 | `com.luzzymeow.luzzyrp.rikkahub.debug` |
| 最低系统 | Android 8.0 / API 26（targetSdk 37） |
| 文件大小 | 156,862,889 bytes |
| SHA-256 | `b6939fe9c433c43cde1ed47a3a0924833a19396578f5cdcf062bcb50c671b54a` |

versionCode: 212

SHA-256: b6939fe9c433c43cde1ed47a3a0924833a19396578f5cdcf062bcb50c671b54a

Signer-SHA-256: 81407602512c9087a85962ba400b581255e8168abdeaf485f711fc0104dd10a1

## 验收记录

- **单元测试**：`:app:testGithubDebugUnitTest :ai:testDebugUnitTest` 全部通过；app 269 suites / 1,915 tests，ai 62 suites / 463 tests，0 failures / 0 errors；1 个 skip 为 `DeepSeekImporterTest` 的可选真实归档（环境变量未设置）。
- **定向回归**：新增 `TrpgAttemptEstimatorTest`、`TrpgToolSchemaTest` 的 checkRef 长度回归、`TrpgChatPortTest` 的 null/空名称增量回归、路由 hash 稳定性回归与 `UpdateSegmentProtocolTest`。
- **模拟器真机流程**（`emulator-5554`，Android 15 API 35，x86_64）：安装启动；新建存档；完整主线「读信 → 走进巷子 → 返回旧港 → 前往灯塔 → 点燃旧灯 → 等到黎明」推进至结局；生成中强杀进程后继续回合成功；冒险手记各页签；写入记忆；角色属性升级与洗点；故事卡修订发布（revision 2）；分支存档与删除存档。
- **签名与升级**：`aapt2` 核对 package、versionCode 212、versionName 2.6.1、minSdk 26、targetSdk 37；`apksigner` 核对签名 `814076…10a1`；以线上 v2.5.3 APK 覆盖安装后升级到 2.6.1，`adb install -r` 成功且 TRPG 存档保留。

### NOT_RUN

- 真实网络下的镜像带宽对比基准与 4/8 线程速度量化对比（未做受控测速）。
- 发布后旧版更新检测弹窗、后台通知栏暂停/取消的端到端下载复验（发布后补测，结果记录在测试证据文档）。
- 低 API（Android 8–10）、横屏、TalkBack 无障碍与 10,000 回合长档 SLO。
- 公开故事分发、便携故事包与云端同步（不在本版范围）。
