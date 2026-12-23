# 提供商词典与协议方言规范（`provider_catalog.json`）

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：`provider_catalog.json` 结构、5 类模型协议、方言预设合并优先级与代码生成步骤

[docs/specs/provider_catalog.json](provider_catalog.json) 是提供商预设与离线模型能力词典的唯一定义源：
- **Rust**：[provider_catalog.rs](../../core-rs/crates/mio-model/src/provider_catalog.rs) 在编译期通过 `include_str!` 内嵌并做反序列化校验；
- **Android / Kotlin**：生成 [ProviderCatalogGenerated.kt](../../core/model/src/main/java/com/mine/mio/core/model/ProviderCatalogGenerated.kt)；
- **Desktop / TypeScript**：生成 [providerCatalog.generated.ts](../../desktop/src/api/generated/providerCatalog.generated.ts)。

---

## 1. 词典结构

### 第一部分：协议基线、方言预设与渠道模板
1. **`protocolMeta`**：声明 `OpenAI`（`/chat/completions`）、`OpenAIResponses`（`/responses`）、`Google`（`/models`）、`GeminiInteractions`（`/interactions`）、`Claude`（`/messages`）五类原生协议的默认地址、路径与默认方言预设。
2. **`dialectPresets`**：预置各主流兼容网关（如标准 OpenAI、旧版兼容网关、DeepSeek、Responses、Gemini、Claude 等）的差异字段，包括 `maxTokensField`、`systemRoleMode`、`authStyle`、`thinkingWireMode`、`sendStreamOptions`、`serverStateMode`、`transport` 等。
3. **`providerTemplates` 与 `bootstrapSeeds`**：新建服务商快捷模板，以及空库首次启动默认写入的 4 个基础服务商（OpenAI / Claude / Google / DeepSeek）。
4. **`officialVideoChannels` / `videoModelRules` / `nativeSearchRules`**：视频生成渠道协议分流与模型原生联网搜索匹配规则。

### 第二部分：模型能力匹配与新模型兜底
- 匹配顺序：**精确模型 ID → 最长前缀匹配 → 未知新模型安全默认值**。未收录的 Day-0 新模型可直接调用，不会因不在词典中而被拦截。
- 覆盖默认上下文窗口、多模态输入支持、思考档位模式与 Embedding 非对称 `input_type` 规则。

---

## 2. `DialectProfile` 四级合并顺序

运行期 `DialectProfile::resolve(provider, model_capability)` 从低到高按四层覆盖合并（所有 JSON 补丁经 `#[serde(deny_unknown_fields)]` 严格校验）：

1. 协议默认基线（`protocolMeta`）
2. 所选方言预设（`dialectPresets[presetId].patch`）
3. 服务商级 `Provider.protocolConfig` 覆写
4. 模型级 `ModelInfo.capabilityConfig.dialect` 覆写

自定义扩展请求体支持使用 `$think` 占位符，将界面统一的思考档位映射为特定网关所需的参数格式。

---

## 3. 修改与生成步骤

1. 编辑 [docs/specs/provider_catalog.json](provider_catalog.json)（不要直接手改 `*.generated.*` 产物）；
2. 运行代码生成脚本同步 Kotlin 与 TypeScript 文件：
   ```powershell
   python tools/codegen/generate_provider_catalog.py
   ```
3. 验证三端编译与单测：`cd core-rs; cargo test -p mio-model`、`./gradlew :core:model:test`、`cd desktop; pnpm check`。
