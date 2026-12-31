import Foundation

/// CSV 与 XLSX 基础查看（v0.1）：CSV 支持引号/内嵌换行/分隔符嗅探与 GBK；
/// XLSX = ZIP + XML 简易解析（sharedStrings/workbook/rels/sheet），
/// 不处理公式计算（取缓存值）、样式与日期格式，数值统一两位小数。
public enum CsvParser {
    public static func parse(_ data: Data, name: String) throws -> ReportSheet {
        var text = data.utf8OrGBK()
        if text.hasPrefix("\u{FEFF}") { text.removeFirst() }
        let delimiter = sniffDelimiter(text)
        var rows = parseRows(text, delimiter: delimiter)
        guard !rows.isEmpty else {
            throw ViewerError.message("CSV 文件是空的。")
        }
        if rows.count > 20001 { rows = Array(rows.prefix(20001)) }
        let cols = rows.removeFirst()
        let width = max(cols.count, rows.map { $0.count }.max() ?? 0)
        var header = cols
        while header.count < width { header.append("列\(header.count + 1)") }
        let body = rows.map { r -> [String] in
            var r = r.map { Fmt.numericText($0) }
            while r.count < width { r.append("") }
            return r
        }
        return ReportSheet(name: name, cols: header, rows: body)
    }

    static func sniffDelimiter(_ text: String) -> Character {
        let firstLine = text.prefix { $0 != "\n" }
        let counts: [(Character, Int)] = [",", ";", "\t"].map { c in
            (c, firstLine.filter { $0 == c }.count)
        }
        return counts.max { $0.1 < $1.1 }?.0 ?? ","
    }

    static func parseRows(_ text: String, delimiter: Character) -> [[String]] {
        var rows: [[String]] = []
        var row: [String] = []
        var field = ""
        var inQuotes = false
        var chars = Array(text)
        chars.append("\n") // 哨兵，确保最后一行入列
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if inQuotes {
                if c == "\"" {
                    if i + 1 < chars.count && chars[i + 1] == "\"" {
                        field.append("\""); i += 1
                    } else { inQuotes = false }
                } else { field.append(c) }
            } else if c == "\"" && field.isEmpty {
                inQuotes = true
            } else if c == delimiter {
                row.append(field); field = ""
            } else if c == "\n" || c == "\r" {
                if c == "\r" && i + 1 < chars.count && chars[i + 1] == "\n" { i += 1 }
                row.append(field); field = ""
                if !(row.count == 1 && row[0].isEmpty) { rows.append(row) }
                row = []
            } else {
                field.append(c)
            }
            i += 1
        }
        return rows
    }
}

public enum XlsxParser {
    public static func isXlsx(_ data: Data) -> Bool {
        guard GbqOpenParser.isZip(data), let zip = try? ZipReader(data: data) else {
            return false
        }
        return zip.entry(named: "xl/workbook.xml") != nil
    }

    public static func parse(_ data: Data) throws -> [ReportSheet] {
        let zip = try ZipReader(data: data)
        var shared: [String] = []
        if let ss = try zip.read(named: "xl/sharedStrings.xml") {
            shared = SharedStringsDelegate.parse(ss)
        }
        guard let wb = try zip.read(named: "xl/workbook.xml") else {
            throw ViewerError.message("xlsx 里没找到 xl/workbook.xml，可能选错了文件。")
        }
        let sheetRefs = WorkbookDelegate.parse(wb)
        var rels: [String: String] = [:]
        if let rel = try zip.read(named: "xl/_rels/workbook.xml.rels") {
            rels = RelsDelegate.parse(rel)
        }
        var out: [ReportSheet] = []
        for (name, rid) in sheetRefs {
            guard var target = rels[rid] else { continue }
            if target.hasPrefix("/") { target.removeFirst() }
            if !target.hasPrefix("xl/") { target = "xl/" + target }
            guard let sheetData = try zip.read(named: target) else { continue }
            var rows = SheetDelegate.parse(sheetData, shared: shared)
            if rows.count > 20001 { rows = Array(rows.prefix(20001)) }
            let width = rows.map { $0.count }.max() ?? 0
            var header: [String] = []
            if !rows.isEmpty { header = rows.removeFirst() }
            while header.count < width { header.append("列\(header.count + 1)") }
            let body = rows.map { r -> [String] in
                var r = r
                while r.count < width { r.append("") }
                return r
            }
            out.append(ReportSheet(name: name, cols: header, rows: body))
        }
        guard !out.isEmpty else {
            throw ViewerError.message("xlsx 里没找到工作表。")
        }
        return out
    }

    static func colIndex(_ ref: String) -> Int {
        var c = 0
        for ch in ref {
            if ch.isLetter {
                c = c * 26 + (Int(ch.uppercased().unicodeScalars.first!.value) - 64)
            } else { break }
        }
        return max(0, c - 1)
    }
}

// MARK: XMLParser delegates（关闭外部实体，防 XXE）

private func runXML(_ data: Data, _ delegate: XMLParserDelegate) {
    let parser = XMLParser(data: data)
    parser.delegate = delegate
    parser.shouldResolveExternalEntities = false
    _ = parser.parse()
}

private final class SharedStringsDelegate: NSObject, XMLParserDelegate {
    var items: [String] = []
    private var current: String?
    private var inText = false
    static func parse(_ data: Data) -> [String] {
        let d = SharedStringsDelegate(); runXML(data, d); return d.items
    }
    func parser(_ parser: XMLParser, didStartElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?,
                attributes attributeDict: [String: String]) {
        if elementName == "si" { current = "" }
        if elementName == "t" { inText = true }
    }
    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if inText { current? += string }
    }
    func parser(_ parser: XMLParser, didEndElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?) {
        if elementName == "t" { inText = false }
        if elementName == "si", let c = current { items.append(c); current = nil }
    }
}

private final class WorkbookDelegate: NSObject, XMLParserDelegate {
    var sheets: [(String, String)] = []
    static func parse(_ data: Data) -> [(String, String)] {
        let d = WorkbookDelegate(); runXML(data, d); return d.sheets
    }
    func parser(_ parser: XMLParser, didStartElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?,
                attributes attributeDict: [String: String]) {
        guard elementName == "sheet" else { return }
        let name = attributeDict["name"] ?? "工作表"
        let rid = attributeDict["r:id"]
            ?? attributeDict.first { $0.key.hasSuffix(":id") }?.value ?? ""
        sheets.append((name, rid))
    }
}

private final class RelsDelegate: NSObject, XMLParserDelegate {
    var rels: [String: String] = [:]
    static func parse(_ data: Data) -> [String: String] {
        let d = RelsDelegate(); runXML(data, d); return d.rels
    }
    func parser(_ parser: XMLParser, didStartElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?,
                attributes attributeDict: [String: String]) {
        guard elementName == "Relationship",
              let id = attributeDict["Id"], let target = attributeDict["Target"]
        else { return }
        rels[id] = target
    }
}

private final class SheetDelegate: NSObject, XMLParserDelegate {
    let shared: [String]
    var rows: [[String]] = []
    private var row: [Int: String]?
    private var cellType: String?
    private var cellRef: String?
    private var value = ""
    private var inValue = false
    init(shared: [String]) { self.shared = shared }
    static func parse(_ data: Data, shared: [String]) -> [[String]] {
        let d = SheetDelegate(shared: shared); runXML(data, d); return d.rows
    }
    func parser(_ parser: XMLParser, didStartElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?,
                attributes attributeDict: [String: String]) {
        switch elementName {
        case "row": row = [:]
        case "c":
            cellType = attributeDict["t"]; cellRef = attributeDict["r"]; value = ""
        case "v", "t": inValue = true
        default: break
        }
    }
    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if inValue { value += string }
    }
    func parser(_ parser: XMLParser, didEndElement elementName: String,
                namespaceURI: String?, qualifiedName qName: String?) {
        switch elementName {
        case "v", "t": inValue = false
        case "c":
            guard row != nil else { return }
            var v = value
            if cellType == "s" {
                if let idx = Int(v.trimmingCharacters(in: .whitespaces)),
                   idx >= 0, idx < shared.count { v = shared[idx] }
            } else if cellType == nil || cellType == "n" {
                v = Fmt.numericText(v)
            }
            let col = XlsxParser.colIndex(cellRef ?? "A")
            row?[col] = v
        case "row":
            guard let row = row else { return }
            let width = (row.keys.max() ?? -1) + 1
            var r = [String](repeating: "", count: max(width, 1))
            for (k, v) in row where k < r.count { r[k] = v }
            rows.append(r)
            self.row = nil
        default: break
        }
    }
}
