#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
未加密广联达 GBQ7（GCCP7）互操作解析器（参考实现）。

只解析未加密文件：ZIP 容器 + Overview.ini 明文 Encrypt=0。
强加密版（XOR 头 + 密文）不在本解析器范围内，也不尝试破解。

文件结构（样本 -20260617.GBQ7，Version=7.5000.5.6 SP10，广东地区逆向）：
  GBQ7 = ZIP，内含 Overview.ini 与 GSPFiles/*.GSP、HistorySpecData.GSP。
  GSP = "GSPModel File"：头部 34 字节，之后是对象序列，其中
    - 若干 base64 字段为加密的模型/模板数据（本解析器不解、不碰）；
    - 大量 _DATA_ 块：46 字节头 + zlib 流，解压后为 _DATA_STREAM_ 表块：
      47 字节头（FF*4 0C 05 02 00 A8 03 00 00 <行数 int32> 0D 00 00 00
      "_DATA_STREAM_" UTF-16LE 01），之后为行记录。
  字段编码（由 HistorySpecData 已知 schema 表验证）：
    09 = null；00+int32 = 整数；00+int32 字符数+UTF-16LE = 字符串；
    00+double = 双精度；08+double = 金额（variant）；08+int32 = variant 整数；
    00+int32 字节数+字节 = 费用字典/嵌套流等 blob。
  GBQ 单位工程文件没有明文 schema 块（schema 在加密字段里），因此按
  内容锚点识别关键表并提取，金额用文件内部总额自洽校验：
    - 分部树表：含"整个项目"节点，节点名+路径(0\\..)+金额(dbl8)；
    - 定额子目表：编码/名称/单位/工程量字符串锚点 + 单价/合价 dbl8 对；
    - 措施表：12 位措施编码+名称+金额；
    - Bid.GSP 汇总节点费用串 "id=value;..."（1200=措施,903=税金,800=规费,
      1300=其他项目,1=节点总额）；
    - HistorySpecData 清单特征：编码/特征/所属路径/FBFX。
  已知局限：清单层（12 位编码+综合单价）的完整行表不在明文块中
  （疑在加密字段内），只能提取清单特征与分部/清单节点金额；
  定额子目合价汇总与分部分项总额的差额在报告中如实给出。
"""
import re, struct, sys, zipfile, zlib
from collections import Counter

# ---------- 基础扫描 ----------
def gsp_streams(data):
    """GSP 文件中所有 zlib 流解压结果（_DATA_STREAM_ 表块等）。"""
    out = []
    for m in re.finditer(rb'\x78[\x01\x5e\x9c\xda]', data):
        try:
            d = zlib.decompressobj().decompress(data[m.start():])
        except Exception:
            continue
        if len(d) >= 47:
            out.append(d)
    return out

def rows_of(block):
    if len(block) < 47 or block[20:46] != '_DATA_STREAM_'.encode('utf-16-le'):
        return -1
    return struct.unpack_from('<i', block, 12)[0]

def _is_text(s):
    if not s:
        return False
    if len(s) == 1:  # 单字只认 ASCII 可见字符与常用汉字（单位个/m/t 等）
        o = ord(s)
        return 0x21 <= o <= 0x7E or 0x4E00 <= o <= 0x9FFF
    for ch in s:
        o = ord(ch)
        if o < 0x20 and ch not in '\r\n\t':
            return False
        if 0xE000 <= o <= 0xF8FF or 0xD800 <= o <= 0xDFFF or o >= 0xFFF0:
            return False
    return True

def string_fields(block):
    """扫描 00+int32 字符数+UTF-16LE 字符串字段，返回 [(偏移, 文本)]。"""
    out = []
    n = len(block)
    i = 47
    while i + 5 <= n:
        if block[i] == 0:
            ln = struct.unpack_from('<i', block, i + 1)[0]
            if 1 <= ln <= 4000 and i + 5 + ln * 2 <= n:
                raw = block[i + 5:i + 5 + ln * 2]
                try:
                    s = raw.decode('utf-16-le')
                except Exception:
                    s = None
                if s is not None and _is_text(s):
                    nxt = block[i + 5 + ln * 2] if i + 5 + ln * 2 < n else 0
                    if nxt in (0, 8, 9):
                        out.append((i, s))
                        i += 5 + ln * 2
                        continue
        i += 1
    return out

def dbl8_fields(block):
    """扫描 08+double 金额字段，返回 [(偏移, 值)]。"""
    out = []
    n = len(block)
    i = 47
    while i + 9 <= n:
        if block[i] == 8:
            v = struct.unpack_from('<d', block, i + 1)[0]
            if v == v and abs(v) < 1e12 and (v == 0 or abs(v) > 1e-9):
                # 金额多为两位小数
                if abs(v * 100 - round(v * 100)) < 1e-6:
                    out.append((i, v))
                    i += 9
                    continue
        i += 1
    return out

# ---------- 各表提取 ----------
def title_tree(blocks):
    """分部树：含'整个项目'的块。返回 [(名称, 路径, 金额)]。"""
    best = None
    for b in blocks:
        sf = string_fields(b)
        names = [s for _, s in sf]
        if '整个项目' in names and rows_of(b) > 0:
            if best is None or rows_of(b) > rows_of(best):
                best = b
    if best is None:
        return []
    sf = string_fields(best)
    amounts = dbl8_fields(best)
    out = []
    for idx, (pos, s) in enumerate(sf):
        if len(s) < 2 or re.fullmatch(r'[0-9a-fA-F]{32}', s):
            continue
        if re.fullmatch(r'0(\\\d+)*', s):
            continue
        # 路径字符串紧跟名称之后
        path = ''
        if idx + 1 < len(sf) and re.fullmatch(r'0(\\\d+)+', sf[idx + 1][1]):
            path = sf[idx + 1][1]
        amt = None
        for p, v in amounts:
            if p > pos:
                amt = v
                break
        out.append((s, path, amt))
    return out

UNIT_HINT = re.compile(r'(m2|m3|100m|10m|台班|平方米|立方米|系统|个|套|台|项|kg|株|丛|樘|根|条|扇|块|组|点|户|间|处|座|km|^m$|^t$|m单线)')
def _is_unit(s):
    return len(s) <= 16 and bool(UNIT_HINT.search(s)) and not re.fullmatch(r'[\d.]+', s)
def _is_qty(s):
    return bool(re.fullmatch(r'-?[\d.]+', s)) or 'QDL' in s

def quota_items(block):
    """定额/主材子目：编码/名称/单位/工程量锚点 + 首对 dbl8 单价/合价。"""
    sf = string_fields(block)
    items = []
    i = 0
    while i < len(sf):
        if i + 5 < len(sf):
            s = [sf[i + k][1] for k in range(6)]
            if (_is_unit(s[4]) and _is_qty(s[5]) and len(s[0]) >= 3
                    and (s[1] == s[0] or s[1].startswith(s[0]))
                    and (s[2] == s[3] or s[2].startswith(s[3]) or s[3] in s[2])):
                items.append(dict(pos=sf[i][0], code=s[0], name=s[3],
                                  unit=s[4], qty=s[5]))
                i += 6
                continue
        if i + 4 < len(sf):
            s = [sf[i + k][1] for k in range(5)]
            if s[1] == s[2] and _is_unit(s[3]) and _is_qty(s[4]) and len(s[0]) >= 2:
                items.append(dict(pos=sf[i][0], code=s[0], name=s[1],
                                  unit=s[3], qty=s[4]))
                i += 5
                continue
        if i + 3 < len(sf) and re.fullmatch(r'\d{9}', sf[i][1]) and _is_unit(sf[i + 2][1]):
            items.append(dict(pos=sf[i][0], code=sf[i][1], name=sf[i + 1][1],
                              unit=sf[i + 2][1], qty=sf[i + 3][1]))
            i += 4
            continue
        i += 1
    amounts = dbl8_fields(block)
    for j, it in enumerate(items):
        end = items[j + 1]['pos'] - 68 if j + 1 < len(items) else len(block)
        vals = [v for p, v in amounts if it['pos'] - 68 <= p < end]
        it['price'] = vals[0] if vals else None
        it['amount'] = vals[1] if len(vals) > 1 else (0.0 if vals else None)
    return items

def quota_table(blocks):
    """子目最多的块即定额子目表。"""
    best, best_items = None, []
    for b in blocks:
        if rows_of(b) <= 0:
            continue
        items = quota_items(b)
        if len(items) > len(best_items):
            best, best_items = b, items
    return best_items

MEASURE_NAMES = ('文明施工', '环境保护', '临时设施', '安全生产', '脚手架')
def measure_items(blocks):
    """措施项目：12 位编码+名称，金额取其后首个 dbl8。取金额合计最大的块。"""
    best = []
    for b in blocks:
        sf = string_fields(b)
        amounts = dbl8_fields(b)
        items = []
        for idx, (pos, s) in enumerate(sf):
            if re.fullmatch(r'\d{12}', s) and idx + 1 < len(sf):
                name = sf[idx + 1][1]
                if len(name) > 30 or re.fullmatch(r'\d+', name):
                    continue
                amt = None
                for p, v in amounts:
                    if p > pos:
                        amt = v
                        break
                if amt is not None:
                    note = ''
                    if idx + 2 < len(sf) and len(sf[idx + 2][1]) > 10 \
                            and not sf[idx + 2][1].startswith('_'):
                        note = sf[idx + 2][1]
                    items.append(dict(code=s, name=name, amount=amt, note=note))
        # 去重（同编码保留首个）
        seen, uniq = set(), []
        for it in items:
            if it['code'] not in seen:
                seen.add(it['code'])
                uniq.append(it)
        if sum(it['amount'] for it in uniq) > sum(it['amount'] for it in best):
            best = uniq
    return best

def cost_strings(blocks):
    """Bid 汇总节点费用串 id=value;... 列表。"""
    out = []
    for b in blocks:
        for _, s in string_fields(b):
            if s.count('=') >= 5 and ';' in s and '1200=' in s:
                d = {}
                for part in s.split(';'):
                    if '=' in part:
                        k, v = part.split('=', 1)
                        try:
                            d[k.strip()] = float(v)
                        except ValueError:
                            pass
                if d:
                    out.append(d)
    return out

def spec_items(blocks):
    """HistorySpecData 清单特征：编码/特征/路径/FBFX。"""
    out = []
    for b in blocks:
        sf = [s for _, s in string_fields(b)]
        i = 0
        while i + 3 < len(sf):
            if re.fullmatch(r'\d{12}', sf[i]) and sf[i + 3] in ('FBFX', 'CSXM'):
                out.append(dict(code=sf[i], spec=sf[i + 1],
                                path=sf[i + 2], ns=sf[i + 3]))
                i += 4
            else:
                i += 1
    return out

def resource_items(blocks):
    """人材机（最佳努力）：8/9 位编码+名称+[规格]+单位，预算价取单位后首个 double。"""
    best = []
    for b in blocks:
        sf = string_fields(b)
        items = []
        for idx, (pos, s) in enumerate(sf):
            if not re.fullmatch(r'\d{8,9}', s) or idx + 2 >= len(sf):
                continue
            name = sf[idx + 1][1]
            spec, unit, upos = '', sf[idx + 2][1], sf[idx + 2][0]
            if not _is_unit(unit) and idx + 3 < len(sf) and _is_unit(sf[idx + 3][1]):
                spec, unit, upos = unit, sf[idx + 3][1], sf[idx + 3][0]
            if not _is_unit(unit) or len(name) > 40:
                continue
            price = None
            for p in range(upos, min(len(b) - 9, upos + 400)):
                if b[p] == 0:
                    v = struct.unpack_from('<d', b, p + 1)[0]
                    if v == v and 0 < v < 1e9:
                        price = v
                        break
            items.append(dict(code=s, name=name, spec=spec, unit=unit, price=price))
        if len(items) > len(best):
            best = items
    return best

# ---------- 主解析 ----------
def parse_gbq7(path):
    z = zipfile.ZipFile(path)
    names = z.namelist()
    overview = {}
    if 'Overview.ini' in names:
        text = z.read('Overview.ini').decode('gbk', 'replace')
        for line in text.splitlines():
            if '=' in line:
                k, v = line.split('=', 1)
                overview[k.strip()] = v.strip()
    project = overview.get('Description', '')
    total = float(overview.get('ProjectAmount', '0') or 0)

    def blocks_of(entry):
        return gsp_streams(z.read(entry)) if entry in names else []

    # 单位工程 GBQ_*.GSP
    unit_entries = sorted(n for n in names
                          if re.search(r'GBQ_\d+\.GSP$', n, re.I))
    units = []
    for entry in unit_entries:
        blocks = blocks_of(entry)
        # 单位名：形如 工程名-子单位 的字符串
        uname = entry
        cnt = Counter()
        for b in blocks:
            for _, s in string_fields(b):
                if project and s.startswith(project + '-') and len(s) < 40:
                    cnt[s] += 1
        if cnt:
            uname = cnt.most_common(1)[0][0]
        tree = title_tree(blocks)
        unit_total = tree[0][2] if tree else None
        items = quota_table(blocks)
        units.append(dict(entry=entry, name=uname, tree=tree,
                          total=unit_total, items=items,
                          resources=resource_items(blocks)))

    # 项目级措施：BidEditorGBQ.GSP；退而求其次用各单位措施
    measure = []
    for entry in names:
        if 'BidEditor' in entry:
            measure = measure_items(blocks_of(entry))
    if not measure:
        for entry in unit_entries:
            measure += measure_items(blocks_of(entry))

    # 汇总费用：Bid.GSP 节点费用串（项目节点含 1200/903）
    bid_blocks = []
    for entry in names:
        if re.search(r'(^|/)Bid\.GSP$', entry):
            bid_blocks = blocks_of(entry)
    costs = cost_strings(bid_blocks)
    proj_cost = {}
    for d in costs:
        if '903' in d and '1200' in d:
            proj_cost = d
            break
    # 大写金额
    upper = ''
    for b in bid_blocks:
        sf = [s for _, s in string_fields(b)]
        for i, s in enumerate(sf):
            if s == 'BidderAmountUpper' and i + 2 < len(sf):
                upper = sf[i + 2]
    specs = []
    for entry in names:
        if 'HistorySpec' in entry:
            specs = spec_items(blocks_of(entry))
    return dict(overview=overview, project=project, total=total,
                units=units, measure=measure, proj_cost=proj_cost,
                upper=upper, specs=specs)

def money(v):
    return '' if v is None else f'{v:.2f}'

def build_sheets(r):
    """生成与查看器 Report.Sheet 同构的报表 [(名称, 列, 行)]。"""
    sheets = []
    rows = [['工程名称', r['project']],
            ['工程造价(元)', money(r['total'])],
            ['大写', r['upper']],
            ['地区', r['overview'].get('Region', '')],
            ['文件版本', r['overview'].get('Version', '') + ' ' + r['overview'].get('SP', '')],
            ['单位工程数', str(len(r['units']))]]
    for u in r['units']:
        rows.append(['单位工程', u['name'] + '　' + money(u['total']) + ' 元'])
    sheets.append(('封面', ['项目', '内容'], rows))

    fb = sum(u['total'] or 0 for u in r['units'])
    cs = r['proj_cost'].get('1200', sum(m['amount'] for m in r['measure']))
    other = r['proj_cost'].get('1300', 0)
    gui = r['proj_cost'].get('800', 0)
    tax = r['proj_cost'].get('903', r['total'] - fb - cs - other - gui)
    rows = [['1', '分部分项工程费', money(fb)]]
    for i, u in enumerate(r['units'], 1):
        rows.append([f'1.{i}', u['name'], money(u['total'])])
    rows.append(['2', '措施项目费', money(cs)])
    for i, m in enumerate(r['measure'], 1):
        rows.append([f'2.{i}', m['name'], money(m['amount'])])
    rows += [['3', '其他项目费', money(other)],
             ['4', '规费', money(gui)],
             ['5', '税金', money(tax)],
             ['', '合计', money(r['total'])]]
    sheets.append(('汇总表', ['序号', '项目内容', '金额(元)'], rows))

    rows = []
    for u in r['units']:
        for name, path, amt in u['tree']:
            if name == '整个项目':
                rows.append([u['name'], '', money(amt)])
            else:
                depth = path.count('\\') if path else 1
                rows.append(['　' * max(0, depth - 1) + name, path, money(amt)])
    sheets.append(('分部分项', ['分部/清单节点', '路径', '合价(元)'], rows))

    rows = []
    for u in r['units']:
        short = u['name'].split('-')[-1]
        for it in u['items']:
            rows.append([short, it['code'], it['name'], it['unit'],
                         it['qty'], money(it['price']), money(it['amount'])])
        rows.append([short, '', '小计', '', '',
                     '', money(sum(i['amount'] or 0 for i in u['items']))])
    sheets.append(('定额子目', ['单位工程', '编码', '名称', '单位', '工程量',
                                '单价(元)', '合价(元)'], rows))

    rows = [[str(i), m['code'], m['name'], m.get('note', ''), money(m['amount'])]
            for i, m in enumerate(r['measure'], 1)]
    rows.append(['', '', '合计', '', money(sum(m['amount'] for m in r['measure']))])
    sheets.append(('措施项目', ['序号', '项目编码', '项目名称', '工作内容/说明',
                                '金额(元)'], rows))

    if r['specs']:
        rows = [[s['code'], s['spec'], s['path'].split('/')[-1]]
                for s in r['specs']]
        sheets.append(('清单特征', ['项目编码', '项目特征描述', '所属单位工程'], rows))

    rows = []
    for u in r['units']:
        short = u['name'].split('-')[-1]
        for it in u['resources']:
            rows.append([short, it['code'], it['name'], it['spec'], it['unit'],
                         money(it['price'])])
    if rows:
        sheets.append(('人材机', ['单位工程', '编码', '名称', '规格', '单位',
                                  '预算价(元)'], rows))
    return sheets

def verify(r):
    lines = []
    fb = sum(u['total'] or 0 for u in r['units'])
    cs = sum(m['amount'] for m in r['measure'])
    tax = r['proj_cost'].get('903', 0)
    other = r['proj_cost'].get('1300', 0)
    gui = r['proj_cost'].get('800', 0)
    lines.append(f"工程名: {r['project']}")
    lines.append(f"总价(Overview): {r['total']:.2f}")
    for u in r['units']:
        s = sum(i['amount'] or 0 for i in u['items'])
        lines.append(f"  {u['name']}: 分部分项 {u['total']:.2f}, "
                     f"子目 {len(u['items'])} 项合价 {s:.2f}, "
                     f"差 {s - u['total']:+.2f}")
    lines.append(f"分部分项合计: {fb:.2f}")
    lines.append(f"措施合计: {cs:.2f} (费用串1200={r['proj_cost'].get('1200')})")
    lines.append(f"其他 {other:.2f} + 规费 {gui:.2f} + 税金 {tax:.2f}")
    lines.append(f"汇总校验: {fb:.2f}+{cs:.2f}+{other:.2f}+{gui:.2f}+{tax:.2f}"
                 f" = {fb + cs + other + gui + tax:.2f} (总价 {r['total']:.2f}, "
                 f"差 {fb + cs + other + gui + tax - r['total']:+.2f})")
    lines.append(f"清单特征: {len(r['specs'])} 条")
    return lines

if __name__ == '__main__':
    r = parse_gbq7(sys.argv[1])
    for line in verify(r):
        print(line)
    for name, cols, rows in build_sheets(r):
        print(f'[{name}] {len(rows)} 行 x {len(cols)} 列')
