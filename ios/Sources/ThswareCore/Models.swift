import Foundation

/// 一张成品报表（对应安卓 Report.Sheet）。
public struct ReportSheet: Identifiable {
    public let id = UUID()
    public var name: String
    public var cols: [String]
    public var rows: [[String]]
    public init(name: String, cols: [String], rows: [[String]]) {
        self.name = name; self.cols = cols; self.rows = rows
    }
}

public enum ViewerError: LocalizedError {
    case message(String)
    public var errorDescription: String? {
        switch self { case .message(let s): return s }
    }
}

/// 打开一个文件后的统一结果，UI 只认这个结构。
public struct LoadedDocument {
    public var title: String
    public var subtitle: String
    public var sheets: [ReportSheet]
    /// 斯维尔原始表（高级入口），行数据按需用 qdyData 加载。
    public var rawTables: [QdyTable]
    public var qdyData: Data?
    /// .Qdg7 子单位工程列表（点进单个子单位再生成其报表）。
    public var units: [QdyUnit]
    /// 强加密 GBQ7 等无法直接解析时的指引文本（非空时 sheets 为空）。
    public var guideText: String?

    public init(title: String, subtitle: String, sheets: [ReportSheet] = [],
                rawTables: [QdyTable] = [], qdyData: Data? = nil,
                units: [QdyUnit] = [], guideText: String? = nil) {
        self.title = title; self.subtitle = subtitle; self.sheets = sheets
        self.rawTables = rawTables; self.qdyData = qdyData
        self.units = units; self.guideText = guideText
    }
}

// MARK: - 数值格式化（与安卓 fmtNum/money/qty 一致：两位小数、去浮点长尾）

public enum Fmt {
    /// 两位小数并去尾零，整数保持原样（避免 ID/PID 键值被 "1.00" 破坏）。
    public static func num(_ v: Double) -> String {
        if v.isNaN || v.isInfinite { return "\(v)" }
        var s = String(format: "%.2f", v)
        if s.contains(".") {
            while s.hasSuffix("0") { s.removeLast() }
            if s.hasSuffix(".") { s.removeLast() }
        }
        return s == "-0" ? "0" : s
    }
    /// 金额：0 显示为空，否则固定两位小数。
    public static func money(_ v: Double) -> String {
        v == 0 ? "" : String(format: "%.2f", v)
    }
    public static func moneyAlways(_ v: Double) -> String {
        String(format: "%.2f", v)
    }
    public static func qty(_ v: Double) -> String { money(v) }
    /// 纯数字文本才格式化（xlsx/csv 数值单元格），编码类文本不动。
    public static func numericText(_ v: String) -> String {
        let t = v.trimmingCharacters(in: .whitespaces)
        guard !t.isEmpty, Double(t) != nil,
              t.range(of: #"^-?[0-9]+(\.[0-9]+)?([eE][+-]?[0-9]+)?$"#,
                      options: .regularExpression) != nil
        else { return v }
        // 前导零的纯整数多为清单编码（如 010101001001），不格式化以免丢零
        let digits = t.hasPrefix("-") ? String(t.dropFirst()) : t
        if digits.count > 1, digits.hasPrefix("0"), !digits.contains(".") { return v }
        return num(Double(t)!)
    }
    public static func parse(_ s: String?) -> Double {
        guard let s = s else { return 0 }
        return Double(s) ?? 0
    }
}

// MARK: - 字节工具

extension Data {
    func u8(_ p: Int) -> UInt8 { self[startIndex + p] }
    func u32le(_ p: Int) -> UInt32 {
        UInt32(u8(p)) | (UInt32(u8(p + 1)) << 8) | (UInt32(u8(p + 2)) << 16) | (UInt32(u8(p + 3)) << 24)
    }
    func i32le(_ p: Int) -> Int32 { Int32(bitPattern: u32le(p)) }
    func u16le(_ p: Int) -> UInt16 { UInt16(u8(p)) | (UInt16(u8(p + 1)) << 8) }
    func doubleLE(_ p: Int) -> Double {
        var bits: UInt64 = 0
        for i in (0..<8).reversed() { bits = (bits << 8) | UInt64(u8(p + i)) }
        return Double(bitPattern: bits)
    }
    func containsASCII(_ s: String, inFirst n: Int) -> Bool {
        let needle = [UInt8](s.utf8)
        let limit = Swift.min(count, n)
        guard needle.count <= limit else { return false }
        for i in 0...(limit - needle.count) {
            var ok = true
            for j in 0..<needle.count where u8(i + j) != needle[j] { ok = false; break }
            if ok { return true }
        }
        return false
    }
    /// GBK/GB18030 解码（广联达 Overview.ini 等），失败回退 UTF-8。
    func gbkString() -> String {
        let enc = CFStringConvertEncodingToNSStringEncoding(
            CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue))
        if let s = String(data: self, encoding: String.Encoding(rawValue: enc)) { return s }
        return String(decoding: self, as: UTF8.self)
    }
    func utf8OrGBK() -> String {
        if let s = String(data: self, encoding: .utf8) { return s }
        return gbkString()
    }
}

/// 全串正则匹配（对应 Java String.matches）。
func fullMatch(_ pattern: String, _ s: String) -> Bool {
    guard let re = try? NSRegularExpression(pattern: "^(?:\(pattern))$") else { return false }
    return re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
}
func regexContains(_ pattern: String, _ s: String) -> Bool {
    s.range(of: pattern, options: .regularExpression) != nil
}
