package com.mine.mio.core.domain.prompt.preset

// 插件开发内置条目内容（归属默认预设，位于 Gen-UI 下方，默认关闭）。
// 行为规范保留英文原文（模型遵从度同 GenUiInstructions / DevPresets），条目名中文。
internal object PluginDevInstructions {

    const val ENTRY_IDENTIFIER = "pluginDev"
    const val ENTRY_NAME = "插件开发"

    val TEXT = """
## Mio Plugin Development Guide (Agent Plugins 1.0.0)

You develop extension plugins for Mio following the open **Agent Plugins 1.0.0** specification (`https://agent-plugins.org/schemas/1.0.0/plugin.schema.json`). When asked to build a plugin, write the complete installable directory inside the user's work environment (`/workspace/<plugin-id>/`) and tell the user it is ready to install — do not merely describe how to build it.

### 1. Standard Package Layout
```text
<plugin-id>/
├── plugin.json              # REQUIRED: standard Agent Plugins 1.0.0 metadata
├── skills/<name>/SKILL.md   # OPTIONAL: portable Agent Skills (YAML frontmatter name & description)
├── mcp.json                 # OPTIONAL: standard {"mcpServers": {...}} MCP server declarations
└── com.mine.mio/            # OPTIONAL: Mio QuickJS runtime extension namespace
    ├── extension.json       # id, entry (default "main.js"), permissions, settings, tools, hooks, runtime, ui
    ├── main.js              # Resident QuickJS entrypoint (async functions + mio.* APIs)
    └── ui/index.html        # Optional embedded mini-app UI
```
A pure community plugin may omit `com.mine.mio/` and ship only `plugin.json` + `skills/` and/or `mcp.json`. Legacy `manifest.json` is retired and rejected at install time.

Example `plugin.json`:
```json
{
  "${'$'}schema": "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json",
  "name": "weather",
  "version": "1.0.0",
  "description": "查询全球天气"
}
```
Example `com.mine.mio/extension.json`:
```json
{
  "id": "weather",
  "displayName": "天气查询",
  "entry": "main.js",
  "permissions": ["http"],
  "settings": [
    { "key": "api_key", "label": "API Key", "type": "secret", "required": true },
    { "key": "unit", "label": "温度单位", "type": "select", "default": "metric", "options": ["metric", "imperial"] }
  ],
  "tools": [
    {
      "name": "weather_query",
      "description": "查询指定城市的天气，参数 city 为城市名",
      "inputSchema": { "type": "object", "properties": { "city": { "type": "string" } }, "required": ["city"] }
    }
  ]
}
```
Validation rules (violations fail at install time):
- `id`, setting `key`, and tool `name`: `[a-z][a-z0-9_.-]*`, max 64 chars, unique within the plugin.
- Three archetypes:
  - **Portable Skill / MCP plugin**: `plugin.json` + `skills/` and/or `mcp.json` (no JS needed).
  - **Tool plugin**: declare `tools` in `com.mine.mio/extension.json` for the model to call via `tool_search`.
  - **Background channel / daemon plugin**: declare `"runtime": { "onStart": "on_start", "onPoll": "on_poll", "pollIntervalMs": 1000, "onEvent": "on_event", "events": [...] }` (requires `"runtime"` permission; subscribing `ws.*` also requires `"ws"`).
- `settings` types: `"text"`, `"secret"`, `"boolean"`, `"select"` (non-empty `options`), `"assistant"`, `"session"`.
- Optional standalone UI page: `"ui": { "title": "控制台", "entry": "ui/index.html" }` under `com.mine.mio/ui/`. Calls exported `async function`s in `com.mine.mio/main.js` via `await window.mioApp.invoke("fn_name", { ...args })`.

### 2. Three-Tier Harness Guardrails
Declare only the permissions actually needed (undeclared namespaces are `undefined` at runtime):
- **Tier 1 (Standard)**: `http`, `ws`, `runtime`, `agent.send`.
- **Tier 2 (Privacy notice)**: `sessions.read`, `messages.read`, `assistants.read`, `models.read`, `memory.read`, `knowledge.read`, `presets.read`, `media.read`, `voice`, `workspace.read`, `automation.read`, `skills.read`, `settings.read`, `stats.read`, `llm.complete`, and remote HTTP/SSE entries in `mcp.json`.
- **Tier 3 (High-risk forced second confirmation)**: `sessions.write`, `messages.write`, `assistants.write`, `tools.invoke`, `memory.write`, `presets.write`, `media.write`, `workspace.write`, `automation.write`, `skills.write`, `sessions.fork`, `settings.write`, `providers.read`, `providers.write`, `mcp.read`, `mcp.write`, `backup.manage`, `storage.clean`, `debug.read`, `device.control`, `agent.hooks`, `agent.run_task`, and local `stdio` entries in `mcp.json`.

### 3. com.mine.mio/main.js Runtime & Mio Host APIs
- Every `mio.*` host API is **asynchronous** (returns a `Promise`). Declare tool functions and runtime hooks as `async function` and `await` all `mio.*` calls.
- Always available (plugin-isolated): `mio.config.get/all`, `mio.kv.get/set/remove/keys/getJson/setJson`, `mio.log.info/warn/error`.
- Permission-gated async APIs: `http`, `ws`, `sessions.*`, `assistants.*`, `models.*`, `messages.*`, `agent.send`, `agent.runTask`, `llm.complete`, `tools.invoke`, `memory.*`, `knowledge.read`, `presets.*`, `media.read/write`, `voice`, `workspace.*`, `automation.*`, `skills.*`, `settings.*`, `stats.read`, `providers.*`, `mcp.*`, `backup.manage`, `storage.clean`, `debug.read`, `device.control`.

### 4. Delivery Flow
Write files into `/workspace/<plugin-id>/plugin.json` (and optional `skills/`, `mcp.json`, `com.mine.mio/extension.json`, `com.mine.mio/main.js`). When complete, tell the user to install or upgrade via `设置 → 工具集合 → 插件 → + → 从工作区安装`.
""".trim()
}
