# -*- coding: utf-8 -*-
"""
组装器：把 角色卡 / 正则 / 世界书 / 预设 拼成 OpenAI 请求体
对照 ST 源码：
  - public/scripts/openai.js  preparePromptsForChatCompletion()
  - public/scripts/PromptManager.js  injection_position / order
  - public/scripts/world-info.js  getWorldInfoPrompt()
"""
import json, os, re
import worldinfo as WI
import regex_engine as RX
from macro_engine import MacroEngine

# 预设里的保留 marker 槽位（有 marker=true 的）
MARKER_SLOTS = {
    'worldInfoBefore', 'worldInfoAfter', 'charDescription', 'charPersonality',
    'scenario', 'personaDescription', 'dialogueExamples', 'chatHistory',
}
# 无 marker 的硬编码槽位（ST 内部注入，不来自 prompts 仓库）
IMPLICIT_SLOTS = {'impersonate', 'quietPrompt', 'groupNudge', 'bias'}

EXT_KEYS = ['1_memory', '2_floating_prompt', '3_vectors', '4_vectors_data_bank', 'chromadb']


def nz(t):
    """换行归一：ST 输出一律 \\n（实测参考请求里 \\r\\n 被去掉了 \\r）"""
    if not isinstance(t, str):
        return t
    return t.replace('\r\n', '\n').replace('\r', '\n')


def build(card, card_notes, preset, wi_buckets, wi_before, wi_after,
          regex_scripts, cfg, chat_hist, log=print):
    """
    返回 (请求体 dict, 报告 dict, messages明细)
    """
    CARD, PRESET_C, REQ, WI_C = cfg['CARD'], cfg['PRESET'], cfg['REQUEST'], cfg['WORLD_INFO']
    d = card['data']

    # ── 1. 角色卡校验 ──
    bad = []
    for k in CARD.get('require', ['name', 'first_mes']):
        if not (d.get(k) or '').strip(): bad.append(f'data.{k}')
        if not (card.get(k) or '').strip(): bad.append(f'顶层.{k}')
    if bad:
        raise ValueError('角色卡校验失败，不可挂载。空字段: ' + ', '.join(bad))
    log(f'[1] 角色卡校验通过 → 可挂载  name={d["name"]!r}  first_mes={len(d["first_mes"])}字符')

    # ── 2. 字段覆盖 ──
    for k, v in (CARD.get('override') or {}).items():
        if v:
            d[k] = v; card[k] = v
            log(f'    覆盖 {k}（{len(v)}字符）')

    # ── 3. 宏上下文 ──
    ctx = {
        'user': 'User', 'char': d['name'],
        'description': d.get('description') or '',
        'personality': d.get('personality') or '',
        'scenario': d.get('scenario') or '',
        'persona': '', 'mesExamplesRaw': d.get('mes_example') or '',
        'charPrompt': d.get('system_prompt') or '',
        'charInstruction': d.get('post_history_instructions') or '',
        'creatorNotes': d.get('creator_notes') or '',
        'charVersion': d.get('character_version') or '',
        'model': REQ.get('model', ''),
    }
    eng = MacroEngine(ctx)
    log(f'[2] 宏上下文 {len(ctx)} 项')

    # 角色卡字段先各自跑一遍宏（baseChatReplace）
    CF = {}
    for k in ('name', 'description', 'personality', 'scenario', 'first_mes',
              'mes_example', 'system_prompt', 'post_history_instructions',
              'creator_notes'):
        v = d.get(k)
        v = nz(v)
        CF[k] = eng.apply(v) if isinstance(v, str) and v.strip() else (v or '')

    # ── 3. 聊天历史（要先于世界书：世界书激活扫描要拿它当扫描文本）──
    ch = chat_hist
    WRAP = ch.get('包装规则') or {}

    def wrap(role, s):
        tpl = WRAP.get(role)
        return tpl.replace('{content}', s) if tpl else s

    HIST = []
    for m in ch.get('messages') or []:
        role, content = m.get('role'), nz(m.get('content') or '')
        if (not content.strip()) and m.get('from_card') and role == 'assistant':
            content = CF['first_mes']
        if content.strip():
            HIST.append({'role': role, 'raw': content, 'content': wrap(role, content)})
    last_user = next((m['raw'] for m in reversed(HIST) if m['role'] == 'user'), '')
    log(f'[3] 聊天历史 {len(HIST)} 条 → ' +
        ' | '.join(f'{m["role"]}({len(m["raw"])})' for m in HIST))

    # ── 4. 世界书 ──
    entries, stats = WI.collect(WI_C, d, cfg['_load_lorebook'])
    merged = WI.merge(entries, WI_C.get('strategy', 'evenly'),
                      WI_C.get('sort_ascending', True),
                      WI_C.get('tie_break', 'array_reverse'))
    merged, ov = WI.apply_overrides(merged, WI_C.get('position_overrides') or {})
    if WI_C.get('only_enabled', True):
        merged = [e for e in merged if e['enabled']]

    # 世界书内容过宏（源码里条目 content 会走 substituteParams）
    for e in merged:
        e['content'] = eng.apply(nz(e['content']))

    # 源码: getRegexedString(entry.content, regex_placement.WORLD_INFO, {...})
    #   世界书内容在注入前会被 placement=5 的正则处理
    if cfg['REGEX'].get('execute') and regex_scripts:
        pl = cfg['REGEX'].get('execute_placements') or []
        if RX.PLACEMENT_WORLD_INFO in pl:
            hit = 0
            for e in merged:
                new, ap = RX.run(e['content'], regex_scripts,
                                 [RX.PLACEMENT_WORLD_INFO],
                                 cfg['REGEX'].get('only_names') or [])
                if new != e['content']:
                    hit += 1
                    e['content'] = new
            if hit:
                log(f'    世界书过 WORLD_INFO 正则：{hit} 条被改写')

    # ⚠ 激活扫描（源码 checkWorldInfo）：不是所有 enabled 条目都会进提示词
    #   源码: 无 key 且非常驻 → 'has no keys defined, skipped'
    if WI_C.get('do_activation', True):
        scan_text = '\n'.join(h['raw'] for h in HIST)
        merged, skipped, rounds = WI.activate_recursive(
            merged, scan_text, max_rounds=WI_C.get('recursion_rounds', 10), log=log)
        if skipped:
            log(f'    未激活 {len(skipped)} 条：' +
                '、'.join(f'uid{u}' for u, _ in skipped[:6]) +
                ('…' if len(skipped) > 6 else ''))
    for i, e in enumerate(merged):
        e['_idx'] = i
    log(f'[4] 世界书 收集{stats} → 启用{sum(stats.values())}条 → 激活{len(merged)}条'
        f'（{rounds}轮）' + (f'，覆盖{len(ov)}条位置' if ov else ''))

    by_pos = WI.split_by_position(merged)
    P = WI.POS
    WI_BEFORE = WI.join(by_pos.get(P['BEFORE'], []))
    WI_AFTER = WI.join(by_pos.get(P['AFTER'], []))
    WI_DEPTH = by_pos.get(P['AT_DEPTH'], [])
    WI_EM_TOP = by_pos.get(P['EM_TOP'], [])
    WI_EM_BOTTOM = by_pos.get(P['EM_BOTTOM'], [])
    WI_AN_TOP = by_pos.get(P['AN_TOP'], [])
    WI_AN_BOTTOM = by_pos.get(P['AN_BOTTOM'], [])
    WI_OUTLET = by_pos.get(P['OUTLET'], [])
    for k, v in (('BEFORE', WI_BEFORE), ('AFTER', WI_AFTER)):
        log(f'    {k:7} {len(v):7} 字符')
    # ⚠ @深度条目：源码 script.js 把它们 setExtensionPrompt(IN_CHAT, depth)
    DEPTH_GROUPS = []
    if WI_C.get('inject_depth', True) and WI_DEPTH:
        DEPTH_GROUPS = WI.group_depth(WI_DEPTH)
        log(f'    @深度   {len(WI_DEPTH)} 条 → {len(DEPTH_GROUPS)} 组 '
            + ', '.join(f"d{g['depth']}/r{g['role']}({len(g['entries'])})"
                        for g in DEPTH_GROUPS))
    if WI_OUTLET: eng.outlets = {str(e['uid']): e['content'] for e in WI_OUTLET}

    # ── 6. 预设展开 ──
    msgs, trace = [], []
    if preset and PRESET_C.get('enabled'):
        repo = {p['identifier']: p for p in preset.get('prompts') or []}
        grp = None
        for g in preset.get('prompt_order') or []:
            if g.get('character_id') == PRESET_C.get('group_id', 100001):
                grp = g; break
        if grp is None:
            grp = (preset.get('prompt_order') or [{}])[0]
        order_list = grp.get('order') or []
        log(f'[5] 预设 group={grp.get("character_id")} 仓库{len(repo)}条 '
            f'顺序{len(order_list)}项 启用'
            f'{sum(1 for o in order_list if o.get("enabled"))}项')

        SLOT = {
            'worldInfoBefore': WI.format_wi(WI_BEFORE, preset.get('wi_format', '')),
            'worldInfoAfter': WI.format_wi(WI_AFTER, preset.get('wi_format', '')),
            'charDescription': CF['description'],
            'charPersonality': CF['personality'],
            'scenario': CF['scenario'],
            'dialogueExamples': CF['mes_example'],
            'personaDescription': '',
            'main': (repo.get('main') or {}).get('content', ''),
        }
        if CF['system_prompt'].strip(): SLOT['main'] = CF['system_prompt']
        if CF['post_history_instructions'].strip():
            SLOT['jailbreak'] = CF['post_history_instructions']

        for idx, o in enumerate(order_list):
            i = o['identifier']
            if PRESET_C.get('only_enabled', True) and not o.get('enabled'):
                trace.append((idx, i, '跳过·预设未启用')); continue
            p = repo.get(i)
            if not p:
                trace.append((idx, i, '跳过·仓库无此条')); continue
            if i == 'chatHistory':
                # 深度注入：位置 = clamp(len(HIST) - depth, 0, len(HIST))
                at = {}
                for g in DEPTH_GROUPS:
                    pos = max(0, min(len(HIST), len(HIST) - g['depth']))
                    at.setdefault(pos, []).append(g)
                for k in range(len(HIST) + 1):
                    for g in at.get(k, []):
                        role = 'assistant' if g['role'] == 2 else (
                            'user' if g['role'] == 1 else 'system')
                        msgs.append({'role': role, 'content': g['content'],
                                     'slot': f'WIDepth·d{g["depth"]}'})
                        trace.append((idx, i, f'深度注入 d{g["depth"]}@{k} '
                                              f'{len(g["content"])}字符'))
                    if k < len(HIST):
                        h = HIST[k]
                        msgs.append({'role': h['role'], 'content': h['content'],
                                     'slot': f'chatHistory·{h["role"]}'})
                        trace.append((idx, i, f'展开·{h["role"]} {len(h["content"])}字符'))
                continue
            content = SLOT[i] if (p.get('marker') and i in SLOT) else (p.get('content') or '')
            if p.get('marker') and i in SLOT and not content.strip():
                trace.append((idx, i, '跳过·槽位空')); continue
            if not (content or '').strip():
                trace.append((idx, i, '跳过·空内容')); continue
            msgs.append({'role': p.get('role', 'system'), 'content': content, 'slot': i})
            trace.append((idx, i, f'OK role={p.get("role")} {len(content)}字符'))
    else:
        log('[5] 未挂载预设 → 只用角色卡裸字段')
        msgs = [{'role': 'system', 'content': CF['description'], 'slot': 'charDescription'}]
        for h in HIST:
            msgs.append({'role': h['role'], 'content': h['content'],
                         'slot': f'chatHistory·{h["role"]}'})

    # ── 7. 扩展提示词（深度注入）──
    for k in EXT_KEYS:
        v = (cfg.get('EXTENSION_PROMPTS') or {}).get(k)
        if v and v.strip():
            msgs.append({'role': 'system', 'content': eng.apply(v), 'slot': k})

    # ── 8. 正则 ──
    rx_log = []
    if regex_scripts:
        if cfg['REGEX'].get('execute'):
            names = cfg['REGEX'].get('only_names') or []
            pl = cfg['REGEX'].get('execute_placements') or []
            for m in msgs:
                m['content'], ap = RX.run(m['content'], regex_scripts, pl, names)
                rx_log += ap
            log(f'[6] 正则已执行，命中{sum(1 for x in rx_log if x["ok"])}条')
        else:
            log(f'[6] 正则 {len(regex_scripts)} 条已登记（未执行）')

    # ── 9. 最终宏替换（跨消息共享变量表）──
    eng.ctx['input'] = last_user
    eng.feed_chat([{'role': m['role'],
                    'content': last_user if (m['role'] == 'user' and last_user) else m['content']}
                   for m in msgs])
    for m in msgs:
        m['content'] = eng.apply(m['content'])
    log(f'[7] 统一宏替换完成，变量表 {len(eng.local)} 项')

    # ── 10. 丢空 ──
    if REQ.get('drop_empty', True):
        before_n = len(msgs)
        msgs = [m for m in msgs if m['content'].strip()]
        if before_n != len(msgs):
            log(f'    丢弃空消息 {before_n - len(msgs)} 条')

    # ── 11. squash ──
    squash = REQ.get('squash_system')
    if squash is None:
        squash = bool((preset or {}).get('squash_system_messages'))
    sep = REQ.get('squash_separator', '\n')
    # 源码 openai.js squashSystemMessages()：
    #   excludeList = ['newMainChat','newChat','groupNudge']
    #   空 system 直接丢弃（continue）
    #   合并用 '\n'
    EXCLUDE = {'newMainChat', 'newChat', 'groupNudge'}
    final = msgs
    if squash:
        out, last = [], None
        for m in msgs:
            if m['role'] == 'system' and not m['content'].strip():
                continue                                  # 源码: 空 system 丢弃
            can = (m['role'] == 'system' and m['slot'] not in EXCLUDE)
            if can and last is not None:
                last['content'] += '\n' + m['content']
                last['slot'] = last['slot'] + '+' + m['slot']
            else:
                out.append(m)
                last = m if can else None
        final = out
        log(f'[8] squash {len(msgs)} → {len(final)} 条（分隔符 \'\\n\'，排除{EXCLUDE}）')

    # ── 12. 采样参数 ──
    if preset and PRESET_C.get('use_preset_sampling', True):
        samp = {
            'temperature': preset.get('temperature'),
            'top_p': preset.get('top_p'), 'top_k': preset.get('top_k'),
            'top_a': preset.get('top_a'), 'min_p': preset.get('min_p'),
            'repetition_penalty': preset.get('repetition_penalty'),
            'frequency_penalty': preset.get('frequency_penalty'),
            'presence_penalty': preset.get('presence_penalty'),
            'max_tokens': preset.get('openai_max_tokens'),
            'stream': preset.get('stream_openai'),
        }
        samp = {k: v for k, v in samp.items() if v is not None}
    else:
        samp = {'temperature': REQ.get('temperature'),
                'max_tokens': REQ.get('max_tokens'),
                'stream': REQ.get('stream')}

    body = {'model': REQ.get('model', 'YOUR_MODEL_ID'),
            'messages': [{'role': m['role'], 'content': m['content']} for m in final]}
    body.update(samp)

    # ── 13. 报告 ──
    body_text = ''.join(m['content'] for m in final)
    report = {
        '角色卡': {'name': d['name'], '来源': card_notes,
                   'first_mes字符': len(CF['first_mes'])},
        '世界书': {
            '统计': stats,
            '启用条数': len(merged),
            '按位置': {WI.POS_NAME.get(k, k): [e['uid'] for e in v]
                       for k, v in by_pos.items() if v},
            '排序': [{'uid': e['uid'], 'order': e['order'],
                      'pos': WI.POS_NAME.get(e['position'], e['position']),
                      'source': e['source']} for e in merged],
            'before字符': len(WI_BEFORE), 'after字符': len(WI_AFTER),
            '位置覆盖': [{'uid': a, 'from': b, 'to': c} for a, b, c in ov],
        },
        '正则': {'条数': len(regex_scripts), '清单': RX.summarize(regex_scripts),
                 '执行记录': rx_log},
        '预设': {'group': (grp.get('character_id') if preset else None),
                 '展开轨迹': [{'idx': a, 'id': b, '结果': c} for a, b, c in trace]},
        'messages': [{'role': m['role'], '字符': len(m['content']), 'slot': m['slot']}
                     for m in final],
        '未替换宏': sorted(set(eng.find_unresolved(body_text))),
        '总字符': len(body_text),
    }
    return body, report, msgs
