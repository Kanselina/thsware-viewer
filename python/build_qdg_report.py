#!/usr/bin/env python3
"""从 .Qdg7 项目工程生成预算书报表 xlsx（项目 D.1 + 各子单位 D.1/D.2/E.1/E.2/E.5/E.10），
结构对齐斯维尔导出对照文件。用法: build_qdg_report.py <文件.Qdg7> [输出.xlsx]"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from qdy7_parser import parse_qdg
import openpyxl
from openpyxl.styles import Font, PatternFill, Alignment, Border, Side

QDG = sys.argv[1] if len(sys.argv) > 1 else 'input.Qdy7'
OUT = sys.argv[2] if len(sys.argv) > 2 else 'output.xlsx'

proj = parse_qdg(QDG)
wb = openpyxl.Workbook()
wb.remove(wb.active)
HEAD = Font(bold=True, color='FFFFFF'); HEADFILL = PatternFill('solid', fgColor='1565C0')
TITLE = Font(bold=True, size=14); BOLD = Font(bold=True)
THIN = Border(bottom=Side(style='thin', color='D3DEE8'))
ZEBRA = PatternFill('solid', fgColor='EFF4F9')
TOTALFILL = PatternFill('solid', fgColor='E1EDF8')
SECFILL = PatternFill('solid', fgColor='FBF0DD')

def sheet(title, cols, widths):
    ws = wb.create_sheet(title[:31])
    for i, w in enumerate(widths, 1):
        ws.column_dimensions[openpyxl.utils.get_column_letter(i)].width = w
    ws.append([title]); ws['A1'].font = TITLE
    ws.append(cols)
    for c in ws[2]:
        c.font = HEAD; c.fill = HEADFILL; c.alignment = Alignment(horizontal='center', vertical='center', wrap_text=True)
    ws.freeze_panes = 'A3'
    return ws

def add_rows(ws, rows):
    for r in rows:
        ws.append(r)
        row = ws[ws.max_row]
        joined = ' '.join(str(c) for c in r if c not in (None, ''))
        is_total = any(k in joined for k in ('合计', '小计', '整个工程'))
        is_sec = len(r) > 2 and not r[0] and not r[1] and r[2] and not is_total
        for c in row:
            c.border = THIN
            c.alignment = Alignment(vertical='center', wrap_text=True,
                                    horizontal='right' if isinstance(c.value, (int, float)) else 'left')
            if is_total:
                c.font = BOLD; c.fill = TOTALFILL
            elif is_sec:
                c.font = BOLD; c.fill = SECFILL
            elif ws.max_row % 2 == 0:
                c.fill = ZEBRA
        for c in row:
            if isinstance(c.value, float):
                c.number_format = '0.00'

def money(v):
    return round(v, 2) if v else None

# 项目 D.1
aq_total = round(sum(u['aqwm'] for u in proj['units']), 2)
ws = sheet('D.1 工程项目最高投标限价汇总表',
           ['序号', '汇总内容', '金额(元)', '其中:安全文明施工费(元)', '暂估价(元)', '暂列金额(元)'],
           [10, 70, 16, 24, 14, 14])
rows = [['1', proj['name'], money(proj['total']), aq_total, None, None],
        ['1.1', proj['name'], money(proj['total']), aq_total, None, None]]
for i, u in enumerate(proj['units'], 1):
    rows.append([f'1.1.{i}', u['name'], money(u['total']), money(u['aqwm']), None, None])
rows += [[None, '工程建设其他费', None, None, None, None],
         [None, '设备及工器具购置费', None, None, None, None],
         [None, '合计', money(proj['total']), aq_total, None, None]]
add_rows(ws, rows)

# 工程建设其他费表（项目级 JSXM 数据，金额为空与对照一致）
for t in proj.get('project_tables', []):
    if t['name'] == 'TProjectOtherFeeDictItem' and t['rows']:
        fn = [f[1] for f in t['fields']]
        items = [dict(zip(fn, r)) for r in t['rows']]
        children = {}
        for r in items:
            children.setdefault(r['PID'], []).append(r)
        for v in children.values():
            v.sort(key=lambda r: r['Sequence'])
        ws = sheet('工程建设其他费表', ['序号', '项目名称', '工作内容', '计量单位', '工程量', '单价(元)', '合价(元)', '备注'],
                   [8, 40, 30, 10, 12, 14, 14, 60])
        rows = []
        def walk_other(pid, prefix):
            idx = 0
            for r in children.get(pid, []):
                idx += 1
                num = f'{prefix}.{idx}' if prefix else str(idx)
                rows.append([num, r['Name'], None, r['DW'], None, None, None, r.get('Remark') or None])
                walk_other(r['ID'], num)
        walk_other(0, '')
        rows.append([None, '合计', None, None, None, None, None, None])
        add_rows(ws, rows)
        break

suffix = ['', '1', '2', '3', '4', '5', '6', '7', '8', '9']
for ui, u in enumerate(proj['units']):
    T = {t['name']: t for t in u['tables']}
    def dicts(n):
        fn = [f[1] for f in T[n]['fields']]
        return [dict(zip(fn, r)) for r in T[n]['rows']]
    info = dicts('TProjectInfo')[0]; name = info['Name']; total = round(info['MoneyTotal'], 2)
    calc = {r['OWNERID']: r for r in dicts('TCalculateInfo')}
    fee = dicts('TFeeItem'); xm = dicts('TXMJJ')
    cost = dicts('TUnitProjectCostInfomation')[0]; aqwm = round(cost['AQWMSGF'], 2)
    children = {}
    for r in xm:
        children.setdefault(r['PID'], []).append(r)
    for v in children.values():
        v.sort(key=lambda r: r['Sequence'])
    root = [r for r in xm if r['Name'] == '整个工程'][0]
    sfx = str(ui + 1)  # 对照: 项目D.1无后缀, 子单位D.1从1起; 其余表首个无后缀
    # D.1
    ws = sheet(f'D.1 工程项目最高投标限价汇总表{sfx}',
               ['序号', '汇总内容', '金额(元)', '其中:安全文明施工费(元)', '暂估价(元)', '暂列金额(元)'],
               [10, 70, 16, 24, 14, 14])
    add_rows(ws, [['1', name, total, aqwm, None, None], [None, '合计', total, aqwm, None, None]])
    # D.2
    ws = sheet(f'D.2 单位工程最高投标限价汇总表{str(ui) if ui else ''}',
               ['序号', '汇总内容', '金额(元)', '其中:材料暂估价(元)'], [10, 50, 16, 20])
    rows = []
    for r in fee:
        if not r['OrderCode'] or r['Code'] == 'VZ_ZZJ' or r['Code'].startswith('GQ') or r['Code'] == 'XS':
            continue
        rows.append([r['OrderCode'], r['Name'], money(r['Fee']), None])
        if r['OrderCode'] == '1':
            idx = 0
            for c in children.get(root['ID'], []):
                if c.get('DelFlag') == 1 or c.get('ZMLX') != 1:
                    continue
                idx += 1
                rows.append([f'1.{idx}', c['Name'], money(calc.get(c['ID'], {}).get('HJ', 0)), None])
    rows.append([None, '合计', total, None])
    add_rows(ws, rows)
    # E.1
    ws = sheet(f'E.1 分部分项工程项目清单计价表{str(ui) if ui else ''}',
               ['序号', '项目编码', '项目名称', '项目特征描述', '计量单位', '工程量', '综合单价(元)', '合价(元)', '其中:材料暂估合价(元)'],
               [8, 16, 30, 60, 10, 12, 14, 14, 18])
    fb = round(calc[root['ID']]['HJ'], 2)
    rows = [[None, None, '整个工程', None, None, None, None, fb, None]]
    def walk_e1(pid):
        for r in children.get(pid, []):
            if r.get('DelFlag') == 1:
                continue
            c = calc.get(r['ID'], {})
            if r.get('ZMLX') == 1:
                rows.append([None, None, r['Name'], None, None, None, None, money(c.get('HJ', 0)), None])
                walk_e1(r['ID'])
            elif r.get('ZMLX') == 8 or r['OrdCode']:
                rows.append([r['OrdCode'], r['Code'], r['Name'], r['XMTZ'].replace('\\n', '\n'),
                             r['DW'], round(r['GCL'], 2) if r['GCL'] else None,
                             money(c.get('DJ', 0)), money(c.get('HJ', 0)), None])
            else:
                walk_e1(r['ID'])
    walk_e1(root['ID'])
    rows += [[None, None, '本页小计', None, None, None, None, fb, None],
             [None, None, '合计', None, None, None, None, fb, None]]
    add_rows(ws, rows)
    # E.2
    ws = sheet(f'E.2 措施项目清单计价表{str(ui) if ui else ''}',
               ['序号', '项目编码', '项目名称', '工作内容', '计量单位', '工程量', '综合单价(元)', '合价(元)'],
               [8, 16, 40, 30, 10, 12, 14, 14])
    fee_root = [r for r in xm if r['PID'] == 0 and '计价费率' in r['Name']][0]
    rows = []
    def walk(pid, prefix):
        idx = 0
        for r in children.get(pid, []):
            if not r['Visible'] or r.get('DelFlag') == 1:
                continue
            idx += 1
            num = f'{prefix}.{idx}' if prefix else str(idx)
            c = calc.get(r['ID'], {})
            rows.append([num, r['Code'], r['Name'], None, r['DW'],
                         round(r['GCL'], 2) if r['GCL'] else None,
                         money(c.get('DJ', 0)), money(c.get('HJ', 0))])
            walk(r['ID'], num)
    walk(fee_root['ID'], '')
    rows.append([None, None, '合计', None, None, None, None, round(cost['CS_HJ'], 2)])
    add_rows(ws, rows)
    # E.5
    ws = sheet(f'E.5 增值税计价表{str(ui) if ui else ''}',
               ['序号', '项目名称', '计算基础说明', '计算基础(元)', '税率(%)', '金额(元)'],
               [8, 20, 50, 16, 10, 14])
    vat = [r for r in fee if r['Code'] == 'A4'][0]
    add_rows(ws, [['1', vat['Name'], vat['Comment'], money(vat['CalBase']), vat['Tariff'], money(vat['Fee'])],
                  [None, '合计', None, None, None, money(vat['Fee'])]])
    # E.10
    zcb = [r for r in xm if r['PID'] == 0 and r['Name'] == '总承包服务费']
    if zcb and calc.get(zcb[0]['ID'], {}).get('HJ', 0) > 0:
        ws = sheet('E.10 总承包服务费计价表',
                   ['序号', '项目名称', '计算基础(元)', '费率(%)', '金额(元)', '备注'],
                   [10, 40, 16, 10, 14, 50])
        rows = [['1', '总承包服务费', None, None, money(calc[zcb[0]['ID']]['HJ']), None]]
        def walk10(pid, prefix):
            idx = 0
            for r in children.get(pid, []):
                if not r['Visible'] or r.get('DelFlag') == 1:
                    continue
                idx += 1
                num = f'{prefix}.{idx}'
                c = calc.get(r['ID'], {})
                rows.append([num, r['Name'], money(r.get('CalBase', 0)),
                             r['Tariff'] if r.get('Tariff') and r['Tariff'] != 100 else None,
                             money(c.get('HJ', 0)), (r.get('GCLBDSRpt') if r.get('GCLBDSRpt') and not str(r['GCLBDSRpt']).replace('.','',1).isdigit() else None)])
                walk10(r['ID'], num)
        walk10(zcb[0]['ID'], '1')
        rows.append([None, '合计', None, None, money(calc[zcb[0]['ID']]['HJ']), None])
        add_rows(ws, rows)

wb.save(OUT)
print('saved', OUT, 'sheets', wb.sheetnames)
