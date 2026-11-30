const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const assets = path.resolve(__dirname, '../../../core/browser-core/src/main/resources/browser');
const scripts = ['browser-frames.js', 'browser-content.js', 'browser-use.js']
    .map(name => fs.readFileSync(path.join(assets, name), 'utf8')).join('\n');

function scrollDocument(t, initial = {}) {
    const dom = new JSDOM('<!doctype html><body></body>', { url: 'https://scroll.test', runScripts: 'outside-only' });
    t.after(() => dom.window.close());
    const { window } = dom;
    const model = { y: 0, total: 600, height: 100, calls: 0, ...initial };
    const extent = () => Math.max(0, model.total - model.height);
    Object.defineProperty(window, 'innerHeight', { value: 100 });
    const viewport = new window.EventTarget();
    Object.defineProperties(viewport, {
        pageTop: { get: () => model.y },
        height: { get: () => model.height },
    });
    Object.defineProperty(window, 'visualViewport', { value: viewport });
    Object.defineProperty(window.document.documentElement, 'scrollHeight', { get: () => model.total });
    model.move = top => { model.y = Math.min(extent(), Math.max(0, model.y + top)); };
    window.scrollBy = ({ top }) => {
        model.calls++;
        model.move(top);
    };
    const events = [];
    window.mineBrowser = { postMessage: raw => events.push(JSON.parse(raw)) };
    window.eval(scripts);
    let request = 0;
    async function scroll(direction, waitText) {
        const id = ++request;
        await window.mineBrowser.onmessage({ data: JSON.stringify({ op: 'act', action: 'scroll', direction, waitText, request: id }) });
        return events.find(event => event.event === 'reply' && event.request === id).result;
    }
    return { window, model, scroll };
}

test('scroll measures signed CSS pixels and the final partial step at either edge', async t => {
    const { model, scroll } = scrollDocument(t, { y: 440.5 });
    assert.deepEqual((await scroll('down')).scroll_result, {
        unit: 'css_px', before_y: 440.5, after_y: 500, delta_y: 59.5, max_y: 500,
        at_top: false, at_bottom: true, settled: true,
    });
    assert.equal((await scroll('down')).scroll_result.delta_y, 0);
    model.y = 17.75;
    const up = (await scroll('up')).scroll_result;
    assert.equal(up.delta_y, -17.75);
    assert.equal(up.at_top, true);
    assert.equal(up.at_bottom, false);
    assert.equal(model.calls, 3);
});

test('a non-scrollable document reports zero distance and both edges', async t => {
    const { model, scroll } = scrollDocument(t, { total: 60, height: 100 });
    const reply = await scroll('down', 'missing');
    assert.equal(reply.waitTextPresentBefore, false);
    assert.equal(reply.scroll_result.delta_y, 0);
    assert.equal(reply.scroll_result.at_top, true);
    assert.equal(reply.scroll_result.at_bottom, true);
    assert.equal(model.calls, 1);
});

test('a zoomed page uses the visible viewport height and its fractional page position', async t => {
    const { scroll } = scrollDocument(t, { y: 540.5, height: 50, total: 600 });
    const { scroll_result: actual } = await scroll('down');
    assert.equal(actual.before_y, 540.5);
    assert.equal(actual.after_y, 550);
    assert.equal(actual.delta_y, 9.5);
    assert.equal(actual.at_bottom, true);
});

test('waits for smooth motion and updated content extent before measuring the endpoint', async t => {
    const { window, model, scroll } = scrollDocument(t, { y: 450 });
    model.move = () => {
        window.setTimeout(() => { model.y = 480; }, 20);
        window.setTimeout(() => { model.y = 500; }, 70);
        window.setTimeout(() => { model.total = 900; }, 120);
    };
    const actual = (await scroll('down')).scroll_result;
    assert.equal(actual.delta_y, 50);
    assert.equal(actual.max_y, 800);
    assert.equal(actual.at_bottom, false);
    assert.equal(actual.settled, true);
    assert.equal(model.calls, 1);
});

test('reports an unsettled sample when the page keeps moving', async t => {
    const { window, model, scroll } = scrollDocument(t, { total: 6000 });
    model.move = () => window.setInterval(() => { model.y += 4; }, 16);
    const actual = (await scroll('down')).scroll_result;
    assert.equal(actual.settled, false);
    assert.ok(actual.delta_y > 0);
    assert.equal(actual.delta_y, actual.after_y - actual.before_y);
    assert.equal(model.calls, 1);
});

test('a change of document during measurement cannot report coordinates from the new page', async t => {
    const { window, model, scroll } = scrollDocument(t);
    model.move = () => window.history.replaceState({}, '', '/new-document');
    const result = await scroll('down');
    assert.equal(result.status, 'result_unconfirmed');
    assert.equal(result.scroll_result, undefined);
    assert.equal(model.calls, 1);
});
