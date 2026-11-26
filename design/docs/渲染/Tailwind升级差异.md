# Tailwind 浏览器资产升级差异

截至 2026-11-27。本轮只核对差异，未升级 APK 内资产或修改业务代码，未出包装机。可复测材料见[编译对比](../../testcases/tailwind-upgrade/README.md)。

## 结论与影响范围

**可以迁移到 v4，但不能把旧文件直接替换成新版。** 当前固定资产是 Tailwind Play CDN 3.4.16；已取得的官方 v4 浏览器包为 `@tailwindcss/browser@4.3.5`，可作为本地离线资产候选。旧卡片少时，统一新版文档约定的迁移成本较低；此判断不等于已有卡片全部兼容。

Tailwind 当前服务于模型生成的 HTML 全屏页面。它把 HTML 的 class 编译为 CSS，不负责原生 Compose 气泡、Markdown AST、聊天滚动或跟随。升级不需要重构主列表。当前 HTML 在列表中显示代码入口，全屏才加载原文，不走 Mermaid 的 SVG 快照链，详见[富内容实现](富内容快照与激活实现.md)。

## 已核实的项目接线

| 环节 | 当前事实 | 升级影响 |
|---|---|---|
| 本地脚本 | `richcontent/vendor/tailwind-3.4.16.js` | v4 使用独立官方浏览器包，不拿 npm 核心包源码冒充浏览器入口 |
| 地址映射 | `RichContentAssetMap.assetPathOf` 只匹配 `cdn.tailwindcss.com` | 官方 v4 的 jsDelivr 地址目前未命中；离线策略返回空响应，照搬新版示例会缺样式 |
| 网络 | `RichContentWebViewClient` 使用 `SandboxNetworkPolicy.Offline` | 继续本地供给即可，不需打开任意外网 |
| 文档配置 | 宿主提供 HTML 原文，不自动转换旧主题配置 | 旧 `tailwind.config` 不能靠换本地映射自动迁移 |
| 版本身份 | `VENDOR_VERSION` 进入既有渲染器版本组合 | 真正换资产时同步版本与 NOTICE；不另外创建 HTML 快照机制 |
| 显示时机 | `RichActivationSession` 在页面提交后请求 `postVisualStateCallback` | 没有 Tailwind 编译完成专用确认，不能据页面加载成功判定最终样式已交付 |

接线源码：[资产映射](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/richtext/richcontent/RichContentAssetMap.kt)、[离线拦截](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/richtext/richcontent/RichContentWebViewClient.kt)、[HTML 宿主](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/richtext/richcontent/RichContentHost.kt)、[显示状态](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/richtext/richcontent/RichActivationSession.kt)。

## 同样本编译结果

比较官方 npm 编译器的 CSS 文本。v3 使用同一 HTML 和 JS 主题配置；v4 使用官方浏览器源码相同的内置样式加载范围及禁止模块加载约束。没有执行浏览器包、模拟 DOM 或验证像素。

| 编译路径 | 22 个候选类中生成规则的数量 | 未生成规则的类 |
|---|---:|---|
| 3.4.16，旧配置 | 22 | 无 |
| 3.4.19，旧配置 | 22 | 无 |
| 4.3.5，未迁移旧主题 | 19 | `bg-opacity-50`、`text-opacity-50`、`bg-brand` |
| 4.3.5，迁移到 CSS `@theme` | 20 | 两个旧透明度类 |

这些数量只描述本组候选类，**不能当作整体兼容率**。普通 `flex`、`p-4`、`gap-2`、`text-sm` 等仍生成规则，也不代表每个默认值相同。

| 差异 | 本次结果与迁移方式 |
|---|---|
| 自定义主题 | v3 的 `theme.extend.colors.brand` 能生成 `bg-brand`；v4 要改为 `@theme { --color-brand: #123456; }` |
| 旧透明度类 | `bg-opacity-50` / `text-opacity-50` 在 v4 不生成规则；改用对应颜色的 `/50` 写法，例如 `bg-red-500/50` |
| 小圆角 | 同名 `rounded-sm` 从 `0.125rem` 变为 `0.25rem`；若要保留旧值，用 `rounded-xs` 或显式值 |
| 小阴影 | 同名 `shadow-sm` 从轻微单层变为更明显的两层；旧视觉可改用 `shadow-xs` 或显式值 |
| 默认焦点圈 | `ring` 的宽度从 3px 变为 1px，并以当前文字色作为默认色；需要显式指定宽度和颜色 |
| 默认边框 | 官方 Preflight 的默认边框色从灰色变为 `currentColor`；只有 `border` 而不写颜色的卡片可能变样 |
| 相邻间距 | `space-y-4` 仍生成规则，但选择器及边距方向策略改变；包含隐藏项、行内项的布局需专项确认 |
| 触屏 hover | v4 的 `hover:` 规则包在 `(hover: hover)` 媒体条件中；纯触屏上不能再依赖点按触发 hover 作为唯一交互反馈 |
| 旧收缩别名 | 实际 4.3.5 仍生成 `flex-shrink-0`。不能仅据 v4.0 迁移表把它判为失效；新文档可统一用 `shrink-0` |
| 默认颜色 | v4 输出使用 OKLCH 等现代 CSS；相同颜色类不承诺逐像素等同于旧调色板 |

3.4.16 与 3.4.19 在这组样本上仅版本横幅不同。v3 后续补丁包含 Node/配置加载、特定计算和选择器问题的修复，并非这组常用类的全面重做。npm 的补丁版本存在，不代表旧 Play CDN 地址提供对应可用脚本；此前 3.4.19 的 HTTP 200 实为错误脚本，见[依赖盘点](../本地第三方依赖盘点.md)。

## 配置与浏览器入口

新卡片的目标写法示意如下；**当前项目尚未接入这个 URL**：

```html
<script src="https://cdn.jsdelivr.net/npm/@tailwindcss/browser@4.3.5"></script>
<style type="text/tailwindcss">
  @theme { --color-brand: #123456; }
</style>
<div class="bg-brand text-white p-4 rounded-lg">内容</div>
```

旧浏览器运行方式中的 `tailwind.config = {...}` 不被 v4 浏览器包读取。核心编译器支持某些 JS 配置能力，不等于浏览器包支持：固定 4.3.5 浏览器源码的 `loadModule` 直接拒绝插件和配置模块，`loadStylesheet` 仅提供内置 Tailwind 样式。不能指望把旧主题改成 `@config` 文件或引用外部插件即可离线生效。

v4 浏览器包仍观察 class 与节点变化并增量构建；升级不会天然丢失动态新增元素的支持。但更新通过异步构建队列注入 CSS。根据 WebView 的 API 契约，当前 `postVisualStateCallback` 只保证请求时已有 DOM 更新可绘制，不保证后续 Tailwind 异步编译已经完成。这是源码可见的验证缺口，**不是本轮已经复现的闪烁**。现有宿主的 400ms 修复任务处理视口高度，不是 Tailwind 就绪协议。

## 包大小、浏览器门槛与验证边界

| 资产 | 实测原始字节 | gzip level 9 字节 | SHA-256 |
|---|---:|---:|---|
| 当前本地 3.4.16 | 451,131 | 137,522 | `3f81aa7f6ecdb1acc14c202e513dfee00b6c7703cd81ce1be25bf5215a92e8cb` |
| 官方 browser 4.3.5 | 287,414 | 75,357 | `2d0753619d37bb4452761b874ffc6ae6429e9e051eb26f44c5ac83c7362fc7b1` |

新版文件更小，不能由此推导运行内存更低、编译更快或不会掉帧。浏览器包无 npm 运行依赖，不需要把本次 Node 比较工具装进 APK。

官方 v4 浏览器下限为 Chrome 111、Safari 16.4、Firefox 128。本轮只读 ADB 查询到目标手机 WebView 为 **157.0.8103.50**，满足文档中的 Chromium 版本门槛；没有验证其他手机，也没有打开或检查页面。

官方明确 Play CDN 面向开发体验。打包本地脚本解决离线取件，不会消除运行时 JIT 成本；对模型动态生成 HTML，若继续采用浏览器编译，需要实际确认首屏样式交付和大卡片耗时，不把本轮 CSS 对比当成生产性能背书。

## 后续迁移边界与验收入口

若开始升级，建议以固定 v4.3.5 作为新卡片文档约定，一次处理下列工作；本轮没有执行：

1. 固定官方浏览器资产、哈希和许可；新增准确的 v4 本地地址映射，更新版本身份、NOTICE 及既有映射测试。
2. 统一新卡片使用 CSS `@theme`、颜色透明度后缀和明确的焦点/边框样式。仓库的生产 Kotlin 当前没有统一生成 Tailwind 主题的模板；模型输出约定与已有真实卡片仍需单独核实。
3. 明确旧卡片处理：保持旧地址走 v3，或先迁移已有文档再退役 v3。不能把所有旧 URL 静默改投 v4，也不凭当前使用较少宣称没有旧卡片。
4. 核对首屏样式就绪信号，覆盖本地脚本缺失、非法配置与异步 CSS 交付；不要叠加固定等待时间冒充编译完成。
5. 机器侧验资产/路由和 CSS；用户侧在断网条件下检查普通布局、自定义主题、动态新增 class、触屏反馈、首开与重开是否闪出无样式页面。UI 操作与视觉验收归用户。

当前机器证据是固定编译器生成的 CSS、官方浏览器源码与项目调用链核对、包哈希及设备版本元数据。没有执行应用编译/Gradle 单测、浏览器端到端测试、真机绘制/性能测试或界面验收，因为本轮请求是差异调查且未替换业务实现。

## 一手资料

- [官方 Play CDN 安装及 CSS 主题示例](https://tailwindcss.com/docs/installation/play-cdn)
- [官方 v3 → v4 升级指南](https://tailwindcss.com/docs/upgrade-guide)
- [固定 v4.3.5 发布](https://github.com/tailwindlabs/tailwindcss/releases/tag/v4.3.5)与[浏览器源码](https://github.com/tailwindlabs/tailwindcss/blob/v4.3.5/packages/%40tailwindcss-browser/src/index.ts)
- [4.3.5 兼容工具类源码](https://github.com/tailwindlabs/tailwindcss/blob/v4.3.5/packages/tailwindcss/src/compat/legacy-utilities.ts)
- [3.4.17](https://github.com/tailwindlabs/tailwindcss/releases/tag/v3.4.17)、[3.4.18](https://github.com/tailwindlabs/tailwindcss/releases/tag/v3.4.18)、[3.4.19](https://github.com/tailwindlabs/tailwindcss/releases/tag/v3.4.19)发布记录
- [WebView.postVisualStateCallback 契约](https://developer.android.com/reference/android/webkit/WebView#postVisualStateCallback(long,%20android.webkit.WebView.VisualStateCallback))
