# SillyTavern 请求体组装管线（Python 复刻）

把 **角色卡 / 正则 / 世界书 / 预设** 四样挂载物，拼成 OpenAI Chat Completions 请求体。
行为对齐 SillyTavern 源码（见下方「源码依据」）。

## 快速开始

```bash
python3 运行.py
```

改 `配置.py` 即可，代码不用动。

## 目录

| 文件 | 作用 |
|---|---|
| `配置.py` | **唯一需要改的文件**：四样挂载物开关 |
| `运行.py` | 入口 |
| `loader.py` | 角色卡 6 格式加载（PNG/JSON/CharX/YAML/BYAF）+ 预设/世界书/正则 |
| `worldinfo.py` | 世界书：四路合并、排序、激活扫描、分桶、深度分组 |
| `regex_engine.py` | 正则：三级作用域（SCOPED/PRESET/GLOBAL） |
| `macro_engine.py` | 宏引擎：约 50 个 ST 宏 |
| `assembler.py` | 组装：预设展开 → 世界书注入 → 深度注入 → squash → 请求体 |
| `chat_history.json` | 聊天历史（独立文件） |

输出：`请求体.json` / `请求体_展开版.json` / `组装报告.json`

## 配置区四块

| 块 | 关键开关 |
|---|---|
| 角色卡（必需） | `path`、`require`（name/first_mes 硬校验）、`normalize_v2`、`override` |
| 正则（可选） | `from_card`、`from_preset`、`global.path`、`execute`、`execute_placements` |
| 世界书（可选） | `from_card`、`character_bound`、`global`、`chat`、`persona`、`strategy`、`tie_break`、`do_activation`、`inject_depth`、`position_overrides` |
| 预设（可选） | `enabled`、`path`、`group_id`（100000 单角色 / 100001 群聊）、`use_preset_sampling` |

## 源码依据

| 实现 | 源码位置 |
|---|---|
| position 枚举 0-7 | `public/scripts/world-info.js` `world_info_position` |
| 卡内嵌 position 判定 | `entry.extensions?.position ?? (entry.position === 'before_char' ? 0 : 1)` |
| 四路优先级 | `[...chatLore, ...personaLore, ...rest]` |
| 排序机制 | `.sort(sortFn)` 降序 + `unshift` 插队头 → 净效果 order 升序、同 order 数组逆序 |
| 激活扫描 | `checkWorldInfo`：`constant` 直激活；无 key 且非常驻 → 跳过；递归扫描 |
| 深度分组 | `script.js` `worldInfoDepth.forEach` → `setExtensionPrompt(IN_CHAT, depth)` |
| squash | `openai.js` `squashSystemMessages()`：`'\n'` 连接、excludeList、空 system 丢弃 |
| 变量宏 | `public/scripts/variables.js` `getVariableMacros()` |

## 已知非源码行为（实测反推）

`macro_engine.py` 里 `setvar` / `addvar` 的 **值做了 strip()**。
源码 `variables.js` 只有 `name.trim()`，value 未 trim。但不 trim 与实测输出差 2 个 `\n`。
若需严格源码行为，删掉这两处 `.strip()` 即可（代价：末尾多 2 个换行）。

## 验证状态

天书江湖录 TGv3.2 + 夏瑾 Pro 预设：参考请求 **9/9 条逐字节一致**。
