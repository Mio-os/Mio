const assert = require('node:assert/strict');
const { AsyncLocalStorage } = require('node:async_hooks');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const assets = path.resolve(__dirname, '../../../core/browser-core/src/main/resources/browser');
const source = ['browser-frames.js', 'browser-content.js', 'browser-use.js']
    .map(name => fs.readFileSync(path.join(assets, name), 'utf8')).join('\n');
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));

// Model the isolated-world native relay and WindowProxy message source. No WebView or renderer is started.
function bridgeModel() {
    const caller = new AsyncLocalStorage();
    const channels = new Map();
    const events = [];
    function send(window, message) {
        return caller.run(window, () => window.mineBrowser.onmessage({ data: JSON.stringify(message) }));
    }
    function attach(window) {
        const targets = window.EventTarget.prototype;
        const add = targets.addEventListener;
        targets.addEventListener = function (type, listener, options) {
            return add.call(this, type, event => caller.run(window, () => listener.call(this, event)), options);
        };
        window.postMessage = data => {
            const source = caller.getStore();
            if (!source) throw Error('message sent outside a modeled window');
            queueMicrotask(() => window.dispatchEvent(new window.MessageEvent('message', {
                data, source, origin: source.location.origin,
            })));
        };
        window.mineBrowser = {
            postMessage(raw) {
                const msg = JSON.parse(raw);
                if (msg.event === 'frameOnline') channels.set(msg.channelId, window);
                else if (msg.event === 'frameOffline') channels.delete(msg.channelId);
                else if (msg.event === 'frameRelay') {
                    const destination = channels.get(msg.to);
                    if (channels.get(msg.channelId) === window && destination) {
                        queueMicrotask(() => send(destination, { op: 'frameRelay', from: msg.channelId, body: msg.body }));
                    }
                } else if (window === window.top) events.push(msg);
            },
        };
        caller.run(window, () => window.eval(source));
        caller.run(window, () => window.document.dispatchEvent(new window.Event('DOMContentLoaded')));
    }
    return { attach, send, events };
}

function setGeometry(window) {
    const { document } = window;
    const frameBox = (x, y, width, height) => ({ x, y, left: x, top: y, right: x + width,
        bottom: y + height, width, height });
    function box(node) {
        return node.localName === 'iframe' ? frameBox(0, 55, 300, 160) : frameBox(10, 10, 80, 30);
    }
    const element = window.HTMLElement.prototype;
    Object.defineProperty(element, 'innerText', { get() { return this.textContent; } });
    element.getBoundingClientRect = function () { return box(this); };
    element.getClientRects = function () { return [box(this)]; };
    element.scrollIntoView = () => {};
    for (const dimension of ['width', 'height']) {
        const suffix = dimension[0].toUpperCase() + dimension.slice(1);
        for (const prefix of ['client', 'offset']) {
            Object.defineProperty(element, prefix + suffix, { configurable: true, get() { return box(this)[dimension]; } });
        }
    }
    Object.defineProperties(window, { innerWidth: { value: 300 }, innerHeight: { value: 220 } });
    document.elementFromPoint = (x, y) => [...document.querySelectorAll('button,iframe')].find(node => {
        const rect = box(node);
        return x >= rect.left && x < rect.right && y >= rect.top && y < rect.bottom;
    }) || document.body;
}

function loadFrame(window, html) {
    window.document.open();
    window.document.write(html);
    window.document.close();
    setGeometry(window);
}

async function until(read) {
    for (let i = 0; i < 100; i++) {
        const value = read();
        if (value) return value;
        await delay(20);
    }
    assert.fail('timed out waiting for a modeled frame reply or snapshot');
}

test('点击回执区分已取消的链接与将导航的链接，同次动作只派发一次', async t => {
    for (const cancelled of [true, false]) {
        const dom = new JSDOM('<a href="#destination">详情</a><p id="destination">落点</p>',
            { url: 'https://warehouse.test/content.html', runScripts: 'outside-only' });
        t.after(() => dom.window.close());
        const window = dom.window;
        const link = window.document.querySelector('a');
        setGeometry(window);
        window.document.elementFromPoint = () => link;
        let clicks = 0;
        link.addEventListener('click', event => {
            clicks++;
            if (cancelled) event.preventDefault();
        });
        const bridge = bridgeModel();
        bridge.attach(window);
        const snapshot = await until(() => bridge.events.find(event => event.event === 'snapshot'));
        const id = snapshot.elements.find(item => item.name === '详情').id;
        await bridge.send(window, { op: 'act', action: 'click', documentId: snapshot.documentId, id, request: 1 });
        const receipt = await until(() => bridge.events.find(event => event.event === 'reply'));
        assert.equal(receipt.result.topNavigationExpected, !cancelled);
        assert.equal(clicks, 1);
    }
});

for (const origin of ['https://warehouse.test', 'https://supplier.test']) {
    test(`iframe 嵌套、同名定位、遮挡、重新导航与卸载（${origin}）`, async t => {
        const dom = new JSDOM(`<p>核对完成</p><button>保存草稿</button><iframe title="分单" src="${origin}/frame.html"></iframe>`,
            { url: 'https://warehouse.test/content.html', runScripts: 'outside-only' });
        t.after(() => dom.window.close());
        const top = dom.window, child = top.frames[0];
        setGeometry(top);
        loadFrame(child, '<form aria-label="订单"><button type="button">保存草稿</button></form>' +
            '<iframe title="库位" src="https://stock.test/position.html"></iframe>');
        const nested = child.frames[0];
        loadFrame(nested, '<button>核对</button><p role="status"></p>');
        const iframe = top.document.querySelector('iframe');
        const button = child.document.querySelector('button');
        let clicks = 0;
        button.addEventListener('click', () => clicks++);
        const bridge = bridgeModel();
        bridge.attach(top);
        bridge.attach(child);
        bridge.attach(nested);
        const latest = () => bridge.events.findLast(event => event.event === 'snapshot');
        const snapshot = await until(() => latest()?.elements.filter(e => e.name === '保存草稿').length === 2 && latest());
        const items = snapshot.elements.filter(e => e.name === '保存草稿');
        const target = items.find(e => e.region.includes('分单'));
        assert.ok(target);
        assert.equal(target.frameOrigin, origin);
        assert.notEqual(items[0].id, items[1].id);
        let request = 0;
        async function command(fields) {
            const id = ++request;
            await bridge.send(top, { ...fields, documentId: snapshot.documentId, request: id });
            return (await until(() => bridge.events.find(event => event.event === 'reply' && event.request === id))).result;
        }
        const click = (id, waitText) => command({ op: 'act', action: 'click', id, waitText });
        const nestedTarget = await until(() => latest()?.elements.find(e => e.name === '核对'));
        assert.ok(nestedTarget.region.includes('分单') && nestedTarget.region.includes('库位'));
        assert.equal(nestedTarget.frameOrigin, 'https://stock.test');
        let confirmed = 0;
        nested.document.querySelector('button').onclick = () => {
            confirmed++;
            nested.document.querySelector('[role=status]').textContent = '核对完成';
        };
        const nestedReply = await click(nestedTarget.id, '核对完成');
        assert.equal(nestedReply.status, 'dispatched');
        assert.equal(nestedReply.waitTextPresentBefore, false);
        const wait = () => command({ op: 'observe', waitText: '核对完成', frameWait: nestedReply.frameWait });
        assert.equal((await wait()).waitTextPresent, true);
        assert.equal(confirmed, 1);

        const hit = top.document.elementFromPoint;
        top.document.elementFromPoint = () => top.document.querySelector('button');
        assert.equal((await click(target.id)).status, 'covered');
        assert.equal(clicks, 0);
        top.document.elementFromPoint = hit;
        assert.equal((await click(target.id)).status, 'dispatched');
        assert.equal(clicks, 1);

        iframe.src = origin + '/reloaded.html';
        const afterNavigation = iframe.contentWindow;
        loadFrame(afterNavigation, '<form aria-label="订单"><button type="button">保存草稿</button></form>');
        bridge.attach(afterNavigation);
        const replacement = await until(() => latest()?.elements.find(e =>
            e.name === '保存草稿' && e.region.includes('分单') && e.id !== target.id));
        assert.equal((await click(target.id)).status, 'stale_target');
        assert.equal((await click(nestedTarget.id)).status, 'stale_target');
        assert.notEqual((await wait()).waitTextPresent, true);
        let newClicks = 0;
        afterNavigation.document.querySelector('button').onclick = () => newClicks++;
        assert.equal((await click(replacement.id)).status, 'dispatched');
        assert.equal(newClicks, 1);

        iframe.remove();
        await until(() => latest()?.elements.filter(e => e.name === '保存草稿').length === 1);
        assert.equal((await click(replacement.id)).status, 'stale_target');
        assert.equal(clicks, 1);
    });
}
