//! ComfyUI 画布 / API 工作流编译器（1:1 移植 JVM `core/comfy`）：
//! 原生支持 ComfyUI 画布导出 JSON（`nodes[]` + `links[]`、`Reroute`、`PrimitiveNode`、静音 `mode=2` / 旁路 `mode=4`、
//! 递归 `definitions.subgraphs`、类型化参数校验与 `KSampler` 随机种子展开）。

mod execution;
pub mod nodes;

use crate::multimodal_comfy::inject_comfy_placeholders;
use nodes::{connection_val, json_text, COMFY_NODES};
use rand::Rng;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct NodePoint {
    pub x: f32,
    pub y: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ComfyField {
    pub node: String,
    pub input: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComfyParameter {
    pub key: String,
    #[serde(rename = "type")]
    pub param_type: String,
    pub targets: Vec<ComfyField>,
    #[serde(default = "default_true")]
    pub required: bool,
    #[serde(default)]
    pub default: Option<Value>,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub choices: Vec<String>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ComfyWorkflow {
    #[serde(default)]
    pub nodes: Map<String, Value>,
    #[serde(default)]
    pub positions: HashMap<String, NodePoint>,
    #[serde(default)]
    pub output: String,
    #[serde(default)]
    pub result_index: i32,
    #[serde(default)]
    pub parameters: Vec<ComfyParameter>,
    #[serde(default)]
    pub original: Option<Map<String, Value>>,
    #[serde(default)]
    pub issues: HashMap<String, String>,
    #[serde(default)]
    pub widget_names: HashMap<String, Vec<String>>,
    #[serde(default)]
    pub random_seeds: HashSet<String>,
}

impl ComfyWorkflow {
    pub fn node_type(&self, id: &str) -> &str {
        self.nodes
            .get(id)
            .and_then(Value::as_object)
            .and_then(|o| o.get("class_type"))
            .and_then(Value::as_str)
            .unwrap_or("")
    }

    pub fn node_inputs(&self, id: &str) -> Map<String, Value> {
        self.nodes
            .get(id)
            .and_then(Value::as_object)
            .and_then(|o| o.get("inputs"))
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default()
    }

    pub fn set_input(&mut self, id: &str, name: &str, value: Value) {
        if let Some(node) = self.nodes.get_mut(id).and_then(Value::as_object_mut) {
            let inputs = node
                .entry("inputs".to_string())
                .or_insert_with(|| Value::Object(Map::new()));
            if let Some(map) = inputs.as_object_mut() {
                map.insert(name.to_string(), value);
            }
        }
    }

    pub fn for_submission(&self) -> Self {
        let mut next = self.clone();
        let mut rng = rand::rng();
        let seeds: Vec<String> = next.random_seeds.iter().cloned().collect();
        for id in seeds {
            if next.nodes.contains_key(&id) && next.node_type(&id) == "KSampler" {
                let seed: u64 = rng.random_range(0..(1u64 << 52));
                next.set_input(&id, "seed", Value::Number(seed.into()));
            }
        }
        next.random_seeds.clear();
        next
    }

    pub fn mapped(&self, target: &ComfyField) -> bool {
        if !self.nodes.contains_key(&target.node) {
            return false;
        }
        let inputs = self.node_inputs(&target.node);
        match inputs.get(&target.input) {
            Some(v) => !v.is_array(),
            None => false,
        }
    }

    pub fn execution_nodes(&self) -> Result<Map<String, Value>, String> {
        execution::build_execution_nodes(self)
    }

    pub fn export_api(&self) -> Result<Map<String, Value>, String> {
        if !self.issues.is_empty() {
            return Err(self.issues.values().cloned().collect::<Vec<_>>().join(", "));
        }
        self.execution_nodes()
    }

    pub fn compile(&self, arguments: &Map<String, Value>) -> Result<Map<String, Value>, String> {
        if !self.issues.is_empty() {
            return Err(self.issues.values().cloned().collect::<Vec<_>>().join(", "));
        }
        if !self.parameters.is_empty() {
            if !self.output.is_empty() && (!self.nodes.contains_key(&self.output) || self.result_index < 0) {
                return Err("请选择最终输出节点".to_string());
            }
            for k in arguments.keys() {
                if !self.parameters.iter().any(|p| p.key == *k) {
                    return Err(format!("模板参数不存在：{k}"));
                }
            }
        }
        let mut doc = self.clone();
        for p in &self.parameters {
            if p.targets.is_empty() || !p.targets.iter().all(|t| doc.mapped(t)) {
                return Err(format!("参数映射失效：{}", p.key));
            }
            let val = arguments.get(&p.key).or(p.default.as_ref());
            if p.required && val.is_none() {
                return Err(format!("缺少参数 {}", p.key));
            }
            let Some(v) = val else {
                continue;
            };
            let ok = match p.param_type.as_str() {
                "integer" => v.as_i64().is_some(),
                "number" => v.as_f64().is_some_and(f64::is_finite),
                "boolean" => v.as_bool().is_some(),
                _ => v
                    .as_str()
                    .is_some_and(|s| p.choices.is_empty() || p.choices.iter().any(|c| c == s)),
            };
            if !ok {
                return Err(format!("参数类型不正确：{}", p.key));
            }
            for target in &p.targets {
                doc.set_input(&target.node, &target.input, v.clone());
            }
        }
        doc.execution_nodes()
    }
}

/// 解析 ComfyUI 画布 JSON、已序列化的 `ComfyWorkflow` 或标准 API Prompt JSON。
pub fn import_workflow(root: &Value, definitions: &Map<String, Value>) -> Result<ComfyWorkflow, String> {
    let Some(obj) = root.as_object() else {
        return Err("请选择画布或 API 工作流 JSON".to_string());
    };
    import_workflow_object(obj, definitions)
}

pub(crate) fn import_workflow_object(
    root: &Map<String, Value>,
    definitions: &Map<String, Value>,
) -> Result<ComfyWorkflow, String> {
    if root.contains_key("positions") && root.get("nodes").is_some_and(Value::is_object) {
        return serde_json::from_value::<ComfyWorkflow>(Value::Object(root.clone()))
            .map_err(|e| format!("解析 ComfyWorkflow 失败：{e}"));
    }
    if root.get("nodes").is_some_and(Value::is_array) {
        return import_canvas(root, definitions);
    }
    let api = root
        .get("prompt")
        .and_then(Value::as_object)
        .unwrap_or(root);
    let valid_api = !api.is_empty()
        && api.values().all(|v| {
            v.as_object().is_some_and(|o| {
                json_text(o, "class_type").is_some() && o.get("inputs").is_some_and(Value::is_object)
            })
        });
    if !valid_api {
        return Err("请选择画布或 API 工作流 JSON".to_string());
    }
    let output = infer_output(api);
    Ok(ComfyWorkflow {
        nodes: api.clone(),
        output,
        ..ComfyWorkflow::default()
    })
}

/// 统一提交编译入口：自动识别画布 JSON / `ComfyWorkflow` / API JSON，
/// 先执行画布编译、随机种子展开与类型参数注入，再兼容处理 `{{placeholder}}` 占位符。
pub fn compile_workflow_for_submit(
    raw: &Value,
    args: &Map<String, Value>,
    vars: &HashMap<String, String>,
) -> Result<Value, String> {
    let is_graph_or_canvas = raw.as_object().is_some_and(|o| {
        o.get("nodes").is_some_and(Value::is_array)
            || (o.contains_key("positions") && o.get("nodes").is_some_and(Value::is_object))
    });
    let mut compiled = if is_graph_or_canvas {
        let wf = import_workflow(raw, &Map::new())?.for_submission();
        let nodes = if !wf.parameters.is_empty() {
            wf.compile(args)?
        } else {
            wf.export_api()?
        };
        Value::Object(nodes)
    } else {
        raw.clone()
    };
    if !vars.is_empty() {
        inject_comfy_placeholders(&mut compiled, vars);
    }
    Ok(compiled)
}

fn infer_output(api: &Map<String, Value>) -> String {
    api.iter()
        .rev()
        .find_map(|(k, v)| {
            let ct = v.as_object().and_then(|o| json_text(o, "class_type"))?;
            matches!(ct.as_str(), "SaveImage" | "SaveVideo").then(|| k.clone())
        })
        .unwrap_or_default()
}

fn import_canvas(
    root: &Map<String, Value>,
    definitions: &Map<String, Value>,
) -> Result<ComfyWorkflow, String> {
    let local = root
        .get("extra")
        .and_then(Value::as_object)
        .and_then(|e| e.get("mio"))
        .and_then(Value::as_object);
    let nodes: Vec<&Map<String, Value>> = root
        .get("nodes")
        .and_then(Value::as_array)
        .map(|a| a.iter().filter_map(Value::as_object).collect())
        .unwrap_or_default();
    let groups: HashSet<String> = root
        .get("definitions")
        .and_then(Value::as_object)
        .and_then(|d| d.get("subgraphs"))
        .and_then(Value::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|x| x.as_object().and_then(|o| json_text(o, "id")))
                .collect()
        })
        .unwrap_or_default();

    let mut links: HashMap<String, Value> = HashMap::new();
    if let Some(arr) = root.get("links").and_then(Value::as_array) {
        for link in arr {
            if let Some(la) = link.as_array() {
                if la.len() >= 3 {
                    if let (Some(lid), Some(oid), Some(oslot)) = (
                        val_to_id(&la[0]),
                        val_to_id(&la[1]),
                        la[2].as_i64(),
                    ) {
                        links.insert(lid, connection_val(&oid, oslot));
                    }
                }
            } else if let Some(lo) = link.as_object() {
                if let (Some(lid), Some(oid), Some(oslot)) = (
                    json_text(lo, "id"),
                    json_text(lo, "origin_id"),
                    lo.get("origin_slot").and_then(Value::as_i64),
                ) {
                    links.insert(lid, connection_val(&oid, oslot));
                }
            }
        }
    }

    let mut api = Map::new();
    let mut positions = HashMap::new();
    let mut issues = HashMap::new();
    let mut widget_names = HashMap::new();
    let mut random_seeds = HashSet::new();

    for node in &nodes {
        let Some(id) = json_text(node, "id") else {
            continue;
        };
        let Some(ntype) = json_text(node, "type") else {
            continue;
        };
        let spec = COMFY_NODES.get(&ntype);
        let slots: Vec<&Map<String, Value>> = node
            .get("inputs")
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(Value::as_object).collect())
            .unwrap_or_default();
        let mut inputs = Map::new();
        match node.get("widgets_values") {
            Some(Value::Object(map)) => {
                for (k, v) in map {
                    inputs.insert(k.clone(), v.clone());
                }
            }
            Some(Value::Array(vals)) => {
                let proxy_names: Vec<String> = node
                    .get("properties")
                    .and_then(Value::as_object)
                    .and_then(|p| p.get("proxyWidgets"))
                    .and_then(Value::as_array)
                    .map(|a| {
                        a.iter()
                            .filter_map(|x| x.as_array().and_then(|p| p.get(1)).and_then(Value::as_str).map(ToOwned::to_owned))
                            .collect()
                    })
                    .unwrap_or_default();
                let saved_names: Option<Vec<String>> = local
                    .and_then(|l| l.get("widgetNames"))
                    .and_then(Value::as_object)
                    .and_then(|w| w.get(&id))
                    .and_then(Value::as_array)
                    .map(|a| a.iter().filter_map(|x| x.as_str().map(ToOwned::to_owned)).collect());
                let names: Vec<String> = if ntype == "PrimitiveNode" {
                    vec!["value".into(), "-".into()]
                } else if groups.contains(&ntype) {
                    proxy_names
                } else if ntype == "SaveAnimatedWEBP" {
                    vec!["filename_prefix".into(), "fps".into(), "lossless".into(), "quality".into(), "method".into(), "-".into()]
                } else if let Some(s) = spec {
                    s.widget_order.clone()
                } else if let Some(def) = definitions.get(&ntype).and_then(Value::as_object) {
                    instance_widgets(def)
                } else if let Some(sn) = saved_names {
                    sn
                } else {
                    slots
                        .iter()
                        .filter_map(|s| s.get("widget").and_then(Value::as_object).and_then(|w| json_text(w, "name")))
                        .collect()
                };
                if !names.is_empty() {
                    widget_names.insert(id.clone(), names.clone());
                }
                if !vals.is_empty() && (names.is_empty() || vals.len() > names.len()) {
                    issues.insert(id.clone(), format!("{id} · {ntype} 的控件需要配对的 API 导出"));
                }
                for (name, val) in names.iter().zip(vals.iter()) {
                    if name != "-" {
                        inputs.insert(name.clone(), val.clone());
                    }
                }
                if ntype == "KSampler" && vals.get(1).and_then(Value::as_str) == Some("randomize") {
                    random_seeds.insert(id.clone());
                }
            }
            _ => {}
        }
        if let Some(saved) = local
            .and_then(|l| l.get("namedValues"))
            .and_then(Value::as_object)
            .and_then(|nv| nv.get(&id))
            .and_then(Value::as_object)
        {
            issues.remove(&id);
            for (k, v) in saved {
                inputs.insert(k.clone(), v.clone());
            }
        }
        for slot in &slots {
            if let (Some(sname), Some(lid)) = (json_text(slot, "name"), json_text(slot, "link")) {
                if let Some(conn) = links.get(&lid) {
                    inputs.insert(sname, conn.clone());
                }
            }
        }

        let xy = |idx: usize| -> f32 {
            match node.get("pos") {
                Some(Value::Array(a)) => a.get(idx).and_then(Value::as_f64).unwrap_or(0.0) as f32,
                Some(Value::Object(o)) => o.get(&idx.to_string()).and_then(Value::as_f64).unwrap_or(0.0) as f32,
                _ => 0.0,
            }
        };
        positions.insert(id.clone(), NodePoint { x: xy(0), y: xy(1) });
        if matches!(json_text(node, "mode").as_deref(), Some("2" | "4")) {
            issues.remove(&id);
        }

        let mut node_obj = Map::new();
        if let Some(extras) = local
            .and_then(|l| l.get("extras"))
            .and_then(Value::as_object)
            .and_then(|e| e.get(&id))
            .and_then(Value::as_object)
        {
            for (k, v) in extras {
                node_obj.insert(k.clone(), v.clone());
            }
        }
        node_obj.insert("class_type".to_string(), Value::String(ntype));
        node_obj.insert("inputs".to_string(), Value::Object(inputs));
        if let Some(title) = json_text(node, "title") {
            let mut meta = node_obj
                .get("_meta")
                .and_then(Value::as_object)
                .cloned()
                .unwrap_or_default();
            meta.insert("title".to_string(), Value::String(title));
            node_obj.insert("_meta".to_string(), Value::Object(meta));
        }
        api.insert(id, Value::Object(node_obj));
    }

    let output = local
        .and_then(|l| json_text(l, "output"))
        .unwrap_or_else(|| infer_output(&api));
    let result_index = local
        .and_then(|l| json_text(l, "index"))
        .and_then(|s| s.parse::<i32>().ok())
        .unwrap_or(0);
    let parameters: Vec<ComfyParameter> = local
        .and_then(|l| l.get("parameters"))
        .and_then(|v| serde_json::from_value(v.clone()).ok())
        .unwrap_or_default();
    if let Some(rs) = local
        .and_then(|l| l.get("randomSeeds"))
        .and_then(|v| serde_json::from_value::<HashSet<String>>(v.clone()).ok())
    {
        random_seeds = rs;
    }

    Ok(ComfyWorkflow {
        nodes: api,
        positions,
        output,
        result_index,
        parameters,
        original: Some(root.clone()),
        issues,
        widget_names,
        random_seeds,
    })
}

fn instance_widgets(definition: &Map<String, Value>) -> Vec<String> {
    let mut out = Vec::new();
    let Some(groups) = definition.get("input").and_then(Value::as_object) else {
        return out;
    };
    let order = definition.get("input_order").and_then(Value::as_object);
    for group in ["required", "optional"] {
        let Some(fields) = groups.get(group).and_then(Value::as_object) else {
            continue;
        };
        let names: Vec<String> = order
            .and_then(|o| o.get(group))
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(|v| v.as_str().map(ToOwned::to_owned)).collect())
            .unwrap_or_else(|| fields.keys().cloned().collect());
        for field in names {
            let Some(parts) = fields.get(&field).and_then(Value::as_array) else {
                continue;
            };
            let kind = parts.first();
            let options = parts.get(1).and_then(Value::as_object);
            let is_widget = kind.is_some_and(|k| {
                k.is_array()
                    || matches!(
                        k.as_str(),
                        Some("STRING" | "INT" | "FLOAT" | "BOOLEAN" | "COMBO")
                    )
            });
            let force_input = options
                .and_then(|o| json_text(o, "forceInput"))
                .as_deref()
                == Some("true");
            if is_widget && !force_input {
                out.push(field);
                if options
                    .and_then(|o| json_text(o, "control_after_generate"))
                    .as_deref()
                    == Some("true")
                {
                    out.push("-".to_string());
                }
            }
        }
    }
    out
}

fn val_to_id(v: &Value) -> Option<String> {
    match v {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn compiles_canvas_json_with_reroute_primitive_mute_bypass_and_typed_params() {
        let canvas = json!({
            "nodes": [
                {
                    "id": 1, "type": "CheckpointLoaderSimple", "pos": [0, 0],
                    "outputs": [{ "name": "MODEL", "type": "MODEL", "links": [1] }, { "name": "CLIP", "type": "CLIP", "links": [2] }, { "name": "VAE", "type": "VAE", "links": [] }],
                    "widgets_values": ["sdxl.safetensors"]
                },
                {
                    "id": 2, "type": "PrimitiveNode", "pos": [100, 0],
                    "outputs": [{ "name": "STRING", "type": "STRING", "links": [3] }],
                    "widgets_values": ["a cute cat", "fixed"]
                },
                {
                    "id": 3, "type": "Reroute", "pos": [200, 0],
                    "inputs": [{ "name": "", "type": "CLIP", "link": 2 }],
                    "outputs": [{ "name": "CLIP", "type": "CLIP", "links": [4] }]
                },
                {
                    "id": 4, "type": "CLIPTextEncode", "pos": [300, 0],
                    "inputs": [
                        { "name": "clip", "type": "CLIP", "link": 4 },
                        { "name": "text", "type": "STRING", "link": 3 }
                    ],
                    "outputs": [{ "name": "CONDITIONING", "type": "CONDITIONING", "links": [] }],
                    "widgets_values": ["fallback"]
                },
                {
                    "id": 5, "type": "SaveImage", "mode": 2, "pos": [400, 0],
                    "inputs": [], "widgets_values": ["muted"]
                }
            ],
            "links": [
                [2, 1, 1, 3, 0, "CLIP"],
                [3, 2, 0, 4, 1, "STRING"],
                [4, 3, 0, 4, 0, "CLIP"]
            ]
        });
        let compiled = compile_workflow_for_submit(&canvas, &Map::new(), &HashMap::new())
            .expect("canvas must compile");
        let map = compiled.as_object().unwrap();
        assert!(map.contains_key("1") && map.contains_key("4"));
        assert!(!map.contains_key("2"), "PrimitiveNode must be inlined");
        assert!(!map.contains_key("3"), "Reroute must be elided");
        assert!(!map.contains_key("5"), "mode=2 muted node must be stripped");
        let clip_inputs = map["4"]["inputs"].as_object().unwrap();
        assert_eq!(clip_inputs["clip"], json!(["1", 1]));
        assert_eq!(clip_inputs["text"], json!("a cute cat"));
    }
}
