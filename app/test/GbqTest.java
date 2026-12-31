import com.kan.thswareviewer.GbqParser;
import java.nio.file.*;
import java.util.*;
// 桌面测试：GBQ7 头部识别（GUID/打码锁号）+ 防御（太短/非 GBQ7 不崩溃）
// 用法: java -ea GbqTest <sample.GBQ7> [其它格式样本...]
public class GbqTest {
    public static void main(String[] a) throws Exception {
        byte[] d = Files.readAllBytes(Paths.get(a[0]));
        byte[] head = Arrays.copyOf(d, GbqParser.HEADER_LEN);
        System.out.println("isGbq=" + GbqParser.isGbq(head, head.length));
        GbqParser.Info info = GbqParser.parse(head, head.length, d.length);
        System.out.println("valid=" + info.valid + " guid=" + info.guid
            + " maskedLock=" + info.maskedLock + " size=" + GbqParser.fmtSize(info.fileSize));
        assert info.valid && info.guid.matches("\\{[0-9A-Fa-f-]{36}}");
        assert info.maskedLock.matches(".{4}\\*{4}.{3}") : info.maskedLock;
        // 防御：截断到 100 字节 / 空文件 / 随机字节，都应友好报错不抛异常
        GbqParser.Info short100 = GbqParser.parse(Arrays.copyOf(d, 100), 100, 100);
        System.out.println("截断100B valid=" + short100.valid + " problem=" + short100.problem);
        assert !short100.valid && !short100.problem.isEmpty();
        GbqParser.Info empty = GbqParser.parse(new byte[0], 0, 0);
        assert !empty.valid && !empty.problem.isEmpty();
        byte[] rnd = new byte[GbqParser.HEADER_LEN]; new Random(42).nextBytes(rnd);
        GbqParser.Info rand = GbqParser.parse(rnd, rnd.length, 999999);
        System.out.println("随机字节 valid=" + rand.valid + " problem=" + rand.problem);
        assert !rand.valid && !rand.problem.isEmpty() && !GbqParser.isGbq(rnd, rnd.length);
        // 其它格式样本不得误判为 GBQ7
        for (int i = 1; i < a.length; i++) {
            byte[] o = Files.readAllBytes(Paths.get(a[i]));
            boolean g = GbqParser.isGbq(o, Math.min(o.length, GbqParser.HEADER_LEN));
            System.out.println("非GBQ样本 " + Paths.get(a[i]).getFileName() + " isGbq=" + g);
            assert !g;
        }
        System.out.println("GBQ_OK");
    }
}
