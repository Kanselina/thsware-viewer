package com.kan.thswareviewer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.*;

/**
 * 斯维尔 ThSware Database V3.0 (.Qdy/.Qdy7) 只读解析。
 * 格式（已在真实工程文件上全表验证）：
 *  - 头：偏移1起 "ThSware Database V3.0"，偏移72 u32 表数，其后每条目录 8 字节 (u32 块偏移, u32 大小)。
 *  - 每块：magic AD E7 FC 77 + u32 解压大小 + u8 表名长 + 编码表名 + zlib 流。
 *  - 字符串：UTF-8 字节逐字节 XOR 循环密钥 "#@matrix"（8 字节，位置从 0 起）。
 *  - 表解压后：15 字节头；字段定义每字段 33 字节 (0x70, 类型, 名长, 编码名, 零填充)；
 *    其后 u32 行数；每行 0x72 + u32 下一行绝对偏移 + 按字段顺序的值。
 *    类型 1=int32LE 2=doubleLE 3=bool(1字节) 4=字符串(u32长+编码字节)
 *         5=blob(u32长+字节) 6=datetime double(天数;实测为1970-01-01纪元,大值兼容Delphi纪元)。
 */
public class QdyParser {
    private static final byte[] KEY = "#@matrix".getBytes(StandardCharsets.US_ASCII); // 8 字节
    private static final String MAGIC = "ThSware Database";

    public static class Table {
        public String name; public int offset; public int rowCount;
        public List<String> cols = new ArrayList<>();
        public List<Integer> types = new ArrayList<>();
    }

    public static boolean isQdy(byte[] head, int len) {
        if (head == null || len < 22) return false;
        String s = new String(head, 0, Math.min(len, head.length), StandardCharsets.ISO_8859_1);
        return s.contains(MAGIC);
    }

    /** .Qdg7 项目工程：同为 ThSware 头，但标记 2020Qdg，内含多个子单位工程。 */
    public static boolean isQdg(byte[] head, int len) {
        if (head == null || len < 52) return false;
        String s = new String(head, 0, Math.min(len, head.length), StandardCharsets.ISO_8859_1);
        return s.contains(MAGIC) && s.contains("2020Qdg");
    }

    public static class Unit {
        public String entry; public byte[] data; public String name = "";
        public double total; public double aqwm; public int seq = Integer.MAX_VALUE;
    }
    public static class Project {
        public String name = ""; public double total;
        public List<Unit> units = new ArrayList<>();
        public List<String[]> otherFee = new ArrayList<>(); // 工程建设其他费表行
    }

    /**
     * .Qdg7 结构（真实样本验证）：ThSware 头 + JSON 项目信息（项目名称/造价）+
     * 内嵌 zip：数字名条目为各子单位工程的 .Qdy 数据（2020Qdy），
     * JSXM.Qdg 为项目级数据（TProjectItem.ID=条目名，Sequence 为子单位顺序）。
     */
    public static Project parseProject(byte[] data) throws IOException {
        int pk = -1;
        for (int i = 0; i + 4 < data.length; i++)
            if (data[i] == 'P' && data[i + 1] == 'K' && data[i + 2] == 3 && data[i + 3] == 4) { pk = i; break; }
        if (pk < 0) throw new IOException("斯维尔项目文件损坏：找不到内嵌数据包。");
        Project p = new Project();
        String meta = new String(data, 0, pk, StandardCharsets.UTF_8);
        java.util.regex.Matcher mn = java.util.regex.Pattern
                .compile("\"项目名称\"\\s*,\\s*\"value\"\\s*:\\s*\"([^\"]*)\"").matcher(meta);
        if (mn.find()) p.name = mn.group(1);
        java.util.regex.Matcher mt = java.util.regex.Pattern
                .compile("\"造价\"\\s*,\\s*\"value\"\\s*:\\s*([0-9.]+)").matcher(meta);
        if (mt.find()) p.total = Double.parseDouble(mt.group(1));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data, pk, data.length - pk))) {
            ZipEntry e; byte[] buf = new byte[65536];
            while ((e = z.getNextEntry()) != null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream(); int n;
                while ((n = z.read(buf)) > 0) bos.write(buf, 0, n);
                entries.put(e.getName(), bos.toByteArray());
            }
        }
        Map<String, Integer> seq = new HashMap<>();
        for (Map.Entry<String, byte[]> en : entries.entrySet()) {
            byte[] b = en.getValue();
            String head = new String(b, 0, Math.min(64, b.length), StandardCharsets.ISO_8859_1);
            if (!head.contains(MAGIC)) continue;
            if (head.contains("2020Qdg")) { // 项目级 JSXM.Qdg：取子单位顺序
                try {
                    for (Table t : listTables(b)) if (t.name.equals("TProjectOtherFeeDictItem")) {
                        int iId=t.cols.indexOf("ID"),iPid=t.cols.indexOf("PID"),iSeq=t.cols.indexOf("Sequence"),
                            iName=t.cols.indexOf("Name"),iDw=t.cols.indexOf("DW"),iRem=t.cols.indexOf("Remark");
                        List<String[]> all=loadRows(b,t);
                        Map<String,List<String[]>> ch=new HashMap<>();
                        for(String[] r:all) ch.computeIfAbsent(r[iPid],k->new ArrayList<>()).add(r);
                        for(List<String[]> v:ch.values()) v.sort(Comparator.comparingDouble(r->Double.parseDouble(r[iSeq])));
                        walkOtherFee("0","",ch,iId,iName,iDw,iRem,p.otherFee);
                    }
                    for (Table t : listTables(b)) if (t.name.equals("TProjectItem")) {
                        int iId = t.cols.indexOf("ID"), iSeq = t.cols.indexOf("Sequence"), iPid = t.cols.indexOf("PID");
                        for (String[] r : loadRows(b, t))
                            if (iId >= 0 && iSeq >= 0 && iPid >= 0 && !"0".equals(r[iPid]))
                                seq.put(r[iId], (int) Double.parseDouble(r[iSeq]));
                    }
                } catch (Exception ignored) { }
                continue;
            }
            Unit u = new Unit(); u.entry = en.getKey(); u.data = b;
            try {
                for (Table t : listTables(b)) {
                    if (t.name.equals("TProjectInfo") && t.rowCount > 0) {
                        List<String[]> r = loadRows(b, t);
                        int iN = t.cols.indexOf("Name"), iM = t.cols.indexOf("MoneyTotal");
                        if (!r.isEmpty()) {
                            if (iN >= 0) u.name = r.get(0)[iN];
                            if (iM >= 0) u.total = Double.parseDouble(r.get(0)[iM]);
                        }
                    } else if (t.name.equals("TUnitProjectCostInfomation") && t.rowCount > 0) {
                        List<String[]> r = loadRows(b, t);
                        int iA = t.cols.indexOf("AQWMSGF");
                        if (!r.isEmpty() && iA >= 0) u.aqwm = Double.parseDouble(r.get(0)[iA]);
                    }
                }
            } catch (Exception ignored) { }
            if (u.name.isEmpty()) u.name = "子单位工程 " + u.entry;
            p.units.add(u);
        }
        if (p.units.isEmpty()) throw new IOException("斯维尔项目文件里没找到子单位工程数据。");
        for (Unit u : p.units) if (seq.containsKey(u.entry)) u.seq = seq.get(u.entry);
        p.units.sort(Comparator.comparingInt(u -> u.seq));
        if (p.total == 0) for (Unit u : p.units) p.total += u.total;
        if (p.name.isEmpty() && !p.units.isEmpty()) p.name = p.units.get(0).name;
        return p;
    }

    private static void walkOtherFee(String pid,String prefix,Map<String,List<String[]>> ch,
            int iId,int iName,int iDw,int iRem,List<String[]> out){
        int idx=0;
        for(String[] r:ch.getOrDefault(pid,Collections.emptyList())){
            idx++; String num=prefix.isEmpty()?String.valueOf(idx):prefix+"."+idx;
            out.add(new String[]{num,r[iName],"",r[iDw],"","","",iRem>=0?r[iRem]:""});
            walkOtherFee(r[iId],num,ch,iId,iName,iDw,iRem,out);
        }
    }

    public static List<Table> listTables(byte[] data) throws IOException {
        if (!isQdy(data, Math.min(data.length, 64)))
            throw new IOException("不是斯维尔工程文件：文件头没有 ThSware Database 标识，可能选错了文件。");
        if (data.length < 76) throw new IOException("斯维尔文件损坏：文件太短，读不到表目录。");
        long n = u32(data, 72);
        if (n < 1 || n > 10000 || 76 + n * 8 > data.length)
            throw new IOException("斯维尔文件损坏：表目录异常（表数 " + n + "）。");
        List<Table> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long off = u32(data, 76 + i * 8);
            if (off < 0 || off + 9 > data.length)
                throw new IOException("斯维尔文件损坏：第 " + (i + 1) + " 张表偏移越界。");
            Table t = new Table(); t.offset = (int) off;
            byte[] raw = decompress(data, t);
            parseFields(raw, t);
            out.add(t);
        }
        return out;
    }

    public static List<String[]> loadRows(byte[] data, Table t) throws IOException {
        byte[] raw = decompress(data, t);
        Table chk = new Table(); chk.name = t.name;
        int pos = parseFields(raw, chk);
        if (chk.rowCount != t.rowCount || chk.cols.size() != t.cols.size())
            throw new IOException("斯维尔文件损坏：表 " + t.name + " 结构前后不一致。");
        List<String[]> rows = new ArrayList<>(Math.min(t.rowCount, 100000));
        for (int r = 0; r < t.rowCount; r++) {
            if (pos + 5 > raw.length || (raw[pos] & 0xFF) != 0x72)
                throw new IOException("斯维尔文件损坏：表 " + t.name + " 第 " + (r + 1) + " 行标记异常。");
            long next = u32(raw, pos + 1); pos += 5;
            String[] row = new String[t.cols.size()];
            for (int c = 0; c < t.cols.size(); c++) {
                int type = t.types.get(c);
                switch (type) {
                    case 1: need(raw, pos, 4, t); row[c] = String.valueOf((int) u32(raw, pos)); pos += 4; break;
                    case 2: need(raw, pos, 8, t); row[c] = fmtDouble(dbl(raw, pos)); pos += 8; break;
                    case 3: need(raw, pos, 1, t); row[c] = raw[pos] != 0 ? "是" : "否"; pos += 1; break;
                    case 4: { long ln = strLen(raw, pos, t); pos += 4;
                        row[c] = decode(raw, pos, (int) ln); pos += (int) ln; break; }
                    case 5: { long ln = strLen(raw, pos, t); pos += 4;
                        row[c] = "<二进制 " + ln + " 字节>"; pos += (int) ln; break; }
                    case 6: need(raw, pos, 8, t); row[c] = fmtDate(dbl(raw, pos)); pos += 8; break;
                    default: throw new IOException("斯维尔文件不支持的字段类型 " + type + "（表 " + t.name + "）。");
                }
            }
            rows.add(row);
            if (next > pos && next <= raw.length) pos = (int) next; // 以下一行偏移校准
        }
        return rows;
    }

    /** 解压一块并填表名，返回解压字节。 */
    private static byte[] decompress(byte[] data, Table t) throws IOException {
        int off = t.offset;
        if (off + 9 > data.length
                || (data[off] & 0xFF) != 0xAD || (data[off + 1] & 0xFF) != 0xE7
                || (data[off + 2] & 0xFF) != 0xFC || (data[off + 3] & 0xFF) != 0x77)
            throw new IOException("斯维尔文件损坏：表块标记异常（偏移 " + off + "）。");
        long dsize = u32(data, off + 4);
        if (dsize < 19 || dsize > 512L * 1024 * 1024)
            throw new IOException("斯维尔文件损坏：表解压大小异常（" + dsize + "）。");
        int nl = data[off + 8] & 0xFF;
        int zstart = off + 9 + nl;
        if (nl == 0 || zstart > data.length)
            throw new IOException("斯维尔文件损坏：表名长度异常。");
        t.name = decode(data, off + 9, nl);
        byte[] raw = new byte[(int) dsize];
        Inflater inf = new Inflater();
        try {
            inf.setInput(data, zstart, data.length - zstart);
            int got = 0;
            while (got < raw.length) {
                int k = inf.inflate(raw, got, raw.length - got);
                if (k == 0) break;
                got += k;
            }
            if (got != raw.length)
                throw new IOException("斯维尔文件损坏：表 " + t.name + " 解压不完整（" + got + "/" + raw.length + "）。");
        } catch (DataFormatException e) {
            throw new IOException("斯维尔文件损坏：表 " + t.name + " 压缩数据异常。");
        } finally { inf.end(); }
        return raw;
    }

    /** 解析字段定义与行数，返回行数据起始偏移。 */
    private static int parseFields(byte[] raw, Table t) throws IOException {
        if (raw.length < 19) throw new IOException("斯维尔文件损坏：表 " + t.name + " 数据太短。");
        int pos = 15;
        t.cols.clear(); t.types.clear();
        while (pos + 33 <= raw.length && (raw[pos] & 0xFF) == 0x70) {
            int type = raw[pos + 1] & 0xFF;
            int fl = raw[pos + 2] & 0xFF;
            if (type < 1 || type > 6 || fl == 0 || fl > 30)
                throw new IOException("斯维尔文件损坏：表 " + t.name + " 字段定义异常。");
            t.cols.add(decode(raw, pos + 3, fl));
            t.types.add(type);
            pos += 33;
        }
        if (t.cols.isEmpty() || pos + 4 > raw.length)
            throw new IOException("斯维尔文件损坏：表 " + t.name + " 没有字段定义。");
        long rc = u32(raw, pos); pos += 4;
        if (rc > 10000000) throw new IOException("斯维尔文件损坏：表 " + t.name + " 行数异常（" + rc + "）。");
        t.rowCount = (int) rc;
        return pos;
    }

    private static void need(byte[] raw, int pos, int n, Table t) throws IOException {
        if (pos < 0 || pos + n > raw.length)
            throw new IOException("斯维尔文件损坏：表 " + t.name + " 数据截断。");
    }
    private static long strLen(byte[] raw, int pos, Table t) throws IOException {
        need(raw, pos, 4, t);
        long ln = u32(raw, pos);
        if (ln > raw.length - pos - 4)
            throw new IOException("斯维尔文件损坏：表 " + t.name + " 字符串长度越界。");
        return ln;
    }
    static long u32(byte[] b, int p) {
        return (b[p] & 0xFFL) | ((b[p + 1] & 0xFFL) << 8) | ((b[p + 2] & 0xFFL) << 16) | ((b[p + 3] & 0xFFL) << 24);
    }
    private static double dbl(byte[] b, int p) {
        long bits = 0;
        for (int i = 7; i >= 0; i--) bits = (bits << 8) | (b[p + i] & 0xFFL);
        return Double.longBitsToDouble(bits);
    }
    static String decode(byte[] b, int off, int len) {
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) out[i] = (byte) (b[off + i] ^ KEY[i % KEY.length]);
        return new String(out, StandardCharsets.UTF_8);
    }
    static String fmtDouble(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return String.valueOf(v);
        // 统一两位小数，去浮点长尾（如 9.560199999999998 -> 9.56）；
        // 去掉尾零保持整数原样（1 -> "1"），避免 ID/PID 等键值匹配被 "1.00" 破坏
        String s = String.format(Locale.US, "%.2f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.equals("-0") ? "0" : s;
    }
    private static final DateTimeFormatter DF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    static String fmtDate(double v) {
        if (v <= 0) return "";
        if (v > 2958465) return fmtDouble(v);
        try {
            // 实测样本为 1970 纪元天数；>30000 的值按 Delphi 纪元(1899-12-30)兼容
            LocalDateTime base = v > 30000 ? LocalDateTime.of(1899, 12, 30, 0, 0)
                                           : LocalDateTime.of(1970, 1, 1, 0, 0);
            LocalDateTime dt = base
                    .plusSeconds(Math.round(v * 86400.0));
            return DF.format(dt);
        } catch (Exception e) { return fmtDouble(v); }
    }
}
