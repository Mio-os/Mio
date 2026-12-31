(() => {
    const tables = 'table,[role="table"],[role="grid"],[role="treegrid"]';
    const rows = 'tr,[role="row"]';
    const cells = 'th,td,[role="cell"],[role="gridcell"],[role="columnheader"],[role="rowheader"]';
    const excluded = 'input,textarea,select,[contenteditable]:not([contenteditable="false"]),[role="textbox"],[role="searchbox"],' +
        'script,style,noscript,template,[hidden],[inert],[aria-hidden="true"]';
    const rowLimit = 12, columnLimit = 12, cellLimit = 240, chunkLimit = 3600;
    const jsonChecks = new WeakMap();

    // Collect rendered static cell text without reading form values or duplicating nested tables.
    function cellText(root, requested) {
        const offset = requested != null ? requested : 0, limit = requested === undefined ? cellLimit : chunkLimit;
        // One extra unit at either end lets a caller land inside a surrogate pair.
        const start = Math.max(0, offset - 1), stop = offset + limit + 1;
        let buffer = '', length = 0, pendingSpace = false;
        function append(value) {
            const end = length + value.length;
            if (end > start && length < stop) buffer += value.slice(Math.max(0, start - length), stop - length);
            length = end;
        }
        function visit(node) {
            if (length >= stop) return;
            if (node.nodeType === Node.TEXT_NODE) {
                for (const match of node.data.matchAll(/\s+|\S+/gu)) {
                    if (/^\s/u.test(match[0])) pendingSpace = true;
                    else {
                        if (pendingSpace && length) append(' ');
                        pendingSpace = false;
                        append(match[0]);
                        if (length >= stop) break;
                    }
                }
                return;
            }
            if (node.nodeType !== Node.ELEMENT_NODE || node.matches(excluded) || node.matches(tables)) return;
            const style = getComputedStyle(node);
            if (style.display === 'none' || ['hidden', 'collapse'].includes(style.visibility) || style.opacity === '0') return;
            const separated = node.localName === 'br' || /^(block|flex|grid|list-item)$/.test(style.display);
            if (separated) pendingSpace = true;
            for (const child of node.childNodes) {
                visit(child);
                if (length >= stop) break;
            }
            if (separated) pendingSpace = true;
        }
        visit(root);
        let from = Math.min(offset, length);
        if (isLow(buffer.charCodeAt(from - start)) && isHigh(buffer.charCodeAt(from - start - 1))) from--;
        let end = Math.min(from + limit, length);
        if (isHigh(buffer.charCodeAt(end - start - 1)) && isLow(buffer.charCodeAt(end - start))) end--;
        const result = { text: buffer.slice(Math.max(0, from - start), Math.max(0, end - start)) };
        if (requested !== undefined) result.offset = from;
        if (end < length) {
            result.truncated = true;
            result.next_offset = end;
        }
        return result;
    }

    function span(cell, name) {
        const ariaVal = cell.getAttribute('aria-' + name);
        const raw = ariaVal != null ? ariaVal : cell.getAttribute(name);
        if (raw === null) return undefined;
        const value = Number(raw);
        return Number.isInteger(value) && value !== 1 && value >= (name === 'rowspan' ? 0 : 1) ? value : undefined;
    }

    function readTable(table, index, request, visible) {
        const allRows = table.rows != null ? table.rows : [...table.querySelectorAll(rows)].filter(row => row.closest(tables) === table);
        const rowOffset = Math.min(request.row_offset != null ? request.row_offset : 0, allRows.length);
        const columnOffset = request.column_offset != null ? request.column_offset : 0;
        const singleCell = request.cell_offset !== undefined;
        const result = { index, row_offset: rowOffset, column_offset: columnOffset, row_count: allRows.length, rows: [] };
        const caption = table.getAttribute('aria-label') || (table.caption && visible(table.caption) && cellText(table.caption).text);
        if (caption) result.caption = caption.slice(0, cellLimit);
        const rowEnd = Math.min(rowOffset + (singleCell ? 1 : rowLimit), allRows.length);
        for (let r = rowOffset; r < rowEnd; r++) {
            const row = allRows[r];
            if (!visible(row) && getComputedStyle(row).display !== 'contents') continue;
            const allCells = row.cells != null ? row.cells : [...row.querySelectorAll(cells)].filter(cell =>
                cell.closest(rows) === row && cell.closest(tables) === table);
            const data = [];
            const end = Math.min(columnOffset + (singleCell ? 1 : columnLimit), allCells.length);
            for (let c = columnOffset; c < end; c++) {
                const cell = allCells[c];
                if (!visible(cell) || cell.closest(excluded)) continue;
                const entry = { column: c, ...cellText(cell, request.cell_offset) };
                if (cell.localName === 'th' || ['rowheader', 'columnheader'].includes(cell.getAttribute('role'))) entry.header = true;
                entry.rowspan = span(cell, 'rowspan');
                entry.colspan = span(cell, 'colspan');
                data.push(entry);
            }
            result.rows.push({ index: r, cells: data });
            if (!singleCell && end < allCells.length) result.next_column_offset = end;
        }
        if (!singleCell && rowEnd < allRows.length) result.next_row_offset = rowEnd;
        return result;
    }

    function jsonSource(visible) {
        const body = document.body;
        if (!body || body.closest(excluded)) return null;
        const mime = (document.contentType || '').toLowerCase().split(';')[0].trim();
        const declared = mime === 'application/json' || mime === 'text/json' || mime.endsWith('+json');
        const pre = body.querySelector(':scope > pre');
        let source;
        if (pre && visible(pre) && !pre.matches(excluded) && !pre.querySelector(excluded)) {
            if (!declared && [...body.childNodes].some(node => node !== pre && (
                node.nodeType === Node.TEXT_NODE ? /\S/u.test(node.data) :
                node.nodeType === Node.ELEMENT_NODE && !node.matches('script,style,noscript,template') && visible(node)
            ))) return null;
            source = pre.childElementCount ? pre.innerText : pre.textContent;
        } else if (!body.firstElementChild && visible(body)) {
            source = body.textContent;
        } else return null;
        if (declared) return source;
        // A standalone PRE or plain-text response can be JSON. Preserve the source spelling, including large integers.
        const root = pre || body;
        let check = jsonChecks.get(root);
        if (!check || check.source !== source) {
            check = { source, valid: false };
            if (/^\s*[\[{"\dtfn-]/u.test(source)) {
                try { JSON.parse(source); check.valid = true; } catch { /* Plain text or a code example. */ }
            }
            jsonChecks.set(root, check);
        }
        return check.valid ? source : null;
    }

    const isHigh = code => code >= 0xd800 && code <= 0xdbff;
    const isLow = code => code >= 0xdc00 && code <= 0xdfff;
    function readJson(source, requested) {
        let offset = Math.min(requested, source.length);
        if (isLow(source.charCodeAt(offset)) && isHigh(source.charCodeAt(offset - 1))) offset--;
        let end = Math.min(offset + chunkLimit, source.length);
        if (isHigh(source.charCodeAt(end - 1)) && isLow(source.charCodeAt(end))) end--;
        const result = { offset, length: source.length, text: source.slice(offset, end) };
        if (end < source.length) result.next_offset = end;
        return result;
    }

    function visibleTable(node, visible) {
        if (node.closest(excluded)) return false;
        if (visible(node)) return true;
        if (getComputedStyle(node).display !== 'contents') return false;
        for (const cell of node.querySelectorAll(cells)) {
            if (cell.closest(tables) === node && !cell.closest(excluded) && visible(cell)) return true;
        }
        return false;
    }

    globalThis.mineBrowserContent = (request, visible) => {
        const source = jsonSource(visible);
        if (source !== null) return { json_body: readJson(source, request.json_offset != null ? request.json_offset : 0) };
        const index = request.table_index != null ? request.table_index : 0;
        let count = 0, selected;
        for (const table of document.querySelectorAll(tables)) {
            if (!visibleTable(table, visible)) continue;
            if (count === index) selected = table;
            count++;
        }
        if (!count) return {};
        return selected ? { table_count: count, table: readTable(selected, index, request, visible) } : { table_count: count };
    };
})();
