# Browser Use 实现

> 截至 2026-11-29（v2 M1 真浏览器多标签 UI / 全局共享入口、M2 内容采集及实测 Bug 根治、M3 统一 12 工具链及纯 JVM 跨平台无头 Chromium CDP 引擎已全量落地）。

## 使用入口与真浏览器外壳

在本地工具的「Auto use」分区启用「Browser use 工具」，然后在聊天中请 Agent 打开网址，或直接点击聊天顶栏右上角**后台中心**底部「浏览器」（左侧标题、右侧显示全局已开页数）随时手动启动或唤出全局共享浏览器。所有聊天会话共享同一台多标签浏览器与同一份 `"MioBrowser"` Cookie 池，不再按单会话锁死。

- **完整移动浏览器外壳（两层封装：内层浏览器外壳 + 外层自由小窗容器）**：
  - **内层（浏览器外壳 → 封装 `WebView`）**：
    - **无顶部实体杠**：移除常驻顶部实体地址条，网页视野直通卡片顶沿，加载时仅叠加 2dp 细进度条。
    - **空白新标签主页（`BrowserHomeTab`）**：新建空白页展示居中大号搜索入口，轻点弹出独立 **1:1 非缩放网址/搜索输入浮层（`BrowserAddressOverlay`）**；在已打开网页上也可通过底栏 `⋯` 工具面板进入同一 1:1 输入浮层与刷新/复制。
    - **底部导航栏（`BrowserBottomBar`）**：固定逻辑宽度下均分 5 键——后退（随 `canGoBack` 联动）、前进（随 `canGoForward` 联动）、新建窗口（`+`）、标签页数切换 `[N]`、更多工具（`⋯`）；随整窗等比缩放永不被挤出。
    - **多标签页管理（`BrowserTabSwitcher`）**：`BrowserSession` 内部维护多标签池（共用 `"MioBrowser"` 独立 Profile，Cookie 跨标签共享），支持手动新建/切换/单关标签页，并经 `WebChromeClient.onCreateWindow` 自动承接网页 `target="_blank"` / `window.open()` 新开窗口；默认剥离 `; wv)` UA 并支持切换「桌面版网站」。
    - **返回键语义**：系统返回键按「关闭 1:1 网址输入浮层 → 收起顶部三点菜单 → 退出标签/工具/筛选面板 → `webView.goBack()` 网页后退 → 退出全屏 → 最小化收胶囊」顺序响应。
- **外层（自由小窗容器 → 顶部无气泡动态三点 + 整窗等比缩放 + 键盘归属隔离）**：
  - **顶部无气泡动态三点（`BrowserTopControlPill` + `browserTopHandleGesture`）**：取消外层气泡壳，直接悬浮绘制带轻对比描边的裸三点；**全屏态完全隐藏**（系统返回键退出全屏），浮窗缩至迷你尺寸（`scale < 0.48`）时平滑淡出隐藏且禁弹菜单（仍保留顶部透明拖窗热区），放大后渐显并随缩放比例动态舒展圆点尺寸与间距。手势采用单通道零冲突状态机：位移超过 `touchSlop` 立即进入 1:1 根坐标拖窗并取消长按，保持静止不移动并达到系统长按时长（伴蓄力微动效与轻震）才展开 4 键操作条（**全屏、最小化、关闭、取消**），点「取消」或外部空白收起回裸三点。
  - 首次打开默认以 **紧凑 `2:3`（高宽比 `1.5:1`，宽约 `62%`）等比小窗停靠在右上角**（位于聊天顶栏下方，不细长、不遮挡聊天消息流与停止按钮），一键全屏时自动铺满整块手机屏幕。
  - **固定逻辑视口 + 整窗等比缩放**：内层浏览器外壳按固定逻辑视口（默认 `2:3`，工具面板可切 `3:4` / `9:16` / `16:9`）排版一次，外层通过 `BrowserScaledLayout` 与 `BrowserTouchHost` 整窗等比缩放，拖大拖小时网页零重排、按钮永不挤压。
  - **键盘归属隔离与智能避让**：聊天底层 `ComposerBar` 仅在自身持焦点（`hasFocus`）时消费 `.imePadding()`，点击浏览器内任意输入框时主聊天框原地不动；浮窗小窗若底边本就高于键盘顶边则原地不动不缩放，仅被键盘遮挡时上移刚好避开的最小距离。`ProvideGlobalBrowser` 以稳定 `StateFlow` 句柄注入后台中心，仅由叶节点订阅状态。
- **Agent 协作操作**（在「更多」工具面板中）：
  - 「筛选控件」支持名称、区域、编号、控件类型和已加载屏外元素。
  - 「指定给 Agent」拦下下一次网页控件点击并将 `[Browser target: 文档:编号]` 追加到聊天草稿。
  - 「手动接管 / 交回 Agent」暂停或恢复 Agent 动作派发，保留同一 WebView 页面与登录态。

## 模块与工具

`core:browser-core`（纯 JVM）统一承载 `BrowserBackend` 端口、`BrowserBackendRouter`、12 件 `browser_*` 工具、classpath 单源脚本（`browser-frames.js` / `browser-content.js` / `browser-use.js`）以及 Windows / Linux 无头 Chromium CDP 引擎（`ManagedChromiumRuntime` 自动探测系统 Edge/Chrome/Chromium 并在缺失时自动下载 `chrome-headless-shell`，经 OkHttp WebSocket 驱动隔离世界 `"MioBrowser"` 与 OOPIF 跨源 iframe，持久保留 `filesDir/browser-profile` 登录态，`browser_handoff` 在无头服务端返回 `headless=true` 提示）。`platform:android:browser` 为 Android WebView 适配壳（`BrowserSession` + `AndroidBrowserBackend`），`feature:browser` 管理浮窗、状态与筛选 UI。`app` 把浏览器插槽装配进主聊天与子代理聊天，聊天骨架把插槽放在 Scaffold 同级上层，并用 Activity 生命周期持有 WebView。HTTP(S) 地址去协议歧义与文本清洗管线复用 `core:tools`。抓取任务继续使用独立离屏页面，不污染活页标签池。

| 工具 | 输入 | 回执 |
| --- | --- | --- |
| `browser_session` | `action`（`start`/`status`/`close`）、`url`、`desktop`、`reveal` | 全局实例状态、标签摘要、`browser_id`（默认 `"default"`，预留多实例扩展）；`close` 释放全部 WebView 内存且保留 `"MioBrowser"` Cookie |
| `browser_tabs` | `action`（`list`/`new`/`switch`/`close`）、`tab_id`、`url`、`desktop` | 标签页池列表、新建/切换/关闭后的活跃页与快照 |
| `browser_open` | `url`、`new_tab`、`desktop` | 当前地址、标题和首批候选；未启动自动懒启动，desktop 在首次创建 WebView 前生效，复用标签时仅在显式提供后切换模式 |
| `browser_wait` | `condition`（`text_appear`/`text_disappear`/`selector_appear`/`selector_disappear`/`url_contains`/`ms`）、`value`、`timeout_ms` | `condition_met` 或 `timeout`、耗时及当前页地址；条件等待默认 5000ms、上限 15000ms，固定延时默认 1000ms、上限 5000ms |
| `browser_observe` | `query`、`kind`、`region`、`scope`、`offset`、`text_offset`，以及表格、JSON 游标 | 当前网页摘要/分段正文、表格或 JSON 正文、候选总数和每页至多 30 个控件；未显式锁定 `scope="viewport"` 且首屏无候选时自动回退已加载控件（保留 `visibility:"offscreen"`） |
| `browser_read` | `format`（`markdown`/`html`/`text`）、`selector`、`slice`、`script`（`line:` / `/正则/` / `regex:`）、`max_chars` | 活页深读正文（在 `cloneNode(true)` 上清洗去噪，绝不破坏当前页 DOM，复用 `core:tools` `WebGrabTextPipeline`）；自动忽略 `"null"`/`"none"`/`body` 等整页占位，浅层穿透开放 Shadow DOM，未命中时自动回退读取整页并附带 `selector_fallback: true` |
| `browser_screenshot` | `grid`（叠加 `0..1000` 网格）、`numbers`、`quality` | 视口尺寸元数据 + 经 `modelImages` 回填给视觉模型的截图 |
| `browser_act` | `action`（`click`/`fill`/`select`/`clear`/`hover`/`press_key`/`scroll`/`scroll_to`/`back`/`forward`/`reload`）、`target` 或 Playwright `locator`、`value`、`direction`、`wait_text` | 动作状态、候选和可观察页面变化；`locator` 免先 `observe`，支持 `role`/`text`/`label`/`placeholder`/`css` |
| `browser_touch` | `action`（`tap`/`double_tap`/`long_press`/`swipe`）、`0..1000` 归一化坐标、`duration_ms` | 真机级 Android `MotionEvent` 触控派发结果与是否触发导航 |
| `browser_eval` | `expression`、`timeout_ms` | 主 JS 世界同步/Promise 表达式的 JSON 序列化结果（上限 32,000 字符） |
| `browser_cookies` | `action`（`list`/`clear_domain`）、`domain` | 指定 HTTPS 域名根路径可见 Cookie 的脱敏摘要；clear_domain 按这些名称给 Path=/ Cookie 写过期项，返回处理名称数，不枚举其他路径或清空全局，也不保证完全退出登录 |
| `browser_handoff` | `reason`、`kind`（`login`/`captcha`/`payment`/`permission`/`other`） | 自动切手动模式并展开浏览器窗口交由用户操作 |

`browser_read.max_chars` 控制正文提取量，默认 24000、上限 80000；模型最终收到的工具总文本连同元数据受 Dispatcher 的 24000 字符上限约束，超限时中间内容截断。完整读取大正文需用 `slice` 或 `script` 分段。这一回传上限同样适用于 `browser_eval` 的序列化文本。

`browser_act.press_key` 向当前焦点发送按键，不使用 `target`、`locator` 或 `wait_text`。

`browser_act` 的 `back`、`forward`、`reload` 使用当前 WebView 的原生历史与刷新能力，不传 `target` 或 `wait_text`。无可返回或前进的记录时回 `no_history`。导航派发前清掉出发页的控件和已选引用，等 WebView 提交目标地址且新控件快照到达后，才回 `navigation_observed` 和新 `target`。超过 9 秒仍在等待时回 `page_loading`，可继续观察。失败回 `load_failed`，可继续尝试返回或刷新。[Android WebView 导航](https://developer.android.com/reference/android/webkit/WebView#goBackOrForward(int)) · [Chromium 导航回调](https://chromium.googlesource.com/chromium/src.git/+/refs/heads/main/android_webview/java/src/org/chromium/android_webview/AwWebContentsObserver.java)

点击引发顶层导航时，顶层可见元素的 `click` 优先由网页脚本返回命中点并经 `BrowserNativeInput.dispatchNativeTap` 派发原生 Android `MotionEvent`（`ACTION_DOWN` → 28ms → `ACTION_UP`，`SOURCE_TOUCHSCREEN`），为网页提供真实 `isTrusted=true` 与 Chromium User Activation（避免纯 JS 合成点击触发历史篡改干预导致后续 `back` 报 `no_history`）；视图尚未完成布局时自动回退 JS 点击。回执用 WebView 实际完成的地址和对应的新文档快照确认落点。连续跳转会更新候选落点，稳定后才回 `url`。普通按钮在短观察窗中检查是否留在本页；已识别的链接跳转或已开始的加载最多观察 9 秒。到期仍在加载时回 `page_loading`，只有跳转意图而没有可确认落点时回 `result_unconfirmed`。这两种情形均省略最终地址，可用 `browser_observe` 继续核对。页内历史切换使用新快照确认，`wait_text` 的文字证据须属于最终文档。

网页内容采集与快照时序策略（M2 根治）：
- **纯文本与代码页正文**：独立 `text/plain` / 单 `<pre>` 文档（如 `raw.githubusercontent.com`、`cdn.jsdelivr.net`）由 `standalonePlainText()` 保留原始换行直读；GitHub `blob` 等只读代码编辑器由 `readonlyCodeText()` 提取只读代码 `<textarea>`（`#read-only-cursor-text-area`、`textarea[readonly]`、`aria-label*="file content"`）；常规 HTML 正文覆盖 `h1..h6`、`p`、`pre`、`blockquote`、`li`、`dt`、`dd`、`.react-code-line-contents`、`[role=code]` 等块级节点并做父子去重，`wait_text` 同步复用同一正文域。
- **加载就绪与防 `0×0` 误判**：`browser-use.js` 在 `document.readyState !== 'loading'` 时立即发布快照、监听 `window.load` 并支持 `op === 'snapshot'` 主动拉取；`onPageFinished` 自动补齐尾斜杠归一的 `commit(finalUrl)` 并在无快照时主动触发 `requestSnapshot()`，防止纯文本页卡在 `page_loading`。首帧视口仍为 `0×0` 时以 80ms 间隔延迟重试（至多 10 次），避免未布局瞬间将可见元素误判为 `visibility: offscreen`；`awaitBrowserPage` 在首批快照到达但 `loadProgress < 100` 时额外等待至多 1,500ms 稳定期，提升 React/SPA 首屏控件识别完整度。

主框架加载失败时，`url` 为失败的请求地址，`error.kind`、`error.code`、`error.description` 给出类别、错误码和说明。`http` 返回 HTTP 状态码（如 404），`network` 返回 WebView 网络错误码和描述，`tls` 返回主页面证书校验错误及原因。观察失败页面会读到同一原因，重新打开、返回或刷新会重新判断。图片或 iframe 单独加载失败时，顶层页面仍可使用。

`scroll` 的 `scroll_result` 以 CSS 像素记录顶层网页可视区域的纵向位置。读 `before_y`、`after_y` 和带正负号的 `delta_y` 即可判断实际滚动量，向下为正。`max_y` 是测量时的最大位置，`at_top`、`at_bottom` 表示边界，已到底再向下滚通常得到 `delta_y=0`、`at_bottom=true`。平滑滚动、滚动吸附和页面增高都参与重复采样。`settled=false` 表示采样截止时仍在变化。文字等待结果单独判定；文档更换时不会把旧页的位移附给新页。

后退默认记录原始调用和执行前后的 WebView 历史，直接重放原来的 `{"action":"back"}` 即可取证。要对照整条导航链，可在同一聊天的 `browser_open`、`browser_observe` 和 `click/forward/reload` 中传 `trace_history=true`。`history_trace` 保留原始参数、会话及可用的调用 ID。每次操作前后的快照各有时间、当前索引、实际 WebView URL、可前进/后退状态，以及按原生顺序排列的 URL 和原始请求 URL。前后属于同一 WebView 且历史条目一致时，`index_delta` 给出实际索引差；已确认的前进或后退还列出 `skipped_indices`。遇到 `no_history` 可直接对照当时的索引和 `can_go_back`。WebView 的公开历史快照不提供 Chromium 对每一项的内部跳过原因。[WebView 历史快照](https://developer.android.com/reference/android/webkit/WebView#copyBackForwardList()) · [Chromium 历史跳过规则](https://chromium.googlesource.com/chromium/src/+/main/docs/history_manipulation_intervention.md)

网页脚本区分消息通道和控件引用。页内历史项或 URL 改变时重建控件索引，消息通道继续使用。整页导航、刷新和从缓存恢复使用新的通道与控件索引，旧通道消息不参与观察。用户交回控制时在当前页重建索引，无需导航。即使页面地址和短编号相同，旧的完整 `target` 也会回 `stale_target`。[Chrome Navigation API](https://developer.chrome.com/docs/web-platform/navigation-api)

勾选控件回执保留 `kind: "toggle"`，同时以 `toggle_type` 区分 `checkbox`、`radio` 和 `switch`。`browser_observe` 的 `kind` 可按总类或具体类型过滤。原生控件读取实时 `checked` 属性，ARIA 控件读取 `aria-checked`，已勾选返回 `true`，未勾选返回 `false`。复选框部分选中返回 `indeterminate: true`，应优先按该字段解释。缺少布尔状态时省略 `checked`。勾选变化不影响控件引用。[HTML Input](https://html.spec.whatwg.org/multipage/input.html#dom-input-checked) · [WAI-ARIA aria-checked](https://www.w3.org/TR/wai-aria-1.2/#aria-checked)

`fill` 和原生 `select` 派发输入和变更事件后，在下一轮任务重新读取同一个目标。`form_result.verified` 表示当时读到的值是否符合请求。填入只出校验结果，输入值不并入正文。下拉选项附带实际 `selected_value` 和 `selected_label`。下拉匹配不到选项回 `option_not_found`，匹配多项可选项回 `option_not_unique`，仅匹配禁用选项回 `disabled`。控件值符合请求时回 `form_value_confirmed`，读回值不符或原控件失效回 `result_unconfirmed`。同时传入 `wait_text` 时，表单校验结果与文字等待结果分别回报。[HTML select](https://html.spec.whatwg.org/multipage/form-elements.html#the-select-element)

控件编号绑定文档与元素身份。重新导航刷新文档引用，SPA 替换节点或改变控件身份时旧编号回 `stale_target`。动作核对节点仍连接、可见、可用且命中未遮挡，再执行点击、填入、下拉选择或滚动。候选采集默认列视口，已加载列表按范围提供分页。页面结果分别回 `navigation_observed`、`page_changed`、`expected_text_observed`。`dispatched` 表示已派发动作，`result_unconfirmed` 表示结果待核对。输入密码、文件选择和其他需要手势的操作归用户。

`wait_text` 只确认动作后新出现的文字。网页脚本在执行动作前读取匹配状态，回执明确为动作前不存在时，才在派发后最多等待 2.5 秒观察新文本。匹配使用网页正文采集的标题、段落、表单图例和状态提示等文本块，忽略大小写和连续空白，范围不受 `page_text` 摘要条数和长度限制。动作前已有、初始状态未知、等待超时或用户接管时，结果为 `result_unconfirmed`。等待只观察网页，动作只派发一次。

浏览器会话在前台接收工具调用。设备支持隔离执行环境及 `MULTI_PROFILE` 时，顶层网页使用独立 Profile，DOM 模块和 Kotlin 通过带来源的 WebMessage 通道交换结构化消息。技术能力缺失时保留手动浏览入口。[Android WebViewCompat](https://developer.android.com/reference/androidx/webkit/WebViewCompat)

### 读取表格与 JSON 正文

在顶层网页调用一次 `browser_observe`，有表格时会得到 `table_count` 和第一张 `table`。换表传从 0 开始的 `table_index`。原生 HTML 表格和 ARIA 表格、网格均保留行列顺序、表头标记、合并跨度和可见文字。嵌套表格单独编号。单元格里的输入值和可编辑正文不会进入表格回执。

每次最多读取 12 行，每行最多读取 12 个单元格。在同一行页内用 `next_column_offset` 续读宽表，再用 `next_row_offset` 进入下一行页并将列偏移归零。行号和单元格序号从 0 起算，按原表的位置返回，隐藏行或格可能留下空号。`column` 表示该行的单元格序号，跨行跨列另见 `rowspan`、`colspan`。

单格预览最多 240 个 UTF-16 单元。遇到 `truncated: true`，下次观察用 `table_index`、`row_offset`、`column_offset` 指定该格，将格内的 `next_offset` 作为 `cell_offset`。每段返回该格最多 3,600 个 UTF-16 单元，可连续读取至末尾。

网页正文为 JSON 时，`json_body.text` 保留页面中的原文，包括数值位数、空白、`false` 和 `null`。工具识别 JSON 媒体类型，也会校验独立纯文本或单个预格式化正文中的 JSON。普通 HTML 页中的配置脚本不参与采集。按 `json_body.next_offset` 传回 `json_offset` 可以接着读，每段最多 3,600 个 UTF-16 单元，分段避开代理对。表格和 JSON 在显式观察时读取。

### iframe 中的控件

嵌入页的控件和主文档共用 `elements` 列表。区域包含 iframe 标题或来源、嵌套路径及表单名，`frame_origin` 给出最内层控件所在文档的来源。可按 `region` 筛选 iframe 名称或站点，用返回的完整 `target` 点击、填写或选择。网页上两个同名的「保存」各有独立引用。iframe 换页、移除或替换控件后，旧引用失效。对 iframe 动作指定 `wait_text` 时，工具在目标所在文档核对新出现的文字。

同源和跨源 HTTP(S) iframe 各自在 WebView 隔离执行环境中采集。父页逐层核对 iframe 的可见区域与遮挡，原生桥用 WebView 回报的来源标记快照，并把请求送到对应文档。没有可识别 HTTP(S) 来源的沙箱框架由用户接管。旋转或透视使控件位置无法可靠换算时，工具仍列出控件并标记 `needs_user`。表格与 JSON 正文从顶层文档读取。[AndroidX WebView 脚本注入](https://developer.android.com/reference/androidx/webkit/WebViewCompat#addJavaScriptOnEvent(android.webkit.WebView,java.lang.String,int,java.util.Set,androidx.webkit.JavaScriptExecutionWorld)) · [WebMessage 的来源与回复通道](https://developer.android.com/reference/androidx/webkit/WebViewCompat.WebMessageListener)

## 浮窗与固定网页视口

- 宿主参考 `D:/Mine/TestAPK` 的根层叠放方式，自研 Compose 外壳，不依赖 EasyFloat，不申请系统悬浮权限。显示范围是当前 Mio 聊天页。宿主没有全屏手势拦截层，只有四个悬浮控件接收各自触区的输入，间隙属于下方网页，网页保留原生滚动和双指缩放。
- `BrowserWindowGeometry` 保存首次挂载的逻辑宽高、普通窗口的位置和比例、最大化/最小化状态与胶囊位置。`BrowserScaledLayout` 始终用同一固定约束测量内部布局，通过同一比例的绘制变换缩放整窗，并向父布局报告缩放后的占地。WebView 宽高不随拖角、最大化和还原变化，网页不会因此换行或切换响应式布局。[Compose 图层缩放](https://developer.android.com/develop/ui/compose/graphics/draw/modifiers#graphicslayer)
- 网页和工具页整体缩放，网页测量不受悬浮控件影响。逻辑视口使用首次挂载的完整宿主尺寸；最大化取当前完整内容区域能容纳的最大等比矩形，宽高比不同的区域会保留空隙，不拉伸或裁掉网页。首次打开没有额外外边距，最大化窗口用直角铺满，普通浮窗使用圆角。按钮驱动的位置和比例切换使用短动画，拖动和调整尺寸直接跟手。
- 初次全屏还原时的普通窗口比例为 75%，仅用于初始摆位。缩放没有固定 dp 下限，可以连续缩至 30%；用户继续向内缩到低于 30% 时自动最小化，并保存 30% 作为恢复比例，避免恢复出不可见窗口。阈值相对于固定逻辑视口的统一缩放比例，宽高同时变化，不依赖设备密度或屏宽。角部拖动与工具页「缩小窗口」共用同一路径，自动收起时结束拖动和控件选择。
- `BrowserWindowControls` 与网页同在固定逻辑视口内，随页面同一比例缩放：圆形底座 36dp、三点至多 56×28dp 胶囊、触区 48dp 全部以逻辑视口像素给出，缩到 30% 时整体等比变小并始终落在页面矩形内。30% 是收起旁观的缩略态而不是操作态，控件因此偏小属预期，要操作就放大。`BrowserWindowPlacement.browserControlArea` 按 100% 基准给出控件行、渲染时统一乘页面比例：左右下三边统一 14dp（`edge` 8dp + 触区死区 6dp，与底部原值等值，右下角缩放柄四边对称），顶部只读 `WindowInsets.statusBars` 把圆圈贴到其底边。两处口径要害：①间距一律以**圆圈边缘**计量而不是 48dp 触区框，触区比圆圈大 6dp 的死区不再混进边距；②顶部**不能**用 `safeContent`——它含系统手势区（手势导航机左右各 30dp、顶部再多 12dp），实测会把左右空隙撑到 66dp、顶部撑到 52dp。胶囊仍按 `safeContent` 在宿主空间夹取。控件行放在页面 `Surface` 之外的同层，圆角不会裁切它。网页没有整条遮罩。工具页保留站点、状态和返回网页入口。[Android 触摸目标规范](https://developer.android.com/develop/ui/compose/accessibility/api-defaults#minimum-touch-target-sizes)
- `browserWindowDrag` 共用 `detectDragGestures`，三点、缩放柄与最小化胶囊均无长按计时，只用系统触摸位移阈值区分轻点和拖动；拖动消费事件，避免松手误开工具或展开胶囊。三点从最大化开始拖动时恢复普通比例。胶囊同时保存和更新横纵坐标，不吸附右侧。[Compose 手势](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures)
- 内容与操作区域分开：宿主不添加系统栏 padding，网页可画到系统栏背后；系统栏 inset 以页面逻辑像素交给控件行，因此避让量随窗口比例同步缩小（全屏即 100%，75% 显示即 75%），不做二次回避、不夹屏幕安全区；胶囊是收起态的屏幕代表，仍按 `WindowInsets.safeContent` 在宿主空间夹取。键盘出现时，网页在键盘上方投影显示比例和位置，不覆盖保存的普通窗口/胶囊位置，也不因临时投影低于 30% 自动收起；键盘关闭后还原。首次捕获的逻辑尺寸保持不变。[Android Insets](https://developer.android.com/develop/ui/compose/system/insets) · [内容与 Insets 的应用范围](https://developer.android.com/develop/ui/compose/system/insets-ui)
- `BrowserTouchHost` 在 WebView 原生事件入口补齐逆变换，覆盖多指和历史采样点。Compose 的 `PointerInteropUtils` 对原始 MotionEvent 只做 `offsetLocation`；本机缓存的 UI 1.12.1 和 1.13.0-alpha03 字节码核对一致。根据实际 Compose 坐标轴求逆，包含聊天抽屉等祖先变换，不能把缩放后的显示坐标直接送给网页，也不能再次减去已由 Compose 处理的位移。升级 Compose 时需核对该转发契约，防止重复换算。[AndroidX 源码](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/input/pointer/PointerInteropUtils.android.kt)
- 最小化只隐藏宿主与交互，原 WebView 持续挂载和测量，网页状态与输入留在原实例中。普通浮窗位置/比例、胶囊横纵坐标及展开模式分别保存；胶囊仅首次收起时按窗口位置初始化，之后的手动/自动收起、全屏切换及临时安全区投影均不覆盖用户拖动后的记录。筛选页同样覆盖在原 WebView 上，选择后回到原页。需要可见视口的站点操作仍需展开核对。Activity 销毁或网页渲染进程退出后的会话清理遵循 `platform:android:browser`，浮窗状态不代替网页持久化。

## 机器侧验证

浏览器核心 JVM 用例覆盖分页、消息路由、点击与重定向、加载失败、尾斜杠 URL 归一与 SPA 稳定等待、历史索引及工具回执。在能加载 jsdom 的 Node 环境中，从仓库根目录执行 `node --test design/testcases/BrowserUse/content.test.cjs design/testcases/BrowserUse/frames.test.cjs design/testcases/BrowserUse/scroll.test.cjs design/testcases/BrowserUse/m2_fixes.test.cjs`，可运行表格、JSON、iframe、点击派发、滚动测量、只读代码正文、独立 `<pre>`、`0×0` 视口延迟与原生点击命中点回归。这些测试在内存 DOM 中执行实际网页脚本。设备上的 WebView 互通和触摸由下列真机用例验收。

`feature:browser` 有纯 JVM 几何、控件摆位、胶囊位置与触摸逆矩阵测试，覆盖内容全铺而控件避让、30% 边界和跨阈值恢复、不同尺寸设备、双向胶囊移动与全屏往返保持、两种位置独立保存、键盘临时避让、窄区域和随机连续操作。`platform:android:browser` 有观察契约单测。没有为浮窗建立设备端 UI 自动化测试，窗口观感、实际触摸命中和输入法交互按项目分工由用户验收。

## 真机验收

可用 [网页控件验收页](../testcases/BrowserUse/controls.html) 复现。可以从仓库根目录运行 `python -m http.server 8765 --bind 0.0.0.0 --directory design/testcases/BrowserUse`，在同一网络的真机让 Agent 打开 `http://<开发机局域网地址>:8765/controls.html`。

1. 新打开浏览器应默认全屏铺满整个应用窗口，状态栏和底部导航栏背后是浏览器内容，不能露出底下聊天文字。网页上下不留工具栏，四个操作控件避开系统栏和刘海。按住三个点直接移动，应立即开始拖窗，无需长按；松手不得误开工具。轻点三个点应切换窗内工具页，再点回到网页。
2. 先关闭键盘，按住右下角连续缩至约一半、约三成，再继续缩小，应自动收成胶囊；点击恢复应回到 30% 窗口，并可继续放大。顶部三个触区在小窗口下不应相互重叠。验收页的「布局视口」数值与「本次装载」时间应不变，文字换行、表单输入和滚动状态应保留；窗口宽高比例一致。最大化再还原时位置和大小应保持。
3. 全屏时最小化，将胶囊向左、向右、上下拖到 A 点；轻点展开全屏，再最小化，必须回到 A 点。再把普通浮窗移动/缩放到 B，最大化后还原必须回到 B；缩到阈值自动收起时胶囊仍回 A 点。两种位置互不覆盖，拖动胶囊后松手不能自动展开。
4. 在缩小状态点网页输入框、按钮和下拉框，并用双指缩放网页。核对实际命中与手指一致。分别调出网页与聊天键盘，关闭键盘后核对窗口/胶囊回到原位置，且露出的聊天区域可以独立滚动和输入。异常反馈请包含所在窗口状态、操作位置、是否开键盘及实际现象。
5. 在三个点工具页打开筛选，筛选「输入框」，点选「搜索商品」。聊天草稿应多一个目标引用。输入「填 Mio 并点搜索」再发送，核对搜索按钮启用、出现 `搜索结果：Mio`。
6. 分别搜索「配送地址」「个人资料」，确认两个「保存」编号和区域不同。手动点「替换资料保存按钮」后把旧引用给 Agent，旧控件应失效。打开遮挡，验证背景按钮回报被遮挡。
7. 打开列表并进入详情，依次执行返回、前进、刷新。每次用工具回执的新 `target`，再用旧引用调用一次以核对回 `stale_target`。在有真实登录的测试站点手动接管、登录和交回 Agent，核对 Agent 从当前页继续。遇到懒加载或必须可见的页面时展开再核对，避免在提交结果尚不确定时重复点击。
8. 进入[内容采集验收页](../testcases/BrowserUse/content.html)，让 Agent 读取「仓库余量」。苏州仓应有青瓷杯 17 箱、玻璃杯 0 箱，泉州仓有茶盘 23 箱。打开「仓库 JSON 原文」应能读出单号 `MC-0007`、`expedited: false` 和 `tracking: null`。
9. 回到内容页，请 Agent 找到「同源分单」里的「分单编号」，填入 `MC-42`，点击同区域的「保存草稿」，等待「已保存分单 MC-42」。主单应保持原状。点「重新载入分单」，再用旧引用操作，应回 `stale_target`。内层「核对单」的输入框也应可按区域找到。
10. 用另一个端口（如 8766）提供同一份样例目录，打开 `content.html?peer_port=8766`。应同时看到「同源分单」和「跨源分单」，工具回执的 `frame_origin` 可区分两个端口。选跨源分单填写时，只应改变该分单。若有偏差，请反馈所在分单、工具参数及实际回执。
11. 请 Agent 先打开 Selenium 的 `web-form.html`，再打开 `https://www.example.com/`，点页面的 IANA 链接，然后后退一次。让它在这四次调用里都传 `trace_history=true`。点击回执应给出实际 IANA 地址；后退后核对 `before.index`、`after.index`、`skipped_indices` 及对应网址，再对照最终页面。
12. 在长页面里向下滚到末尾，再向下滚一次，核对实际位移归零、`at_bottom=true`；向上滚时位移应为负。打开验收服务中不存在的路径，核对 `load_failed` 给出失败 URL、HTTP 404 和说明。
