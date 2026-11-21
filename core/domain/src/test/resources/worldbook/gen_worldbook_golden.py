# -*- coding: utf-8 -*-
"""
阶段 D 世界书 golden 生成器。

调用权威参考 worldinfo.py（st_pipeline）跑全链：
  收集分桶 → merge 排序 → apply_overrides → only_enabled 过滤
  → activate(_recursive) → split_by_position → join/format_wi → group_depth
Kotlin 侧 WorldBookGoldenTest 读取产物 worldbook_golden.json 逐字节断言。

运行（在本目录）：
  PYTHONIOENCODING=utf-8 /d/CodeEnv/Python/3.13.14/python gen_worldbook_golden.py
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, *(['..'] * 6)))
PIPE = os.path.join(ROOT, 'design', '功能', 'ST组装管线', 'st_pipeline')
sys.path.insert(0, PIPE)
import worldinfo as WI  # noqa: E402

OUT = os.path.join(HERE, 'worldbook_golden.json')


def e(uid, keys=None, sec=None, content='', title='', enabled=True, constant=False,
      selective=False, logic=0, pos=1, depth=4, role=0, order=100, prob=100, use_prob=False):
    """fixture 条目（字段名 = MineChat 领域模型 WorldBookEntry，Kotlin 侧照此解析）。"""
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


CASES = [
    # 天书江湖录报告形状复现：16 条（2 停用），uid15 常驻内容含「武斗会」→
    # 递归第 2 轮命中 uid4（key=武斗会，order 100）追加在激活序末尾。
    {'id': 'tianshu_shape',
     'books': [book('bk_card', 'character', [
         e('0', constant=True, pos=4, depth=5, role=1, order=989, content='世界规则'),
         e('1', enabled=False, order=500, content='停用条目一'),
         e('2', constant=True, pos=4, depth=4, role=1, order=998, content='人物·甲'),
         e('3', constant=True, pos=0, order=10, content='开场定位'),
         e('4', keys=['武斗会'], pos=0, order=100, content='武斗会规则'),
         e('5', constant=True, pos=0, order=99, content='文风约束'),
         e('6', constant=True, pos=4, depth=4, role=0, order=100, content='地理·城镇'),
         e('7', constant=True, pos=4, depth=5, role=0, order=988, content='势力分布'),
         e('8', constant=True, pos=4, depth=3, role=0, order=999, content='物品清单'),
         e('9', constant=True, pos=4, depth=2, role=0, order=996, content='历史年表'),
         e('10', constant=True, pos=4, depth=2, role=0, order=990, content='武学体系'),
         e('11', constant=True, pos=4, depth=4, role=0, order=987, content='人物·乙'),
         e('12', constant=True, order=999, content='结尾提醒'),
         e('13', constant=True, pos=0, order=11, content='角色卡核心'),
         e('14', enabled=False, pos=0, order=500, content='停用条目二'),
         e('15', constant=True, order=998, content='剧情控制：引导User参加武斗会'),
     ])],
     'options': {'scanText': '天书江湖录开场：User 初入城镇'}},

    # evenly：global+character 先拼接打 _i 再排 → 同 order 按数组下标（g2 先于 c1）。
    {'id': 'merge_evenly_ties',
     'books': [
         book('bk_c', 'character', [
             e('c1', constant=True, order=10, content='c1'),
             e('c2', constant=True, order=20, content='c2')]),
         book('bk_g', 'global', [
             e('g1', constant=True, order=20, content='g1'),
             e('g2', constant=True, order=10, content='g2'),
             e('g3', constant=True, order=20, content='g3')])],
     'options': {'doActivation': False}},

    # character_first：各桶【未打标】先排 → 同 order tie 退回 uid 串比较。
    {'id': 'merge_char_first',
     'books': [
         book('bk_c', 'character', [
             e('c1', constant=True, order=10, content='c1'),
             e('c2', constant=True, order=20, content='c2')]),
         book('bk_g', 'global', [
             e('g1', constant=True, order=20, content='g1'),
             e('g2', constant=True, order=10, content='g2'),
             e('g3', constant=True, order=20, content='g3')])],
     'options': {'strategy': 'character_first', 'doActivation': False}},
    {'id': 'merge_global_first',
     'books': [
         book('bk_c', 'character', [
             e('c1', constant=True, order=10, content='c1'),
             e('c2', constant=True, order=20, content='c2')]),
         book('bk_g', 'global', [
             e('g1', constant=True, order=20, content='g1'),
             e('g2', constant=True, order=10, content='g2'),
             e('g3', constant=True, order=20, content='g3')])],
     'options': {'strategy': 'global_first', 'doActivation': False}},

    # 降序：order 大的在前；同 order 组内仍是 +_i（g1 先于 g3）。
    {'id': 'merge_descending',
     'books': [
         book('bk_c', 'character', [
             e('c1', constant=True, order=10, content='c1'),
             e('c2', constant=True, order=20, content='c2')]),
         book('bk_g', 'global', [
             e('g1', constant=True, order=20, content='g1'),
             e('g2', constant=True, order=10, content='g2'),
             e('g3', constant=True, order=20, content='g3')])],
     'options': {'ascending': False, 'doActivation': False}},

    # array_reverse：同 order 组内 = 合并数组下标逆序（a2,a1,g1）。
    # 只放 character/global（evenly 会先打 _i）；chat/persona 未打标 +
    # array_reverse 在 Python 是 -字符串 TypeError（Kotlin 侧另行行为测试）。
    {'id': 'array_reverse_tie',
     'books': [
         book('bk_c', 'character', [
             e('a1', constant=True, order=10, content='a1'),
             e('a2', constant=True, order=10, content='a2'),
             e('a3', constant=True, order=5, content='a3')]),
         book('bk_g', 'global', [e('g1', constant=True, order=10, content='g1')])],
     'options': {'tieBreak': 'array_reverse', 'doActivation': False}},

    # 书级开关已退役（MineChat 决策：ST lorebook JSON 无库级开关，enabled 为休眠
    # 字段，Collector 不过滤）——bk_off 照常进桶；本用例即防「书级过滤」复活的回归钉。
    {'id': 'book_level_switch',
     'books': [
         book('bk_on', 'character', [
             e('x1', constant=True, order=1, content='x1'),
             e('x2', constant=True, order=2, content='x2')]),
         book('bk_off', 'character', [e('y1', constant=True, order=0, content='y1')],
              enabled=False),
         book('bk_g', 'global', [e('z1', constant=True, order=0, content='z1')])],
     'options': {'scanText': ''}},

    # chat/persona 恒最前（uid 串 tie：ch1 先于 ch2，与数组顺序无关）。
    {'id': 'chat_persona_priority',
     'books': [
         book('bk_ch', 'chat', [
             e('ch2', constant=True, order=5, content='ch2'),
             e('ch1', constant=True, order=5, content='ch1')]),
         book('bk_p', 'persona', [e('p1', constant=True, order=1, content='p1')]),
         book('bk_c', 'character', [e('c1', constant=True, order=9, content='c1')]),
         book('bk_g', 'global', [e('g1', constant=True, order=9, content='g1')])],
     'options': {'scanText': ''}},
    # position 覆盖：停用条目 ov2 的命中照样记录（覆盖发生在 only_enabled 过滤前）；
    # 未知 uid 'nope' 不产生命中。
    {'id': 'overrides_and_disabled',
     'books': [book('bk_c', 'character', [
         e('ov1', constant=True, pos=0, order=1, depth=2, role=0, content='ov1内容'),
         e('ov2', constant=True, enabled=False, order=2, content='ov2内容'),
         e('ov3', constant=True, order=3, content='ov3内容')])],
     'options': {'overrides': {'ov1': 4, 'ov2': 0, 'nope': 6}, 'scanText': ''}},

    # 激活闸门全谱：装饰器/常驻/空主键/大小写/正则/字面量兜底/多 key 任一。
    {'id': 'activation_gates',
     'books': [book('bk_c', 'character', [
         e('g1', order=1, content='@@activate\n强制激活'),
         e('g2', constant=True, order=2, content='@@dont_activate'),
         e('g3', order=3, content='@@activation 开头不是激活词'),
         e('g4', order=4, content='x @@activate'),
         e('g5', constant=True, order=5, content='常驻内容'),
         e('g6', keys=[''], order=6, content='空主键'),
         e('g7', keys=['ALICE'], order=7, content='g7'),
         e('g8', keys=['a.c'], order=8, content='g8'),
         e('g9', keys=['['], order=9, content='g9'),
         e('g10', keys=['bob'], order=10, content='g10'),
         e('g11', keys=['qq', 'rr'], order=11, content='g11')])],
     'options': {'scanText': '开场 alice 和 aXc 以及 [ 括号 rr'}},

    # 副关键词 × selectiveLogic 矩阵（selective=False 的 s11 照样判逻辑 = ST 怪癖）。
    {'id': 'secondary_logic_matrix',
     'books': [book('bk_c', 'character', [
         e('s1', keys=['p'], sec=['x'], logic=0, order=1, content='s1'),
         e('s2', keys=['p'], sec=['x', 'z'], logic=0, order=2, content='s2'),
         e('s3', keys=['p'], sec=['x', 'z'], logic=3, order=3, content='s3'),
         e('s4', keys=['p'], sec=['x', 'y'], logic=3, order=4, content='s4'),
         e('s5', keys=['p'], sec=['x', 'y'], logic=1, order=5, content='s5'),
         e('s6', keys=['p'], sec=['x', 'z'], logic=1, order=6, content='s6'),
         e('s7', keys=['p'], sec=['x'], logic=2, order=7, content='s7'),
         e('s8', keys=['p'], sec=['z'], logic=2, order=8, content='s8'),
         e('s9', keys=['p'], sec=[''], logic=0, order=9, content='s9'),
         e('s10', keys=['p'], sec=['['], logic=0, order=10, content='s10'),
         e('s11', keys=['p'], sec=['z'], logic=0, order=11, selective=False,
           content='s11')])],
     'options': {'scanText': 'pxy'}},
    # 递归链：常驻 rA 内容含「触发词B」→ 第2轮 rB → 其内容含「触发词C」→ 第3轮 rC；
    # rD 永不命中 → rounds=3，新增恒追加在激活序末尾。
    {'id': 'recursion_chain',
     'books': [book('bk_c', 'character', [
         e('rA', constant=True, order=1, content='甲：触发词B 现身'),
         e('rB', keys=['触发词B'], order=2, content='乙：引出触发词C'),
         e('rC', keys=['触发词C'], order=3, content='丙：链尾'),
         e('rD', keys=['从不出现'], order=4, content='丁')])],
     'options': {'scanText': '链头'}},

    # 同链条但 maxRounds=2：第 3 轮的 rC 来不及激活 → 「未激活」。
    {'id': 'max_rounds_cap',
     'books': [book('bk_c', 'character', [
         e('rA', constant=True, order=1, content='甲：触发词B 现身'),
         e('rB', keys=['触发词B'], order=2, content='乙：引出触发词C'),
         e('rC', keys=['触发词C'], order=3, content='丙：链尾'),
         e('rD', keys=['从不出现'], order=4, content='丁')])],
     'options': {'scanText': '链头', 'maxRounds': 2}},

    # AT_DEPTH 分组：组内 unshift 逆序（同 order d2 先于 d1）、role 分组、
    # 空白 content 滤除、组间 -depth 稳定排序。
    {'id': 'depth_grouping',
     'books': [book('bk_c', 'character', [
         e('d1', constant=True, pos=4, depth=2, role=0, order=10, content='d1'),
         e('d2', constant=True, pos=4, depth=2, role=0, order=10, content='d2'),
         e('d3', constant=True, pos=4, depth=2, role=0, order=20, content='d3'),
         e('d4', constant=True, pos=4, depth=3, role=0, order=10, content='d4'),
         e('d5', constant=True, pos=4, depth=2, role=1, order=10, content='d5'),
         e('d6', constant=True, pos=4, depth=2, role=0, order=10, content='   '),
         e('d7', constant=True, pos=4, depth=5, role=0, order=1, content='d7')])],
     'options': {'scanText': ''}},

    # 8 位分桶 + join 跳空白 + format_wi 全量替换 {0} + OUTLET 收集。
    {'id': 'position_split_and_format',
     'books': [book('bk_c', 'character', [
         e('p0', constant=True, pos=0, order=1, content='P0内容'),
         e('p1', constant=True, pos=1, order=2, content='P1内容'),
         e('p2', constant=True, pos=2, order=3, content='P2内容'),
         e('p3', constant=True, pos=3, order=4, content='P3内容'),
         e('p4', constant=True, pos=4, order=5, content='P4内容'),
         e('p5', constant=True, pos=5, order=6, content='P5内容'),
         e('p6', constant=True, pos=6, order=7, content='P6内容'),
         e('p7', constant=True, pos=7, order=8, content='P7内容'),
         e('pb', constant=True, pos=0, order=9, content='  ')])],
     'options': {'scanText': '', 'wiFormat': '{0}|{0}'}},

    # only_enabled=False：停用条目照样进激活与注入。
    {'id': 'only_enabled_off',
     'books': [book('bk_c', 'character', [
         e('n1', constant=True, enabled=False, pos=0, order=1, content='N1'),
         e('n2', constant=True, order=2, content='N2')])],
     'options': {'scanText': '', 'onlyEnabled': False}},

    # do_activation=False：不做激活扫描，合并序原样全量注入（rounds=0）。
    {'id': 'no_activation',
     'books': [book('bk_c', 'character', [
         e('k1', keys=['从不'], order=1, content='K1'),
         e('k2', constant=True, order=2, content='K2')])],
     'options': {'scanText': '', 'doActivation': False}},

    # 空书：激活一轮也没发生 → rounds 仍为 1（Python 怪癖）；format_wi('') → ''。
    {'id': 'empty_books',
     'books': [],
     'options': {'scanText': '', 'wiFormat': '<w>{0}</w>'}},
]


def run_case(case):
    """跑一个 fixture 用例：与 Kotlin WorldBookGoldenTest 的调用链一一对应。"""
    opts = case.get('options', {})
    strategy = opts.get('strategy', 'evenly')
    ascending = opts.get('ascending', True)
    tie_break = opts.get('tieBreak', 'uid_desc')
    overrides = {k: int(v) for k, v in opts.get('overrides', {}).items()}
    only_enabled = opts.get('onlyEnabled', True)
    do_activation = opts.get('doActivation', True)
    max_rounds = opts.get('maxRounds', 10)
    scan_text = opts.get('scanText', '')
    wi_format = opts.get('wiFormat', '')

    # ① 收集分桶（书级开关已退役不消费，对照 WorldBookCollector：bookEnabled 休眠）
    buckets = {'character': [], 'global': [], 'chat': [], 'persona': []}
    for b in case.get('books', []):
        for fx in b['entries']:
            buckets[b['source']].append(norm(fx, b['source']))
    stats = {s.upper(): len(v) for s, v in buckets.items() if v}

    # ② 合并排序 → ③ position 覆盖 → ④ only_enabled 过滤（assembler 消费顺序）
    merged = WI.merge(buckets, strategy=strategy, ascending=ascending,
                      tie_break=tie_break)
    before_filter = [x['uid'] for x in merged]
    merged, hits = WI.apply_overrides(merged, overrides)
    entries = [x for x in merged if x['enabled']] if only_enabled else list(merged)
    merged_uids = [x['uid'] for x in entries]

    # ⑤ 激活（首轮逐条原因单独留档：activate_recursive 会把它们统一改成「未激活」）
    if do_activation:
        _, first_skipped = WI.activate(entries, scan_text)
        activated, skipped, rounds = WI.activate_recursive(
            entries, scan_text, max_rounds=max_rounds)
    else:
        first_skipped = []
        activated, skipped, rounds = entries, [], 0

    # ⑥ 分位注入
    by_pos = WI.split_by_position(activated)
    return {
        'id': case['id'], 'books': case.get('books', []),
        'options': case.get('options', {}),
        'expect': {
            'stats': stats,
            'mergedUidsBeforeFilter': before_filter,
            'overrideHits': [[u, o, n] for u, o, n in hits],
            'mergedUids': merged_uids,
            'activatedUids': [x['uid'] for x in activated],
            'rounds': rounds,
            'firstRoundSkipped': [[u, r] for u, r in first_skipped],
            'skipped': [[u, r] for u, r in skipped],
            'byPosition': {WI.POS_NAME[p]: [x['uid'] for x in lst]
                           for p, lst in by_pos.items()},
            'joinedBefore': WI.format_wi(WI.join(by_pos[0]), wi_format),
            'joinedAfter': WI.format_wi(WI.join(by_pos[1]), wi_format),
            'depthGroups': [{'depth': g['depth'], 'role': g['role'],
                             'uids': [x['uid'] for x in g['entries']],
                             'content': g['content']}
                            for g in WI.group_depth(by_pos[4])],
            'outlets': {x['uid']: x['content'] for x in by_pos[7]},
        },
    }


def main():
    cases = [run_case(c) for c in CASES]
    with open(OUT, 'w', encoding='utf-8') as f:
        json.dump({'cases': cases}, f, ensure_ascii=False, indent=1)
    print('written %s: %d cases' % (OUT, len(cases)))


if __name__ == '__main__':
    main()
