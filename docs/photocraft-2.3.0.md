# PhotoCraft 接入说明（2.3.0）

> 历史文档：2.4.0 起已移除专属桌面后端目录配置与 `PhotoCraftBackend`，统一走 Craft 清单安装；当前契约见 [docs/photocraft.md](photocraft.md)。

## 后端与版本

- 上游：`storytold/photocraft`，稳定版 **0.24.5**。
- 清单资产：
  - `photocraft-0.24.5-linux-aarch64.tar.gz`，199,564,501 字节，SHA-256 `1475085350211b102e0ff2530d36fc400df581581304dd41acb9366a0de075bf`
  - `photocraft-0.24.5-linux-x86_64.tar.gz`，208,173,237 字节，SHA-256 `b7697f9eda3fd40eaf834f32eea0e249a0d0161e0e507ae8d7bee46bd7dc7815`
- 归档内 CLI 路径：`bin/photocraft-cli`（由真实 tar.gz 列表核对，顶层目录为 `photocraft-0.24.5-linux-<abi>/`）。
- 安装后 CLI：`/craft/photocraft/0.24.5/bin/photocraft-cli`。

以上 URL、大小与摘要均来自 GitHub Releases API，不使用猜测量。

## 真实 CLI 契约

用 0.24.3 Windows 便携包执行 `photocraft-cli --help` 核对；0.24.5 的 Linux 包使用同一 CLI 结构：

```text
Commands:
  convert   Convert between formats
  info      Print the document as JSON (size, mode, depth, layer tree)
  run       Open a file or start a new document, run engine commands, save
  batch     Apply an action list to every image in a directory
  droplet   Run a droplet on images and folders
  commands  List engine commands or show one command's parameters
  mcp       Run the MCP server on stdio
  serve     Keep one headless session open
```

没有 `layer.list` 子命令。图层列表来自 `info --compact` 的 `layers[]`（组可能带 `children`），因此本应用把它实现为 `craft_read(op="layer.list")` 的解析操作。

## 工具映射

| 能力 | 调用 |
|---|---|
| 元信息 | `craft_read(app="photocraft", op="info", path="/workspace/x.psd")` |
| 图层列表 | `craft_read(op="layer.list")`，最多返回 500 条并标记 `truncated` |
| 预览 | `craft_read(op="render"/"preview")` → `convert x.psd out.png --format png`，返回 `UIMessagePart.Image` |
| 格式转换 | `craft_run(commands=[{id:"convert", params:{format:"png", quality:90}}], open=..., save=...)` |
| 缩放/色彩空间 | convert 计划自动转成 `image.imageSize` / `image.mode.grayscale|cmyk|lab` / `edit.convertToProfile` + `run` |
| 批量 | `craft_run(commands=[{id:"batch", params:{actions,in,out,recursive,format,quality}}])` |
| 常规编辑 | `craft_run(commands=[{id:"filter.sharpen.smartSharpen", params:{amount:80}}], open=..., save=...)` |

写路径一律校验 `/workspace` 前缀与扩展名；PhotoCraft 不支持独立 `export`，只使用 `save`。

## 后端目录配置

- 默认值：`D:\.Luzzy\Tool\.skills\luzzy-craft\PhotoCraft`。
- 角色 → Craft → PhotoCraft 详情页可编辑目录、保存或恢复默认；设置存于 `craft_settings` SharedPreferences。
- Windows 路径只作记录，Android 不能执行 `.exe`；Rootfs 路径必须是绝对路径、无反斜杠与 `..`，并通过 `photocraft-cli --version` 探测后才作为自定义 CLI。
- 目录缺失、CLI 缺失、不可执行、ABI 不支持、版本不匹配分别返回不同 `PhotoCraftBackendIssue`；`craft_help` 未安装时返回具体原因。

## 验证记录

- 已执行：
  - GitHub API 核对 0.24.5 两个 Linux 资产的大小与 SHA-256。
  - Windows 0.24.3 `photocraft-cli` 的 `--help`、`info`、`convert --help`、`batch --help`、`run --help` 实际输出核对。
  - 用 `sample.psd` / `multi.psd` 实跑 `info --compact`，确认 JSON 含 `width/height/depth/mode/resolution/layers[]`。
  - 用 `multi.psd` 实跑 `convert multi.psd multi.png --format png`（3 层压平，输出 1213 字节），再用 `info` 回读确认 32×32 RGB；`batch --actions actions.json --in in --out out --format png` 实际成功 1 个，证明 `convert`/`batch` 与 `image.imageSize` 参数格式有效。
  - JVM 单测：`PhotoCraftPlanTest` 覆盖 convert 与 run 分流、quality 格式限制、batch 参数与路径拒绝、清单版本/摘要。
- `NOT_RUN`：
  - 模拟器安装 208 MiB x86_64 PhotoCraft 并实际跑 PSD 预览（下载受限，本轮未完成安装）。
  - 真机 arm64 运行与内存峰值。
