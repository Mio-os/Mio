# Tailwind 编译差异复测

用途：使用固定版本官方 npm 编译器对相同候选类生成 CSS，记录 v3 补丁版及 v4 主题迁移差异。结论见[专项报告](../../docs/渲染/Tailwind升级差异.md)。

这是 Node 编译文本比较，不启动浏览器、不加载 DOM、不操作 UI，不等于 APK 内浏览器包集成或视觉验收。v4 的样式加载器和模块拒绝策略参考固定官方浏览器源码；没有运行该浏览器源码本身。

## 复测

在仓库根目录用 PowerShell 执行，将依赖和输出留在忽略的实验目录。需要本机 Node/npm；首次取件按项目网络规则执行，不修改 npm 全局设置。

```powershell
$tailwindProbe = Join-Path (Get-Location) '.dsh-tmp/tailwind-review-replay'
New-Item -ItemType Directory -Force -Path $tailwindProbe | Out-Null
Copy-Item -LiteralPath 'design/testcases/tailwind-upgrade/compare.cjs', 'design/testcases/tailwind-upgrade/package.json', 'design/testcases/tailwind-upgrade/package-lock.json' -Destination $tailwindProbe
Push-Location $tailwindProbe
try {
    npm.cmd ci --ignore-scripts --no-audit --no-fund --registry=https://registry.npmjs.org
    if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
    node compare.cjs
    if ($LASTEXITCODE -ne 0) { throw 'CSS comparison failed' }
} finally {
    Pop-Location
}
```

`package-lock.json` 固定本次依赖解析与包完整性。依赖不加入 Gradle 或 APK。输出为 `compiler-observations.json` 和 `css-output/*.css`；它们留在实验目录，不覆盖已归档的比较摘要。

## 裁判与已知限制

- 正控：七个基础类在新旧引擎均生成规则；旧透明度类在 v3 存在。
- 差异断言：v4 不生成两个旧透明度类；旧自定义颜色未迁移时缺失，CSS `@theme` 迁移后恢复；实际 4.3.5 保留 `flex-shrink-0`；新旧 `space-y-4` 都生成规则；v4 hover 增加能力媒体条件。
- 观察器识别 `:where(...)` 内的类名，不能只用选择器起始位置判断存在性。类数量不是兼容率；存在规则不代表颜色、尺寸与优先级完全相同。
- 归档摘要列 CSS 哈希、缺失类、选定属性、实际资产哈希与设备版本。脚本不查询设备，不能以重放成功更新手机验收状态。
- 本轮环境：Node v26.5.0，npm 11.17.0，Windows。原始脚本、全量 CSS 和 ADB 文本在本地忽略目录；归档不包含个人会话数据。
- 未覆盖：真实 WebView 中的离线地址拦截、旧 JS 配置的脚本执行效果、样式交付时序、GPU 绘制、触屏 hover 体感和大 HTML 性能。项目 UI 禁区要求用户亲自操作与验收。
