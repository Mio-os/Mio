// Phase 0 harvester runner — 用 playwright-core 驱动系统 Chrome,对活体 ST(127.0.0.1:8000)
// 重放 ST 官方 e2e 宏用例,记录真实引擎输出为 golden。零手推。
//
// 用法:
//   node harvest.mjs --smoke              # 3 个已知用例冒烟(方案 §5),打印结果
//   node harvest.mjs                      # 全量收割(Lexer + Engine,双跑判确定性)
//   node harvest.mjs --file=engine        # 只跑 MacroEngine.e2e.js(或 --file=lexer)
//   node harvest.mjs --only=<子串>        # 按 suite+name 子串过滤
//   node harvest.mjs --limit=N            # 只跑前 N 个
//   node harvest.mjs --conc=3             # 并发数(默认 3;官方 CI 为 workers=4)
//
// 前置:ST 服务已在 http://127.0.0.1:8000 运行(D:\Mine\st-harvest,勿动参考克隆)。
// 产物:mining/out/{macro_engine_golden.json, macro_lexer_golden.json,
//        macro_relational_cases.md, raw-records.json, summary.json, progress.jsonl}
import { registerHooks } from 'node:module';
import { existsSync, mkdirSync, writeFileSync, appendFileSync, rmSync } from 'node:fs';
import { chromium } from 'playwright-core';

const ST_TESTS = 'file:///D:/Mine/SillyTavern/tests/frontend/'; // 只读参考克隆
const BASE_URL = 'http://127.0.0.1:8000';
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const OUT = new URL('./out/', import.meta.url);
const PER_TEST_TIMEOUT = 90_000;

const args = Object.fromEntries(process.argv.slice(2).map(a => {
    const m = a.match(/^--([^=]+)(?:=(.*))?$/);
    return m ? [m[1], m[2] ?? 'true'] : [a, 'true'];
}));

// ---------- 1. 重定向 '@playwright/test' → 替身;'frontent-test-utils.js' → 登录管道适配版 ----------
// 单用户自动登录环境下 #userList 不渲染,官方 awaitST 的无条件点击会 60s 超时;
// 适配版仅在列表存在时点击(宏语义零改动,详见 mining/frontent-test-utils.js 头注)。
registerHooks({
    resolve(specifier, context, nextResolve) {
        if (specifier === '@playwright/test') {
            return { url: new URL('./pw-stub.js', import.meta.url).href, format: 'module', shortCircuit: true };
        }
        const resolved = nextResolve(specifier, context);
        if (resolved.url?.endsWith('SillyTavern/tests/frontend/frontent-test-utils.js')) {
            return { url: new URL('./frontent-test-utils.js', import.meta.url).href, format: 'module', shortCircuit: true };
        }
        return resolved;
    },
});
const stub = await import('./pw-stub.js');

// ---------- 2. import 官方 e2e 文件(只读),收测试树并展平 ----------
function flatten(root, file) {
    const out = [];
    const walk = (node, suitePath, hooks) => {
        if (node.beforeAll.length || node.afterAll.length || node.afterEach.length) {
            throw new Error(`[harvest] ${file} 出现 beforeAll/afterAll/afterEach — 侦察结论失效`);
        }
        const path = node.name === '(root)' ? suitePath : [...suitePath, node.name];
        const nodeHooks = [...hooks, ...node.beforeEach];
        for (const t of node.tests) out.push({ file, suite: path.join(' > '), name: t.name, fn: t.fn, hooks: nodeHooks });
        for (const s of node.suites) walk(s, path, nodeHooks);
    };
    walk(root, [], []);
    return out;
}

const files = args.file ? [args.file] : ['lexer', 'engine'];
let tests = [];
for (const f of files) {
    const key = f === 'lexer' ? 'MacroLexer' : 'MacroEngine';
    await import(ST_TESTS + key + '.e2e.js');
    tests.push(...flatten(stub.takeTree(), f));
}
const imported = {};
for (const t of tests) imported[t.file] = (imported[t.file] ?? 0) + 1;

if (args.smoke) {
    const wanted = [
        'should handle macro only',                             // lexer: {{user}}
        'should evaluate a simple macro without arguments',     // engine: {{newline}}
        'should return true when local variable exists',        // engine+vars: {{hasvar}}
    ];
    tests = tests.filter(t => wanted.includes(t.name));
}
if (args.only) tests = tests.filter(t => `${t.suite} ${t.name}`.includes(args.only));
if (args.limit) tests = tests.slice(0, Number(args.limit));
if (!tests.length) {
    console.error('[harvest] 没有匹配的测试');
    process.exit(1);
}
console.log(`[harvest] 导入: ${JSON.stringify(imported)} · 本轮执行 ${tests.length} 个 × 2 跑`);

// ---------- 3. 浏览器 ----------
if (!existsSync(CHROME)) {
    console.error(`[harvest] 找不到 Chrome: ${CHROME}`);
    process.exit(1);
}

function withTimeout(promise, ms) {
    return Promise.race([
        promise,
        new Promise((_, rej) => setTimeout(() => rej(new Error(`[harvest] 单测超时 ${ms}ms`)), ms).unref()),
    ]);
}

/** 代理 page:拦截 evaluate 记录(参数=输入,返回=真实输出),其余原样转发 */
function wrapPage(page, rec) {
    return new Proxy(page, {
        get(target, prop) {
            if (prop === 'evaluate') {
                return async (fn, arg) => {
                    const result = await target.evaluate(fn, arg);
                    rec.evals.push({
                        arg: structuredClone(arg === undefined ? null : arg),
                        result: structuredClone(result === undefined ? null : result),
                    });
                    return result;
                };
            }
            const v = Reflect.get(target, prop, target);
            return typeof v === 'function' ? v.bind(target) : v;
        },
    });
}

const browser = await chromium.launch({ executablePath: CHROME, headless: true });

/** 单跑:全新 context(playwright 官方隔离语义,每测一个新 context)+ 执行 hooks+test */
async function runOnce(t) {
    const context = await browser.newContext({ baseURL: BASE_URL });
    const rec = { evals: [], console: [], asserts: [], error: null };
    const page = wrapPage(await context.newPage(), rec);
    page.setDefaultTimeout(60_000);
    page.on('console', m => {
        const txt = m.text();
        if (txt.includes('[Macro]')) rec.console.push(txt);
    });
    const fixture = { page, context, browser };
    try {
        await stub.als.run({ asserts: rec.asserts }, () => withTimeout((async () => {
            for (const h of t.hooks) await h(fixture);
            await t.fn(fixture);
        })(), PER_TEST_TIMEOUT));
    } catch (e) {
        rec.error = String(e?.message ?? e).slice(0, 600);
    } finally {
        await context.close().catch(() => {});
    }
    return rec;
}

// ---------- 4. 执行(小并发池) ----------
mkdirSync(OUT, { recursive: true });
rmSync(new URL('./progress.jsonl', OUT), { force: true });

async function pool(items, conc, worker) {
    let idx = 0;
    await Promise.all(Array.from({ length: Math.max(1, conc) }, async () => {
        while (idx < items.length) {
            const i = idx++;
            await worker(items[i], i);
        }
    }));
}

const results = new Array(tests.length);
let done = 0;
const t0 = Date.now();
await pool(tests, Number(args.conc ?? 3), async (t, i) => {
    const r1 = await runOnce(t);
    const r2 = await runOnce(t);
    const cls = classify(t, r1, r2);
    results[i] = { test: { file: t.file, suite: t.suite, name: t.name }, r1, r2, cls };
    appendFileSync(new URL('./progress.jsonl', OUT), JSON.stringify({
        file: t.file, suite: t.suite, name: t.name, bucket: cls.bucket, reason: cls.reason ?? null,
    }) + '\n');
    const secs = ((Date.now() - t0) / 1000).toFixed(0);
    console.log(`[${++done}/${tests.length} ${secs}s] ${cls.bucket.padEnd(15)} ${t.file} | ${t.suite} | ${t.name}${cls.reason ? ' — ' + cls.reason.slice(0, 90) : ''}`);
});
await browser.close();

// ---------- 5. 分类 ----------
function sig(r) {
    return JSON.stringify({
        evals: r.evals.map(e => ({ arg: e.arg, result: pruneResult(e.result) })),
        asserts: r.asserts.map(a => ({ m: a.matcher, n: a.negated, a: a.actual, e: a.expected })),
    });
}
function pruneResult(result) {
    // lexer 原始 token 结果冗长(含 tokenType 全对象),签名比较只留形状
    if (result && typeof result === 'object' && Array.isArray(result.tokens)) {
        return { tokenCount: result.tokens.length, errorCount: result.errors?.length ?? 0 };
    }
    return result;
}

function classify(t, r1, r2) {
    const failed = [...r1.asserts, ...r2.asserts].filter(a => !a.pass);
    if (failed.length) return { bucket: 'assert-fail', reason: `${failed[0].matcher} 失败: actual=${JSON.stringify(failed[0].actual)?.slice(0, 120)}` };
    if (r1.error || r2.error) return { bucket: 'error', reason: r1.error ?? r2.error };
    if (!r1.asserts.length) return { bucket: 'no-asserts', reason: '未记录到任何断言' };
    if (sig(r1) !== sig(r2)) return { bucket: 'nondeterministic', reason: 'run1 ≠ run2(时间/随机依赖)' };
    if (r1.evals.length !== 1) return { bucket: 'relational', reason: `${r1.evals.length} 次 evaluate — 有状态多步序列,手工移植` };
    if (t.file === 'engine') {
        const arg = r1.evals[0].arg;
        const shapeOk = typeof arg === 'string' || (arg && typeof arg === 'object' && typeof arg.input === 'string');
        if (!shapeOk) return { bucket: 'relational', reason: '内联 page.evaluate(直接操纵 ST 上下文),按源码手工移植' };
        if (typeof r1.evals[0].result !== 'string') return { bucket: 'relational', reason: 'evaluate 结果非字符串' };
    }
    return { bucket: 'golden' };
}

// ---------- 6. golden 构建 ----------
function engineGolden(res) {
    const { test: t, r1 } = res;
    const ev = r1.evals[0];
    const entry = { suite: t.suite, name: t.name };
    if (typeof ev.arg === 'string') {
        entry.input = ev.arg;
    } else {
        entry.input = ev.arg.input;
        if (ev.arg.variables) entry.vars = ev.arg.variables;
    }
    entry.expected = ev.result;
    const warnings = r1.console.filter(c => c.includes('[Macro] Warning:'));
    const errLogs = r1.console.filter(c => c.includes('[Macro] Error:'));
    if (warnings.length) entry.warnings = warnings;
    if (errLogs.length) entry.errors = errLogs;
    return entry;
}

function lexerGolden(res) {
    const { test: t, r1 } = res;
    const entry = { suite: t.suite, name: t.name, input: r1.evals[0].arg };
    const isTokenArray = a => Array.isArray(a.actual)
        && a.actual.every(x => x && typeof x === 'object' && typeof x.type === 'string' && typeof x.text === 'string');
    // 官方错误用例先断言 errors(toMatchObject)再断言 tokens;空 errors 数组 [] 会空洞满足
    // token 形状谓词 —— tokens 断言必须排除 errors 断言本身(修复:4 个零错误用例曾误收 [])。
    const errIdx = r1.asserts.findIndex(a => a.matcher === 'toMatchObject');
    const errorsAssert = errIdx >= 0 ? r1.asserts[errIdx] : undefined;
    const tokensAssert = r1.asserts.find((a, i) => i !== errIdx && isTokenArray(a));
    if (tokensAssert) entry.tokens = tokensAssert.actual;
    if (errorsAssert && Array.isArray(errorsAssert.actual)) entry.errors = errorsAssert.actual;
    return entry;
}

// ---------- 7. 产物 ----------
const goldens = results.filter(r => r.cls.bucket === 'golden');
const engineGoldenCases = goldens.filter(r => r.test.file === 'engine').map(engineGolden);
const lexerGoldenCases = goldens.filter(r => r.test.file === 'lexer').map(lexerGolden);
const nonGolden = results.filter(r => r.cls.bucket !== 'golden');

const fmtv = v => {
    const s = typeof v === 'string' ? v : JSON.stringify(v);
    return s === undefined ? String(v) : s;
};
const inline = s => '`' + String(s).replaceAll('`', '\\`').replaceAll('\n', '\\n') + '`';

const PORT_NOTES = {
    'nondeterministic': '随机/时间依赖 — Kotlin 侧改为性质断言(取值范围/结构),见方案 §7 seedrandom 风险条',
    'relational': '多步/内联上下文操纵 — 按 e2e 源码在 Kotlin 单测内重建同等序列',
    'assert-fail': '异常:活体 ST 上原断言失败 — 需人工排查(理论上应为 0)',
    'error': '异常:执行出错 — 需人工排查(环境或超时)',
    'no-asserts': '异常:未捕获断言 — 需人工排查',
};

let md = `# 宏引擎关系型用例(harvest 非 golden 清单)\n\n`;
md += `> 自动生成于 ${new Date().toISOString()} · 来源:ST 官方 e2e 对活体 ST 1.18.0(127.0.0.1:8000)重放,双跑对比。\n`;
md += `> 这些用例不能直接固化 input→output golden(非确定/多步状态/异常),Kotlin 测试层按各自「移植要点」手工移植,禁止手推期望值。\n`;
md += `\n- 引擎 golden:${engineGoldenCases.length} 条(macro_engine_golden.json)\n- Lexer golden:${lexerGoldenCases.length} 条(macro_lexer_golden.json)\n- 本清单:${nonGolden.length} 条\n`;
const byBucket = {};
for (const r of nonGolden) (byBucket[r.cls.bucket] ??= []).push(r);
for (const [bucket, list] of Object.entries(byBucket)) {
    md += `\n## ${bucket}(${list.length})\n\n> 移植要点:${PORT_NOTES[bucket] ?? ''}\n`;
    for (const r of list) {
        md += `\n### [${r.test.file}] ${r.test.suite} > ${r.test.name}\n\n- 原因:${r.cls.reason ?? ''}\n`;
        for (const [tag, run] of [['run1', r.r1], ['run2', r.r2]]) {
            if (run.evals.length) md += `- ${tag} 输入:${run.evals.map(e => inline(fmtv(e.arg))).join(' , ')}\n`;
            if (run.evals.length) md += `- ${tag} 输出:${run.evals.map(e => inline(fmtv(pruneResult(e.result)))).join(' , ')}\n`;
            if (run.asserts.length) md += `- ${tag} 断言:${run.asserts.map(a => `${a.negated ? 'not.' : ''}${a.matcher}(actual=${fmtv(a.actual).slice(0, 100)}, expected=${fmtv(a.expected).slice(0, 100)}) ${a.pass ? '✓' : '✗'}`).join(';')}\n`;
            if (run.error) md += `- ${tag} 错误:${inline(run.error.slice(0, 200))}\n`;
        }
    }
}
md += '\n';

const buckets = {};
for (const r of results) buckets[r.cls.bucket] = (buckets[r.cls.bucket] ?? 0) + 1;
const summary = {
    harvestedAt: new Date().toISOString(),
    st: '1.18.0 @ http://127.0.0.1:8000 (D:\\Mine\\st-harvest)',
    chrome: CHROME,
    imported,
    executed: tests.length,
    buckets,
    engineGolden: engineGoldenCases.length,
    lexerGolden: lexerGoldenCases.length,
    expectations: { engineTotal: 322, lexerTokenAsserts: 74, relationalEstimate: 35 },
    smoke: !!args.smoke,
};

if (args.smoke) {
    console.log('\n===== SMOKE 结果 =====');
    for (const r of results) {
        console.log(`\n[${r.cls.bucket}] ${r.test.file} | ${r.test.name}`);
        if (r.cls.reason) console.log(`  reason: ${r.cls.reason}`);
        const g = r.cls.bucket === 'golden' ? (r.test.file === 'engine' ? engineGolden(r) : lexerGolden(r)) : null;
        if (g) console.log('  golden: ' + JSON.stringify(g).slice(0, 400));
    }
    writeFileSync(new URL('./smoke-report.json', OUT), JSON.stringify({ summary, results: results.map(r => ({ test: r.test, cls: r.cls })) }, null, 2));
} else {
    // 分跑守卫:--file=<单个> 时只重写对应 golden,其余产物保持全量跑的结果不被空集覆盖
    const full = !args.file;
    if (full || files.includes('engine')) {
        writeFileSync(new URL('./macro_engine_golden.json', OUT), JSON.stringify(engineGoldenCases, null, 1));
    }
    if (full || files.includes('lexer')) {
        writeFileSync(new URL('./macro_lexer_golden.json', OUT), JSON.stringify(lexerGoldenCases, null, 1));
    }
    if (full) {
        writeFileSync(new URL('./macro_relational_cases.md', OUT), md);
        writeFileSync(new URL('./summary.json', OUT), JSON.stringify(summary, null, 2));
        // raw 审计:lexer 原始 evaluate result 体积大且已被断言 actual 覆盖,做裁剪
        const raw = results.map(r => ({
            test: r.test, cls: r.cls,
            r1: pruneRun(r.r1), r2: pruneRun(r.r2),
        }));
        writeFileSync(new URL('./raw-records.json', OUT), JSON.stringify(raw));
    }
}

function pruneRun(run) {
    return {
        error: run.error,
        console: run.console,
        asserts: run.asserts,
        evals: run.evals.map(e => ({ arg: e.arg, result: pruneResult(e.result) })),
    };
}

console.log('\n===== 汇总 =====');
console.log(JSON.stringify(summary, null, 2));
