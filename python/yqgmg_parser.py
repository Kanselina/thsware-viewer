#!/usr/bin/env python3
# 易达计价 .YQGMG 参考解析器（只读互操作查看用户自己的工程文件）
# 格式：文件头 \x0bQDMASTER1.0 + 变体 ZIP 容器：
#   本地条目头 46 字节：'PK3l' + 26 字节混淆字段 + CRC32/压缩长/原始长/文件名长（小端 int32）
#   + 文件名 + raw deflate 数据。中央目录 'PK5f'、结束记录 'PK1b' 同样混淆，尾部附明文汇总串。
# 条目 report/report.dat 是标准 SQLite，含汇总分析表/分部分项表/措施项目表/其他项目表/
# 规费税金表/设备材料表等报表数据；INFOLIST 存工程信息（YSMC 字段为 UTF-16LE 工程名）。
import re, sqlite3, struct, sys, tempfile, zlib, os
from decimal import Decimal, ROUND_HALF_UP

def parse_container(data):
    if not data[1:12].startswith(b'QDMASTER'):
        raise ValueError('不是易达计价文件（缺 QDMASTER 标识）')
    entries = {}
    for m in re.finditer(rb'PK3l', data):
        s = m.start()
        if s + 46 > len(data):
            continue
        crc, comp, uncomp, nlen = struct.unpack_from('<IIII', data, s + 30)
        if nlen == 0 or nlen > 200 or s + 46 + nlen + comp > len(data):
            continue
        try:
            name = data[s + 46:s + 46 + nlen].decode('utf-8')
        except UnicodeDecodeError:
            continue
        if comp == 0:
            entries[name] = b''
            continue
        out = zlib.decompress(data[s + 46 + nlen:s + 46 + nlen + comp], -15)
        assert len(out) == uncomp, (name, len(out), uncomp)
        entries[name] = out
    return entries

def project_name(entries):
    d = entries.get('INFOLIST', b'')
    i = d.find(b'YSMC')
    if i >= 0:
        # YSMC + 标签长度(int32) + 标签(GBK) + 值长度(int32) + 值(UTF-16LE)
        llen = struct.unpack_from('<I', d, i + 4)[0]
        vpos = i + 8 + llen
        vlen = struct.unpack_from('<I', d, vpos)[0]
        return d[vpos + 4:vpos + 4 + vlen].decode('utf-16le', 'replace')
    return ''

def money(v):
    return '' if v in (None, '', 0, 0.0) else f'{float(v):.2f}'

def build_reports(entries):
    raw = entries.get('report/report.dat')
    if not raw or not raw.startswith(b'SQLite format 3'):
        raise ValueError('文件内没有 report/report.dat 报表库，无法生成报表')
    fd, path = tempfile.mkstemp(suffix='.db'); os.write(fd, raw); os.close(fd)
    try:
        con = sqlite3.connect(f'file:{path}?mode=ro', uri=True)
        def q(sql):
            return con.execute(sql).fetchall()
        sheets = []
        rows = []
        for qid, name, amt in q('select QId,名称,金额 from 汇总分析表'):
            if qid == '5':
                rows.append(['', '合  计', money(amt)])
            else:
                rows.append([qid or '', name or '', money(amt)])
        sheets.append(('工程项目清单汇总表', ['序号', '项目内容', '金额(元)'], rows))
        rows = []
        for typ, code, name, feat, unit, qty, price, total in q(
                'select 类型,编码,名称,项目特征,单位,工程量,单价,合价 from 分部分项表'):
            if typ == '单位工程':
                continue
            if typ == '分部':
                rows.append(['', '', name or '', '', '', '', '', money(total)])
            elif typ == '小计':
                rows.append(['', '', '合  计', '', '', '', '', money(total)])
            else:
                rows.append([str(len([r for r in rows if r[1]]) + 1), code or '',
                             (name or '').replace('\n', ''), feat or '', unit or '',
                             qty or '', money(price), money(total)])
        sheets.append(('分部分项工程项目清单计价表',
                       ['序号', '项目编码', '项目名称', '项目特征描述', '计量单位', '工程量', '综合单价', '合价'], rows))
        rows = []; tot = 0.0
        for code, name, work, total, note in q(
                'select 编码,名称,工作内容,合价,备注 from 措施项目表'):
            tot += total or 0
            rows.append([str(len(rows) + 1), code or '', name or '', work or '', money(total), note or ''])
        rows.append(['', '', '合  计', '', money(tot), ''])
        sheets.append(('措施项目清单计价表', ['序号', '项目编码', '项目名称', '工作内容', '价格(元)', '备注'], rows))
        rows = []
        for name, note in q('select 名称,备注 from 其他项目表 where 序号 is not null'):
            rows.append([str(len(rows) + 1), name or '', '', '', '', note or ''])
        rows.append(['', '合  计', '', '', '', ''])
        sheets.append(('其他项目清单计价表',
                       ['序号', '项目名称', '暂估(暂定)金额(元)', '结算(确定)金额(元)', '调整金额±(元)', '备注'], rows))
        rows = []
        for name, base, basis, rate, amt in q(
                'select 名称,取费基础,计算基数,费率,金额 from 规费税金表'):
            rows.append([str(len(rows) + 1), name or '', base or '',
                         f'{float(basis):.3f}' if basis not in (None, '') else '',
                         f'{float(rate):.2f}' if rate is not None else '', money(amt)])
        sheets.append(('增值税计价表', ['序号', '项目名称', '计算基础说明', '计算基础', '税率(%)', '金额(元)'], rows))
        rows = []
        for code, name, spec, unit, qty, price, total in q(
                'select 编码,名称,规格,单位,总数量,除税编制价单价,除税编制价合价 from 设备材料表'):
            rows.append([str(len(rows) + 1), code or '', name or '', spec or '', unit or '',
                         str(Decimal(repr(qty)).quantize(Decimal('0.001'), rounding=ROUND_HALF_UP)) if qty is not None else '', money(price), money(total)])
        sheets.append(('主要材料设备价格表',
                       ['序号', '材料设备编码', '材料设备名称', '规格、型号等特殊要求', '单位', '数量', '除税单价(元)', '除税合价(元)'], rows))
        con.close()
        return sheets
    finally:
        os.unlink(path)

if __name__ == '__main__':
    data = open(sys.argv[1], 'rb').read()
    entries = parse_container(data)
    print('条目', len(entries), '工程名', project_name(entries))
    for name, cols, rows in build_reports(entries):
        print(f'\n== {name} {len(rows)} 行')
        for r in rows:
            print(r)
