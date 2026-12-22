# NORMAL 动态工具发现设计与实现

调研日期为 2026-12-21。本文记录渐进式工具发现的外部做法、LuzzyRi 采用的应用层设计、当前边界及验证方法。实现事实按同日协调材料和当前工作树核对。

## 1. 调研结论

工具定义过多会占用上下文并降低选择质量。各方案都采用“目录先暴露，候选再取完整定义，最后执行”的渐进过程。供应商原生能力可减少自建检索工作，不过它们依赖指定 API 和模型，工具定义在不同协议中的载入及缓存语义也不完全相同。

### OpenAI Responses Tool Search

Responses API 在 GPT-5.4 及更新模型上支持 `tool_search`。Hosted 模式在请求中预先声明可搜索的工具，由 OpenAI 在本轮返回已加载工具；client-executed 模式向应用发出 `tool_search_call`，应用检索后回送 `tool_search_output`，适合工具集合依赖租户或应用状态的场景。函数、namespace 与 MCP server 都可延迟加载。namespace 初始只公开名称和说明，内层工具的 schema 在搜索后才展开，单个 deferred function 仍会暴露名称与说明。OpenAI 建议按意图分组，每个 namespace 尽量少于 10 个函数。新发现工具追加到上下文末尾，以保留已有 prompt cache 前缀。

适合固定且较大的 OpenAI 工具目录，也可通过 client-executed 模式纳入运行时权限过滤。它只覆盖 Responses API 的适配路径，无法单独解决 Chat Completions、Anthropic、Gemini 与聚合供应商的一致性。来源为 [OpenAI Tool Search](https://developers.openai.com/api/docs/guides/tools-tool-search)。

### Anthropic Tool Search

Anthropic Messages 提供 BM25 自然语言搜索与 regex 搜索。请求里仍需发送完整工具目录，并把需延迟的定义标记为 `defer_loading: true`。初始模型上下文仅包含搜索工具与 eager 工具。搜索结果以 `tool_reference` 返回，由 API 展开成真实工具定义。单请求最多 10,000 个 deferred tools，默认返回 5 个，可将 `limit` 设为 1 至 10,000。regex pattern 最长 200 字符，BM25 query 最长 500 字符。搜索工具本身必须保持 eager。文档列出的模型支持范围为 Claude 4.5 及更新型号。deferred tool 不能同时设置 `cache_control`。

该机制适合 Anthropic 原生请求，schema 选择与展开由服务端处理。它会改变流式事件和消息历史，客户端需识别 `server_tool_use`、搜索结果及 `tool_reference`。全量定义仍发到 API，因此节省主要落在模型上下文而非请求传输字节。Anthropic 建议工具数量达到 10 个、定义超过 10k tokens 或选择准确率下降时使用，并保留 3–5 个高频 eager 工具。其文档举例称多服务器目录可占约 55k tokens、工具搜索通常减少 85% 以上；这是供应商报告值，不作为本应用实测基准。来源为 [Anthropic Tool Search](https://platform.claude.com/docs/en/agents-and-tools/tool-use/tool-search-tool) 与 [Advanced Tool Use](https://www.anthropic.com/engineering/advanced-tool-use)。

### MCP Progressive Discovery

MCP 客户端最佳实践描述三层发现。Catalog 返回名称和简述，Inspect 只载入候选工具的完整 schema 与文档，Execute 使用该定义调用工具。检索可用词项匹配、BM25、regex、向量、子代理或混合方案。文档建议把工具定义占上下文窗口的 1%–5% 作为逐步发现的启用阈值示例，并缓存主机侧工具定义、响应 `list_changed` 后刷新索引。

MCP 文档指出许多供应商会缓存包含 tools 数组的 prompt 前缀。若对话中途新增、删除或重排工具，缓存 miss 可能抵消省下的 schema tokens。可把新定义追加到缓存断点后，或用固定的 `call_tool(name,args)` 入口维持 tools 数组稳定。代码沙箱中的 programmatic tool calling 能减少中间结果往返，但 LuzzyRi 没有任意代码执行环境，不适合作为首版路径。来源为 [MCP Client Best Practices](https://modelcontextprotocol.io/docs/2026-07-28/develop/clients/client-best-practices)。

### ToolRAG、LangChain、Gorilla 与社区实践

- [ToolRAG](https://github.com/antl3x/ToolRAG) 将 MCP 工具登记后，对描述与参数建立 embedding，再按用户 query 做语义检索并只交付候选定义。它能处理部分词面差异，代价是嵌入模型、向量检索、阈值与漏召回治理。项目 README 描述的是一种社区实现，不构成跨模型可靠率的独立评测。
- [LangChain built-in middleware](https://docs.langchain.com/oss/python/langchain/middleware/built-in) 的 `LLMToolSelectorMiddleware` 让选择模型根据工具名和描述筛选主模型可见集合，支持 `max_tools`、`always_include` 及解析失败策略。它带来额外模型调用、延迟与费用，工具定义也要进入选择请求。
- [Gorilla](https://arxiv.org/abs/2305.15334) 将 API 文档检索与 API 调用生成结合，并以 HuggingFace、TorchHub、TensorHub API 建立 APIBench。论文支持“检索当前接口说明有助于减少错误 API 用法”的方向，但其模型训练与 APIBench 不能直接证明 LuzzyRi 本地词项召回的效果。
- B 站社区讨论覆盖 tool search、MCP、Skills 与上下文控制，可用于跟踪开发者关注点，本文不把视频观点用作技术规范或正确率证据。[视频一](https://www.bilibili.com/video/BV18SCqz2EGV)、[视频二](https://www.bilibili.com/video/BV18cUpzDEPg)。

## 2. LuzzyRi 设计

### 范围与模型可见工具

动态发现只在 NORMAL 记忆模式启用。RP 正文维持既有全量直接工具定义、schema 与顺序。RP analysis 阶段仍传空工具列表。原生 OpenAI 或 Anthropic `tool_search` 未接入，当前逻辑由本地 Kotlin Agent 管线执行，可跨 Chat Completions、Responses、Anthropic Messages、Gemini 与已支持的代理供应商共用。

`AgentRequest.tools` 保留完整真实执行注册表，`exposedTools` 决定模型本步可见的工具。NORMAL 请求存在非 eager 目录项时，模型固定看到 `discover_tools`、`load_tools`、`invoke_tool`，以及本轮需要的 eager 工具。`ask_user` 始终 eager。群聊执行器注册 `group_speak`、`group_pass` 时也保留其原名与直接调用语义。动态目录不包含这三个 eager 项。若没有目录项，不加入三项 meta-tools。

### 目录、加载与调用

`DynamicToolSearch` 在请求建立时从已注册工具缓存名称、描述、schema 与分类检索文本。搜索为本地确定性词项匹配，不访问网络或 embedding 服务。它对名称、描述和 schema 属性命中加权，同分按注册顺序，单次最多返回 8 个候选，简述最长 280 字符。无匹配时返回扩宽关键词与可用分类。目录只由当前助手实际注册的工具生成，不向模型泄露禁用项。

`load_tools` 最多加载 8 个不同名称，返回完整描述、`input_schema` 的 properties 与 required 项及使用约束。未知或未启用名称返回错误。`invoke_tool` 接收真实工具名和 JSON object 字符串参数，拒绝错误类型、无效 JSON、未知名及不可用工具。调用时再次从最新角色设置建立授权注册表，并按实时 schema 校验 required、常见 JSON 类型、enum、嵌套 object/array、字符串边界、数值范围、数组数量及嵌套 `additionalProperties=false`，随后执行真实 Tool。

### 审批、恢复、多模态与 UI

`invoke_tool` wrapper 由 AgentLoop 解析成真实 Tool 与参数，再按真实 Tool 的 `needsApproval()` 进入既有审批状态机。用户批准后沿用同一个外层 tool call 继续执行。每步/整轮 32/128 次调用预算、tool call ID、batch ID、step index、调用与结果配对、取消和恢复仍走原 AgentLoop。调用前会重新校验当前记忆模式、工具启用状态与 schema。群聊 SELF_DECIDE 的 `group_speak` / `group_pass` 同时进入完整 AgentRequest registry 与非空 `exposedTools`，并保持调用顺序去重。

真实工具返回的 Text、图片、文档、音频及 transient metadata 保留完整部件，继续通过 AgentLoop 原有输出预算和媒体清理。历史协议保存模型实际调用的 `invoke_tool` wrapper；所有依赖具体工具名或参数的既有下游消费者都解析有效调用，包括引用点击、悬浮窗/Phone Use 检测、`ask_user` 处理、记忆写入审计、模型输出预算、压缩排除、文件编辑摘要、导出和聊天列表预览。搜索与 B 站调用仍应用 32 KiB 模型输出预算，持久化工具结果不因该预算而截断。消息 UI 映射使用副本解析真实工具名与参数，因此工具标题、图标、摘要、详情、`present_file` 交付卡及 `show_image` 提升仍按真实工具显示。

### 子代理 gate 与 KV

`subagent` 工具只在 NORMAL 且当前角色启用了 AgentTeam 时注册。Lead inbox 也只在 NORMAL、AgentTeam 开启、非 RP analysis 且请求允许注入时消费。RP 已有 Team/Run 数据保留，但 RP 对话不注册子代理工具，也不消费 inbox。

固定的三个 meta-tool schema 及其顺序在 NORMAL 各步保持稳定，真实工具注册表留在应用侧。目录和动态调用解析复用创建请求时有效的 Assistant 快照与 Model 实例，保留会话工作区和已选上下文，同时将本次请求目录与当前开关、绑定和权限求交。调用仍限制在最初目录中可见的真实工具集合，后来才启用的工具不会在同一请求中出现；角色离开 NORMAL 后，动态解析不可用。工具调用与结果按既有追加式历史落入同一轮，不重排已发送工具定义，不在步骤间把候选 schema 拼进 tools 数组。这样避免动态 schema 重排打断稳定 KV 前缀，同时保留已批准调用的审计关联。

## 3. 局限与未实现

- 词项检索依赖名称、描述和 schema 词汇及固定中英文分类词，不理解语义同义词。工具描述质量会直接影响召回。
- Schema 校验是当前需要的子集，不是完整 JSON Schema。根级未声明字段目前会忽略，`oneOf`、`pattern` 和条件 schema 未实现。调用返回错误可让模型修正参数并重试，但未召回工具仍需模型改写 query。
- 审批判定发生在解析阶段。执行阶段重建授权注册表并再次验参，但不重新触发审批判定，因此配置恰在审批解析后从免审批改成需审批时存在并发窗口。
- `AgentRequest.tools` 仍持有完整目录，减少的是模型可见 schema。完整定义暂存在应用请求内存中。没有启用供应商原生 deferred loading，未实现 embedding、subagent selector 或全量工具漏召回回退。

## 4. 测试与 token 量化

最终测试命令为 :app:testGithubDebugUnitTest :ai:testDebugUnitTest --no-daemon --no-configuration-cache --rerun-tasks --console=plain，退出码 0。v2.5.0 最终全量测试为 2,289 项（app 1,850、ai 439），0 失败、0 errors、1 个依赖可选真实归档假设的 skip。DynamicToolBudgetTest 使用生产 DynamicToolSearch 与 exposedToolsForTurn 构造 NORMAL 可见工具，并调用 OpenAI Chat Completions 请求 serializer。
### 可复核的 token fixture

比较输入是 119 个 tool definitions 的代表性 fixture，包含 22 个生产 schema builder 和 97 个 representative schemas / descriptions / prompts。生产 builder 覆盖 ask_user、RP grep/random、memory 与 worldbook knowledge；其余设置、工作区、Skill、MCP 和平台工具依赖应用服务，JVM 测试中用代表性输入代替。NORMAL 一侧是同一序列化请求中的四个工具 `discover_tools`、`load_tools`、`invoke_tool` 和 `ask_user`。测试断言这四项存在，并确认 `search_web`、`worldbook_manage` 不在 NORMAL 可见集合。

| Tokenizer | 完整代表性 fixture | NORMAL 可见工具 | 差值 | 减少比例 |
|---|---:|---:|---:|---:|
| `cl100k_base` | 24,832 | 569 | 24,263 | 97.71% |
| `o200k_base` | 25,134 | 576 | 24,558 | 97.71% |

fixture 序列化后两侧均为 compact UTF-8 JSON，保留非 ASCII 字符，tokenizer 来自 Python `tiktoken` 0.14.0。完整侧 124,221 字符 / 125,746 UTF-8 bytes；NORMAL 侧 2,761 字符 / 2,761 UTF-8 bytes。上述比例只描述这个固定 fixture，不能当作完整安装态运行期 registry 或具体模型/provider 的精确 schema token 计数，也未测真实供应商调用成功率。复现细节和原始输出路径记录于 `D:/.Luzzy/Temp/v250-coordination/dynamic_tool_token_metrics.md`。

在仓库根目录配置 `JAVA_HOME` 和 `GRADLE_USER_HOME` 后运行测试并输出实际序列化 JSON：

~~~powershell
$env:JAVA_HOME = 'D:\.Luzzy\Tool\Java\jdk-21'
$env:GRADLE_USER_HOME = 'D:\.Luzzy\Tool\Gradle'
$env:TIKTOKEN_CACHE_DIR = 'D:\.Luzzy\Temp\v250-coordination\tool-token-cache'
$env:LUZZY_DYNAMIC_TOOL_BUDGET_OUTPUT = 'D:\.Luzzy\Temp\v250-coordination\tool-token-cache\dynamic-tool-budget.json'
.\gradlew.bat :app:testGithubDebugUnitTest --tests 'me.rerere.rikkahub.data.ai.tools.DynamicToolBudgetTest' --no-daemon --no-configuration-cache --console=plain
~~~

再用 Python `tiktoken` 对保存的 Chat Completions `messages` 和 `tools` 以相同紧凑 JSON 编码计数：

~~~python
import json
from pathlib import Path
import tiktoken

source = Path(r'D:\.Luzzy\Temp\v250-coordination\tool-token-cache\dynamic-tool-budget.json')
data = json.loads(source.read_text(encoding='utf-8'))
for name in ('cl100k_base', 'o200k_base'):
    encoder = tiktoken.get_encoding(name)
    for side in ('full', 'normal'):
        request = data[side]
        payload = json.dumps(
            {'messages': request['messages'], 'tools': request['tools']},
            ensure_ascii=False,
            separators=(',', ':'),
        )
        print(name, side, len(payload), len(payload.encode('utf-8')), len(encoder.encode(payload)))
~~~
