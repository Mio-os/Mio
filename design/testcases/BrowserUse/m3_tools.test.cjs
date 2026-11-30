const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const assets = path.resolve(__dirname, '../../../core/browser-core/src/main/resources/browser');
const scripts = ['browser-frames.js', 'browser-content.js', 'browser-use.js']
    .map(name => fs.readFileSync(path.join(assets, name), 'utf8')).join('\n');

function mountPage(t, html, { url = 'https://example.com' } = {}) {
    const dom = new JSDOM(html, { url, runScripts: 'outside-only' });
    t.after(() => dom.window.close());
    const { window } = dom;
    Object.defineProperty(window, 'innerWidth', { value: 400, configurable: true });
    Object.defineProperty(window, 'innerHeight', { value: 800, configurable: true });
    window.HTMLElement.prototype.getClientRects = () => [{ left: 10, top: 10, right: 150, bottom: 44, width: 140, height: 34 }];
    window.HTMLElement.prototype.getBoundingClientRect = () => ({ left: 10, top: 10, right: 150, bottom: 44, width: 140, height: 34 });
    window.HTMLElement.prototype.scrollIntoView = () => {};
    window.document.elementFromPoint = () => window.document.querySelector('input,button,a') || window.document.body;
    const events = [];
    window.mineBrowser = { postMessage: raw => events.push(JSON.parse(raw)) };
    window.eval(scripts);
    let seq = 0;
    async function send(cmd) {
        const id = ++seq;
        await window.mineBrowser.onmessage({ data: JSON.stringify({ ...cmd, request: id }) });
        return events.find(e => e.event === 'reply' && e.request === id)?.result;
    }
    return { window, events, send };
}

test('Playwright locator fills by placeholder, clears, and clicks by role without observe', async t => {
    const { window, send } = mountPage(
        t,
        `<!doctype html><body>
            <input type="text" placeholder="Search issues" />
            <button type="button">Submit Query</button>
        </body>`,
    );
    const fillRes = await send({
        op: 'act',
        action: 'fill',
        locator: { by: 'placeholder', value: 'Search issues' },
        value: 'is:open bug',
    });
    assert.equal(fillRes.status, 'dispatched');
    assert.equal(fillRes.form?.verified, true);
    assert.equal(window.document.querySelector('input').value, 'is:open bug');

    const clearRes = await send({
        op: 'act',
        action: 'clear',
        locator: { by: 'placeholder', value: 'Search issues' },
    });
    assert.equal(clearRes.status, 'dispatched');
    assert.equal(window.document.querySelector('input').value, '');

    const clickRes = await send({
        op: 'act',
        action: 'click',
        locator: { by: 'role', role: 'button', value: 'Submit' },
        nativeTap: true,
    });
    assert.equal(clickRes.status, 'native_tap_ready');
});

test('wait_check evaluates text_appear, selector_appear, and url_contains', async t => {
    const { send } = mountPage(
        t,
        '<!doctype html><body><div class="ready-banner">Loaded OK</div></body>',
        { url: 'https://github.com/octocat/Hello-World' },
    );
    const tRes = await send({ op: 'wait_check', condition: 'text_appear', value: 'Loaded OK' });
    assert.equal(tRes.matched, true);
    const sRes = await send({ op: 'wait_check', condition: 'selector_appear', value: '.ready-banner' });
    assert.equal(sRes.matched, true);
    const uRes = await send({ op: 'wait_check', condition: 'url_contains', value: 'Hello-World' });
    assert.equal(uRes.matched, true);
});

test('observe supports text_offset pagination with text_total and next_text_offset', async t => {
    const longLine = 'A'.repeat(4200);
    const { send } = mountPage(
        t,
        `<!doctype html><body><pre>${longLine}</pre></body>`,
    );
    const page1 = await send({ op: 'observe', textOffset: 0, content: {} });
    assert.equal(page1.text.length, 3600);
    assert.equal(page1.text_total, 4200);
    assert.equal(page1.next_text_offset, 3600);
    const page2 = await send({ op: 'observe', textOffset: 3600, content: {} });
    assert.equal(page2.text.length, 600);
    assert.equal(page2.next_text_offset, undefined);
});
