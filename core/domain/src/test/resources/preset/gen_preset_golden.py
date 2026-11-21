# -*- coding: utf-8 -*-
"""
阶段 E 预设 golden 生成器：调权威参考 st_pipeline/assembler.build() 产出期望
（report['预设']['展开轨迹'] + squash 前 msgs），并用 worldinfo 模块权威函数自算
slots / depthGroups / hist 作为 Kotlin 侧 PresetExpander 的输入。
自校验性：slots 若算错，与 build() 权威产物 msgs/trace 对不上 → Kotlin 测试必红。

运行（在本目录）：PYTHONIOENCODING=utf-8 python gen_preset_golden.py
输出：preset_golden.json（Kotlin PresetGoldenTest 经 resources/preset/ 加载）

中和约束（保证 build() 产物 = 纯预设展开语义）：
 - 卡/提示词/世界书内容一律无宏（无 {{ }}、无 <USER>/<BOT>/<CHAR>/<GROUP> 旧标签）、无 \\r；
 - 无正则（regex_scripts=[]）、无包装规则、无扩展提示词、drop_empty 不触发；
 - 预设不带 squash_system_messages=true（squash 会就地改写 msgs 内容，属阶段 F 语义）。

文档化偏差（Kotlin 测试对比时过滤对应轨迹行）：
 - repo-miss 顺序项：Python 保留并轨迹「跳过·仓库无此条」；Kotlin StPresetMapper
   导入时丢弃（entryIndex 保位），运行时效果一致（什么都不展开）。
"""
import io
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, *(['..'] * 6)))
PIPE = os.path.join(ROOT, 'design', '功能', 'ST组装管线', 'st_pipeline')
sys.path.insert(0, PIPE)

import assembler          # noqa: E402
import worldinfo as WI    # noqa: E402


# ══════════════════════════════════════════════════════════════
# fixture 构造助手（键名 = ST 预设/角色卡真实 JSON 键）
# ══════════════════════════════════════════════════════════════

def prompt(identifier, name=None, role='system', content='', marker=False,
           system_prompt=True):
    """仓库 prompt 项。role 恒显式给出（缺 role 的 Python 轨迹 None 偏差另行文档化）。"""
    return {'identifier': identifier, 'name': name or identifier,
            'role': role, 'content': content,
            'system_prompt': system_prompt, 'marker': marker}


def oi(identifier, enabled=True):
    """prompt_order 顺序项。"""
    return {'identifier': identifier, 'enabled': enabled}


def oi_no_enabled(identifier):
    """顺序项缺 enabled 键：Python `not o.get('enabled')` → 按停用跳过。"""
    return {'identifier': identifier}


def group(character_id, order):
    return {'character_id': character_id, 'order': order}


def preset_json(name, prompts, groups, **root_keys):
    p = {'name': name, 'prompts': prompts, 'prompt_order': groups}
    p.update(root_keys)
    return p


def card(name='测试角色', first_mes='开场白问候', description='', personality='',
         scenario='', mes_example='', system_prompt='',
         post_history_instructions='', book_entries=None):
    d = {'name': name, 'first_mes': first_mes, 'description': description,
         'personality': personality, 'scenario': scenario,
         'mes_example': mes_example, 'system_prompt': system_prompt,
         'post_history_instructions': post_history_instructions}
    if book_entries is not None:
        d['character_book'] = {'entries': book_entries}
    return {'name': name, 'first_mes': first_mes, 'data': d}


def book_entry(uid, content, position=1, depth=4, role=0, order=100):
    """卡内嵌世界书条目（V3 charbook 键名；position/depth/role 走 extensions）。"""
    return {'id': uid, 'keys': [], 'content': content, 'constant': True,
            'enabled': True, 'insertion_order': order,
            'extensions': {'position': position, 'depth': depth, 'role': role}}


def chat_hist(*pairs):
    return {'messages': [{'role': r, 'content': c} for r, c in pairs]}


def make_cfg(group_id=100001, only_enabled=True, from_card=False):
    return {
        'CARD': {'require': ['name', 'first_mes'], 'override': {}},
        'PRESET': {'enabled': True, 'group_id': group_id,
                   'only_enabled': only_enabled, 'use_preset_sampling': False},
        'REQUEST': {'model': 'test-model', 'temperature': 1.0,
                    'max_tokens': 2048, 'stream': False, 'squash_system': None,
                    'squash_separator': '\n', 'drop_empty': True},
        'WORLD_INFO': {
            'from_card': from_card,
            'character_bound': {'enabled': False, 'path': ''},
            'global': {'enabled': False, 'path': ''},
            'chat': {'enabled': False, 'path': ''},
            'persona': {'enabled': False, 'path': ''},
            'strategy': 'evenly', 'sort_ascending': True,
            'tie_break': 'uid_desc', 'position_overrides': {},
            'only_enabled': True, 'do_activation': True,
            'constant_always': True,
        },
        'REGEX': {'execute': False, 'execute_placements': [], 'only_names': []},
        'EXTENSION_PROMPTS': {},
        '_load_lorebook': lambda path, name: [],
    }


# ══════════════════════════════════════════════════════════════
# Kotlin 侧输入自算（全部走 WI 模块权威函数，非重新实现）
# ══════════════════════════════════════════════════════════════

def wi_outputs(card_data, cfg, scan_text):
    """复刻 assembler 步骤 4 的 WI 链（中和：无宏/无正则改写），取 BEFORE/AFTER/@深度。"""
    WI_C = cfg['WORLD_INFO']
    entries, _stats = WI.collect(WI_C, card_data, cfg['_load_lorebook'])
    merged = WI.merge(entries, WI_C.get('strategy', 'evenly'),
                      WI_C.get('sort_ascending', True),
                      WI_C.get('tie_break', 'array_reverse'))
    merged, _ov = WI.apply_overrides(merged, WI_C.get('position_overrides') or {})
    if WI_C.get('only_enabled', True):
        merged = [e for e in merged if e['enabled']]
    merged, _sk, _r = WI.activate_recursive(merged, scan_text)
    by_pos = WI.split_by_position(merged)
    P = WI.POS
    wi_before = WI.join(by_pos.get(P['BEFORE'], []))
    wi_after = WI.join(by_pos.get(P['AFTER'], []))
    wi_depth = by_pos.get(P['AT_DEPTH'], [])
    depth_groups = WI.group_depth(wi_depth) if wi_depth else []
    return wi_before, wi_after, depth_groups


def compute_slots(card_data, preset, wi_before, wi_after):
    """镜像 assembler.py L179-191 的 SLOT 构造（字段已中和：nz/宏均为恒等）。"""
    d = card_data
    repo = {p['identifier']: p for p in (preset.get('prompts') or [])}
    slots = {
        'worldInfoBefore': WI.format_wi(wi_before, preset.get('wi_format', '')),
        'worldInfoAfter': WI.format_wi(wi_after, preset.get('wi_format', '')),
        'charDescription': d.get('description') or '',
        'charPersonality': d.get('personality') or '',
        'scenario': d.get('scenario') or '',
        'dialogueExamples': d.get('mes_example') or '',
        'personaDescription': '',
        'main': (repo.get('main') or {}).get('content', ''),
    }
    if (d.get('system_prompt') or '').strip():
        slots['main'] = d['system_prompt']
    if (d.get('post_history_instructions') or '').strip():
        slots['jailbreak'] = d['post_history_instructions']
    return slots


def params_of(preset):
    """PresetModelParams 期望值（Kotlin 字段名；None = 断言 null）。"""
    p = preset or {}
    return {
        'temperature': p.get('temperature'), 'topP': p.get('top_p'),
        'topK': p.get('top_k'), 'topA': p.get('top_a'), 'minP': p.get('min_p'),
        'repetitionPenalty': p.get('repetition_penalty'),
        'frequencyPenalty': p.get('frequency_penalty'),
        'presencePenalty': p.get('presence_penalty'),
        'maxTokens': p.get('openai_max_tokens'), 'stream': p.get('stream_openai'),
        'wiFormat': p.get('wi_format'),
        'squashSystemMessages': p.get('squash_system_messages'),
    }


def run_case(case):
    preset = case['preset']
    card_obj = case['card']
    ch = case.get('chatHist') or {'messages': []}
    cfg = make_cfg(group_id=case.get('groupId', 100001),
                   only_enabled=case.get('onlyEnabled', True),
                   from_card=case.get('fromCard', False))
    _body, report, msgs = assembler.build(
        card_obj, '测试', preset, [], '', '', [], cfg, ch, log=lambda *_a: None)

    hist = [{'role': m['role'], 'content': m['content']}
            for m in (ch.get('messages') or [])
            if (m.get('content') or '').strip()]
    scan = '\n'.join(h['content'] for h in hist)
    wi_before, wi_after, depth_groups = wi_outputs(card_obj['data'], cfg, scan)
    slots = compute_slots(card_obj['data'], preset, wi_before, wi_after)
    return {
        'id': case['id'],
        'preset': preset,
        'groupId': case.get('groupId', 100001),
        'onlyEnabled': case.get('onlyEnabled', True),
        'slots': slots,
        'hist': hist,
        'depthGroups': [{'depth': g['depth'], 'role': g['role'],
                         'content': g['content']} for g in depth_groups],
        'expect': {
            'trace': report['预设']['展开轨迹'],
            'msgs': [{'role': m['role'], 'content': m['content'],
                      'slot': m['slot']} for m in msgs],
            'params': params_of(preset),
        },
    }


# ══════════════════════════════════════════════════════════════
# 用例（8 个）
# ══════════════════════════════════════════════════════════════

XIAJIN_ORDER = ['main', 'worldInfoBefore', 'personaDescription',
                'charDescription', 'charPersonality', 'scenario',
                'enhanceDefinitions', 'nsfw', 'worldInfoAfter',
                'dialogueExamples', 'chatHistory', 'jailbreak']


def case_xiajin():
    """夏瑾 Pro 形状：12 项全序 + 未挂载块 + 双组选择 + wi_format + 采样全套 +
    卡内嵌书（BEFORE/AFTER/AT_DEPTH 三组，含同 (depth,role) 合组）+ 4 条历史。"""
    prompts = [
        prompt('main', 'Main Prompt', content='主提示词·预设自带'),
        prompt('worldInfoBefore', 'World Info (before)', marker=True),
        prompt('personaDescription', 'Persona Description', marker=True),
        prompt('charDescription', 'Char Description', marker=True),
        prompt('charPersonality', 'Char Personality', marker=True),
        prompt('scenario', 'Scenario', marker=True),
        prompt('enhanceDefinitions', 'Enhance Definitions', content='知识增强引导词'),
        prompt('nsfw', 'Auxiliary Prompt', content=''),
        prompt('worldInfoAfter', 'World Info (after)', marker=True),
        prompt('dialogueExamples', 'Chat Examples', marker=True),
        prompt('chatHistory', 'Chat History', marker=True),
        prompt('jailbreak', 'Post-History Instructions', content='越狱词·预设自带'),
        prompt('customNote', '未挂载笔记', content='未挂载自定义块'),
    ]
    p = preset_json('夏瑾 Pro', prompts,
                    [group(100000, [oi('main')]),
                     group(100001, [oi(i) for i in XIAJIN_ORDER])],
                    wi_format='【世界书】\n{0}', temperature=0.72, top_p=0.95,
                    top_k=40, min_p=0.05, repetition_penalty=1.05,
                    frequency_penalty=0.3, presence_penalty=0.2,
                    openai_max_tokens=4096, stream_openai=True,
                    squash_system_messages=False)
    c = card(name='夏瑾', first_mes='夏瑾向你问好', description='夏瑾的人物描述',
             personality='外冷内热', scenario='咖啡馆午后',
             mes_example='示例对话一则',
             book_entries=[
                 book_entry(1, '前置世界书条目', position=0, order=10),
                 book_entry(2, '后置世界书条目', position=1, order=20),
                 book_entry(3, '深度组甲一', position=4, depth=2, role=0, order=10),
                 book_entry(5, '深度组甲二', position=4, depth=2, role=0, order=30),
                 book_entry(4, '深度组乙', position=4, depth=4, role=1, order=20),
             ])
    return {'id': 'xiajin_shape', 'preset': p, 'card': c, 'fromCard': True,
            'chatHist': chat_hist(('user', '你好呀'), ('assistant', '你好，请坐'),
                                  ('user', '来杯咖啡'), ('assistant', '稍等片刻'))}


def case_gates():
    """五种跳过闸门 + 缺 enabled 键按停用 + repo-miss（Kotlin 侧过滤该行）。"""
    prompts = [
        prompt('main', content='主控'),
        prompt('charPersonality', marker=True),
        prompt('personaDescription', marker=True),
        prompt('nsfw', content=''),
        prompt('custom', name='自定义块', content='自定义块内容'),
        prompt('custom2', name='缺键块', content='缺 enabled 键仍停用'),
        prompt('off', name='停用块', content='被停用内容'),
    ]
    order = [oi('main'), {'identifier': 'off', 'enabled': False},
             oi('ghostSlot'), oi('charPersonality'), oi('personaDescription'),
             oi('nsfw'), oi('custom'), oi_no_enabled('custom2')]
    return {'id': 'gates',
            'preset': preset_json('闸门用例', prompts, [group(100001, order)]),
            'card': card()}


def case_overrides():
    """main 槽位覆盖（卡 system_prompt）+ jailbreak 缺槽回退预设自带词 +
    非 system 角色条目（role=assistant 透传）。"""
    prompts = [
        prompt('main', content='主提示词·仓库版', marker=True),
        prompt('charDescription', marker=True),
        prompt('jailbreak', content='越狱词·仓库版', marker=True),
        prompt('afterAll', name='尾块', role='assistant', content='助手角色尾块'),
    ]
    order = [oi('main'), oi('charDescription'), oi('jailbreak'), oi('afterAll')]
    p = preset_json('覆盖回退', prompts, [group(100001, order)])
    c = card(system_prompt='卡级主提示词', description='描述文本',
             post_history_instructions='')
    return {'id': 'overrides_fallback', 'preset': p, 'card': c}


def case_depth_clamp():
    """深度钳制：depth>hist 钳到 0、depth=0 落到末尾 k=hist、role 2→assistant；
    同位置多组按 DEPTH_GROUPS 顺序连发。"""
    prompts = [prompt('chatHistory', marker=True)]
    p = preset_json('深度钳制', prompts, [group(100001, [oi('chatHistory')])])
    c = card(book_entries=[
        book_entry(10, '超深钳制', position=4, depth=10, role=0, order=10),
        book_entry(11, '助手角色映射', position=4, depth=2, role=2, order=20),
        book_entry(12, '零深落尾', position=4, depth=0, role=1, order=30),
    ])
    return {'id': 'depth_clamp', 'preset': p, 'card': c, 'fromCard': True,
            'chatHist': chat_hist(('user', '第一句'), ('assistant', '第二句'))}


def case_group_fallback():
    """无 100001 组 → 回落 prompt_order 第一组（100000）。"""
    prompts = [prompt('main', content='回落组主控'),
               prompt('chatHistory', marker=True)]
    p = preset_json('组回退', prompts,
                    [group(100000, [oi('main'), oi('chatHistory')])])
    return {'id': 'group_fallback', 'preset': p, 'card': card(),
            'chatHist': chat_hist(('user', '回落组历史'))}


def case_only_enabled_off():
    """cfg only_enabled=False：停用项也照常展开（不再记「预设未启用」）。"""
    prompts = [prompt('main', content='主控'),
               prompt('extra', name='停用块', content='停用但强制展开')]
    order = [oi('main'), {'identifier': 'extra', 'enabled': False}]
    p = preset_json('强制展开', prompts, [group(100001, order)])
    return {'id': 'only_enabled_off', 'preset': p, 'card': card(),
            'onlyEnabled': False}


def case_marker_off_slot():
    """marker=false 的槽位标识符 → 用自有 content 而非槽位（charDescription）；
    自定义标识符 + injection 字段透传。"""
    prompts = [
        prompt('charDescription', marker=False, content='自有描述压过槽位'),
        {'identifier': 'customBlock', 'name': '自定义注入块', 'role': 'system',
         'content': '自定义内容', 'system_prompt': False, 'marker': False,
         'injection_position': 4, 'injection_depth': 2, 'injection_order': 50,
         'injection_trigger': ['触发词甲'], 'forbid_overrides': True},
    ]
    order = [oi('charDescription'), oi('customBlock')]
    p = preset_json('标记关断', prompts, [group(100001, order)])
    c = card(description='卡描述被无视')
    return {'id': 'marker_off_slot', 'preset': p, 'card': c}


def case_unmounted_and_empty():
    """仓库有但顺序里没有 → 未挂载（不进 msgs/trace）；空顺序组 → 全空。"""
    prompts = [prompt('main', content='主控'),
               prompt('loose', name='游离块', content='游离内容')]
    p = preset_json('未挂载', prompts, [group(100001, [oi('main')])])
    p2 = preset_json('空顺序', [prompt('main', content='不会展开')],
                     [group(100001, [])])
    return {'id': 'unmounted', 'preset': p, 'card': card()}, \
           {'id': 'empty_order', 'preset': p2, 'card': card()}


CASES = [
    case_xiajin(),
    case_gates(),
    case_overrides(),
    case_depth_clamp(),
    case_group_fallback(),
    case_only_enabled_off(),
    case_marker_off_slot(),
]
CASES += list(case_unmounted_and_empty())


def main():
    out = {'cases': [run_case(c) for c in CASES]}
    dst = os.path.join(HERE, 'preset_golden.json')
    with io.open(dst, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
        f.write('\n')
    print('written', dst)
    for c in out['cases']:
        print('  %-20s trace=%2d msgs=%2d' % (
            c['id'], len(c['expect']['trace']), len(c['expect']['msgs'])))


if __name__ == '__main__':
    main()



