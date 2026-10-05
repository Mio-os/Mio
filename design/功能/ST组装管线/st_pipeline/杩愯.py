# -*- coding: utf-8 -*-
"""
═══════════════════════════════════════════════════════════════
 SillyTavern 请求体组装管线  —— 入口
 用法：  python3 运行.py
 配置：  改 配置.py
═══════════════════════════════════════════════════════════════
"""
import json, os, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import 配置 as CFG
from loader import load_card, load_preset, load_lorebook, load_regex_file
from assembler import build
import regex_engine as RX

HERE = os.path.dirname(os.path.abspath(__file__))
P = lambda *a: os.path.join(HERE, *a)

logs = []
def log(s):
    logs.append(s)
    if CFG.VERBOSE:
        print(s)


def main():
    cfg = {
        'CARD': CFG.CARD, 'REGEX': CFG.REGEX, 'WORLD_INFO': CFG.WORLD_INFO,
        'PRESET': CFG.PRESET, 'REQUEST': CFG.REQUEST,
        'EXTENSION_PROMPTS': CFG.EXTENSION_PROMPTS,
        '_load_lorebook': load_lorebook,
    }

    print('═' * 62)
    print(' SillyTavern 请求体组装')
    print('═' * 62)

    # ① 角色卡（必需，失败直接退）
    try:
        card, notes, fmt = load_card(CFG.CARD['path'], CFG.CARD.get('normalize_v2', True))
    except Exception as e:
        print(f'❌ 角色卡加载失败：{e}')
        sys.exit(1)
    print(f'[1] 角色卡 [{fmt}] {card.get("data", {}).get("name", "?")!r}  ({os.path.basename(CFG.CARD["path"])})')
    for n in notes:
        print(f'     · {n}')

    # ④ 预设（可选）
    preset = None
    if CFG.PRESET.get('enabled'):
        try:
            preset = load_preset(CFG.PRESET['path'])
            print(f'[4] 预设 {os.path.basename(CFG.PRESET["path"])}  '
                  f'仓库{len(preset.get("prompts") or [])}条')
        except Exception as e:
            print(f'⚠ 预设加载失败（继续，只用角色卡）：{e}')

    # ② 正则（可选）
    regex_scripts = []
    try:
        data = card.get('data', {})
        regex_scripts, rx_stats = RX.collect(CFG.REGEX, data, preset, load_regex_file)
        if rx_stats:
            print(f'[2] 正则 {rx_stats} → 共{len(regex_scripts)}条'
                  + ('（已登记，未执行）' if not CFG.REGEX.get('execute') else '（将执行）'))
    except Exception as e:
        print(f'⚠ 正则收集失败：{e}')

    # ③ 聊天历史（独立文件）
    ch_path = CFG.CHAT_HISTORY['path']
    if not os.path.isabs(ch_path):
        ch_path = P(ch_path)
    if os.path.exists(ch_path):
        chat_hist = json.loads(open(ch_path, 'r', encoding='utf-8').read())
        print(f'[3] 聊天历史 {os.path.basename(ch_path)}  {len(chat_hist.get("messages") or [])} 条')
    elif CFG.CHAT_HISTORY.get('auto_create'):
        chat_hist = {
            '包装规则': {},
            'messages': [{'role': 'assistant', 'from_card': True, 'content': ''}],
        }
        json.dump(chat_hist, open(ch_path, 'w', encoding='utf-8'),
                  ensure_ascii=False, indent=2)
        print(f'[3] 聊天历史不存在 → 已生成 {os.path.basename(ch_path)}（仅开场白）')
    else:
        print(f'❌ 找不到聊天历史 {ch_path}')
        sys.exit(1)

    print('─' * 62)

    # 组装
    try:
        body, report, msgs = build(card, notes, preset, None, None, None,
                                   regex_scripts, cfg, chat_hist, log=log)
    except ValueError as e:
        print(f'❌ {e}')
        sys.exit(1)

    # 输出
    out = CFG.OUTPUT
    json.dump(body, open(P(out['request_body']), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=2)
    json.dump({'model': body['model'],
               'messages': [{'role': m['role'], 'content': m['content'],
                             'slot': m['slot']} for m in msgs]},
              open(P(out['expanded']), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=2)
    json.dump(report, open(P(out['report']), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=2)

    print()
    print('─' * 62)
    print('最终 messages：')
    for i, m in enumerate(body['messages']):
        prev = m['content'][:46].replace('\n', '⏎')
        print(f'  [{i}] {m["role"]:9} {len(m["content"]):7}字符  {prev}')
    print('─' * 62)
    print(f'  条数 {len(body["messages"])}   总字符 {report["总字符"]}')
    if report['未替换宏']:
        print(f'  未替换宏: {report["未替换宏"]}')
    print(f'  输出: {out["request_body"]} / {out["expanded"]} / {out["report"]}')
    return body, report


if __name__ == '__main__':
    main()
