import com.kan.thswareviewer.PdfExport;
import java.util.*;
public class PdfTest {
    public static void main(String[] a){
        assert PdfExport.landscape(9)&&!PdfExport.landscape(4);
        List<String> cols=Arrays.asList("序号","项目编码","项目名称","项目特征描述","计量单位","工程量","综合单价(元)","合价(元)","其中:材料暂估合价(元)");
        float[] w=PdfExport.colWidths(cols,778f); float sum=0; for(float x:w) sum+=x;
        System.out.println("widths="+Arrays.toString(w)+" sum="+sum);
        assert Math.abs(sum-778)<0.1 && w[3]>w[2] && w[2]>w[0];
        assert PdfExport.rowKind(new String[]{"","","拆除部分","","","","5791.16"})==1;
        assert PdfExport.rowKind(new String[]{"","","合计","","","","172971.64"})==2;
        assert PdfExport.rowKind(new String[]{"1","041001001001","地毯拆除","(1)拆除","m2","80.33","8.34","669.95"})==0;
        assert PdfExport.isNumeric("172971.64")&&!PdfExport.isNumeric("m2");
        assert PdfExport.safeFileName("a/b:c").equals("a_b_c");
        System.out.println("PDF_LOGIC_OK");
    }
}
