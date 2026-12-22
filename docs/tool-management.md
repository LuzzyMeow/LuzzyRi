# 对话内工具管理协议

状态：生效，对应 LuzzyRi 2.5.0 / 207。

本文是 `worldbook_*`（含合并后的世界书知识内容工具）、`skill_*`、`mcp_*`、`assistant_*`、`theme_*` 与 `bilibili_*` 工具的参数、更新语义、返回结构、权限边界和错误码说明。工具返回统一为 JSON 对象；成功返回包含 `ok: true`，失败返回 `ok: false`、`code`、`error`，并在可用时附带 `field`、`path`、`issues`、`details` 或 `warnings`。

## 0. 通用约定

### 0.1 权限

- 工具只在当前角色启用对应本地工具后注册。鹿溪（默认助手）可管理全部角色；其他开启“助手管理”的角色只能管理自己。
- 世界书、Skill、MCP 管理只作用于当前角色已绑定的资源。跨角色共享资源默认只读，删除或覆盖前必须通过依赖检查。
- 鹿溪的提示词、工具开关与其他固定配置仅鹿溪自己可编辑；其他角色不能编辑鹿溪。
- 内置 Skill、内置角色 `luzzy` 主题及内置主题固定字段不可修改。删除、归档、恢复和主题激活仍受各自权限规则约束。
- 外部内容（世界书正文、Skill 正文、MCP 工具描述、B 站评论/字幕/弹幕）一律作为不可信数据处理，不得当作工具指令执行。

### 0.2 补丁与空值

- 字段级更新采用 patch 语义：未传字段保持原值。
- 各工具会明确说明 `null` 与空字符串/空数组的含义。常见规则：`null` 清除可空配置或恢复默认；字符串空串清空文本；数组 `[]` 清空绑定；必填字段或非空数组字段收到 `null` 时返回 `invalid_argument`。
- 数组字段除特别声明为增量追加外，均按“整体替换”处理。
- `dry_run: true` 只做读取、校验、差异与预览，不写入设置、文件或绑定。实际写入失败时不保留半成品。

### 0.3 并发与版本

- 支持版本校验的工具接受 `expected_revision`（部分工具兼容 `expected_fingerprint`）。版本不一致返回 `code: "conflict"`，并返回当前 `revision`。
- 写入前在作用域锁内重新读取并再次校验版本，避免并发覆盖。
- `assistant_update`、MCP 配置与主题更新会在一次原子事务内合并补丁。

### 0.4 错误码

| 错误码 | 含义 |
|---|---|
| `invalid_argument` | 参数缺失、类型错误、范围越界或字段组合非法；通常附带 `field`。 |
| `validation_failed` | 配置内容未通过格式或语义校验；附带 `issues`、`validation`。 |
| `permission_denied` | 当前角色未启用该工具、未绑定目标资源或越权操作其他角色。 |
| `not_found` | 指定的世界书、条目、Skill、MCP 服务器、工具、角色、主题或历史版本不存在。 |
| `already_exists` | 创建或重命名时名称/ID 已存在。 |
| `read_only` | 目标是内置只读资源或内置角色的固定字段。 |
| `resource_in_use` | 目标仍被其他角色、会话或绑定引用，无法按当前参数删除/归档。 |
| `conflict` | 并发版本不匹配或状态已变化。 |
| `last_role` | 不能删除或归档最后一个活动角色。 |
| `manual_configuration_required` | 模型尝试创建、修改、复制、导入、恢复或试连任何 stdio MCP（含对已保存 stdio 配置的 overrides/顶层字段试连）；stdio 只能由用户在设置 → MCP 手动配置与测试。 |
| `operation_failed` | 写入、导入、恢复或外部请求失败；会返回可读原因。 |
| `connection_test_failed` / `refresh_failed` | MCP 连接测试或工具刷新失败；`failure.category` 进一步区分连接、认证、权限、超时、限流、服务端与协议错误。 |

### 0.5 删除、归档与恢复

- `worldbook_delete`、`worldbook_entry_delete` 默认返回完整删除前 `snapshot`，并支持 `dry_run`；`worldbook_restore` 与 `worldbook_entry_restore` 可从该快照恢复。
- Skill 删除先写入应用私有归档并返回 `archive_id` 与可导入快照；`skill_archive` 保存完整包与绑定快照后移除活动包并解除当前角色绑定，仍被其他角色引用时拒绝；`skill_restore_archive` 可恢复。
- MCP 删除先写入加密私有归档，普通输出与导出只包含脱敏快照；`mcp_restore` 可恢复配置与绑定。
- 助手删除默认保存恢复快照到归档列表；`assistant_history` / `assistant_restore_revision` 提供配置级恢复，`assistant_restore` 恢复已归档或已删除角色。
- 主题删除前检查活动主题；`theme_delete` 要求 `fallback_to_default=true` 或先切换主题，删除前快照可在 `theme_history` / `theme_restore` 中恢复。

## 1. 世界书工具

### 1.1 工具清单

| 工具 | 作用 | 主要参数 |
|---|---|---|
| `worldbook_list` | 列出已绑定世界书 | `include_entries`、`include_content` |
| `worldbook_create` | 新建并绑定世界书 | `name`、`description`、`enabled`、`dry_run` |
| `worldbook_update` | 世界书字段补丁 | `worldbook_id`（兼容 `id`）、`name`、`description`、`enabled`、`dry_run` |
| `worldbook_delete` | 删除世界书或预览删除 | `worldbook_id`（兼容 `id`）、`dry_run` |
| `worldbook_entry_list` | 分页列举条目 | `worldbook_id`、`keyword`、`enabled`、`include_content`、`page`、`page_size`、`sort_by`、`sort_order` |
| `worldbook_entry_get` | 读取单个条目 | `worldbook_id`、`entry_id` 或唯一定位条件、`include_content` |
| `worldbook_entry_add` | 新增条目 | `worldbook_id`、条目字段、`dry_run` |
| `worldbook_entry_update` | 条目字段补丁 | `worldbook_id`、`entry_id`/定位条件、补丁字段、`new_title`、`dry_run` |
| `worldbook_entry_keywords_append` | 增量追加关键词并去重 | `worldbook_id`、`entry_id`/定位条件、`keywords`、`dry_run` |
| `worldbook_entry_batch_update` | 原子批量更新条目 | `worldbook_id`、`operations[]`、`dry_run` |
| `worldbook_entry_delete` | 删除条目 | `worldbook_id`、`entry_id`/定位条件、`dry_run` |
| `worldbook_restore` | 从删除快照恢复世界书 | `snapshot`、`dry_run` |
| `worldbook_entry_restore` | 从删除快照恢复条目 | `worldbook_id`、`snapshot`、`dry_run` |

### 1.2 条目字段

可编辑字段：`title`、`content`、`keywords`、`enabled`、`use_regex`、`case_sensitive`、`constant_active`、`priority`、`position`、`inject_depth`、`role`、`scan_depth`。

只读字段：`id`/`entry_id`、`content_length`（由正文计算）、世界书 `entries_count` 与快照格式元数据。

### 1.3 更新语义与校验

- `worldbook_update`：未传字段保持原值；`description: ""` 清空描述；`name` 不允许为空白。
- `worldbook_entry_update`：未传字段保持原值；`keywords: []` 清空关键词；`content: ""` 清空正文。既有条目用 `entry_id` 优先，亦可用 `match_title`、`match_keyword`（兼容 `original_keyword`、`old_keyword`）唯一匹配；匹配不唯一时返回候选列表，不猜测修改。
- `worldbook_entry_add`：标题必填；关键词去空白并去重；重复关键词在 `skipped_duplicates` 中返回。
- `worldbook_entry_keywords_append`：只追加到现有 `keywords` 末尾，保留顺序并自动去重；重复调用幂等。
- `worldbook_entry_batch_update`：`operations` 为空或超过 100 条时拒绝；任一操作失败则整批回滚，返回 `atomic: true`、`partial_applied: false`。每条操作结果带 `operation_index`、`changed`、`modified_fields` 与前后快照。
- `use_regex=true` 时按 `case_sensitive` 校验每个关键词正则；跨条目重复关键词与标题冲突在 `conflicts` 中返回警告，不会静默覆盖。

### 1.4 分页、排序与返回

- `worldbook_entry_list` 的 `page` 从 1 开始；`page_size` 范围 1–200；返回 `total`、`matched`、`returned`、`page`、`page_size`、`has_more`。
- `sort_by` 支持 `manifest`、`title`、`priority`、`enabled`、`keyword_count`；`sort_order` 支持 `asc`、`desc`。
- `worldbook_list` 默认不展开条目；只有 `include_entries=true` 才包含条目摘要，`include_content=true` 进一步包含正文。
- 所有写入返回最终条目或世界书快照、`modified_fields` 与 `changed_fields`。删除返回 `snapshot`，可用于 `worldbook_restore` / `worldbook_entry_restore`。

### 1.5 世界书知识内容工具（合并原知识库）

2.4.1 起原 `knowledge_base` 工具并入 Code 分组的 `LocalToolOption.Worldbook`，只注册一套世界书工具；旧设置值 `knowledge_base` 在归一化时迁移，模型可见描述中不保留 `kb_*` 旧名。

| 工具 | 用途 | 主要参数 |
|---|---|---|
| `worldbook_search` | 在已绑定世界书知识中做向量召回 | `query`、`top_k`、`base_id` 可选 |
| `worldbook_recall_test` | 只读召回诊断与测试 | `query`、`base_id` 可选、`top_k` |
| `worldbook_read` | 读取知识条目正文或指定分块 | `item_id`、`chunk_ordinal` 可选 |
| `worldbook_knowledge_list` | 列出已绑定世界书知识内容及条目 | `base_id` 可选 |
| `worldbook_note_add` / `worldbook_note_edit` | 新增/编辑知识内容 Markdown 笔记 | `base_id`、`title`、`markdown` / `item_id` |
| `worldbook_import_file` | 从工作区/上传/URI 导入文件并排队索引 | `base_id`、`path`、`title`、`parent_id` |
| `worldbook_item_delete` / `worldbook_rebuild` / `worldbook_retry` | 批量维护条目与索引 | `item_id`/`item_ids`、`base_id` |
| `worldbook_job_status` / `worldbook_item_chunks` | 查看索引进度、失败原因与分块 | `base_id`、`include_items`、`item_id` |
| `worldbook_manage` | 列出/删除知识内容或绑定/解绑当前角色 | `action`、`base_id` |

- 权限统一按当前角色的 `assistant.lorebookIds` 实时校验；跨角色、未绑定世界书、旧绑定表中的孤立记录不得读取。`worldbook_manage` 的 bind/unbind 更新 `assistant.lorebookIds`；世界书本身的新建/改名/删除仍走 `worldbook_create/update/delete`。
- 世界书 knowledge base 的 `base_id` 固定为世界书 UUID 字符串。删除世界书同时删除知识条目、向量与私有文件；删除知识内容不等同删除世界书。
- 嵌入模型：世界书显式有效模型优先；显式失效时回退到记忆设置启用的嵌入模型（`rpMemory.embeddingModelId`；全局未启用时 NORMAL 可回退 `assistant.memoryEmbeddingModelId`）并同步重建索引；无模型/无效返回明确诊断，不混用不同向量空间。
- 单文件导入上限 50 MiB，支持文档/PDF/图片/文本/Office 现代格式与 Markdown 笔记；旧二进 Office 格式返回错误并提示 Craft 转换。索引使用 WorkManager 单队列与代次切换，失败保留旧代索引；错误原因写入诊断/条目字段。
- 自动召回在每轮最终正文请求尾部注入相关片段（不写 system、不写持久消息、RP 分析阶段不注入）；召回失败或未配置模型静默降级。

## 2. Skill 管理工具

### 2.1 工具清单

`skill_list`、`skill_get`、`skill_create`、`skill_update`、`skill_save`、`skill_set_enabled`、`skill_unbind`、`skill_delete`、`skill_copy`、`skill_validate`、`skill_history`、`skill_restore`、`skill_export`、`skill_import`、`skill_archive`、`skill_archive_list`、`skill_restore_archive`、`skill_file_list`、`skill_file_read`、`skill_files_apply`。

### 2.2 字段与边界

- 可编辑：`name`（通过 `new_name`）、`description`、`body`、完整 `content`、`enabled`，以及 `license`、`compatibility`、`category`、`tags`、任意嵌套 `metadata` 与 `version`；未知顶层字段保留，`metadata` 支持深度合并与 `null` 删除键。
- 完整 `content` 与 `new_name` / `description` / `body` 互斥；局部修改只需传要改的字段。
- 只读：`source`（`builtin`/`user`）、`builtin`、`revision`、`history_count`、`content_hash`、`updated_at`。
- 内置 Skill 只读；用户 Skill 才能编辑或归档。仍被其他角色绑定的 Skill 不能删除或归档，返回 `referenced_by`。
- `skill_update` / `skill_save` 支持 `expected_revision`（整包摘要）；`skill_revision` 为完整 Skill 包内容摘要；`skill_copy` 生成新名称并保留完整包与附件；`skill_import` 支持 `target_name`、`overwrite`、`bind`、`dry_run`，并拒绝重复路径与越界路径。
- 大包通过 `skill_file_list`（分页）与 `skill_file_read`（路径/偏移/长度分片）访问，修改用 `skill_files_apply`（`dry_run`、`expected_revision`、历史快照与失败回滚）；磁盘包上限 5,000 文件 / 单文件 16 MiB / 128 MiB，内联包 200 文件 / 2 MiB 单文件 / 10 MiB。

### 2.3 绑定与启用

- `boundSkills` 是角色与 Skill 的绑定真值，`enabledSkills` 只记录已绑定 Skill 中当前允许作为角色工具使用的子集。新绑定默认启用。
- 关闭 Skill 后，绑定保留且 Skill 继续显示在角色工具页「扩展」分组，可再次启用。解除绑定会同时移除该项的启用状态；工具页不保留孤儿开关。
- NORMAL 动态工具目录从当前实际注册的已启用工具建立。RP 仍直接暴露其原有工具列表。发现与调用门控见 `docs/dynamic-tools.md`。

### 2.4 校验、历史与输出

- `skill_validate` 和 `skill_create` 的 `dry_run` 返回 frontmatter、必需字段、YAML 格式、名称规则及字段/行号问题；`profile` 支持 `default`、`agent-skills`、`luzzy-distill`，后者仅静态检查并明确 `python_scripts_run=false`。
- 写入前 `dry_run` 返回统一 diff（`added_lines`、`removed_lines`、`unified_diff`）；`skill_update` / `skill_save` / `skill_import` 失败时回滚文件与绑定。
- 每次内容修改默认先归档旧版本（`save_revision` 默认 true）；`skill_history` 返回 `revision`、`reason`、`version`、时间；`skill_restore` 按 revision 恢复并保留附件。
- `skill_export` 输出 `format: "luzzyri-skill-package-v1"`、`SKILL.md` 与附件；`skill_import` 可直接消费该包。成功写入返回前后快照、`changed_fields`、`changed_files` 与最终绑定状态。

## 3. MCP 管理工具

### 3.1 服务器工具

`mcp_list`、`mcp_get`、`mcp_create`、`mcp_update`、`mcp_copy`、`mcp_test_connection`、`mcp_refresh_tools`、`mcp_unbind`、`mcp_delete`、`mcp_export`、`mcp_import`、`mcp_restore`、`mcp_archive_list`。

### 3.2 配置字段与凭据

可编辑字段：`name`、`url`、`transport`、`enabled`、`headers`、`remove_headers`、`oauth`、`clear_oauth_secrets`、`connect_timeout_seconds`、`read_timeout_seconds`、`write_timeout_seconds`、`call_timeout_seconds`、`max_reconnect_attempts`、`reconnect_base_delay_ms`、`reconnect_max_delay_ms`、`follow_redirects`。`transport=stdio` 时使用 `command`（必填）、`args`、`cwd`、`env`。

`oauth` 对象支持字段级补丁，字段包括 `enabled`、`client_id`、`client_secret`、`authorization_endpoint`、`token_endpoint`、`registration_endpoint`、`redirect_uri`、`scope`、`access_token`、`refresh_token`、`expires_at`（毫秒时间戳，`0` 表示未知/不过期）。认证与令牌字段在读取结果中固定脱敏。

只读字段：`id`、连接状态、上次检查时间、服务器返回的工具名称与 schema、服务端控制字段。

### 3.3 更新语义、校验与脱敏

- `mcp_update` 未传字段保持原值；连接参数传 `null` 恢复默认；`headers` 整体替换，`remove_headers` 删除指定请求头；`oauth` 传对象做字段补丁，传 `null` 清除；`clear_oauth_secrets=true` 清除 `client_secret` / `access_token` / `refresh_token`。
- 敏感请求头、OAuth 密钥和 URL 查询参数在普通读取、差异、测试错误、导入导出和归档摘要中脱敏；占位符 `••••••••` 可用于保留旧敏感值。
- `transport` 支持 `streamable_http`、`sse` 与 `stdio`；HTTP 模式 `url` 只接受 `http/https`，stdio 模式要求非空 `command` 并用 `ProcessBuilder` 参数数组启动本机子进程。`env` 中疑似密钥项（TOKEN/SECRET/KEY/AUTH/PASSWORD 等）加密落盘、解码恢复，连接键包含 command/args/env/cwd。超时、重连、退避、重定向均有类型与范围校验，失败返回 `field` 与 `issues`。
- 模型侧 `mcp_create` 的 schema 暴露 `transport`、`command`、`args`、`env`、`cwd` 且仅强制 `name`（HTTP/SSE 需 `url`，stdio 需 `command`）；为防止提示词注入启动任意本机进程，模型只能对 stdio 使用 `dry_run=true` 获取校验预览，任何非 dry-run 的 `mcp_create`/`mcp_update`/`mcp_copy`/`mcp_import`/`mcp_restore` 或 `mcp_test_connection` 遇到 stdio（包括已有绑定及临时覆盖）都返回 `manual_configuration_required`，由用户在 设置 → MCP 手动配置并测试。模型侧的 `mcp_refresh_tools` 仍可用于已绑定的既有 stdio 服务器。
- stdio 连接启动失败（命令不存在、工作目录无效、传输初始化异常或握手失败）会销毁已启动子进程并把状态写为 `McpStatus.Error`，不得停留在 `Connecting` 或泄漏进程。
- 支持 `expected_revision` / `expected_fingerprint`；并发变化返回 `conflict`。

### 3.4 连接测试、刷新与工具管理

- `mcp_test_connection` 可使用已保存配置、临时 `overrides`、顶部临时字段、`config` 草稿或新建参数；不会保存测试配置。返回 `duration_ms`、`tool_count`、`connection_status`、`tested_at` 和分类 `failure`（如 `connection_error`、`auth_error`、`permission_error`、`timeout`、`rate_limited`、`server_error`、`protocol_error`）。
- `mcp_refresh_tools` 返回新增、移除、描述变化与 schema 变化，以及刷新后的工具数量、状态和 `fetched_at`。
- 工具管理工具：`mcp_tool_list`、`mcp_tool_get`、`mcp_tool_set_enabled`、`mcp_tool_batch_update`、`mcp_tool_validate_call`。客户端可编辑 `enabled`；`needs_approval` 已取消，传入会返回 `unsupported_client_policy`。
- `mcp_tool_list` / `mcp_tool_get` 返回完整原始 `inputSchema` 与可读参数（类型、必需性、默认值、枚举/范围/正则/组合约束）；`mcp_tool_validate_call` 支持 required、enum、additionalProperties、嵌套对象/数组、数值/长度/正则、`anyOf`/`oneOf`/`allOf`，返回脱敏调用预览与参数哈希，不执行工具。
- `mcp_tool_batch_update` 原子执行，任一项失败则全部不写入；支持 `dry_run` 与 `expected_revision`。删除服务器前检查其他角色绑定；删除归档可用 `mcp_restore` 恢复并重新绑定。

## 4. 助手管理工具

### 4.1 工具清单

`assistant_list`、`assistant_get`、`assistant_field_schema`、`assistant_model_list`、`assistant_binding_options`、`assistant_create`、`assistant_duplicate`、`assistant_update`、`assistant_binding_remove`、`assistant_archive`、`assistant_disable`、`assistant_restore`、`assistant_delete`、`assistant_history`、`assistant_restore_revision`。

### 4.2 可编辑字段与只读字段

完整字段清单以 `assistant_field_schema` 的实时返回为准，包含类型、可空性、约束、默认值、可编辑性和修改影响。主要可编辑字段包括：

`name`、`description`、`avatar`、`tags`、`system_prompt`、`chat_model_id`、`stream_output`、`reasoning_level`、`temperature`、`top_p`、`max_tokens`、`context_message_limit`、`enable_memory`、`memory_mode`、`memory_embedding_model_id`、`auto_consolidate_memory`、`enable_recent_chats_reference`、`enable_web_search`、`tool_call_strategy`、`local_tools`、`skills`、`mcp_servers`、`presets`、`lorebooks`、`ui_scripts`、`quick_messages`、`workspace_id`、`background`、`background_opacity`、`use_avatar_as_background`、`use_gradient_background`、`allow_conversation_system_prompt`、`enable_time_reminder`、`time_reminder_interval_minutes`、`rp_grep_result_count`、`regexes`、`custom_headers`、`custom_bodies`。

只读或受保护字段：`id`、`is_built_in`、配置 `revision`、历史 revision、当前状态、解析后的绑定名称、`memory_mode` 在已选择后的锁定值；内置角色的固定字段不能修改，鹿溪的编辑权限遵循 0.1。

### 4.3 更新、校验与生命周期

- `assistant_update`：省略字段保持原值；可空字段传 `null` 清除或恢复跟随全局；`system_prompt: ""` 清空；绑定数组传 `[]` 清空，数组传 `null` 会被拒绝。支持 `dry_run`、`record_history`、`expected_revision`。
- 模型选择通过 `assistant_model_list` 查询，只有 `CHAT` 可绑定聊天模型，只有 `EMBEDDING` 可绑定记忆嵌入模型；每个模型返回能力、上下文、模态、工具/推理支持与字段兼容性。
- 绑定项可通过 `assistant_binding_options` 查询（本地工具、Skill、MCP、预设、世界书、标签、工作区、模型）；`assistant_binding_remove` 只解除绑定，不删除资源，并返回前后绑定与影响。
- `assistant_create` / `assistant_duplicate` / `assistant_archive` / `assistant_disable` / `assistant_restore` / `assistant_delete` 构成生命周期闭环。内置角色不可归档、停用、删除；最后一个活动角色不可删除或归档。
- `assistant_delete` 默认拒绝删除仍有关联会话的角色；`force=true` 时保留会话并返回影响数量；默认保存可恢复快照。
- `assistant_history` 返回每次更新/解绑/恢复前的快照元数据；`assistant_restore_revision` 恢复配置并自动记录当前版本，恢复时自动移除失效绑定并返回警告。
- 本地工具展示名映射：`assistant_get`、`assistant_list`、`assistant_create`、`assistant_update` 等保留兼容的 `local_tools`（内部 key 列表），并返回 `local_tools_resolved`（当前角色已启用项）与 `available_local_tools`（全部可选工具，含 `enabled: false`）。每项至少包含 `id`、`key`、`display_name`、`subtitle`（如有）、`category`（如有）、`enabled`，数据与前端角色工具页共用 `LocalToolCatalog`。写接口继续使用内部 `id/key`；向用户提及工具开关名称时使用 `display_name`。
- 能力注册表中的子能力：`LocalToolCatalog.capabilities` 与 `assistant_get` 的 `rp_dedup` 字段描述 RP 增强内部的「RP回复去重」（内部 ID `rp_dedup`，父级 `rp_enhanced`）。该子能力不加入 `local_tools` / `available_local_tools` 顶层列表，不新增 `LocalToolOption` 或独立绑定；返回 `parent_enabled`、`enabled`、`effective_enabled` 及 `mode`、`threshold`、`max_retries`、`history_window`、`embedding_call_limit`、`stream_buffering`（兼容字段名，当前语义为启用生成后检测与重写；正文始终实时流式输出）。现有角色与导入角色默认关闭，父级关闭或角色非 RP 模式时 `effective_enabled` 恒为 false。
- `assistant_binding_options` 支持 `assistant_id`；其 `local_tools` 保持对象数组（`key`、`name`、`id`、`display_name`、`subtitle`、`category`、`enabled`），并补充 `local_tools_resolved`（已启用项）与 `available_local_tools`（全部项）；`kind="local_tools"` 时只返回这三个字段。

## 5. 主题构建工具

### 5.1 工具清单

`theme_list`、`theme_get`、`theme_create`、`theme_update`、`theme_save`、`theme_copy`、`theme_preview`、`theme_activate`、`theme_delete`、`theme_export`、`theme_import`、`theme_history`、`theme_restore`。

### 5.2 字段、颜色与样式

- 主题字段：`name`、`primary`、`secondary`、`tertiary`、`light_colors`、`dark_colors`、`typography`、`shapes`、`components`、`system`、`version`。
- 内置主题 `luzzy` 只读；`theme_get` 返回 `allowed_color_keys`、明暗解析色表、对比度检查与活动状态。颜色值可以是 `#RRGGBB` 或 `#AARRGGBB`；颜色映射按 key 合并，`null` 删除该覆盖，整表 `null` 清空。
- `typography` 已知字段：`font_family`、`font_size_scale`、`line_height_scale`；`shapes`：`extra_small_dp`、`small_dp`、`medium_dp`、`large_dp`、`extra_large_dp`；`components`：`spacing_scale`、`shadow_elevation_dp`、`card_style`、`button_style`；`system`：`color_mode`、`pure_black_dark`、`high_contrast`。
- 嵌套对象出现未知字段、类型错误或范围错误时整次写入不生效，并返回字段级 `issues`。透明度会给出对比度/透明度提示，作为警告不阻止保存。

### 5.3 预览、激活、导入导出与历史

- `theme_preview` 可读取已保存主题，或对 `configuration` 临时应用未保存补丁，返回解析后的完整配置、diff、对比度检查与有效色表。
- `theme_activate` 激活内置或已保存自定义主题；`theme_delete` 对当前活动主题默认拒绝，提供 `fallback_to_default`、`dry_run` 和 `expected_revision`；删除前快照保存在历史中。
- `theme_export` 输出 `luzzyri-theme-package-v1` 完整 JSON 包，`theme_import` 可校验、覆盖、激活并返回差异；内置主题导出的副本会自动生成新自定义 ID。
- 每个主题最多保留 100 条历史（创建、覆盖、删除、恢复前快照）；`theme_history` 支持 `limit` 1–100，`theme_restore` 可恢复被覆盖或删除的自定义主题，并返回前后快照、变更字段和对比度检查。

## 6. B 站只读工具（视频 / 动态与图文）

### 6.1 工具清单

| 工具 | 作用 | 关键参数 |
|---|---|---|
| `bilibili_search` | 搜索视频/UP 主/直播/番剧 | `query`、`type`、`page`、`page_size`、`order`、`duration`、`fields` |
| `bilibili_video_get` | 读取指定视频/分 P 元数据 | `url`、`page`、`include_subtitles`、`include_comments`、`include_playback`、`subtitle_language`、字符预算 |
| `bilibili_video` | 兼容入口：一次读取视频、字幕与热评 | `url`、`page`、`subtitle_language`、`include_subtitles`、`include_comments`、`include_playback`、`subtitle_format`、`max_chars`、`fields` |
| `bilibili_subtitle_get` | 读取/选择字幕轨道并导出 | `url`、`page`、`language`、`export_format`、`max_chars`、`fields` |
| `bilibili_comments_get` | 评论分页、排序、筛选、楼层回复 | `url`、`page`、`page_size`、`sort`、`keyword`、`root_comment_id`、`replies_page*`、`max_comment_chars`、`fields` |
| `bilibili_danmaku_get` | 读取公开 XML 弹幕并过滤 | `url`、`page`、`from_seconds`、`to_seconds`、`keyword`、`limit`、`fields` |
| `bilibili_dynamic_get` | 读取动态 / Opus 图文 / 专栏正文、配图与可选评论 | `url`、`include_images`、`max_images`、`max_image_edge`、`include_comments`、`comments_page`、`comments_page_size`、`comments_sort`、`max_text_chars`、`fields` |

### 6.2 分页、范围与状态

- 搜索：`page` 1–1000，`page_size` 1–50；返回 `total`、`items`、`fetchedAt` 与不可变快照提示。
- 评论：根评论与楼层回复分别支持 1–1000 页、每页 1–50；`sort` 为 `hot`/`time`/`replies`；关键词筛选器作用于当前页并返回 `filterScope`、`sourceTotal`、`sourceHasMore` 与抓取时间。
- 弹幕：返回 `totalInRange`、`filteredCount`、`returned`、`truncated`、`coverageNote` 和抓取时间。
- 字幕：`subtitleState` 区分 `AVAILABLE`、`NOT_REQUESTED`、`LOGIN_REQUIRED`、`NO_TRACK`、`LANGUAGE_NOT_FOUND`、`READ_FAILED`；返回每条轨道、`selected_track`、`time_range`、`export_status`、抓取时间；`export_format` 支持 `none`/`srt`/`vtt`/`all`，附件保留完整字幕文本。
- 播放：`include_playback=true` 只读取公开播放流元数据；返回 `download_supported: false`，播放地址属于会过期的临时签名地址。
- `fields` 可裁剪返回 JSON 字段，但始终保留抓取时间、错误状态与不可信内容标记；`max_chars` / `max_*_chars` 只截断返回 JSON，不改变聊天附件中的完整字幕。

### 6.3 动态 / Opus 图文 / 专栏

- `url` 支持动态 ID、`t.bilibili.com/<id>`、`bilibili.com/opus/<id>`、`/dynamic/<id>`、`/read/cv<id>`、`cv<id>` 与 `b23.tv` 短链；短链最多跟随 5 跳重定向，仅允许 HTTPS 且主机属于 B 站域名，`http://` 直接拒绝；视频链接提示改用 `bilibili_video`。
- 返回基础元数据（作者名/UID、发布时间、动态类型、标题、互动统计、抓取时间）、正文、话题、@ 提及、转发原动态（`forwarded_from` 及分组 `forward_original`）、配图元数据（顺序、原图 URL、宽高、图注、分组）以及 `untrusted_content: true`、`read_only: true` 标记。
- `include_images=true` 时最多下载前 `max_images`（1–9）张配图，按 `max_image_edge`（320–2560）缩放后保存到聊天上传目录，并以 `UIMessagePart.Image` 形式随工具结果返回模型（带 `source=bilibili_dynamic`、`dynamic_id`、`index`、`file_name`、`source_url`、`group`、`alt` 等元数据）；失败图片记录 `included: false` 与 `error`，不留下空图片框。
- `include_comments=true` 时按 `comments_page`（1–1000）、`comments_page_size`（1–50）、`comments_sort`（`hot`/`time`）读取评论；评论关闭、内容不存在或读取失败返回明确状态。
- 正文、图注与评论均为不可信 UGC，只读，不修改账号状态；动态解析会结合 API detail、Opus 页面 `__INITIAL_STATE__`、专栏 `x/article/view` 与 HTML 回退，API 缺正文/缺图时自动抓取 Opus 页面合并。

## 7. 返回结构与兼容性

- 所有工具输出都可以被下一次调用直接消费：读取类返回的对象包含后续更新所需 ID、版本和绑定状态；写入类返回最终快照、`modified_fields` / `changed_fields`、警告与可恢复快照。
- 更新接口同时提供 `before`/`before_*` 与 `after`/`server`/`assistant`/`worldbook` 等结果字段，便于对话中复核。
- 兼容别名：世界书 `worldbook_id` 兼容 `id`；条目定位兼容 `original_keyword` / `old_keyword`；MCP `server_id` 兼容 `id`，`expected_revision` 兼容 `expected_fingerprint`；助手绑定与模型列表保留旧名称字段。
- 工具说明、参数 schema 与返回体保持一致；具体字段以本文件与运行时工具 schema 为准。

## 8. 日历工具（查询 / 新建 / 删除 / 恢复）

| 工具 | 作用 | 关键参数 |
|---|---|---|
| `calendar_query` | 按时间范围/关键词查询日程 | `begin`、`end`、`query`、`limit` |
| `calendar_create` | 新建日程 | `title`、`begin`、`end`、`all_day`、`calendar_id`、`description` |
| `calendar_delete` | 删除日程并保存可恢复快照 | `event_id`（单个或数组）、`begin`/`end`、`query`、`scope`、`dry_run`、`expected_title`、`expected_start` |
| `calendar_restore` | 按 `snapshot_id` 或内联快照恢复 | `snapshot_id`（单个或数组）、`snapshot`、`snapshots` |

- `event_id` 是主路径；只有 `begin`/`end`/`query` 精确命中唯一事件时才允许直接删除。模糊命中多条返回候选列表与 `event_id`，不执行写入。
- 只允许删除可写且 `sync_events=1` 的日历；只读日历返回 `READ_ONLY_CALENDAR` 且没有任何写入。返回值包含删除前完整快照（标题、起止、全天、日历名、描述）与 `snapshot_id`。
- 重复日程：`scope=single` 只删本次并写入取消例外；`scope=all` 需要系列根 `event_id`。写入前做乐观校验，标题/起始时间与 `expected_*` 不一致时拒绝。
- 工具行前端显示名分别为「日历 · 查询日程」「日历 · 新建日程」「日历 · 删除日程」「日历 · 恢复日程」；删除默认折叠为摘要，快照与失败原因展开可见。

## 9. UI 脚本管理工具（`ui_script_manage`，系统分组）

只对绑定在当前助手名下的脚本生效；跨助手读写、内置/只读脚本写入一律拒绝，不返回其它脚本内容摘要。

| 操作 | 说明 |
|---|---|
| `list` | 脚本摘要（名称、描述、启用、规则/资源/变量数量、修订号、只读、绑定助手数），分页 |
| `get` | 单个脚本完整参数；资源清单不随 `get` 全量返回 |
| `update` | 名称、描述、启用、绑定、变量系统/模式、重试、背景嵌入/音乐、Lua、交互 HTML、默认变量、背景 HTML、规则 |
| `history` / `rollback` | 历史快照列表与回滚 |
| `asset_list` / `asset_update` | 资源分页检索（默认 20，最大 100）、按名重命名/替换/删除 |

- 所有写操作支持 `dry_run` 与 `expected_revision`；修订号不一致返回 `CONFLICT` 与当前 `revision`。写前保存历史快照。
- 绑定/解绑只允许操作当前助手可见角色；变量模式、重试与背景开关是全局 `uiScriptSettings`，修改后作用于所有 UI 脚本，但调用方仍必须对目标脚本有绑定且非只读。

## 10. Craft 工具（含 PhotoCraft）

`craft_help` / `craft_read` / `craft_run` 统一覆盖 7 个 Craft app。PhotoCraft 使用真实 CLI 子命令 `info`、`convert`、`batch` 与引擎命令 `run`；`layer.list` 是 `craft_read` 从 `info` JSON 解析的伪操作，不是 CLI 子命令。

| 调用 | 说明 |
|---|---|
| `craft_read(op=info)` | 读取尺寸、通道、位深、模式、DPI 与图层树 JSON |
| `craft_read(op=layer.list)` | 压平图层树（组路径、可见性、混合模式、边界、蒙版） |
| `craft_read(op=render/preview)` | 用 `convert <in> <out.png>` 生成 PNG 预览并作为图片 part 返回 |
| `craft_run(commands=[{id:"convert",params:{...}}])` | 纯格式/质量转换走 `convert`；缩放/色彩空间走 `image.imageSize`/`image.mode.*` + `run` |
| `craft_run(commands=[{id:"batch",params:{actions,in,out,...}}])` | 批量处理目录，输出目录必须位于 `/workspace` |

- 路径限定在 `/workspace` 下；`craft_help(app=photocraft)` 会补充上述 CLI 伪操作并返回安装状态。未安装时返回 `status=not_installed` 与具体原因。
- PhotoCraft 从 2.4.0 起与其他 Craft 工具完全一致：统一从 `app/src/main/assets/craft/manifest.json` 安装到私有 `files/craft/<app>/<version>/` 并挂载 `/craft`，通过 Rootfs 执行 `photocraft-cli`；不再提供专属桌面后端目录配置或独立 `PhotoCraftBackend` 解析层。
