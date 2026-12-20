# PhotoCraft 接入说明（2.4.0 起）

## 与其它 Craft 工具一致

- PhotoCraft 是 `luzzy-craft` 清单中的普通 Craft app（`experimental=false`），与 Word/Excel/PDF/PPT/视频/音频等共享同一套安装、升级、版本检查、状态显示与卡片交互。
- **不再有**专属桌面后端目录设置、角色级目录配置、`PhotoCraftBackend`、`PhotoCraftBackendIssue` 或单独的详情页。
- CLI 由 Craft 清单安装到 Rootfs：`/craft/photocraft/<version>/bin/photocraft-cli`，在 Rootfs 中通过 Craft runner 调用。
- 上游清单：`storytold/photocraft`；打包版本以 `CraftCatalog` / 根清单 `craft-manifest.json` 为准，安装时校验资产大小与 SHA-256。

## 真实 CLI 契约

PhotoCraft CLI 提供：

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

没有 `layer.list` 子命令；图层列表来自 `info --compact` 的 `layers[]`（组可能带 `children`），因此实现为 `craft_read(op="layer.list")` 的解析操作。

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

写路径一律校验 `/workspace` 前缀与扩展名；PhotoCraft 不支持独立 `export`，只使用 `save`。目录缺失、CLI 缺失、不可执行、ABI 不支持、版本不匹配均由统一的 Craft 安装状态与 `craft_help` 报告，不再存在 PhotoCraft 专属错误类型。

## 验证记录

- GitHub API 核对过 0.24.5 Linux 资产大小与 SHA-256；Windows 0.24.3 `photocraft-cli` 的 `--help`、`info`、`convert`、`batch`、`run` 与 `sample.psd`/`multi.psd` 转换回读已核对。
- JVM 单测：`PhotoCraftPlanTest` 覆盖 convert/run 分流、quality 格式限制、batch 参数与路径拒绝、清单版本/摘要。
- `NOT_RUN`：模拟器实际下载安装约 208 MiB PhotoCraft 并跑 PSD 预览（下载受限，本轮未完成）；真机 arm64 运行与内存峰值。
