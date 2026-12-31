import com.kan.thswareviewer.YidaParser;
import java.nio.file.*;
import java.util.*;
// 桌面测试：容器条目解压 + 工程名（SQLite 报表生成需安卓环境，逻辑与 python/yqgmg_parser.py 一致）
public class YidaTest {
    public static void main(String[] a) throws Exception {
        byte[] d = Files.readAllBytes(Paths.get(a[0]));
        System.out.println("isYida=" + YidaParser.isYida(d, 64));
        Map<String, byte[]> e = YidaParser.entries(d);
        System.out.println("条目=" + e.size() + " 工程名=" + YidaParser.projectName(e));
        byte[] r = e.get("report/report.dat");
        System.out.println("report.dat=" + (r == null ? 0 : r.length) + " 头="
            + new String(r, 0, 15, "ISO-8859-1"));
        assert e.size() >= 20 && r != null && r.length > 100000;
        System.out.println("YIDA_OK");
    }
}
