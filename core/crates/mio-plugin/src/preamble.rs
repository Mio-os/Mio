//! 注入 QuickJS 沙箱的现代 ES2023+ 异步 `mio.*` 命名空间包装（1:1 逐字对齐 JVM `PluginBridges` 全家桶）。

pub const MIO_JS_PREAMBLE: &str = r#"
const mio = {
  config: {
    get: async (key) => ((await __mio_call("__mio_config_get", [String(key ?? "")])) ?? ""),
    all: async () => {
      const r = await __mio_call("__mio_config_all", []);
      return r ? JSON.parse(r) : {};
    },
  },
  kv: {
    get: async (key) => {
      const v = await __mio_call("__mio_kv_get", [String(key ?? "")]);
      return v === undefined ? null : v;
    },
    set: async (key, value) => {
      await __mio_call("__mio_kv_set", [String(key ?? ""), String(value)]);
    },
    remove: async (key) => {
      await __mio_call("__mio_kv_remove", [String(key ?? "")]);
    },
    delete: async (key) => {
      await __mio_call("__mio_kv_remove", [String(key ?? "")]);
    },
    keys: async () => {
      const r = await __mio_call("__mio_kv_keys", []);
      return r ? JSON.parse(r) : [];
    },
    getJson: async (key, fallback = null) => {
      const raw = await mio.kv.get(key);
      if (raw === null || raw === "") return fallback;
      try { return JSON.parse(raw); } catch (_) { return fallback; }
    },
    setJson: async (key, value) => {
      await mio.kv.set(key, JSON.stringify(value === undefined ? null : value));
    },
  },
  log: {
    debug: (msg) => __mio_call("__mio_log", ["debug", String(msg ?? "")]),
    info: (msg) => __mio_call("__mio_log", ["info", String(msg ?? "")]),
    warn: (msg) => __mio_call("__mio_log", ["warn", String(msg ?? "")]),
    error: (msg) => __mio_call("__mio_log", ["error", String(msg ?? "")]),
  },
};

const __mio_bind_json = (ns, method, bridge, argFn) => {
  if (!__mio_has(bridge)) return;
  mio[ns] = mio[ns] || {};
  mio[ns][method] = async (...args) => {
    const raw = await __mio_call(bridge, argFn(...args));
    return (raw === undefined || raw === null || raw === "") ? null : JSON.parse(raw);
  };
};
const __mio_bind_bool = (ns, method, bridge, argFn) => {
  if (!__mio_has(bridge)) return;
  mio[ns] = mio[ns] || {};
  mio[ns][method] = async (...args) => (await __mio_call(bridge, argFn(...args))) === "true";
};
const __mio_bind_raw = (ns, method, bridge, argFn) => {
  if (!__mio_has(bridge)) return;
  mio[ns] = mio[ns] || {};
  mio[ns][method] = async (...args) => await __mio_call(bridge, argFn(...args));
};

// http
if (__mio_has("__mio_http_request")) {
  mio.http = {
    request: async (arg) => JSON.parse(await __mio_call("__mio_http_request", [JSON.stringify(arg || {})])),
    get: async (url, headers) => JSON.parse(await __mio_call("__mio_http_request", [JSON.stringify({ method: "GET", url, headers: headers || {} })])),
    post: async (url, body, headers) => {
      const payload = typeof body === "string" ? body : JSON.stringify(body === undefined ? {} : body);
      return JSON.parse(await __mio_call("__mio_http_request", [JSON.stringify({ method: "POST", url, body: payload, headers: headers || {} })]));
    },
  };
}

// ws
if (__mio_has("__mio_ws_connect")) {
  mio.ws = {
    connect: async (urlOrOpts, opts) => {
      const req = typeof urlOrOpts === "string"
        ? { url: urlOrOpts, headers: (opts && opts.headers) || {}, connectionId: (opts && opts.connectionId) || "default" }
        : (urlOrOpts || {});
      return JSON.parse(await __mio_call("__mio_ws_connect", [JSON.stringify(req)]));
    },
    send: async (data, connectionId) => {
      const payload = typeof data === "string" ? data : JSON.stringify(data === undefined ? "" : data);
      return (await __mio_call("__mio_ws_send", [String(connectionId || "default"), payload])) === "true";
    },
    close: async (codeOrOpts, reason, connectionId) => {
      const req = (codeOrOpts && typeof codeOrOpts === "object")
        ? codeOrOpts
        : { code: codeOrOpts || 1000, reason: reason || "", connectionId: connectionId || "default" };
      return (await __mio_call("__mio_ws_close", [JSON.stringify(req)])) === "true";
    },
    status: async (connectionId) => JSON.parse(await __mio_call("__mio_ws_status", [String(connectionId || "default")])),
    list: async () => JSON.parse(await __mio_call("__mio_ws_list", [])),
  };
}

// events & turn
__mio_bind_json("events", "emit", "__mio_events_emit", (ev, payload, scope) => [
  String(ev ?? ""),
  JSON.stringify(payload === undefined ? null : payload),
  JSON.stringify(scope || {}),
]);
__mio_bind_raw("turn", "reportActivity", "__mio_turn_report_activity", (label) => [String(label ?? "")]);

// sessions
__mio_bind_json("sessions", "list", "__mio_sessions_list", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("sessions", "get", "__mio_sessions_get", (id) => [String(id ?? "")]);
__mio_bind_json("sessions", "getConfig", "__mio_sessions_get_config", (id) => [String(id ?? "")]);
__mio_bind_json("sessions", "create", "__mio_sessions_create", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("sessions", "update", "__mio_sessions_update", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_json("sessions", "updateConfig", "__mio_sessions_update_config", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_bool("sessions", "delete", "__mio_sessions_delete", (id) => [String(id ?? "")]);
__mio_bind_json("sessions", "fork", "__mio_sessions_fork", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);

// messages
__mio_bind_json("messages", "list", "__mio_messages_list", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_json("messages", "get", "__mio_messages_get", (sid, mid) => [String(sid ?? ""), String(mid ?? "")]);
__mio_bind_json("messages", "append", "__mio_messages_append", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_bool("messages", "delete", "__mio_messages_delete", (sid, mid) => [String(sid ?? ""), String(mid ?? "")]);

// assistants & models
__mio_bind_json("assistants", "list", "__mio_assistants_list", () => []);
__mio_bind_json("assistants", "get", "__mio_assistants_get", (id) => [String(id ?? "")]);
__mio_bind_json("assistants", "getDefault", "__mio_assistants_default", () => []);
__mio_bind_json("assistants", "getConfig", "__mio_assistants_config", (id) => [String(id ?? "")]);
__mio_bind_json("assistants", "create", "__mio_assistants_create", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("assistants", "update", "__mio_assistants_update", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_bool("assistants", "delete", "__mio_assistants_delete", (id) => [String(id ?? "")]);
__mio_bind_json("models", "list", "__mio_models_list", () => []);
__mio_bind_json("models", "getDefault", "__mio_models_default", () => []);

// agent & llm
__mio_bind_json("agent", "send", "__mio_agent_send", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_bool("agent", "stop", "__mio_agent_stop", (id) => [String(id ?? "")]);
__mio_bind_json("agent", "status", "__mio_agent_status", (id) => [String(id ?? "")]);
__mio_bind_json("agent", "steer", "__mio_agent_steer", (id, obj) => [String(id ?? ""), JSON.stringify(obj || {})]);
__mio_bind_json("agent", "regenerate", "__mio_agent_regenerate", (sid, mid) => [String(sid ?? ""), mid == null ? "" : String(mid)]);
__mio_bind_json("agent", "compact", "__mio_agent_compact", (id) => [String(id ?? "")]);
__mio_bind_json("agent", "runTask", "__mio_agent_run_task", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("llm", "complete", "__mio_llm_complete", (arg) => [JSON.stringify(arg || {})]);

// media
__mio_bind_json("media", "info", "__mio_media_info", (r) => [String(r ?? "")]);
__mio_bind_json("media", "outboundUrl", "__mio_media_outbound_url", (r) => [String(r ?? "")]);
__mio_bind_json("media", "toBase64", "__mio_media_to_base64", (r) => [String(r ?? "")]);
__mio_bind_json("media", "fileInfo", "__mio_media_file_info", (r) => [String(r ?? "")]);
__mio_bind_raw("media", "fileDigest", "__mio_media_file_digest", (r, off, len) => [String(r ?? ""), String(off ?? 0), (len === undefined || len === null) ? "" : String(len)]);
__mio_bind_json("media", "videoInfo", "__mio_media_video_info", (r) => [String(r ?? "")]);
__mio_bind_json("media", "videoToBase64", "__mio_media_video_to_base64", (r) => [String(r ?? "")]);
if (__mio_has("__mio_media_import_image")) {
  mio.media = mio.media || {};
  mio.media.importImage = async (base64, name) => {
    const req = (base64 && typeof base64 === "object") ? base64 : { base64: String(base64 ?? ""), name: name ? String(name) : "plugin.png" };
    return await __mio_call("__mio_media_import_image", [JSON.stringify(req)]);
  };
}
if (__mio_has("__mio_media_delete")) {
  mio.media = mio.media || {};
  mio.media.delete = async (refs) => {
    const arr = Array.isArray(refs) ? refs : [String(refs ?? "")];
    return Number(await __mio_call("__mio_media_delete", [JSON.stringify(arr)]));
  };
}

// voice
__mio_bind_json("voice", "profiles", "__mio_voice_profiles", () => []);
if (__mio_has("__mio_voice_tts")) {
  mio.voice = mio.voice || {};
  mio.voice.tts = async (textOrOpts, opts) => {
    const req = typeof textOrOpts === "string"
      ? { text: textOrOpts, profileId: (opts && opts.profileId) || null, voice: (opts && opts.voice) || null, format: (opts && opts.format) || null, instruction: (opts && opts.instruction) || null }
      : (textOrOpts || {});
    return JSON.parse(await __mio_call("__mio_voice_tts", [JSON.stringify(req)]));
  };
}
if (__mio_has("__mio_voice_asr")) {
  mio.voice = mio.voice || {};
  mio.voice.asr = async (b64OrOpts, opts) => {
    const req = typeof b64OrOpts === "string"
      ? { audioBase64: b64OrOpts, fileName: (opts && opts.fileName) || "audio.wav", language: (opts && opts.language) || "", prompt: (opts && opts.prompt) || "", profileId: (opts && opts.profileId) || null }
      : (b64OrOpts || {});
    return JSON.parse(await __mio_call("__mio_voice_asr", [JSON.stringify(req)]));
  };
}

// tools / memory / knowledge / presets / workspace / automation / skills / settings / stats / providers / mcp
__mio_bind_json("tools", "list", "__mio_tools_list", () => []);
__mio_bind_json("tools", "call", "__mio_tools_call", (name, args, sid) => [String(name ?? ""), JSON.stringify(args || {}), sid ? String(sid) : ""]);
__mio_bind_json("memory", "list", "__mio_memory_list", (q) => [JSON.stringify(q || {})]);
__mio_bind_json("memory", "read", "__mio_memory_read", (q) => [JSON.stringify(q || {})]);
__mio_bind_json("memory", "write", "__mio_memory_write", (q) => [JSON.stringify(q || {})]);
__mio_bind_json("memory", "delete", "__mio_memory_delete", (q) => [JSON.stringify(q || {})]);
__mio_bind_json("knowledge", "list", "__mio_knowledge_list", () => []);
__mio_bind_json("knowledge", "search", "__mio_knowledge_search", (kbId, query, topK) => {
  const req = { kbId: String(kbId ?? ""), query: String(query ?? "") };
  if (topK !== undefined && topK !== null) req.topK = Number(topK);
  return [JSON.stringify(req)];
});
__mio_bind_json("knowledge", "listDocuments", "__mio_knowledge_list_docs", (id) => [String(id ?? "")]);
__mio_bind_json("knowledge", "createBase", "__mio_knowledge_create_base", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_bool("knowledge", "deleteBase", "__mio_knowledge_delete_base", (id) => [String(id ?? "")]);
__mio_bind_json("knowledge", "importText", "__mio_knowledge_import_text", (id, arg) => [String(id ?? ""), JSON.stringify(arg || {})]);
__mio_bind_bool("knowledge", "deleteDocument", "__mio_knowledge_delete_doc", (id) => [String(id ?? "")]);
__mio_bind_json("presets", "list", "__mio_presets_list", () => []);
__mio_bind_json("presets", "get", "__mio_presets_get", (id) => [String(id ?? "")]);
__mio_bind_json("presets", "upsert", "__mio_presets_upsert", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_bool("presets", "delete", "__mio_presets_delete", (id) => [String(id ?? "")]);
__mio_bind_json("workspace", "list", "__mio_workspace_list", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("workspace", "read", "__mio_workspace_read", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("workspace", "write", "__mio_workspace_write", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_bool("workspace", "delete", "__mio_workspace_delete", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("automation", "list", "__mio_automation_list", () => []);
__mio_bind_json("automation", "upsert", "__mio_automation_upsert", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_bool("automation", "delete", "__mio_automation_delete", (id) => [String(id ?? "")]);
__mio_bind_json("skills", "list", "__mio_skills_list", () => []);
__mio_bind_json("skills", "read", "__mio_skills_read", (name) => [String(name ?? "")]);
__mio_bind_json("skills", "create", "__mio_skills_create", (name) => [String(name ?? "")]);
if (__mio_has("__mio_skills_write")) {
  mio.skills = mio.skills || {};
  mio.skills.write = async (nameOrOpts, relPathOrContent, maybeContent) => {
    const req = (nameOrOpts && typeof nameOrOpts === "object")
      ? {
          name: String(nameOrOpts.name ?? ""),
          file: nameOrOpts.file == null ? "SKILL.md" : String(nameOrOpts.file),
          content: typeof nameOrOpts.content === "string" ? nameOrOpts.content : null,
        }
      : (maybeContent === undefined
        ? {
            name: String(nameOrOpts ?? ""),
            file: "SKILL.md",
            content: typeof relPathOrContent === "string" ? relPathOrContent : null,
          }
        : {
            name: String(nameOrOpts ?? ""),
            file: String(relPathOrContent ?? "SKILL.md"),
            content: typeof maybeContent === "string" ? maybeContent : null,
          });
    const raw = await __mio_call("__mio_skills_write", [JSON.stringify(req)]);
    return (raw === undefined || raw === null || raw === "") ? null : JSON.parse(raw);
  };
}
__mio_bind_json("skills", "delete", "__mio_skills_delete", (name, relPath) => (relPath === undefined || relPath === null) ? [String(name ?? "")] : [String(name ?? ""), String(relPath)]);
__mio_bind_json("settings", "get", "__mio_settings_get", () => []);
__mio_bind_json("settings", "update", "__mio_settings_update", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("stats", "summary", "__mio_stats_summary", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("stats", "storage", "__mio_stats_storage", () => []);
__mio_bind_json("providers", "list", "__mio_providers_list", () => []);
__mio_bind_json("mcp", "list", "__mio_mcp_list", () => []);
__mio_bind_json("backup", "summary", "__mio_backup_summary", () => []);
__mio_bind_json("backup", "exportBackup", "__mio_backup_export", (arg) => [JSON.stringify(arg || {})]);
__mio_bind_json("storage", "scanOrphans", "__mio_storage_scan", () => []);
__mio_bind_json("storage", "cleanOrphans", "__mio_storage_clean", (cats) => [JSON.stringify(Array.isArray(cats) ? cats : [])]);
__mio_bind_json("debug", "networkLogs", "__mio_debug_netlogs", (limit) => [String(limit ?? 50)]);
__mio_bind_bool("debug", "clearNetworkLogs", "__mio_debug_clear_netlogs", () => []);
__mio_bind_json("debug", "logcat", "__mio_debug_logcat", (limit) => [String(limit ?? 200)]);
__mio_bind_json("device", "permissions", "__mio_device_permissions", () => []);
__mio_bind_json("device", "mobileStatus", "__mio_device_mobile", () => []);
__mio_bind_json("device", "petSettings", "__mio_device_pet", () => []);
__mio_bind_json("device", "updatePetSettings", "__mio_device_update_pet", (patch) => [JSON.stringify(patch || {})]);

globalThis.mio = mio;
globalThis.console = {
  log: (...a) => mio.log.info(a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
  info: (...a) => mio.log.info(a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
  warn: (...a) => mio.log.warn(a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
  error: (...a) => mio.log.error(a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
};
"#;
