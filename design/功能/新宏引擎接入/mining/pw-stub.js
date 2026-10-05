// @playwright/test 替身(Phase 0 harvester 专用)。
// harvest.mjs 通过 node:module registerHooks 把 e2e 文件对 '@playwright/test' 的
// import 重定向到本文件。职责仅两件事:
//   1) 注册测试树(describe/beforeEach/test,import 期同步执行)
//   2) 记录断言(expect 全 matcher 自行求值 pass/fail,失败即抛,与 playwright 行为一致)
// 真正的浏览器驱动在 harvest.mjs(playwright-core + 系统 Chrome)。
// 与 runner 同进程同 realm,经 AsyncLocalStorage 把断言归入当前 run。
import { AsyncLocalStorage } from 'node:async_hooks';

export const als = new AsyncLocalStorage();

// ---------- 测试树注册 ----------

const state = { root: null, stack: [] };

const suiteNode = name => ({ name, suites: [], tests: [], beforeEach: [], beforeAll: [], afterEach: [], afterAll: [] });
const root = () => (state.root ??= suiteNode('(root)'));
const current = () => (state.stack.at(-1) ?? root());

/** runner 在 import 完一个 e2e 文件后取走当前树并复位 */
export function takeTree() {
    const t = state.root;
    state.root = null;
    state.stack.length = 0;
    return t;
}

function describeFn(name, fn) {
    const node = suiteNode(name);
    current().suites.push(node);
    state.stack.push(node);
    try {
        fn();
    } finally {
        state.stack.pop();
    }
}

function testFn(name, a, b) {
    const fn = typeof a === 'function' ? a : b; // test(name, fn) 或 test(name, opts, fn)
    if (typeof fn !== 'function') throw new Error(`[stub] test("${name}") 缺少函数体`);
    current().tests.push({ name, fn });
}

const unsupported = what => () => {
    throw new Error(`[stub] 目标 e2e 文件出现了 ${what} — 侦察结论失效,harvester 需扩展`);
};

const beforeEachFn = fn => current().beforeEach.push(fn);
const beforeAllFn = fn => current().beforeAll.push(fn);
const afterEachFn = fn => current().afterEach.push(fn);
const afterAllFn = fn => current().afterAll.push(fn);

export const describe = Object.assign(describeFn, {
    only: unsupported('describe.only'),
    skip: unsupported('describe.skip'),
    configure: unsupported('describe.configure'),
});

export const test = Object.assign(testFn, {
    describe,
    beforeEach: beforeEachFn,
    beforeAll: beforeAllFn,
    afterEach: afterEachFn,
    afterAll: afterAllFn,
    skip: unsupported('test.skip'),
    only: unsupported('test.only'),
});

export const beforeEach = beforeEachFn;
export const beforeAll = beforeAllFn;
export const afterEach = afterEachFn;
export const afterAll = afterAllFn;

// ---------- 断言记录 ----------

const fmtv = v => {
    try {
        const s = JSON.stringify(v);
        const t = s === undefined ? String(v) : s;
        return t.length > 200 ? t.slice(0, 200) + '…' : t;
    } catch {
        return String(v);
    }
};

/** playwright toEqual 语义:递归相等,忽略值为 undefined 的对象键,NaN 视为相等 */
function toEqualImpl(a, b) {
    if (Object.is(a, b)) return true;
    if (typeof a === 'number' && typeof b === 'number' && Number.isNaN(a) && Number.isNaN(b)) return true;
    if (a === null || b === null || typeof a !== 'object' || typeof b !== 'object') return false;
    if (Array.isArray(a) || Array.isArray(b)) {
        if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
        return a.every((v, i) => toEqualImpl(v, b[i]));
    }
    const ka = Object.keys(a).filter(k => a[k] !== undefined);
    const kb = Object.keys(b).filter(k => b[k] !== undefined);
    if (ka.length !== kb.length) return false;
    return ka.every(k => Object.prototype.hasOwnProperty.call(b, k) && toEqualImpl(a[k], b[k]));
}

/** Jest/playwright toMatchObject 语义:expected 是 actual 的递归子集;数组长度须相等 */
function matchObjectImpl(actual, expected) {
    if (Array.isArray(expected)) {
        if (!Array.isArray(actual) || actual.length !== expected.length) return false;
        return expected.every((e, i) => matchOne(actual[i], e));
    }
    return matchOne(actual, expected);
}

function matchOne(actual, expected) {
    if (expected === null || typeof expected !== 'object') return toEqualImpl(actual, expected);
    if (actual === null || typeof actual !== 'object') return false;
    if (Array.isArray(expected)) return matchObjectImpl(actual, expected);
    return Object.keys(expected).every(k => matchOne(actual[k], expected[k]));
}

const MATCHERS = {
    toBe: (a, e) => Object.is(a, e),
    toEqual: (a, e) => toEqualImpl(a, e),
    toBeTruthy: a => !!a,
    toBeFalsy: a => !a,
    toBeNull: a => a === null,
    toBeUndefined: a => a === undefined,
    toBeDefined: a => a !== undefined,
    toBeGreaterThan: (a, e) => a > e,
    toBeGreaterThanOrEqual: (a, e) => a >= e,
    toBeLessThan: (a, e) => a < e,
    toBeLessThanOrEqual: (a, e) => a <= e,
    toContain: (a, e) => (Array.isArray(a) ? a.some(v => Object.is(v, e)) : String(a).includes(e)),
    toHaveLength: (a, e) => a != null && a.length === e,
    toMatchObject: (a, e) => matchObjectImpl(a, e),
    toMatch: (a, e) => (e instanceof RegExp ? e.test(String(a)) : String(a).includes(String(e))),
};

function build(actual, negated) {
    const obj = {};
    for (const [name, impl] of Object.entries(MATCHERS)) {
        obj[name] = (...exp) => {
            const raw = impl(actual, ...exp);
            const pass = negated ? !raw : raw;
            const store = als.getStore();
            if (!store) throw new Error('[stub] expect() 在 harvester run 上下文之外被调用');
            store.asserts.push({
                matcher: name,
                negated,
                pass,
                actual: structuredClone(actual ?? null),
                expected: exp.length ? structuredClone(exp[0] ?? null) : undefined,
            });
            if (!pass) {
                throw new Error(`[stub] 断言失败: expect(${fmtv(actual)})${negated ? '.not' : ''}.${name}(${fmtv(exp[0])})`);
            }
        };
    }
    if (!negated) {
        Object.defineProperty(obj, 'not', { get: () => build(actual, true), enumerable: false });
    }
    return obj;
}

export function expect(actual) {
    return build(actual, false);
}

expect.extend = unsupported('expect.extend');
