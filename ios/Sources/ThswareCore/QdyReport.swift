import Foundation

/// 预算书成品报表：从 Qdy 内部表生成封面/D.1/D.2/E.1/E.2/E.5（有总承包
/// 服务费时加 E.10）。逐项移植自安卓 Report.java，不重算造价，只取文件内金额。
public enum QdyReport {
    typealias Row = [String: String]

    static func load(_ data: Data, _ tables: [QdyTable]) throws -> [String: [Row]] {
        let wanted = ["TProjectInfo", "TFeeItem", "TXMJJ", "TCalculateInfo",
                      "TUnitProjectCostInfomation"]
        var m: [String: [Row]] = [:]
        for t in tables where wanted.contains(t.name) {
            m[t.name] = try QdyParser.loadRows(data, t).map { r in
                var d: Row = [:]
                for i in 0..<t.cols.count { d[t.cols[i]] = r[i] }
                return d
            }
        }
        return m
    }
    static func num(_ d: Row, _ k: String) -> Double { Fmt.parse(d[k]) }
    static func deleted(_ r: Row) -> Bool {
        let v = r["DelFlag"] ?? ""; return v == "1" || v == "是"
    }
    static func visible(_ r: Row) -> Bool {
        let v = r["Visible"] ?? "1"; return v == "1" || v == "是"
    }
    static func childrenMap(_ xm: [Row]) -> [String: [Row]] {
        var children: [String: [Row]] = [:]
        for r in xm { children[r["PID"] ?? "", default: []].append(r) }
        for k in children.keys {
            children[k]?.sort { num($0, "Sequence") < num($1, "Sequence") }
        }
        return children
    }

    public static func build(_ data: Data, _ tables: [QdyTable]) throws -> [ReportSheet] {
        let m = try load(data, tables)
        guard let proj = m["TProjectInfo"]?.first,
              let cost = m["TUnitProjectCostInfomation"]?.first,
              let xm = m["TXMJJ"], let feeItems = m["TFeeItem"] else {
            throw ViewerError.message("斯维尔文件缺少生成报表所需的内部表（TProjectInfo/TXMJJ 等），可在高级入口看原始表。")
        }
        let name = proj["Name"] ?? ""
        let total = num(proj, "MoneyTotal")
        var calc: [String: Row] = [:]
        for r in m["TCalculateInfo"] ?? [] { calc[r["OWNERID"] ?? ""] = r }
        let aqwm = num(cost, "AQWMSGF")
        let children = childrenMap(xm)
        var out: [ReportSheet] = []

        // 封面
        out.append(ReportSheet(name: "封面", cols: ["项目", "内容"], rows: [
            ["工程名称", name],
            ["建设单位", proj["JSName"] ?? ""],
            ["编制单位", proj["BDName"] ?? ""],
            ["造价(元)", Fmt.money(total)],
            ["其中安全文明施工费(元)", Fmt.money(aqwm)]
        ]))

        // D.1
        out.append(ReportSheet(
            name: "D.1 工程项目最高投标限价汇总表",
            cols: ["序号", "汇总内容", "金额(元)", "其中:安全文明施工费(元)", "暂估价(元)", "暂列金额(元)"],
            rows: [
                ["1", name, Fmt.money(total), Fmt.money(aqwm), "", ""],
                ["", "合计", Fmt.money(total), Fmt.money(aqwm), "", ""]
            ]))

        // D.2（分部分项下展开分部明细，与斯维尔导出一致）
        let root = xm.first { $0["Name"] == "整个工程" }
        var d2rows: [[String]] = []
        for r in feeItems {
            let code = r["Code"] ?? "", ord = r["OrderCode"] ?? ""
            if ord.isEmpty || code == "VZ_ZZJ" || code.hasPrefix("GQ") || code == "XS" { continue }
            d2rows.append([ord, r["Name"] ?? "", Fmt.money(num(r, "Fee")), ""])
            if ord == "1", let root = root {
                var idx = 0
                for c in children[root["ID"] ?? ""] ?? [] {
                    if deleted(c) || (c["ZMLX"] ?? "") != "1" { continue }
                    idx += 1
                    let cc = calc[c["ID"] ?? ""] ?? [:]
                    d2rows.append(["1.\(idx)", c["Name"] ?? "", Fmt.money(num(cc, "HJ")), ""])
                }
            }
        }
        d2rows.append(["", "合计", Fmt.money(total), ""])
        out.append(ReportSheet(name: "D.2 单位工程最高投标限价汇总表",
                               cols: ["序号", "汇总内容", "金额(元)", "其中:材料暂估价(元)"],
                               rows: d2rows))

        // E.1（清单可能挂在分部节点 ZMLX=1 下，递归遍历）
        let fb = root.flatMap { calc[$0["ID"] ?? ""] }.map { num($0, "HJ") } ?? 0
        var e1rows: [[String]] = [["", "", root?["Name"] ?? "整个工程", "", "", "", "",
                                   Fmt.money(fb), ""]]
        if let root = root { walkE1(root["ID"] ?? "", children, calc, &e1rows) }
        e1rows.append(["", "", "本页小计", "", "", "", "", Fmt.money(fb), ""])
        e1rows.append(["", "", "合计", "", "", "", "", Fmt.money(fb), ""])
        out.append(ReportSheet(
            name: "E.1 分部分项工程项目清单计价表",
            cols: ["序号", "项目编码", "项目名称", "项目特征描述", "计量单位", "工程量",
                   "综合单价(元)", "合价(元)", "其中:材料暂估合价(元)"],
            rows: e1rows))

        // E.2
        let feeRoot = xm.first {
            ($0["PID"] ?? "") == "0" && ($0["Name"] ?? "").contains("计价费率")
        }
        var e2rows: [[String]] = []
        if let feeRoot = feeRoot { walk(feeRoot["ID"] ?? "", "", children, calc, &e2rows) }
        e2rows.append(["", "", "合计", "", "", "", "", Fmt.money(num(cost, "CS_HJ"))])
        out.append(ReportSheet(
            name: "E.2 措施项目清单计价表",
            cols: ["序号", "项目编码", "项目名称", "工作内容", "计量单位", "工程量",
                   "综合单价(元)", "合价(元)"],
            rows: e2rows))

        // E.5
        var e5rows: [[String]] = []
        for r in feeItems where (r["Code"] ?? "") == "A4" {
            e5rows.append(["1", r["Name"] ?? "", r["Comment"] ?? "",
                           Fmt.money(num(r, "CalBase")), Fmt.qty(num(r, "Tariff")),
                           Fmt.money(num(r, "Fee"))])
            e5rows.append(["", "合计", "", "", "", Fmt.money(num(r, "Fee"))])
        }
        out.append(ReportSheet(name: "E.5 增值税计价表",
                               cols: ["序号", "项目名称", "计算基础说明", "计算基础(元)", "税率(%)", "金额(元)"],
                               rows: e5rows))

        // E.10 总承包服务费（有金额时才出表，与斯维尔导出一致）
        if let zcb = xm.first(where: {
            ($0["PID"] ?? "") == "0" && ($0["Name"] ?? "") == "总承包服务费"
        }), num(calc[zcb["ID"] ?? ""] ?? [:], "HJ") > 0 {
            var rows: [[String]] = []
            walkE10(zcb, "1", children, calc, &rows)
            rows.append(["", "合计", "", "",
                         Fmt.money(num(calc[zcb["ID"] ?? ""] ?? [:], "HJ")), ""])
            out.append(ReportSheet(name: "E.10 总承包服务费计价表",
                                   cols: ["序号", "项目名称", "计算基础(元)", "费率(%)", "金额(元)", "备注"],
                                   rows: rows))
        }
        return out
    }

    static func walkE10(_ r: Row, _ numStr: String, _ children: [String: [Row]],
                        _ calc: [String: Row], _ rows: inout [[String]]) {
        // 调用方传入根行本身；子行递归时同样先输出自身行（与安卓 walkE10 等价展开）
        let c = calc[r["ID"] ?? ""] ?? [:]
        let isRoot = numStr == "1"
        if isRoot {
            rows.append([numStr, r["Name"] ?? "", "", "", Fmt.money(num(c, "HJ")), ""])
        } else {
            let base = num(r, "CalBase"), tariff = num(r, "Tariff")
            let remarkRaw = r["GCLBDSRpt"] ?? ""
            rows.append([numStr, r["Name"] ?? "",
                         base > 0 ? Fmt.money(base) : "",
                         (tariff > 0 && tariff != 100) ? Fmt.qty(tariff) : "",
                         Fmt.money(num(c, "HJ")),
                         fullMatch("[0-9.]+", remarkRaw) ? "" : remarkRaw])
        }
        var idx = 0
        for child in children[r["ID"] ?? ""] ?? [] {
            if deleted(child) || !visible(child) { continue }
            idx += 1
            walkE10(child, "\(numStr).\(idx)", children, calc, &rows)
        }
    }

    static func walkE1(_ pid: String, _ children: [String: [Row]],
                       _ calc: [String: Row], _ rows: inout [[String]]) {
        for r in children[pid] ?? [] {
            if deleted(r) { continue }
            let zmlx = r["ZMLX"] ?? ""
            let c = calc[r["ID"] ?? ""] ?? [:]
            if zmlx == "1" { // 分部/章节节点
                rows.append(["", "", r["Name"] ?? "", "", "", "", "",
                             Fmt.money(num(c, "HJ")), ""])
                walkE1(r["ID"] ?? "", children, calc, &rows)
            } else if zmlx == "8" || !(r["OrdCode"] ?? "").isEmpty { // 清单项
                rows.append([r["OrdCode"] ?? "", r["Code"] ?? "", r["Name"] ?? "",
                             (r["XMTZ"] ?? "").replacingOccurrences(of: "\\n", with: "\n"),
                             r["DW"] ?? "", Fmt.qty(num(r, "GCL")),
                             Fmt.money(num(c, "DJ")), Fmt.money(num(c, "HJ")), ""])
            } else { // 未知中间节点：继续下钻
                walkE1(r["ID"] ?? "", children, calc, &rows)
            }
        }
    }

    static func walk(_ pid: String, _ prefix: String, _ children: [String: [Row]],
                     _ calc: [String: Row], _ rows: inout [[String]]) {
        var idx = 0
        for r in children[pid] ?? [] {
            if deleted(r) || !visible(r) { continue }
            idx += 1
            let numStr = prefix.isEmpty ? "\(idx)" : "\(prefix).\(idx)"
            let c = calc[r["ID"] ?? ""] ?? [:]
            rows.append([numStr, r["Code"] ?? "", r["Name"] ?? "", "", r["DW"] ?? "",
                         Fmt.qty(num(r, "GCL")), Fmt.money(num(c, "DJ")),
                         Fmt.money(num(c, "HJ"))])
            walk(r["ID"] ?? "", numStr, children, calc, &rows)
        }
    }
}
