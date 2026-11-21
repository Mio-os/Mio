# -*- coding: utf-8 -*-
"""
阶段 F 管线 golden 生成器：调权威参考 st_pipeline/assembler.build() 跑全链，
产出期望（body.messages × report.messages 的 slot / 采样 / 未替换宏 / 展开轨迹），
Kotlin PipelineGoldenTest 读 pipeline_golden.json 后用 PromptBuilder.build 走
同一条链逐字节断言。

边界补丁（文档化）：WI.collect 的文件加载层（norm_card_entry / norm_lorebook_entry
的字段怪癖）属**导入边界**，归阶段 G 卡解析；MineChat 管线消费的是库中已归一的
领域书（WorldBook/WorldBookEntry）→ 本生成器把 WI.collect 换成「norm() 直建
工作桶」（书级开关已退役：bookEnabled 休眠字段不过滤，与阶段 D golden 同一边界），
下游 merge/override/激活/分桶/分组与 assembler 全部 13 步仍走权威实现。

运行（在本目录）：
  PYTHONIOENCODING=utf-8 /d/CodeEnv/Python/3.13.14/python gen_pipeline_golden.py
输出：pipeline_golden.json（Kotlin 经 resources/pipeline/ 加载）

⚠ 勿盲目重刷：`regex_placements` / `regex_only_names` 两用例的 expect 已在 Kotlin 侧按
**ST 真实语义**手工修订（正则按消息类型路由——Python 参照 assembler.py 的「步骤 9
全消息无差别正则」是参照失真，实证见 F:\ST\Test\out\st_req.txt；修订理由见
PromptBuilder KDoc 偏差 5 与 PipelineRegexRouting）。重跑本生成器会退回失真期望。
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
# fixture 构造助手
# ══════════════════════════════════════════════════════════════

def e(uid, keys=None, sec=None, content='', title='', enabled=True, constant=False,
      selective=False, logic=0, pos=1, depth=4, role=0, order=100, prob=100,
      use_prob=False):
    """世界书条目（字段名 = MineChat 领域模型 WorldBookEntry，Kotlin 侧照此解析）。"""
    return {
        'uid': uid, 'title': title, 'keys': keys or [], 'keysecondary': sec or [],
        'content': content, 'enabled': enabled, 'constant': constant,
        'selective': selective, 'selectiveLogic': logic, 'position': pos,
        'depth': depth, 'role': role, 'sortOrder': order,
        'probability': prob, 'useProbability': use_prob,
    }


def book(bid, source, entries, enabled=True):
    return {'id': bid, 'source': source, 'bookEnabled': enabled, 'entries': entries}


def norm(fx, source):
    """fixture 条目 → worldinfo.py 工作 dict（语义 = Kotlin WorldInfoEntry.from）。"""
    return {
        'uid': fx['uid'], 'source': source, 'comment': fx['title'],
        'key': list(fx['keys']), 'keysecondary': list(fx['keysecondary']),
        'content': fx['content'], 'enabled': fx['enabled'],
        'constant': fx['constant'], 'selective': fx['selective'],
        'selectiveLogic': fx['selectiveLogic'], 'position': fx['position'],
        'depth': fx['depth'], 'role': fx['role'], 'order': fx['sortOrder'],
        'probability': fx['probability'], 'use_probability': fx['useProbability'],
    }


def sc(sid, name, find, replace='', trim=None, placement=None, disabled=False,
       scope=0):
    """归一化正则脚本（regex_engine.run/summarize 直接消费；Kotlin 侧映射 RegexScript）。"""
    return {'id': sid, 'name': name, 'find': find, 'replace': replace,
            'trim': trim or [], 'placement': placement or [],
            'disabled': disabled, 'scope': scope,
            'markdownOnly': False, 'promptOnly': False, 'runOnEdit': True,
            'substituteRegex': 0, 'minDepth': None, 'maxDepth': None}


def prompt(identifier, name=None, role='system', content='', marker=False,
           system_prompt=True):
    return {'identifier': identifier, 'name': name or identifier,
            'role': role, 'content': content,
            'system_prompt': system_prompt, 'marker': marker}


def oi(identifier, enabled=True):
    return {'identifier': identifier, 'enabled': enabled}


def group(character_id, order):
    return {'character_id': character_id, 'order': order}


def preset_json(name, prompts, groups, **root_keys):
    p = {'name': name, 'prompts': prompts, 'prompt_order': groups}
    p.update(root_keys)
    return p


def make_card(name='测试角色', first_mes='开场白', description='', personality='',
         scenario='', mes_example='', system_prompt='',
         post_history_instructions='', creator_notes='', character_version=''):
    """ST 键名扁平卡（= card['data']；顶层镜像由 run_case 补）。"""
    return {'name': name, 'first_mes': first_mes, 'description': description,
            'personality': personality, 'scenario': scenario,
            'mes_example': mes_example, 'system_prompt': system_prompt,
            'post_history_instructions': post_history_instructions,
            'creator_notes': creator_notes,
            'character_version': character_version}


XIAJIN_ORDER = ['main', 'worldInfoBefore', 'personaDescription',
                'charDescription', 'charPersonality', 'scenario',
                'enhanceDefinitions', 'nsfw', 'worldInfoAfter',
                'dialogueExamples', 'chatHistory', 'jailbreak']

# 配置默认值 = PipelineConfig 默认（st_pipeline/配置.py 实配；两侧必须一致）
DEFAULTS = {
    'userName': 'User', 'model': 'test-model',
    'cardRequire': ['name', 'first_mes'], 'cardOverride': {},
    'presetEnabled': True, 'presetOnlyEnabled': True, 'usePresetSampling': True,
    'wiStrategy': 'evenly', 'wiAscending': True, 'wiTieBreak': 'uid_desc',
    'wiPositionOverrides': {}, 'wiOnlyEnabled': True, 'wiDoActivation': True,
    'wiRecursionRounds': 10, 'wiInjectDepth': True,
    'regexExecute': False, 'regexPlacements': [1, 5], 'regexOnlyNames': [],
    'historyWrap': {}, 'extensionPrompts': {},
    'manualTemperature': 1.0, 'manualMaxTokens': 2048, 'manualStream': False,
    'squashSystem': None, 'dropEmpty': True,
}

SAMPLING_KEYS = [('temperature', 'temperature'), ('topP', 'top_p'),
                 ('topK', 'top_k'), ('topA', 'top_a'), ('minP', 'min_p'),
                 ('repetitionPenalty', 'repetition_penalty'),
                 ('frequencyPenalty', 'frequency_penalty'),
                 ('presencePenalty', 'presence_penalty'),
                 ('maxTokens', 'max_tokens'), ('stream', 'stream')]
GROUP_ID = 100001  # prompt_order 组选择键（配置.py PRESET.group_id）

CARD_KEY_MAP = [('name', 'name'), ('description', 'description'),
                ('personality', 'personality'), ('scenario', 'scenario'),
                ('first_mes', 'firstMes'), ('mes_example', 'mesExample'),
                ('system_prompt', 'systemPrompt'),
                ('post_history_instructions', 'postHistoryInstructions'),
                ('creator_notes', 'creatorNotes'),
                ('character_version', 'characterVersion')]


def kotlin_card(d):
    """ST 键名卡 → PipelineCard 的 camelCase JSON（Kotlin 侧照此构造）。"""
    return {ck: d.get(sk) or '' for sk, ck in CARD_KEY_MAP}


def make_cfg(kn):
    """knobs（camelCase 全量 = PipelineConfig 25 键）→ assembler 的 cfg 六段。
    键名与 assembler.py 消费面逐一对应（CARD/PRESET/REQUEST/WORLD_INFO/REGEX/
    EXTENSION_PROMPTS + _load_lorebook 占位——collect 已被 monkeypatch，不会调到）。"""
    return {
        'CARD': {'require': kn['cardRequire'], 'override': kn['cardOverride']},
        'PRESET': {'enabled': kn['presetEnabled'], 'group_id': GROUP_ID,
                   'only_enabled': kn['presetOnlyEnabled'],
                   'use_preset_sampling': kn['usePresetSampling']},
        'REQUEST': {'model': kn['model'], 'drop_empty': kn['dropEmpty'],
                    'squash_system': kn['squashSystem'],
                    'temperature': kn['manualTemperature'],
                    'max_tokens': kn['manualMaxTokens'],
                    'stream': kn['manualStream']},
        'WORLD_INFO': {'strategy': kn['wiStrategy'],
                       'sort_ascending': kn['wiAscending'],
                       'tie_break': kn['wiTieBreak'],
                       'position_overrides': kn['wiPositionOverrides'],
                       'only_enabled': kn['wiOnlyEnabled'],
                       'do_activation': kn['wiDoActivation'],
                       'recursion_rounds': kn['wiRecursionRounds'],
                       'inject_depth': kn['wiInjectDepth']},
        'REGEX': {'execute': kn['regexExecute'],
                  'execute_placements': kn['regexPlacements'],
                  'only_names': kn['regexOnlyNames']},
        'EXTENSION_PROMPTS': kn['extensionPrompts'],
        '_load_lorebook': lambda p: {'entries': []},
    }


def run_case(case_id, card=None, preset=None, books=None, scripts=None,
             hist=None, **knobs):
    """跑一个用例：monkeypatch WI.collect（书级开关 + norm 直建，边界见文件头）
    → assembler.build 全链 → 期望四件套（messages/sampling/unresolved/trace）。"""
    kn = dict(DEFAULTS)
    kn.update(knobs)
    card = card if card is not None else make_card()
    books = books or []
    scripts = scripts or []
    hist = hist or []

    d = dict(card)                 # data 层（build 会就地覆盖 override 字段）
    card_obj = dict(card)          # 顶层镜像（Python 校验查双份）
    card_obj['data'] = d
    ch = {'messages': [{'role': m['role'], 'content': m['content'],
                        'from_card': m.get('fromCard', False)} for m in hist],
          '包装规则': kn['historyWrap']}

    def _collect(wi_c, dd, load_fn):
        """= Kotlin WorldBookCollector.collect：按 source 入四路桶（书级开关已退役，
        bookEnabled 为休眠字段不过滤）。"""
        buckets = {'character': [], 'global': [], 'chat': [], 'persona': []}
        stats = {}
        for b in books:
            src = b['source']
            stats[src] = stats.get(src, 0) + len(b['entries'])
            for fx in b['entries']:
                buckets.setdefault(src, []).append(norm(fx, src))
        return buckets, stats

    orig = WI.collect
    WI.collect = _collect
    try:
        body, report, _ = assembler.build(
            card_obj, '测试', preset, [], '', '', scripts,
            make_cfg(kn), ch, log=lambda *a: None)
    finally:
        WI.collect = orig

    messages = [{'role': m['role'], 'content': m['content'], 'slot': r['slot']}
                for m, r in zip(body['messages'], report['messages'])]
    return {
        'id': case_id,
        'card': kotlin_card(card),   # 覆盖前原卡（override 走 config，两侧同演）
        'preset': preset,
        'groupId': GROUP_ID,
        'books': books,
        'scripts': scripts,
        'hist': hist,
        'config': kn,
        'expect': {
            'messages': messages,
            'sampling': {k: body.get(pyk) for k, pyk in SAMPLING_KEYS},
            'unresolved': report['未替换宏'],
            'trace': report['预设']['展开轨迹'],
        },
    }

# ══════════════════════════════════════════════════════════════
# 用例
# ══════════════════════════════════════════════════════════════

def case_full_chain():
    """全链贯通：宏（setvar/getvar 跨消息、outlet、input、lastMessage、未替换宏）、
    卡字段宏、历史包装、from_card 开场白回落、双书合并、递归激活（round2 拉花）、
    AT_DEPTH 分组注入、OUTLET、WI 正则(5)、全消息正则(1)、扩展提示词、wi_format、
    预设采样。"""
    fc = make_card(
        name='测试角色', first_mes='欢迎光临，{{user}}。',
        description='{{char}}经营一家咖啡馆。', personality='温和',
        mes_example='<START>\n{{user}}: 你好\n{{char}}: 欢迎光临',
        system_prompt='主提示词：{{char}}', post_history_instructions='越狱位',
        creator_notes='作者注', character_version='1.0')
    cb = book('cb1', 'character', [
        e('w1', constant=True, pos=0, order=10,
          content='世界规则：{{char}}的咖啡馆。特色是拉花'),
        e('w2', keys=['拉花'], pos=1, order=20, content='拉花是一门手艺'),
        e('w3', keys=['咖啡'], pos=1, order=30, content='咖啡知识'),
        e('w4', constant=True, pos=4, depth=2, role=0, order=40, content='深度甲'),
        e('w5', constant=True, pos=4, depth=2, role=0, order=50, content='深度乙'),
        e('w6', constant=True, pos=7, order=60, content='出口值{{user}}'),
    ])
    gb = book('gb1', 'global', [
        e('g1', constant=True, pos=1, order=15, content='全局补充'),
    ])
    scripts = [
        sc('r1', '知识改写', '知识', '学问', placement=[5]),
        sc('r2', '问候改写', '你好呀', '您好', placement=[1]),
    ]
    prompts = [
        prompt('main', marker=True, content='MAIN兜底'),
        prompt('setupVars', marker=False, content='{{setvar::flag::已设置}}'),
        prompt('stateCheck', marker=False,
               content='变量={{getvar::flag}} 输入={{input}} 出口={{outlet::w6}} '
                       '末条={{lastMessage}} 未知={{noSuchMacro}}'),
        prompt('worldInfoBefore', marker=True),
        prompt('personaDescription', marker=True),
        prompt('charDescription', marker=True),
        prompt('charPersonality', marker=True),
        prompt('scenario', marker=True),
        prompt('enhanceDefinitions', marker=False),
        prompt('nsfw', marker=False),
        prompt('worldInfoAfter', marker=True),
        prompt('dialogueExamples', marker=True),
        prompt('chatHistory', marker=True),
        prompt('jailbreak', marker=True),
    ]
    order = [oi(p['identifier']) for p in prompts]
    preset = preset_json('全链预设', prompts, [group(GROUP_ID, order)],
                         wi_format='【书】\n{0}', temperature=0.72, top_p=0.95,
                         openai_max_tokens=4096, stream_openai=True)
    return run_case(
        'full_chain', card=fc, preset=preset, books=[cb, gb], scripts=scripts,
        hist=[{'role': 'assistant', 'content': '', 'fromCard': True},
              {'role': 'user', 'content': '你好呀'},
              {'role': 'assistant', 'content': '{{char}}微笑着点头'},
              {'role': 'user', 'content': '来杯咖啡'}],
        regexExecute=True,
        historyWrap={'assistant': '【{content}】'},
        extensionPrompts={'1_memory': '记忆扩展：{{user}}'})


def case_squash_on():
    """squash：连续 system 以 '\n' 合并、slot 以 '+' 连接；groupNudge 排除位断链；
    空 system 丢弃；jailbreak 被非 system 断链后独立、再并入 chromadb。"""
    fc = make_card(name='角色二', first_mes='开场二', description='角色描述',
                   post_history_instructions='越狱')
    cb = book('cb1', 'character',
              [e('b1', constant=True, pos=0, order=10, content='前置书')])
    prompts = [
        prompt('main', marker=True, content='MAIN'),
        prompt('worldInfoBefore', marker=True),
        prompt('charDescription', marker=True),
        prompt('groupNudge', marker=False, content='群组提示'),
        prompt('customSys', marker=False, content='自定义系统'),
        prompt('chatHistory', marker=True),
        prompt('jailbreak', marker=True),
    ]
    preset = preset_json('squash预设', prompts,
                         [group(GROUP_ID, [oi(p['identifier']) for p in prompts])],
                         squash_system_messages=True)
    return run_case(
        'squash_on', card=fc, preset=preset, books=[cb],
        hist=[{'role': 'user', 'content': '第一句'},
              {'role': 'assistant', 'content': '回复一'}],
        dropEmpty=False,
        extensionPrompts={'chromadb': '向量库内容'})


def case_no_preset():
    """无预设回退：裸 charDescription + 历史行；squash 丢空 system；手动采样三件套。"""
    fc = make_card(name='角色三', first_mes='开场', description='')
    return run_case(
        'no_preset', card=fc, preset=None,
        hist=[{'role': 'assistant', 'content': '', 'fromCard': True},
              {'role': 'user', 'content': '问题'}],
        presetEnabled=False, squashSystem=True, dropEmpty=False)


def case_override_and_validation():
    """cardRequire=['name'] 容忍空 first_mes；override 非空覆盖（personality 带宏、
    first_mes 补开场白回落）；预设无采样键 → sampling 全 null（Python 滤 None）。"""
    fc = make_card(name='角色四', first_mes='')
    prompts = [prompt('charPersonality', marker=True),
               prompt('chatHistory', marker=True)]
    preset = preset_json('覆盖预设', prompts,
                         [group(GROUP_ID, [oi(p['identifier']) for p in prompts])])
    return run_case(
        'override_and_validation', card=fc, preset=preset,
        hist=[{'role': 'assistant', 'content': '', 'fromCard': True},
              {'role': 'user', 'content': '测试'}],
        cardRequire=['name'],
        cardOverride={'personality': '覆盖性格{{user}}', 'first_mes': '补开场'})


def case_wi_positions():
    """8 位置全谱：BEFORE/AFTER/AN_TOP/AN_BOTTOM/AT_DEPTH/EM_TOP/EM_BOTTOM/OUTLET；
    位置覆盖 p1→BEFORE；wi_format '<{0}>'；AT_DEPTH d1 role2 → assistant 注入 k=0；
    AN/EM 不消费、OUTLET 不出现在消息里。"""
    fc = make_card(name='角色五', first_mes='开场五')
    entries = [e(f'p{i}', constant=True, pos=i, order=i * 10, content=f'位置{i}')
               for i in range(8)]
    # p4：AT_DEPTH 深度1 role2 → assistant 注入；另加 role1 → user 分支
    # （role0→system 分支由 full_chain 的 w4/w5 覆盖）
    entries[4] = e('p4', constant=True, pos=4, depth=1, role=2, order=40,
                   content='位置4')
    entries.append(e('p8', constant=True, pos=4, depth=2, role=1, order=80,
                     content='位置8'))
    cb = book('cb1', 'character', entries)
    prompts = [prompt('worldInfoBefore', marker=True),
               prompt('worldInfoAfter', marker=True),
               prompt('chatHistory', marker=True)]
    preset = preset_json('位置预设', prompts,
                         [group(GROUP_ID, [oi(p['identifier']) for p in prompts])],
                         wi_format='<{0}>')
    return run_case('wi_positions', card=fc, preset=preset, books=[cb],
                    hist=[{'role': 'user', 'content': '锚点'}],
                    wiPositionOverrides={'p1': 0})


def case_regex_placements():
    """regexPlacements=[5]：s1(pl 1) 全程被滤；s2(pl 5) WI 通道 + 全消息通道都命中
    （全消息不分角色）；s3 停用跳过。丙 字全程存活。"""
    fc = make_card(name='角色六', first_mes='开场六', description='乙描述丙')
    cb = book('cb1', 'character',
              [e('k1', constant=True, pos=1, order=10, content='乙内容丙')])
    scripts = [
        sc('s1', '甲脚本', '甲', 'A', placement=[1]),
        sc('s2', '乙脚本', '乙', 'B', placement=[5]),
        sc('s3', '丙脚本', '丙', 'C', placement=[5], disabled=True),
    ]
    prompts = [prompt('charDescription', marker=True),
               prompt('worldInfoAfter', marker=True),
               prompt('chatHistory', marker=True)]
    preset = preset_json('正则预设', prompts,
                         [group(GROUP_ID, [oi(p['identifier']) for p in prompts])])
    return run_case('regex_placements', card=fc, preset=preset, books=[cb],
                    scripts=scripts,
                    hist=[{'role': 'user', 'content': '乙用户丙'},
                          {'role': 'assistant', 'content': '乙回复丙'}],
                    regexExecute=True, regexPlacements=[5])


def case_regex_only_names():
    """only_names=['甲']：同名过滤在 WI 通道与全消息通道都生效，乙脚本全程不跑。"""
    fc = make_card(name='角色七', first_mes='开场七', description='X描述')
    cb = book('cb1', 'character',
              [e('k1', constant=True, pos=1, order=10, content='X书')])
    scripts = [
        sc('j1', '甲', 'X', '甲替', placement=[1, 5]),
        sc('j2', '乙', 'X', '乙替', placement=[1, 5]),
    ]
    prompts = [prompt('charDescription', marker=True),
               prompt('worldInfoAfter', marker=True),
               prompt('chatHistory', marker=True)]
    preset = preset_json('白名单预设', prompts,
                         [group(GROUP_ID, [oi(p['identifier']) for p in prompts])])
    return run_case('regex_only_names', card=fc, preset=preset, books=[cb],
                    scripts=scripts,
                    hist=[{'role': 'user', 'content': 'X输入'}],
                    regexExecute=True, regexOnlyNames=['甲'])


def case_sampling_manual():
    """use_preset_sampling=False → 手动三件套 {0.5,100,True}，预设采样键被忽略。"""
    prompts = [prompt('main', marker=False, content='M')]
    preset = preset_json('手动采样预设', prompts,
                         [group(GROUP_ID, [oi('main')])],
                         temperature=0.9, openai_max_tokens=4096)
    return run_case('sampling_manual', preset=preset,
                    hist=[{'role': 'user', 'content': 'hi'}],
                    usePresetSampling=False, manualTemperature=0.5,
                    manualMaxTokens=100, manualStream=True)


def case_sampling_preset():
    """预设采样：只设 temperature/openai_max_tokens → 其余键 null（未设即不发）。"""
    prompts = [prompt('main', marker=False, content='M9')]
    preset = preset_json('预设采样', prompts,
                         [group(GROUP_ID, [oi('main')])],
                         temperature=0.9, openai_max_tokens=999)
    return run_case('sampling_preset', preset=preset,
                    hist=[{'role': 'user', 'content': 'hi'}])


def main():
    cases = [case_full_chain(), case_squash_on(), case_no_preset(),
             case_override_and_validation(), case_wi_positions(),
             case_regex_placements(), case_regex_only_names(),
             case_sampling_manual(), case_sampling_preset()]
    out = os.path.join(HERE, 'pipeline_golden.json')
    with io.open(out, 'w', encoding='utf-8') as f:
        json.dump({'cases': cases}, f, ensure_ascii=False, indent=1)
    print('OK', out, len(cases), 'cases')
    for c in cases:
        print(' -', c['id'], len(c['expect']['messages']), 'msgs,',
            'unresolved =', c['expect']['unresolved'])


if __name__ == '__main__':
    main()
