package com.kan.thswareviewer;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Inflater;
/**
 * 易达计价 .YQGMG 解析（只读互操作查看用户自己的工程文件）。
 * 格式：文件头 \x0bQDMASTER1.0 + 变体 ZIP 容器：本地条目头 46 字节
 * ('PK3l' + 26 字节混淆字段 + CRC32/压缩长/原始长/文件名长小端 int32)
 * + 文件名 + raw deflate 数据。条目 report/report.dat 为标准 SQLite 报表库，
 * INFOLIST 的 YSMC 字段存 UTF-16LE 工程名。
 */
public class YidaParser {
    public static boolean isYida(byte[] head,int n){
        return n>=12 && head[1]=='Q' && new String(head,1,11,StandardCharsets.ISO_8859_1).startsWith("QDMASTER");
    }
    static int u32(byte[] d,int o){ return (d[o]&0xFF)|((d[o+1]&0xFF)<<8)|((d[o+2]&0xFF)<<16)|((d[o+3]&0xFF)<<24); }
    public static Map<String,byte[]> entries(byte[] data) throws IOException {
        Map<String,byte[]> out=new LinkedHashMap<>();
        for(int s=0;s+46<=data.length;s++){
            if(data[s]!='P'||data[s+1]!='K'||data[s+2]!='3'||data[s+3]!='l') continue;
            int comp=u32(data,s+34), uncomp=u32(data,s+38), nlen=u32(data,s+42);
            if(nlen<=0||nlen>200||s+46+nlen+comp>data.length) continue;
            String name=new String(data,s+46,nlen,StandardCharsets.UTF_8);
            if(comp==0){ out.put(name,new byte[0]); continue; }
            Inflater inf=new Inflater(true);
            inf.setInput(data,s+46+nlen,comp);
            byte[] buf=new byte[uncomp];
            try{ int got=0; while(got<uncomp){ int k=inf.inflate(buf,got,uncomp-got);
                    if(k<=0) break; got+=k; }
                if(got!=uncomp) throw new IOException("条目解压不完整: "+name);
            }catch(java.util.zip.DataFormatException e){ throw new IOException("条目解压失败: "+name); }
            finally{ inf.end(); }
            out.put(name,buf);
        }
        return out;
    }
    public static String projectName(Map<String,byte[]> entries){
        byte[] d=entries.get("INFOLIST"); if(d==null) return "";
        for(int i=0;i+8<d.length;i++){
            if(d[i]=='Y'&&d[i+1]=='S'&&d[i+2]=='M'&&d[i+3]=='C'){
                int llen=u32(d,i+4), vpos=i+8+llen;
                if(vpos+4>d.length) return "";
                int vlen=u32(d,vpos);
                if(vlen<=0||vpos+4+vlen>d.length) return "";
                return new String(d,vpos+4,vlen,StandardCharsets.UTF_16LE);
            }
        }
        return "";
    }
    static String money(double v){ return v==0?"":String.format(Locale.US,"%.2f",v); }
    static String qty3(double v){ // 三位小数四舍五入（半入），与易达导出一致
        return new java.math.BigDecimal(String.valueOf(v))
            .setScale(3,java.math.RoundingMode.HALF_UP).toPlainString(); }
    static Report.Sheet sheet(String name,String[] cols,List<String[]> rows){
        Report.Sheet s=new Report.Sheet(); s.name=name; s.cols=Arrays.asList(cols); s.rows=rows; return s; }
    static String str(Cursor c,int i){ String v=c.isNull(i)?"":c.getString(i); return v==null?"":v; }
    /** 从 report.dat (SQLite) 生成与易达导出一致的 6 张报表。dbFile 为已落盘的 report.dat。 */
    public static List<Report.Sheet> buildReports(File dbFile) throws IOException {
        SQLiteDatabase db=SQLiteDatabase.openDatabase(dbFile.getPath(),null,SQLiteDatabase.OPEN_READONLY);
        try{
            List<Report.Sheet> out=new ArrayList<>();
            List<String[]> rows=new ArrayList<>();
            try(Cursor c=db.rawQuery("select QId,名称,金额 from 汇总分析表",null)){
                while(c.moveToNext()){
                    if("5".equals(str(c,0))) rows.add(new String[]{"","合  计",money(c.getDouble(2))});
                    else rows.add(new String[]{str(c,0),str(c,1),money(c.getDouble(2))});
                } }
            out.add(sheet("工程项目清单汇总表",new String[]{"序号","项目内容","金额(元)"},rows));
            rows=new ArrayList<>(); int seq=0;
            try(Cursor c=db.rawQuery("select 类型,编码,名称,项目特征,单位,工程量,单价,合价 from 分部分项表",null)){
                while(c.moveToNext()){ String typ=str(c,0);
                    if(typ.equals("单位工程")) continue;
                    if(typ.equals("分部")) rows.add(new String[]{"","",str(c,2),"","","","",money(c.getDouble(7))});
                    else if(typ.equals("小计")) rows.add(new String[]{"","","合  计","","","","",money(c.getDouble(7))});
                    else rows.add(new String[]{String.valueOf(++seq),str(c,1),str(c,2).replace("\n",""),
                        str(c,3),str(c,4),str(c,5),money(c.getDouble(6)),money(c.getDouble(7))});
                } }
            out.add(sheet("分部分项工程项目清单计价表",
                new String[]{"序号","项目编码","项目名称","项目特征描述","计量单位","工程量","综合单价","合价"},rows));
            rows=new ArrayList<>(); seq=0; double tot=0;
            try(Cursor c=db.rawQuery("select 编码,名称,工作内容,合价,备注 from 措施项目表",null)){
                while(c.moveToNext()){ tot+=c.getDouble(3);
                    rows.add(new String[]{String.valueOf(++seq),str(c,0),str(c,1),str(c,2),money(c.getDouble(3)),str(c,4)}); } }
            rows.add(new String[]{"","","合  计","",money(tot),""});
            out.add(sheet("措施项目清单计价表",
                new String[]{"序号","项目编码","项目名称","工作内容","价格(元)","备注"},rows));
            rows=new ArrayList<>(); seq=0;
            try(Cursor c=db.rawQuery("select 名称,备注 from 其他项目表 where 序号 is not null",null)){
                while(c.moveToNext()) rows.add(new String[]{String.valueOf(++seq),str(c,0),"","","",str(c,1)}); }
            rows.add(new String[]{"","合  计","","","",""});
            out.add(sheet("其他项目清单计价表",
                new String[]{"序号","项目名称","暂估(暂定)金额(元)","结算(确定)金额(元)","调整金额±(元)","备注"},rows));
            rows=new ArrayList<>(); seq=0;
            try(Cursor c=db.rawQuery("select 名称,取费基础,计算基数,费率,金额 from 规费税金表",null)){
                while(c.moveToNext()) rows.add(new String[]{String.valueOf(++seq),str(c,0),str(c,1),
                    c.isNull(2)?"":String.format(Locale.US,"%.3f",Double.parseDouble(str(c,2))),
                    String.format(Locale.US,"%.2f",c.getDouble(3)),money(c.getDouble(4))}); }
            out.add(sheet("增值税计价表",
                new String[]{"序号","项目名称","计算基础说明","计算基础","税率(%)","金额(元)"},rows));
            rows=new ArrayList<>(); seq=0;
            try(Cursor c=db.rawQuery("select 编码,名称,规格,单位,总数量,除税编制价单价,除税编制价合价 from 设备材料表",null)){
                while(c.moveToNext()) rows.add(new String[]{String.valueOf(++seq),str(c,0),str(c,1),str(c,2),str(c,3),
                    qty3(c.getDouble(4)),money(c.getDouble(5)),money(c.getDouble(6))}); }
            out.add(sheet("主要材料设备价格表",
                new String[]{"序号","材料设备编码","材料设备名称","规格、型号等特殊要求","单位","数量","除税单价(元)","除税合价(元)"},rows));
            return out;
        } finally { db.close(); }
    }
}
