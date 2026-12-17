#!/usr/bin/env python3
"""Amendoim: the launcher's English texts, for its Portuguese dictionary (android/app/src/main/assets/i18n/pt-BR.tsv, read by dev.peanuts.i18n.Tr).

Reads every .java under android/app/src/main/java and writes, one per line, each text the screens may show: a string literal, or a chain of them joined
with + (each other operand a hole: "Default (" + x + ")" is "Default ({0})"), String.format's %s %d %.1f as holes too. Logs, preference keys, file
names, switches (DM_...) and other words no screen shows are left out by their call and their look.

  i18n_extract.py [--java DIR] [--out FILE] [--missing DICT]
    --missing DICT: only the texts DICT does not have yet (its English column), for translating what is new after a merge
"""
import argparse, os, re, sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))

TOKEN = re.compile(r'''
    (?P<ws>\s+)
  | (?P<lc>//[^\n]*)
  | (?P<bc>/\*.*?\*/)
  | (?P<tb>"""[ \t]*\n.*?""")
  | (?P<str>"(?:[^"\\\n]|\\.)*")
  | (?P<chr>'(?:[^'\\\n]|\\.)+')
  | (?P<id>[A-Za-z_$][\w$]*)
  | (?P<num>\d[\w.]*)
  | (?P<op>->|::|\+\+|--|&&|\|\||[-+*/%=!<>&|^~]=?|[(){}\[\];,.?:@])
''', re.S | re.X)

def unescape(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == '\\' and i + 1 < len(s):
            n = s[i + 1]
            if n == 'u':
                j = i + 1
                while j < len(s) and s[j] == 'u': j += 1
                out.append(chr(int(s[j:j + 4], 16))); i = j + 4; continue
            out.append({'n': '\n', 't': '\t', 'r': '\r', 'b': '\b', 'f': '\f', '0': '\0', 's': ' '}.get(n, n)); i += 2; continue
        out.append(c); i += 1
    return ''.join(out)

def tokens(src):
    out, line = [], 1
    for m in TOKEN.finditer(src):
        k = m.lastgroup; v = m.group()
        if k not in ('ws', 'lc', 'bc'):
            if k == 'tb':
                body = v[3:-3]; body = body[body.index('\n') + 1:]
                lines = body.split('\n'); ind = min((len(l) - len(l.lstrip()) for l in lines if l.strip()), default=0)
                out.append(('str', unescape('\n'.join(l[ind:] for l in lines)), line))
            elif k == 'str': out.append(('str', unescape(v[1:-1]), line))
            elif k == 'chr': out.append(('chr', unescape(v[1:-1]), line))
            else: out.append((k, v, line))
        line += v.count('\n')
    return out

OPEN, CLOSE = '([{', ')]}'

def match_back(t, j):
    """t[j] is a closer: the index of its opener"""
    d = 0
    while j >= 0:
        v = t[j][1] if t[j][0] == 'op' else '#'
        if v in CLOSE: d += 1
        elif v in OPEN:
            d -= 1
            if d == 0: return j
        j -= 1
    return 0

def match_fwd(t, j):
    d = 0
    while j < len(t):
        v = t[j][1] if t[j][0] == 'op' else '#'
        if v in OPEN: d += 1
        elif v in CLOSE:
            d -= 1
            if d == 0: return j
        j += 1
    return len(t) - 1

def operand_left(t, j):
    """The operand ending at t[j]: its first index"""
    if t[j][0] == 'op' and t[j][1] in ')]':
        j = match_back(t, j)
        if j > 0 and t[j - 1][0] == 'id' and t[j][1] == '(': j -= 1
        elif t[j][1] == '[' and j > 0: return operand_left(t, j - 1)
    while j >= 2 and t[j - 1][0] == 'op' and t[j - 1][1] == '.':
        j = operand_left(t, j - 2)
    if j > 0 and t[j - 1][0] == 'id' and t[j - 1][1] == 'new': j -= 1
    return j

def operand_right(t, j):
    """The operand starting at t[j]: its last index"""
    if t[j][0] == 'id' and t[j][1] == 'new':
        j += 1
    if t[j][0] == 'op' and t[j][1] == '(':
        j = match_fwd(t, j)
        # a cast: (int) x
        if j + 1 < len(t) and t[j + 1][0] in ('id', 'num', 'str') and t[j - 1][0] == 'id' and j - 2 >= 0 and t[j - 2][1] == '(':
            return operand_right(t, j + 1)
    elif t[j][0] == 'op' and t[j][1] in '-!':
        return operand_right(t, j + 1)
    while True:
        if j + 1 < len(t) and t[j + 1][0] == 'op' and t[j + 1][1] == '(' and t[j][0] == 'id': j = match_fwd(t, j + 1); continue
        if j + 1 < len(t) and t[j + 1][0] == 'op' and t[j + 1][1] == '[': j = match_fwd(t, j + 1); continue
        if j + 2 < len(t) and t[j + 1][0] == 'op' and t[j + 1][1] == '.' and t[j + 2][0] == 'id': j += 2; continue
        if j + 1 < len(t) and t[j + 1][0] == 'op' and t[j + 1][1] == '<': return j
        return j

FMT = re.compile(r'%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[sdfxXcSg]|%%|%n')

def chain_at(t, i):
    """The + chain around the literal t[i]: (first, last, operands)"""
    a = i
    while a >= 2 and t[a - 1][0] == 'op' and t[a - 1][1] == '+':
        b = operand_left(t, a - 2)
        # a + that is a number's sum (1 + n), not a string's: the chain stops there unless it reaches a literal
        a = b
    z = i
    while z + 2 < len(t) and t[z + 1][0] == 'op' and t[z + 1][1] == '+':
        z = operand_right(t, z + 2)
    # operands between a and z, split at top-level +
    ops, cur, d = [], [], 0
    for k in range(a, z + 1):
        tk = t[k]
        if tk[0] == 'op' and tk[1] in OPEN: d += 1
        if tk[0] == 'op' and tk[1] in CLOSE: d -= 1
        if d == 0 and tk[0] == 'op' and tk[1] == '+' and cur:
            ops.append(cur); cur = []
        else: cur.append(tk)
    if cur: ops.append(cur)
    return a, z, ops

LOGCALLS = {'d', 'e', 'i', 'w', 'v', 'wtf'}
KEYCALLS = {'getString', 'putString', 'getBoolean', 'putBoolean', 'getInt', 'putInt', 'getLong', 'putLong', 'getFloat', 'putFloat', 'getStringSet',
            'putStringSet', 'equals', 'equalsIgnoreCase', 'startsWith', 'endsWith', 'indexOf', 'lastIndexOf', 'split', 'replace', 'replaceAll',
            'replaceFirst', 'matches', 'compile', 'getenv', 'getProperty', 'setProperty', 'contains', 'containsKey', 'getIdentifier', 'loadLibrary',
            'getColumnIndex', 'getQueryParameter', 'appendQueryParameter', 'parse', 'forName', 'getMethod', 'getDeclaredField', 'getDeclaredMethod',
            'getField', 'optString', 'optInt', 'optBoolean', 'optJSONObject', 'optJSONArray', 'getJSONObject', 'getJSONArray', 'has', 'opt', 'optLong',
            'optDouble', 'setAction', 'putExtra', 'getStringExtra', 'getBooleanExtra', 'getIntExtra', 'getLongExtra', 'hasExtra', 'setType', 'addCategory',
            'setRequestProperty', 'getHeaderField', 'File', 'kv', 'log', 'note', 'trace', 'getSharedPreferences', 'gameKey', 'exec', 'ProcessBuilder',
            'command', 'execSQL', 'rawQuery', 'query', 'Intent', 'ComponentName', 'setClassName', 'getSystemService', 'checkSelfPermission', 'nativeLog',
            'logLine', 'debug', 'dlog', 'logw', 'logi', 'loge', 'warn', 'info', 'err', 'error', 'writeString', 'beginSection', 'printf', 'println', 'print',
            'append', 'URL', 'getAsset', 'open', 'openFd', 'list', 'getHeader', 'setHeader', 'addHeader', 'toLowerCase', 'toUpperCase', 'getConfig', 'pref',
            'key', 'tag', 'Tag', 'SimpleDateFormat', 'ofPattern', 'decode', 'encode', 'MessageDigest', 'getInstance', 'Cipher', 'SecretKeySpec', 'putAll'}
UICALLS = {'setText', 'setTitle', 'setMessage', 'setHint', 'makeText', 'title', 'heading', 'body', 'small', 'chip', 'section', 'status', 'value', 'note',
           'setPositiveButton', 'setNegativeButton', 'setNeutralButton', 'button', 'sheet', 'Setting', 'toast', 'show', 'label', 'pill', 'tag', 'warnChip',
           'statusChip', 'navItem', 'header', 'line', 'text', 'row', 'add', 'put', 'setContentTitle', 'setContentText', 'setSubText', 'setTicker',
           'setContentDescription', 'say', 'notice', 'hint', 'explain', 'confirm', 'ask', 'offer', 'popup', 'banner', 'subtitle', 'caption'}

def enclosing_call(t, a):
    d = 0; j = a - 1
    while j >= 0:
        tk = t[j]
        if tk[0] == 'op' and tk[1] in CLOSE: d += 1
        elif tk[0] == 'op' and tk[1] in OPEN:
            if d == 0:
                if tk[1] != '(': return None, None
                name = t[j - 1][1] if j > 0 and t[j - 1][0] == 'id' else None
                owner = t[j - 3][1] if j > 2 and t[j - 2][1] == '.' and t[j - 3][0] == 'id' else None
                return name, owner
            d -= 1
        elif d == 0 and tk[0] == 'op' and tk[1] in ';{}': return None, None
        j -= 1
    return None, None

KEYLIKE = re.compile(r'^[a-z0-9_./:\-$#@{}%*+=?&\[\]]*$')
def visible(tpl, call, owner, prev, literal_text):
    if call in LOGCALLS and owner == 'Log': return False
    if prev in ('case', '@'): return False
    if call in KEYCALLS: return False
    if not re.search(r'[A-Za-z]{2}', literal_text): return False
    s = literal_text.strip()
    if re.search(r'https?://|\bDM_[A-Z]|\bPN_[A-Z]|\bTU_[A-Z]|^/', s): return False
    # a file's name, not a sentence that names one ("Off: imports into a .nup copy" stays)
    if re.search(r'\.(so|tsv|json|txt|xml|png|zip|nup|nsp|xci|bin|dat|ini|cfg|log|sh|py|apk|jpg|ttf|otf|bfttf|toml|yml)\b', s) and s.count(' ') < 2: return False
    if re.fullmatch(r'[A-Z0-9_]+', s): return False   # a constant's name
    if re.match(r'^\[[a-zA-Z0-9 _-]+\]', s): return False   # a log tag: "[g100] ..."
    if re.fullmatch(r'[\w.$]+(\.[\w$]+)+', s): return False   # a class or package name
    if KEYLIKE.match(s) and call not in UICALLS: return False   # a key, a path, lowercase without spaces
    if ' ' not in s and not s[:1].isupper() and call not in UICALLS: return False
    return True

def template(ops):
    out, holes, lit = [], 0, []
    fmt = False
    for o in ops:
        if len(o) == 1 and o[0][0] in ('str', 'chr'):
            v = o[0][1]
            if FMT.search(v) and o[0][0] == 'str': fmt = True
            out.append(('lit', v)); lit.append(v)
        else: out.append(('hole', None))
    s = ''
    for k, v in out:
        if k == 'lit':
            v = v.replace('{', '\u2983').replace('}', '\u2984')   # braces of their own: never a hole
            if fmt:
                def sub(m):
                    nonlocal holes
                    g = m.group()
                    if g == '%%': return '%'
                    if g == '%n': return '\n'
                    holes += 1; return '{%d}' % (holes - 1)
                v = FMT.sub(sub, v)
            s += v
        else:
            s += '{%d}' % holes; holes += 1
    s = s.replace('\u2983', '{').replace('\u2984', '}') if not re.search(r'\{\d\}', s) else s.replace('\u2983', '(').replace('\u2984', ')')
    return s, ''.join(lit)

# Files whose words never reach a screen: binary formats' readers, adb control's replies (dev/peanuts/ctl, read by a computer), the shared logs (kept in English
# for whoever reads them)
SKIP = re.compile(r'^dev/peanuts/ctl/|(^|/)(Zstd|Nsp|Yaz0|Sarc|Msbt|Bflan|Bflyt|MiiParts|MiiGl|Pnc|Json|Compressed|DumpLayout|BuildLogShare|BuildLogBundle|BuildLogProvider|Streams|RewriteKey)\.java$')

def extract(java):
    found = {}
    for root, _, files in os.walk(java):
        for f in sorted(files):
            if not f.endswith('.java') or f == 'Tr.java': continue
            p = os.path.join(root, f)
            rel = os.path.relpath(p, java).replace(os.sep, '/')
            if SKIP.search(rel): continue
            t = tokens(open(p, encoding='utf-8').read())
            done = set()
            for i, tk in enumerate(t):
                if tk[0] != 'str' or i in done: continue
                a, z, ops = chain_at(t, i)
                for k in range(a, z + 1):
                    if t[k][0] == 'str': done.add(k)
                if not any(len(o) == 1 and o[0][0] == 'str' for o in ops): continue
                tpl, lit = template(ops)
                if not tpl.strip() or re.search(r'[\x00-\x08\x0b-\x1f]', tpl): continue
                call, owner = enclosing_call(t, a)
                prev = t[a - 1][1] if a > 0 else None
                if not visible(tpl, call, owner, prev, lit): continue
                # each literal of a chain is also a text of its own when it stands as one (a ternary's branch inside the hole)
                found.setdefault(tpl, '%s:%d' % (rel, tk[2]))
    return found

def esc(s): return s.replace('\\', '\\\\').replace('\n', '\\n').replace('\t', '\\t')

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--java', default=os.path.join(ROOT, 'android', 'app', 'src', 'main', 'java'))
    ap.add_argument('--out', default='-')
    ap.add_argument('--missing')
    ap.add_argument('--where', action='store_true', help='a third column: the file and line it was found at')
    a = ap.parse_args()
    found = extract(a.java)
    have = set()
    if a.missing and os.path.exists(a.missing):
        for l in open(a.missing, encoding='utf-8'):
            if l.startswith('#') or '\t' not in l: continue
            have.add(l.split('\t', 1)[0])
    rows = [(w, tpl) for tpl, w in found.items() if esc(tpl) not in have]
    rows.sort()
    out = sys.stdout if a.out == '-' else open(a.out, 'w', encoding='utf-8', newline='\n')
    for w, tpl in rows: out.write(esc(tpl) + ('\t' + w if a.where else '') + '\n')
    print('%d texts' % len(rows), file=sys.stderr)

if __name__ == '__main__':
    main()
