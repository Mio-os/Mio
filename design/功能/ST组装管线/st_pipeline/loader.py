# -*- coding: utf-8 -*-
"""
加载器：角色卡（6 种格式）+ 预设 + 独立世界书 + 正则文件
对照 ST 源码：src/endpoints/characters.js 的 importFromXxx 系列
"""
import json, os, base64, zipfile, binascii, re

try:
    import yaml
    HAS_YAML = True
except ImportError:
    HAS_YAML = False


# ══════════════════════════════════════════════════════════════
#  PNG
# ══════════════════════════════════════════════════════════════
def _read_png_text_chunks(path):
    with open(path, 'rb') as f:
        data = f.read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('不是合法的 PNG 文件（头部签名不匹配）')

    chunks, idx, n = [], 8, len(data)
    while idx + 8 <= n:
        length = int.from_bytes(data[idx:idx + 4], 'big')
        ctype = data[idx + 4:idx + 8]
        idx += 8
        if idx + length + 4 > n:
            raise ValueError('PNG chunk 数据不完整（文件可能被截断）')
        cdata = data[idx:idx + length]
        idx += length + 4
        if ctype == b'IEND':
            break
        if ctype == b'tEXt' and b'\x00' in cdata:
            kw, txt = cdata.split(b'\x00', 1)
            chunks.append((kw.decode('latin-1'), txt.decode('latin-1')))
        elif ctype == b'zTXt' and cdata.count(b'\x00') >= 2:
            kw = cdata.split(b'\x00', 1)[0].decode('latin-1')
            rest = cdata.split(b'\x00', 1)[1]
            if len(rest) >= 1:
                try:
                    import zlib
                    chunks.append((kw, zlib.decompress(rest[1:]).decode('utf-8', 'replace')))
                except Exception:
                    pass
        elif ctype == b'iTXt' and cdata.count(b'\x00') >= 5:
            parts = cdata.split(b'\x00', 5)
            kw = parts[0].decode('latin-1')
            try:
                import zlib
                txt = zlib.decompress(parts[5]) if parts[1] == b'\x01' else parts[5]
                chunks.append((kw, txt.decode('utf-8', 'replace')))
            except Exception:
                pass
    return chunks


def _try_decode(text):
    """兼容两种存法：base64(JSON) 与 直接 JSON 原文"""
    cands = []
    try:
        cands.append(('base64', base64.b64decode(text, validate=False).decode('utf-8')))
    except (binascii.Error, ValueError, UnicodeDecodeError):
        pass
    cands.append(('原文', text))
    errs = []
    for tag, s in cands:
        try:
            obj = json.loads(s)
        except (json.JSONDecodeError, TypeError) as e:
            errs.append(f'{tag}: {e}'); continue
        if not isinstance(obj, dict):
            errs.append(f'{tag}: 顶层非对象'); continue
        return True, obj
    return False, ' / '.join(errs)


def _extract_png(path):
    chunks = _read_png_text_chunks(path)
    if not chunks:
        raise ValueError('PNG 中没有任何 tEXt/zTXt/iTXt 块')
    errors = []
    for kw in ('ccv3', 'chara'):        # ST read(): ccv3 优先，其次 chara
        for k, v in chunks:
            if k.lower() == kw:
                ok, res = _try_decode(v)
                if ok:
                    return res, [f'PNG tEXt 块 "{kw}"']
                errors.append(f'块 "{kw}" 解析失败 → {res}')
    found = ', '.join(sorted({k for k, _ in chunks}))
    raise ValueError(f'PNG 无可用 ccv3/chara 块。块: {found}\n  ' + '\n  '.join(errors))


# ══════════════════════════════════════════════════════════════
#  ZIP 系（CharX / BYAF）
# ══════════════════════════════════════════════════════════════
def _zip_read(path, entry):
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        if entry in names:
            return z.read(entry)
        t = entry.lower()
        for n in names:
            if n.lower() == t or n.lower().endswith('/' + t):
                return z.read(n)
    return None


def _is_zip(path):
    try:
        return zipfile.is_zipfile(path)
    except Exception:
        return False


_BYAF_MACROS = [
    (re.compile(r'#{user}:', re.I), '{{user}}:'),
    (re.compile(r'#{character}:', re.I), '{{char}}:'),
    (re.compile(r'{character}(?!})', re.I), '{{char}}'),
    (re.compile(r'{user}(?!})', re.I), '{{user}}'),
]


def _extract_charx(path):
    buf = _zip_read(path, 'card.json')
    if buf is None:
        raise ValueError('CharX 包内找不到 card.json')
    card = json.loads(buf.decode('utf-8'))
    if card.get('spec') is None:
        raise ValueError('CharX card.json 缺 spec 字段')
    return card, ['CharX 包内 card.json']


def _extract_byaf(path):
    mbuf = _zip_read(path, 'manifest.json')
    if mbuf is None:
        raise ValueError('BYAF 包内找不到 manifest.json')
    manifest = json.loads(mbuf.decode('utf-8'))
    ch = manifest.get('character')
    cpath = ch if isinstance(ch, str) else \
        ((ch or {}).get('path') if isinstance(ch, dict) else None) or \
        manifest.get('characterPath') or 'character.json'
    cbuf = _zip_read(path, os.path.basename(cpath)) or _zip_read(path, cpath)
    if cbuf is None:
        raise ValueError(f'BYAF 找不到角色文件 {cpath}')
    character = json.loads(cbuf.decode('utf-8'))
    sc = manifest.get('scenarios') or []
    sc = [sc] if isinstance(sc, dict) else sc
    s0 = sc[0] if sc else {}
    msgs = s0.get('messages') or []
    fm = (msgs[0].get('content') if msgs and isinstance(msgs[0], dict)
          else s0.get('greeting') or character.get('greeting') or '')

    def rep(x):
        out = str(x or '')
        for p, r in _BYAF_MACROS:
            out = p.sub(r, out)
        return out

    card = {'spec': 'chara_card_v2', 'spec_version': '2.0',
            'name': character.get('name') or character.get('displayName') or '',
            'description': rep(character.get('persona')), 'personality': '',
            'scenario': rep(s0.get('narrative')), 'first_mes': rep(fm),
            'mes_example': '', 'avatar': 'none', 'talkativeness': 0.5, 'tags': []}
    return card, [f'BYAF 包内 {os.path.basename(cpath)}']


def _extract_yaml(path):
    if not HAS_YAML:
        raise ValueError('未安装 pyyaml，请 pip install pyyaml')
    obj = yaml.safe_load(open(path, 'r', encoding='utf-8').read())
    if not isinstance(obj, dict):
        raise ValueError('YAML 顶层不是对象')
    return {'name': obj.get('name') or '', 'description': obj.get('context') or '',
            'personality': '', 'scenario': '', 'first_mes': obj.get('greeting') or '',
            'mes_example': '', 'avatar': 'none', 'talkativeness': 0.5, 'tags': [],
            'spec': 'chara_card_v2', 'spec_version': '2.0'}, ['YAML']


# ══════════════════════════════════════════════════════════════
#  统一入口
# ══════════════════════════════════════════════════════════════
EXT_MAP = {'.json': _extract_json if False else None}


def load_card(path, normalize_v2=True):
    """返回 (card_dict, notes列表, 格式名)"""
    if not os.path.exists(path):
        raise FileNotFoundError(f'找不到角色卡: {path}')

    ext = os.path.splitext(path)[1].lower()
    fmt = None

    if ext == '.png':
        card, notes = _extract_png(path); fmt = 'png'
    elif ext == '.json':
        txt = open(path, 'r', encoding='utf-8').read().lstrip('\ufeff')
        card = json.loads(txt); notes = ['JSON 文件']; fmt = 'json'
    elif ext in ('.yaml', '.yml'):
        card, notes = _extract_yaml(path); fmt = 'yaml'
    elif ext == '.charx':
        card, notes = _extract_charx(path); fmt = 'charx'
    elif ext == '.byaf':
        card, notes = _extract_byaf(path); fmt = 'byaf'
    elif ext == '.jsonl':
        raise ValueError('.jsonl 是聊天记录，不是角色卡')
    else:
        # 嗅探
        head = open(path, 'rb').read(8)
        if head == b'\x89PNG\r\n\x1a\n':
            card, notes = _extract_png(path); fmt = 'png'
        elif _is_zip(path):
            with zipfile.ZipFile(path) as z:
                nm = {os.path.basename(n).lower() for n in z.namelist()}
            if 'card.json' in nm:
                card, notes = _extract_charx(path); fmt = 'charx'
            elif 'manifest.json' in nm:
                card, notes = _extract_byaf(path); fmt = 'byaf'
            else:
                raise ValueError('zip 内无 card.json / manifest.json')
        else:
            try:
                card = json.loads(open(path, 'r', encoding='utf-8').read())
                notes = ['JSON（扩展名嗅探）']; fmt = 'json'
            except Exception:
                raise ValueError(f'无法识别的格式: {ext or "(无扩展名)"}')

    if normalize_v2 and 'data' not in card:
        card, n = to_v3(card); notes += n
    return card, notes, fmt


def to_v3(card):
    """V2 → V3 归一，对照 ST readFromV2()"""
    if 'data' in card and isinstance(card['data'], dict):
        return card, ['已是 V3']
    data = {}
    for k in ('name', 'description', 'personality', 'scenario', 'first_mes', 'mes_example'):
        data[k] = card.get(k) or ''
    data['extensions'] = {
        'talkativeness': card.get('talkativeness', 0.5),   # ST 缺失补 0.5
        'fav': card.get('fav', False),                      # ST 缺失补 false
        'world': card.get('world', ''),
        'depth_prompt': {'prompt': '', 'depth': 4, 'role': 'system'},
    }
    out = {'spec': 'chara_card_v3', 'spec_version': '3.0',
           'name': data['name'], 'description': data['description'],
           'personality': data['personality'], 'scenario': data['scenario'],
           'first_mes': data['first_mes'], 'mes_example': data['mes_example'],
           'avatar': card.get('avatar', 'none'), 'chat': card.get('chat', ''),
           'talkativeness': data['extensions']['talkativeness'],
           'fav': data['extensions']['fav'], 'tags': card.get('tags') or [],
           'creator': card.get('creator', ''), 'create_date': card.get('create_date', ''),
           'data': data}
    return out, ['V2→V3 归一']


# ══════════════════════════════════════════════════════════════
#  其它文件
# ══════════════════════════════════════════════════════════════
def load_preset(path):
    if not os.path.exists(path):
        raise FileNotFoundError(f'找不到预设: {path}')
    return json.loads(open(path, 'r', encoding='utf-8').read().lstrip('\ufeff'))


def load_lorebook(path):
    """独立世界书文件：ST 存的是 {entries: {uid: {...}}}"""
    if not os.path.exists(path):
        raise FileNotFoundError(f'找不到世界书: {path}')
    d = json.loads(open(path, 'r', encoding='utf-8').read().lstrip('\ufeff'))
    return d


def load_regex_file(path):
    """ST 导出的正则：可能是数组，也可能是 {regex_scripts: [...]}"""
    if not os.path.exists(path):
        raise FileNotFoundError(f'找不到正则文件: {path}')
    d = json.loads(open(path, 'r', encoding='utf-8').read().lstrip('\ufeff'))
    if isinstance(d, list):
        return d
    if isinstance(d, dict):
        for k in ('regex_scripts', 'scripts', 'regex'):
            if isinstance(d.get(k), list):
                return d[k]
        return [d]
    return []
