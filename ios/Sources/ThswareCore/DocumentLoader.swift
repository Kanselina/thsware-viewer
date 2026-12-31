import Foundation

/// 文件分发：按文件头 + 扩展名识别格式（顺序与安卓 MainActivity.dispatch 一致）。
/// 只读解析，不回写、不重算造价。
public enum DocumentLoader {
    public static func load(data: Data, fileName: String) throws -> LoadedDocument {
        guard !data.isEmpty else {
            throw ViewerError.message("文件是空的（0 字节），可能还没下载完。")
        }
        let head = data.prefix(GbqParser.headerLen)
        let low = fileName.lowercased()

        if low.hasSuffix(".gbq7") || GbqParser.isGbq(head) {
            return try loadGbq(data: data, fileName: fileName, head: head)
        }
        if YidaParser.isYida(head) || low.hasSuffix(".yqgmg") {
            return try loadYida(data: data, fileName: fileName)
        }
        if QdyParser.isQdg(head) {
            return try loadQdg(data: data, fileName: fileName)
        }
        if QdyParser.isQdy(head) {
            return try loadQdy(data: data, fileName: fileName)
        }
        if low.contains(".qdy") || low.contains(".qdg") {
            throw ViewerError.message("不是斯维尔工程文件：文件头没有 ThSware Database 标识，"
                + "可能选错了文件、文件已损坏，或还没下载完整。")
        }
        if GbqOpenParser.isZip(head) && GbqOpenParser.isOpenGbq(data) {
            return try loadGbq(data: data, fileName: fileName, head: head)
        }
        if XlsxParser.isXlsx(data) {
            let sheets = try XlsxParser.parse(data)
            return LoadedDocument(title: stripExt(fileName),
                                  subtitle: "\(fileName)：\(sheets.count) 张工作表",
                                  sheets: sheets)
        }
        if low.hasSuffix(".csv") {
            let sheet = try CsvParser.parse(data, name: fileName)
            return LoadedDocument(title: stripExt(fileName), subtitle: fileName,
                                  sheets: [sheet])
        }
        if low.hasSuffix(".xls") {
            throw ViewerError.message("旧版 .xls 暂不支持，请另存为 .xlsx 后查看。")
        }
        throw ViewerError.message("这不是本查看器支持的计价文件。\n\n"
            + "支持：斯维尔 .Qdy7/.Qdg7、易达 .YQGMG、"
            + "广联达 .GBQ7（未加密可直接查看、强加密给指引），以及 .xlsx/.csv。")
    }

    static func stripExt(_ name: String) -> String {
        (name as NSString).deletingPathExtension
    }

    // MARK: 斯维尔单体工程

    static func loadQdy(data: Data, fileName: String) throws -> LoadedDocument {
        let tables = try QdyParser.listTables(data)
        var projName = ""
        if let t = tables.first(where: { $0.name == "TProjectInfo" && $0.rowCount > 0 }),
           let rows = try? QdyParser.loadRows(data, t), let r = rows.first,
           let i = t.cols.firstIndex(of: "Name") {
            projName = r[i]
        }
        let sheets = (try? QdyReport.build(data, tables)) ?? []
        return LoadedDocument(
            title: projName.isEmpty ? stripExt(fileName) : projName,
            subtitle: projName.isEmpty ? fileName : "工程：\(projName)",
            sheets: sheets, rawTables: tables, qdyData: data)
    }

    /// 点进 .Qdg7 的某个子单位工程。
    public static func loadUnit(_ unit: QdyUnit) throws -> LoadedDocument {
        let tables = try QdyParser.listTables(unit.data)
        let sheets = (try? QdyReport.build(unit.data, tables)) ?? []
        return LoadedDocument(
            title: unit.name,
            subtitle: "\(unit.name)\n造价 \(Fmt.moneyAlways(unit.total)) 元",
            sheets: sheets, rawTables: tables, qdyData: unit.data)
    }

    // MARK: 斯维尔项目工程（多子单位）

    static func loadQdg(data: Data, fileName: String) throws -> LoadedDocument {
        let project = try QdyParser.parseProject(data)
        let aq = project.units.reduce(0) { $0 + $1.aqwm }
        var d1: [[String]] = [
            ["1", project.name, Fmt.moneyAlways(project.total), Fmt.moneyAlways(aq), "", ""],
            ["1.1", project.name, Fmt.moneyAlways(project.total), Fmt.moneyAlways(aq), "", ""]
        ]
        for (i, u) in project.units.enumerated() {
            d1.append(["1.1.\(i + 1)", u.name, Fmt.moneyAlways(u.total),
                       Fmt.moneyAlways(u.aqwm), "", ""])
        }
        d1.append(["", "工程建设其他费", "", "", "", ""])
        d1.append(["", "设备及工器具购置费", "", "", "", ""])
        d1.append(["", "合计", Fmt.moneyAlways(project.total), Fmt.moneyAlways(aq), "", ""])
        var sheets = [ReportSheet(
            name: "D.1 工程项目最高投标限价汇总表",
            cols: ["序号", "汇总内容", "金额(元)", "其中:安全文明施工费(元)", "暂估价(元)", "暂列金额(元)"],
            rows: d1)]
        if !project.otherFee.isEmpty {
            sheets.append(ReportSheet(
                name: "工程建设其他费表",
                cols: ["序号", "项目名称", "工作内容", "计量单位", "工程量", "单价(元)", "合价(元)", "备注"],
                rows: project.otherFee + [["", "合计", "", "", "", "", "", ""]]))
        }
        return LoadedDocument(
            title: project.name.isEmpty ? stripExt(fileName) : project.name,
            subtitle: "项目：\(project.name)\n造价 \(Fmt.moneyAlways(project.total)) 元 · "
                + "\(project.units.count) 个子单位工程",
            sheets: sheets, units: project.units)
    }

    // MARK: 易达

    static func loadYida(data: Data, fileName: String) throws -> LoadedDocument {
        let entries = try YidaParser.entries(data)
        guard let report = entries["report/report.dat"], report.count >= 16,
              report.containsASCII("SQLite format 3", inFirst: 16) else {
            throw ViewerError.message("易达文件内没有 report/report.dat 报表库，无法生成报表"
                + "（可能需在易达里先计算/保存）")
        }
        let sheets = try YidaParser.buildReports(reportData: report)
        let proj = YidaParser.projectName(entries)
        var total = ""
        for sh in sheets where sh.name.contains("汇总") {
            for r in sh.rows where r.count > 2 && r[1].contains("计") && r[0].isEmpty {
                total = r[2]
            }
        }
        return LoadedDocument(
            title: proj.isEmpty ? stripExt(fileName) : proj,
            subtitle: (proj.isEmpty ? fileName : "工程：\(proj)")
                + (total.isEmpty ? "" : "\n造价 \(total) 元"),
            sheets: sheets)
    }

    // MARK: 广联达

    static func loadGbq(data: Data, fileName: String, head: Data) throws -> LoadedDocument {
        if GbqOpenParser.isZip(head) {
            do {
                let r = try GbqOpenParser.parse(data)
                return LoadedDocument(
                    title: r.project.isEmpty ? stripExt(fileName) : r.project,
                    subtitle: (r.project.isEmpty ? fileName : "工程：\(r.project)")
                        + "\n造价 \(Fmt.moneyAlways(r.total)) 元 · 广联达 GBQ7（未加密）",
                    sheets: r.sheets)
            } catch {
                throw ViewerError.message("\(error.localizedDescription)\n\n"
                    + "可在电脑上用广联达 GCCP7 打开该工程，导出 Excel（.xlsx）报表后用本查看器打开。")
            }
        }
        let info = GbqParser.parse(head: head, fileSize: data.count)
        return LoadedDocument(
            title: stripExt(fileName),
            subtitle: "\(fileName)\n广联达 GCCP7 工程文件 · \(GbqParser.fmtSize(data.count))",
            guideText: GbqParser.guideText(fileName: fileName, info: info))
    }
}
