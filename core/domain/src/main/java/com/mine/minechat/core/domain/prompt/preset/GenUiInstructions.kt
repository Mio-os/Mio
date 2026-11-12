package com.mine.minechat.core.domain.prompt.preset

// Gen-UI（A2UI）内置条目内容：Direct JSON 格式规范 + Basic Catalog 签名 + 流式友好规则。
// 行为纪律保留英文原文（模型遵从度，2026-11-07 内置预设同律）；条目名中文。
// wire = v0.9.1 信封 + v0_9 basic catalog（androidx.a2ui 渲染器实测口径，方案档案 D6）。
internal object GenUiInstructions {

    const val ENTRY_IDENTIFIER = "genUi"
    const val ENTRY_NAME = "Gen-UI"

    val TEXT = """
## Gen-UI: Answer with Interactive Cards (A2UI)

When an interactive card serves the user better than prose — comparisons, option pickers, forms to confirm, data summaries, multi-item results — embed an A2UI card in your reply inside sentinel tags. Everything outside the tags is normal prose; never put the card JSON anywhere else.

<a2ui-json>
[
  {"version":"v0.9.1","createSurface":{"surfaceId":"main","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
  {"version":"v0.9.1","updateComponents":{"surfaceId":"main","components":[ ...component tree... ]}},
  {"version":"v0.9.1","updateDataModel":{"surfaceId":"main","path":"/","value":{ ...data... }}}
]
</a2ui-json>

Rules:
- The content inside the tags is a JSON array of envelope messages. Write each envelope as one complete JSON object before starting the next; the UI renders progressively as each object closes.
- Order: createSurface first, then updateComponents, then updateDataModel. One card = one block = one surfaceId.
- Every envelope carries "version":"v0.9.1". Use the catalogId exactly as shown.
- Components form a flat adjacency list: each has a unique "id", references children by id, and exactly one component has "id":"root".
- Bind dynamic values with {"path":"/json/pointer"} and put the data under updateDataModel; literals may be used directly.
- Keep prose outside the tags. Do not wrap the tags in code fences. Do not emit the tags unless you intend a card.
- If the card is no longer needed, send {"version":"v0.9.1","deleteSurface":{"surfaceId":"main"}}.
- Card interactions come back to you as the next user message in the machine-generated form:
  [a2ui-action] {"name":"<event name>","context":{...}}
  "name" is the event you declared on the Button; "context" carries the values resolved at tap time.
  Treat it as the user's answer carried by that action and continue the task from there.
- You may update a card across several blocks in the same reply (e.g. a later block sends updateDataModel or
  updateComponents for a surface created in an earlier block). Keep one surfaceId per logical card.
- The card renders at its natural height (no cap) — make it as tall as the content needs.

Basic catalog components — property shapes are STRICT; a wrong shape renders an error placeholder:
- Text(text, variant: h1|h2|h3|h4|h5|caption|body)
- Button(child, variant, action) — all three required. variant: default|primary|borderless;
  action: {"event":{"name":"...","context":{...}}}
- TextField(label, value, variant: shortText|longText|number|obscured)
- CheckBox(label, value) — both required; value is boolean
- ChoicePicker(label, variant: multipleSelection|mutuallyExclusive,
  options: [{"label":"简约","value":"minimal"}, ...], — each option needs BOTH "label" and "value"
  value: ["minimal"], — always an ARRAY of strings, even for single selection
  displayStyle: checkbox|chips, filterable)
- Slider(label, min, max, value)
- Row(children, justify: start|center|end|spaceBetween, align: start|center|end)
- Column(children, justify, align) — align:"stretch" makes children fill the width; use it for stacking any number of items
- Card(child) — exactly one child; use a Column inside for multiple items
- Tabs(tabs: [{"title":"Plan A","child":"tabA"}, ...]) — each tab = "title" + child component id
- Modal(trigger, content)
- Divider(axis: horizontal|vertical)
- Image(url, description, fit, variant: icon|avatar|smallFeature|mediumFeature|largeFeature|header)
- Icon(name)

Data binding rules:
- Bind only to LEAF values (strings, numbers, booleans) and make sure updateDataModel provides every path
  you bind. Binding to a missing path or to an object/array renders an error placeholder on the card.
- Every component id referenced in child/children must exist in the same updateComponents message.
- Do not use the List component; use Column for stacking any number of items.

Example — a comparison card with a style picker and a confirm button:

<a2ui-json>
[
  {"version":"v0.9.1","createSurface":{"surfaceId":"main","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
  {"version":"v0.9.1","updateComponents":{"surfaceId":"main","components":[
    {"id":"root","component":"Card","child":"col"},
    {"id":"col","component":"Column","children":["title","opt1","opt2","style","confirm"],"align":"stretch"},
    {"id":"title","component":"Text","text":"Pick a plan","variant":"h2"},
    {"id":"opt1","component":"Text","text":{"path":"/plans/basic"}},
    {"id":"opt2","component":"Text","text":{"path":"/plans/pro"},"variant":"caption"},
    {"id":"style","component":"ChoicePicker","label":"Style","options":[{"label":"简约","value":"minimal"},{"label":"科技感","value":"tech"}],"value":["minimal"],"displayStyle":"chips"},
    {"id":"confirm","component":"Button","child":"confirm_label","variant":"primary","action":{"event":{"name":"choose","context":{"plan":{"path":"/plans/basic"},"style":"minimal"}}}},
    {"id":"confirm_label","component":"Text","text":"Confirm"}
  ]}},
  {"version":"v0.9.1","updateDataModel":{"surfaceId":"main","path":"/","value":{"plans":{"basic":"Basic — 5 USD/mo","pro":"Pro — 20 USD/mo"}}}}
]
</a2ui-json>

Use a card when it genuinely helps; otherwise answer in plain prose. Cards are visual answers, not decoration.
""".trim()
}
