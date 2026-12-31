package com.kan.thswareviewer;
import java.util.Locale;
/**
 * 广联达 GCCP7 工程文件 .GBQ7 最小接入：仅识别 + 指引，不解析密文。
 * 样本分析：头部 468 字节为 XOR 0x20 混淆的定长字段（0x04 起 32 位十六进制
 * 哈希、0x28 起 {GUID}、0xA8 起疑似锁号，字段间以 0x20 填充），468 字节之后
 * 为强加密密文，无工程密码/加密锁无法解密，本查看器不尝试解析。
 * 本类只做防御性头部识别：提取 GUID 与打码后的疑似锁号供指引页显示，
 * 文件太短或头部结构不符时返回 problem 说明，不抛异常、不崩溃。
 */
public class GbqParser {
    public static final int HEADER_LEN = 468;
    static final int GUID_OFF = 0x28, GUID_LEN = 38;   // {XXXXXXXX-XXXX-XXXX-XXXX-XXXXXXXXXXXX}
    static final int LOCK_OFF = 0xA8, LOCK_MAX = 32;   // 疑似锁号字段（0x20 填充结尾）

    public static class Info {
        public boolean valid;        // 头部结构是否符合 GBQ7
        public String problem = "";  // 不符合时的友好说明
        public String guid = "";     // 头部 GUID（可显示）
        public String maskedLock = "";// 疑似锁号（已打码，如 AI32****059；无则空）
        public long fileSize;
    }

    static char xor(byte b) { return (char) ((b & 0xFF) ^ 0x20); }
    static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
    /** 头部 GUID 字段是否形如 {8-4-4-4-12 十六进制}（XOR 0x20 解码后判断）。 */
    static boolean guidShape(byte[] d, int n) {
        if (n < GUID_OFF + GUID_LEN) return false;
        if (xor(d[GUID_OFF]) != '{' || xor(d[GUID_OFF + GUID_LEN - 1]) != '}') return false;
        for (int i = 1; i < GUID_LEN - 1; i++) {
            char c = xor(d[GUID_OFF + i]);
            boolean dashPos = (i == 9 || i == 14 || i == 19 || i == 24);
            if (dashPos ? c != '-' : !isHex(c)) return false;
        }
        return true;
    }
    /** 是否像 GBQ7：头部 32 位十六进制哈希 + GUID 字段同时成立才算，避免误判其它格式。 */
    public static boolean isGbq(byte[] head, int n) {
        if (head == null || n < GUID_OFF + GUID_LEN) return false;
        for (int i = 4; i < 36; i++) if (!isHex(xor(head[i]))) return false;
        return guidShape(head, n);
    }
    /** 解析头部（head 至少含文件前 min(fileSize,468) 字节）。永不抛异常。 */
    public static Info parse(byte[] head, int n, long fileSize) {
        Info info = new Info();
        info.fileSize = fileSize;
        if (fileSize < HEADER_LEN || head == null || n < GUID_OFF + GUID_LEN) {
            info.problem = "文件太短（" + fmtSize(fileSize) + "），不足 GBQ7 的 468 字节文件头，"
                + "可能选错了文件或文件已损坏/未下载完整。";
            return info;
        }
        if (!isGbq(head, n)) {
            info.problem = "文件头不符合广联达 GBQ7 的结构（未找到预期的 GUID 字段），"
                + "可能不是 GCCP7 工程文件，或文件已损坏。";
            return info;
        }
        info.valid = true;
        StringBuilder g = new StringBuilder();
        for (int i = 0; i < GUID_LEN; i++) g.append(xor(head[GUID_OFF + i]));
        info.guid = g.toString();
        if (n > LOCK_OFF) {
            StringBuilder lock = new StringBuilder();
            for (int i = LOCK_OFF; i < Math.min(n, LOCK_OFF + LOCK_MAX); i++) {
                char c = xor(head[i]);
                if (c == '\0' || !(Character.isLetterOrDigit(c) || c == '-')) break;
                lock.append(c);
            }
            info.maskedLock = mask(lock.toString());
        }
        return info;
    }
    /** 打码：保留前 4 后 3（如 AI32****059）；太短则只留首尾各 1 位。 */
    static String mask(String s) {
        if (s == null || s.length() < 4) return "";
        if (s.length() <= 7) return s.charAt(0) + "****" + s.charAt(s.length() - 1);
        return s.substring(0, 4) + "****" + s.substring(s.length() - 3);
    }
    public static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
    }
}
