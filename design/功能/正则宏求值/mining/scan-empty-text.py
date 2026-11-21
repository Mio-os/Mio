# scan-empty-text.py — 空文本守卫影响面扫描（一次性工具）：
# ST engine.js:393 `!rawString` → 空文本跳过全部脚本；Python 参照无此守卫（会对空文本跑
# re.sub，空匹配模式如 '.*'/'x*' 会插入替换串）。若素材存在「空 content 消息 × regex 脚本」
# 组合，则新增守卫会改变 Gate1(pipeline_golden)/Gate2(derive) 输出 → 必须实证为零命中。
import json, re, os, io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')

FIND_RE = re.compile(r'"(?:findRegex|find_regex|find)"\s*:\s*"((?:[^"\\]|\\.)*)"')

def unesc(f):
    try: return json.loads('"' + f + '"')
    except Exception: return f

print('=== pipeline_golden.json findRegex 值 ===')
pg = 'D:/Mine/MineChat/core/domain/src/test/resources/pipeline/pipeline_golden.json'
raw = open(pg, encoding='utf-8').read()
pats = [unesc(f) for f in FIND_RE.findall(raw)]
for p in pats: print(' ', repr(p))
data = json.load(open(pg, encoding='utf-8'))
def walk_empty(o, path, hits):
    if isinstance(o, dict):
        for k, v in o.items():
            if k in ('content', 'raw', 'text', 'message') and isinstance(v, str) and v == '':
                hits.append(path + '.' + k)
            walk_empty(v, path + '.' + k, hits)
    elif isinstance(o, list):
        for i, v in enumerate(o):
            walk_empty(v, '%s[%d]' % (path, i), hits)
hits = []
walk_empty(data, 'pg', hits)
print('  empty content/raw/text fields:', len(hits))
for h in hits[:30]: print('   ', h)

print()
print('=== derive-scratch 素材：regex 模式 × 空消息 content ===')
d = 'D:/Mine/MineChat/core/domain/build/derive-scratch'
for fn in sorted(os.listdir(d)):
    if not fn.endswith('.json'): continue
    p = os.path.join(d, fn)
    raw = open(p, encoding='utf-8', errors='replace').read()
    pats = [unesc(f) for f in FIND_RE.findall(raw)]
    if pats:
        print(' ', fn, 'patterns:')
        for x in pats: print('    ', repr(x[:80]))
    # 空 content 消息（聊天历史 mes 字段 / messages content 字段）
    empties = len(re.findall(r'"(?:mes|content)"\s*:\s*""', raw))
    print('  empty mes/content occurrences:', empties)
