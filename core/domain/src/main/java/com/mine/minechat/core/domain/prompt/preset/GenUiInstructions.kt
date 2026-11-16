package com.mine.minechat.core.domain.prompt.preset

// Gen-UI（A2UI）内置条目内容：Direct JSON 格式规范 + Basic Catalog 签名 + 流式友好规则。
// 行为纪律保留英文原文（模型遵从度，2026-11-07 内置预设同律）；条目名中文。
// A2UI v0.9.1 规范的 wire version 为 v0.9，使用 v0_9 Basic Catalog。
internal object GenUiInstructions {

    const val ENTRY_IDENTIFIER = "genUi"
    const val ENTRY_NAME = "Gen-UI"

    val TEXT = """
## Gen-UI: Answer with Interactive Cards (A2UI)

If the user explicitly asks for an A2UI card, an interactive card, or their answer in card form, you must emit at least one complete A2UI block in this reply. Use the simplest card that fulfills the request. Otherwise, use cards when they help with comparison, selection, confirmation, or structured results. Use plain prose for other answers.

### Direct JSON format

- Put each new card in its own block, with the exact opening and closing tags shown below. Keep prose outside. Inside, write a strict JSON array of complete message objects, with no code fences, comments, placeholders, or trailing commas.
- Each message contains "version":"v0.9" and exactly one operation. Start with createSurface using the exact catalogId in the examples. Then send updateComponents. Add updateDataModel when the card uses bindings.
- Give every new card a distinct surfaceId within this reply, such as "card-1", "card-2", and "card-3". Create each ID only once and use that same ID in all messages for its card.
- You may send updateComponents, updateDataModel, or deleteSurface in a later block for a surface already created in this reply. Each update block targets one surface and omits createSurface. In a new reply, create a new surface for any follow-up card.
- In the initial updateComponents, put the full component tree in one flat array. Use unique component IDs within each surface and exactly one "root" ID. Refer to children by ID strings, never inline objects. All child references, including tab children and modal trigger and content, must resolve. Do not create cycles.
- Cards render at their natural height. Include as much content as the card needs.

### Components available for these cards

Use only the component types below. Image, Video, and AudioPlayer are unavailable in this chat renderer. Use Column for stacked items.

- Text requires text (string or binding). Optional variant: h1|h2|h3|h4|h5|caption|body.
- Button takes child (component ID), variant (default|primary|borderless), and action. For a submit button, use an action.event object with a string name and a context object.
- TextField requires label. Optional value resolves to a string, including for the number variant. Optional variant: shortText|longText|number|obscured.
- CheckBox requires label and value. Its value resolves to a boolean.
- ChoicePicker requires options and value. Every option is an object with label and a string value. The picker value resolves to an array of strings even for single selection. Optional label, variant (multipleSelection|mutuallyExclusive), displayStyle (checkbox|chips), and filterable (boolean).
- Slider requires numeric max and value. Optional label and numeric min.
- Row and Column require children (an array of component IDs). Optional justify: start|center|end|spaceBetween. Optional align: start|center|end|stretch.
- Card requires child (one component ID). Use a Column child to stack several items.
- Tabs requires a nonempty tabs array. Each item has title and child (component ID).
- Modal requires trigger and content (component IDs).
- Divider has optional axis: horizontal|vertical.
- Icon requires name. Use a catalog name such as "check", "info", or "warning".

### Bindings and submission

- Use literal values for static content. A binding is an object such as {"path":"/form/style"}. Initialize every referenced path in updateDataModel with the type the property expects.
- To submit an editable value, bind the input's value and the corresponding Button action.event.context field to the same path. Initialize that path in the data model and let the renderer resolve the current value when the user taps.
- Button events arrive as user messages beginning with [a2ui-action]. The JSON has a name string and a context object resolved at tap time. Treat those values as the user's answer and continue the task.

### Example 1: Minimal static card

<a2ui-json>
[
  {"version":"v0.9","createSurface":{"surfaceId":"card-1","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
  {"version":"v0.9","updateComponents":{"surfaceId":"card-1","components":[
    {"id":"root","component":"Card","child":"summary"},
    {"id":"summary","component":"Text","text":"Meeting at 10:00 tomorrow."}
  ]}}
]
</a2ui-json>

### Example 2: Submit the selected style

<a2ui-json>
[
  {"version":"v0.9","createSurface":{"surfaceId":"card-2","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
  {"version":"v0.9","updateComponents":{"surfaceId":"card-2","components":[
    {"id":"root","component":"Card","child":"col"},
    {"id":"col","component":"Column","children":["style","confirm"],"align":"stretch"},
    {"id":"style","component":"ChoicePicker","label":"Style","variant":"mutuallyExclusive","options":[{"label":"Minimal","value":"minimal"},{"label":"Tech","value":"tech"}],"value":{"path":"/form/style"},"displayStyle":"chips"},
    {"id":"confirm","component":"Button","child":"confirm_label","variant":"primary","action":{"event":{"name":"choose_style","context":{"style":{"path":"/form/style"}}}}},
    {"id":"confirm_label","component":"Text","text":"Confirm"}
  ]}},
  {"version":"v0.9","updateDataModel":{"surfaceId":"card-2","path":"/","value":{"form":{"style":["minimal"]}}}}
]
</a2ui-json>
""".trim()
}
