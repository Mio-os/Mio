# 图标素材仓库（design/icons）

> 本目录是从 MR 项目 `D:\Mine\MR` 用到的图标**取回来的原始素材**（外来物，不进 app/domain/data 源码）。
> 命名规则：`Ic_页面_作用`。一个文件 = 一个按钮/图标。
> 后续正式使用时，再把这里的内容改写成 `ui/icon/imagevector/IcXxx.kt` 并登记进 `AppIcons.kt`。

## 来源

- 大部分来自 **HugeIcons**（`me.rerere.hugeicons`，stroke 描边风格，24×24 viewport，strokeLineWidth=2，Round cap/join）。
  源仓库已 clone 到 `D:\Mine\hugeicons-compose`，原始 `.kt` 在 `library/src/main/java/me/rerere/hugeicons/stroke/`。
- 「提供商」来自 **Material Symbols**（`deployed_code`，filled 填充风格，960×960 viewport），已由 MR 的 `drawable/deployed_code_24.xml` 转成 ImageVector `.kt`。
- 「UI / 功能 / 主题 / 组件」四个来自 **Material Symbols**（filled 填充风格，960×960 viewport），
  源 SVG 在 `D:\Mine\MineChat\design\SVG`（ui.svg / 功能.svg / 主题.svg / 组件.svg）。

## 映射表

| 目标文件 | 页面 | 作用 | 来源 | 风格 |
|---|---|---|---|---|
| `Ic_Chat_Copy.kt` | 聊天 | 复制 | HugeIcons `Copy01` | stroke |
| `Ic_Chat_Retry.kt` | 聊天 | 重试 | HugeIcons `Refresh03` | stroke |
| `Ic_Chat_Translate.kt` | 聊天 | 翻译 | HugeIcons `Translate` | stroke |
| `Ic_Chat_More.kt` | 聊天 | 三个点 | HugeIcons `MoreVertical` | stroke |
| `Ic_Sidebar_Settings.kt` | 侧边栏 | 设置（右下角） | HugeIcons `Settings03` | stroke |
| `Ic_Sidebar_Sparkle.kt` | 侧边栏 | 星星①（左起第 2） | HugeIcons `Sparkles` | stroke |
| `Ic_Settings_ColorMode.kt` | 设置 | 颜色模式 | HugeIcons `Sun01` | stroke |
| `Ic_Settings_Moon.kt` | 设置 | 颜色模式（月亮） | HugeIcons `Moon02` | stroke |
| `Ic_Settings_Preference.kt` | 设置 | 偏好设置 | HugeIcons `Settings03` | stroke |
| `Ic_Settings_Provider.kt` | 设置 | 模型与服务提供商 | Material `deployed_code` | **filled** |
| `Ic_Settings_Ui.kt` | 设置 | UI（偏好设置·UI 条目） | Material Symbols `space_dashboard` | **filled** |
| `Ic_Settings_Feature.kt` | 设置 | 功能（偏好设置·功能 条目） | Material Symbols `inventory_2` | **filled** |
| `Ic_Settings_Theme.kt` | 设置 | 主题（UI·主题 条目） | Material Symbols `palette` | **filled** |
| `Ic_Settings_Component.kt` | 设置 | 组件（UI·组件 条目） | Material Symbols `grid_view` | **filled** |
| `Ic_Settings_ModelPrompt.kt` | 设置 | 默认模型和提示词（星星②） | HugeIcons `AiMagic` | stroke |
| `Ic_Settings_KnowledgeBase.kt` | 设置 | 知识库 | HugeIcons `Database01` | stroke |
| `Ic_Settings_Mcp.kt` | 设置 | MCP | HugeIcons `McpServer` | stroke |
| `Ic_Settings_ChatStorage.kt` | 设置 | 聊天记录存储 | HugeIcons `ImageUpload` | stroke |

## 太阳 ↔ 月亮（颜色模式动态切换）

- 颜色模式图标做成「太阳（浅色）↔ 月亮（深色）」动态切换，动画为旋转 + 渐隐/实体化。
- 太阳素材仍是 `Sun01`（与 `Ic_Settings_ColorMode.kt` 同源，故 app 内新建 `Ic_Settings_Sun` 但设计库不重复存 Sun01 文件）；
  月亮素材为本目录新建的 `Ic_Settings_Moon.kt`（HugeIcons `Moon02`）。
- 原 `Ic_Settings_ColorMode.kt`：设计库素材保留；**app 侧实现文件已删**（零消费方，2026-10-07 清理）。

## 注意 / 待确认

1. **两个星星**（已确认）：① 侧边栏左起第 2 的 `Sparkles`；② 设置页「默认模型和提示词」左侧的 `AiMagic`。
   两者都是星形但大小不同，对应 `Ic_Sidebar_Sparkle` + `Ic_Settings_ModelPrompt`。
2. **提供商图标是填充风格**：MR 用的是 Material Symbols 的 `deployed_code`（filled、960 viewport），
   与其余 12 个 HugeIcons 描边风格不一致，已转成 ImageVector `.kt`。若想统一成描边，可换 HugeIcons 的 `Server01` / `CloudServer`，等你定。
3. **聊天记录存储**：MR 里 `setting_page_chat_storage`（聊天记录存储）用的图标是 `ImageUpload`（上传图片），
   语义上和「聊天记录存储」对不上；`数据备份` 那个才是 `Database01`。需要确认是不是要这个。
