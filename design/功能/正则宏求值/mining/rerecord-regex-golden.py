# -*- coding: utf-8 -*-
# rerecord-regex-golden.py — regex_golden.json ST-wins 重录（一次性工具）：
# 输入 = 既有 golden（Python 基线 36 例）+ mining/out/probe-regex.json（活体 ST 重放，双跑一致）；
# 10 例分歧按 ST 真值重录 output（其中 5 例编译死/no-op 同步改 applied 记录），每例附 note
# （ST 行号坐标 + probe2 佐证用例名）；26 例一致保留；写入 _meta 重录块（封存标记，
# gen_regex_golden.py 按 macro 先例以 docstring banner 封存 = 防回退）。零手推：output 全部
# 来自探针收割，note 仅为坐标注解。
import json, io, os, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')

HERE = os.path.dirname(os.path.abspath(__file__))
GOLDEN = 'D:/Mine/MineChat/core/domain/src/test/resources/regex/regex_golden.json'
PROBE = os.path.join(HERE, 'out', 'probe-regex.json')

probe = json.load(open(PROBE, encoding='utf-8'))
st_out = {r['id']: r.get('output') for r in probe['golden']}
diverged_ids = [d['id'] for d in probe['diverged']]

COMPILE_FAIL = {  # output == input（脚本 no-op）的 5 例：applied 改编译失败记录
    'empty_pattern_inserts_at_zero', 'flag_x_verbose', 'named_group_py_syntax',
    'named_unparticipated_keeps_placeholder', 'trim_not_on_named_or_match',
}

NOTES = {
    'empty_pattern_inserts_at_zero':
        "ST engine.js:393 !findRegex 守卫直接 no-op（'' 亦过不了 utils.js:1391 解析式 (.+)）；Python 空模式零宽插入 = 失真",
    'flag_x_verbose':
        "x 过 utils.js:1394 白名单但 JS RegExp 无 x 旗标 → :1399 throw → :1400 catch → undefined → engine.js:414 no-op（probe2 x_flag_dead 佐证：字面可命中输入亦不命中 = 编译死非忽略旗标）；Python re.X = 失真",
    'dollar10_quirk':
        "engine.js:422 \\$(\\d+) 贪婪 → $10 整体解析 args[10]=undefined → :433 ''（十组场景 = 组10值，probe1 dollar10_with_ten_groups=jkl 佐证）；Python 拆散 $1+'0' = 失真",
    'unparticipated_keeps_placeholder':
        "engine.js:433-435 未参与组 undefined → ''；Python 保留占位符 = 失真",
    'named_group_py_syntax':
        "JS 无 (?P<name>)/(?P=name) 语法 → new RegExp throw → 编译死（probe2 py_named_syntax_dead 佐证）；Python 原生支持 = 失真；JS 原生 (?<name> 由 RegexEngineStAlignmentTest 覆盖",
    'named_unparticipated_keeps_placeholder':
        "(?P< 编译死 → no-op（同 named_group_py_syntax）；JS 原生语法未参与命名组 → '' 由 probe2 named_unparticipated_js=[|b] 佐证（RegexEngineStAlignmentTest）",
    'unknown_placeholder_kept':
        "$9 → args[9]=undefined → ''；$<zz> → 模式无命名组 → engine.js:428 args.last=输入串 typeof≠object → false → ''；{{nope}} 非组引用 = 字面，:444 substituteParams 后仍 raw（probe1 unknown_macro_in_replacement_stays_raw 佐证）；Python 保留占位符 = 失真",
    'trim_not_on_named_or_match':
        "模式 (?P<g>.+) 编译死 → no-op；命名组/$0 均过 filterString 的真值 = 'hi|hi' 由 probe2 trim_on_named_and_match_js 佐证（RegexEngineStAlignmentTest）；Python「只 trim 数字组」= 失真",
    'match_in_group_value':
        "engine.js:421 只变换 replaceString 中的 {{match}}；组值注入发生在 :422 回调、产物不回扫（无级联）；:444 substituteParams 无 {{match}} 宏 → raw；Python 三段级联 = 失真",
    'cascade_sequential_replace':
        "engine.js:422 replaceAll 单遍、回调产物不回扫；Python 三段顺序 replace 级联 = 失真",
}

golden = json.load(open(GOLDEN, encoding='utf-8'))
n_out = n_applied = 0
for c in golden['cases']:
    cid = c['id']
    if cid not in diverged_ids:
        continue
    assert st_out[cid] is not None, '探针缺 output: ' + cid
    if c['output'] != st_out[cid]:
        c['output'] = st_out[cid]
        n_out += 1
    if cid in COMPILE_FAIL:
        names = [s['name'] for s in c['scripts']]
        c['applied'] = [{'name': n, 'ok': False, 'why': '正则编译失败'} for n in names]
        n_applied += 1
    c['note'] = NOTES[cid]

golden_new = {
    '_meta': {
        'rerecorded': '2026-09-16',
        'authority': 'ST 前端源码（extensions/regex/engine.js:391-465 + utils.js:1388-1403）为执行语义最高参照；'
                     'Python 参照（st_pipeline/regex_engine.py）仅保留 applied 记录格式（derive 输出消费）。用户裁决：跟 ST 一致',
        'source': 'design/功能/正则宏求值/mining/probe-regex.mjs + probe-regex2.mjs @ http://127.0.0.1:8000'
                  '（Playwright 活体 ST，双跑一致自校验，零手推）',
        'diverged': len(diverged_ids),
        'matched': len(golden['cases']) - len(diverged_ids),
        'note': '10 例分歧 output/applied 已按 ST 重录（各带 note = ST 坐标 + 探针佐证）；26 例一致保留原基线（≡ST）',
        'guard': 'gen_regex_golden.py 已封存（docstring banner，同 macro 先例）：重跑 = 回退 Python 失真基线，禁止执行',
    },
    'cases': golden['cases'],
}
with open(GOLDEN, 'w', encoding='utf-8') as f:
    json.dump(golden_new, f, ensure_ascii=False, indent=1)
print('rerecorded:', GOLDEN)
print('  output 更新:', n_out, '| applied 改编译失败:', n_applied, '| 分歧总数:', len(diverged_ids))
