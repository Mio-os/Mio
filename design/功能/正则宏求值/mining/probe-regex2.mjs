// probe-regex2.mjs — 第二轮补测（一次性工具）：
// 第一轮（probe-regex.mjs → out/probe-regex.json）发现三例 Python 专有语法/旗标在 ST 编译失败
// 导致真值不可达（(?P< 命名组、x 旗标、空 findRegex 守卫），本轮以 JS 原生语法重测替换回调语义；
// 并针对本轮源码复读新发现的两组语义做活体取证（零手推）：
//
// A) utils.js:1388-1403 regexFromString 精确语义：
//    - :1391 解析式 `(\/?)(.+)\1([a-z]*)` /i —— 非锚定、`.` 不跨 \n：
//      无斜杠多行模式在第一换行截断（multiline_no_slash_truncates）、
//      斜杠式跨行畸变为「第一行去壳碎片」（multiline_slash_mangled）；
//    - :1394 旗标白名单 [gmixXsuUAJ] 无重复；不合格 → :1395 RegExp(input) **整串作字面模式（含斜杠）**
//      （flag_literal_fallback / dup_flag / uppercase_flag / v_flag）；
//    - x/X/U/A/J 过白名单但 JS 无此旗标 → new RegExp throw → undefined → 编译死（x_flag_dead）；
//    - u/d 为 JS 合法旗标 → 正常编译（u_flag / d_flag_numeric_ok）。
// B) engine.js:419-441 回调 args=[...arguments] 越界语义：
//    - $n 越界命中 offset（数字，0 falsy → ''；>0 → 数字字面插入）/ string（全文插入）/
//      groups 对象（'[object Object]'）（offset_quirk / zero_offset / string_quirk / groups_object_quirk）；
//    - 命名组引用取 args[args.length-1]（:428）——d 旗标时末位疑似 indices 而非 groups →
//      $<name> 恒 ''（named_with_d_flag 为判别用例，对照组 named_without_d_flag）；
//    - offset/groups 对象 + 非空 trimStrings → filterString 对非字符串调 replaceAll → TypeError
//      上抛（offset_with_trim_throws；:375 上游无 catch = ST 崩整条渲染链）。
// C) 第一轮遗留补测：
//    - trim_entry_macro_folded_v2（第一轮 '.' 不跨 \n 组值无换行 → 不具判别力；[\s\S]+ 版）；
//    - empty_text_skips_scripts（engine.js:393 !rawString 守卫）；
//    - JS 原生语法命名组 trim / 未参与（第一轮同名用例被 (?P< 编译死污染）。
//
// 用法：cd 本目录 && node probe-regex2.mjs（产物 out/probe-regex2.json；双跑一致自校验）
import { writeFileSync, mkdirSync } from 'node:fs';
import { chromium } from 'playwright-core';

const BASE_URL = 'http://127.0.0.1:8000';
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';

const sc = (find, replace, trim = []) => ({
    name: 's', find, replace, trim, placement: [], disabled: false,
});
const c = (id, input, find, replace, trim = []) => ({ id, input, scripts: [sc(find, replace, trim)] });

const CASES = [
    // C) 第一轮遗留补测
    c('trim_on_named_and_match_js', '  hi  ', '(?<g>.+)', '$<g>|{{match}}', [' ']),
    c('named_unparticipated_js', 'b', '(?<x>a)|(?<y>b)', '$<x>|$<y>'),
    c('named_participated_js', 'ab', '(?<x>a)|(?<y>b)', '$<x>|$<y>'),
    c('trim_entry_macro_folded_v2', 'a\nb', '([\\s\\S]+)', '[$1]', ['{{newline}}']),
    c('empty_text_skips_scripts', '', 'x*', '-'),
    c('dollar_zero_numeric', 'abc', '(b)', '$0!'),
    c('empty_find_regex_skipped', 'abc', '', 'X'),
    // A) regexFromString 语义
    c('x_flag_dead', 'a b', '/a b/x', 'Y'),
    c('py_named_syntax_dead', 'ab-ab', '(?P<w>\\w+)-(?P=w)', '<$<w>>'),
    c('multiline_no_slash_truncates', 'ab', 'a\nb', 'X'),
    c('multiline_slash_mangled', 'ab', '/a\nb/g', 'X'),
    c('flag_literal_fallback', 'x /b/iz y', '/b/iz', 'X'),
    c('dup_flag_literal_fallback', 'x /b/gg y', '/b/gg', 'X'),
    c('uppercase_flag_literal', 'x /b/I y', '/b/I', 'X'),
    c('v_flag_literal_fallback', 'x /b/v y', '/b/v', 'X'),
    c('u_flag_compiles', 'abc', '/b/u', 'X'),
    c('d_flag_numeric_ok', 'abc', '/(b)/d', '[$1]'),
    // B) 越界 args / d 旗标命名组
    c('named_with_d_flag', 'abc', '/(?<n>b)/d', '<$<n>>'),
    c('named_without_d_flag', 'abc', '/(?<n>b)/', '<$<n>>'),
    c('offset_quirk', 'abc', '/(b)/', '$2'),
    c('zero_offset_quirk', 'abc', '/(a)/', '$2'),
    c('string_quirk', 'abc', '/(b)/', '$3'),
    c('groups_object_quirk', 'abc', '/(?<n>b)/', '$4'),
    c('offset_with_trim_throws', 'abc', '/(b)/', '$2', ['z']),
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
    const { runRegexScript } = await import('./scripts/extensions/regex/engine.js');
    return inputs.map((c) => {
        try {
            let text = c.input;
            for (const s of c.scripts) {
                if (s.disabled) continue;
                text = runRegexScript({
                    regexName: s.name,
                    disabled: false,
                    findRegex: s.find,
                    replaceString: s.replace,
                    trimStrings: s.trim || [],
                    substituteRegex: 0,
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

const r1 = await run(CASES);
const r2 = await run(CASES);
await browser.close();

const mismatch = r1.filter((r, i) => JSON.stringify(r) !== JSON.stringify(r2[i]));
if (mismatch.length) {
    console.error('[probe2] 双跑不一致 — 不可用：', JSON.stringify(mismatch, null, 1));
    process.exit(1);
}
mkdirSync(new URL('./out', import.meta.url), { recursive: true });
writeFileSync(new URL('./out/probe-regex2.json', import.meta.url), JSON.stringify({ cases: r1 }, null, 1));
for (const r of r1) console.log(`${r.id} => [${r.output ?? 'ERR:' + r.error}]`);
console.log('\n[probe2] 双跑一致 ✓ · 已写 out/probe-regex2.json');
