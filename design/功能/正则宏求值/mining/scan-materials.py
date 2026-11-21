# scan-materials.py — 中性证明扫描（一次性工具）：
# parsePattern 重写（ST regexFromString 逐字复刻）前，扫描全部既有素材的 findRegex：
# 多行 / 空串 / 白名单外旗标 / (?P< Python 语法 / 替换串与 trim 宏 / 空文本用例。
# 全部干净 = Gate1(pipeline golden)+Gate2(derive 121772B) 对重写中性。
import json, re, os, io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')

FIND_RE = re.compile(r'"(?:findRegex|find_regex|find)"\s*:\s*"((?:[^"\\]|\\.)*)"')

def analyze(fv):
    issues = []
    if fv == '': issues.append('EMPTY')
    if '\n' in fv or '\r' in fv: issues.append('MULTILINE')
    m = re.match(r'^/(.*)/([a-zA-Z]*)$', fv, re.S)
    if m and m.group(2):
        fl = m.group(2)
        bad = [ch for ch in fl if ch not in 'gism']
        if bad: issues.append('flags=' + fl)
        if len(set(fl)) != len(fl): issues.append('dup-flags=' + fl)
    if '(?P' in fv: issues.append('PY-NAMED')
    return issues

def scan_file(p, label):
    raw = open(p, encoding='utf-8', errors='replace').read()
    finds = FIND_RE.findall(raw)
    report = []
    for f in finds:
        try: fv = json.loads('"' + f + '"')
        except Exception: fv = f
        iss = analyze(fv)
        if iss: report.append(repr(fv[:70]) + ':' + ','.join(iss))
    print(' ', label, '| find-count:', len(finds),
          ('| ISSUES: ' + '; '.join(report)) if report else '| clean')
    return finds

print('=== derive-scratch materials (Gate 2) ===')
d = 'D:/Mine/MineChat/core/domain/build/derive-scratch'
if os.path.isdir(d):
    for fn in sorted(os.listdir(d)):
        if fn.endswith('.json'):
            scan_file(os.path.join(d, fn), fn)
else:
    print('  derive-scratch NOT FOUND')

print()
print('=== core/domain test resources (Gate 1) ===')
res = 'D:/Mine/MineChat/core/domain/src/test/resources'
for root, dirs, files in os.walk(res):
    for fn in sorted(files):
        if not fn.endswith('.json'): continue
        p = os.path.join(root, fn)
        raw = open(p, encoding='utf-8', errors='replace').read()
        if not FIND_RE.search(raw): continue
        rel = os.path.relpath(p, res).replace(os.sep, '/')
        scan_file(p, rel)

print()
print('=== empty-content messages in pipeline_golden (空文本守卫影响面) ===')
pg = os.path.join(res, 'pipeline_golden.json')
if os.path.exists(pg):
    data = json.load(open(pg, encoding='utf-8'))
    def walk(o, path):
        hits = []
        if isinstance(o, dict):
            for k, v in o.items():
                if k in ('content', 'raw', 'text') and v == '':
                    hits.append(path + '.' + k)
                hits += walk(v, path + '.' + k)
        elif isinstance(o, list):
            for i, v in enumerate(o):
                hits += walk(v, path + '[' + str(i) + ']')
        return hits
    h = walk(data, 'pg')
    print('  empty content/raw/text fields:', len(h))
    for x in h[:20]: print('   ', x)
else:
    print('  pipeline_golden.json not at', pg, '- listing resources:')
    for root, dirs, files in os.walk(res):
        for fn in files:
            print('   ', os.path.relpath(os.path.join(root, fn), res).replace(os.sep, '/'))
