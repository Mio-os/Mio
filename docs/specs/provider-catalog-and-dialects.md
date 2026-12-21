> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：单源提供商词典 `provider_catalog.json`（846 行）结构、5 协议、11 方言预设、4 级合并与三端代码生成流程

# 提供商词典与协议方言规范（`provider_catalog.json`）

[docs/specs/provider_catalog.json](provider_catalog.json)（846 行，`schemaVersion = 1`）是全仓**唯一离线编译期提供商与模型能力单源真相**：
- **Rust 真核**：[provider_catalog.rs](../../core-rs/crates/mio-model/src/provider_catalog.rs) 编译期通过 `include_str!` 直接内嵌校验；
- **Android / Kotlin**：经代码生成器产出 [ProviderCatalogGenerated.kt](../../core/model/src/main/java/com/mine/mio/core/model/ProviderCatalogGenerated.kt)；
- **Desktop / TypeScript**：经代码生成器产出 [providerCatalog.generated.ts](../../desktop/src/api/generated/providerCatalog.generated.ts)。

---

## 一、`provider_catalog.json` 双段结构

### Section A：权威协议、预设、模板与官方渠道（强契约）
1. **`protocolMeta`（5 大原生协议）**：`OpenAI`（`/chat/completions`）、`OpenAIResponses`（`/responses`）、`Google`（`/models`）、`GeminiInteractions`（`/interactions`）、`Claude`（`/messages`）的默认基址、路径与默认预设 ID。
2. **`dialectPresets`（11 套官方方言预设）**：覆盖 `openai_chat_default`、`openai_chat_legacy_compat`、`openai_chat_modern`、`deepseek_chat`、`openai_responses_default`、`gemini_generate_default`、`gemini_interactions_ga`、`claude_2023_06` 等，统一声明 `maxTokensField`、`systemRoleMode`、`authStyle`、`thinkingWireMode`、`sendStreamOptions`、`serverStateMode`、`serverStateMaxAgeDays`、`transport` 等字段。
3. **`providerTemplates`（9 个快捷建商模板）**与 **`bootstrapSeeds`（4 个冷启种子：`p1` OpenAI / `p2` Claude / `p3` Google / `p4` DeepSeek）**。
4. **`officialVideoChannels` / `videoModelRules` / `nativeSearchRules`**：官方视频协议渠道与原生搜索路由规则。

### Section B：模型能力词典与嵌入规则（Day-0 安全默认）
- 查找顺序：**精确匹配 → 最长前缀匹配 → Day-0 未知新模型安全默认值**（确保未收录的 Day-0 新模型可直接使用，不写死阻断）；
- 涵盖上下文窗口、模态、思考能力与嵌入规则（如 NVIDIA / DashScope 非对称 `input_type` 参数）。

---

## 二、`DialectProfile` 4 级合并与 `$think` 模板

运行期 `DialectProfile::resolve(provider, model_capability)` 按以下优先级叠加，后端经 `validate_strict_dialect_patch_json`（`#[serde(deny_unknown_fields)]`）校验：

1. 协议内置默认基线（`protocolMeta`）
2. 所选 `dialectPresets[presetId].patch`
3. `Provider.protocolConfig` 增量补丁
4. `ModelInfo.capabilityConfig.dialect` 增量补丁

> 涉及自定义思考开关或扩展参数时，支持通过 `$think` 模板占位符把用户统一的思考档位映射为各家网关所需的具体 JSON 字段。

---

## 三、修改词典与三端代码生成步骤

每当新增官方模板、方言预设或模型能力规则时：
1. 只修改唯一单源 [docs/specs/provider_catalog.json](provider_catalog.json)（严禁手改 `*.generated.*` 文件）；
2. 运行生成器同步 Kotlin 与 TypeScript 产物并自校验 Rust 一致性：
   ```powershell
   python tools/codegen/generate_provider_catalog.py
   ```
3. 验证 Rust / Kotlin / Desktop 编译与测试通过（`cargo test -p mio-model`、`./gradlew :core:model:test`、`cd desktop; pnpm check`）。

> [!NOTE]
> 当前 `generate_provider_catalog.py` 尚未自动接入 `tools/check_docs_and_contracts.py` 或 `pre-commit`；改动 `provider_catalog.json` 后务必手动运行生成脚本确认无漂移。
