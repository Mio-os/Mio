// Node DOM regression tests. Run with jsdom installed and node --test content.test.cjs.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const assets = path.resolve(__dirname, '../../../core/browser-core/src/main/resources/browser');
const readFixture = name => fs.readFileSync(path.join(__dirname, name), 'utf8');

function observeDocument(t, html, mime = 'text/html') {
    const dom = new JSDOM(html, { url: 'https://warehouse.test/', runScripts: 'outside-only' });
    t.after(() => dom.window.close());
    const { window } = dom;
    const { document } = window;
    Object.defineProperty(document, 'contentType', { value: mime });
    Object.defineProperty(window.HTMLElement.prototype, 'innerText', {
        get() { return this.textContent; },
    });
    const rect = { x: 0, y: 0, left: 0, top: 0, right: 200, bottom: 40, width: 200, height: 40 };
    window.HTMLElement.prototype.getBoundingClientRect = () => rect;
    window.HTMLElement.prototype.getClientRects = function () {
        return this.closest('[hidden]') ? [] : [rect];
    };
    document.elementFromPoint = () => document.body;
    const events = [];
    window.mineBrowser = { postMessage: raw => events.push(JSON.parse(raw)) };
    const script = ['browser-frames.js', 'browser-content.js', 'browser-use.js']
        .map(asset => fs.readFileSync(path.join(assets, asset), 'utf8')).join('\n');
    window.eval(script);
    let request = 0;
    return async (content = {}) => {
        const id = ++request;
        await window.mineBrowser.onmessage({ data: JSON.stringify({ op: 'observe', content, request: id }) });
        return events.findLast(event => event.event === 'reply' && event.request === id)?.result;
    };
}

test('原生表格保留表头和跨行跨列信息，过滤隐藏行', async t => {
    const observe = observeDocument(t, readFixture('content.html'));
    const { table_count, table } = await observe();
    assert.equal(table_count, 1);
    assert.equal(table.caption, '仓库余量');
    const cells = table.rows.flatMap(row => row.cells);
    assert.ok(cells.some(cell => cell.header && cell.text === '仓库' && cell.rowspan === 2));
    assert.ok(cells.some(cell => cell.header && cell.text === '可发货' && cell.colspan === 2));
    assert.ok(table.rows.some(row => row.cells.some(cell => cell.text === '茶盘') &&
        row.cells.some(cell => cell.text === '23')));
    assert.ok(!cells.some(cell => cell.text.includes('测试隐藏库存')));
});

test('大表按表、行、列续读，表单输入值不进入单元格', async t => {
    const makeRow = r => '<tr>' + Array.from({ length: 16 }, (_, c) => `<td>${r}-${c}</td>`).join('') + '</tr>';
    const rows = Array.from({ length: 18 }, (_, r) => makeRow(r)).join('');
    const observe = observeDocument(t, '<table><tr><td><input value="内部值"></td></tr></table>' +
        '<table><caption>排班</caption>' + rows + '</table>');
    const first = await observe();
    assert.equal(first.table_count, 2);
    assert.ok(!JSON.stringify(first.table).includes('内部值'));
    const second = await observe({ table_index: 1 });
    assert.equal(second.table.caption, '排班');
    const rowOffset = second.table.next_row_offset;
    const columnOffset = second.table.next_column_offset;
    assert.ok(rowOffset > 0 && rowOffset < 18);
    assert.ok(columnOffset > 0 && columnOffset < 16);
    const next = await observe({ table_index: 1, row_offset: rowOffset, column_offset: columnOffset });
    assert.equal(next.table.rows[0].cells[0].text, `${rowOffset}-${columnOffset}`);
    assert.equal(next.table.rows.at(-1).cells.at(-1).text, '17-15');
});

test('ARIA 表头可识别，嵌套子表独立读取', async t => {
    const html = '<div role="table" aria-label="入库"><div role="row"><span role="columnheader">站点</span>' +
        '<span role="cell">东站<table><tr><td>月台二</td></tr></table></span></div></div>';
    const observe = observeDocument(t, html);
    const first = await observe();
    assert.equal(first.table_count, 2);
    assert.deepEqual(first.table.rows[0].cells.map(cell => cell.text), ['站点', '东站']);
    assert.equal(first.table.rows[0].cells[0].header, true);
    const inner = await observe({ table_index: 1 });
    assert.equal(inner.table.rows[0].cells[0].text, '月台二');
});

test('长单元格从预览连续读到末尾，只返回指定格并保留跨页字符', async t => {
    const a = '甲'.repeat(239), b = '乙'.repeat(3597), tail = '尾'.repeat(4000);
    const original = a + '🍊' + b + '🍐' + ' ' + tail;
    const html = '<table><tr><td>其他表</td></tr></table><table><tr><td>标题</td></tr>' +
        '<tr><td>左格</td><td>' + a + '<b>🍊' + b + '</b>🍐 <input value="内部值"><i>' + tail +
        '</i></td><td>右格</td></tr><tr><td>下行</td></tr></table>';
    const observe = observeDocument(t, html);
    const { table } = await observe({ table_index: 1 });
    const row = table.rows[1], cell = row.cells[1];
    assert.equal(cell.truncated, true);
    assert.equal(cell.next_offset, 239);
    const location = { table_index: table.index, row_offset: row.index, column_offset: cell.column };
    const read = async offset => {
        const { table: portion } = await observe({ ...location, cell_offset: offset });
        assert.equal(portion.rows.length, 1);
        assert.equal(portion.rows[0].cells.length, 1);
        return portion.rows[0].cells[0];
    };
    let text = cell.text, offset = cell.next_offset;
    while (offset !== undefined) {
        const piece = await read(offset);
        assert.equal(piece.offset, offset);
        assert.ok(piece.text.length <= 3600 && !/[\uD800-\uDBFF]$/.test(piece.text));
        assert.ok(piece.next_offset === undefined || piece.next_offset > offset);
        text += piece.text;
        offset = piece.next_offset;
    }
    assert.equal(text, original);
    assert.equal((await read(240)).offset, 239);
    const pastEnd = await read(original.length + 999);
    assert.equal(pastEnd.offset, original.length);
    assert.equal(pastEnd.text, '');
    assert.equal(pastEnd.next_offset, undefined);
});

test('JSON 文档保留数值精度、假值、空值和跨分页字符', async t => {
    const fixture = JSON.parse(readFixture('inventory.json'));
    const source = JSON.stringify({ ...fixture, identifier: '#exact_id#', note: '🍐'.repeat(2300) })
        .replace('"#exact_id#"', '9007199254740993');
    const observe = observeDocument(t, '<pre>' + source + '</pre>', 'application/json');
    let { json_body: page } = await observe();
    assert.ok(page.next_offset > 0 && page.next_offset < source.length);
    let result = page.text;
    while (page.next_offset !== undefined) {
        assert.ok(!/[\uD800-\uDBFF]$/.test(page.text));
        const offset = page.next_offset;
        ({ json_body: page } = await observe({ json_offset: offset }));
        assert.equal(page.offset, offset);
        assert.ok(page.next_offset === undefined || page.next_offset > offset);
        result += page.text;
    }
    assert.equal(result, source);
});

test('识别整个页面的 JSON，同时保留普通带 JSON 脚本页面的正文', async t => {
    const source = readFixture('inventory.json');
    const observed = await observeDocument(t, '<pre>' + source + '</pre>')();
    assert.deepEqual(JSON.parse(observed.json_body.text), JSON.parse(source));
    const html = '<h1>商品详情</h1><script type="application/json">{"draft":"内部配置"}</script><p>正文</p>';
    const normal = await observeDocument(t, html)();
    assert.equal(normal.json_body, undefined);
    assert.ok(normal.text.includes('正文'));
});
