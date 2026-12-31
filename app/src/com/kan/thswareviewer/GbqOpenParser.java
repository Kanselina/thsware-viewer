package com.kan.thswareviewer;
import java.io.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
/**
 * 未加密广联达 GBQ7（GCCP7）解析：ZIP 容器 + Overview.ini 明文 Encrypt=0。
 * 强加密版（XOR 头+密文）不走这里，仍由 GbqParser 指引页处理，本类不碰密文。
 *
 * 结构（样本 -20260617.GBQ7，7.5000.5.6 SP10 广东地区逆向，详见
 * python/gbq7_open_parser.py 参考实现与解析报告）：
 *   GSP = "GSPModel File"，内含 base64 加密模型字段（不解）与大量 _DATA_ 块
 *   （46 字节头+zlib 流），解压后为 _DATA_STREAM_ 表块（47 字节头+行记录）。
 *   字段编码：09=null；00+int32=整数；00+int32 字符数+UTF-16LE=字符串；
 *   00+double=双精度；08+double=金额。
 *   单位工程文件无明文 schema，按内容锚点识别分部树/定额子目/措施/人材机表，
 *   金额以文件内部总额自洽校验。清单层完整行表不在明文块中（疑在加密字段），
 *   只能给出清单特征与分部/清单节点金额，不编造清单行。
 */
public class GbqOpenParser {
    public static class Result {
        public String project = "", upper = "";
        public double total;
        public List<Report.Sheet> sheets = new ArrayList<>();
    }
    static class SF { int pos; String s; SF(int p, String v) { pos = p; s = v; } }
    static class Block {
        byte[] d; int rows; List<SF> sf; List<double[]> dbl8; // [pos,value]
    }
    static class Unit {
        String name, entry; Double total;
        List<String[]> tree = new ArrayList<>();      // name,path,amount
        List<String[]> items = new ArrayList<>();     // code,name,unit,qty,price,amount
        List<String[]> resources = new ArrayList<>(); // code,name,spec,unit,price
    }

    public static boolean isZip(byte[] head, int n) {
        return head != null && n >= 4 && head[0] == 'P' && head[1] == 'K'
            && head[2] == 3 && head[3] == 4;
    }
    /** 是否未加密 GBQ7：ZIP 内有 Overview.ini 与 GSPFiles/*.GSP。 */
    public static boolean isOpenGbq(File f) {
        try (ZipFile z = new ZipFile(f)) {
            boolean overview = false, gsp = false;
            Enumeration<? extends ZipEntry> e = z.entries();
            while (e.hasMoreElements()) {
                String n = e.nextElement().getName();
                if (n.equals("Overview.ini")) overview = true;
                if (n.contains("GSPFiles/") && n.toUpperCase().endsWith(".GSP")) gsp = true;
            }
            return overview && gsp;
        } catch (Exception ex) { return false; }
    }

    // ---------- 基础扫描 ----------
    static List<Block> streams(byte[] data) {
        List<Block> out = new ArrayList<>();
        for (int i = 0; i + 2 < data.length; i++) {
            if ((data[i] & 0xFF) != 0x78) continue;
            int b2 = data[i + 1] & 0xFF;
            if (b2 != 0x01 && b2 != 0x5E && b2 != 0x9C && b2 != 0xDA) continue;
            byte[] dec = inflate(data, i);
            if (dec != null && dec.length >= 47) {
                Block b = new Block(); b.d = dec; b.rows = rowsOf(dec);
                out.add(b);
            }
        }
        return out;
    }
    static byte[] inflate(byte[] data, int off) {
        Inflater inf = new Inflater();
        try {
            inf.setInput(data, off, data.length - off);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) break;
                bos.write(buf, 0, n);
                if (bos.size() > 16 * 1024 * 1024) return null;
            }
            return bos.size() >= 47 ? bos.toByteArray() : null;
        } catch (Exception e) { return null; }
        finally { inf.end(); }
    }
    static int rowsOf(byte[] b) {
        if (b.length < 47) return -1;
        String tag = "_DATA_STREAM_";
        for (int i = 0; i < tag.length(); i++)
            if (b[20 + i * 2] != (byte) tag.charAt(i) || b[21 + i * 2] != 0) return -1;
        return le32(b, 12);
    }
    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)
             | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
    static boolean isText(char[] cs) {
        if (cs.length == 1) {
            int o = cs[0];
            return (o >= 0x21 && o <= 0x7E) || (o >= 0x4E00 && o <= 0x9FFF);
        }
        for (char c : cs) {
            int o = c;
            if (o < 0x20 && c != '\r' && c != '\n' && c != '\t') return false;
            if ((o >= 0xE000 && o <= 0xF8FF) || (o >= 0xD800 && o <= 0xDFFF) || o >= 0xFFF0)
                return false;
        }
        return cs.length > 0;
    }
    static List<SF> stringFields(Block b) {
        if (b.sf != null) return b.sf;
        List<SF> out = new ArrayList<>();
        byte[] d = b.d; int n = d.length, i = 47;
        while (i + 5 <= n) {
            if (d[i] == 0) {
                int ln = le32(d, i + 1);
                if (ln >= 1 && ln <= 4000 && i + 5 + ln * 2 <= n) {
                    char[] cs = new char[ln];
                    for (int k = 0; k < ln; k++)
                        cs[k] = (char) ((d[i + 5 + k * 2] & 0xFF)
                              | ((d[i + 6 + k * 2] & 0xFF) << 8));
                    int end = i + 5 + ln * 2;
                    int nxt = end < n ? d[end] : 0;
                    if (isText(cs) && (nxt == 0 || nxt == 8 || nxt == 9)) {
                        out.add(new SF(i, new String(cs)));
                        i = end; continue;
                    }
                }
            }
            i++;
        }
        b.sf = out; return out;
    }
    static List<double[]> dbl8Fields(Block b) {
        if (b.dbl8 != null) return b.dbl8;
        List<double[]> out = new ArrayList<>();
        byte[] d = b.d; int n = d.length, i = 47;
        while (i + 9 <= n) {
            if (d[i] == 8) {
                long bits = 0;
                for (int k = 7; k >= 0; k--) bits = (bits << 8) | (d[i + 1 + k] & 0xFFL);
                double v = Double.longBitsToDouble(bits);
                if (!Double.isNaN(v) && Math.abs(v) < 1e12
                        && (v == 0 || Math.abs(v) > 1e-9)
                        && Math.abs(v * 100 - Math.round(v * 100)) < 1e-6) {
                    out.add(new double[]{i, v});
                    i += 9; continue;
                }
            }
            i++;
        }
        b.dbl8 = out; return out;
    }
    static Double firstDbl8After(Block b, int pos) {
        for (double[] p : dbl8Fields(b)) if (p[0] > pos) return p[1];
        return null;
    }

    // ---------- 各表提取 ----------
    static final Pattern HASH32 = Pattern.compile("[0-9a-fA-F]{32}");
    static final Pattern PATH = Pattern.compile("0(\\\\\\d+)+");
    static List<String[]> titleTree(List<Block> blocks) {
        Block best = null;
        for (Block b : blocks) {
            if (b.rows <= 0) continue;
            for (SF f : stringFields(b))
                if (f.s.equals("整个项目")) {
                    if (best == null || b.rows > best.rows) best = b;
                    break;
                }
        }
        List<String[]> out = new ArrayList<>();
        if (best == null) return out;
        List<SF> sf = stringFields(best);
        for (int idx = 0; idx < sf.size(); idx++) {
            String s = sf.get(idx).s;
            if (s.length() < 2 || HASH32.matcher(s).matches()
                    || PATH.matcher(s).matches() || s.equals("0")) continue;
            String path = "";
            if (idx + 1 < sf.size() && PATH.matcher(sf.get(idx + 1).s).matches())
                path = sf.get(idx + 1).s;
            Double amt = firstDbl8After(best, sf.get(idx).pos);
            out.add(new String[]{s, path, amt == null ? "" : money(amt)});
        }
        return out;
    }

    static final Pattern UNIT_HINT = Pattern.compile(
        "(m2|m3|100m|10m|台班|平方米|立方米|系统|个|套|台|项|kg|株|丛|樘|根|条|扇|块|组|点|户|间|处|座|km|^m$|^t$|m单线)");
    static boolean isUnit(String s) {
        return s.length() <= 16 && UNIT_HINT.matcher(s).find()
            && !s.matches("[\\d.]+");
    }
    static boolean isQty(String s) {
        return s.matches("-?[\\d.]+") || s.contains("QDL");
    }
    static List<String[]> quotaItems(Block b) {
        List<SF> sf = stringFields(b);
        List<Object[]> raw = new ArrayList<>(); // pos,code,name,unit,qty
        int i = 0;
        while (i < sf.size()) {
            if (i + 5 < sf.size()) {
                String[] s = new String[6];
                for (int k = 0; k < 6; k++) s[k] = sf.get(i + k).s;
                if (isUnit(s[4]) && isQty(s[5]) && s[0].length() >= 3
                        && (s[1].equals(s[0]) || s[1].startsWith(s[0]))
                        && (s[2].equals(s[3]) || s[2].startsWith(s[3]) || s[2].contains(s[3]))) {
                    raw.add(new Object[]{sf.get(i).pos, s[0], s[3], s[4], s[5]});
                    i += 6; continue;
                }
            }
            if (i + 4 < sf.size()) {
                String[] s = new String[5];
                for (int k = 0; k < 5; k++) s[k] = sf.get(i + k).s;
                if (s[1].equals(s[2]) && isUnit(s[3]) && isQty(s[4]) && s[0].length() >= 2) {
                    raw.add(new Object[]{sf.get(i).pos, s[0], s[1], s[3], s[4]});
                    i += 5; continue;
                }
            }
            if (i + 3 < sf.size() && sf.get(i).s.matches("\\d{9}")
                    && isUnit(sf.get(i + 2).s)) {
                raw.add(new Object[]{sf.get(i).pos, sf.get(i).s, sf.get(i + 1).s,
                                     sf.get(i + 2).s, sf.get(i + 3).s});
                i += 4; continue;
            }
            i++;
        }
        List<double[]> amounts = dbl8Fields(b);
        List<String[]> out = new ArrayList<>();
        for (int j = 0; j < raw.size(); j++) {
            int pos = (Integer) raw.get(j)[0];
            int end = j + 1 < raw.size() ? (Integer) raw.get(j + 1)[0] - 68 : b.d.length;
            List<Double> vals = new ArrayList<>();
            for (double[] p : amounts) if (p[0] >= pos - 68 && p[0] < end) vals.add(p[1]);
            String price = vals.isEmpty() ? "" : money(vals.get(0));
            String amount = vals.size() > 1 ? money(vals.get(1))
                          : (vals.isEmpty() ? "" : money(0));
            out.add(new String[]{(String) raw.get(j)[1], (String) raw.get(j)[2],
                                 (String) raw.get(j)[3], (String) raw.get(j)[4],
                                 price, amount});
        }
        return out;
    }
    static List<String[]> quotaTable(List<Block> blocks) {
        List<String[]> best = new ArrayList<>();
        for (Block b : blocks) {
            if (b.rows <= 0) continue;
            List<String[]> items = quotaItems(b);
            if (items.size() > best.size()) best = items;
        }
        return best;
    }

    static List<String[]> measureItems(List<Block> blocks) { // code,name,note,amount
        List<String[]> best = new ArrayList<>(); double bestSum = -1;
        for (Block b : blocks) {
            List<SF> sf = stringFields(b);
            List<String[]> items = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int idx = 0; idx + 1 < sf.size(); idx++) {
                String code = sf.get(idx).s;
                if (!code.matches("\\d{12}") || seen.contains(code)) continue;
                String name = sf.get(idx + 1).s;
                if (name.length() > 30 || name.matches("\\d+")) continue;
                Double amt = firstDbl8After(b, sf.get(idx).pos);
                if (amt == null) continue;
                String note = "";
                if (idx + 2 < sf.size() && sf.get(idx + 2).s.length() > 10
                        && !sf.get(idx + 2).s.startsWith("_"))
                    note = sf.get(idx + 2).s;
                seen.add(code);
                items.add(new String[]{code, name, note, money(amt)});
            }
            double sum = 0;
            for (String[] it : items) sum += num(it[3]);
            if (sum > bestSum) { bestSum = sum; best = items; }
        }
        return best;
    }

    static Map<String, Double> projCost(List<Block> bidBlocks) {
        for (Block b : bidBlocks)
            for (SF f : stringFields(b)) {
                String s = f.s;
                if (!s.contains("1200=") || !s.contains(";")) continue;
                Map<String, Double> d = new HashMap<>();
                for (String part : s.split(";")) {
                    int eq = part.indexOf('=');
                    if (eq > 0) try {
                        d.put(part.substring(0, eq).trim(),
                              Double.parseDouble(part.substring(eq + 1)));
                    } catch (Exception ignored) {}
                }
                if (d.containsKey("903") && d.containsKey("1200")) return d;
            }
        return new HashMap<>();
    }
    static List<String[]> specItems(List<Block> blocks) { // code,spec,unit
        List<String[]> out = new ArrayList<>();
        for (Block b : blocks) {
            List<SF> sf = stringFields(b);
            int i = 0;
            while (i + 3 < sf.size()) {
                if (sf.get(i).s.matches("\\d{12}")
                        && (sf.get(i + 3).s.equals("FBFX") || sf.get(i + 3).s.equals("CSXM"))) {
                    String path = sf.get(i + 2).s;
                    out.add(new String[]{sf.get(i).s, sf.get(i + 1).s,
                        path.substring(path.lastIndexOf('/') + 1)});
                    i += 4;
                } else i++;
            }
        }
        return out;
    }
    static List<String[]> resourceItems(List<Block> blocks) {
        List<String[]> best = new ArrayList<>();
        for (Block b : blocks) {
            List<SF> sf = stringFields(b);
            List<String[]> items = new ArrayList<>();
            for (int idx = 0; idx + 2 < sf.size(); idx++) {
                String code = sf.get(idx).s;
                if (!code.matches("\\d{8,9}")) continue;
                String name = sf.get(idx + 1).s;
                String spec = "", unit = sf.get(idx + 2).s;
                int upos = sf.get(idx + 2).pos;
                if (!isUnit(unit) && idx + 3 < sf.size() && isUnit(sf.get(idx + 3).s)) {
                    spec = unit; unit = sf.get(idx + 3).s; upos = sf.get(idx + 3).pos;
                }
                if (!isUnit(unit) || name.length() > 40) continue;
                String price = "";
                for (int p = upos; p + 9 <= Math.min(b.d.length, upos + 400); p++) {
                    if (b.d[p] != 0) continue;
                    long bits = 0;
                    for (int k = 7; k >= 0; k--) bits = (bits << 8) | (b.d[p + 1 + k] & 0xFFL);
                    double v = Double.longBitsToDouble(bits);
                    if (!Double.isNaN(v) && v > 0 && v < 1e9) { price = money(v); break; }
                }
                items.add(new String[]{code, name, spec, unit, price});
            }
            if (items.size() > best.size()) best = items;
        }
        return best;
    }

    // ---------- 主解析 ----------
    static String money(double v) { return String.format(Locale.US, "%.2f", v); }
    static double num(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }
    static byte[] readEntry(ZipFile z, String name) throws IOException {
        ZipEntry e = z.getEntry(name);
        if (e == null) return null;
        try (InputStream in = z.getInputStream(e);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
    public static Result parse(File f) throws IOException {
        Map<String, String> overview = new HashMap<>();
        List<String> names = new ArrayList<>();
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipFile z = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> e = z.entries();
            while (e.hasMoreElements()) names.add(e.nextElement().getName());
            byte[] ov = readEntry(z, "Overview.ini");
            if (ov != null) {
                String text = new String(ov, Charset.forName("GBK"));
                for (String line : text.split("\\r?\\n")) {
                    int eq = line.indexOf('=');
                    if (eq > 0) overview.put(line.substring(0, eq).trim(),
                                             line.substring(eq + 1).trim());
                }
            }
            for (String n : names)
                if (n.toUpperCase().endsWith(".GSP")) entries.put(n, readEntry(z, n));
        }
        if ("1".equals(overview.get("Encrypt")))
            throw new IOException("该 GBQ7 标记为加密（Encrypt=1），无法直接解析，"
                + "请在 GCCP7 中导出 Excel 后用本查看器打开。");
        Result r = new Result();
        r.project = overview.getOrDefault("Description", "");
        r.total = num(overview.getOrDefault("ProjectAmount", "0"));

        List<String> unitEntries = new ArrayList<>();
        for (String n : names)
            if (Pattern.compile("GBQ_\\d+\\.GSP$", Pattern.CASE_INSENSITIVE)
                       .matcher(n).find()) unitEntries.add(n);
        Collections.sort(unitEntries);
        List<Unit> units = new ArrayList<>();
        for (String entry : unitEntries) {
            List<Block> blocks = streams(entries.get(entry));
            Unit u = new Unit(); u.entry = entry; u.name = entry;
            Map<String, Integer> cnt = new HashMap<>();
            for (Block b : blocks)
                for (SF sf : stringFields(b))
                    if (!r.project.isEmpty() && sf.s.startsWith(r.project + "-")
                            && sf.s.length() < 40)
                        cnt.merge(sf.s, 1, Integer::sum);
            int bestCnt = 0;
            for (Map.Entry<String, Integer> en : cnt.entrySet())
                if (en.getValue() > bestCnt) { bestCnt = en.getValue(); u.name = en.getKey(); }
            u.tree = titleTree(blocks);
            if (!u.tree.isEmpty() && !u.tree.get(0)[2].isEmpty())
                u.total = num(u.tree.get(0)[2]);
            u.items = quotaTable(blocks);
            u.resources = resourceItems(blocks);
            units.add(u);
        }
        if (units.isEmpty())
            throw new IOException("未加密 GBQ7 里没找到单位工程（GBQ_*.GSP），无法生成报表。");

        List<String[]> measure = new ArrayList<>();
        for (String n : names)
            if (n.contains("BidEditor")) measure = measureItems(streams(entries.get(n)));
        if (measure.isEmpty())
            for (String entry : unitEntries)
                measure.addAll(measureItems(streams(entries.get(entry))));

        List<Block> bidBlocks = new ArrayList<>();
        for (String n : names)
            if (n.equals("Bid.GSP") || n.endsWith("/Bid.GSP"))
                bidBlocks = streams(entries.get(n));
        Map<String, Double> cost = projCost(bidBlocks);
        for (Block b : bidBlocks) {
            List<SF> sf = stringFields(b);
            for (int i = 0; i + 2 < sf.size(); i++)
                if (sf.get(i).s.equals("BidderAmountUpper")) r.upper = sf.get(i + 2).s;
        }
        List<String[]> specs = new ArrayList<>();
        for (String n : names)
            if (n.contains("HistorySpec")) specs = specItems(streams(entries.get(n)));

        r.sheets = buildSheets(r, overview, units, measure, cost, specs);
        return r;
    }

    static Report.Sheet sheet(String name, String[] cols, List<String[]> rows) {
        Report.Sheet s = new Report.Sheet();
        s.name = name; s.cols = Arrays.asList(cols); s.rows = rows;
        return s;
    }
    static List<Report.Sheet> buildSheets(Result r, Map<String, String> overview,
            List<Unit> units, List<String[]> measure,
            Map<String, Double> cost, List<String[]> specs) {
        List<Report.Sheet> out = new ArrayList<>();
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"工程名称", r.project});
        rows.add(new String[]{"工程造价(元)", money(r.total)});
        rows.add(new String[]{"大写", r.upper});
        rows.add(new String[]{"地区", overview.getOrDefault("Region", "")});
        rows.add(new String[]{"文件版本",
            (overview.getOrDefault("Version", "") + " "
             + overview.getOrDefault("SP", "")).trim()});
        rows.add(new String[]{"单位工程数", String.valueOf(units.size())});
        for (Unit u : units)
            rows.add(new String[]{"单位工程",
                u.name + "　" + (u.total == null ? "" : money(u.total)) + " 元"});
        out.add(sheet("封面", new String[]{"项目", "内容"}, rows));

        double fb = 0;
        for (Unit u : units) if (u.total != null) fb += u.total;
        double csSum = 0;
        for (String[] m : measure) csSum += num(m[3]);
        double cs = cost.getOrDefault("1200", csSum);
        double other = cost.getOrDefault("1300", 0.0);
        double gui = cost.getOrDefault("800", 0.0);
        double tax = cost.getOrDefault("903", r.total - fb - cs - other - gui);
        rows = new ArrayList<>();
        rows.add(new String[]{"1", "分部分项工程费", money(fb)});
        for (int i = 0; i < units.size(); i++)
            rows.add(new String[]{"1." + (i + 1), units.get(i).name,
                units.get(i).total == null ? "" : money(units.get(i).total)});
        rows.add(new String[]{"2", "措施项目费", money(cs)});
        for (int i = 0; i < measure.size(); i++)
            rows.add(new String[]{"2." + (i + 1), measure.get(i)[1], measure.get(i)[3]});
        rows.add(new String[]{"3", "其他项目费", money(other)});
        rows.add(new String[]{"4", "规费", money(gui)});
        rows.add(new String[]{"5", "税金", money(tax)});
        rows.add(new String[]{"", "合计", money(r.total)});
        out.add(sheet("汇总表", new String[]{"序号", "项目内容", "金额(元)"}, rows));

        rows = new ArrayList<>();
        for (Unit u : units)
            for (String[] t : u.tree) {
                if (t[0].equals("整个项目")) {
                    rows.add(new String[]{u.name, "", t[2]});
                } else {
                    int depth = t[1].isEmpty() ? 1
                        : t[1].length() - t[1].replace("\\", "").length();
                    StringBuilder indent = new StringBuilder();
                    for (int k = 1; k < depth; k++) indent.append("　");
                    rows.add(new String[]{indent + t[0], t[1], t[2]});
                }
            }
        out.add(sheet("分部分项", new String[]{"分部/清单节点", "路径", "合价(元)"}, rows));

        rows = new ArrayList<>();
        for (Unit u : units) {
            String shortName = u.name.substring(u.name.lastIndexOf('-') + 1);
            double sum = 0;
            for (String[] it : u.items) {
                rows.add(new String[]{shortName, it[0], it[1], it[2], it[3], it[4], it[5]});
                sum += num(it[5]);
            }
            rows.add(new String[]{shortName, "", "小计", "", "", "", money(sum)});
        }
        out.add(sheet("定额子目",
            new String[]{"单位工程", "编码", "名称", "单位", "工程量", "单价(元)", "合价(元)"},
            rows));

        rows = new ArrayList<>();
        double mSum = 0;
        for (int i = 0; i < measure.size(); i++) {
            String[] m = measure.get(i);
            rows.add(new String[]{String.valueOf(i + 1), m[0], m[1], m[2], m[3]});
            mSum += num(m[3]);
        }
        rows.add(new String[]{"", "", "合计", "", money(mSum)});
        out.add(sheet("措施项目",
            new String[]{"序号", "项目编码", "项目名称", "工作内容/说明", "金额(元)"}, rows));

        if (!specs.isEmpty())
            out.add(sheet("清单特征",
                new String[]{"项目编码", "项目特征描述", "所属单位工程"}, specs));

        rows = new ArrayList<>();
        for (Unit u : units) {
            String shortName = u.name.substring(u.name.lastIndexOf('-') + 1);
            for (String[] it : u.resources)
                rows.add(new String[]{shortName, it[0], it[1], it[2], it[3], it[4]});
        }
        if (!rows.isEmpty())
            out.add(sheet("人材机",
                new String[]{"单位工程", "编码", "名称", "规格", "单位", "预算价(元)"}, rows));
        return out;
    }
}
