import Foundation

/// 未加密广联达 GBQ7（GCCP7）解析：ZIP 容器 + Overview.ini 明文 Encrypt=0。
/// 强加密版不走这里，仍由 GbqParser 指引页处理，本类不碰密文。
/// 移植自安卓 GbqOpenParser.java（参考实现 python/gbq7_open_parser.py）：
/// GSP 内含大量 zlib 表块，解压后为 _DATA_STREAM_ 表块；单位工程无明文 schema，
/// 按内容锚点识别分部树/定额子目/措施/清单特征/人材机，金额取文件内数值不重算。
/// 清单层完整行表不在明文块中，只能给清单特征与分部/清单节点金额，不编造清单行。
public enum GbqOpenParser {
    public struct Result {
        public var project = ""
        public var upper = ""
        public var total: Double = 0
        public var sheets: [ReportSheet] = []
    }
    struct SF { var pos: Int; var s: String }
    final class Block {
        var d: Data; var rows: Int
        var sf: [SF]?; var dbl8: [(pos: Int, value: Double)]?
        init(d: Data, rows: Int) { self.d = d; self.rows = rows }
    }
    struct Unit {
        var name: String; var entry: String; var total: Double?
        var tree: [[String]] = []
        var items: [[String]] = []
        var resources: [[String]] = []
    }

    public static func isZip(_ head: Data) -> Bool {
        head.count >= 4 && head.u8(0) == 0x50 && head.u8(1) == 0x4B
            && head.u8(2) == 3 && head.u8(3) == 4
    }
    /// 是否未加密 GBQ7：ZIP 内有 Overview.ini 与 GSPFiles/*.GSP。
    public static func isOpenGbq(_ data: Data) -> Bool {
        guard let zip = try? ZipReader(data: data) else { return false }
        var overview = false, gsp = false
        for n in zip.names {
            if n == "Overview.ini" { overview = true }
            if n.contains("GSPFiles/") && n.uppercased().hasSuffix(".GSP") { gsp = true }
        }
        return overview && gsp
    }

    // MARK: 基础扫描

    static func streams(_ data: Data) -> [Block] {
        var out: [Block] = []
        guard data.count > 2 else { return out }
        for i in 0..<(data.count - 2) {
            guard data.u8(i) == 0x78 else { continue }
            let b2 = data.u8(i + 1)
            guard b2 == 0x01 || b2 == 0x5E || b2 == 0x9C || b2 == 0xDA else { continue }
            if let dec = try? Inflate.zlib(data.subdata(in: i..<data.count),
                                           limit: 16 * 1024 * 1024, strict: false),
               dec.count >= 47 {
                out.append(Block(d: dec, rows: rowsOf(dec)))
            }
        }
        return out
    }
    static func rowsOf(_ b: Data) -> Int {
        guard b.count >= 47 else { return -1 }
        let tag = [UInt8]("_DATA_STREAM_".utf8)
        for i in 0..<tag.count {
            if b.u8(20 + i * 2) != tag[i] || b.u8(21 + i * 2) != 0 { return -1 }
        }
        return Int(b.i32le(12))
    }
    static func isText(_ s: String) -> Bool {
        let scalars = Array(s.unicodeScalars)
        if scalars.count == 1 {
            let o = scalars[0].value
            return (o >= 0x21 && o <= 0x7E) || (o >= 0x4E00 && o <= 0x9FFF)
        }
        for sc in scalars {
            let o = sc.value
            if o < 0x20 && sc != "\r" && sc != "\n" && sc != "\t" { return false }
            if (o >= 0xE000 && o <= 0xF8FF) || (o >= 0xD800 && o <= 0xDFFF) || o >= 0xFFF0 {
                return false
            }
        }
        return !scalars.isEmpty
    }
    static func stringFields(_ b: Block) -> [SF] {
        if let sf = b.sf { return sf }
        var out: [SF] = []
        let d = b.d, n = d.count
        var i = 47
        while i + 5 <= n {
            if d.u8(i) == 0 {
                let ln = Int(d.i32le(i + 1))
                if ln >= 1, ln <= 4000, i + 5 + ln * 2 <= n {
                    let bytes = d.subdata(in: (i + 5)..<(i + 5 + ln * 2))
                    if let s = String(data: bytes, encoding: .utf16LittleEndian),
                       s.unicodeScalars.count == ln {
                        let end = i + 5 + ln * 2
                        let nxt: UInt8 = end < n ? d.u8(end) : 0
                        if isText(s) && (nxt == 0 || nxt == 8 || nxt == 9) {
                            out.append(SF(pos: i, s: s))
                            i = end
                            continue
                        }
                    }
                }
            }
            i += 1
        }
        b.sf = out
        return out
    }
    static func dbl8Fields(_ b: Block) -> [(pos: Int, value: Double)] {
        if let v = b.dbl8 { return v }
        var out: [(Int, Double)] = []
        let d = b.d, n = d.count
        var i = 47
        while i + 9 <= n {
            if d.u8(i) == 8 {
                let v = d.doubleLE(i + 1)
                if !v.isNaN, abs(v) < 1e12, v == 0 || abs(v) > 1e-9,
                   abs(v * 100 - (v * 100).rounded()) < 1e-6 {
                    out.append((i, v))
                    i += 9
                    continue
                }
            }
            i += 1
        }
        b.dbl8 = out
        return out
    }
    static func firstDbl8After(_ b: Block, _ pos: Int) -> Double? {
        dbl8Fields(b).first { $0.pos > pos }?.value
    }

    // MARK: 各表提取

    static func titleTree(_ blocks: [Block]) -> [[String]] {
        var best: Block?
        for b in blocks where b.rows > 0 {
            if stringFields(b).contains(where: { $0.s == "整个项目" }) {
                if best == nil || b.rows > best!.rows { best = b }
            }
        }
        guard let best = best else { return [] }
        let sf = stringFields(best)
        var out: [[String]] = []
        for idx in 0..<sf.count {
            let s = sf[idx].s
            if s.count < 2 || fullMatch("[0-9a-fA-F]{32}", s)
                || fullMatch(#"0(\\\d+)+"#, s) || s == "0" { continue }
            var path = ""
            if idx + 1 < sf.count && fullMatch(#"0(\\\d+)+"#, sf[idx + 1].s) {
                path = sf[idx + 1].s
            }
            let amt = firstDbl8After(best, sf[idx].pos)
            out.append([s, path, amt.map { Fmt.moneyAlways($0) } ?? ""])
        }
        return out
    }

    static let unitHint = #"(m2|m3|100m|10m|台班|平方米|立方米|系统|个|套|台|项|kg|株|丛|樘|根|条|扇|块|组|点|户|间|处|座|km|^m$|^t$|m单线)"#
    static func isUnit(_ s: String) -> Bool {
        s.count <= 16 && regexContains(unitHint, s) && !fullMatch(#"[\d.]+"#, s)
    }
    static func isQty(_ s: String) -> Bool {
        fullMatch(#"-?[\d.]+"#, s) || s.contains("QDL")
    }

    static func quotaItems(_ b: Block) -> [[String]] {
        let sf = stringFields(b)
        var raw: [(pos: Int, code: String, name: String, unit: String, qty: String)] = []
        var i = 0
        while i < sf.count {
            if i + 5 < sf.count {
                let s = (0..<6).map { sf[i + $0].s }
                if isUnit(s[4]), isQty(s[5]), s[0].count >= 3,
                   s[1] == s[0] || s[1].hasPrefix(s[0]),
                   s[2] == s[3] || s[2].hasPrefix(s[3]) || s[2].contains(s[3]) {
                    raw.append((sf[i].pos, s[0], s[3], s[4], s[5]))
                    i += 6; continue
                }
            }
            if i + 4 < sf.count {
                let s = (0..<5).map { sf[i + $0].s }
                if s[1] == s[2], isUnit(s[3]), isQty(s[4]), s[0].count >= 2 {
                    raw.append((sf[i].pos, s[0], s[1], s[3], s[4]))
                    i += 5; continue
                }
            }
            if i + 3 < sf.count, fullMatch(#"\d{9}"#, sf[i].s), isUnit(sf[i + 2].s) {
                raw.append((sf[i].pos, sf[i].s, sf[i + 1].s, sf[i + 2].s, sf[i + 3].s))
                i += 4; continue
            }
            i += 1
        }
        let amounts = dbl8Fields(b)
        var out: [[String]] = []
        for j in 0..<raw.count {
            let pos = raw[j].pos
            let end = j + 1 < raw.count ? raw[j + 1].pos - 68 : b.d.count
            let vals = amounts.filter { $0.pos >= pos - 68 && $0.pos < end }.map { $0.value }
            let price = vals.isEmpty ? "" : Fmt.moneyAlways(vals[0])
            let amount = vals.count > 1 ? Fmt.moneyAlways(vals[1])
                : (vals.isEmpty ? "" : Fmt.moneyAlways(0))
            out.append([raw[j].code, raw[j].name, raw[j].unit, raw[j].qty, price, amount])
        }
        return out
    }
    static func quotaTable(_ blocks: [Block]) -> [[String]] {
        var best: [[String]] = []
        for b in blocks where b.rows > 0 {
            let items = quotaItems(b)
            if items.count > best.count { best = items }
        }
        return best
    }

    static func measureItems(_ blocks: [Block]) -> [[String]] {
        var best: [[String]] = []
        var bestSum = -1.0
        for b in blocks {
            let sf = stringFields(b)
            var items: [[String]] = []
            var seen = Set<String>()
            for idx in 0..<max(0, sf.count - 1) {
                let code = sf[idx].s
                guard fullMatch(#"\d{12}"#, code), !seen.contains(code) else { continue }
                let name = sf[idx + 1].s
                if name.count > 30 || fullMatch(#"\d+"#, name) { continue }
                guard let amt = firstDbl8After(b, sf[idx].pos) else { continue }
                var note = ""
                if idx + 2 < sf.count, sf[idx + 2].s.count > 10,
                   !sf[idx + 2].s.hasPrefix("_") {
                    note = sf[idx + 2].s
                }
                seen.insert(code)
                items.append([code, name, note, Fmt.moneyAlways(amt)])
            }
            let sum = items.reduce(0) { $0 + Fmt.parse($1[3]) }
            if sum > bestSum { bestSum = sum; best = items }
        }
        return best
    }

    static func projCost(_ bidBlocks: [Block]) -> [String: Double] {
        for b in bidBlocks {
            for f in stringFields(b) where f.s.contains("1200=") && f.s.contains(";") {
                var d: [String: Double] = [:]
                for part in f.s.split(separator: ";") {
                    if let eq = part.firstIndex(of: "=") {
                        let k = part[..<eq].trimmingCharacters(in: .whitespaces)
                        if let v = Double(part[part.index(after: eq)...]) { d[k] = v }
                    }
                }
                if d["903"] != nil && d["1200"] != nil { return d }
            }
        }
        return [:]
    }
    static func specItems(_ blocks: [Block]) -> [[String]] {
        var out: [[String]] = []
        for b in blocks {
            let sf = stringFields(b)
            var i = 0
            while i + 3 < sf.count {
                if fullMatch(#"\d{12}"#, sf[i].s),
                   sf[i + 3].s == "FBFX" || sf[i + 3].s == "CSXM" {
                    let path = sf[i + 2].s
                    let unit = path.split(separator: "/").last.map(String.init) ?? path
                    out.append([sf[i].s, sf[i + 1].s, unit])
                    i += 4
                } else { i += 1 }
            }
        }
        return out
    }
    static func resourceItems(_ blocks: [Block]) -> [[String]] {
        var best: [[String]] = []
        for b in blocks {
            let sf = stringFields(b)
            var items: [[String]] = []
            for idx in 0..<max(0, sf.count - 2) {
                let code = sf[idx].s
                guard fullMatch(#"\d{8,9}"#, code) else { continue }
                let name = sf[idx + 1].s
                var spec = "", unit = sf[idx + 2].s, upos = sf[idx + 2].pos
                if !isUnit(unit), idx + 3 < sf.count, isUnit(sf[idx + 3].s) {
                    spec = unit; unit = sf[idx + 3].s; upos = sf[idx + 3].pos
                }
                if !isUnit(unit) || name.count > 40 { continue }
                var price = ""
                var p = upos
                while p + 9 <= min(b.d.count, upos + 400) {
                    if b.d.u8(p) == 0 {
                        let v = b.d.doubleLE(p + 1)
                        if !v.isNaN, v > 0, v < 1e9 { price = Fmt.moneyAlways(v); break }
                    }
                    p += 1
                }
                items.append([code, name, spec, unit, price])
            }
            if items.count > best.count { best = items }
        }
        return best
    }

    // MARK: 主解析

    public static func parse(_ data: Data) throws -> Result {
        let zip = try ZipReader(data: data)
        var overview: [String: String] = [:]
        if let ov = try zip.read(named: "Overview.ini") {
            for line in ov.gbkString().split(whereSeparator: { $0 == "\n" || $0 == "\r" }) {
                if let eq = line.firstIndex(of: "=") {
                    overview[line[..<eq].trimmingCharacters(in: .whitespaces)] =
                        line[line.index(after: eq)...].trimmingCharacters(in: .whitespaces)
                }
            }
        }
        if overview["Encrypt"] == "1" {
            throw ViewerError.message("该 GBQ7 标记为加密（Encrypt=1），无法直接解析，"
                + "请在 GCCP7 中导出 Excel 后用本查看器打开。")
        }
        var entries: [String: Data] = [:]
        for n in zip.names where n.uppercased().hasSuffix(".GSP") {
            entries[n] = try zip.read(named: n)
        }
        var r = Result()
        r.project = overview["Description"] ?? ""
        r.total = Fmt.parse(overview["ProjectAmount"])

        let unitEntries = zip.names.filter {
            regexContains(#"(?i)GBQ_\d+\.GSP$"#, $0)
        }.sorted()
        var units: [Unit] = []
        for entry in unitEntries {
            let blocks = streams(entries[entry] ?? Data())
            var u = Unit(name: entry, entry: entry)
            var cnt: [String: Int] = [:]
            for b in blocks {
                for sf in stringFields(b)
                where !r.project.isEmpty && sf.s.hasPrefix(r.project + "-") && sf.s.count < 40 {
                    cnt[sf.s, default: 0] += 1
                }
            }
            if let best = cnt.max(by: { $0.value < $1.value }) { u.name = best.key }
            u.tree = titleTree(blocks)
            if let first = u.tree.first, !first[2].isEmpty { u.total = Fmt.parse(first[2]) }
            u.items = quotaTable(blocks)
            u.resources = resourceItems(blocks)
            units.append(u)
        }
        guard !units.isEmpty else {
            throw ViewerError.message("未加密 GBQ7 里没找到单位工程（GBQ_*.GSP），无法生成报表。")
        }

        var measure: [[String]] = []
        for n in zip.names where n.contains("BidEditor") {
            measure = measureItems(streams(entries[n] ?? Data()))
        }
        if measure.isEmpty {
            for entry in unitEntries {
                measure += measureItems(streams(entries[entry] ?? Data()))
            }
        }
        var bidBlocks: [Block] = []
        for n in zip.names where n == "Bid.GSP" || n.hasSuffix("/Bid.GSP") {
            bidBlocks = streams(entries[n] ?? Data())
        }
        let cost = projCost(bidBlocks)
        for b in bidBlocks {
            let sf = stringFields(b)
            for i in 0..<max(0, sf.count - 2) where sf[i].s == "BidderAmountUpper" {
                r.upper = sf[i + 2].s
            }
        }
        var specs: [[String]] = []
        for n in zip.names where n.contains("HistorySpec") {
            specs = specItems(streams(entries[n] ?? Data()))
        }
        r.sheets = buildSheets(r, overview, units, measure, cost, specs)
        return r
    }

    static func buildSheets(_ r: Result, _ overview: [String: String], _ units: [Unit],
                            _ measure: [[String]], _ cost: [String: Double],
                            _ specs: [[String]]) -> [ReportSheet] {
        var out: [ReportSheet] = []
        var rows: [[String]] = [
            ["工程名称", r.project],
            ["工程造价(元)", Fmt.moneyAlways(r.total)],
            ["大写", r.upper],
            ["地区", overview["Region"] ?? ""],
            ["文件版本", ((overview["Version"] ?? "") + " " + (overview["SP"] ?? ""))
                .trimmingCharacters(in: .whitespaces)],
            ["单位工程数", "\(units.count)"]
        ]
        for u in units {
            rows.append(["单位工程",
                         u.name + "　" + (u.total.map { Fmt.moneyAlways($0) } ?? "") + " 元"])
        }
        out.append(ReportSheet(name: "封面", cols: ["项目", "内容"], rows: rows))

        let fb = units.reduce(0) { $0 + ($1.total ?? 0) }
        let csSum = measure.reduce(0) { $0 + Fmt.parse($1[3]) }
        let cs = cost["1200"] ?? csSum
        let other = cost["1300"] ?? 0
        let gui = cost["800"] ?? 0
        let tax = cost["903"] ?? (r.total - fb - cs - other - gui)
        rows = [["1", "分部分项工程费", Fmt.moneyAlways(fb)]]
        for (i, u) in units.enumerated() {
            rows.append(["1.\(i + 1)", u.name,
                         u.total.map { Fmt.moneyAlways($0) } ?? ""])
        }
        rows.append(["2", "措施项目费", Fmt.moneyAlways(cs)])
        for (i, m) in measure.enumerated() {
            rows.append(["2.\(i + 1)", m[1], m[3]])
        }
        rows.append(["3", "其他项目费", Fmt.moneyAlways(other)])
        rows.append(["4", "规费", Fmt.moneyAlways(gui)])
        rows.append(["5", "税金", Fmt.moneyAlways(tax)])
        rows.append(["", "合计", Fmt.moneyAlways(r.total)])
        out.append(ReportSheet(name: "汇总表", cols: ["序号", "项目内容", "金额(元)"], rows: rows))

        rows = []
        for u in units {
            for t in u.tree {
                if t[0] == "整个项目" {
                    rows.append([u.name, "", t[2]])
                } else {
                    let depth = t[1].isEmpty ? 1
                        : t[1].filter { $0 == "\\" }.count
                    let indent = String(repeating: "　", count: max(0, depth - 1))
                    rows.append([indent + t[0], t[1], t[2]])
                }
            }
        }
        out.append(ReportSheet(name: "分部分项", cols: ["分部/清单节点", "路径", "合价(元)"], rows: rows))

        rows = []
        for u in units {
            let shortName = u.name.split(separator: "-").last.map(String.init) ?? u.name
            var sum = 0.0
            for it in u.items {
                rows.append([shortName] + it)
                sum += Fmt.parse(it[5])
            }
            rows.append([shortName, "", "小计", "", "", "", Fmt.moneyAlways(sum)])
        }
        out.append(ReportSheet(name: "定额子目",
                               cols: ["单位工程", "编码", "名称", "单位", "工程量", "单价(元)", "合价(元)"],
                               rows: rows))

        rows = []
        var mSum = 0.0
        for (i, m) in measure.enumerated() {
            rows.append(["\(i + 1)", m[0], m[1], m[2], m[3]])
            mSum += Fmt.parse(m[3])
        }
        rows.append(["", "", "合计", "", Fmt.moneyAlways(mSum)])
        out.append(ReportSheet(name: "措施项目",
                               cols: ["序号", "项目编码", "项目名称", "工作内容/说明", "金额(元)"],
                               rows: rows))

        if !specs.isEmpty {
            out.append(ReportSheet(name: "清单特征",
                                   cols: ["项目编码", "项目特征描述", "所属单位工程"], rows: specs))
        }
        rows = []
        for u in units {
            let shortName = u.name.split(separator: "-").last.map(String.init) ?? u.name
            for it in u.resources { rows.append([shortName] + it) }
        }
        if !rows.isEmpty {
            out.append(ReportSheet(name: "人材机",
                                   cols: ["单位工程", "编码", "名称", "规格", "单位", "预算价(元)"],
                                   rows: rows))
        }
        return out
    }
}
