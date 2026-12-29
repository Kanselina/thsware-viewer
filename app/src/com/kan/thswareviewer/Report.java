package com.kan.thswareviewer;
import java.io.*;
import java.util.*;
/** 预算书成品报表视图：从 Qdy 内部表生成 6 张报表(封面/D.1/D.2/E.1/E.2/E.5)。 */
public class Report {
    public static class Sheet { public String name; public List<String> cols; public List<String[]> rows; }
    static Map<String,List<Map<String,String>>> load(byte[] data,List<QdyParser.Table> tables) throws IOException {
        Map<String,List<Map<String,String>>> m=new HashMap<>();
        for(QdyParser.Table t:tables){
            if(!Arrays.asList("TProjectInfo","TFeeItem","TXMJJ","TCalculateInfo","TUnitProjectCostInfomation").contains(t.name)) continue;
            List<Map<String,String>> rows=new ArrayList<>();
            for(String[] r:QdyParser.loadRows(data,t)){ Map<String,String> d=new HashMap<>();
                for(int i=0;i<t.cols.size();i++) d.put(t.cols.get(i),r[i]); rows.add(d); }
            m.put(t.name,rows);
        } return m;
    }
    static double num(Map<String,String> d,String k){ try{return Double.parseDouble(d.getOrDefault(k,"0"));}catch(Exception e){return 0;} }
    static String money(double v){ return v==0?"":String.format(Locale.US,"%.2f",v); }
    static String qty(double v){ return v==0?"":String.format(Locale.US,"%.2f",v); }
    public static List<Sheet> build(byte[] data,List<QdyParser.Table> tables) throws IOException {
        Map<String,List<Map<String,String>>> m=load(data,tables);
        Map<String,String> proj=m.get("TProjectInfo").get(0);
        String name=proj.getOrDefault("Name",""); double total=num(proj,"MoneyTotal");
        Map<String,Map<String,String>> calc=new HashMap<>();
        for(Map<String,String> r:m.get("TCalculateInfo")) calc.put(r.get("OWNERID"),r);
        List<Map<String,String>> xm=m.get("TXMJJ");
        Map<String,Map<String,String>> byId=new HashMap<>(); for(Map<String,String> r:xm) byId.put(r.get("ID"),r);
        Map<String,String> cost=m.get("TUnitProjectCostInfomation").get(0);
        double aqwm=num(cost,"AQWMSGF");
        List<Sheet> out=new ArrayList<>();
        // 封面
        Sheet s=new Sheet(); s.name="封面"; s.cols=Arrays.asList("项目","内容"); s.rows=new ArrayList<>();
        s.rows.add(new String[]{"工程名称",name});
        s.rows.add(new String[]{"建设单位",proj.getOrDefault("JSName","")});
        s.rows.add(new String[]{"编制单位",proj.getOrDefault("BDName","")});
        s.rows.add(new String[]{"造价(元)",money(total)});
        s.rows.add(new String[]{"其中安全文明施工费(元)",money(aqwm)});
        out.add(s);
        // D.1
        s=new Sheet(); s.name="D.1 工程项目最高投标限价汇总表"; s.cols=Arrays.asList("序号","汇总内容","金额(元)","其中:安全文明施工费(元)","暂估价(元)","暂列金额(元)"); s.rows=new ArrayList<>();
        s.rows.add(new String[]{"1",name,money(total),money(aqwm),"",""});
        s.rows.add(new String[]{"","合计",money(total),money(aqwm),"",""});
        out.add(s);
        // D.2（分部分项下展开分部明细，与斯维尔导出一致）
        s=new Sheet(); s.name="D.2 单位工程最高投标限价汇总表"; s.cols=Arrays.asList("序号","汇总内容","金额(元)","其中:材料暂估价(元)"); s.rows=new ArrayList<>();
        Map<String,String> root0=null; for(Map<String,String> r:xm) if("整个工程".equals(r.get("Name"))) root0=r;
        Map<String,List<Map<String,String>>> d2children=new HashMap<>();
        for(Map<String,String> r:xm) d2children.computeIfAbsent(r.get("PID"),k->new ArrayList<>()).add(r);
        for(List<Map<String,String>> v:d2children.values()) v.sort(Comparator.comparingDouble(r->num(r,"Sequence")));
        for(Map<String,String> r:m.get("TFeeItem")){
            String code=r.getOrDefault("Code",""),ord=r.getOrDefault("OrderCode","");
            if(ord.isEmpty()||code.equals("VZ_ZZJ")||code.startsWith("GQ")||code.equals("XS")) continue;
            s.rows.add(new String[]{ord,r.getOrDefault("Name",""),money(num(r,"Fee")),""});
            if("1".equals(ord)&&root0!=null){ // 分部分项工程 -> 分部行
                int idx=0;
                for(Map<String,String> c:d2children.getOrDefault(root0.get("ID"),Collections.emptyList())){
                    if(deleted(c)||!"1".equals(c.getOrDefault("ZMLX",""))) continue;
                    idx++;
                    Map<String,String> cc=calc.getOrDefault(c.get("ID"),Collections.emptyMap());
                    s.rows.add(new String[]{"1."+idx,c.get("Name"),money(num(cc,"HJ")),""});
                }
            }
        }
        s.rows.add(new String[]{"","合计",money(total),""});
        out.add(s);
        // E.1
        Map<String,String> root=null; for(Map<String,String> r:xm) if("整个工程".equals(r.get("Name"))) root=r;
        s=new Sheet(); s.name="E.1 分部分项工程项目清单计价表";
        s.cols=Arrays.asList("序号","项目编码","项目名称","项目特征描述","计量单位","工程量","综合单价(元)","合价(元)","其中:材料暂估合价(元)"); s.rows=new ArrayList<>();
        double fb=root!=null&&calc.containsKey(root.get("ID"))?num(calc.get(root.get("ID")),"HJ"):0;
        s.rows.add(new String[]{"","",root!=null?root.get("Name"):"整个工程","","","","",money(fb),""});
        // 清单可能直接挂在整个工程下,也可能挂在分部节点(ZMLX=1,如拆除部分/装饰部分)下,递归遍历
        Map<String,List<Map<String,String>>> xmChildren=new HashMap<>();
        for(Map<String,String> r:xm) xmChildren.computeIfAbsent(r.get("PID"),k->new ArrayList<>()).add(r);
        for(List<Map<String,String>> v:xmChildren.values()) v.sort(Comparator.comparingDouble(r->num(r,"Sequence")));
        if(root!=null) walkE1(root.get("ID"),xmChildren,calc,s.rows);
        s.rows.add(new String[]{"","","本页小计","","","","",money(fb),""});
        s.rows.add(new String[]{"","","合计","","","","",money(fb),""});
        out.add(s);
        // E.2
        Map<String,String> feeRoot=null;
        for(Map<String,String> r:xm) if("0".equals(r.get("PID"))&&r.getOrDefault("Name","").contains("计价费率")) feeRoot=r;
        s=new Sheet(); s.name="E.2 措施项目清单计价表";
        s.cols=Arrays.asList("序号","项目编码","项目名称","工作内容","计量单位","工程量","综合单价(元)","合价(元)"); s.rows=new ArrayList<>();
        Map<String,List<Map<String,String>>> children=new HashMap<>();
        for(Map<String,String> r:xm) children.computeIfAbsent(r.get("PID"),k->new ArrayList<>()).add(r);
        for(List<Map<String,String>> v:children.values()) v.sort(Comparator.comparingDouble(r->num(r,"Sequence")));
        if(feeRoot!=null) walk(feeRoot.get("ID"),"",children,calc,s.rows);
        double cs=num(cost,"CS_HJ");
        s.rows.add(new String[]{"","","合计","","","","",money(cs)});
        out.add(s);
        // E.5
        s=new Sheet(); s.name="E.5 增值税计价表";
        s.cols=Arrays.asList("序号","项目名称","计算基础说明","计算基础(元)","税率(%)","金额(元)"); s.rows=new ArrayList<>();
        for(Map<String,String> r:m.get("TFeeItem")) if("A4".equals(r.get("Code"))){
            s.rows.add(new String[]{"1",r.get("Name"),r.getOrDefault("Comment",""),money(num(r,"CalBase")),qty(num(r,"Tariff")),money(num(r,"Fee"))});
            s.rows.add(new String[]{"","合计","","","",money(num(r,"Fee"))});
        }
        out.add(s);
        // E.10 总承包服务费（有金额时才出表，与斯维尔导出一致）
        Map<String,String> zcb=null;
        for(Map<String,String> r:xm) if("0".equals(r.get("PID"))&&"总承包服务费".equals(r.get("Name"))) zcb=r;
        if(zcb!=null&&num(calc.getOrDefault(zcb.get("ID"),Collections.emptyMap()),"HJ")>0){
            s=new Sheet(); s.name="E.10 总承包服务费计价表";
            s.cols=Arrays.asList("序号","项目名称","计算基础(元)","费率(%)","金额(元)","备注"); s.rows=new ArrayList<>();
            walkE10(zcb.get("ID"),"1",children,calc,s.rows,true);
            s.rows.add(new String[]{"","合计","","",money(num(calc.get(zcb.get("ID")),"HJ")),""});
            out.add(s);
        }
        return out;
    }
    static void walkE10(String pid,String num,Map<String,List<Map<String,String>>> children,
                        Map<String,Map<String,String>> calc,List<String[]> rows,boolean self){
        // self=true 时 pid 本身是总承包服务费根行
        List<Map<String,String>> level;
        if(self){
            Map<String,String> root=null;
            for(List<Map<String,String>> v:children.values()) for(Map<String,String> r:v) if(pid.equals(r.get("ID"))) root=r;
            // 根行不在 children 值里（PID=0 的在 key "0" 下），上面能找到
            if(root!=null){
                Map<String,String> c=calc.getOrDefault(pid,Collections.emptyMap());
                rows.add(new String[]{num,root.get("Name"),"","",money(num(c,"HJ")),""});
            }
        }
        int idx=0;
        for(Map<String,String> r:children.getOrDefault(pid,Collections.emptyList())){
            if(deleted(r)) continue;
            String vis=r.getOrDefault("Visible","1"); if(!("1".equals(vis)||"是".equals(vis))) continue;
            idx++; String n=num+"."+idx;
            Map<String,String> c=calc.getOrDefault(r.get("ID"),Collections.emptyMap());
            double base=num(r,"CalBase"), tariff=num(r,"Tariff");
            rows.add(new String[]{n,r.get("Name"),base>0?money(base):"",
                tariff>0&&tariff!=100?qty(tariff):"",money(num(c,"HJ")),
                remark(r)});
            walkE10(r.get("ID"),n,children,calc,rows,false);
        }
    }
    static String remark(Map<String,String> r){ String v=r.getOrDefault("GCLBDSRpt","");
        return v.matches("[0-9.]+")?"":v; }
    static boolean deleted(Map<String,String> r){ String v=r.getOrDefault("DelFlag",""); return "1".equals(v)||"是".equals(v); }
    static void walkE1(String pid,Map<String,List<Map<String,String>>> children,
                     Map<String,Map<String,String>> calc,List<String[]> rows){
        for(Map<String,String> r:children.getOrDefault(pid,Collections.emptyList())){
            if(deleted(r)) continue; // 已删除节点不计入
            String zmlx=r.getOrDefault("ZMLX","");
            Map<String,String> c=calc.getOrDefault(r.get("ID"),Collections.emptyMap());
            if("1".equals(zmlx)){ // 分部/章节节点
                rows.add(new String[]{"","",r.get("Name"),"","","","",money(num(c,"HJ")),""});
                walkE1(r.get("ID"),children,calc,rows);
            }else if("8".equals(zmlx)||!r.getOrDefault("OrdCode","").isEmpty()){ // 清单项,不再下钻定额子目
                rows.add(new String[]{r.get("OrdCode"),r.get("Code"),r.get("Name"),
                    r.getOrDefault("XMTZ","").replace("\\n","\n"),r.get("DW"),qty(num(r,"GCL")),
                    money(num(c,"DJ")),money(num(c,"HJ")),""});
            }else{ // 未知中间节点:继续下钻找清单
                walkE1(r.get("ID"),children,calc,rows);
            }
        }
    }
    static void walk(String pid,String prefix,Map<String,List<Map<String,String>>> children,
                     Map<String,Map<String,String>> calc,List<String[]> rows){
        int idx=0;
        for(Map<String,String> r:children.getOrDefault(pid,Collections.emptyList())){
            if(deleted(r)) continue;
            String vis=r.getOrDefault("Visible","1"); if(!("1".equals(vis)||"是".equals(vis))) continue;
            idx++; String num=prefix.isEmpty()?String.valueOf(idx):prefix+"."+idx;
            Map<String,String> c=calc.getOrDefault(r.get("ID"),Collections.emptyMap());
            rows.add(new String[]{num,r.get("Code"),r.get("Name"),"",r.get("DW"),qty(num(r,"GCL")),
                money(num(c,"DJ")),money(num(c,"HJ"))});
            walk(r.get("ID"),num,children,calc,rows);
        }
    }
}
