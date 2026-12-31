import Foundation

/// 易达计价 .YQGMG 解析（只读查看用户自己的工程文件），移植自安卓 YidaParser.java。
/// 格式：文件头 \x0bQDMASTER1.0 + 变体 ZIP 容器：本地条目头 46 字节
/// ('PK3l' + 26 字节混淆字段 + CRC32/压缩长/原始长/文件名长小端 int32)
/// + 文件名 + raw deflate 数据。条目 report/report.dat 为标准 SQLite 报表库，
/// INFOLIST 的 YSMC 字段存 UTF-16LE 工程名。报表取自文件内 report.dat、不重算；
/// 若易达中改了数据未保存，报表可能不是最新（与安卓版一致）。
public enum YidaParser {
    public static func isYida(_ head: Data) -> Bool {
        head.count >= 12 && head.containsASCII("QDMASTER", inFirst: 12)
    }

    public static func entries(_ data: Data) throws -> [String: Data] {
        var out: [String: Data] = [:]
        guard data.count >= 46 else { return out }
        for s in 0...(data.count - 46) {
            guard data.u8(s) == 0x50, data.u8(s + 1) == 0x4B,
                  data.u8(s + 2) == 0x33, data.u8(s + 3) == 0x6C else { continue } // PK3l
            let comp = Int(data.u32le(s + 34))
            let uncomp = Int(data.u32le(s + 38))
            let nlen = Int(data.u32le(s + 42))
            guard nlen > 0, nlen <= 200, comp >= 0, uncomp >= 0,
                  s + 46 + nlen + comp <= data.count else { continue }
            let name = String(decoding: data.subdata(in: (s + 46)..<(s + 46 + nlen)),
                              as: UTF8.self)
            if comp == 0 { out[name] = Data(); continue }
            let payload = data.subdata(in: (s + 46 + nlen)..<(s + 46 + nlen + comp))
            do {
                out[name] = try Inflate.rawDeflate(payload, expectedSize: uncomp)
            } catch {
                throw ViewerError.message("易达条目解压失败：\(name)")
            }
        }
        return out
    }

    public static func projectName(_ entries: [String: Data]) -> String {
        guard let d = entries["INFOLIST"], d.count > 8 else { return "" }
        for i in 0...(d.count - 8) {
            guard d.u8(i) == 0x59, d.u8(i + 1) == 0x53,
                  d.u8(i + 2) == 0x4D, d.u8(i + 3) == 0x43 else { continue } // YSMC
            let llen = Int(d.u32le(i + 4))
            let vpos = i + 8 + llen
            guard vpos + 4 <= d.count else { return "" }
            let vlen = Int(d.u32le(vpos))
            guard vlen > 0, vpos + 4 + vlen <= d.count else { return "" }
            let bytes = d.subdata(in: (vpos + 4)..<(vpos + 4 + vlen))
            return String(data: bytes, encoding: .utf16LittleEndian) ?? ""
        }
        return ""
    }

    static func qty3(_ v: Double) -> String {
        // 三位小数四舍五入（半入），与易达导出一致
        let rounded = NSDecimalNumber(value: v).rounding(
            accordingToBehavior: NSDecimalNumberHandler(
                roundingMode: .plain, scale: 3, raiseOnExactness: false,
                raiseOnOverflow: false, raiseOnUnderflow: false,
                raiseOnDivideByZero: false))
        return String(format: "%.3f", rounded.doubleValue)
    }

    /// 从 report.dat (SQLite) 生成与易达导出一致的 6 张报表。
    public static func buildReports(reportData: Data) throws -> [ReportSheet] {
        let db = try SQLiteDB(data: reportData)
        var out: [ReportSheet] = []

        var rows: [[String]] = []
        for r in try db.query("select QId,名称,金额 from 汇总分析表") {
            if r[0].string == "5" { rows.append(["", "合  计", Fmt.money(r[2].double)]) }
            else { rows.append([r[0].string, r[1].string, Fmt.money(r[2].double)]) }
        }
        out.append(ReportSheet(name: "工程项目清单汇总表",
                               cols: ["序号", "项目内容", "金额(元)"], rows: rows))

        rows = []; var seq = 0
        for r in try db.query("select 类型,编码,名称,项目特征,单位,工程量,单价,合价 from 分部分项表") {
            let typ = r[0].string
            if typ == "单位工程" { continue }
            if typ == "分部" {
                rows.append(["", "", r[2].string, "", "", "", "", Fmt.money(r[7].double)])
            } else if typ == "小计" {
                rows.append(["", "", "合  计", "", "", "", "", Fmt.money(r[7].double)])
            } else {
                seq += 1
                rows.append(["\(seq)", r[1].string,
                             r[2].string.replacingOccurrences(of: "\n", with: ""),
                             r[3].string, r[4].string, r[5].string,
                             Fmt.money(r[6].double), Fmt.money(r[7].double)])
            }
        }
        out.append(ReportSheet(name: "分部分项工程项目清单计价表",
                               cols: ["序号", "项目编码", "项目名称", "项目特征描述", "计量单位",
                                      "工程量", "综合单价", "合价"], rows: rows))

        rows = []; seq = 0; var tot = 0.0
        for r in try db.query("select 编码,名称,工作内容,合价,备注 from 措施项目表") {
            tot += r[3].double; seq += 1
            rows.append(["\(seq)", r[0].string, r[1].string, r[2].string,
                         Fmt.money(r[3].double), r[4].string])
        }
        rows.append(["", "", "合  计", "", Fmt.money(tot), ""])
        out.append(ReportSheet(name: "措施项目清单计价表",
                               cols: ["序号", "项目编码", "项目名称", "工作内容", "价格(元)", "备注"],
                               rows: rows))

        rows = []; seq = 0
        for r in try db.query("select 名称,备注 from 其他项目表 where 序号 is not null") {
            seq += 1
            rows.append(["\(seq)", r[0].string, "", "", "", r[1].string])
        }
        rows.append(["", "合  计", "", "", "", ""])
        out.append(ReportSheet(name: "其他项目清单计价表",
                               cols: ["序号", "项目名称", "暂估(暂定)金额(元)", "结算(确定)金额(元)",
                                      "调整金额±(元)", "备注"], rows: rows))

        rows = []; seq = 0
        for r in try db.query("select 名称,取费基础,计算基数,费率,金额 from 规费税金表") {
            seq += 1
            rows.append(["\(seq)", r[0].string, r[1].string,
                         r[2].isNull ? "" : String(format: "%.3f", Fmt.parse(r[2].string)),
                         String(format: "%.2f", r[3].double), Fmt.money(r[4].double)])
        }
        out.append(ReportSheet(name: "增值税计价表",
                               cols: ["序号", "项目名称", "计算基础说明", "计算基础", "税率(%)", "金额(元)"],
                               rows: rows))

        rows = []; seq = 0
        for r in try db.query("select 编码,名称,规格,单位,总数量,除税编制价单价,除税编制价合价 from 设备材料表") {
            seq += 1
            rows.append(["\(seq)", r[0].string, r[1].string, r[2].string, r[3].string,
                         qty3(r[4].double), Fmt.money(r[5].double), Fmt.money(r[6].double)])
        }
        out.append(ReportSheet(name: "主要材料设备价格表",
                               cols: ["序号", "材料设备编码", "材料设备名称", "规格、型号等特殊要求",
                                      "单位", "数量", "除税单价(元)", "除税合价(元)"], rows: rows))
        return out
    }
}
