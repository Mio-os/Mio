// All frame data and commands travel through the isolated WebMessage world. Public
// window messages only discover adjacent WindowProxies, including across origins.
function browserFrameTree(api) {
    const children = new Map(), remotes = new Map(), requests = new Map();
    const root = window === window.top;
    let parent, picking = false;
    const online = () => api.post({ event: 'frameOnline' });
    const send = (to, body) => api.post({ event: 'frameRelay', to, body });
    const tell = (peer, body) => send(peer.id, { lease: peer.lease, ...body });

    // Indexed access and length are available on cross-origin WindowProxy objects.
    function path(view) {
        const parts = [];
        while (view !== window.top) {
            const outer = view ? view.parent : null;
            if (!outer || outer === view) return null;
            let index = 0;
            while (index < outer.length && outer[index] !== view) index++;
            if (index === outer.length) return null;
            parts.unshift(index);
            view = outer;
        }
        return parts.join('/');
    }

    function forget(peer) {
        for (const id of peer.ids.values()) remotes.delete(id);
        peer.ids.clear();
        peer.snapshot = null;
    }

    function remove(frame) {
        const peer = children.get(frame);
        if (peer) forget(peer);
        children.delete(frame);
    }

    const probe = frame => {
        if (frame.contentWindow) frame.contentWindow.postMessage({ mineBrowserDiscover: true }, '*');
    };
    function discover(peer) {
        peer.path = path(peer.frame.contentWindow);
        peer.lease = api.random();
        peer.checking = true;
        probe(peer.frame);
    }
    function scan() {
        for (const frame of children.keys()) if (!frame.isConnected) remove(frame);
        for (const frame of document.querySelectorAll('iframe')) {
            let peer = children.get(frame);
            if (!peer) {
                peer = { frame, ids: new Map() };
                children.set(frame, peer);
                discover(peer);
            } else if (peer.path !== path(frame.contentWindow)) discover(peer);
        }
    }

    function start() {
        online();
        if (!root) window.parent.postMessage({ mineBrowserPeer: api.channel() }, '*');
    }
    window.addEventListener('message', event => {
        if (event.data && event.data.mineBrowserDiscover === true && !root && event.source === window.parent) {
            start();
            return;
        }
        const id = event.data ? event.data.mineBrowserPeer : undefined;
        if (typeof id !== 'string' || id.length > 64) return;
        const frame = Array.from(document.querySelectorAll('iframe')).find(node => node.contentWindow === event.source);
        if (!frame) return;
        if (!children.has(frame)) scan();
        const peer = children.get(frame);
        online();
        if (!peer.checking && peer.id === id) return;
        send(id, { op: 'bind', path: path(frame.contentWindow), lease: peer.lease });
    });
    document.addEventListener('load', event => {
        const frame = event.target;
        if (frame.localName !== 'iframe') return;
        const peer = children.get(frame);
        if (peer) discover(peer);
        else scan();
        api.changed();
    }, true);

    // Map child viewport fractions through the embedding element's content box.
    function projection(frame) {
        const rect = api.bounds(frame);
        if (!rect) return null;
        const view = api.viewport();
        if (rect.right <= view.left || rect.left >= view.right || rect.bottom <= view.top || rect.top >= view.bottom) {
            return () => ({ visibility: 'offscreen', points: [] });
        }
        const style = getComputedStyle(frame);
        // The bounding box represents viewport axes only for translation and positive scale.
        // Keep controls discoverable on other CSS transforms; their projected hit point is unknown.
        for (let node = frame; node; node = node.parentElement) {
            const css = node === frame ? style : getComputedStyle(node);
            const matrix = css.transform && css.transform !== 'none' && new DOMMatrixReadOnly(css.transform);
            if ((matrix && (!matrix.is2D || matrix.b || matrix.c || matrix.a <= 0 || matrix.d <= 0)) ||
                (css.perspective && css.perspective !== 'none') || (css.rotate && css.rotate !== 'none' && css.rotate !== '0deg') ||
                (css.offsetPath && css.offsetPath !== 'none') || (css.scale || '').split(/\s+/).some(value => parseFloat(value) <= 0)) {
                return item => ({ visibility: item.visibility === 'offscreen' ? 'offscreen' : 'covered', points: [], manual: true });
            }
        }
        const scaleX = rect.width / frame.offsetWidth, scaleY = rect.height / frame.offsetHeight;
        const inset = name => parseFloat(style[name]) || 0;
        const x0 = rect.left + (frame.clientLeft + inset('paddingLeft')) * scaleX;
        const y0 = rect.top + (frame.clientTop + inset('paddingTop')) * scaleY;
        const width = (frame.clientWidth - inset('paddingLeft') - inset('paddingRight')) * scaleX;
        const height = (frame.clientHeight - inset('paddingTop') - inset('paddingBottom')) * scaleY;
        return item => {
            const points = [], inner = [];
            if (item.visibility !== 'visible') return { visibility: item.visibility, points };
            let visibility = 'offscreen';
            for (const [u, v] of item.points) {
                const x = x0 + u * width, y = y0 + v * height;
                if (x < view.left || x >= view.right || y < view.top || y >= view.bottom) continue;
                visibility = 'covered';
                if (document.elementFromPoint(x, y) === frame) {
                    points.push([x / innerWidth, y / innerHeight]);
                    inner.push([u, v]);
                }
            }
            return { visibility: points.length ? 'visible' : visibility, points, inner };
        };
    }

    function collect(visible, loaded) {
        for (const peer of children.values()) {
            if (peer.checking || !peer.snapshot) continue;
            const project = projection(peer.frame);
            if (!project) continue;
            const title = api.text(peer.frame.title || peer.frame.name || peer.origin);
            const prefix = 'iframe ' + title;
            for (const item of peer.snapshot.elements) {
                const geometry = project(item);
                const list = geometry.visibility === 'offscreen' ? loaded : visible;
                if (list.length >= 180 || geometry.visibility === 'hidden') continue;
                let id = peer.ids.get(item.id);
                if (!id) {
                    id = api.next();
                    peer.ids.set(item.id, id);
                    remotes.set(id, { peer, localId: item.id });
                }
                list.push({ ...item, visibility: geometry.visibility, points: geometry.points, manual: item.manual || !!geometry.manual,
                    id, frameOrigin: item.frameOrigin || peer.origin,
                    region: api.text(item.region ? prefix + ' / ' + item.region : prefix, 320) });
            }
        }
    }

    function snapshot(snap) {
        if (root) {
            const elements = snap.elements.map(({ points, ...item }) => item);
            api.post({ event: 'snapshot', ...snap, elements });
        } else if (parent) {
            tell(parent, { op: 'snapshot', path: path(window), origin: window.origin || location.origin,
                snap: { documentId: snap.documentId, revision: snap.revision, elements: snap.elements } });
        }
    }

    function request(peer, command) {
        const rid = api.random();
        return new Promise(resolve => {
            const timer = setTimeout(() => {
                requests.delete(rid);
                resolve({ status: command.op === 'act' ? 'result_unconfirmed' : 'stale_target' });
            }, 1300);
            requests.set(rid, { peer, done: result => { clearTimeout(timer); resolve(result); } });
            tell(peer, { op: 'request', rid, requestId: command.request, command });
        });
    }

    async function measure(id, requestId) {
        const target = remotes.get(id);
        if (!target) return api.measure(id);
        const { peer } = target;
        if (peer.checking) return { status: 'stale_target' };
        if (!peer.frame.isConnected) return { status: 'stale_target' };
        if (!api.bounds(peer.frame)) return { status: 'hidden' };
        peer.frame.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        const reply = await request(peer, { op: 'measure', id: target.localId, documentId: peer.snapshot.documentId, request: requestId });
        if (remotes.get(id) !== target) return { status: 'stale_target' };
        if (reply.status !== 'visible') return reply;
        const project = projection(peer.frame);
        if (!project || peer.checking) return { status: 'hidden' };
        const geo = project(reply);
        if (geo.manual) return { status: 'needs_user' };
        return { status: geo.visibility, ...geo };
    }

    async function act(command) {
        const target = remotes.get(command.id);
        if (!target || command.documentId !== api.document()) return { status: 'stale_target' };
        const geometry = await measure(command.id, command.request);
        if (geometry.status !== 'visible') return { status: geometry.status === 'offscreen' ? 'covered' : geometry.status };
        if (remotes.get(command.id) !== target || !target.peer.frame.isConnected || command.documentId !== api.document()) {
            return { status: 'stale_target' };
        }
        if (!api.active()) return { status: 'manual_control' };
        const index = command.point ? geometry.points.findIndex(([x, y]) =>
            Math.abs(x - command.point[0]) * innerWidth < 1 && Math.abs(y - command.point[1]) * innerHeight < 1) : 0;
        if (index < 0) return { status: 'covered' };
        const reply = await request(target.peer, { ...command, op: 'act', id: target.localId,
            documentId: target.peer.snapshot.documentId, point: geometry.inner[index] });
        if (reply.frameWait) reply.frameWait.hops.unshift(target.peer.id);
        return reply;
    }

    async function wait(route, phrase) {
        if (!route.hops.length) return route.documentId === api.document() ? api.wait(phrase) : undefined;
        const [first, ...rest] = route.hops;
        const peer = Array.from(children.values()).find(child => child.id === first && child.frame.isConnected);
        if (!peer || !peer.snapshot || peer.checking) return undefined;
        const response = await request(peer, { op: 'wait', route: { documentId: route.documentId, hops: rest }, phrase });
        return response.present;
    }

    function display(enabled, id) {
        picking = enabled;
        for (const peer of children.values()) {
            if (!peer.id) continue;
            const target = remotes.get(id);
            const childId = target && target.peer === peer ? target.localId : 0;
            if (childId) peer.frame.scrollIntoView({ block: 'nearest', inline: 'nearest' });
            tell(peer, { op: 'display', picking, id: childId, documentId: peer.snapshot ? peer.snapshot.documentId : undefined });
        }
    }

    function picked(id) {
        api.picked(id);
        if (root) api.post({ event: 'picked', documentId: api.document(), id });
        else if (parent) tell(parent, { op: 'picked', documentId: api.document(), id });
    }

    async function receive(from, body) {
        if (body.op === 'bind') {
            if (root || body.path == null || path(window) !== body.path) return;
            parent = { id: from, lease: body.lease };
            scan();
            api.publish(true);
            return;
        }
        if (parent && parent.id === from && parent.lease === body.lease) {
            if (body.op === 'display') api.display(body.picking, body.documentId === api.document() && body.id);
            if (body.op !== 'request') return;
            const cmd = body.command;
            let result = { status: 'stale_target' };
            api.sync();
            if (cmd.op === 'wait') {
                result = { present: await wait(cmd.route, cmd.phrase) };
            } else if (cmd.documentId === api.document()) {
                try {
                    if (cmd.op === 'measure') result = await measure(cmd.id, cmd.request);
                    if (cmd.op === 'act') {
                        if (remotes.has(cmd.id) || !cmd.waitText) result = await api.act(cmd);
                        else {
                            const present = api.wait(cmd.waitText);
                            result = await api.act(cmd);
                            result.waitTextPresentBefore = present;
                            result.frameWait = { hops: [], documentId: cmd.documentId };
                        }
                    }
                }
                catch (_) { result = { status: 'failed' }; }
            }
            if (result.form) api.publish();
            send(from, { op: 'result', rid: body.rid, lease: body.lease, result });
            api.schedule();
            return;
        }
        const peer = Array.from(children.values()).find(child => child.lease === body.lease && child.frame.isConnected);
        if (!peer) return;
        if (body.op === 'snapshot') {
            if (body.path == null || body.path !== path(peer.frame.contentWindow)) return;
            if (peer.id !== from || (peer.snapshot ? peer.snapshot.documentId : undefined) !== body.snap.documentId) forget(peer);
            peer.origin = body.origin;
            peer.id = from;
            peer.snapshot = body.snap;
            peer.checking = false;
            const current = new Set(body.snap.elements.map(item => item.id));
            for (const [localId, id] of peer.ids) if (!current.has(localId)) {
                peer.ids.delete(localId);
                remotes.delete(id);
            }
            api.changed();
            if (picking) tell(peer, { op: 'display', picking, documentId: body.snap.documentId });
        } else if (peer.id === from && body.op === 'result') {
            const pending = requests.get(body.rid);
            if (!pending || pending.peer !== peer) return;
            requests.delete(body.rid);
            pending.done(body.result);
        } else if (peer.id === from && body.op === 'picked' && peer.snapshot && peer.snapshot.documentId === body.documentId) {
            api.publish(true);
            if (peer.ids.has(body.id)) picked(peer.ids.get(body.id));
        } else if (peer.id === from && body.op === 'withdraw') {
            forget(peer);
            api.changed();
        }
    }

    function reset() {
        for (const peer of children.values()) forget(peer);
        children.clear();
        scan();
    }
    window.addEventListener('pagehide', () => {
        if (parent) tell(parent, { op: 'withdraw' });
        api.post({ event: 'frameOffline' });
        parent = null;
    });
    return { root, start, scan, collect, snapshot, receive, act, wait, display, picked, reset, has: id => remotes.has(id) };
}
