//! ComfyUI 画布执行图展开器（1:1 对齐 JVM `CanvasExecution.kt`）：
//! 解析 `mode=2`（静音）、`mode=4`（旁路）、`Reroute`、`PrimitiveNode` 与递归 `definitions.subgraphs` 内联。

use crate::comfy_graph::nodes::{connection_val, json_text, link_source, COMFY_NODES};
use crate::comfy_graph::{import_workflow_object, ComfyWorkflow};
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};

struct ExecCtx<'a> {
    wf: &'a ComfyWorkflow,
    source: HashMap<String, Map<String, Value>>,
    subgraphs: HashMap<String, Map<String, Value>>,
    inlined: Map<String, Value>,
    returned: HashMap<(String, i64), Option<Value>>,
    processing: HashSet<(String, i64)>,
}

impl<'a> ExecCtx<'a> {
    fn mode(&self, id: &str) -> Option<String> {
        self.source.get(id).and_then(|o| json_text(o, "mode"))
    }

    fn slot_type(&self, id: &str, slot: i64) -> Option<String> {
        if slot >= 0 {
            if let Some(t) = self
                .source
                .get(id)
                .and_then(|o| o.get("outputs"))
                .and_then(Value::as_array)
                .and_then(|a| a.get(slot as usize))
                .and_then(Value::as_object)
                .and_then(|o| json_text(o, "type"))
            {
                return Some(t);
            }
            if let Some(t) = COMFY_NODES
                .get(self.wf.node_type(id))
                .and_then(|s| s.outputs.get(slot as usize))
            {
                return Some(t.clone());
            }
        }
        None
    }

    fn resolve(&mut self, v: &Value) -> Result<Option<Value>, String> {
        let Some((id, slot)) = link_source(v) else {
            return Ok(Some(v.clone()));
        };
        if !self.wf.nodes.contains_key(&id) {
            return Ok(Some(v.clone()));
        }
        let key = (id.clone(), slot);
        if let Some(cached) = self.returned.get(&key) {
            return Ok(cached.clone());
        }
        if !self.processing.insert(key.clone()) {
            return Err("画布包含循环连接".to_string());
        }

        let ntype = self.wf.node_type(&id).to_string();
        let mode = self.mode(&id);
        let out: Option<Value> = if mode.as_deref() == Some("2") {
            None
        } else if mode.as_deref() == Some("4") || ntype == "Reroute" {
            let target = self.slot_type(&id, slot);
            let candidates: Vec<Map<String, Value>> = self
                .source
                .get(&id)
                .and_then(|o| o.get("inputs"))
                .and_then(Value::as_array)
                .map(|a| a.iter().filter_map(|x| x.as_object().cloned()).collect())
                .unwrap_or_default();
            let node_inputs = self.wf.node_inputs(&id);
            let field = candidates
                .iter()
                .find(|c| {
                    json_text(c, "type") == target
                        && json_text(c, "name")
                            .as_deref()
                            .is_some_and(|n| node_inputs.contains_key(n))
                })
                .or_else(|| (candidates.len() == 1).then(|| &candidates[0]));
            if let Some(fname) = field.and_then(|f| json_text(f, "name")) {
                if let Some(val) = node_inputs.get(&fname).cloned() {
                    self.resolve(&val)?
                } else {
                    None
                }
            } else {
                None
            }
        } else if ntype == "PrimitiveNode" {
            self.wf.node_inputs(&id).get("value").cloned()
        } else if let Some(def) = self.subgraphs.get(&ntype).cloned() {
            let mut sub_root = def.clone();
            if let Some(defs) = self
                .wf
                .original
                .as_ref()
                .and_then(|o| o.get("definitions"))
                .cloned()
            {
                sub_root.insert("definitions".to_string(), defs);
            }
            let nested = import_workflow_object(&sub_root, &Map::new())?;
            if !nested.issues.is_empty() {
                let joined = nested.issues.values().cloned().collect::<Vec<_>>().join(", ");
                return Err(format!("{id} 的子图需要 API 导出：{joined}"));
            }
            let names: Vec<String> = def
                .get("inputs")
                .and_then(Value::as_array)
                .map(|a| {
                    a.iter()
                        .filter_map(|x| x.as_object().and_then(|o| json_text(o, "name")))
                        .collect()
                })
                .unwrap_or_default();
            let in_id = def
                .get("inputNode")
                .and_then(Value::as_object)
                .and_then(|o| json_text(o, "id"))
                .unwrap_or_default();
            let out_id = def
                .get("outputNode")
                .and_then(Value::as_object)
                .and_then(|o| json_text(o, "id"))
                .unwrap_or_default();
            let parent_inputs = self.wf.node_inputs(&id).clone();
            let nested_exec = nested.execution_nodes()?;
            for (child_id, body) in nested_exec {
                let mut n = body.as_object().cloned().unwrap_or_default();
                let child_inputs = n
                    .get("inputs")
                    .and_then(Value::as_object)
                    .cloned()
                    .unwrap_or_default();
                let mut expanded_inputs = Map::new();
                for (k, val) in child_inputs {
                    if let Some(exp) = self.expand_subgraph_val(&id, &in_id, &names, &parent_inputs, &val)? {
                        expanded_inputs.insert(k, exp);
                    }
                }
                n.insert("inputs".to_string(), Value::Object(expanded_inputs));
                self.inlined.insert(format!("{id}:{child_id}"), Value::Object(n));
            }
            let edge = def
                .get("links")
                .and_then(Value::as_array)
                .and_then(|a| {
                    a.iter().filter_map(Value::as_object).find(|e| {
                        json_text(e, "target_id").as_deref() == Some(out_id.as_str())
                            && json_text(e, "target_slot").as_deref() == Some(&slot.to_string())
                    })
                })
                .cloned();
            if let Some(e) = edge {
                let orig_id = json_text(&e, "origin_id").unwrap_or_default();
                let orig_slot = e.get("origin_slot").and_then(Value::as_i64).unwrap_or(0);
                self.expand_subgraph_val(
                    &id,
                    &in_id,
                    &names,
                    &parent_inputs,
                    &connection_val(&orig_id, orig_slot),
                )?
            } else {
                None
            }
        } else {
            Some(v.clone())
        };

        self.processing.remove(&key);
        self.returned.insert(key, out.clone());
        Ok(out)
    }

    fn expand_subgraph_val(
        &mut self,
        sub_id: &str,
        in_id: &str,
        input_names: &[String],
        parent_inputs: &Map<String, Value>,
        x: &Value,
    ) -> Result<Option<Value>, String> {
        let Some((upstream, idx)) = link_source(x) else {
            return Ok(Some(x.clone()));
        };
        if upstream == in_id {
            if let Some(name) = (idx >= 0).then(|| input_names.get(idx as usize)).flatten() {
                if let Some(pv) = parent_inputs.get(name) {
                    return self.resolve(pv);
                }
            }
            Ok(None)
        } else {
            Ok(Some(connection_val(&format!("{sub_id}:{upstream}"), idx)))
        }
    }
}

pub(crate) fn build_execution_nodes(wf: &ComfyWorkflow) -> Result<Map<String, Value>, String> {
    let mut source = HashMap::new();
    let mut subgraphs = HashMap::new();
    if let Some(orig) = wf.original.as_ref() {
        if let Some(arr) = orig.get("nodes").and_then(Value::as_array) {
            for item in arr {
                if let Some(obj) = item.as_object() {
                    if let Some(id) = json_text(obj, "id") {
                        source.insert(id, obj.clone());
                    }
                }
            }
        }
        if let Some(arr) = orig
            .get("definitions")
            .and_then(Value::as_object)
            .and_then(|d| d.get("subgraphs"))
            .and_then(Value::as_array)
        {
            for item in arr {
                if let Some(obj) = item.as_object() {
                    if let Some(id) = json_text(obj, "id") {
                        subgraphs.insert(id, obj.clone());
                    }
                }
            }
        }
    }

    let mut ctx = ExecCtx {
        wf,
        source,
        subgraphs,
        inlined: Map::new(),
        returned: HashMap::new(),
        processing: HashSet::new(),
    };

    let mut result = Map::new();
    for (id, body) in &wf.nodes {
        let mode = ctx.mode(id);
        let ntype = wf.node_type(id);
        if matches!(mode.as_deref(), Some("2" | "4"))
            || matches!(ntype, "Reroute" | "PrimitiveNode")
        {
            continue;
        }
        if ctx.subgraphs.contains_key(ntype) {
            let _ = ctx.resolve(&connection_val(id, 0))?;
            continue;
        }
        let mut resolved_inputs = Map::new();
        for (k, v) in wf.node_inputs(id) {
            if let Some(rv) = ctx.resolve(&v)? {
                resolved_inputs.insert(k, rv);
            }
        }
        let mut node_obj = body.as_object().cloned().unwrap_or_default();
        node_obj.insert("inputs".to_string(), Value::Object(resolved_inputs));
        result.insert(id.clone(), Value::Object(node_obj));
    }
    for (k, v) in ctx.inlined {
        result.insert(k, v);
    }
    Ok(result)
}
