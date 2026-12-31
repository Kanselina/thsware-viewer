import Foundation

/// 斯维尔 ThSware Database V3.0 (.Qdy/.Qdy7) 只读解析，移植自安卓 QdyParser.java
/// （逻辑与 python/qdy7_parser.py 一致，已在真实工程文件上全表验证）。
///  - 头：偏移1起 "ThSware Database V3.0"，偏移72 u32 表数，其后每条目录 8 字节。
///  - 每块：magic AD E7 FC 77 + u32 解压大小 + u8 表名长 + 编码表名 + zlib 流。
///  - 字符串：UTF-8 字节逐字节 XOR 循环密钥 "#@matrix"（8 字节，位置从 0 起）。
///  - 表解压后：15 字节头；字段定义每字段 33 字节 (0x70, 类型, 名长, 编码名, 零填充)；
///    其后 u32 行数；每行 0x72 + u32 下一行绝对偏移 + 按字段顺序的值。
///    类型 1=int32LE 2=doubleLE 3=bool(1字节) 4=字符串 5=blob 6=datetime double。
public struct QdyTable: Identifiable {
    public var id: String { name }
    public var name: String = ""
    public var offset: Int = 0
    public var rowCount: Int = 0
    public var cols: [String] = []
    public var types: [Int] = []
}

public struct QdyUnit: Identifiable {
    public var id: String { entry }
    public var entry: String
    public var data: Data
    public var name: String = ""
    public var total: Double = 0
    public var aqwm: Double = 0
    public var seq: Int = Int.max
}

public struct QdyProject {
    public var name: String = ""
    public var total: Double = 0
    public var units: [QdyUnit] = []
    public var otherFee: [[String]] = []
}

public enum QdyParser {
    static let key: [UInt8] = [UInt8]("#@matrix".utf8) // 8 字节
    static let magic = "ThSware Database"

    public static func isQdy(_ head: Data) -> Bool {
        head.count >= 22 && head.containsASCII(magic, inFirst: head.count)
    }
    /// .Qdg7 项目工程：同为 ThSware 头，但标记 2020Qdg，内含多个子单位工程。
    public static func isQdg(_ head: Data) -> Bool {
        head.count >= 52 && head.containsASCII(magic, inFirst: head.count)
            && head.containsASCII("2020Qdg", inFirst: head.count)
    }

    static func decode(_ data: Data, _ off: Int, _ len: Int) -> String {
        var bytes = [UInt8](repeating: 0, count: len)
        for i in 0..<len { bytes[i] = data.u8(off + i) ^ key[i % key.count] }
        return String(decoding: bytes, as: UTF8.self)
    }

    // MARK: 表目录与行

    public static func listTables(_ data: Data) throws -> [QdyTable] {
        guard isQdy(data.prefix(64)) else {
            throw ViewerError.message("不是斯维尔工程文件：文件头没有 ThSware Database 标识，可能选错了文件。")
        }
        guard data.count >= 76 else {
            throw ViewerError.message("斯维尔文件损坏：文件太短，读不到表目录。")
        }
        let n = Int(data.u32le(72))
        guard n >= 1, n <= 10000, 76 + n * 8 <= data.count else {
            throw ViewerError.message("斯维尔文件损坏：表目录异常（表数 \(n)）。")
        }
        var out: [QdyTable] = []
        for i in 0..<n {
            let off = Int(data.u32le(76 + i * 8))
            guard off >= 0, off + 9 <= data.count else {
                throw ViewerError.message("斯维尔文件损坏：第 \(i + 1) 张表偏移越界。")
            }
            var t = QdyTable(offset: off)
            let raw = try decompress(data, &t)
            _ = try parseFields(raw, &t)
            out.append(t)
        }
        return out
    }

    public static func loadRows(_ data: Data, _ table: QdyTable) throws -> [[String]] {
        var t = table
        let raw = try decompress(data, &t)
        var chk = QdyTable(name: t.name)
        var pos = try parseFields(raw, &chk)
        guard chk.rowCount == t.rowCount, chk.cols.count == t.cols.count else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 结构前后不一致。")
        }
        var rows: [[String]] = []
        rows.reserveCapacity(min(t.rowCount, 100000))
        for r in 0..<t.rowCount {
            guard pos + 5 <= raw.count, raw.u8(pos) == 0x72 else {
                throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 第 \(r + 1) 行标记异常。")
            }
            let next = Int(raw.u32le(pos + 1)); pos += 5
            var row = [String](repeating: "", count: t.cols.count)
            for c in 0..<t.cols.count {
                switch t.types[c] {
                case 1:
                    try need(raw, pos, 4, t); row[c] = "\(raw.i32le(pos))"; pos += 4
                case 2:
                    try need(raw, pos, 8, t); row[c] = Fmt.num(raw.doubleLE(pos)); pos += 8
                case 3:
                    try need(raw, pos, 1, t); row[c] = raw.u8(pos) != 0 ? "是" : "否"; pos += 1
                case 4:
                    let ln = try strLen(raw, pos, t); pos += 4
                    row[c] = decode(raw, pos, ln); pos += ln
                case 5:
                    let ln = try strLen(raw, pos, t); pos += 4
                    row[c] = "<二进制 \(ln) 字节>"; pos += ln
                case 6:
                    try need(raw, pos, 8, t); row[c] = fmtDate(raw.doubleLE(pos)); pos += 8
                default:
                    throw ViewerError.message("斯维尔文件不支持的字段类型 \(t.types[c])（表 \(t.name)）。")
                }
            }
            rows.append(row)
            if next > pos && next <= raw.count { pos = next } // 以下一行偏移校准
        }
        return rows
    }

    /// 解压一块并填表名，返回解压字节。
    static func decompress(_ data: Data, _ t: inout QdyTable) throws -> Data {
        let off = t.offset
        guard off + 9 <= data.count,
              data.u8(off) == 0xAD, data.u8(off + 1) == 0xE7,
              data.u8(off + 2) == 0xFC, data.u8(off + 3) == 0x77 else {
            throw ViewerError.message("斯维尔文件损坏：表块标记异常（偏移 \(off)）。")
        }
        let dsize = Int(data.u32le(off + 4))
        guard dsize >= 19, dsize <= 512 * 1024 * 1024 else {
            throw ViewerError.message("斯维尔文件损坏：表解压大小异常（\(dsize)）。")
        }
        let nl = Int(data.u8(off + 8))
        let zstart = off + 9 + nl
        guard nl > 0, zstart <= data.count else {
            throw ViewerError.message("斯维尔文件损坏：表名长度异常。")
        }
        t.name = decode(data, off + 9, nl)
        do {
            return try Inflate.zlib(data.subdata(in: zstart..<data.count), expectedSize: dsize)
        } catch {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 压缩数据异常或解压不完整。")
        }
    }

    /// 解析字段定义与行数，返回行数据起始偏移。
    static func parseFields(_ raw: Data, _ t: inout QdyTable) throws -> Int {
        guard raw.count >= 19 else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 数据太短。")
        }
        var pos = 15
        t.cols = []; t.types = []
        while pos + 33 <= raw.count && raw.u8(pos) == 0x70 {
            let type = Int(raw.u8(pos + 1))
            let fl = Int(raw.u8(pos + 2))
            guard type >= 1, type <= 6, fl > 0, fl <= 30 else {
                throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 字段定义异常。")
            }
            t.cols.append(decode(raw, pos + 3, fl))
            t.types.append(type)
            pos += 33
        }
        guard !t.cols.isEmpty, pos + 4 <= raw.count else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 没有字段定义。")
        }
        let rc = Int(raw.u32le(pos)); pos += 4
        guard rc <= 10_000_000 else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 行数异常（\(rc)）。")
        }
        t.rowCount = rc
        return pos
    }

    static func need(_ raw: Data, _ pos: Int, _ n: Int, _ t: QdyTable) throws {
        guard pos >= 0, pos + n <= raw.count else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 数据截断。")
        }
    }
    static func strLen(_ raw: Data, _ pos: Int, _ t: QdyTable) throws -> Int {
        try need(raw, pos, 4, t)
        let ln = Int(raw.u32le(pos))
        guard ln <= raw.count - pos - 4 else {
            throw ViewerError.message("斯维尔文件损坏：表 \(t.name) 字符串长度越界。")
        }
        return ln
    }

    static func fmtDate(_ v: Double) -> String {
        if v <= 0 { return "" }
        if v > 2958465 { return Fmt.num(v) }
        // 实测样本为 1970 纪元天数；>30000 的值按 Delphi 纪元(1899-12-30)兼容
        let base: Double = v > 30000 ? -2209161600 : 0 // 1899-12-30 / 1970-01-01 (UTC 秒)
        let date = Date(timeIntervalSince1970: base + (v * 86400).rounded())
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(secondsFromGMT: 0)
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: date)
    }

    // MARK: .Qdg7 项目工程

    /// 结构（真实样本验证）：ThSware 头 + JSON 项目信息 + 内嵌 zip：
    /// 数字名条目为各子单位工程 .Qdy 数据，JSXM.Qdg 为项目级数据。
    public static func parseProject(_ data: Data) throws -> QdyProject {
        var pk = -1
        if data.count >= 4 {
            for i in 0...(data.count - 4) {
                if data.u8(i) == 0x50, data.u8(i + 1) == 0x4B,
                   data.u8(i + 2) == 3, data.u8(i + 3) == 4 { pk = i; break }
            }
        }
        guard pk >= 0 else {
            throw ViewerError.message("斯维尔项目文件损坏：找不到内嵌数据包。")
        }
        var p = QdyProject()
        let meta = String(decoding: data.prefix(pk), as: UTF8.self)
        if let m = firstCapture(#""项目名称"\s*,\s*"value"\s*:\s*"([^"]*)""#, in: meta) {
            p.name = m
        }
        if let m = firstCapture(#""造价"\s*,\s*"value"\s*:\s*([0-9.]+)"#, in: meta) {
            p.total = Double(m) ?? 0
        }
        let zip = try ZipReader(data: data.subdata(in: pk..<data.count))
        var seq: [String: Int] = [:]
        for entry in zip.entries {
            guard let b = try? zip.read(entry) else { continue }
            let head = b.prefix(64)
            guard isQdy(head) else { continue }
            if isQdg(head) { // 项目级 JSXM.Qdg：取子单位顺序与工程建设其他费
                if let tables = try? listTables(b) {
                    for t in tables where t.name == "TProjectOtherFeeDictItem" {
                        if let rows = try? loadRows(b, t) {
                            p.otherFee = otherFeeRows(t, rows)
                        }
                    }
                    for t in tables where t.name == "TProjectItem" {
                        guard let iId = t.cols.firstIndex(of: "ID"),
                              let iSeq = t.cols.firstIndex(of: "Sequence"),
                              let iPid = t.cols.firstIndex(of: "PID"),
                              let rows = try? loadRows(b, t) else { continue }
                        for r in rows where r[iPid] != "0" {
                            seq[r[iId]] = Int(Fmt.parse(r[iSeq]))
                        }
                    }
                }
                continue
            }
            var u = QdyUnit(entry: entry.name, data: b)
            if let tables = try? listTables(b) {
                for t in tables {
                    if t.name == "TProjectInfo", t.rowCount > 0,
                       let rows = try? loadRows(b, t), let r = rows.first {
                        if let i = t.cols.firstIndex(of: "Name") { u.name = r[i] }
                        if let i = t.cols.firstIndex(of: "MoneyTotal") { u.total = Fmt.parse(r[i]) }
                    } else if t.name == "TUnitProjectCostInfomation", t.rowCount > 0,
                              let rows = try? loadRows(b, t), let r = rows.first,
                              let i = t.cols.firstIndex(of: "AQWMSGF") {
                        u.aqwm = Fmt.parse(r[i])
                    }
                }
            }
            if u.name.isEmpty { u.name = "子单位工程 \(u.entry)" }
            p.units.append(u)
        }
        guard !p.units.isEmpty else {
            throw ViewerError.message("斯维尔项目文件里没找到子单位工程数据。")
        }
        for i in p.units.indices {
            if let s = seq[p.units[i].entry] { p.units[i].seq = s }
        }
        p.units.sort { $0.seq < $1.seq }
        if p.total == 0 { p.total = p.units.reduce(0) { $0 + $1.total } }
        if p.name.isEmpty { p.name = p.units.first?.name ?? "" }
        return p
    }

    static func otherFeeRows(_ t: QdyTable, _ all: [[String]]) -> [[String]] {
        guard let iId = t.cols.firstIndex(of: "ID"),
              let iPid = t.cols.firstIndex(of: "PID"),
              let iSeq = t.cols.firstIndex(of: "Sequence"),
              let iName = t.cols.firstIndex(of: "Name"),
              let iDw = t.cols.firstIndex(of: "DW") else { return [] }
        let iRem = t.cols.firstIndex(of: "Remark")
        var children: [String: [[String]]] = [:]
        for r in all { children[r[iPid], default: []].append(r) }
        for k in children.keys {
            children[k]?.sort { Fmt.parse($0[iSeq]) < Fmt.parse($1[iSeq]) }
        }
        var out: [[String]] = []
        func walk(_ pid: String, _ prefix: String) {
            var idx = 0
            for r in children[pid] ?? [] {
                idx += 1
                let num = prefix.isEmpty ? "\(idx)" : "\(prefix).\(idx)"
                out.append([num, r[iName], "", r[iDw], "", "", "",
                            iRem.map { r[$0] } ?? ""])
                walk(r[iId], num)
            }
        }
        walk("0", "")
        return out
    }

    static func firstCapture(_ pattern: String, in s: String) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern),
              let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)),
              m.numberOfRanges > 1,
              let r = Range(m.range(at: 1), in: s) else { return nil }
        return String(s[r])
    }
}
