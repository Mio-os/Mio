# Browser Use 实现

> 截至 2026-11-16。

## 使用入口

在本地工具的「Auto use」分区启用「Browser use 工具」，然后在聊天中请 Agent 打开网址。「Auto use」位于「配置管理」上方，依次展示「Mobile use 工具」和「Browser use 工具」。Browser use 的副标题是「自动操纵浏览器」。

`browser_open` 为发起会话打开网页，顶部状态条显示当前站点。浏览器展开在聊天上方，收起后继续使用同一实例，聊天输入框和消息列表保留各自的交互。关闭浏览器释放实例。一个 Activity 同时承载一个活动网页，其他会话不可调用该页。

- 「筛选控件」支持名称、区域、编号、控件类型和已加载屏外元素。打开时使用上一次已收到的候选，输入关键词只在本地筛选。
- 「指定给 Agent」拦下这一次对控件的网页点击。选择网页上的控件或筛选列表的某行会在页面定位，并把 `[Browser target: 文档:编号]` 追加到当前聊天草稿。用户可补充指令再发送。
- 「手动接管」暂停 Agent 对网页派发新动作，用户可自行登录或操作，再通过「交回 Agent」恢复。对站点要求真实手势的步骤，用户可直接在已展开页面处理。

## 模块与工具

`core:browser` 管理浏览器会话、隔离脚本、消息桥和工具。`feature:browser` 管理同屏面板、状态与筛选 UI。`app` 把面板插槽装配进主聊天，并用 Activity 生命周期持有 WebView。HTTP(S) 地址去协议歧义和 WebView 销毁接线复用 `core:tools` 中 `url_content` 的实现。抓取任务继续使用自己的离屏 WebView 和抓取会话。

| 工具 | 输入 | 回执 |
| --- | --- | --- |
| `browser_open` | `url` | 当前地址、标题和首批候选 |
| `browser_observe` | `query`、`kind`、`region`、`scope`、`offset` | 当前网页文字片段、候选总数和每页至多 30 个控件 |
| `browser_act` | `action`、`target`、`value`、`direction`、`wait_text` | 动作状态、候选和可观察的页面变化。按目标操作需完整引用 |

控件编号绑定文档与元素身份。重新导航刷新文档引用，SPA 替换节点或改变控件身份时旧编号回 `stale_target`。动作核对节点仍连接、可见、可用且命中未遮挡，再执行点击、填入、下拉选择或滚动。候选采集默认列视口，已加载列表按范围提供分页。页面结果分别回 `navigation_observed`、`page_changed`、`expected_text_observed`。`dispatched` 表示已派发动作，`result_unconfirmed` 表示结果待核对。输入密码、文件选择和其他需要手势的操作归用户。

浏览器会话在前台接收工具调用。设备支持隔离执行环境及 `MULTI_PROFILE` 时，顶层网页使用独立 Profile，DOM 模块和 Kotlin 通过带来源的 WebMessage 通道交换结构化消息。技术能力缺失时保留手动浏览入口。[Android WebViewCompat](https://developer.android.com/reference/androidx/webkit/WebViewCompat)

## 同屏设计依据

- 聊天保持主要区域，浏览器展开高度取屏幕约三分之一并限制上下界。网页、筛选结果和消息独立滚动。状态条停止抢焦点，展开和收起动画裁剪在浏览器表面内。[Android 支持面板](https://developer.android.com/develop/adaptive-apps/guides/canonical-layouts#supporting-pane)
- 面板控件和筛选候选的最小触控高度为 48 dp，关键状态带 TalkBack 状态语义。窄屏工具栏横向滚动以保留字号和触控尺寸。[Compose 触控目标](https://developer.android.com/develop/ui/compose/accessibility/api-defaults#minimum-touch-target-sizes)
- 复用聊天现有键盘避让链。WebView 作为原生 View 留在 Activity 的宿主中，收起和切换筛选通过布局处理，减少网页重新加载和滚动重置。[Compose 嵌入 WebView](https://developer.android.com/develop/ui/compose/migrate/interoperability-apis/wrap-webview-in-compose) · [Compose IME](https://developer.android.com/develop/ui/compose/system/keyboard-animations)

## 真机验收

可用 [网页控件验收页](../testcases/BrowserUse/controls.html) 复现。可以从仓库根目录运行 `python -m http.server 8765 --bind 0.0.0.0 --directory design/testcases/BrowserUse`，在同一网络的真机让 Agent 打开 `http://<开发机局域网地址>:8765/controls.html`。

1. 展开面板，筛选「输入框」，点选「搜索商品」。聊天草稿应多一个目标引用。输入「填 MineChat 并点搜索」再发送，核对搜索按钮启用、出现 `搜索结果：MineChat`。
2. 分别搜索「配送地址」「个人资料」，确认两个「保存」编号和区域不同。手动点「替换资料保存按钮」后把旧引用给 Agent，旧控件应失效。打开遮挡，验证背景按钮回报被遮挡。
3. 搜索时收起面板，核对状态条、聊天可输入及重新展开时网页不重载。分别试网页和聊天键盘、大字号、横竖屏中的触控和滚动。真机性能记录以控件出现到状态更新、筛选输入到列表反馈、工具动作到网页派发三段采样。
4. 在有真实登录的测试站点试手动接管、登录和交回 Agent。遇到懒加载或必须可见的页面时展开再核对，避免在提交结果尚不确定时重复点击。
