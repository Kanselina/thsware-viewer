package com.kan.thswareviewer;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import java.io.*;
import java.util.*;

/** 当前表导出 PDF：A4，列多横向、列少纵向；表头每页重复；长表自动分页。 */
public class PdfExport {
    // 纯逻辑（桌面可测）
    public static boolean landscape(int colCount){ return colCount>4; }
    public static double colWeight(String col){
        if(col==null) return 1.2;
        if(col.contains("特征")||col.contains("描述")||col.contains("工作内容")) return 3.4;
        if(col.contains("编码")) return 1.35;
        if(col.contains("名称")||col.contains("汇总内容")||col.contains("项目")) return 2.0;
        if(col.contains("序号")) return 0.62;
        if(col.contains("单位")) return 0.75;
        if(col.contains("工程量")||col.contains("单价")||col.contains("合价")||col.contains("金额")||col.contains("暂估")||col.contains("暂列")) return 1.05;
        if(col.contains("备注")) return 1.4;
        return 1.2;
    }
    public static float[] colWidths(List<String> cols,float avail){
        double sum=0; double[] w=new double[cols.size()];
        for(int i=0;i<cols.size();i++){ w[i]=colWeight(cols.get(i)); sum+=w[i]; }
        float[] out=new float[cols.size()];
        for(int i=0;i<cols.size();i++) out[i]=(float)(avail*w[i]/sum);
        return out;
    }
    /** 0 普通 1 分部 2 合计/小计/整个工程 */
    public static int rowKind(String[] cells){
        String joined=String.join(" ",cells);
        if(joined.contains("合计")||joined.contains("小计")||joined.contains("整个工程")) return 2;
        if(cells.length>2&&(cells[1]==null||cells[1].trim().isEmpty())
            &&cells[2]!=null&&!cells[2].trim().isEmpty()
            &&(cells.length<6||cells[5]==null||cells[5].trim().isEmpty())) return 1;
        return 0;
    }
    public static boolean isNumeric(String c){
        return c!=null&&c.trim().matches("-?[0-9][0-9,]*\\.?[0-9]*");
    }
    public static String safeFileName(String s){
        String t=s==null?"报表":s.replaceAll("[\\\\/:*?\"<>|]","_").trim();
        return t.isEmpty()?"报表":t;
    }

    static final int C_PRIMARY=0xFF1565C0,C_ZEBRA=0xFFEFF4F9,C_EMPH=0xFFFBF0DD,
        C_TOTAL=0xFFE1EDF8,C_DIVIDER=0xFFD3DEE8,C_TEXT=0xFF1A2733,C_MUTED=0xFF5B6B78;
    static final float MARGIN=32f, FONT=8.5f, LINE=11.5f, PADX=4f, PADY=3f;

    static List<String> wrap(String text,Paint p,float maxW){
        List<String> lines=new ArrayList<>();
        if(text==null||text.isEmpty()){ lines.add(""); return lines; }
        for(String para:text.split("\n",-1)){
            if(para.isEmpty()){ lines.add(""); continue; }
            int start=0;
            while(start<para.length()){
                int n=p.breakText(para,start,para.length(),true,maxW,null);
                if(n<=0) n=1;
                lines.add(para.substring(start,start+n));
                start+=n;
            }
        }
        return lines;
    }

    public static void write(OutputStream out,String docTitle,String tableName,
                             List<String> cols,List<String[]> rows) throws IOException {
        boolean land=landscape(cols.size());
        int pageW=land?842:595, pageH=land?595:842; // A4 pt
        float avail=pageW-MARGIN*2;
        float[] widths=colWidths(cols,avail);
        Paint text=new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(C_TEXT); text.setTextSize(FONT);
        text.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.NORMAL));
        Paint bold=new Paint(text); bold.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
        Paint headPaint=new Paint(bold); headPaint.setColor(0xFFFFFFFF);
        Paint fill=new Paint(); Paint linePaint=new Paint();
        linePaint.setColor(C_DIVIDER); linePaint.setStrokeWidth(0.6f);

        // 预排版：每行折行结果与高度
        List<List<List<String>>> wrapped=new ArrayList<>();
        List<Float> heights=new ArrayList<>();
        for(String[] r:rows){
            List<List<String>> cells=new ArrayList<>(); int maxLines=1;
            for(int i=0;i<cols.size();i++){
                String v=i<r.length&&r[i]!=null?r[i]:"";
                List<String> ls=wrap(v,text,widths[i]-PADX*2);
                cells.add(ls); maxLines=Math.max(maxLines,ls.size());
            }
            wrapped.add(cells); heights.add(maxLines*LINE+PADY*2);
        }
        List<List<String>> headCells=new ArrayList<>(); int headLines=1;
        for(int i=0;i<cols.size();i++){
            List<String> ls=wrap(cols.get(i),headPaint,widths[i]-PADX*2);
            headCells.add(ls); headLines=Math.max(headLines,ls.size());
        }
        float headH=headLines*LINE+PADY*2;

        String title=(docTitle==null||docTitle.isEmpty()?"":docTitle+"  ")+tableName;
        PdfDocument doc=new PdfDocument();
        int pageNo=0, idx=0;
        while(idx<rows.size()||pageNo==0){
            pageNo++;
            PdfDocument.Page page=doc.startPage(
                new PdfDocument.PageInfo.Builder(pageW,pageH,pageNo).create());
            Canvas cv=page.getCanvas();
            float y=MARGIN;
            // 标题
            Paint tp=new Paint(bold); tp.setTextSize(14); tp.setTextAlign(Paint.Align.CENTER);
            cv.drawText(title,pageW/2f,y+14,tp); y+=26;
            // 表头
            fill.setColor(C_PRIMARY); cv.drawRect(MARGIN,y,MARGIN+avail,y+headH,fill);
            float x=MARGIN;
            for(int i=0;i<cols.size();i++){
                float ly=y+PADY+FONT;
                for(String ln:headCells.get(i)){ cv.drawText(ln,x+PADX,ly,headPaint); ly+=LINE; }
                x+=widths[i];
            }
            y+=headH;
            float bottom=pageH-MARGIN-16;
            while(idx<rows.size()){
                float h=heights.get(idx);
                if(y+h>bottom&&y>MARGIN+26+headH) break; // 本页放不下，换页（单行超高也硬放）
                int kind=rowKind(rows.get(idx));
                int bg=kind==2?C_TOTAL:kind==1?C_EMPH:(idx%2==0?0xFFFFFFFF:C_ZEBRA);
                fill.setColor(bg); cv.drawRect(MARGIN,y,MARGIN+avail,y+h,fill);
                Paint rp=kind>0?bold:text;
                x=MARGIN;
                for(int i=0;i<cols.size();i++){
                    List<String> ls=wrapped.get(idx).get(i);
                    String raw=i<rows.get(idx).length?rows.get(idx)[i]:"";
                    float ly=y+PADY+FONT;
                    for(String ln:ls){
                        if(isNumeric(raw)&&ls.size()==1){
                            float w=rp.measureText(ln);
                            cv.drawText(ln,x+widths[i]-PADX-w,ly,rp);
                        }else cv.drawText(ln,x+PADX,ly,rp);
                        ly+=LINE;
                    }
                    x+=widths[i];
                }
                y+=h;
                cv.drawLine(MARGIN,y,MARGIN+avail,y,linePaint);
                idx++;
            }
            // 页脚页码
            Paint fp=new Paint(text); fp.setColor(C_MUTED); fp.setTextSize(8);
            fp.setTextAlign(Paint.Align.CENTER);
            cv.drawText("第 "+pageNo+" 页",pageW/2f,pageH-MARGIN+4,fp);
            doc.finishPage(page);
            if(idx>=rows.size()) break;
        }
        doc.writeTo(out);
        doc.close();
    }
}
