import Foundation

/// 最小 ZIP 读取（中央目录 + 本地头，store/deflate 两种方法）。
/// 用于 .Qdg7 内嵌包、未加密 .GBQ7、.xlsx。不支持 ZIP64 与加密条目。
public struct ZipReader {
    public struct Entry {
        public var name: String
        public var method: UInt16
        public var compressedSize: Int
        public var uncompressedSize: Int
        public var localOffset: Int
    }
    public let data: Data
    public let entries: [Entry]

    public init(data: Data) throws {
        self.data = data
        self.entries = try Self.parseCentralDirectory(data)
    }

    public func entry(named name: String) -> Entry? { entries.first { $0.name == name } }
    public var names: [String] { entries.map { $0.name } }

    public func read(_ entry: Entry) throws -> Data {
        let off = entry.localOffset
        guard off + 30 <= data.count, data.u32le(off) == 0x04034B50 else {
            throw ViewerError.message("ZIP 条目 \(entry.name) 本地头异常，文件可能损坏。")
        }
        let nameLen = Int(data.u16le(off + 26))
        let extraLen = Int(data.u16le(off + 28))
        let start = off + 30 + nameLen + extraLen
        guard start + entry.compressedSize <= data.count else {
            throw ViewerError.message("ZIP 条目 \(entry.name) 数据截断。")
        }
        let comp = data.subdata(in: start..<(start + entry.compressedSize))
        switch entry.method {
        case 0:
            return comp
        case 8:
            return try Inflate.rawDeflate(comp, expectedSize: entry.uncompressedSize)
        default:
            throw ViewerError.message("ZIP 条目 \(entry.name) 压缩方法 \(entry.method) 不支持。")
        }
    }

    public func read(named name: String) throws -> Data? {
        guard let e = entry(named: name) else { return nil }
        return try read(e)
    }

    private static func parseCentralDirectory(_ data: Data) throws -> [Entry] {
        // 从尾部找 EOCD（签名 PK\x05\x06），注释最长 64KB
        let searchStart = max(0, data.count - 65557)
        var eocd = -1
        if data.count >= 22 {
            var i = data.count - 22
            while i >= searchStart {
                if data.u32le(i) == 0x06054B50 { eocd = i; break }
                i -= 1
            }
        }
        guard eocd >= 0 else {
            throw ViewerError.message("不是有效的 ZIP 容器（找不到中央目录），文件可能损坏或未下载完整。")
        }
        let total = Int(data.u16le(eocd + 10))
        var pos = Int(data.u32le(eocd + 16))
        var out: [Entry] = []
        for _ in 0..<total {
            guard pos + 46 <= data.count, data.u32le(pos) == 0x02014B50 else {
                throw ViewerError.message("ZIP 中央目录异常，文件可能损坏。")
            }
            let method = data.u16le(pos + 10)
            let comp = Int(data.u32le(pos + 20))
            let uncomp = Int(data.u32le(pos + 24))
            let nameLen = Int(data.u16le(pos + 28))
            let extraLen = Int(data.u16le(pos + 30))
            let commentLen = Int(data.u16le(pos + 32))
            let localOff = Int(data.u32le(pos + 42))
            guard pos + 46 + nameLen <= data.count else {
                throw ViewerError.message("ZIP 条目名越界，文件可能损坏。")
            }
            let nameData = data.subdata(in: (pos + 46)..<(pos + 46 + nameLen))
            let name = nameData.utf8OrGBK()
            out.append(Entry(name: name, method: method, compressedSize: comp,
                             uncompressedSize: uncomp, localOffset: localOff))
            pos += 46 + nameLen + extraLen + commentLen
        }
        return out
    }
}
