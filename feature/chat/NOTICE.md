# feature:chat — 外来源码与二进制溯源登记（NOTICE）

> 规矩住 `design/claude/ops.md` §3：新增/替换任何随包二进制或第三方资产，**同任务**登记本文件
> （来源 URL / 许可证 / sha256 / 验证记录）。无登记 = 违规。
> 本文件登记富内容渲染（`richcontent/`）随包的 WebView 本地资产。

## ① 富内容本地资产台账（2026-10-12 P0 落位）

用途：AI 卡片（ST 状态栏一类）惯用 CDN 引 Tailwind / js-yaml / Font Awesome；本端 WebView 网络契约
（D10）拦死外网 ⇒ 依赖链断裂、卡片内容全空。故把这三个依赖钉版本打进 APK，由
`RichContentAssetMap` 经拦截器把 CDN URL 映射到本地资产（**源码零重写**，断网可用）。
落位目录：`src/main/assets/richcontent/vendor/`。

| 文件 | 用途 | 来源 | 许可证 | sha256 | 验证 |
|---|---|---|---|---|---|
| `tailwind-3.4.16.js` | Tailwind **Play CDN JIT** 编译器（卡片样式全靠它运行时编译 class 并注入 style） | `https://cdn.tailwindcss.com/3.4.16`（官方 Play CDN，版本路径锁定） | MIT | `3f81aa7f…92e8cb` | ✅ JVM 单测 + 真机端到端（见 ②） |
| `js-yaml-4.1.0.min.js` | YAML 解析（卡片把内嵌 yaml 数据源解析成 DOM 的唯一依赖） | `https://cdn.jsdelivr.net/npm/js-yaml@4.1.0/dist/js-yaml.min.js` | MIT | `45dc3dd0…f07ebd7` | ✅ 同上 |
| `css/font-awesome-4.7.0.min.css` | 图标字体样式（卡片 `<i class="fa fa-*">`） | `https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/css/font-awesome.min.css` | MIT（CSS） | `799aeb25…13190bd` | ✅ 同上 |
| `fonts/fontawesome-webfont.woff2` | 图标字体本体（CSS 内 `../fonts/…` 相对路径引用） | `https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/fonts/fontawesome-webfont.woff2` | **SIL OFL 1.1**（字体） | `2adefcbc…da13f3fe` | ✅ 同上 |

**知情项**：
- **Font Awesome 字体为 SIL OFL 1.1**（非 Copyleft，随包允许；保留原版权声明于资产文件头）。
- **Google Fonts 刻意不本地化**（实测 108 分片共 1.4 MB，其中中文 ZCOOL 字体独占 993 KB；用户裁决不做）
  ⇒ 卡片请求 Google Fonts 时照旧空响应、字体回落系统字（内容与样式不受影响）。**不静默假装成功**，
  拦截器对此族有专门诊断日志（`RichContentAssetMap.isKnownUnmapped`）。
- **版本钉死**：Tailwind 锁 `3.4.16`（Play CDN 无版本锁会漂移）。升级 = 换资产 + 同步
  `RichContentAssetMap.VENDOR_VERSION`（该串进快照缓存键，换代即弃旧产物）。

sha256 全串（落位时实算）：

```text
tailwind-3.4.16.js              3f81aa7f6ecdb1acc14c202e513dfee00b6c7703cd81ce1be25bf5215a92e8cb
js-yaml-4.1.0.min.js            45dc3dd03dc07a06705a2c2989b8c7f709013f04bd5386e3279d4e447f07ebd7
css/font-awesome-4.7.0.min.css  799aeb25cc0373fdee0e1b1db7ad6c2f6a0e058dfadaa3379689f583213190bd
fonts/fontawesome-webfont.woff2 2adefcbc041e7d18fcf2d417879dc5a09997aa64d675b7a3c4b6ce33da13f3fe
```

## ② 验证记录

| 时间 | 项 | 结果 |
|---|---|---|
| 2026-10-12 | JVM 单测（资产映射表 / 就绪门判据） | 见 `feature/chat/src/test/.../richcontent/` |
| 2026-10-12 | 真机端到端（离线 + 本地资产 + Tailwind 编译就绪 + 快照） | 见 `RichHtmlDirectEngineEndToEndTest` / 九项验收记录 |
| 2026-10-12 | 桥隔离回归（卡片域仍可调 MVU 桥、壳域照常） | 见 `RichContentBridgeE2eTest` |
## ③ Mermaid 本地资产身份

`src/main/assets/richcontent/mermaid.min.js` 用于正文图表，当前 bundle 的 Mermaid 包版本标识为 **11.16.0**（getVersion 来源对象），3,565,102 字节，SHA-256 为 `74d7c46dabca328c2294733910a8aa1ed0c37451776e8d5295da38a2b758fb9b`。

[上游 mermaid 包](https://registry.npmjs.org/mermaid/11.16.0)许可为 MIT。当前 bundle 的精确构建命令与来源提交未完整登记；本次确认的是包版本标识和资产指纹，不宣称整个 bundle 无本地改动或其传递依赖均已审计。更新核对见[本地第三方依赖盘点](../../design/docs/本地第三方依赖盘点.md)，此次未替换资产。
