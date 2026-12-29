#!/usr/bin/env python3
"""从 .Qdy7 生成预算书成品报表(6 sheet),结构对齐斯维尔导出对照文件。"""
import os, sys, copy
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from qdy7_parser import parse
import openpyxl

QDY=sys.argv[1] if len(sys.argv)>1 else 'input.Qdy7'
TPL='input.Qdy7'
OUT=sys.argv[2] if len(sys.argv)>2 else 'output.xlsx'

T={t['name']:t for t in parse(QDY)}
def dicts(name):
    fn=[f[1] for f in T[name]['fields']]
    return [dict(zip(fn,r)) for r in T[name]['rows']]
proj=dicts('TProjectInfo')[0]
name=proj['Name']; total=round(proj['MoneyTotal'],2)
calc={r['OWNERID']:r for r in dicts('TCalculateInfo')}
fee=dicts('TFeeItem')
xm=dicts('TXMJJ'); byid={r['ID']:r for r in xm}
cost=dicts('TUnitProjectCostInfomation')[0]
aqwm=round(cost['AQWMSGF'],2)

wb=openpyxl.load_workbook(TPL)  # 以对照文件为模板保留格式/合并/列宽/公式

def setv(sheet,cell,val):
    wb[sheet][cell].value=val

# 封面
setv('封面 ','D5',name)
setv('封面 ','D7',proj.get('JSName') or None)   # 文件内为空
setv('封面 ','D9',proj.get('BDName') or None)
# E12 公式引用 D.1 C5, E14 大写公式保留

# D.1
s='D.1 工程项目最高投标限价汇总表'
setv(s,'A2',f'工程名称：{name}'); setv(s,'B5',name)
setv(s,'C5',total); setv(s,'D5',aqwm); setv(s,'C36',total); setv(s,'D36',aqwm)

# D.2 from TFeeItem (OrderCode rows 4..16, exclude 含税 row5)
s='D.2 单位工程最高投标限价汇总表'
setv(s,'A2',f'工程名称：{name}')
rows=[r for r in fee if r['OrderCode'] and r['Code']!='VZ_ZZJ' and not r['Code'].startswith('GQ') and r['Code']!='XS']
for i,r in enumerate(rows):
    row=4+i
    setv(s,f'A{row}',r['OrderCode']); setv(s,f'B{row}',r['Name'])
    setv(s,f'F{row}',round(r['Fee'],2) if r['Fee'] else None)
setv(s,'F39',total)

# E.1 分部分项: TXMJJ PID=整个工程(ID82) OrdCode 非空
s='E.1 分部分项工程项目清单计价表'
setv(s,'A2',f'工程名称：{name}')
root=[r for r in xm if r['Name']=='整个工程'][0]
# 清单可能直接挂整个工程下,也可能挂分部节点(ZMLX=1)下:递归遍历,跳过已删除(DelFlag=1)
children_e1={}
for r in xm: children_e1.setdefault(r['PID'],[]).append(r)
for v in children_e1.values(): v.sort(key=lambda r:r['Sequence'])
e1_rows=[]  # (kind,rowdict) kind: section/item
def walk_e1(pid):
    for r in children_e1.get(pid,[]):
        if r.get('DelFlag')==1: continue
        if r.get('ZMLX')==1:
            e1_rows.append(('section',r)); walk_e1(r['ID'])
        elif r.get('ZMLX')==8 or r['OrdCode']:
            e1_rows.append(('item',r))
        else:
            walk_e1(r['ID'])
walk_e1(root['ID'])
items=[r for k,r in e1_rows if k=='item']
fb_total=round(calc[root['ID']]['HJ'],2)
ws=wb[s]
# 模板数据区 row5(整个工程)..row33,小计34/合计35;行数超出则在小计前插行并复制样式
need=1+len(e1_rows)
if need>29:
    ws.insert_rows(34,need-29)
    for rr in range(34,34+need-29):
        for cc in range(1,10):
            src=ws.cell(row=6,column=cc); dst=ws.cell(row=rr,column=cc)
            if src.has_style: dst.font=copy.copy(src.font); dst.fill=copy.copy(src.fill); dst.border=copy.copy(src.border); dst.alignment=copy.copy(src.alignment); dst.number_format=src.number_format
    tot_row=34+need-29
else:
    tot_row=34
setv(s,'C5',root['Name']); setv(s,'H5',fb_total)
for i,(kind,r) in enumerate(e1_rows):
    row=6+i; c=calc[r['ID']]
    if kind=='section':
        for col in 'ABDEFGI': setv(s,f'{col}{row}',None)
        setv(s,f'C{row}',r['Name']); setv(s,f'H{row}',round(c['HJ'],2))
    else:
        setv(s,f'A{row}',r['OrdCode']); setv(s,f'B{row}',r['Code']); setv(s,f'C{row}',r['Name'])
        setv(s,f'D{row}',r['XMTZ'].replace('\\n','\n')); setv(s,f'E{row}',r['DW'])
        setv(s,f'F{row}',r['GCL']); setv(s,f'G{row}',round(c['DJ'],2)); setv(s,f'H{row}',round(c['HJ'],2))
setv(s,f'H{tot_row}',fb_total); setv(s,f'H{tot_row+1}',fb_total)

# E.2 措施: TXMJJ 费率文件根(ID1)下 Visible=1 的树,序号按层级编号
s='E.2 措施项目清单计价表'
setv(s,'A2',f'工程名称：{name}'); setv(s,'A38',f'工程名称：{name}')
fee_root=[r for r in xm if r['PID']==0 and r['ID']!=root['ID'] and '计价费率' in r['Name']][0]
children={}
for r in xm: children.setdefault(r['PID'],[]).append(r)
for v in children.values(): v.sort(key=lambda r:r['Sequence'])
flat=[]
def walk(pid,prefix):
    idx=0
    for r in children.get(pid,[]):
        if not r['Visible'] or r.get('DelFlag')==1: continue
        idx+=1; num=f'{prefix}.{idx}' if prefix else str(idx)
        flat.append((num,r)); walk(r['ID'],num)
walk(fee_root['ID'],'')
# 对照分页: 第1页30行(5-34), 第2页从41行
cs_total=round(calc[fee_root['ID']]['HJ'],2) if fee_root['ID'] in calc else round(cost['CS_HJ'],2)
for i,(num,r) in enumerate(flat):
    row=5+i if i<30 else 41+(i-30)
    c=calc.get(r['ID'],{})
    setv(s,f'A{row}',num); setv(s,f'B{row}',r['Code']); setv(s,f'C{row}',r['Name'])
    setv(s,f'D{row}',''); setv(s,f'E{row}',r['DW']); setv(s,f'F{row}',r['GCL'])
    hj=round(c.get('HJ',0),2); dj=round(c.get('DJ',0),2)
    setv(s,f'G{row}',dj if dj else None); setv(s,f'H{row}',hj if hj else None)
setv(s,'H35',cs_total); setv(s,'H74',cs_total)

# E.5 增值税 from TFeeItem A4
s='E.5 增值税计价表'
setv(s,'A2',f'工程名称：{name}')
vat=[r for r in fee if r['Code']=='A4'][0]
setv(s,'B4',vat['Name']); setv(s,'C4',vat['Comment'])
setv(s,'E4',round(vat['CalBase'],2)); setv(s,'F4',vat['Tariff']); setv(s,'G4',round(vat['Fee'],2))
setv(s,'G39',round(vat['Fee'],2))

wb.save(OUT)
print('saved',OUT,'E1 items',len(items),'E2 rows',len(flat))
