# UI 脚本链路排查报告（2.3.0）

范围：创建/导入 → 绑定 → 变量系统 → 渲染 → 交互 → 多会话隔离 → 与翻译/分支/导出的交叉 → 性能。
本轮同时新增 `ui_script_manage` 工具（系统分组），因此把“读/写脚本参数”也纳入回归清单。

## 一、问题清单与修复

### 严重

1. **变量文件读写在并发下会撕裂**
   - 复现：变量分析写 `vars.json` 的同时会话启动读取，或两个会话同时首次启动。
   - 期望：同一文件读写串行化，损坏文件不能把默认变量清空。
   - 实际：`UiScriptSession.ensureStarted` 直接读文件，写路径与读路径无共同锁；读到半截 JSON 时旧逻辑会抛异常或覆盖变量。
   - 模块：`data/ai/uiscript/UiScriptSession.kt`、`UiScriptVariableEngine.kt`、`UiScriptVariableFiles.kt`。
   - 修复：读写统一走 `UiScriptFolders.varsMutex`；启动加 `startMutex`；损坏文件保留内存默认值并记录告警；持久化改为原子替换并递增持久化版本号。

2. **全局关闭“启用 UI 脚本”后背景图仍可能显示**
   - 复现：聊天页有脚本绑定背景，关闭全局开关，背景图仍铺在消息后面。
   - 期望：全局关闭时背景、音频、交互 HTML 全部停止。
   - 实际：背景图/音频的 `produceState` 只判断 `settings` 的音频开关，未判断 `enableBackgroundEmbed`；脚本被解绑后旧状态也可能残留。
   - 模块：`ui/pages/chat/UiScriptBackground.kt`。
   - 修复：背景与音频统一由 `UiScriptBackgroundState` 计算，受 `enableBackgroundEmbed` / `enableAudioAssets` 双重控制；解绑/无脚本时显式清空；变量宏先展开再解析 `{{bg::}}`/`{{audio::}}`。

### 一般

3. **数百资源时 WebView 每次请求都线性扫描**
   - 复现：导入 CharX（数百个资源）后滚动聊天，背景/立绘加载明显卡顿。
   - 期望：按名称 O(1) 查找，资源索引只读一次。
   - 实际：`CharxAssetStore` 每次重新解析索引；`UiScript.asset()` 每次线性遍历。
   - 模块：`CharxAssetStore.kt`、`data/model/UiScript.kt`。
   - 修复：`UiScript` 增加 `assetsByName`/`assetsByStem` 懒加载索引；`CharxAssetStore` 增加索引缓存与失效；资源替换/改名后主动 invalidate。

4. **面板按钮连点重复提交**
   - 复现：快速点面板按钮两次，Lua 回调执行两次，变量被重复写。
   - 期望：同一会话同一时刻只执行一次按钮回调。
   - 实际：`onButtonClick` 每次都直接遍历引擎。
   - 模块：`UiScriptSession.kt`、`UiScriptRuntime.kt`。
   - 修复：`buttonMutex.tryLock()` 防重入；交互 HTML 侧 400ms 防重复；回调结束统一 `reloadDisplay`。

5. **单个脚本异常会中断整条消息显示**
   - 复现：某脚本资源宏/规则抛异常，消息正文不再渲染。
   - 期望：失败脚本被隔离，其它脚本与正文继续。
   - 实际：`computeDisplay` 与 `expandAssetMacros` 的异常直接冒泡。
   - 模块：`UiScriptSession.kt`。
   - 修复：逐脚本 `runCatching` 隔离并记录日志；`CancellationException` 继续抛出；转换标志在 `finally` 释放。

6. **删除脚本后历史快照残留**
   - 复现：删除脚本再重新导入同名脚本，历史里仍能看到旧快照。
   - 期望：删除脚本时清理其历史目录。
   - 实际：`UiScriptVM` 只删设置项。
   - 模块：`ui/pages/extensions/UiScriptVM.kt`、`UiScriptHistoryStore.kt`。
   - 修复：删除脚本时同步清理历史目录；工具 `history/rollback` 只读取当前绑定脚本的快照。

### 建议

7. **脚本缺少修订号与只读标记，模型写入容易覆盖并发修改**
   - 修复：`UiScript` 增加 `revision`（旧数据按 1）与 `readOnly`；管理工具所有写操作要求 `expected_revision`，冲突返回 `CONFLICT`，写前保存历史快照并支持 `rollback`。
8. **资源列表一次全量返回**
   - 修复：`ui_script_manage` 的 `asset_list` 分页（默认 20，最大 100）并按名称检索；单次资源修改只接受明确资源名。
9. **解绑角色/助手时的可见性**
   - 修复：管理工具只允许操作绑定在当前助手名下的脚本；越权绑定与跨助手读写直接报错，不返回其它脚本内容摘要。

## 二、新增工具契约

`ui_script_manage`（系统分组，`LocalToolOption.UiScriptManagement`）：

- `list` / `get`：列出绑定脚本摘要或读取完整参数；资源不随 `get` 全量返回。
- `update`：名称、描述、启用、绑定角色、变量系统开关/模式、重试、背景嵌入/音乐、Lua、交互 HTML、默认变量、背景 HTML、规则、资源清单（`asset_list`/`asset_update`）。
- `history` / `rollback`：历史快照与回滚；`dry_run` 返回差异预览。
- 所有写操作支持 `dry_run` 与 `expected_revision`；只读/内置脚本拒绝写入。

## 三、回归清单

自动化（JVM 单测）：

- [x] `UiScriptManagementToolsTest`：`changedFields` 只列实际变更；资源名拒绝 `/`、`\`、控制字符与超长；分页夹取 1..100。
- [x] 编译期检查 `UiScript` 旧数据缺 `revision` 时按 1 处理（序列化默认值）。

需要人工/设备验证（模拟器 `medium_phone`）：

- [ ] 导入 CharX → 绑定角色 → 打开会话：背景、音乐、交互 HTML 按脚本声明生效。
- [ ] 关闭全局“启用 UI 脚本”：背景图、音乐、交互面板全部消失；重新打开恢复。
- [ ] 变量分析写入后切换会话再返回：变量保留，背景/音乐按变量切换。
- [ ] 快速连点面板按钮：只执行一次；消息操作（复制/重新生成/编辑）不重复触发回调。
- [ ] 删除脚本后历史快照不可见；重新导入同 ID 不复活旧历史。
- [ ] 翻译带 HTML 面板的消息：译文与原文版式一致；结构校验失败时原文 HTML + 纯文本译文并列。
- [ ] 通过 `ui_script_manage` 修改启用状态/变量模式/背景 HTML，聊天内立即生效；`history` 可回滚。
- [ ] 对其它助手的脚本执行 `get/update`：返回权限错误且无副作用。

未执行项统一标注 `NOT_RUN`，不以编译通过替代设备验证。
