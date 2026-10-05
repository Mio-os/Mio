# -*- coding: utf-8 -*-
"""
SillyTavern 宏引擎
对照 ST 源码：substituteParams / baseChatReplace / evaluateMacros
支持：名称 / 角色卡 / 聊天 / 时间 / 变量 / 工具 / 状态 / 特殊 / 旧格式兼容
"""
import re, random, hashlib
from datetime import datetime, timezone, timedelta

CST = timezone(timedelta(hours=8))
MAX_ITER = 6
# 允许一层嵌套：{{setvar::k::{{char}}}}
MACRO_RE = re.compile(r'\{\{((?:[^{}]|\{\{[^{}]*?\}\})*?)\}\}', re.DOTALL)
TRIM_MARK = '\x00TRIM\x00'

# 旧格式兼容：在 {{}} 处理之前跑
# 源码 baseChatReplace 对 <USER>/<user> 等大小写不敏感
_LEGACY_RE = [
    (re.compile(r'<USER>', re.I), '{{user}}'),
    (re.compile(r'<BOT>', re.I), '{{char}}'),
    (re.compile(r'<CHAR>', re.I), '{{char}}'),
    (re.compile(r'<GROUP>', re.I), '{{group}}'),
]


class MacroEngine:
    def __init__(self, ctx=None):
        self.ctx = ctx or {}
        self.local = {}
        self.global_ = {}
        self.chat = []
        self.outlets = {}

    def feed_chat(self, msgs):
        self.chat = list(msgs or [])

    def _last(self, role):
        for m in reversed(self.chat):
            if m.get('role') == role:
                return m.get('content', '')
        return ''

    def _eval(self, body):
        """返回替换结果；未知宏 → 保留外层 {{}}、内层已解析（ST MacroEngine.js:216-217 语义）"""
        if body.startswith('//'):
            return ''
        if '{{' in body:
            body = self._pass(body)
        if '::' in body:
            parts = body.split('::')
            name, args = parts[0].strip(), body.split('::', 1)[1]
        else:
            parts = [body.strip()]
            name = args = body.strip()

        now = datetime.now(CST)
        c = self.ctx
        name = name.lower()          # ST 宏匹配大小写不敏感

        # ===== 名称 =====
        if name == 'user':          return c.get('user', '')
        if name == 'char':          return c.get('char', '')
        if name == 'group':         return c.get('group', '')
        if name == 'groupnotmuted': return c.get('groupNotMuted', '')
        if name == 'notchar':       return c.get('notChar', '')

        # ===== 角色卡 =====
        if name == 'description':     return c.get('description', '')
        if name == 'personality':     return c.get('personality', '')
        if name == 'scenario':        return c.get('scenario', '')
        if name == 'persona':         return c.get('persona', '')
        if name == 'mesexamplesraw':  return c.get('mesExamplesRaw', '')
        if name == 'mesexamples':     return c.get('mesExamplesRaw', '')
        if name == 'charprompt':      return c.get('charPrompt', '')
        if name == 'charinstruction': return c.get('charInstruction', '')
        if name == 'creatornotes':    return c.get('creatorNotes', '')
        if name == 'charversion':     return c.get('charVersion', '')
        if name == 'jailbreak':       return c.get('charInstruction', '')

        # ===== 聊天 =====
        if name == 'lastmessage':   return self.chat[-1]['content'] if self.chat else ''
        if name == 'lastusermessage':  return self._last('user')
        if name == 'lastcharmessage':  return self._last('assistant')
        if name == 'lastmessageid': return str(max(0, len(self.chat) - 1))
        if name == 'firstincludedmessageid': return '0'
        if name == 'currentswipeid': return '0'
        if name == 'lastswipeid':    return '0'

        # ===== 时间 =====
        if name == 'time':     return now.strftime('%H:%M:%S')
        if name == 'date':     return now.strftime('%Y-%m-%d')
        if name == 'weekday':
            return ['周一', '周二', '周三', '周四', '周五', '周六', '周日'][now.weekday()]
        if name == 'isotime':  return now.isoformat(timespec='seconds')
        if name == 'isodate':  return now.strftime('%Y-%m-%d')
        if name == 'datetimeformat': return now.strftime(args or '%Y-%m-%d %H:%M:%S')
        if name == 'time_utc':
            try: off = int(args or '8')
            except ValueError: off = 8
            return datetime.now(timezone(timedelta(hours=off))).strftime('%H:%M:%S')
        if name == 'timediff':
            try:
                t1 = datetime.fromisoformat(parts[1]); t2 = datetime.fromisoformat(parts[2])
                return str(int((t2 - t1).total_seconds()))
            except Exception: return ''
        if name == 'idle_duration': return '0'

        # ===== 变量（有副作用）=====
        if name == 'setvar':
            if len(parts) >= 2:
                v = '::'.join(parts[2:])
                self.local[parts[1].strip()] = v.strip()
            return ''
        if name == 'getvar':   return self.local.get(args.strip(), '')
        if name == 'addvar':
            if len(parts) >= 2:
                k = parts[1].strip()
                self.local[k] = self.local.get(k, '') + '::'.join(parts[2:]).strip()
            return ''
        if name == 'incvar':
            k = args.strip()
            try: self.local[k] = str(int(self.local.get(k, '0')) + 1)
            except ValueError: self.local[k] = '1'
            return ''
        if name == 'decvar':
            k = args.strip()
            try: self.local[k] = str(int(self.local.get(k, '0')) - 1)
            except ValueError: self.local[k] = '-1'
            return ''
        if name == 'deletevar': self.local.pop(args.strip(), None); return ''
        if name == 'setglobalvar':
            if len(parts) >= 2: self.global_[parts[1].strip()] = '::'.join(parts[2:])
            return ''
        if name == 'getglobalvar': return self.global_.get(args.strip(), '')
        if name == 'addglobalvar':
            if len(parts) >= 2:
                k = parts[1].strip()
                self.global_[k] = self.global_.get(k, '') + '::'.join(parts[2:])
            return ''
        if name == 'incglobalvar':
            k = args.strip()
            try: self.global_[k] = str(int(self.global_.get(k, '0')) + 1)
            except ValueError: self.global_[k] = '1'
            return ''
        if name == 'decglobalvar':
            k = args.strip()
            try: self.global_[k] = str(int(self.global_.get(k, '0')) - 1)
            except ValueError: self.global_[k] = '-1'
            return ''
        if name == 'deleteglobalvar': self.global_.pop(args.strip(), None); return ''

        # ===== 工具 =====
        if name == 'newline': return '\n'
        if name == 'noop':    return ''
        if name == 'input':   return c.get('input', '')
        if name == 'reverse': return args[::-1]
        if name == 'trim':    return TRIM_MARK

        # ===== 状态 =====
        if name == 'model':     return c.get('model', '')
        if name == 'maxprompt': return str(c.get('maxPrompt', ''))
        if name == 'ismobile':  return 'false'

        # ===== 特殊 =====
        if name == 'original': return c.get('original', '')
        if name == 'outlet':   return self.outlets.get(args.strip(), '')
        if name == 'random':
            opts = [x for x in args.split(',') if x != '']
            return random.choice(opts) if opts else ''
        if name == 'pick':
            opts = [x for x in args.split(',') if x != '']
            if not opts: return ''
            h = int(hashlib.md5(args.encode()).hexdigest(), 16)
            return opts[h % len(opts)]
        if name == 'roll':
            m = re.match(r'\s*(\d*)d(\d+)\s*$', args or '', re.I)
            if not m: return ''
            n = int(m.group(1) or 1); sides = int(m.group(2))
            return str(sum(random.randint(1, sides) for _ in range(min(n, 100))))

        # 未知宏 → 保留外层 {{}}、内层已在上方 self._pass(body) 解析（ST MacroEngine.js:216-217
        # `return raw` = `{{${call.rawInner}}}`：unknown macro keeps syntax, nested already resolved）。
        # body 无内层时 == 原宏体，故对纯未知宏 no-op（golden 不变）。
        return '{{' + body + '}}'

    def _pass(self, text):
        if not text: return text
        out, i = [], 0
        for m in MACRO_RE.finditer(text):
            out.append(text[i:m.start()])
            out.append(self._eval(m.group(1)))   # _eval 永不返 None（未知宏重建 {{已解析内层}}）
            i = m.end()
        out.append(text[i:])
        return ''.join(out)

    def apply(self, text, do_trim=True):
        if not text: return text
        for pat, rep in _LEGACY_RE:
            text = pat.sub(rep, text)
        prev = None
        for _ in range(MAX_ITER):
            text = self._pass(text)
            if text == prev: break
            prev = text
        if do_trim and TRIM_MARK in text:
            text = re.sub(r'[ \t\r\n]*' + TRIM_MARK + r'[ \t\r\n]*', '', text)
            text = re.sub(r'\n{3,}', '\n\n', text)
        return text.replace(TRIM_MARK, '')

    def find_unresolved(self, text):
        """返回未被替换的宏名列表"""
        if not text: return []
        return [m.group(1).split('::')[0].strip() for m in MACRO_RE.finditer(text)]
