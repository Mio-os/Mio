# -*- coding: utf-8 -*-
"""
!! 已封存（2026-09-16 正则宏求值 Package 1）——禁止再运行 !!
regex_golden.json 已按活体 ST 引擎裁决重录（10 例分歧按 ST 真值，见该文件 _meta 与各例 note；
取证 = design/功能/正则宏求值/mining/probe-regex{,2}.mjs 活体探针，双跑一致，零手推）。
本脚本产旧 Python 参照引擎语义，重跑 = 回退已裁决基线。仅留档供追溯旧基线来源。

正则引擎 golden 基准生成器（阶段 C 验收，方案.md §8 思路）。

语义源 = design/功能/ST组装管线/st_pipeline/regex_engine.py（权威参照，禁止改它来迁就本脚本）。
运行:  python gen_regex_golden.py   →  同目录产出 regex_golden.json
Kotlin 侧 RegexEngineGoldenTest 读取该 JSON 逐条断言逐字节一致。

不进 golden 的分支（Python re 与 Java regex 的已知分歧，见 RegexEngine KDoc）：
- JS 原生 (?<name>)：Python 3.13 编译失败（Kotlin-only 单测覆盖）；
- 非多行 $ 匹配末尾换行前；x 模式字符类内空白；异常分支 why 文案。
"""
import sys, os, json

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, *(['..'] * 6)))
PIPE = os.path.join(ROOT, 'design', '功能', 'ST组装管线', 'st_pipeline')
sys.path.insert(0, PIPE)

import regex_engine as RX


def sc(name='s', find='', replace='', trim=None, placement=None, disabled=False, scope=0):
    """构造 regex_engine.run 直接消费的归一化脚本 dict（与 norm() 输出同形）。"""
    return dict(name=name, disabled=disabled, placement=placement or [], find=find,
                replace=replace, trim=trim or [], scope=scope)


# (id, input, scripts, placements 过滤, only_names 过滤)
CASES = [
    # ---- 基本替换 / count=1 ----
    ('count1_first_only', 'aaa', [sc(find='a', replace='b')], None, None),
    ('case_sensitive_default', 'Abc', [sc(find='abc', replace='X')], None, None),
    ('bare_pattern', 'abc', [sc(find='b', replace='B')], None, None),
    ('replace_same_is_no_match', 'xabcx', [sc(find='abc', replace='abc')], None, None),
    ('empty_pattern_inserts_at_zero', 'abc', [sc(find='', replace='X')], None, None),
    ('empty_match_star', 'aab', [sc(find='x*', replace='-')], None, None),
    # ---- /pattern/flags ----
    ('slash_form_no_flags', 'xay', [sc(find='/a/', replace='B')], None, None),
    ('flag_i', 'xAy', [sc(find='/a/i', replace='B')], None, None),
    ('flag_i_unicode_fold', 'ä', [sc(find='/Ä/i', replace='Y')], None, None),
    ('flag_s_dot_newline', 'a\nb', [sc(find='/a.b/s', replace='Y')], None, None),
    ('no_flag_s_dot_newline', 'a\nb', [sc(find='/a.b/', replace='Y')], None, None),
    ('flag_m_line_anchor', 'a\nb', [sc(find='/^b/m', replace='X')], None, None),
    ('no_flag_m_line_anchor', 'a\nb', [sc(find='/^b/', replace='X')], None, None),
    ('flag_x_verbose', 'ab', [sc(find='/a b # comment/x', replace='Y')], None, None),
    ('slash_trailing_newline', 'xa', [sc(find='/x/i\n', replace='Y')], None, None),
    ('compile_fail', 'abc', [sc(find='[unclosed', replace='Y')], None, None),
    # ---- 捕获组 / 命名组 ----
    ('numeric_groups', 'tom@cat', [sc(find=r'(\w+)@(\w+)', replace='$2-$1')], None, None),
    ('dollar10_quirk', 'ab', [sc(find='(a)(b)', replace='$10')], None, None),
    ('unparticipated_keeps_placeholder', 'b', [sc(find='(a)|(b)', replace='$1|$2')], None, None),
    ('named_group_py_syntax', 'ab-ab', [sc(find=r'(?P<w>\w+)-(?P=w)', replace='<$<w>>')], None, None),
    ('named_unparticipated_keeps_placeholder', 'b',
     [sc(find='(?P<x>a)|(?P<y>b)', replace='$<x>|$<y>')], None, None),
    ('unknown_placeholder_kept', 'ab', [sc(find='(a)', replace='$1|$9|$<zz>|{{nope}}')], None, None),
    # ---- trimStrings（只作用于数字组值）----
    ('trim_numeric_group', '  hi  ', [sc(find='(.+)', replace='[$1]', trim=[' '])], None, None),
    ('trim_not_on_named_or_match', '  hi  ',
     [sc(find='(?P<g>.+)', replace='$<g>|{{match}}', trim=[' '])], None, None),
    ('trim_multi_strings', 'xaxb', [sc(find='(.+)', replace='[$1]', trim=['a', 'b'])], None, None),
    # ---- {{match}} 与级联替换怪癖 ----
    ('match_placeholder', 'abc', [sc(find='b', replace='<{{match}}>')], None, None),
    ('match_in_group_value', '{{match}}!', [sc(find='(.*)', replace='[$1]')], None, None),
    ('cascade_sequential_replace', '$2x', [sc(find=r'(\$.)(x)', replace='$1')], None, None),
    # ---- 过滤：disabled / placements / only_names ----
    ('disabled_skipped_no_record', 'abc', [sc(find='a', replace='X', disabled=True)], None, None),
    ('placement_filter_skip', 'abc', [sc(find='a', replace='X', placement=[1])], [5], None),
    ('placement_filter_hit', 'abc', [sc(find='a', replace='X', placement=[1, 5])], [5], None),
    ('placement_none_runs_all', 'abc', [sc(find='a', replace='X', placement=[1])], None, None),
    ('only_names_filter', 'abc',
     [sc(name='keep', find='a', replace='1'), sc(name='drop', find='b', replace='2')],
     None, ['keep']),
    # ---- 串行 / 记录内容 ----
    ('multi_script_serial', 'abc',
     [sc(name='s1', find='a', replace='1'), sc(name='s2', find='1b', replace='2')], None, None),
    ('scope_and_placement_record', 'abc',
     [sc(name='s', find='a', replace='X', placement=[2, 5], scope=1)], None, None),
    ('reasoning_placement', 'think',
     [sc(name='r', find='t', replace='T', placement=[6], scope=2)], [6], None),
]


def main():
    cases = []
    for cid, text, scripts, placements, only in CASES:
        out, applied = RX.run(text, scripts, placements, only)
        cases.append(dict(id=cid, input=text, scripts=scripts, placements=placements,
                          onlyNames=only, output=out, applied=applied))
    path = os.path.join(HERE, 'regex_golden.json')
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(dict(cases=cases), f, ensure_ascii=False, indent=1)
    print('written', path, len(cases), 'cases')


if __name__ == '__main__':
    main()
