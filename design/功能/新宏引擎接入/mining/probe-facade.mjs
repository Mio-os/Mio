// probe-facade.mjs — 阶段 6 Gate A 取证探针（一次性）：
// 对活体 ST(127.0.0.1:8000) 以门面等价路径（buildFromRawEnv + MacroEngine.evaluate 单次调用，
// ST script.js:2922 substituteParams 新引擎路径）重放 Gate A 差异用例，零手推获取 ST 真值。
//
// 取证目标：
//  1) timediff 带 ISO offset 参数——ST moment 解析真值（我方 'Invalid date' 是否移植缺口）；
//  2) 内联参数首尾空白（' v '/'  Bob  '）——lexer WS 吸收是否 ST 行为；
//  3) raw 保留族（jailbreak/time_utc/reverse/roll/setvar::only/datetimeformat 裸/pick 裸）；
//  4) group 族（getGroupValue :190 groupOverride 短路）/mesExamples 格式化/original one-shot/trim。
//
// env 注入 = golden fixture 同值（name1 小明/name2 艾莉丝/groupOverride 冒险小队/character 九字段/
// model deepseek-chat/original 原始提示词）；ST env 无 messages/outlets/variables 字段（读全局态）→
// 时间值宏与 chat 数据宏不在本探针范围（D7/D9/R-10/R-21 已裁决 + engine golden 276 覆盖消费面）。
//
// 用法：node probe-facade.mjs   （产物 out/probe-facade.json；双跑一致性自校验，INFO 组豁免）
import { writeFileSync } from 'node:fs';
import { chromium } from 'playwright-core';

const BASE_URL = 'http://127.0.0.1:8000';
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';

// DET：双跑必须逐字节一致（非确定即不可用）
const DET_CASES = [
    '{{timediff::2026-09-11T10:00:00+08:00::2026-09-11T12:30:00+08:00}}',
    '{{timediff::2026-09-11T10:00:00::2026-09-11T10:00:30}}',
    '{{timediff::bad::worse}}',
    '{{timediff::2026-09-11T10:00:00+08:00::2026-09-11T10:00:00}}',
    '{{setvar::pf_name::  Bob  }}{{getvar::pf_name}}',
    '{{setglobalvar::pf_g:: v }}{{getglobalvar::pf_g}}',
    '{{pick}}',
    '{{pick::a,b,c}}',
    '{{jailbreak}}',
    '{{time_utc}}',
    '{{time_utc::0}}',
    '{{time_utc::abc}}',
    '{{time_utc::-3}}',
    '{{reverse}}',
    '{{roll}}',
    '{{setvar::only}}|{{getvar::only}}',
    '{{datetimeformat}}',
    '{{outlet}}',
    '{{group}}',
    '{{groupNotMuted}}',
    '{{notChar}}',
    '{{mesExamples}}',
    '{{original}}|{{original}}',
    'A {{trim}} B',
    'A\n\n{{trim}}\n\nB',
    '{{input}}',
    '{{unknownMacro}}',
];
// INFO：时间值/UA 形状取证，双跑豁免严格比对（记录两轮值人工核对）
const INFO_CASES = [
    '{{datetimeformat::}}',
    '{{datetimeformat::%Y年%m月%d日 %H:%M:%S}}',
    '{{datetimeformat::%A %B %d %Y %I:%M %p}}',
    '{{isMobile}}',
    '{{idle_duration}}',
];

const browser = await chromium.launch({ executablePath: CHROME, headless: true });
const context = await browser.newContext({ baseURL: BASE_URL });
const page = await context.newPage();
page.setDefaultTimeout(60_000);
await page.goto('/');
const userSelect = page.locator('#userList .userSelect').last();
if (await userSelect.count().catch(() => 0)) await userSelect.click();
await page.waitForURL('http://127.0.0.1:8000');
await page.waitForFunction('document.getElementById("preloader") === null', { timeout: 0 });

const run = async (cases) => page.evaluate(async (inputs) => {
    const { MacroEngine } = await import('./scripts/macros/engine/MacroEngine.js');
    const { MacroEnvBuilder } = await import('./scripts/macros/engine/MacroEnvBuilder.js');
    const { initRegisterMacros } = await import('./scripts/macros/macro-system.js');
    initRegisterMacros(); // 幂等：页面启动已注册，重复注册为同定义覆盖
    const buildEnv = (input) => {
        const env = MacroEnvBuilder.buildFromRawEnv({
            content: input,
            name1: '小明',
            name2: '艾莉丝',
            groupOverride: '冒险小队',
            original: '原始提示词',
        });
        Object.assign(env.character, {
            description: '艾莉丝的描述文本',
            personality: '勇敢、好奇',
            scenario: '废土探险',
            persona: '旅人设定',
            mesExamplesRaw: '<START>示例对话',
            charPrompt: '系统提示词',
            charInstruction: '越狱指令',
            creatorNotes: '作者备注',
            version: '1.2.3',
        });
        env.system.model = 'deepseek-chat';
        return env;
    };
    return inputs.map((input) => {
        try {
            return { input, output: MacroEngine.evaluate(input, buildEnv(input)) };
        } catch (e) {
            return { input, error: String(e && e.message || e).slice(0, 200) };
        }
    });
}, cases);

const det1 = await run(DET_CASES);
const det2 = await run(DET_CASES);
const info1 = await run(INFO_CASES);
const info2 = await run(INFO_CASES);
await browser.close();

const mismatch = det1.filter((r, i) => JSON.stringify(r) !== JSON.stringify(det2[i]));
if (mismatch.length) {
    console.error('[probe] DET 组双跑不一致 — 不可用：', JSON.stringify(mismatch, null, 1));
    process.exit(1);
}
const result = { det: det1, info: { run1: info1, run2: info2 } };
writeFileSync(new URL('./out/probe-facade.json', import.meta.url), JSON.stringify(result, null, 1));
for (const r of det1) console.log(`DET  [${r.input}] => [${r.output ?? 'ERR:' + r.error}]`);
for (const [i, r] of info1.entries()) console.log(`INFO [${r.input}] => [${r.output ?? 'ERR:' + r.error}] | run2=[${info2[i].output ?? 'ERR:' + info2[i].error}]`);
console.log('\n[probe] DET 双跑一致 ✓ · 已写 out/probe-facade.json');
