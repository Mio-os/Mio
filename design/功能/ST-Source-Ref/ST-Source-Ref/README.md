# SillyTavern Source Reference

管线开发时的源码对照依据。两个来源，用途不同。

## 目录

| 目录 | 内容 | 说明 |
|---|---|---|
| `core/` | 19 个关键 JS | 逐个下载并核对过的，**直接查这里** |
| `repo-snapshot/` | 官方仓库快照（210 文件） | 可查周边文件，**部分快照，不完整** |

## core/ 文件对照表

> 文件名前缀是下载时加的，对应 ST 仓库真实路径：

| 本包文件名 | ST 仓库真实路径 | 关键内容 |
|---|---|---|
| `WI_world-info.js` | `public/scripts/world-info.js` | ⭐**核心** `world_info_position` 枚举、`getSortedEntries()` 四路合并、`checkWorldInfo()` 激活扫描、BUILDING PROMPT 分桶 |
| `openai.js` | `public/scripts/openai.js` | ⭐ `preparePromptsForChatCompletion()`、`squashSystemMessages()`、`formatWorldInfo()` |
| `script.js` | `public/script.js` | `setExtensionPrompt()`、`getCharacterCardFieldsLazy()`、`worldInfoDepth.forEach` 深度注入点 |
| `PromptManager.js` | `public/scripts/PromptManager.js` | Prompt 类、`injection_position`/`injection_depth`/`injection_order` |
| `variables.js` | `public/scripts/variables.js` | `getVariableMacros()`：setvar/getvar 的 regex 实现 |
| `macros.js` | `public/scripts/macros.js` | 宏系统入口 |
| `rx_engine.js` | `public/scripts/extensions/regex/engine.js` | 正则三级作用域 `getScriptsByType()`、`getRegexedString()` |
| `rx_index.js` | `public/scripts/extensions/regex/index.js` | 正则 UI / 斜杠命令 |
| `preset-manager.js` | `public/scripts/preset-manager.js` | 预设管理（instruct/context/sysprompt） |
| `authors-note.js` | `public/scripts/authors-note.js` | 作者注记 `2_floating_prompt` |
| `mem_index.js` | `public/scripts/extensions/memory/index.js` | 摘要 `1_memory` |
| `vec_index.js` | `public/scripts/extensions/vectors/index.js` | 向量 `3_vectors` / `4_vectors_data_bank` |
| `character-card-parser.js` | `src/character-card-parser.js` | PNG tEXt 块 `ccv3`/`chara` 读写 |
| `chars.js` | `src/endpoints/characters.js` | 导入路由分发、`importFromPng/Json/CharX/BYAF/Yaml` |
| `charx.js` | `src/charx.js` | CharX 解析 |
| `byaf.js` | `src/byaf.js` | BYAF 解析 |
| `utils.js` | `public/scripts/utils.js` | `extractDataFromPng()` 前端字节级解析 |
| `extensions.js` | `public/scripts/extensions.js` | chromadb 遗留兼容点 |
| `group-chats.js` | `public/scripts/group-chats.js` | 群聊多角色字段合并 |

## 查源码快捷命令

```bash
cd ST-Source-Ref/core

grep -n "world_info_position = {" -A 12 WI_world-info.js    # position 枚举
grep -n "sortFn" WI_world-info.js                            # 排序机制(unshift)
grep -n "has no keys defined\|entry.constant" WI_world-info.js  # 激活扫描
grep -n "worldInfoDepth" script.js                           # 深度注入
grep -n "squashSystemMessages" -A 35 openai.js               # squash
grep -n "setvar\|getvar" variables.js                        # 变量宏
grep -n "regex_placement\|getScriptsByType" rx_engine.js     # 正则作用域
```

## 注意

- `repo-snapshot/` 是**部分快照**，缺 `public/scripts/openai.js`、`script.js`、
  `PromptManager.js` 等 —— 这几个在 `core/` 里已补齐。
- 两目录文件版本可能不同步（下载时间不同），**以 `core/` 为准**。
