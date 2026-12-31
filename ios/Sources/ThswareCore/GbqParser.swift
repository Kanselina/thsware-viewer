import Foundation

/// 广联达 GCCP7 强加密 .GBQ7：仅识别 + 指引，不解析密文（移植自安卓 GbqParser.java）。
/// 头部 468 字节为 XOR 0x20 混淆的定长字段，之后为强加密密文，
/// 无工程密码/加密锁无法解密，本查看器不尝试破解。
public enum GbqParser {
    public static let headerLen = 468
    static let guidOff = 0x28, guidLen = 38
    static let lockOff = 0xA8, lockMax = 32

    public struct Info {
        public var valid = false
        public var problem = ""
        public var guid = ""
        public var maskedLock = ""
        public var fileSize: Int = 0
    }

    static func xorChar(_ b: UInt8) -> Character {
        Character(UnicodeScalar(b ^ 0x20))
    }
    static func isHex(_ c: Character) -> Bool {
        ("0"..."9").contains(c) || ("a"..."f").contains(c) || ("A"..."F").contains(c)
    }
    static func guidShape(_ d: Data) -> Bool {
        guard d.count >= guidOff + guidLen else { return false }
        guard xorChar(d.u8(guidOff)) == "{",
              xorChar(d.u8(guidOff + guidLen - 1)) == "}" else { return false }
        for i in 1..<(guidLen - 1) {
            let c = xorChar(d.u8(guidOff + i))
            let dashPos = (i == 9 || i == 14 || i == 19 || i == 24)
            if dashPos ? c != "-" : !isHex(c) { return false }
        }
        return true
    }
    /// 是否像强加密 GBQ7：头部 32 位十六进制哈希 + GUID 字段同时成立才算。
    public static func isGbq(_ head: Data) -> Bool {
        guard head.count >= guidOff + guidLen else { return false }
        for i in 4..<36 where !isHex(xorChar(head.u8(i))) { return false }
        return guidShape(head)
    }
    public static func parse(head: Data, fileSize: Int) -> Info {
        var info = Info(fileSize: fileSize)
        if fileSize < headerLen || head.count < guidOff + guidLen {
            info.problem = "文件太短（\(fmtSize(fileSize))），不足 GBQ7 的 468 字节文件头，"
                + "可能选错了文件或文件已损坏/未下载完整。"
            return info
        }
        guard isGbq(head) else {
            info.problem = "文件头不符合广联达 GBQ7 的结构（未找到预期的 GUID 字段），"
                + "可能不是 GCCP7 工程文件，或文件已损坏。"
            return info
        }
        info.valid = true
        info.guid = String((0..<guidLen).map { xorChar(head.u8(guidOff + $0)) })
        if head.count > lockOff {
            var lock = ""
            for i in lockOff..<min(head.count, lockOff + lockMax) {
                let c = xorChar(head.u8(i))
                if c == "\0" || !(c.isLetter || c.isNumber || c == "-") { break }
                lock.append(c)
            }
            info.maskedLock = mask(lock)
        }
        return info
    }
    /// 打码：保留前 4 后 3（如 AI32****059）；太短则只留首尾各 1 位。
    static func mask(_ s: String) -> String {
        if s.count < 4 { return "" }
        if s.count <= 7 { return "\(s.first!)****\(s.last!)" }
        return "\(s.prefix(4))****\(s.suffix(3))"
    }
    public static func fmtSize(_ bytes: Int) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        if bytes < 1024 * 1024 { return String(format: "%.1f KB", Double(bytes) / 1024) }
        return String(format: "%.2f MB", Double(bytes) / 1048576)
    }

    /// 强加密指引页文本（与安卓版一致，不破解）。
    public static func guideText(fileName: String, info: Info) -> String {
        if !info.valid {
            return info.problem + "\n\n请确认选的是广联达 GCCP7 的 .GBQ7 工程文件，"
                + "且文件已完整下载/复制（当前大小 \(fmtSize(info.fileSize))）。"
        }
        var sb = "已识别为广联达 GCCP7 工程文件。\n\n"
        sb += "文件：\(fileName)\n大小：\(fmtSize(info.fileSize))\n工程 GUID：\(info.guid)\n"
        if !info.maskedLock.isEmpty {
            sb += "疑似加密锁号：\(info.maskedLock)（已打码）\n"
        }
        sb += "\n该格式强加密（文件头之后为密文），没有工程密码/加密锁无法直接查看清单内容，"
            + "本查看器不解析密文。\n\n怎么查看这个工程：\n"
            + "1. 在电脑上用广联达 GCCP7 打开该工程，导出 Excel（.xlsx）报表"
            + "（如分部分项清单计价表、单位工程汇总表等）；\n"
            + "2. 把导出的 .xlsx 传到手机，用本查看器打开即可查看、搜索；\n"
            + "3. 或者在 GCCP7 里另存为未加密格式（Encrypt=0），本查看器可直接解析报表。"
        return sb
    }
}
