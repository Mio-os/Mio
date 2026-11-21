# 管线推算用例库（design/testcases/pipeline/）

**用途**：不出包推算「我们的 KT 源码在应用里会产出什么请求内容」。材料用
**SillyTavern 原生导出文件**（角色卡 PNG/JSON、预设 JSON、lorebook JSON、正则 JSON），
经应用同款导入 mapper + 同款接线语义跑 `PromptBuilder` 十三步全链，产出扁平化
messages / 采样 / 未替换宏 / 展开轨迹，供与真实 ST 或应用抓包（netcapture 导出的
请求体）逐条 diff。

## 运行

```bash
./gradlew :core:domain:derive                 # 跑本目录全部 *.case.json
./gradlew :core:domain:derive -PderiveDir=D:\某处\用例目录   # 换目录
```

- 报告打印到控制台，同时写 `<用例目录>/out/<用例名>.txt`（out/ 为运行产物，不进 FILETREE）。
- 只编译 core:domain（纯 JVM 模块），**不构建 APK**。
- 常规 `:core:domain:test` 也会顺带跑本目录（无断言，不影响其他测试）。

## 用例 = 一个 `*.case.json` 清单

用例 id = 文件名去掉 `.case.json`；清单引用**同目录**的材料文件。

| 键 | 类型 | 缺省 | 说明 |
|---|---|---|---|
| `card` | string | 无（全空卡） | 角色卡文件名（`.png` / `.json`，走应用同款 CharacterCardJsonParser：PNG tEXt/zTXt/iTXt、V1/V2/V3、内嵌书与内嵌正则随卡带出） |
| `preset` | string | 回落默认预设 | ST 预设导出 JSON（StPresetMapper，group 默认 100001，缺该组回落第一组） |
| `presetGroupId` | int | 100001 | 预设 prompt_order 组选择 |
| `useDefaultPreset` | bool | true | 无 `preset` 文件时是否回落默认预设（DefaultPresetFactory）——⚠ **跑手自留兜底，非应用行为**：应用自 2026-09-23 起未绑定预设走简单路线（`PromptBuilder.buildSimple`，零注入、不在 ST 对拍面），故本跑手报告不对应「未绑定助手的应用行为」；false = 显式走 build() 的裸卡回退路径 |
| `globalBooks` | string[] | [] | 全局世界书文件（ST lorebook JSON，StLorebookMapper） |
| `globalRegex` | string[] | [] | 全局正则文件（`{regex_scripts:[…]}` / `{regexes:[…]}` / 单脚本对象，StRegexMapper.mapMany） |
| `useCardBook` | bool | true | 卡内嵌书是否作 character 桶（= 应用「助手私有书」位） |
| `useCardRegex` | bool | true | 卡内嵌正则是否进组装序第一级（= 应用「助手私有」位） |
| `usePresetRegex` | bool | true | 预设内置正则是否进组装序第二级 |
| `history` | 对象[] | [] | 历史消息 `{role, content, fromCard?}`；`fromCard=true` 且 content 空 → 回落卡 first_mes |
| `userInput` | string | 无 | 本轮用户输入（作末条 user 历史行进管线，`{{input}}` 取它——同应用接线） |
| `userName` / `persona` / `model` | string | User / "" / "" | 宏接线（`{{user}}` / `{{persona}}` / `{{model}}`） |
| `config` | 对象 | 生产语义 | PipelineConfig 覆盖段，键同 golden fixture（cardRequire / cardOverride / regexExecute / regexPlacements / wiStrategy / wiTieBreak / squashSystem / dropEmpty / manualTemperature …全可选） |

**config 缺省 = 应用生产语义**（ChatPromptAssembler 同款）：`cardRequire=["name"]`、
`regexExecute=true`、`regexPlacements=[1,2,5]`（USER_INPUT+AI_OUTPUT+WORLD_INFO）、其余取
PipelineConfig 默认。正则组装序 = 卡内嵌 → 预设内置 → 全局（同应用三级）。

正则调度为 **ST 语义按消息类型路由**（core:domain `PipelineRegexRouting`，真实抓包
`st_req.txt` 逐字节实证；Python 参照的「全消息无差别正则」是参照失真）：

- USER_INPUT(1) 脚本只跑 user 聊天行、AI_OUTPUT(2) 只跑 assistant 聊天行、
  WORLD_INFO(5) 只跑世界书条目；预设系统块 / 扩展提示词 / WIDepth / prefill **零聊天正则**
  （哪怕 role=user 的系统块也不吃——ST `[互动开始]` 实证干净）；
- 深度从最新聊天消息往回数 = 1（minDepth/maxDepth 闭区间，包裹最新指示 maxDepth=1 只包最新条）；
- ephemerality 四象限（prompt 语境）：`markdownOnly && !promptOnly` 纯显示皮肤跳过
  （卡内嵌 UI 正则不进 prompt，正文保留原始系统面板）；两者皆真（八股抹除）照跑；
- `/g` 旗标 = 替换全部匹配（JS 语义）；无 g 只换第一个。

## 产出报告怎么读

- `── 消息 ──`：每条 `[i] role=… slot=… chars=…`，正文夹在 `<<<` / `>>>` 围栏间，
  `chars` 是精确字符数（围栏会补一个显示用换行，以 chars 为准）。
- `── 采样 ──`：10 键，null = 该键不进请求体。
- `── messages JSON ──`：OpenAI 形态的 role/content 数组，方便与抓包导出的请求体
  `messages` 直接对位；**最终请求体键名/方言（Claude/Gemini 转换）由网络层负责**，
  不在本推算范围。

## 已知非确定性 / 边界

- `{{time}}` `{{date}}` `{{roll}}` `{{random}}` 等宏按**运行时刻**取值（与应用一致，不钉死）；
  与抓包 diff 时这几个值不同属正常。
- 正则脚本 id 由 StRegexMapper 随机分配（与应用导入一致），不影响产出内容。
- 材料文件缺 BOM 剥离已处理；清单/材料解析失败会渲染成「推算失败」报告而非崩任务。

## 示例

`sample.case.json`：示例卡（V2 JSON）+ 示例全局书（一条常驻）+ 示例正则
（USER_INPUT 去「呢」）+ 一条历史 + 本轮输入；无预设文件 → 回落应用默认预设
（DefaultPresetFactory）。可直接照抄改成真实测试题。
