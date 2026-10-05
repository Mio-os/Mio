import re
# -*- coding: utf-8 -*-
"""
世界书（World Info）
对照 ST 源码 public/scripts/world-info.js：
  - getSortedEntries()：四路合并 + 排序
  - world_info_position 枚举
  - convertCharacterBook()：卡内嵌书解析时的 position 判定
"""
import json

# 源码 world_info_position 枚举
POS = {
    'BEFORE': 0,     # 角色定义前
    'AFTER': 1,      # 角色定义后
    'AN_TOP': 2,     # 作者注记顶
    'AN_BOTTOM': 3,  # 作者注记底
    'AT_DEPTH': 4,   # @深度
    'EM_TOP': 5,     # 示例消息顶
    'EM_BOTTOM': 6,  # 示例消息底
    'OUTLET': 7,     # 输出口
}
POS_NAME = {v: k for k, v in POS.items()}

STR2NUM = {'before_char': 0, 'after_char': 1}


def card_entry_position(e):
    """
    卡内嵌条目的 position 判定（严格照 ST 源码）：
        entry.extensions?.position
        ?? (entry.position === 'before_char' ? before : after)
    ⚠ 数字 0 !== 字符串 'before_char' → 判为 after(1)
    """
    x = e.get('extensions') or {}
    if isinstance(x.get('position'), int):
        return x['position']
    if isinstance(x.get('position'), float):
        return int(x['position'])
    p = e.get('position')
    if isinstance(p, str):
        return STR2NUM.get(p, POS['AFTER'])
    return POS['AFTER']        # 数字 0 落到这里 = after


def norm_card_entry(e, src):
    x = e.get('extensions') or {}
    return {
        'uid': e.get('id'),
        'key': e.get('keys') or [],
        'keysecondary': e.get('secondary_keys') or [],
        'comment': e.get('comment') or '',
        'content': e.get('content') or '',
        'constant': bool(e.get('constant')),
        'selective': bool(e.get('selective')),
        'selectiveLogic': x.get('selectiveLogic', 0),
        'order': e.get('insertion_order', 100),
        'position': card_entry_position(e),
        'enabled': bool(e.get('enabled', True)),
        'depth': x.get('depth', 4),
        'role': x.get('role', 0),
        'vectorized': x.get('vectorized', False),
        'probability': x.get('probability', 100),
        'useProbability': bool(x.get('useProbability', False)),
        'source': src,
    }


def norm_lorebook_entry(uid, e, src):
    """独立 lorebook 文件格式：{entries: {uid: {...}}}"""
    return {
        'uid': uid,
        'key': e.get('key') or [],
        'keysecondary': e.get('keysecondary') or [],
        'comment': e.get('comment') or '',
        'content': e.get('content') or '',
        'constant': bool(e.get('constant')),
        'selective': bool(e.get('selective')),
        'selectiveLogic': e.get('selectiveLogic', 0),
        'order': e.get('order', 100),
        'position': e.get('position', POS['AFTER']),   # 独立文件直接存数字
        'enabled': not bool(e.get('disable', False)),  # ⚠ disable 是反的
        'depth': e.get('depth', 4),
        'role': e.get('role', 0),
        'vectorized': bool(e.get('vectorized', False)),
        'probability': e.get('probability', 100),
        'useProbability': bool(e.get('useProbability', False)),
        'source': src,
    }


def collect(cfg, card_data, load_lorebook):
    """
    四路收集。返回 (全部条目, 统计)
    ST 源码优先级：chatLore > personaLore > (characterLore / globalLore)
    """
    stats = {}
    buckets = {}

    def take(name, cfgkey, loader):
        conf = cfg.get(cfgkey)
        if isinstance(conf, dict):
            if not conf.get('enabled'): return []
            p = conf.get('path')
        else:
            if not conf: return []
            p = conf
        if not p: return []
        return loader(p, name)

    # ① 角色卡内嵌
    if cfg.get('from_card'):
        cb = card_data.get('character_book') or {}
        es = cb.get('entries') or []
        if isinstance(es, list):
            buckets['character'] = [norm_card_entry(e, 'character') for e in es]
        else:
            buckets['character'] = [norm_card_entry(v, 'character') for v in es.values()]

    # ② 角色关联（独立文件）
    def _lb(p, name):
        d = load_lorebook(p)
        es = d.get('entries') or {}
        if isinstance(es, dict):
            return [norm_lorebook_entry(k, v, name) for k, v in es.items()]
        return [norm_lorebook_entry(i, v, name) for i, v in enumerate(es)]

    if isinstance(cfg.get('character_bound'), dict) and cfg['character_bound'].get('enabled'):
        buckets.setdefault('character', []).extend(
            _lb(cfg['character_bound']['path'], 'character'))

    # ③ 全局
    if isinstance(cfg.get('global'), dict) and cfg['global'].get('enabled'):
        buckets['global'] = _lb(cfg['global']['path'], 'global')

    # ④ 聊天绑定 / 人格绑定
    for k in ('chat', 'persona'):
        c = cfg.get(k)
        if isinstance(c, dict) and c.get('enabled') and c.get('path'):
            buckets[k] = _lb(c['path'], k)

    stats = {k: len(v) for k, v in buckets.items()}
    return buckets, stats


def sort_entries(entries, ascending=True, tie_break='array_reverse'):
    """
    ⚠ 源码真实机制（world-info.js BUILDING PROMPT 段）：
        // Appends from insertion order 999 to 1. Use unshift for this purpose
        [...allActivatedEntries.values()].sort(sortFn).forEach((entry) => {
            case before: WIBeforeEntries.unshift(content);
        ...
        sortFn = (a, b) => b.order - a.order      // 降序

      即：先按 order 降序稳定排序，再逐个 unshift 到头部。
      净效果 = order 升序；同 order 组内 = 排序前数组顺序的【逆序】。
      所以 tie_break 用 _i（数组原始下标）而不是 uid —— 数组顺序未必等于 uid 顺序。

      ⚠ 此处 array_reverse 是【早期把 unshift 建模在合并期】的产物，已被构建期反转取代：
        ST 真实的 unshift 反转现复刻在 join（BEFORE/AFTER）与 group_depth（AT_DEPTH）里，
        merge 应保持 natural（配置.py 'uid_desc'）。若 merge 再用 array_reverse，会与构建期
        反转叠加成【双重反转】（AT_DEPTH 顺序错）。array_reverse 仅留给 merger 单元行为测试。
    """
    def key(e):
        idx = e.get('_i', e.get('uid', 0) or 0)
        tie = -idx if tie_break == 'array_reverse' else idx
        return (e['order'] if ascending else -e['order'], tie)
    return sorted(entries, key=key)


def _tag_index(entries):
    """记录条目在合并后数组中的原始下标 —— 源码靠 unshift 逆序，不是靠 uid"""
    for i, e in enumerate(entries):
        e['_i'] = i
    return entries


def merge(buckets, strategy='evenly', ascending=True, tie_break='uid_desc'):
    """
    合并四路。源码：
        switch(strategy){
          evenly:  [...global, ...character].sort(sortFn)
          char_first: [...char.sort(), ...global.sort()]
          global_first: [...global.sort(), ...char.sort()]
        }
        entries = [...chat.sort(), ...persona.sort(), ...entries]
    """
    chat = sort_entries(buckets.get('chat', []), ascending, tie_break)
    persona = sort_entries(buckets.get('persona', []), ascending, tie_break)
    char = buckets.get('character', [])
    glob = buckets.get('global', [])

    if strategy == 'character_first':
        rest = (_tag_index(sort_entries(char, ascending, tie_break))
                + _tag_index(sort_entries(glob, ascending, tie_break)))
    elif strategy == 'global_first':
        rest = (_tag_index(sort_entries(glob, ascending, tie_break))
                + _tag_index(sort_entries(char, ascending, tie_break)))
    else:  # evenly —— 源码: [...globalLore, ...characterLore].sort(sortFn)
        rest = sort_entries(_tag_index(glob + char), ascending, tie_break)

    return _tag_index(chat + persona + rest)


def apply_overrides(entries, overrides):
    """手动覆盖某些条目的 position（卡导出时可能塌缩）"""
    if not overrides: return entries, []
    hit = []
    for e in entries:
        if e['uid'] in overrides:
            old = e['position']
            e['position'] = overrides[e['uid']]
            hit.append((e['uid'], old, e['position']))
    return entries, hit


def split_by_position(entries):
    """按注入位置分桶"""
    out = {v: [] for v in POS.values()}
    for e in entries:
        out.setdefault(e['position'], []).append(e)
    return out


def join(entries):
    """
    BEFORE/AFTER 桶拼接。对照 world-info.js BUILDING PROMPT（5082-5147）：
        [...allActivatedEntries.values()].sort(sortFn).forEach((entry) => {
            case before: WIBeforeEntries.unshift(content); break;
            case after:  WIAfterEntries.unshift(content);  break; ... });
        sortFn = (a, b) => b.order - a.order   // order 降序，稳定
    即：先按 order 降序稳定排序，再逐个 unshift（头插）→ 净效果 = order 升序、
    同 order 组内 = 激活顺序的【逆序】（与 group_depth 同一机制）。
    空 content 跳过（'skipped adding to prompt due to empty content'）。

    ⚠ ST 源码 > Python 参照：本函数此前漏了 unshift 反转（只有 group_depth 复刻了），
      致 BEFORE/AFTER 同 order 条目顺序与真实 ST 相反（实证 F:/ST/Test/out/st_req.txt
      的 [2] 块：ST=[58,55,44,...]，旧实现=[1,5,6,...] 恰好逆序）。修在构建期 join、
      merge 保持 natural（uid_desc）——否则 AT_DEPTH 会被 group_depth 二次反转。
    """
    usable = [e for e in entries if (e.get('content') or '').strip()]   # 空 content 跳过
    ordered = sorted(usable, key=lambda x: -x['order'])                 # sortFn 降序·稳定（ties=激活序）
    return '\n'.join(e['content'] for e in reversed(ordered))           # unshift 净效果 = 整体反转


def format_wi(value, wi_format=''):
    """对照 openai.js formatWorldInfo：wi_format 为空则原样返回"""
    if not value: return ''
    if not (wi_format or '').strip(): return value
    try:
        return wi_format.replace('{0}', value)
    except Exception:
        return value


# ══════════════════════════════════════════════════════════════
#  激活扫描（源码 checkWorldInfo 内循环）
#  这是我之前完全漏掉的环节：不是所有 enabled 条目都会进提示词
# ══════════════════════════════════════════════════════════════
LOGIC = {'AND_ANY': 0, 'NOT_ALL': 1, 'NOT_ANY': 2, 'AND_ALL': 3}


def _compile(k):
    try:
        return re.compile(k, re.I)
    except re.error:
        # 不是合法正则就当字面量（ST 里 keys 恒为正则，这里做兜底）
        try:
            return re.compile(re.escape(k), re.I)
        except re.error:
            return None


def _hit(keys, text):
    for k in keys:
        if not k: continue
        rx = _compile(k)
        if rx and rx.search(text):
            return True
    return False


def activate(entries, scan_text, use_probability=False, rng=None):
    """
    源码语义（checkWorldInfo 内）：
      1. decorators @@activate → 直接激活
      2. decorators @@dont_activate → 跳过
      3. entry.constant → 直接激活（不看关键词）
      4. 无 key 且非常驻 → 【跳过】（源码: 'has no keys defined, skipped'）
      5. 主 key 匹配失败 → 跳过
      6. 无副 key → 激活
      7. 有副 key → 按 selectiveLogic 判定
    """
    activated, skipped = [], []
    rng = rng or __import__('random')

    for e in entries:
        content = e.get('content') or ''
        dec = []
        m = re.match(r'^(@@\w+)', content or '')
        if m: dec.append(m.group(1))

        if '@@activate' in dec:
            activated.append(e); continue
        if '@@dont_activate' in dec:
            skipped.append((e['uid'], '@@dont_activate')); continue

        if e['constant']:
            activated.append(e); continue

        if not e['key']:
            skipped.append((e['uid'], '无关键词且非常驻'))
            continue

        if not _hit(e['key'], scan_text):
            skipped.append((e['uid'], '主关键词未命中'))
            continue

        sec = e['keysecondary'] or []
        if not sec:
            activated.append(e); continue

        logic = e.get('selectiveLogic', 0)
        hits = [_compile(k).search(scan_text) is not None
                for k in sec if (k and _compile(k))]
        if not hits:
            activated.append(e); continue

        if logic == LOGIC['AND_ANY']:
            ok = any(hits)
        elif logic == LOGIC['NOT_ALL']:
            ok = not all(hits)
        elif logic == LOGIC['NOT_ANY']:
            ok = not any(hits)
        else:  # AND_ALL
            ok = all(hits)

        if ok:
            activated.append(e)
        else:
            skipped.append((e['uid'], f'副关键词未过 selectiveLogic={logic}'))

    return activated, skipped



def activate_recursive(entries, base_text, max_rounds=10, log=None):
    """
    源码 checkWorldInfo 是 while(scanState) 循环，每轮：
      buffer = 聊天历史 + 【已激活条目内容】(recurseBuffer)
    所以已激活条目的内容会被再次扫描 → 触发更多条目（递归激活）。

    天书江湖录实测：
      id15「剧情控制」constant → 第1轮激活
      它的内容含「引导User参加武斗会」→ 第2轮 id4(key=武斗会) 命中
    """
    activated, skipped = activate(entries, base_text)
    have = {e['uid'] for e in activated}
    buf = base_text
    rounds = 1

    while rounds < max_rounds:
        buf = buf + '\n' + '\n'.join(e['content'] for e in activated)
        nxt, _ = activate([e for e in entries if e['uid'] not in have], buf)
        new = [e for e in nxt if e['uid'] not in have]
        if not new:
            break
        activated += new
        have |= {e['uid'] for e in new}
        rounds += 1
        if log:
            log(f'    递归第{rounds}轮新增 {len(new)} 条: '
                + '、'.join(f"uid{e['uid']}" for e in new))

    final_skip = [(e['uid'], '未激活') for e in entries if e['uid'] not in have]
    return activated, final_skip, rounds


def group_depth(entries, log=None):
    """
    源码 script.js:
      worldInfoDepth.forEach((e) => {
          const joinedEntries = e.entries.join('\\n');
          setExtensionPrompt(CUSTOM_WI_DEPTH_ROLE(e.depth, e.role),
                             joinedEntries, IN_CHAT, e.depth, false, e.role);
      });
    分组键 = (depth, role)；组内 unshift → order 升序；组间 join '\\n'
    """
    groups = []
    entries = [e for e in entries if (e.get('content') or '').strip()]
    for e in sorted(entries, key=lambda x: -x['order']):   # 源码 sortFn 降序
        d, r = e.get('depth', 4), e.get('role', 0)
        g = next((g for g in groups if g['depth'] == d and g['role'] == r), None)
        if g is None:
            g = {'depth': d, 'role': r, 'entries': []}
            groups.append(g)
        g['entries'].insert(0, e)      # unshift
    for g in groups:
        g['content'] = '\n'.join(x['content'] for x in g['entries'])
    groups.sort(key=lambda g: -g['depth'])   # 实测：depth 大的在前
    return groups
