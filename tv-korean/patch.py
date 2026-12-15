#!/usr/bin/env python3
"""给 APK 的 resources.arsc 补一套语言：往已有的文字资源里加一个 ko 配置，别的一个字节不动。

用法：patch.py 原.apk 译文.json 输出.apk
译文.json：{"string": {"资源名": "韩语"}}
只补 string；没给译文的照旧回退到英文。dex 不变，所以系统里现成的 oat 还能用。
"""
import json, struct, sys, zipfile

U16, U32 = struct.Struct('<H'), struct.Struct('<I')
u16 = lambda b, o: U16.unpack_from(b, o)[0]
u32 = lambda b, o: U32.unpack_from(b, o)[0]


def pool_strings(c):
    """解出字符串池（只用来认资源名）"""
    n, flags, start = u32(c, 8), u32(c, 16), u32(c, 20)
    out = []
    for i in range(n):
        p = start + u32(c, u16(c, 2) + 4 * i)
        if flags & 0x100:
            p += 2 if c[p] & 0x80 else 1
            ln = c[p]; p += 1
            if ln & 0x80: ln = (ln & 0x7f) << 8 | c[p]; p += 1
            out.append(c[p:p + ln].decode('utf-8', 'replace'))
        else:
            ln = u16(c, p); p += 2
            if ln & 0x8000: ln = (ln & 0x7fff) << 16 | u16(c, p); p += 2
            out.append(c[p:p + 2 * ln].decode('utf-16-le', 'replace'))
    return out


def encode(s, utf8):
    units = len(s.encode('utf-16-le')) // 2
    if utf8:
        b = s.encode()
        ln = lambda n: bytes([n]) if n < 0x80 else bytes([0x80 | n >> 8, n & 0xff])
        return ln(units) + ln(len(b)) + b + b'\0'
    head = U16.pack(units) if units < 0x8000 else U16.pack(0x8000 | units >> 16) + U16.pack(units & 0xffff)
    return head + s.encode('utf-16-le') + b'\0\0'


def pool_append(c, new):
    """字符串追加在末尾，原有编号不变（带样式的必须排在最前面，追加不影响）"""
    hs, n, ns, flags, start, sstart = u16(c, 2), *struct.unpack_from('<IIIII', c, 8)
    size = u32(c, 4)
    offs = list(struct.unpack_from(f'<{n}I', c, hs))
    soffs = c[hs + 4 * n:hs + 4 * (n + ns)]
    data = bytearray(c[start:sstart if ns else size])
    for s in new:
        offs.append(len(data))
        data += encode(s, bool(flags & 0x100))
    data += b'\0' * (-len(data) % 4)
    styles = c[sstart:size] if ns else b''
    start2 = hs + 4 * len(offs) + len(soffs)
    body = struct.pack(f'<{len(offs)}I', *offs) + soffs + bytes(data) + styles
    head = bytearray(c[:hs])
    U32.pack_into(head, 4, hs + len(body))
    U32.pack_into(head, 8, len(offs))
    U32.pack_into(head, 16, flags & ~1)  # 追加后不再有序
    U32.pack_into(head, 20, start2)
    U32.pack_into(head, 24, start2 + len(data) if ns else 0)
    return bytes(head) + body


def chunks(b, off, end):
    while off < end:
        size = u32(b, off + 4)
        yield off, u16(b, off), b[off:off + size]
        off += size


def patch_arsc(b, tr):
    hs = u16(b, 2)
    top = list(chunks(b, hs, len(b)))
    pool = next(c for _, t, c in top if t == 1)
    base = u32(pool, 8)
    words, out, done = [], [], 0
    for _, t, c in top:
        if t != 0x200:
            out.append(c); continue
        phs = u16(c, 2)
        types = pool_strings(c[u32(c, 268):])
        keys = pool_strings(c[u32(c, 276):])
        parts = [c[:phs]]
        sub = list(chunks(c, phs, len(c)))
        for i, (_, st, sc) in enumerate(sub):
            kind = types[sc[8] - 1] if st in (0x201, 0x202) else ''
            table = tr.get(kind, {}) if kind == 'string' else {}
            if st == 0x202 and table:
                # 声明这些资源会随语言变（0x4），不然切语言时系统不重新取
                sc = bytearray(sc); h = u16(sc, 2)
                for k in range(u32(sc, 12)): U32.pack_into(sc, h + 4 * k, u32(sc, h + 4 * k) | 4)
                sc = bytes(sc)
            if st == 0x201 and table:
                h, count, estart = u16(sc, 2), u32(sc, 12), u32(sc, 16)
                cfg = sc[20:h]
                lang = cfg[8:12]
                if lang[:2] == b'ko': continue  # 已有的韩语并进新的一份
                if not any(cfg[4:]):  # 默认语言这份：照它的资源名建韩语版
                    old = next((x for _, y, x in sub if y == 0x201 and x[8] == sc[8] and x[20 + 8:20 + 10] == b'ko' and not any(x[20 + 12:u16(x, 2)])), None)
                    entries, offs = bytearray(), []
                    for k in range(count):
                        o = u32(sc, h + 4 * k)
                        val = None
                        if o != 0xffffffff:
                            key = u32(sc, estart + o + 4)
                            word = table.get(keys[key])
                            if word is not None:
                                val = struct.pack('<HHIHBBI', 8, 0, key, 8, 0, 3, base + len(words))
                                words.append(word); done += 1
                            elif old is not None:
                                oo = u32(old, u16(old, 2) + 4 * k) if k < u32(old, 12) else 0xffffffff
                                if oo != 0xffffffff: val = old[u32(old, 16) + oo:][:16]
                        if val is None: offs.append(0xffffffff)
                        else: offs.append(len(entries)); entries += val
                    kcfg = bytearray(cfg); kcfg[8:12] = b'ko\0\0'
                    head = bytearray(sc[:20]) + kcfg
                    U32.pack_into(head, 16, h + 4 * count)
                    new = head + struct.pack(f'<{count}I', *offs) + entries
                    U32.pack_into(new, 4, len(new))
                    parts += [sc, bytes(new)]
                    continue
            parts.append(sc)
        pkg = bytearray(b''.join(parts))
        U32.pack_into(pkg, 4, len(pkg))
        out.append(bytes(pkg))
    out[next(i for i, (_, t, _) in enumerate(top) if t == 1)] = pool_append(pool, words)
    body = b''.join(out)
    head = bytearray(b[:hs]); U32.pack_into(head, 4, hs + len(body))
    return bytes(head) + body, done


def main(src, words, dst):
    tr = json.load(open(words, encoding='utf-8'))
    with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, 'w') as zo:
        for it in zi.infolist():
            data = zi.read(it)
            if it.filename == 'resources.arsc':
                data, done = patch_arsc(data, tr)
            ni = zipfile.ZipInfo(it.filename, it.date_time)
            ni.compress_type, ni.external_attr = it.compress_type, it.external_attr
            zo.writestr(ni, data)
    print(f'{dst}: 补了 {done} 条')


if __name__ == '__main__':
    main(*sys.argv[1:])
