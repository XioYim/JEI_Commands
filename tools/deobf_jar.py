#!/usr/bin/env python3
"""把生产 mod jar 的 SRG 成员名（f_xxx_ / m_xxx_）替换为 dev 环境的官方名。

原理：SRG 的字段名与方法名在全局唯一，因此 class 常量池里的 UTF-8 项可以
无歧义地按名字替换，不需要 owner 上下文，也不需要 ASM。

用法：
  python tools/deobf_jar.py --srg build/createSrgToMcp/output.srg \
      --input libs/x.jar --output libs/x-deobf.jar
"""
import argparse
import struct
import sys
import zipfile

# 常量池各 tag 的定长数据字节数（不含 tag 本身）；Utf8 单独处理
FIXED = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4,
         15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
DOUBLE_SLOT = {5, 6}


def load_srg(path):
    """返回 {srgName: officialName}，覆盖 FD 与 MD 行。"""
    m = {}
    conflicts = 0
    with open(path, encoding='utf-8') as fh:
        for line in fh:
            line = line.strip()
            if line.startswith('FD:'):
                _, old, new = line.split()
                a = old.rsplit('/', 1)[1]
                b = new.rsplit('/', 1)[1]
            elif line.startswith('MD:'):
                parts = line.split()
                if len(parts) != 5:
                    continue
                a = parts[1].rsplit('/', 1)[1]
                b = parts[3].rsplit('/', 1)[1]
            else:
                continue
            if a in m and m[a] != b:
                conflicts += 1
                continue
            m[a] = b
    return m, conflicts


def rewrite_class(data, mapping):
    """重写单个 class 的常量池 UTF-8 项，返回 (新字节, 替换次数)。"""
    if len(data) < 10 or data[:4] != b'\xca\xfe\xba\xbe':
        return data, 0
    pos = 8                                   # magic(4) + minor(2) + major(2)
    cp_count = struct.unpack_from('>H', data, pos)[0]
    pos += 2
    out = bytearray(data[:pos])               # 头部原样
    replaced = 0
    i = 1
    while i < cp_count:
        tag = data[pos]
        out.append(tag)                       # 原样写回 tag 与索引
        pos += 1
        if tag == 1:                          # Utf8
            ln = struct.unpack_from('>H', data, pos)[0]
            raw = data[pos + 2:pos + 2 + ln]
            pos += 2 + ln
            try:
                text = raw.decode('utf-8')
            except UnicodeDecodeError:
                text = None
            new = mapping.get(text) if text is not None else None
            if new is not None:
                nb = new.encode('utf-8')
                out += struct.pack('>H', len(nb)) + nb
                replaced += 1
            else:
                out += struct.pack('>H', ln) + raw
            i += 1
            continue
        size = FIXED.get(tag)
        if size is None:
            raise ValueError(f'unknown constant pool tag {tag} at {pos - 1}')
        out += data[pos:pos + size]           # 长整型/双精度在此一并跳过（占两槽）
        pos += size
        i += 2 if tag in DOUBLE_SLOT else 1
    out += data[pos:]                         # 常量池之后的内容整体拼接，无需改偏移
    return bytes(out), replaced


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--srg', required=True)
    ap.add_argument('--input', required=True)
    ap.add_argument('--output', required=True)
    args = ap.parse_args()

    mapping, conflicts = load_srg(args.srg)
    print(f'mapping entries: {len(mapping)} (conflicts skipped: {conflicts})')

    zin = zipfile.ZipFile(args.input)
    total = 0
    touched = 0
    with zipfile.ZipFile(args.output, 'w', zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            if item.filename.endswith('.class'):
                data, n = rewrite_class(data, mapping)
                if n:
                    touched += 1
                    total += n
            # 保留原始压缩方式之外的元数据无关紧要，直接写入
            zi = zipfile.ZipInfo(item.filename, date_time=item.date_time)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = item.external_attr
            zout.writestr(zi, data)
    print(f'classes touched: {touched}, utf8 entries replaced: {total}')


if __name__ == '__main__':
    sys.exit(main())
