# -*- coding: utf-8 -*-
"""
卡层 golden 基准生成器（阶段 G，方案.md §7/§8）
================================================
权威 = st_pipeline/loader.py（容器层）+ worldinfo.norm_card_entry（内嵌书归一）
       + regex_engine.norm（内嵌正则归一）。

方法：本脚本**合成真实的 PNG / JSON 卡文件**（PNG 含 tEXt/zTXt/iTXt 块、base64 或原文
两种存法、ccv3/chara 优先级、坏块回落、IEND 截止；JSON 含 BOM、V1/V2/V3、
character_book list/dict 两形态、position/enabled 怪癖），写临时文件后调
loader.load_card(path) 全链解析，再对归一产物做**存储强转**（与 Kotlin
CharacterCardAssetMapper 的文档化规则一一对应）：
  - uid/id → str；缺失或空白 → 'entry-{i}' / 'rx-{i}'（下标兜底）；
  - title/content/name 等字符串槽：truthy 非字符串 → str()（fixture 不放 bool，
    Python str(True)='True' 与 Kotlin 'true' 不同，属垃圾输入不覆盖）；
  - placement：仅保留 Kotlin RegexPlacement.fromCode 认识的 1/2/3/5/6（0/4 丢弃）；
  - minDepth/maxDepth：bool 排除、非数字 → None；
  - 书名缺省 = '{卡名} 的世界书'（Kotlin bookOf 的 ifBlank 规则）。
字段读取位 = Kotlin mapFields 规则（data 优先；name/tags/creator/source 根回落；
strList 仅收非空白字符串）——管线字段与 assembler CARD/CF 的 data 读取位一致。

运行（Windows）：PYTHONIOENCODING=utf-8 python gen_card_golden.py
输出：card_golden.json（Kotlin CardGoldenTest 经 classpath 读取，逐字节断言）
"""
import base64
import json
import os
import struct
import tempfile
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, *(['..'] * 6)))
PIPE = os.path.join(ROOT, 'design', '功能', 'ST组装管线', 'st_pipeline')
import sys
sys.path.insert(0, PIPE)
import loader                      # noqa: E402  容器层权威
import worldinfo as WI             # noqa: E402  norm_card_entry 权威
import regex_engine as RX          # noqa: E402  norm 权威

PNG_SIG = b'\x89PNG\r\n\x1a\n'
VALID_PLACEMENT = {1, 2, 3, 5, 6}   # Kotlin RegexPlacement.fromCode 认识的值


# ══════════════════════════════════════════════════════════════
#  PNG 合成（对照 loader._read_png_text_chunks 的读取格式）
# ══════════════════════════════════════════════════════════════
def chunk(ctype, data):
    return (struct.pack('>I', len(data)) + ctype + data
            + struct.pack('>I', zlib.crc32(ctype + data) & 0xFFFFFFFF))


def png_file(*chunks_):
    return PNG_SIG + b''.join(chunks_) + chunk(b'IEND', b'')


def b64(text):
    return base64.b64encode(text.encode('utf-8')).decode('ascii')


def text_chunk(kw, payload):
    """tEXt：kw \\x00 payload（latin-1 可表示的 ASCII：base64 或纯 ASCII JSON）。"""
    return chunk(b'tEXt', kw.encode('latin-1') + b'\x00' + payload.encode('latin-1'))


def ztxt_chunk(kw, payload):
    """zTXt：kw \\x00 method(0) \\x00? 实为 kw \\x00 \\x00 deflate（method 字节即第二个 NUL）。"""
    return chunk(b'zTXt', kw.encode('latin-1') + b'\x00' + b'\x00'
                 + zlib.compress(payload.encode('utf-8')))


def itxt_chunk(kw, payload, compressed):
    """iTXt：kw \\x00 flag \\x00 method \\x00 lang \\x00 transkw \\x00 text（lang/transkw 置空）。"""
    body = payload.encode('utf-8')
    if compressed:
        body = zlib.compress(body)
    return chunk(b'iTXt', kw.encode('latin-1') + b'\x00'
                 + (b'\x01' if compressed else b'\x00') + b'\x00'
                 + b'\x00' + b'\x00' + b'\x00' + body)


def jdump(obj):
    return json.dumps(obj, ensure_ascii=False)


# ══════════════════════════════════════════════════════════════
#  期望值构建（= Kotlin mapFields / CharacterCardAssetMapper 的镜像规则）
# ══════════════════════════════════════════════════════════════
def s(node, k):
    """Kotlin str()：仅字符串原语，其余 ''。"""
    v = node.get(k)
    return v if isinstance(v, str) else ''


def sl(node, k):
    """Kotlin strList()：数组内仅收非空白字符串。"""
    v = node.get(k)
    if not isinstance(v, list):
        return []
    return [x for x in v if isinstance(x, str) and x.strip()]


def coerce_str(v):
    """Kotlin truthyString()：truthy → 字符串视图；falsy → ''（fixture 不放 bool）。"""
    if isinstance(v, str):
        return v
    if not v:
        return ''
    return str(v)


def coerce_int_or_none(v):
    """Kotlin intOrNullSafe()：bool 排除、数字截断、数字串可解析、其余 None。"""
    if v is None or isinstance(v, bool):
        return None
    if isinstance(v, (int, float)):
        return int(v)
    if isinstance(v, str):
        try:
            return int(v)
        except ValueError:
            try:
                return int(float(v))
            except ValueError:
                return None
    return None


def expect_fields(card, stem):
    root = card
    data = card.get('data') if isinstance(card.get('data'), dict) else {}
    name = s(data, 'name') or s(root, 'name') or stem
    return {
        'name': name,
        'description': s(data, 'description'),
        'personality': s(data, 'personality'),
        'scenario': s(data, 'scenario'),
        'firstMessage': s(data, 'first_mes'),
        'mesExamples': s(data, 'mes_example'),
        'systemPrompt': s(data, 'system_prompt'),
        'postHistoryInstructions': s(data, 'post_history_instructions'),
        'creatorNotes': s(data, 'creator_notes'),
        'alternateGreetings': sl(data, 'alternate_greetings'),
        'groupOnlyGreetings': sl(data, 'group_only_greetings'),
        'nickname': s(data, 'nickname'),
        'tags': sl(data, 'tags') or sl(root, 'tags'),
        'creator': s(data, 'creator') or s(root, 'creator'),
        'characterVersion': s(data, 'character_version'),
        'source': s(data, 'source') or s(root, 'source'),
    }


def expect_book(card, fields):
    data = card.get('data') if isinstance(card.get('data'), dict) else {}
    cb = data.get('character_book')
    if not isinstance(cb, dict):
        return None
    es = cb.get('entries') or []
    items = es if isinstance(es, list) else list(es.values())
    entries = []
    for i, e in enumerate(items):
        if not isinstance(e, dict):
            e = {}
        n = WI.norm_card_entry(e, 'character')
        uid = n['uid']
        eid = str(uid) if (uid is not None and str(uid).strip()) else 'entry-{}'.format(i)
        entries.append({
            'entryId': eid,
            'title': coerce_str(n['comment']),
            'keys': [coerce_str(k) for k in n['key']],
            'keysecondary': [coerce_str(k) for k in n['keysecondary']],
            'content': coerce_str(n['content']),
            'enabled': bool(n['enabled']),
            'constant': bool(n['constant']),
            'selective': bool(n['selective']),
            'selectiveLogic': int(n['selectiveLogic']),
            'position': int(n['position']),
            'depth': int(n['depth']),
            'role': int(n['role']),
            'sortOrder': int(n['order']),
            'probability': int(n['probability']),
            'useProbability': bool(n['useProbability']),
        })
    nm = cb.get('name')
    book_name = nm if (isinstance(nm, str) and nm.strip()) else fields['name'] + ' 的世界书'
    return {'name': book_name, 'entries': entries}


def expect_scripts(card):
    data = card.get('data') if isinstance(card.get('data'), dict) else {}
    ext = data.get('extensions')
    if not isinstance(ext, dict):
        return []
    arr = ext.get('regex_scripts')
    if not isinstance(arr, list):
        return []
    out = []
    for i, r in enumerate(arr):
        if not isinstance(r, dict):
            r = {}
        n = RX.norm(r, 'SCOPED')
        rid = n['id']
        rid = str(rid) if (rid is not None and str(rid).strip()) else 'rx-{}'.format(i)
        placement = []
        for p in (n['placement'] or []):
            pi = coerce_int_or_none(p)
            if pi in VALID_PLACEMENT:
                placement.append(pi)
        out.append({
            'id': rid,
            'name': coerce_str(n['name']),
            'findRegex': coerce_str(n['find']),
            'replaceString': coerce_str(n['replace']),
            'trimStrings': [coerce_str(t) for t in n['trim']],
            'placement': placement,
            'disabled': bool(n['disabled']),
            'markdownOnly': bool(n['markdownOnly']),
            'promptOnly': bool(n['promptOnly']),
            'runOnEdit': bool(n['runOnEdit']),
            'substituteRegex': bool(n['substituteRegex']),
            'minDepth': coerce_int_or_none(n['minDepth']),
            'maxDepth': coerce_int_or_none(n['maxDepth']),
        })
    return out


# ══════════════════════════════════════════════════════════════
#  卡片 fixture（PNG 用例）
# ══════════════════════════════════════════════════════════════
def v3_min(name, desc='', first='', **data_extra):
    """最小 V3 卡（根/data 双镜像六项）。"""
    data = {'name': name, 'description': desc, 'personality': '', 'scenario': '',
            'first_mes': first, 'mes_example': ''}
    data.update(data_extra)
    return {'spec': 'chara_card_v3', 'spec_version': '3.0', 'name': name,
            'description': desc, 'first_mes': first, 'avatar': 'none', 'chat': '',
            'talkativeness': 0.5, 'fav': False, 'tags': [], 'creator': '',
            'create_date': '', 'data': data}


CARD_A = v3_min('甲卡片', 'A描述', 'A开场')   # 诱饵卡（优先级用例里必须落选）

CARD_B = {
    'spec': 'chara_card_v3', 'spec_version': '3.0',
    'name': '乙卡片', 'description': 'B描述{{char}}', 'personality': 'B性格',
    'scenario': 'B场景', 'first_mes': 'B开场', 'mes_example': '<START>B示例',
    'avatar': 'none', 'chat': '', 'talkativeness': 0.5, 'fav': False,
    'tags': ['测试', '乙'], 'creator': '乙作者', 'create_date': '',
    'data': {
        'name': '乙卡片', 'description': 'B描述{{char}}', 'personality': 'B性格',
        'scenario': 'B场景', 'first_mes': 'B开场', 'mes_example': '<START>B示例',
        'creator': '乙作者', 'character_version': '2.0', 'tags': ['测试', '乙'],
        'creator_notes': 'B备注', 'system_prompt': 'B系统提示',
        'post_history_instructions': 'B后置', 'alternate_greetings': ['B备1', ''],
        'nickname': '小乙',
        'extensions': {
            'talkativeness': 0.5, 'fav': False, 'world': '',
            'depth_prompt': {'prompt': '', 'depth': 4, 'role': 'system'},
            'regex_scripts': [
                {'id': 'b-r1', 'scriptName': 'B脚本', 'findRegex': '哈',
                 'replaceString': '嘿', 'trimStrings': [], 'placement': [1, 2],
                 'disabled': False, 'markdownOnly': False, 'promptOnly': True,
                 'runOnEdit': False, 'substituteRegex': 0,
                 'minDepth': None, 'maxDepth': None},
            ],
        },
        'character_book': {
            'name': '乙内嵌书', 'description': '书描述',
            'entries': [
                # extensions.position=0（int）→ BEFORE（此处 0 被尊重，对照 e.position 数字 0 怪癖）
                {'id': 7, 'keys': ['乙键'], 'secondary_keys': [], 'comment': '乙条1',
                 'content': '乙内容1', 'constant': True, 'selective': False,
                 'insertion_order': 20, 'enabled': True,
                 'extensions': {'position': 0, 'depth': 4, 'role': 0,
                                'selectiveLogic': 0, 'probability': 100,
                                'useProbability': True}},
                # extensions.position 是字符串 → 非 int → 落 entry.position 字符串映射 → BEFORE
                {'id': 'b-e2', 'keys': ['键2'], 'content': '乙内容2',
                 'position': 'before_char', 'insertion_order': 5,
                 'extensions': {'position': 'before_char'}},
            ],
        },
    },
}

CARD_C = v3_min('丙卡片', 'C描述', 'C开场', creator_notes='C备注')

CARD_D = v3_min('丁卡片', 'D描述', 'D开场', extensions={
    'regex_scripts': [{'scriptName': 'D脚本', 'findRegex': 'd', 'replaceString': 'D',
                       'placement': [5]}],
})

CARD_E = v3_min('戊卡片', 'E描述', 'E开场', character_book={
    'name': '戊内嵌书',
    'entries': [{'id': 'e-1', 'keys': ['戊键'], 'content': '戊内容', 'constant': True,
                 'insertion_order': 30, 'extensions': {'position': 1}}],
})

# ══════════════════════════════════════════════════════════════
#  卡片 fixture（JSON 用例）
# ══════════════════════════════════════════════════════════════
BOM = chr(0xFEFF)

CARD_QUIRKS = {
    'spec': 'chara_card_v3', 'spec_version': '3.0', 'name': '怪癖卡',
    'tags': ['根标签'], 'creator': '根作者',
    'data': {
        'name': '怪癖卡', 'description': 'Q描述', 'personality': 'Q性格',
        'scenario': '', 'first_mes': 'Q开场', 'mes_example': '',
        'creator': 'data作者', 'character_version': '3.1', 'creator_notes': '',
        'system_prompt': '', 'post_history_instructions': '',
        'alternate_greetings': [],
        'extensions': {
            'regex_scripts': [
                {'id': 's1', 'scriptName': '全键', 'findRegex': '甲',
                 'replaceString': '乙', 'trimStrings': ['t1', 't2'],
                 'placement': [1, 5, 0], 'disabled': False, 'markdownOnly': True,
                 'promptOnly': False, 'runOnEdit': True, 'substituteRegex': 1,
                 'minDepth': 2, 'maxDepth': None},
                {'findRegex': 'x'},   # 极简：id → 'rx-1'，runOnEdit 缺省 False
            ],
        },
        # entries 为 dict 形态（键不参与 uid）；书无名 → '{卡名} 的世界书'
        'character_book': {'entries': {
            'k1': {'id': 1, 'comment': 123, 'keys': ['怪癖', 'b'],
                   'secondary_keys': ['s'], 'content': '甲内容', 'constant': True,
                   'selective': True, 'insertion_order': 10,
                   'extensions': {'position': 4, 'depth': 2, 'role': 1,
                                  'selectiveLogic': 3, 'probability': 50,
                                  'useProbability': True}},
            'k2': {'id': 'k2', 'keys': ['a'], 'content': '乙内容', 'enabled': None,
                   'position': 'after_char'},
            # ⚠ entry.position 数字 0 ≠ 'before_char' → AFTER(1)（card_entry_position 怪癖）
            'k3': {'id': 'k3', 'keys': ['c'], 'content': '丙内容', 'position': 0},
            'k4': {'keys': ['x'], 'content': '无id条目'},   # entryId → 'entry-3'
            'k5': {'id': 'k5', 'keys': ['y'], 'content': '深度条目',
                   'extensions': {'position': 2.7, 'depth': '6', 'role': 2}},
        }},
    },
}

CARD_V2 = {
    'spec': 'chara_card_v2', 'spec_version': '2.0', 'name': 'V2卡',
    'data': {
        'name': 'V2卡', 'description': 'V2描述', 'personality': '', 'scenario': '',
        'first_mes': 'V2开场', 'mes_example': '', 'creator': 'V2作者',
        'character_version': '1.5', 'tags': ['V2'], 'creator_notes': 'V2备注',
        'system_prompt': 'V2系统', 'post_history_instructions': 'V2后置',
        'alternate_greetings': ['V2备'],
        'extensions': {
            'talkativeness': 0.5, 'fav': False,
            'depth_prompt': {'prompt': 'V2深度', 'depth': 4, 'role': 'system'},
            # extensions.worldbook ≠ character_book：collect 只读 character_book → 必须被忽略
            'worldbook': {'entries': {'w1': {'key': ['不该出现'], 'content': '不该导入',
                                             'comment': '', 'constant': True}}},
            'regex_scripts': [
                {'id': 'v2-r', 'scriptName': 'V2脚本', 'findRegex': '/(哈+)/i',
                 'replaceString': '$1', 'trimStrings': [], 'placement': [2],
                 'disabled': True, 'markdownOnly': False, 'promptOnly': False,
                 'runOnEdit': False, 'substituteRegex': 0,
                 'minDepth': None, 'maxDepth': 3},
            ],
        },
    },
}

CARD_V1 = {
    'name': '老卡', 'description': 'V1描述', 'personality': '勇', 'scenario': '江湖',
    'first_mes': 'V1开场', 'mes_example': '<START>例',
    'character_version': '1.0', 'source': '旧来源',     # to_v3 不保留 → 期望 ''
    'tags': ['武侠', 'V1'], 'creator': '古人',           # to_v3 根级保留
    # 根级内嵌资产：随 to_v3 归一丢弃（data 全新重建）→ 期望 book=None scripts=[]
    'character_book': {'entries': [{'id': 'x', 'keys': ['k'], 'content': '应丢弃'}]},
    'extensions': {'regex_scripts': [{'scriptName': '应丢弃', 'findRegex': 'q'}]},
}


# ══════════════════════════════════════════════════════════════
#  用例执行 + 输出
# ══════════════════════════════════════════════════════════════
def run_case(tmp, case_id, file_name, file_bytes):
    path = os.path.join(tmp, file_name)
    with open(path, 'wb') as f:
        f.write(file_bytes)
    card, _notes, _fmt = loader.load_card(path)   # 容器层权威全链
    stem = os.path.splitext(file_name)[0]
    fields = expect_fields(card, stem)
    return {
        'id': case_id,
        'fileName': file_name,
        'fileBase64': base64.b64encode(file_bytes).decode('ascii'),
        'expect': {
            'fields': fields,
            'book': expect_book(card, fields),
            'scripts': expect_scripts(card),
        },
    }


def main():
    cases = []
    with tempfile.TemporaryDirectory() as tmp:
        # 1 PNG：chara 诱饵 + ccv3 目标 → ccv3 优先（base64 存法）
        cases.append(run_case(tmp, 'png_ccv3_priority', 'c1.png', png_file(
            text_chunk('chara', b64(jdump(CARD_A))),
            text_chunk('ccv3', b64(jdump(CARD_B))))))
        # 2 PNG：zTXt 压缩 + 原文 JSON（非 base64）；IEND 之后的 ccv3 诱饵必须被忽略
        cases.append(run_case(tmp, 'png_ztxt_raw', 'c2.png',
                              png_file(ztxt_chunk('chara', jdump(CARD_C)))
                              + text_chunk('ccv3', b64(jdump(CARD_A)))))
        # 3 PNG：iTXt 未压缩 + base64
        cases.append(run_case(tmp, 'png_itxt_plain', 'c3.png', png_file(
            itxt_chunk('ccv3', b64(jdump(CARD_D)), compressed=False))))
        # 4 PNG：ccv3 坏块（非 JSON）→ 回落 chara（iTXt 压缩 + 原文）
        cases.append(run_case(tmp, 'png_ccv3_bad_falls_chara', 'c4.png', png_file(
            text_chunk('ccv3', 'totally not json!!'),
            itxt_chunk('chara', jdump(CARD_E), compressed=True))))
        # 5 JSON：BOM + V3 dict 形态内嵌书（position/enabled/id 怪癖全开）
        cases.append(run_case(tmp, 'json_v3_book_quirks', 'c5.json',
                              (BOM + jdump(CARD_QUIRKS)).encode('utf-8')))
        # 6 JSON：V2（extensions.worldbook 必须忽略；regex_scripts 保留）
        cases.append(run_case(tmp, 'json_v2_extensions', 'c6.json',
                              jdump(CARD_V2).encode('utf-8')))
        # 7 JSON：V1 裸卡（to_v3 归一：六项保留、character_version/source 丢、根级资产丢）
        cases.append(run_case(tmp, 'json_v1_bare', 'c7.json',
                              jdump(CARD_V1).encode('utf-8')))
    out = os.path.join(HERE, 'card_golden.json')
    with open(out, 'w', encoding='utf-8') as f:
        json.dump(cases, f, ensure_ascii=False, indent=1)
    print('OK {} cases -> {}'.format(len(cases), out))


if __name__ == '__main__':
    main()
