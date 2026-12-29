import com.kan.thswareviewer.*; import java.nio.file.*; import java.util.*;
public class ReportTest{ public static void main(String[] a)throws Exception{
 byte[] d=Files.readAllBytes(Paths.get(a[0]));
 for(Report.Sheet s:Report.build(d,QdyParser.listTables(d))){
   System.out.println("== "+s.name+" "+s.rows.size()+"行");
   for(String[] r:s.rows) System.out.println(String.join(" | ",r));
 }}}
