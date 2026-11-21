// probe-parse.mjs — 一次性取证探针（阶段 4 step 16）：
// 对活体 ST(127.0.0.1:8000) 调 MacroParser.parseDocument（document 规则入口，引擎真身路径；
// 区别于 e2e Error Cases 用的 test() macro 规则单入口），零手推获取 5 个输入的
// lexingErrors/parserErrors/CST 投影。双跑一致性自校验。
//
// 目标输入：'{{}}' / '{{' / '{{§%€blah}}'（MacroParserErrorTest 三例）
// 对照输入：'Test {{§§ hehe'（engine golden 零警告）/ 'Test {{ hehe'（engine golden 1 警告）
//
// 用法：node probe-parse.mjs   （产物打印到 stdout；out/probe-parse.json）
import { writeFileSync } from 'node:fs';
import { chromium } from 'playwright-core';

const BASE_URL = 'http://127.0.0.1:8000';
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';

const INPUTS = ['{{}}', '{{', '{{§%€blah}}', 'Test {{§§ hehe', 'Test {{ hehe'];

const browser = await chromium.launch({ executablePath: CHROME, headless: true });
const context = await browser.newContext({ baseURL: BASE_URL });
const page = await context.newPage();
page.setDefaultTimeout(60_000);
await page.goto('/');
const userSelect = page.locator('#userList .userSelect').last();
if (await userSelect.count().catch(() => 0)) await userSelect.click();
await page.waitForURL('http://127.0.0.1:8000');
await page.waitForFunction('document.getElementById("preloader") === null', { timeout: 0 });

const run = async () => page.evaluate(async (inputs) => {
    const { MacroParser } = await import('./scripts/macros/engine/MacroParser.js');
    const project = (x) => {
        if (x === null || x === undefined) return x;
        if (x.tokenType) return { tok: x.tokenType.name, image: x.image };
        if (x.name && x.children) {
            const out = { rule: x.name };
            for (const [k, v] of Object.entries(x.children)) out[k] = v.map(project);
            return out;
        }
        return String(x);
    };
    return inputs.map((input) => {
        const r = MacroParser.parseDocument(input);
        return {
            input,
            lexingErrorCount: r.lexingErrors.length,
            parserErrorCount: r.parserErrors.length,
            parserErrorMessages: r.parserErrors.map((e) => String(e.message).slice(0, 250)),
            cst: project(r.cst),
        };
    });
}, INPUTS);

const r1 = await run();
const r2 = await run();
await browser.close();

const s1 = JSON.stringify(r1);
if (s1 !== JSON.stringify(r2)) {
    console.error('[probe] 双跑不一致 — 非确定性，结果不可用');
    process.exit(1);
}
writeFileSync(new URL('./out/probe-parse.json', import.meta.url), JSON.stringify(r1, null, 1));
console.log(s1);
console.log('\n[probe] 双跑一致 ✓ · 已写 out/probe-parse.json');
