const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const assets = path.resolve(__dirname, '../../../core/browser-core/src/main/resources/browser');
const scripts = ['browser-frames.js', 'browser-content.js', 'browser-use.js']
    .map(name => fs.readFileSync(path.join(assets, name), 'utf8')).join('\n');

function mountPage(t, html, { url = 'https://example.com', width = 400, height = 800 } = {}) {
    const dom = new JSDOM(html, { url, runScripts: 'outside-only' });
    t.after(() => dom.window.close());
    const { window } = dom;
    const rectMap = new WeakMap();
    const state = { width, height };
    Object.defineProperty(window, 'innerWidth', { get: () => state.width, configurable: true });
    Object.defineProperty(window, 'innerHeight', { get: () => state.height, configurable: true });
    window.HTMLElement.prototype.getClientRects = function () {
        const r = rectMap.get(this) || { left: 10, top: 10, right: 120, bottom: 40, width: 110, height: 30 };
        return r.width > 0 && r.height > 0 ? [r] : [];
    };
    window.HTMLElement.prototype.getBoundingClientRect = function () {
        return rectMap.get(this) || { left: 10, top: 10, right: 120, bottom: 40, width: 110, height: 30 };
    };
    window.document.elementFromPoint = (x, y) => {
        for (const el of window.document.querySelectorAll('a,button,input,textarea')) {
            const r = el.getBoundingClientRect();
            if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return el;
        }
        return window.document.body;
    };
    const events = [];
    window.mineBrowser = { postMessage: raw => events.push(JSON.parse(raw)) };
    window.eval(scripts);
    let seq = 0;
    async function send(cmd) {
        const id = ++seq;
        await window.mineBrowser.onmessage({ data: JSON.stringify({ ...cmd, request: id }) });
        return events.find(e => e.event === 'reply' && e.request === id)?.result;
    }
    return { window, events, state, send };
}

test('extracts GitHub blob read-only code textarea into page_text', async t => {
    const { send } = mountPage(
        t,
        `<!doctype html><body>
            <nav><h1>octocat/Hello-World</h1></nav>
            <textarea id="read-only-cursor-text-area" readonly aria-label="file content">Hello World!\nSecond line of README</textarea>
        </body>`,
        { url: 'https://github.com/octocat/Hello-World/blob/master/README' },
    );
    const res = await send({ op: 'observe', content: {} });
    assert.ok(res.text.includes('Hello World!'), `expected code text in: ${res.text}`);
    assert.ok(res.text.includes('Second line of README'));
});

test('extracts standalone pre plain-text document (jsDelivr / raw) preserving lines', async t => {
    const { send } = mountPage(
        t,
        '<!doctype html><body><pre>Hello raw world\nline 2\nline 3</pre></body>',
        { url: 'https://cdn.jsdelivr.net/gh/octocat/Hello-World@master/README' },
    );
    const res = await send({ op: 'observe', content: {} });
    assert.equal(res.text, 'Hello raw world\nline 2\nline 3');
});

test('defers initial snapshot while viewport is 0x0 and marks link visible once laid out', async t => {
    const { events, state } = mountPage(
        t,
        '<!doctype html><body><p>Example Domain</p><a href="https://iana.org/domains/example">Learn more</a></body>',
        { width: 0, height: 0 },
    );
    assert.equal(events.filter(e => e.event === 'snapshot').length, 0, '0x0 viewport must not publish false offscreen snapshot');
    state.width = 400;
    state.height = 800;
    await new Promise(r => setTimeout(r, 150));
    const snap = events.filter(e => e.event === 'snapshot').pop();
    assert.ok(snap, 'expected snapshot after viewport becomes non-zero');
    const link = snap.elements.find(e => e.name === 'Learn more');
    assert.equal(link?.visibility, 'visible');
});

test('click with nativeTap returns native_tap_ready with hit point and navigation expectation', async t => {
    const { events, send } = mountPage(
        t,
        '<!doctype html><body><a href="https://iana.org/domains/example">Learn more</a></body>',
    );
    const snap = events.filter(e => e.event === 'snapshot').pop();
    const link = snap.elements.find(e => e.name === 'Learn more');
    assert.ok(link);
    const res = await send({
        op: 'act',
        action: 'click',
        documentId: snap.documentId,
        id: link.id,
        nativeTap: true,
    });
    assert.equal(res.status, 'native_tap_ready');
    assert.equal(res.topNavigationExpected, true);
    assert.ok(Array.isArray(res.point) && res.point.length === 2);
    assert.ok(res.point[0] > 0 && res.point[0] < 1 && res.point[1] > 0 && res.point[1] < 1);
});
