(() => {
    const bridge = globalThis.mineBrowser;
    const readContent = globalThis.mineBrowserContent;
    if (!bridge) return;
    const newDocumentId = () => Array.from(crypto.getRandomValues(new Uint32Array(3)), n => n.toString(36)).join('-');
    const currentNavKey = () => (window.navigation && window.navigation.currentEntry) ? window.navigation.currentEntry.key : undefined;
    let documentId = newDocumentId();
    let channelId = documentId;
    let indexedUrl = location.href, indexedEntry = currentNavKey();
    const selector = 'button,a[href],input:not([type=hidden]),textarea,select,[contenteditable]:not([contenteditable=false]),[role=button],[role=link],[role=textbox],[role=searchbox],[role=checkbox],[role=radio],[role=switch],[role=combobox],[role=tab],[role=menuitem]';
    const regions = 'dialog,[role=dialog],form,header,nav,main,section,article,aside,footer,[role=region]';
    const pageTextSelector = 'h1,h2,h3,h4,h5,h6,p,pre,blockquote,li,dt,dd,legend,[role=status],[role=alert],[role=code],.react-code-line-contents';
    const readonlyCodeSelector = 'textarea[readonly],textarea#read-only-cursor-text-area,textarea[data-testid="read-only-cursor-text-area"],textarea[aria-label*="file content" i]';
    const toggleRoles = ['checkbox', 'radio', 'switch'];
    const text = (value, size = 110) => (value || '').replace(/\s+/g, ' ').trim().slice(0, size);
    const byId = new Map();
    let identity = new WeakMap();
    let next = 0, revision = 0, dirty = true, timer, zeroViewportRetries = 0, candidates = [];
    let selecting = false, showNumbers = false, manual = false, selected = 0, highlight, previous = '';
    const badgeTheme = { bg: '#172538', selectedBg: '#005a55', fg: '#ffffff', border: '#ffffff', radius: '5px' };

    function applyBadgeTheme(theme) {
        if (!theme || typeof theme !== 'object') return;
        if (typeof theme.bg === 'string' && theme.bg) badgeTheme.bg = theme.bg;
        if (typeof theme.selectedBg === 'string' && theme.selectedBg) badgeTheme.selectedBg = theme.selectedBg;
        if (typeof theme.fg === 'string' && theme.fg) badgeTheme.fg = theme.fg;
        if (typeof theme.border === 'string' && theme.border) badgeTheme.border = theme.border;
        if (typeof theme.radius === 'string' && theme.radius) badgeTheme.radius = theme.radius;
    }

    function syncTargets(force = false) {
        const url = location.href, entry = currentNavKey();
        if (!force && indexedUrl === url && indexedEntry === entry) return;
        indexedUrl = url;
        indexedEntry = entry;
        documentId = newDocumentId();
        identity = new WeakMap();
        byId.clear();
        next = 0;
        selected = 0;
        selecting = false;
        dirty = true;
        frames.reset();
    }

    function labelText(element) {
        const copy = element.cloneNode(true);
        copy.querySelectorAll(selector).forEach(control => control.remove());
        return copy.textContent;
    }

    function label(node, useText = true) {
        const labelledAttr = node.getAttribute('aria-labelledby');
        const labelled = labelledAttr ? labelledAttr.trim().split(/\s+/).map(id => {
            const el = document.getElementById(id);
            return el ? el.textContent : '';
        }).join(' ') : '';
        const nativeLabel = node.labels && Array.from(node.labels, labelText).join(' ');
        return text(labelled) || text(node.getAttribute('aria-label')) || text(nativeLabel) ||
            (useText ? text(node.textContent) : '') || text(node.getAttribute('placeholder')) ||
            text(node.getAttribute('title')) || text(node.getAttribute('alt')) || text(node.getAttribute('name'));
    }

    function describe(node) {
        const tag = node.localName, type = node.type, role = node.getAttribute('role');
        const secret = tag === 'input' && ['password', 'file'].includes(type);
        const toggleType = toggleRoles.includes(role) ? role :
            tag === 'input' && type === 'checkbox' ? (node.hasAttribute('switch') ? 'switch' : 'checkbox') :
            tag === 'input' && type === 'radio' ? 'radio' : undefined;
        const actionInput = node.isContentEditable || tag === 'textarea' || role === 'textbox' || role === 'searchbox' ||
            (tag === 'input' && ['text', 'email', 'url', 'search', 'tel', 'number', 'password', 'file'].includes(type));
        const kind = actionInput ? 'input' : tag === 'select' || role === 'combobox' ? 'select' :
            toggleType ? 'toggle' :
            tag === 'a' || role === 'link' ? 'link' : 'button';
        const parent = node.parentElement ? node.parentElement.closest(regions) : null;
        const parentHeading = parent ? parent.querySelector('h1,h2,h3,legend') : null;
        const region = parent && (label(parent, false) || text(parentHeading ? parentHeading.textContent : '') || parent.localName);
        const name = label(node, kind !== 'input' && kind !== 'select') ||
            (tag === 'input' && ['button', 'submit', 'reset'].includes(type) ? text(node.value) : '');
        const key = JSON.stringify([kind, name, region, type, role, toggleType, node.getAttribute('href')]);
        return { kind, name, region: region || '', key, manual: secret, toggleType };
    }

    function number(node, info) {
        const old = identity.get(node);
        if (old && old.key === info.key && byId.has(old.id)) return old.id;
        if (old) byId.delete(old.id);
        const entry = { id: ++next, key: info.key, node };
        identity.set(node, entry);
        byId.set(entry.id, entry);
        return entry.id;
    }

    function bounds(node) {
        if (node.closest('[hidden],[inert],[aria-hidden=true]')) return null;
        if (node.checkVisibility && !node.checkVisibility({ opacityProperty: true, visibilityProperty: true })) return null;
        const style = getComputedStyle(node);
        if (style.visibility !== 'visible' || style.opacity === '0' || !node.getClientRects().length) return null;
        const rect = node.getBoundingClientRect();
        return rect.width > 0 && rect.height > 0 ? rect : null;
    }

    function viewport() {
        const view = window.visualViewport;
        const left = view && view.offsetLeft != null ? view.offsetLeft : 0;
        const top = view && view.offsetTop != null ? view.offsetTop : 0;
        const docEl = document.documentElement;
        const width = (view && view.width) || innerWidth || (docEl ? docEl.clientWidth : 0) || 0;
        const height = (view && view.height) || innerHeight || (docEl ? docEl.clientHeight : 0) || 0;
        return { left, top, right: left + width, bottom: top + height };
    }

    function geometry(node, rect, view, includePoints) {
        const left = Math.max(view.left, rect.left), top = Math.max(view.top, rect.top);
        const right = Math.min(view.right, rect.right), bottom = Math.min(view.bottom, rect.bottom);
        const points = [];
        if (right <= left || bottom <= top) return { visibility: 'offscreen', points };
        for (const [x, y] of [[.5,.5],[.18,.5],[.82,.5],[.5,.18],[.5,.82]]) {
            const cx = left + (right - left) * x, cy = top + (bottom - top) * y;
            const front = document.elementFromPoint(cx, cy);
            const frontLabel = front ? front.closest('label') : null;
            if (front && (node.contains(front) || (frontLabel && frontLabel.control === node))) {
                if (!includePoints) return { visibility: 'visible', points };
                points.push([cx / innerWidth, cy / innerHeight]);
            }
        }
        return { visibility: points.length ? 'visible' : 'covered', points };
    }

    const disabled = node => node.matches(':disabled') || !!node.closest('[aria-disabled=true]');

    function toggleState(node, toggleType) {
        if (node.localName === 'input' && (node.type === 'checkbox' || node.type === 'radio')) {
            return { checked: node.checked, indeterminate: toggleType === 'checkbox' && node.indeterminate };
        }
        const checked = node.getAttribute('aria-checked');
        if (checked === 'true' || checked === 'false') return { checked: checked === 'true' };
        if (checked === 'mixed' && toggleType === 'checkbox') return { indeterminate: true };
        if (checked === 'mixed' && toggleType === 'switch') return { checked: false };
        return {};
    }

    function scan() {
        for (const [id, entry] of byId) if (!entry.node.isConnected) byId.delete(id);
        candidates = document.querySelectorAll(selector);
        frames.scan();
        dirty = false;
    }

    function publish(force = false) {
        if (!document.body) return;
        syncTargets();
        const view = viewport();
        // Android WebView 首帧尚未完成布局时视口为 0x0，延后重试避免将首屏元素全部误标为 offscreen。
        if (frames.root && (view.right - view.left <= 0 || view.bottom - view.top <= 0) && zeroViewportRetries < 10) {
            zeroViewportRetries++;
            if (!timer) timer = setTimeout(() => { timer = null; publish(force); }, 80);
            return;
        }
        zeroViewportRetries = 0;
        if (dirty) scan();
        const visible = [], loaded = [];
        for (const node of candidates) {
            const rect = bounds(node);
            if (!rect) continue;
            const { visibility, points } = geometry(node, rect, view, !frames.root);
            const list = visibility === 'offscreen' ? loaded : visible;
            if (list.length >= 180) continue;
            const info = describe(node);
            const id = number(node, info);
            const item = { id, kind: info.kind, name: info.name, region: info.region, visibility,
                disabled: disabled(node), manual: info.manual, points };
            if (info.kind === 'toggle') {
                item.toggleType = info.toggleType;
                Object.assign(item, toggleState(node, info.toggleType));
            }
            list.push(item);
        }
        frames.collect(visible, loaded);
        const elements = visible.concat(loaded);
        if (frames.root) draw(visible);
        const snapshot = { documentId, url: location.href, title: text(document.title, 160), elements, revision };
        const key = JSON.stringify(snapshot);
        if (force || key !== previous) {
            previous = key;
            frames.snapshot(snapshot);
        }
    }

    function draw(visible) {
        if (!showNumbers && !selected) {
            if (highlight) highlight.remove();
            return;
        }
        if (!highlight) {
            highlight = document.createElement('div');
            highlight.setAttribute('aria-hidden', 'true');
            highlight.style.cssText = 'position:fixed;top:0;right:0;bottom:0;left:0;pointer-events:none;z-index:2147483647;overflow:hidden';
        }
        if (!highlight.isConnected) document.documentElement.append(highlight);
        const fragment = document.createDocumentFragment();
        for (const item of visible.filter(item => item.visibility === 'visible' && (showNumbers || item.id === selected)).slice(0, 40)) {
            const point = item.points[0];
            const entry = byId.get(item.id);
            const rect = (entry && entry.node.getBoundingClientRect()) ||
                { left: point[0] * innerWidth, top: point[1] * innerHeight };
            const badge = document.createElement('span');
            badge.style.position = 'absolute';
            badge.style.left = `${Math.max(0, rect.left)}px`;
            badge.style.top = `${Math.max(0, rect.top)}px`;
            badge.style.color = badgeTheme.fg;
            badge.style.backgroundColor = item.id === selected ? badgeTheme.selectedBg : badgeTheme.bg;
            badge.style.borderWidth = '1px';
            badge.style.borderStyle = 'solid';
            badge.style.borderColor = badgeTheme.border;
            badge.style.borderRadius = badgeTheme.radius;
            badge.style.padding = '2px 4px';
            badge.style.fontWeight = '700';
            badge.style.fontSize = '11px';
            badge.style.fontFamily = 'sans-serif';
            badge.textContent = item.id;
            fragment.append(badge);
        }
        while (highlight.firstChild) highlight.removeChild(highlight.firstChild);
        highlight.appendChild(fragment);
    }

    function resolve(command) {
        const entry = command.documentId === documentId && byId.get(command.id);
        if (!entry || !entry.node.isConnected || !entry.node.matches(selector)) return null;
        return describe(entry.node).key === entry.key ? entry.node : null;
    }

    function matchesNeedle(candidate, needle, exact) {
        const a = text(candidate, 500).toLowerCase();
        const b = text(needle, 500).toLowerCase();
        if (!b) return true;
        return exact ? a === b : a.includes(b);
    }

    function locatorScope(within) {
        if (!within) return document;
        try {
            const el = document.querySelector(within);
            if (el) return el;
        } catch (_) {}
        return document;
    }

    function resolveLocator(loc) {
        if (!loc || typeof loc !== 'object') return null;
        const by = (loc.by || '').toLowerCase();
        const needle = loc.value != null ? loc.value : '';
        const exact = !!loc.exact;
        const index = Math.max(0, Number(loc.index) || 0);
        const root = locatorScope(loc.within);
        const withinRegion = loc.within && root === document ? loc.within.toLowerCase() : '';
        const inRegion = node => !withinRegion || describe(node).region.toLowerCase().includes(withinRegion);
        let matches = [];
        if (by === 'css') {
            try {
                matches = Array.from(root.querySelectorAll(needle)).filter(n => bounds(n) && inRegion(n));
            } catch (_) { return null; }
        } else if (by === 'role') {
            const wantRole = (loc.role || '').toLowerCase();
            for (const node of root.querySelectorAll(selector)) {
                if (!bounds(node) || !inRegion(node)) continue;
                const info = describe(node);
                const explicit = (node.getAttribute('role') || '').toLowerCase();
                const roleMatch = !wantRole || explicit === wantRole || info.kind === wantRole || info.toggleType === wantRole ||
                    (wantRole === 'textbox' && info.kind === 'input');
                if (roleMatch && matchesNeedle(info.name, needle, exact)) matches.push(node);
            }
        } else if (by === 'label') {
            for (const node of root.querySelectorAll(selector)) {
                if (!bounds(node) || !inRegion(node)) continue;
                if (matchesNeedle(label(node), needle, exact)) matches.push(node);
            }
        } else if (by === 'placeholder') {
            for (const node of root.querySelectorAll('input,textarea,[placeholder]')) {
                if (!bounds(node) || !inRegion(node)) continue;
                const ph = node.getAttribute('placeholder') || '';
                if (ph && matchesNeedle(ph, needle, exact)) matches.push(node);
            }
        } else if (by === 'text') {
            const controls = Array.from(root.querySelectorAll(selector))
                .filter(n => bounds(n) && inRegion(n) && matchesNeedle(describe(n).name || n.innerText || n.textContent, needle, exact));
            if (controls.length) {
                matches = controls;
            } else {
                const all = Array.from(root.querySelectorAll('a,button,label,span,div,p,li,h1,h2,h3,h4,h5,h6,td,th'))
                    .filter(n => bounds(n) && inRegion(n) && matchesNeedle(n.innerText != null ? n.innerText : n.textContent, needle, exact));
                // 优先取最内层叶子元素，避免命中整页容器 div。
                matches = all.filter(n => !all.some(other => other !== n && n.contains(other)));
            }
        }
        return matches[index] || null;
    }

    async function verifyFormValue(node, command, expected, read) {
        node.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
        node.dispatchEvent(new Event('change', { bubbles: true }));
        // Read on the next task so synchronous handlers and their microtasks have run.
        await new Promise(done => setTimeout(done, 0));
        syncTargets();
        const stillValid = command.locator ? node.isConnected : resolve(command) === node;
        if (!stillValid) return { status: 'result_unconfirmed' };
        return { status: 'dispatched', form: read(node, expected) };
    }

    function fill(node, command) {
        if (node.readOnly) return { status: 'unsupported_action' };
        const editable = node.isContentEditable;
        const textarea = node instanceof HTMLTextAreaElement;
        let expected = command.value;
        if (editable) node.textContent = expected;
        else if (describe(node).kind === 'input' && (node instanceof HTMLInputElement || textarea)) {
            const prototype = textarea ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
            if (textarea) expected = expected.replace(/\r\n?/g, '\n');
            Object.getOwnPropertyDescriptor(prototype, 'value').set.call(node, expected);
        } else return { status: 'unsupported_action' };
        return verifyFormValue(node, command, expected, (field, value) => ({
            verified: (editable ? field.textContent : field.value) === value,
        }));
    }

    function select(node, command) {
        const matches = Array.from(node.options).filter(option =>
            option.value === command.value || text(option.label) === command.value);
        if (!matches.length) return { status: 'option_not_found' };
        const available = matches.filter(option => !option.matches(':disabled'));
        if (!available.length) return { status: 'disabled' };
        if (available.length > 1) return { status: 'option_not_unique' };
        const option = available[0];
        const expected = { value: option.value, label: option.label };
        node.selectedIndex = option.index;
        return verifyFormValue(node, command, expected, (field, chosen) => {
            const current = field.options[field.selectedIndex];
            return {
                verified: !!(current && current.value === chosen.value && current.label === chosen.label),
                selectedValue: current ? current.value : undefined,
                selectedLabel: current && text(current.label),
            };
        });
    }

    function measure(id) {
        const node = resolve({ id, documentId });
        if (!node) return { status: 'stale_target' };
        let rect = bounds(node);
        if (!rect) return { status: 'hidden' };
        if (geometry(node, rect, viewport()).visibility === 'offscreen') {
            node.scrollIntoView({ block: 'center', inline: 'nearest' });
            rect = bounds(node);
            if (!rect) return { status: 'hidden' };
        }
        const geo = geometry(node, rect, viewport(), true);
        return { status: geo.visibility, ...geo };
    }

    function scrollPosition() {
        const root = document.scrollingElement || document.documentElement, view = window.visualViewport;
        const height = view && view.height != null ? view.height : (root.clientHeight || innerHeight);
        return { y: view && view.pageTop != null ? view.pageTop : window.scrollY, max: Math.max(0, root.scrollHeight - height) };
    }

    async function scrollPage(direction) {
        const source = documentId, before = scrollPosition();
        const start = performance.now();
        let last = before, changedAt = start;
        if (direction === 'top') window.scrollTo({ top: 0 });
        else if (direction === 'bottom') window.scrollTo({ top: Math.max(before.max, (document.scrollingElement || document.documentElement).scrollHeight) });
        else window.scrollBy({ top: innerHeight * .8 * (direction === 'up' ? -1 : 1) });
        // The page may use smooth scrolling, snapping, or grow as it scrolls.
        // Sample the visible position and extent together without dispatching a second scroll.
        for (;;) {
            await new Promise(done => setTimeout(done, 32));
            syncTargets();
            if (source !== documentId || manual || selecting) return { status: 'result_unconfirmed' };
            const now = performance.now(), current = scrollPosition();
            if (current.y !== last.y || current.max !== last.max) changedAt = now;
            last = current;
            const settled = now - changedAt >= 100;
            if (settled || now - start >= 900) {
                return { status: 'dispatched', scrollDocument: source, scroll_result: {
                    unit: 'css_px', before_y: before.y, after_y: current.y, delta_y: current.y - before.y,
                    max_y: current.max, at_top: current.y <= 0, at_bottom: current.max - current.y < 1, settled,
                } };
            }
        }
    }

    async function act(command) {
        syncTargets();
        if (command.action === 'scroll') return scrollPage(command.direction);
        if (command.action === 'scroll_to' && !command.id && !command.locator) return scrollPage(command.direction || 'top');
        if (!command.locator && frames.has(command.id)) return frames.act(command);
        const node = command.locator ? resolveLocator(command.locator) : resolve(command);
        if (!node) return { status: command.locator ? 'locator_not_found' : 'stale_target' };
        if (command.action === 'scroll_to') {
            const source = documentId, before = scrollPosition();
            node.scrollIntoView({ block: 'center', inline: 'nearest' });
            await new Promise(done => setTimeout(done, 60));
            const current = scrollPosition();
            return { status: 'dispatched', scrollDocument: source, scroll_result: {
                unit: 'css_px', before_y: before.y, after_y: current.y, delta_y: current.y - before.y,
                max_y: current.max, at_top: current.y <= 0, at_bottom: current.max - current.y < 1, settled: true,
            } };
        }
        if (disabled(node)) return { status: 'disabled' };
        if (command.action !== 'hover' && describe(node).manual) return { status: 'needs_user' };
        let rect = bounds(node);
        if (!rect) return { status: 'hidden' };
        if (geometry(node, rect, viewport()).visibility === 'offscreen') node.scrollIntoView({ block: 'center', inline: 'nearest' });
        rect = bounds(node);
        const geo = rect ? geometry(node, rect, viewport(), true) : null;
        if (!rect || geo.visibility !== 'visible') {
            return { status: document.hidden ? 'needs_visible_page' : 'covered' };
        }
        if (command.point) {
            const [u, v] = command.point;
            const front = document.elementFromPoint(u * innerWidth, v * innerHeight);
            const frontLabel = front ? front.closest('label') : null;
            if (!front || (!node.contains(front) && (!frontLabel || frontLabel.control !== node))) return { status: 'covered' };
        }
        if (command.action === 'hover') {
            const cx = rect.left + rect.width / 2, cy = rect.top + rect.height / 2;
            const init = { bubbles: true, cancelable: true, clientX: cx, clientY: cy };
            for (const type of ['pointerover', 'pointerenter', 'mouseover', 'mouseenter', 'mousemove']) {
                try { node.dispatchEvent(new MouseEvent(type, init)); } catch (_) {}
            }
            return { status: 'dispatched' };
        }
        if (command.action === 'clear') return fill(node, { ...command, value: '' });
        if (command.action === 'click') {
            if (typeof node.click !== 'function') return { status: 'needs_user' };
            // A link can repaint the outgoing document before WebView receives its first navigation callback.
            const link = node.closest('a[href],area[href]');
            const baseTargetEl = document.querySelector('base[target]');
            const target = (link && link.getAttribute('target')) || (baseTargetEl && baseTargetEl.target) || '_self';
            const topTarget = target.toLowerCase() === '_top' || (target.toLowerCase() === '_parent' && window.parent === window.top) ||
                (frames.root && (target.toLowerCase() === '_self' || target === window.name));
            const followsLink = link && topTarget && !link.hasAttribute('download') &&
                ['http:', 'https:'].includes(link.protocol) && link.href !== location.href;
            // 顶层可见点击优先交由 Android 原生 MotionEvent 派发，获得 isTrusted=true 与真实 User Activation（防历史干预跳过）。
            if (command.nativeTap && frames.root && !document.hidden && geo.points.length) {
                return { status: 'native_tap_ready', point: geo.points[0], topNavigationExpected: !!followsLink };
            }
            let clickEvent, navigationEvent;
            const captureClick = event => { if (event.target === node) clickEvent = event; };
            const captureNavigation = event => { navigationEvent = event; };
            if (followsLink) window.addEventListener('click', captureClick, true);
            if (frames.root && window.navigation) window.navigation.addEventListener('navigate', captureNavigation);
            try { node.click(); }
            finally {
                if (followsLink) window.removeEventListener('click', captureClick, true);
                if (frames.root && window.navigation) window.navigation.removeEventListener('navigate', captureNavigation);
            }
            const expectsNavigation = (navigationEvent && !navigationEvent.defaultPrevented) || (followsLink && !(clickEvent && clickEvent.defaultPrevented));
            return { status: 'dispatched', topNavigationExpected: !!expectsNavigation };
        }
        if (command.action === 'fill') return fill(node, command);
        if (command.action === 'select' && node instanceof HTMLSelectElement) return select(node, command);
        return { status: 'unsupported_action' };
    }

    const isReadableText = node => !node.isContentEditable && !node.querySelector('[contenteditable]') && bounds(node);

    function standalonePlainText() {
        const body = document.body;
        if (!body) return null;
        const mime = (document.contentType || '').toLowerCase().split(';')[0].trim();
        const isPlainMime = mime && mime !== 'text/html' && mime !== 'application/xhtml+xml' &&
            (mime.startsWith('text/') || mime === 'application/javascript' || mime === 'application/xml');
        const pre = body.querySelector(':scope > pre');
        if (pre) {
            const hasOtherVisible = [...body.childNodes].some(node => node !== pre && (
                node.nodeType === Node.TEXT_NODE ? /\S/u.test(node.data) :
                node.nodeType === Node.ELEMENT_NODE && !node.matches('script,style,noscript,template') && bounds(node)
            ));
            if (isPlainMime || !hasOtherVisible) {
                const raw = pre.textContent || '';
                if (raw.trim()) return raw.slice(0, 12000);
            }
        } else if (isPlainMime && !body.firstElementChild) {
            const raw = body.textContent || '';
            if (raw.trim()) return raw.slice(0, 12000);
        }
        return null;
    }

    function readonlyCodeText() {
        const chunks = [];
        for (const area of document.querySelectorAll(readonlyCodeSelector)) {
            if (area.type === 'password') continue;
            const raw = (area.value || '').trim();
            if (raw) chunks.push(raw);
        }
        return chunks.join('\n').slice(0, 8000);
    }

    function pageText() {
        const plain = standalonePlainText();
        if (plain !== null) return plain;
        const matched = Array.from(document.querySelectorAll(pageTextSelector));
        const seen = new Set(matched);
        const lines = [];
        for (const node of matched) {
            if (lines.length >= 160) break;
            if (!isReadableText(node)) continue;
            // 跳过祖先已被同一选择器命中的子节点，避免 <li><p>...</p></li> 重复拼接。
            let p = node.parentElement, dup = false;
            while (p) { if (seen.has(p)) { dup = true; break; } p = p.parentElement; }
            if (dup) continue;
            const content = node.localName === 'pre'
                ? (node.textContent || '').trim().slice(0, 4000)
                : text(node.innerText != null ? node.innerText : node.textContent, 360);
            if (content) lines.push(content);
        }
        let combined = lines.join('\n').slice(0, 8000);
        const code = readonlyCodeText();
        if (code && !combined.includes(code.slice(0, Math.min(80, code.length)))) {
            combined = (combined ? `${combined}\n\n[File content]\n${code}` : code).slice(0, 10000);
        }
        return combined;
    }

    function waitTextPresent(phrase) {
        if (!phrase || !document.body) return undefined;
        const needle = text(phrase, Infinity).toLowerCase();
        const plain = standalonePlainText();
        if (plain !== null && text(plain, Infinity).toLowerCase().includes(needle)) return true;
        for (const node of document.querySelectorAll(pageTextSelector)) {
            if (isReadableText(node) && text(node.innerText != null ? node.innerText : node.textContent, Infinity).toLowerCase().includes(needle)) return true;
        }
        const code = readonlyCodeText();
        if (code && text(code, Infinity).toLowerCase().includes(needle)) return true;
        return false;
    }

    const post = message => bridge.postMessage(JSON.stringify({ ...message, channelId }));
    function display(picking, id) {
        selecting = picking;
        if (id && (byId.has(id) || frames.has(id))) {
            selected = id;
            const targetEntry = byId.get(id);
            if (targetEntry) targetEntry.node.scrollIntoView({ block: 'center', inline: 'nearest' });
        }
        frames.display(picking, id);
        schedule();
    }
    const frames = browserFrameTree({
        post, viewport, bounds, text, act, publish, display, measure, schedule, sync: syncTargets, wait: waitTextPresent,
        channel: () => channelId, document: () => documentId, next: () => ++next, random: newDocumentId,
        changed: () => { revision++; schedule(); }, active: () => !selecting && !manual,
        picked: id => { selected = id; display(false); publish(true); },
    });
    function schedule() {
        if (timer) return;
        timer = setTimeout(() => { timer = null; publish(); }, 90);
    }

    bridge.onmessage = async ({ data }) => {
        const command = JSON.parse(data);
        if (command.op === 'frameRelay') {
            await frames.receive(command.from, command.body);
            return;
        }
        if (!frames.root) return;
        if (command.op === 'observe') {
            const present = command.frameWait ? await frames.wait(command.frameWait, command.waitText) : waitTextPresent(command.waitText);
            publish(true);
            const content = command.content && readContent ? readContent(command.content, bounds) : {};
            const fullText = pageText();
            const textOffset = Math.max(0, Number(command.textOffset) || 0);
            const textWindow = command.textOffset != null ? fullText.slice(textOffset, textOffset + 3600) : fullText;
            const nextTextOffset = command.textOffset != null && textOffset + 3600 < fullText.length ? textOffset + 3600 : undefined;
            post({ event: 'reply', request: command.request, documentId, result: {
                text: textWindow,
                text_total: fullText.length,
                ...(nextTextOffset != null ? { next_text_offset: nextTextOffset } : {}),
                waitTextPresent: present,
                ...content,
            } });
        } else if (command.op === 'wait_check') {
            const cond = command.condition;
            const val = command.value || '';
            let matched = false;
            if (cond === 'text_appear') matched = !!waitTextPresent(val);
            else if (cond === 'text_disappear') matched = !waitTextPresent(val);
            else if (cond === 'selector_appear' || cond === 'selector_disappear') {
                let exists = false;
                try {
                    const el = document.querySelector(val);
                    exists = !!(el && getComputedStyle(el).display !== 'none');
                } catch (_) {}
                matched = cond === 'selector_appear' ? exists : !exists;
            } else if (cond === 'url_contains') {
                matched = location.href.toLowerCase().includes(val.toLowerCase());
            }
            post({ event: 'reply', request: command.request, documentId, result: { matched, url: location.href } });
        } else if (command.op === 'act') {
            let result, presentBefore;
            try {
                if (command.action === 'scroll' || !frames.has(command.id)) presentBefore = waitTextPresent(command.waitText);
                result = await act(command);
            }
            catch (_) { result = { status: 'failed' }; }
            if (result.form || result.scroll_result) publish();
            post({ event: 'reply', request: command.request, documentId, result: { waitTextPresentBefore: presentBefore, ...result } });
            schedule();
        } else if (command.op === 'reindex') {
            if (!command.documentId || command.documentId === documentId) syncTargets(true);
            publish(true);
        } else if (command.op === 'snapshot') {
            dirty = true;
            publish(true);
        } else if (command.op === 'display' && command.documentId === documentId) {
            applyBadgeTheme(command.theme);
            showNumbers = command.numbers;
            manual = !!command.manual;
            display(command.picking, command.id);
        } else if (command.op === 'theme') {
            applyBadgeTheme(command.theme);
            schedule();
        }
    };

    const controlAt = source => {
        if (!source || typeof source.closest !== 'function') return null;
        const direct = source.closest(selector);
        if (direct) return direct;
        const lbl = source.closest('label');
        return lbl ? lbl.control : null;
    };
    for (const type of ['pointerdown', 'pointerup', 'touchstart', 'touchend', 'mousedown', 'mouseup']) {
        window.addEventListener(type, event => {
            if (!selecting || !event.isTrusted || !controlAt(event.target)) return;
            event.stopImmediatePropagation();
            if (type === 'mousedown') event.preventDefault();
        }, { capture: true, passive: type.startsWith('touch') });
    }

    window.addEventListener('click', event => {
        syncTargets();
        if (!selecting || !event.isTrusted) return;
        event.preventDefault();
        event.stopImmediatePropagation();
        const node = controlAt(event.target);
        if (!node) return;
        frames.picked(number(node, describe(node)));
    }, true);

    new MutationObserver(mutations => {
        if (mutations.every(change => change.target === highlight || (highlight && highlight.contains(change.target)) ||
            (change.target === document.documentElement &&
                [...change.addedNodes, ...change.removedNodes].every(node => node === highlight)))) return;
        dirty = true;
        revision++;
        schedule();
    }).observe(document, {
        subtree: true, childList: true, characterData: true, attributes: true,
        attributeFilter: ['class', 'style', 'role', 'type', 'href', 'hidden', 'inert', 'disabled', 'readonly',
            'checked', 'switch', 'contenteditable', 'aria-hidden', 'aria-disabled', 'aria-checked', 'aria-label',
            'aria-labelledby', 'placeholder', 'open', 'id', 'name'],
    });
    frames.start();
    if (document.readyState !== 'loading') publish(true);
    else document.addEventListener('DOMContentLoaded', () => publish(true), { once: true });
    window.addEventListener('load', () => { dirty = true; publish(true); });
    window.addEventListener('pageshow', event => {
        if (event.persisted) {
            syncTargets(true);
            channelId = documentId;
        }
        frames.start();
        publish(true);
    });
    if (window.navigation) window.navigation.addEventListener('currententrychange', () => { syncTargets(); schedule(); });
    window.addEventListener('popstate', () => { syncTargets(!(window.navigation && window.navigation.currentEntry)); schedule(); });
    window.addEventListener('scroll', schedule, { capture: true, passive: true });
    window.addEventListener('change', schedule, true);
    window.addEventListener('reset', schedule, true);
    window.addEventListener('resize', schedule);
    window.addEventListener('hashchange', schedule);
    if (window.visualViewport) {
        window.visualViewport.addEventListener('resize', schedule);
        window.visualViewport.addEventListener('scroll', schedule);
    }
})();
