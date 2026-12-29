import com.kan.thswareviewer.*; import java.nio.file.*;
public class QdgTest{ public static void main(String[] a)throws Exception{
 byte[] d=Files.readAllBytes(Paths.get(a[0]));
 System.out.println("isQdg="+QdyParser.isQdg(d,64));
 QdyParser.Project p=QdyParser.parseProject(d);
 System.out.println("项目 "+p.name+" 造价 "+p.total+" 子单位 "+p.units.size());
 for(QdyParser.Unit u:p.units){
   System.out.println("== ["+u.entry+"] "+u.name+" total="+u.total+" aqwm="+u.aqwm);
   for(Report.Sheet s:Report.build(u.data,QdyParser.listTables(u.data))){
     String last=s.rows.isEmpty()?"":String.join(" | ",s.rows.get(s.rows.size()-1));
     System.out.println("  "+s.name+" "+s.rows.size()+"行 末行: "+last);
   }
 }
}}
