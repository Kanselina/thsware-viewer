import com.kan.thswareviewer.QdyParser;
import java.nio.file.*;
import java.util.*;
public class QdyTest {
    public static void main(String[] args) throws Exception {
        byte[] data = Files.readAllBytes(Paths.get(args[0]));
        List<QdyParser.Table> tables = QdyParser.listTables(data);
        System.out.println("表数=" + tables.size());
        for (QdyParser.Table t : tables) {
            List<String[]> rows = QdyParser.loadRows(data, t);
            if (rows.size() != t.rowCount) throw new AssertionError(t.name);
            System.out.println(t.name + " 字段=" + t.cols.size() + " 行=" + rows.size());
            if (t.name.equals("TProjectInfo")) {
                int i = t.cols.indexOf("Name");
                System.out.println("工程名=" + rows.get(0)[i]);
            }
            if (t.name.equals("TXMJJ")) {
                int ni = t.cols.indexOf("Name"), ci = t.cols.indexOf("Code");
                for (String[] r : rows) if (r[ni].contains("停水")) System.out.println("TXMJJ命中: " + r[ni] + " / " + r[ci]);
            }
            if (t.name.equals("TEditLogItem")) System.out.println("TEditLog首行=" + Arrays.toString(rows.get(0)));
        }
        System.out.println("ALL_OK");
    }
}
