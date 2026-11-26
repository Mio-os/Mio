# core:tools — 外来源码与二进制溯源登记（NOTICE）

> 规矩：`design/claude/ops.md` §1.5（二进制）/ 同节「登记义务」。
> 新增或替换任何第三方代码/二进制，**同任务**登记本文件（来源 / 许可证 / sha256 / 验证记录）。
> 无登记 = 违规。

## ① 页面脚本库

| 文件 | 用途 | 来源 | 许可证 | 版本 | sha256 |
|---|---|---|---|---|---|
| `src/main/assets/turndown.js` | HTML→Markdown 转换（`url_content` 工具的 `format=markdown` 档）；在 WebView 页面内以 `TurndownService` 全局函数形式注入执行 | [mixmark-io/turndown](https://github.com/mixmark-io/turndown) 浏览器版单文件（`dist/turndown.js`），**取自 `D:\Mine\TestAPK\app\src\main\assets\turndown.js`**（同源同版本，测试项目已取证可用） | MIT | **7.2.0**（与官方 npm 归档的 `package/dist/turndown.js` 逐字节一致；不是由大小或文件名猜测） | `AE3605EB07AB920A2D181008ACE692EC560FA6CD67D2E291F77CBC5C4322CD38` |

版本识别与上游更新核对见[本地第三方依赖盘点](../../design/docs/本地第三方依赖盘点.md)。本轮只补齐登记，资产字节未变。

**接入方式**：`WebGrabTools.loadTurndown()` 启动后首次使用时从 assets 读入（26,759 字节），
进程内 `AtomicReference` 缓存一次；读取失败只让 `format=markdown` 档报可读错误，
`html` / `text` 两档不受影响。**不做任何源码修改**（升级 = 整文件替换并更新本表 sha256）。

**许可义务**：MIT ⇒ 随包分发须保留版权声明与许可声明。上游版权头见文件首行起
（`var TurndownService = (function () {`；上游 LICENSE 全文见仓库根 `LICENSE`）。
本项目按 MIT 合规使用，未修改源码，故无需额外声明文件；如后续改动源码，须在此补记改动点。
