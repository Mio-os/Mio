# -*- coding: utf-8 -*-
"""
正则表达式引擎
对照 ST 源码 public/scripts/extensions/regex/engine.js：
  - getScriptsByType()：GLOBAL / SCOPED / PRESET 三级
  - getRegexedString() / runRegexScript()

placement 取值：
  0 = MD_DISPLAY（已废弃）
  1 = 用户输入
  2 = AI 输出
  3 = 斜杠命令 / STscript
  5 = 世界书条目注入时（需配合 promptOnly）
  6 = 推理块（reasoning）

Ephemerality 双开关（官方文档）：
  markdownOnly ✗ promptOnly ✗ → 真改写（写进聊天文件）
  markdownOnly ✓ promptOnly ✗ → 只改显示
  markdownOnly ✗ promptOnly ✓ → 只改发给 AI 的提示词
  markdownOnly ✓ promptOnly ✓ → 显示+提示词都改，但不写进聊天文件
"""
import re

SCOPE = {'GLOBAL': 0, 'SCOPED': 1, 'PRESET': 2}
SCOPE_NAME = {v: k for k, v in SCOPE.items()}

PLACEMENT_WORLD_INFO = 5

PLACEMENT_NAME = {
    0: '已废弃(MD_DISPLAY)', 1: '用户输入', 2: 'AI输出',
    3: '斜杠命令', 5: '世界书', 6: '推理块',
}


def norm(r, scope):
    return {
        'id': r.get('id'),
        'name': r.get('scriptName') or r.get('name') or '',
        'find': r.get('findRegex') or '',
        'replace': r.get('replaceString') or '',
        'trim': r.get('trimStrings') or [],
        'placement': r.get('placement') or [],
        'disabled': bool(r.get('disabled')),
        'markdownOnly': bool(r.get('markdownOnly')),
        'promptOnly': bool(r.get('promptOnly')),
        'runOnEdit': bool(r.get('runOnEdit')),
        'substituteRegex': r.get('substituteRegex', 0),
        'minDepth': r.get('minDepth'),
        'maxDepth': r.get('maxDepth'),
        'scope': scope,
    }


def collect(cfg, card_data, preset, load_regex_file):
    """按配置收集三级正则"""
    all_rx, stats = [], {}

    if cfg.get('from_card'):
        src = (card_data.get('extensions') or {}).get('regex_scripts') or []
        all_rx += [norm(r, 'SCOPED') for r in src]
        stats['SCOPED'] = len(src)

    if cfg.get('from_preset') and preset:
        src = (preset.get('extensions') or {}).get('regex_scripts') or []
        all_rx += [norm(r, 'PRESET') for r in src]
        stats['PRESET'] = len(src)

    g = cfg.get('global') or {}
    if isinstance(g, dict) and g.get('enabled') and g.get('path'):
        src = load_regex_file(g['path'])
        all_rx += [norm(r, 'GLOBAL') for r in src]
        stats['GLOBAL'] = len(src)

    n = 0
    for p in cfg.get('extra_files') or []:
        src = load_regex_file(p)
        all_rx += [norm(r, 'GLOBAL') for r in src]
        n += len(src)
    if n: stats['GLOBAL'] = stats.get('GLOBAL', 0) + n

    return all_rx, stats


def _parse_pattern(pat):
    """支持 /pattern/flags 与裸 pattern"""
    m = re.match(r'^/(.*)/([a-zA-Z]*)$', pat, re.S)
    if m:
        body, flags = m.group(1), m.group(2)
        f = 0
        if 'i' in flags: f |= re.I
        if 's' in flags: f |= re.S
        if 'm' in flags: f |= re.M
        if 'x' in flags: f |= re.X
        try:
            return re.compile(body, f)
        except re.error:
            return None
    try:
        return re.compile(pat)
    except re.error:
        return None


def run(text, scripts, placements=None, only_names=None):
    """
    执行正则。返回 (新文本, 应用记录)
    只跑未禁用 且 placement 命中 且 名字在白名单（若给了）
    """
    applied = []
    for s in scripts:
        if s['disabled']: continue
        if placements and not (set(s['placement']) & set(placements)): continue
        if only_names and s['name'] not in only_names: continue
        rx = _parse_pattern(s['find'])
        if rx is None:
            applied.append({'name': s['name'], 'ok': False, 'why': '正则编译失败'})
            continue
        try:
            before = text

            def _rep(m):
                out = s['replace']
                # 命名组 (?P<name>...)
                for k, v in (m.groupdict() or {}).items():
                    if v is not None:
                        out = out.replace('$<' + k + '>', v)
                # 数字组 $1 $2
                for i in range(1, (m.re.groups or 0) + 1):
                    g = m.group(i)
                    if g is None: continue
                    gg = g
                    for t in s['trim']:      # trimStrings 只对捕获组生效
                        gg = gg.replace(t, '')
                    out = out.replace('$' + str(i), gg)
                out = out.replace('{{match}}', m.group(0))
                return out

            # 默认：大小写敏感，只替换第一处（对齐 ST 默认行为）
            text = rx.sub(_rep, text, count=1)
            if text != before:
                applied.append({'name': s['name'], 'ok': True,
                                'scope': s['scope'],
                                'placement': [PLACEMENT_NAME.get(p, p) for p in s['placement']]})
            else:
                applied.append({'name': s['name'], 'ok': False, 'why': '无匹配'})
        except Exception as e:
            applied.append({'name': s['name'], 'ok': False, 'why': str(e)})
    return text, applied


def summarize(scripts):
    """给报告用的摘要"""
    out = []
    for s in scripts:
        out.append({
            'scope': s['scope'],
            'name': s['name'],
            'placement': [PLACEMENT_NAME.get(p, p) for p in s['placement']],
            '仅显示': s['markdownOnly'],
            '仅提示词': s['promptOnly'],
            '禁用': s['disabled'],
        })
    return out
