# -*- coding: utf-8 -*-
"""
宏引擎 golden 基准生成器（阶段 B 验收，方案.md §8 思路）。

!! 已封存（2026-09-15 阶段 6）——禁止再运行 !!
macro_golden.json 已按 ST 新引擎裁决重录（R-1~R-27/D7~D11 + 活体探针证据，见该文件 _meta）；
本脚本产旧 Python 引擎语义，重跑 = 回退已裁决基线。仅留档供追溯旧基线来源。

语义源 = design/功能/ST组装管线/st_pipeline/macro_engine.py（权威参照，禁止改它来迁就本脚本）。
运行:  python gen_macro_golden.py   →  同目录产出 macro_golden.json
Kotlin 侧 TavernMacroResolverGoldenTest 读取该 JSON 逐条断言逐字节一致。

时间宏用固定时钟（2026-09-11T14:30:05+08:00 周五）；random/roll 不进 golden
（跨语言随机序列不同），pick 走 md5 天然确定，进 golden。
"""
import sys, os, json

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, *(['..'] * 6)))
PIPE = os.path.join(ROOT, 'design', '功能', 'ST组装管线', 'st_pipeline')
sys.path.insert(0, PIPE)

import macro_engine as me

# 固定时钟：now(tz) 返回同一瞬间在目标时区的表示（对齐 Kotlin withZoneSameInstant 语义）
_BASE = me.datetime(2026, 9, 11, 14, 30, 5, tzinfo=me.timezone(me.timedelta(hours=8)))


class FixedDateTime(me.datetime):
    @classmethod
    def now(cls, tz=None):
        return _BASE if tz is None else _BASE.astimezone(tz)


me.datetime = FixedDateTime

CTX = {
    'user': '小明', 'char': '艾莉丝', 'group': '冒险小队',
    'groupNotMuted': '队员A,队员B', 'notChar': '鲍勃',
    'description': '艾莉丝的描述文本', 'personality': '勇敢、好奇',
    'scenario': '废土探险', 'persona': '旅人设定',
    'mesExamplesRaw': '<START>示例对话', 'charPrompt': '系统提示词',
    'charInstruction': '越狱指令', 'creatorNotes': '作者备注',
    'charVersion': '1.2.3', 'model': 'deepseek-chat',
    'maxPrompt': '8192', 'input': '用户最新输入', 'original': '原始提示词',
}
CHAT = [
    {'role': 'user', 'content': '第一条用户消息'},
    {'role': 'assistant', 'content': '第一条回复'},
    {'role': 'user', 'content': '最后用户消息'},
    {'role': 'assistant', 'content': '最后回复'},
]
OUTLETS = {'world_info': '世界书出口内容'}


def new_engine():
    eng = me.MacroEngine(dict(CTX))
    eng.feed_chat(CHAT)
    eng.outlets = dict(OUTLETS)
    return eng


ISOLATED = [
    # 名称
    '{{user}}', '{{char}}', '{{CHAR}}', '{{cHaR}}与{{user}}', '{{group}}',
    '{{groupNotMuted}}', '{{notChar}}',
    # 角色卡
    '{{description}}', '{{personality}}', '{{scenario}}', '{{persona}}',
    '{{mesExamples}}', '{{mesExamplesRaw}}', '{{charPrompt}}',
    '{{charInstruction}}', '{{jailbreak}}', '{{creatorNotes}}', '{{charVersion}}',
    # 聊天
    '{{lastMessage}}', '{{lastUserMessage}}', '{{lastCharMessage}}',
    '{{lastMessageId}}', '{{firstIncludedMessageId}}', '{{currentSwipeId}}',
    '{{lastSwipeId}}', '{{idle_duration}}',
    # 时间（固定时钟）
    '{{time}}', '{{date}}', '{{weekday}}', '{{isotime}}', '{{isodate}}',
    '{{datetimeformat}}', '{{datetimeformat::}}',
    '{{datetimeformat::%Y年%m月%d日 %H:%M:%S}}',
    '{{datetimeformat::%A %B %d %Y %I:%M %p}}',
    '{{time_utc}}', '{{time_utc::0}}', '{{time_utc::abc}}', '{{time_utc::-3}}',
    '{{timediff::2026-09-11T10:00:00+08:00::2026-09-11T12:30:00+08:00}}',
    '{{timediff::2026-09-11T10:00:00::2026-09-11T10:00:30}}',
    '{{timediff::bad::worse}}',
    '{{timediff::2026-09-11T10:00:00+08:00::2026-09-11T10:00:00}}',
    # 工具
    '{{newline}}', '{{noop}}', '{{input}}', '{{reverse::hello世界}}', '{{reverse}}',
    '{{trim}}', 'A {{trim}} B', 'A\n\n{{trim}}\n\nB',
    # 状态
    '{{model}}', '{{maxPrompt}}', '{{isMobile}}',
    # 特殊
    '{{original}}', '{{outlet::world_info}}', '{{outlet::missing}}', '{{outlet}}',
    '{{pick::a,b,c}}', '{{pick::苹果,香蕉,樱桃}}', '{{pick}}', '{{pick::}}',
    '{{random::}}',
    # 未知宏 / 注释 / 旧格式 / 正则边缘
    '{{unknownMacro}}', '{{unknown::with::args}}', '{{// 这是注释}}',
    '<USER> <user> <BoT> <CHAR> <group> 旧格式',
    'A{{char}}B{{user}}C 混排', '文本无宏', '{{user', '{{a}b}}',
    '{{wrap::{{unknownX}}}}',
    '{{setvar::k::{{char}}}}{{getvar::k}}',
    '{{setvar::only}}|{{getvar::only}}',
    '{{roll::abc}}', '{{roll}}',
    '{{reverse::ab\ncd}}',
]

NO_TRIM = ['A {{trim}} B', 'A\n\n{{trim}}\n\nB', '{{trim}}x{{trim}}']

UNRESOLVED = [
    '{{unknownA}} text {{unknownB::arg}}',
    '{{user}} {{stillUnknown}}',
    'no macros here',
    '{{getvar::x}}',
]

SEQUENCE = [
    '{{setvar::name::Alice}}',
    '{{getvar::name}}',
    '{{addvar::name:: Smith}}',
    '{{getvar::name}}',
    '{{setvar::name::  Bob  }}{{getvar::name}}',
    '{{incvar::n}}', '{{incvar::n}}', '{{decvar::n}}', '{{getvar::n}}',
    '{{setvar::bad::xx}}', '{{incvar::bad}}', '{{getvar::bad}}',
    '{{decvar::bad}}', '{{getvar::bad}}',
    '{{deletevar::n}}', '{{getvar::n}}',
    '{{setglobalvar::g:: v }}', '{{getglobalvar::g}}',
    '{{addglobalvar::g::+}}', '{{getglobalvar::g}}',
    '{{incglobalvar::gn}}', '{{incglobalvar::gn}}', '{{decglobalvar::gn}}',
    '{{getglobalvar::gn}}',
    '{{setglobalvar::sbad::zz}}', '{{incglobalvar::sbad}}', '{{getglobalvar::sbad}}',
    '{{deleteglobalvar::gn}}', '{{getglobalvar::gn}}',
    '{{getvar::missing}}',
    '{{addvar::fresh::head}}', '{{getvar::fresh}}',
]

out = {
    'fixedNow': '2026-09-11T14:30:05+08:00',
    'context': CTX,
    'chat': CHAT,
    'outlets': OUTLETS,
    'isolated': [{'input': s, 'expected': new_engine().apply(s)} for s in ISOLATED],
    'noTrim': [{'input': s, 'expected': new_engine().apply(s, do_trim=False)} for s in NO_TRIM],
    'unresolved': [{'input': s, 'expected': new_engine().find_unresolved(s)} for s in UNRESOLVED],
}
eng = new_engine()
out['sequence'] = [{'input': s, 'expected': eng.apply(s)} for s in SEQUENCE]
out['varsAfterSequence'] = {'local': eng.local, 'global': eng.global_}

with open(os.path.join(HERE, 'macro_golden.json'), 'w', encoding='utf-8') as f:
    json.dump(out, f, ensure_ascii=False, indent=2)
print('OK isolated=%d noTrim=%d unresolved=%d sequence=%d' % (
    len(out['isolated']), len(out['noTrim']), len(out['unresolved']), len(out['sequence'])))
