#!/usr/bin/env python3
"""斯维尔清单计价 .Qdy7 (ThSware Database V3.0) 解析器。
字符串编码: UTF-8 字节 XOR 循环密钥 b'#@matrix'。
用法: qdy7_parser.py <文件.Qdy7> [导出.xlsx]
"""
import io, json, re, struct, sys, zlib, zipfile
from xml.sax.saxutils import escape

KEY = b'#@matrix'

def decode_str(raw: bytes) -> str:
    return bytes(b ^ KEY[i % len(KEY)] for i, b in enumerate(raw)).decode('utf-8', errors='replace')

def parse(path):
    return parse_bytes(open(path, 'rb').read())

def parse_bytes(data):
    if b'ThSware Database' not in data[:64]:
        raise ValueError('不是 ThSware Database 文件')
    n = struct.unpack_from('<I', data, 72)[0]
    tables = []
    for i in range(n):
        off, size = struct.unpack_from('<II', data, 76 + i * 8)
        if data[off:off+4] != bytes.fromhex('ade7fc77'):
            raise ValueError(f'表{i} 块头 magic 不符')
        usize = struct.unpack_from('<I', data, off + 4)[0]
        nl = data[off + 8]
        tname = decode_str(data[off + 9:off + 9 + nl])
        buf = zlib.decompress(data[off + 9 + nl:off + size])
        assert len(buf) == usize, (tname, len(buf), usize)
        pos = 15
        fields = []
        while pos < len(buf) and buf[pos] == 0x70:
            typ, fnl = buf[pos + 1], buf[pos + 2]
            fields.append((typ, decode_str(buf[pos + 3:pos + 3 + fnl])))
            pos += 33
        rows_n = struct.unpack_from('<I', buf, pos)[0]; pos += 4
        rows = []
        for _ in range(rows_n):
            assert buf[pos] == 0x72, (tname, pos)
            nxt = struct.unpack_from('<I', buf, pos + 1)[0]; pos += 5
            vals = []
            for typ, fname in fields:
                if typ == 1:
                    vals.append(struct.unpack_from('<i', buf, pos)[0]); pos += 4
                elif typ == 2 or typ == 6:
                    vals.append(struct.unpack_from('<d', buf, pos)[0]); pos += 8
                elif typ == 3:
                    vals.append(buf[pos]); pos += 1
                elif typ in (4, 5):
                    ln = struct.unpack_from('<I', buf, pos)[0]; pos += 4
                    raw = buf[pos:pos + ln]; pos += ln
                    vals.append(decode_str(raw) if typ == 4 else f'<二进制 {ln} 字节>')
                else:
                    raise ValueError(f'{tname}.{fname} 未知类型 {typ}')
            assert pos == nxt, (tname, pos, nxt)
            rows.append(vals)
        assert pos == len(buf), (tname, pos, len(buf))
        tables.append({'name': tname, 'fields': fields, 'rows': rows})
    return tables

def parse_qdg(path):
    """.Qdg7 项目工程: ThSware 头(2020Qdg) + JSON 项目信息 + 内嵌 zip。
    zip 内数字名条目为子单位工程 .Qdy 数据, JSXM.Qdg 为项目级数据
    (TProjectItem.ID=条目名, Sequence=子单位顺序)。"""
    data = open(path, 'rb').read()
    if b'2020Qdg' not in data[:64]:
        raise ValueError('不是 .Qdg 项目工程文件')
    pk = data.find(b'PK\x03\x04')
    if pk < 0:
        raise ValueError('Qdg 文件损坏: 找不到内嵌数据包')
    meta = {}
    m = re.search(rb'\[\s*\{.*?\}\s*\]', data[:pk], re.S)
    if m:
        try: meta = {x['name']: x['value'] for x in json.loads(m.group(0).decode('utf-8'))}
        except Exception: pass
    z = zipfile.ZipFile(io.BytesIO(data[pk:]))
    seq, units, project_tables = {}, [], []
    for name in z.namelist():
        b = z.read(name)
        if b'ThSware Database' not in b[:64]:
            continue
        if b'2020Qdg' in b[:64]:  # 项目级
            project_tables = parse_bytes(b)
            for t in project_tables:
                if t['name'] == 'TProjectItem':
                    fn = [f[1] for f in t['fields']]
                    for r in t['rows']:
                        d = dict(zip(fn, r))
                        if d.get('PID'):
                            seq[str(d['ID'])] = d['Sequence']
            continue
        tables = parse_bytes(b)
        info = {}
        for t in tables:
            if t['name'] in ('TProjectInfo', 'TUnitProjectCostInfomation') and t['rows']:
                fn = [f[1] for f in t['fields']]
                info[t['name']] = dict(zip(fn, t['rows'][0]))
        units.append({'entry': name, 'data': b, 'tables': tables,
                      'name': info.get('TProjectInfo', {}).get('Name', name),
                      'total': info.get('TProjectInfo', {}).get('MoneyTotal', 0),
                      'aqwm': info.get('TUnitProjectCostInfomation', {}).get('AQWMSGF', 0)})
    for u in units:
        u['seq'] = seq.get(u['entry'], 9999)
    units.sort(key=lambda u: u['seq'])
    return {'name': meta.get('项目名称', ''), 'total': meta.get('造价', sum(u['total'] for u in units)),
            'meta': meta, 'units': units, 'project_tables': project_tables}

def col_letter(i):
    s = ''
    i += 1
    while i:
        i, r = divmod(i - 1, 26)
        s = chr(65 + r) + s
    return s

def write_xlsx(tables, out_path):
    sheets = []
    for t in tables:
        rows_xml = []
        all_rows = [[f[1] for f in t['fields']]] + t['rows']
        for ri, row in enumerate(all_rows, 1):
            cells = []
            for ci, v in enumerate(row):
                ref = f'{col_letter(ci)}{ri}'
                if isinstance(v, (int, float)) and not isinstance(v, bool):
                    cells.append(f'<c r="{ref}"><v>{v!r}</v></c>')
                elif v == '' or v is None:
                    continue
                else:
                    cells.append(f'<c r="{ref}" t="inlineStr"><is><t xml:space="preserve">{escape(str(v))}</t></is></c>')
            rows_xml.append(f'<row r="{ri}">{"".join(cells)}</row>')
        sheets.append('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                      '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
                      f'<sheetData>{"".join(rows_xml)}</sheetData></worksheet>')
    wb_sheets = ''.join(f'<sheet name="{escape(t["name"][:31])}" sheetId="{i+1}" r:id="rId{i+1}"/>'
                        for i, t in enumerate(tables))
    wb = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
          '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
          'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
          f'<sheets>{wb_sheets}</sheets></workbook>')
    rels = ''.join(f'<Relationship Id="rId{i+1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet{i+1}.xml"/>'
                   for i in range(len(tables)))
    wb_rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
               f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">{rels}</Relationships>')
    overrides = ''.join(f'<Override PartName="/xl/worksheets/sheet{i+1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
                        for i in range(len(tables)))
    content_types = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                     '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                     '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                     '<Default Extension="xml" ContentType="application/xml"/>'
                     '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
                     f'{overrides}</Types>')
    root_rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                 '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
                 '</Relationships>')
    with zipfile.ZipFile(out_path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('[Content_Types].xml', content_types)
        z.writestr('_rels/.rels', root_rels)
        z.writestr('xl/workbook.xml', wb)
        z.writestr('xl/_rels/workbook.xml.rels', wb_rels)
        for i, s in enumerate(sheets):
            z.writestr(f'xl/worksheets/sheet{i+1}.xml', s)

if __name__ == '__main__':
    if '2020Qdg' in open(sys.argv[1], 'rb').read(64).decode('latin1'):
        proj = parse_qdg(sys.argv[1])
        print('项目', proj['name'], '造价', proj['total'], '子单位', len(proj['units']))
        for u in proj['units']:
            print(u['entry'], u['name'], u['total'], '表', len(u['tables']),
                  '行', sum(len(t['rows']) for t in u['tables']))
        sys.exit(0)
    tables = parse(sys.argv[1])
    total_rows = 0
    for t in tables:
        print(t['name'], '字段', len(t['fields']), '行', len(t['rows']))
        total_rows += len(t['rows'])
    print('共', len(tables), '表', total_rows, '行')
    if len(sys.argv) > 2:
        write_xlsx(tables, sys.argv[2])
        print('已导出', sys.argv[2])
