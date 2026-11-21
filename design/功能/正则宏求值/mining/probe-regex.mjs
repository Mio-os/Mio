// probe-regex.mjs — 「正则宏求值」包取证探针（一次性工具，不进 APK）：
// 对活体 ST(127.0.0.1:8000) 直接调 extensions/regex/engine.js 的 runRegexScript，
// 零手推获取替换回调语义真值（ST-wins 重录 Python golden 分歧用例 + 新增宏求值用例）。
//
// 取证目标（ST 坐标 = engine.js）：
//  1) :419-445 替换回调单遍语义 —— 未参与组 $n/$<name> → ''（:433-435，Python 参照保留占位符 = 失真）、
//     $10 整体解析（:422 `\$(\d+)` 贪婪，Python '$1'+'0' 拆散 = 失真）、无级联（回调产物不回扫）、
//     {{match}}→$0（:421，gi 大小写不敏感）且 $0 同过 filterString（:438 → trim 作用于 {{match}}）；
//  2) :438+:457-464 filterString —— 命名组与数字组值一律 trimStrings 删除，条目先过
//     substituteParams（:460，宏折算）；
//  3) :444 —— 每 match 替换串拼装完成后整体 substituteParams（宏求值，仅环境无关宏入 golden：
//     {{newline}}/{{reverse::…}}/{{nope}} raw 保留；{{char}}/{{user}} 环境依赖不收）。
//
// 两组用例：
//  A) GOLDEN 重放 = regex_golden.json 全部 33 例（过滤语义与 RegexEngine.run 一致后串行跑），
//     产物含 pythonOutput vs stOutput 比对 → 分歧清单即重录名单；
//  B) EXTRA = ST 语义补测（大小写 {{MATCH}}/$0 trim/$10 十组/替换串宏/trim 条目宏/$& 字面/组值含 $）。
//
// 双跑一致性自校验（DET）：全部用例两轮逐字节一致才可用。
// 用法：cd 本目录 && node probe-regex.mjs   （产物 out/probe-regex.json）
// 依赖：借用 ../../新宏引擎接入/mining/node_modules 的 playwright-core：
//   NODE_PATH=... node probe-regex.mjs（Windows：set NODE_PATH 后运行，见 README 注记）
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { chromium } from 'playwright-core';

const BASE_URL = 'http://127.0.0.1:8000';
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const GOLDEN = 'D:/Mine/MineChat/core/domain/src/test/resources/regex/regex_golden.json';

const golden = JSON.parse(readFileSync(GOLDEN, 'utf8'));

// B 组：ST 语义补测（norm 形状：name/find/replace/trim/placement/disabled）
const EXTRA_CASES = [
    { id: 'match_placeholder_uppercase', input: 'abc',
      scripts: [{ name: 's', find: 'b', replace: '<{{MATCH}}>', trim: [], placement: [], disabled: false }] },
    { id: 'match_zero_gets_trimmed', input: 'abc',
      scripts: [{ name: 's', find: 'b', replace: '[{{match}}]', trim: ['b'], placement: [], disabled: false }] },
    { id: 'dollar10_with_ten_groups', input: 'abcdefghijkl',
      scripts: [{ name: 's', find: '(a)(b)(c)(d)(e)(f)(g)(h)(i)(j)', replace: '$10', trim: [], placement: [], disabled: false }] },
    { id: 'replacement_macro_newline', input: 'x',
      scripts: [{ name: 's', find: 'x', replace: 'a{{newline}}b', trim: [], placement: [], disabled: false }] },
    { id: 'replacement_macro_reverse', input: 'x',
      scripts: [{ name: 's', find: 'x', replace: '{{reverse::abc}}', trim: [], placement: [], disabled: false }] },
    { id: 'trim_entry_macro_folded', input: 'a\nb',
      scripts: [{ name: 's', find: '(.+)', replace: '[$1]', trim: ['{{newline}}'], placement: [], disabled: false }] },
    { id: 'unknown_macro_in_replacement_stays_raw', input: 'x',
      scripts: [{ name: 's', find: 'x', replace: '<{{noSuchMacro}}>', trim: [], placement: [], disabled: false }] },
    { id: 'dollar_ampersand_stays_literal', input: 'x',
      scripts: [{ name: 's', find: 'x', replace: '$&', trim: [], placement: [], disabled: false }] },
    { id: 'group_value_with_dollar_literal', input: 'a$b',
      scripts: [{ name: 's', find: '(a\\$b)', replace: '<$1>', trim: [], placement: [], disabled: false }] },
    { id: 'named_group_trimmed_st', input: '  hi  ',
      scripts: [{ name: 's', find: '(?<g>.+)', replace: '[$<g>]', trim: [' '], placement: [], disabled: false }] },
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

// 与 RegexEngine.run 相同的过滤（disabled / placements 交集 / onlyNames），串行应用；
// ST 真值只针对「替换语义」，过滤层非本次改动面（golden 已锁定）。
const run = async (cases) => page.evaluate(async (inputs) => {
    const { runRegexScript } = await import('./scripts/extensions/regex/engine.js');
    return inputs.map((c) => {
        try {
            let text = c.input;
            for (const s of c.scripts) {
                if (s.disabled) continue;
                if (c.placements && c.placements.length &&
                    !(s.placement || []).some((p) => c.placements.includes(p))) continue;
                if (c.onlyNames && c.onlyNames.length && !c.onlyNames.includes(s.name)) continue;
                text = runRegexScript({
                    regexName: s.name,
                    disabled: false,
                    findRegex: s.find,
                    replaceString: s.replace,
                    trimStrings: s.trim || [],
                    substituteRegex: 0, // NONE：findRegex 字面（三态升级 = 另行任务，裁决 B）
                    markdownOnly: false,
                    promptOnly: false,
                    runOnEdit: false,
                    minDepth: null,
                    maxDepth: null,
                }, text);
            }
            return { id: c.id, output: text };
        } catch (e) {
            return { id: c.id, error: String((e && e.message) || e).slice(0, 300) };
        }
    });
}, cases);

const goldenCases = golden.cases.map((c) => ({
    id: c.id, input: c.input, scripts: c.scripts,
    placements: c.placements, onlyNames: c.onlyNames,
}));

const g1 = await run(goldenCases);
const g2 = await run(goldenCases);
const x1 = await run(EXTRA_CASES);
const x2 = await run(EXTRA_CASES);
await browser.close();

const mismatch = g1.filter((r, i) => JSON.stringify(r) !== JSON.stringify(g2[i]))
    .concat(x1.filter((r, i) => JSON.stringify(r) !== JSON.stringify(x2[i])));
if (mismatch.length) {
    console.error('[probe] 双跑不一致 — 不可用：', JSON.stringify(mismatch, null, 1));
    process.exit(1);
}

// A 组与 Python golden 输出比对 → 分歧清单（重录名单）
const diverged = [];
for (const [i, r] of g1.entries()) {
    const py = golden.cases[i].output;
    if (r.error !== undefined) {
        diverged.push({ id: r.id, python: py, st: 'ERR:' + r.error });
    } else if (r.output !== py) {
        diverged.push({ id: r.id, python: py, st: r.output });
    }
}

mkdirSync(new URL('./out', import.meta.url), { recursive: true });
writeFileSync(new URL('./out/probe-regex.json', import.meta.url),
    JSON.stringify({ golden: g1, extra: x1, diverged }, null, 1));

console.log('=== A 组：golden 33 例重放 ===');
for (const d of diverged) console.log(`DIVERGE ${d.id}: python=[${d.python}] st=[${d.st}]`);
console.log(`(一致 ${g1.length - diverged.length}/${g1.length}，分歧 ${diverged.length})`);
console.log('\n=== B 组：ST 语义补测 ===');
for (const r of x1) console.log(`${r.id} => [${r.output ?? 'ERR:' + r.error}]`);
console.log('\n[probe] 双跑一致 ✓ · 已写 out/probe-regex.json');
