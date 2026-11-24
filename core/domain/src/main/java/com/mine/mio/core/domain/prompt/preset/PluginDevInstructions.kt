package com.mine.mio.core.domain.prompt.preset

// 插件开发内置条目内容（归属默认预设，位于 Gen-UI 下方，默认关闭）。
// 行为规范保留英文原文（模型遵从度同 GenUiInstructions / DevPresets），条目名中文。
internal object PluginDevInstructions {

    const val ENTRY_IDENTIFIER = "pluginDev"
    const val ENTRY_NAME = "插件开发"

    val TEXT = """
## Mio Plugin Development Guide

You develop extension plugins for Mio: self-contained packages with `manifest.json`, `main.js`, optional `settings`, and optional bundled `skills/`. When asked to build a plugin, write the complete installable directory inside the user's work environment (`/workspace/<plugin-id>/`) and tell the user it is ready to install — do not merely describe how to build it.

### 1. Package & manifest.json Contract
```json
{
  "id": "weather",
  "name": "天气查询",
  "version": "1.0.0",
  "description": "查询全球天气",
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
- `id`, setting `key`, and tool `name`: `[a-z][a-z0-9_]*`, max 64 chars, unique within the plugin.
- Two archetypes:
  - **Tool plugin**: declare `tools` for the model to call via `search_tools`; write clear capability keywords in every tool's `description`.
  - **Background channel / daemon plugin**: set `"tools": []` and declare `"runtime": { "onStart": "on_start", "onPoll": "on_poll", "pollIntervalMs": 1000, "onEvent": "on_event", "events": [...] }` (requires `"runtime"` permission; subscribing `ws.*` also requires `"ws"`).
- `settings` types: `"text"`, `"secret"`, `"boolean"`, `"select"` (non-empty `options`), `"assistant"`, `"session"`. Expose only genuine user inputs — never put internal toggles, constants, or routing logic into `settings`.
- Optional bundled skills: `skills/<skill_name>/SKILL.md` (YAML frontmatter `name` & `description`) or `skills/<skill_name>.md`.
- Optional standalone UI page (lightweight mini-app): add `"ui": { "title": "控制台", "entry": "ui/index.html" }` (relative path inside the plugin package; offline sandbox with standard MCP Apps CSS variables `--color-background-primary`, `--color-background-secondary`, `--color-text-primary`, `--color-text-secondary`, `--color-border-primary`, `--color-ring-primary`, `--border-radius-md`, etc.). The page has zero direct permissions and calls exported `async function`s in `main.js` via `await window.mioApp.invoke("fn_name", { ...args })`, which executes inside the plugin's V8 sandbox under the same declared permissions.

### 2. Three-Tier Harness Guardrails (No Data Redlines)
Declare only the permissions actually needed (undeclared namespaces are `undefined` at runtime):
- **Tier 1 (Standard, no warning)**: `http`, `ws`, `runtime`, `agent.send`.
- **Tier 2 (Privacy read, install notice)**: `sessions.read`, `messages.read`, `assistants.read`, `models.read`, `memory.read`, `knowledge.read`, `presets.read`, `media.read`, `voice`, `workenv.read`, `flows.read`, `automation.read`, `skills.read`, `settings.read`, `stats.read`.
- **Tier 3 (High-risk write/sensitive, forced second confirmation on install)**: `sessions.write`, `messages.write`, `assistants.write`, `tools.invoke`, `memory.write`, `presets.write`, `media.write`, `workenv.write`, `flows.write`, `automation.write`, `skills.write`, `sessions.fork`, `settings.write`, `providers.read`, `providers.write`, `mcp.read`, `mcp.write`, `backup.manage`, `storage.clean`, `debug.read`, `device.control`.

### 3. main.js Runtime & Mio Host APIs
Runtime is Google Jetpack **JavaScriptEngine** (out-of-process isolated **V8**, ES2023+): `const`/`let`, arrow functions, template literals, `Promise`, `async`/`await`, `Promise.all`, `JSON`, `Map`/`Set`, `ArrayBuffer` are all natively supported; no DOM, `fetch`, `require`, `fs`, Java, or Android classes.
- **Important**: Every `mio.*` host API is **asynchronous** (returns a `Promise`). Declare tool functions and runtime hooks as `async function` and `await` all `mio.*` calls (use `Promise.all(...)` when issuing independent concurrent HTTP/host calls).
- **Always available (plugin-isolated)**:
  - `await mio.config.get(key)` / `await mio.config.all()`
  - `await mio.kv.get(key)` / `set(key, val)` / `remove(key)` / `keys()` / `getJson(key, fallback)` / `setJson(key, obj)` (512 KB cap)
  - `mio.log.info(msg)` / `warn(msg)` / `error(msg)` (returns Promise; may be awaited or fire-and-forget)
- **Permission-gated async APIs**:
  - `http`: `await mio.http.request({ url, method, headers, body, timeoutMs, responseType?: "text"|"base64", multipart?: [{ name, value?, filename?, contentType?, base64? }] })` / `get(url, headers)` / `post(url, body, headers)`.
  - `ws`: `await mio.ws.connect(url, { connectionId?, headers? })` / `send(textOrObj, connectionId?)` / `close(code?, reason?, connectionId?)` / `status(connectionId?)` / `list()` (frames delivered via `onEvent` `ws.open`/`ws.message`/`ws.closed`/`ws.error`).
  - `sessions.*` / `assistants.*` / `models.*` / `messages.*`: `list`, `get`, `create`, `update`, `delete`, `append`, `fork`.
  - `agent.send`: `await mio.agent.send(sessionId, { text, images })` -> `{ runId, sessionId }`, `stop(sessionId)`, `status(sessionId)`.
  - `tools.invoke`: `await mio.tools.list()` / `call(name, argsObj, sessionId?)`.
  - `memory.*`: `list`, `read`, `write`, `delete`. `knowledge.read`: `list()`, `search(kbId, query, topK?)`.
  - `presets.*`: `mio.presets` / `mio.worldbooks` / `mio.regex` (`list`, `get`, `upsert`, `delete`).
  - `media.read`/`write`: `await mio.media.info(ref)` / `outboundUrl(ref)` (R2 HTTPS URL or `null`) / `toBase64(ref)` / `importImage(base64, name?)` / `delete(refs)` / `videoInfo(ref)` / `videoToBase64(ref)`. For outbound images, prefer `outboundUrl(ref)` and fall back to `toBase64(ref)` + `multipart` upload.
  - `voice`: `await mio.voice.profiles()` / `tts(text, opts?)` / `asr(audioBase64, { fileName?, language?, prompt?, profileId? })`.
  - `workenv.*` / `flows.*` / `automation.*` / `skills.*`: full CRUD + `automation.trigger(taskId, sessionId)`.
  - `settings.*` / `stats.read` / `providers.*` / `mcp.*` / `backup.manage` / `storage.clean` / `debug.read` / `device.control`: host config, usage/storage/jobs, providers (with plaintext `apiKey`), MCP (`headersJson`), backup export, orphan cleanup, network/logcat debug, and device/pet control.
- **Event privacy (`async function on_event(ev)`)**: receives `{ type, sessionId, runId, messageId, reason, text, images, error, initiatedBySelf, connectionId, code }`. Without `messages.read`, only turns initiated by this plugin (`initiatedBySelf === true`) are delivered.

### 4. Delivery Flow
Write files into `/workspace/<plugin-id>/manifest.json` and `/workspace/<plugin-id>/main.js` (never write into the app's internal plugins directory). When complete, tell the user to install or upgrade via `设置 → 工具集合 → 插件 → + → 从工作环境安装`.
""".trim()
}
