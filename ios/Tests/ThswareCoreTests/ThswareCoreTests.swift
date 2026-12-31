import XCTest
@testable import ThswareCore

/// 核心解析单元测试：全部用合成样本，不依赖真实工程文件
/// （真实样本不进仓库，回归对照值见 ios/README.md）。
final class ThswareCoreTests: XCTestCase {

    // MARK: 格式化

    func testFmtNum() {
        XCTAssertEqual(Fmt.num(9.560199999999998), "9.56")
        XCTAssertEqual(Fmt.num(1), "1")
        XCTAssertEqual(Fmt.num(-0.001), "0")
        XCTAssertEqual(Fmt.money(0), "")
        XCTAssertEqual(Fmt.money(24406.07), "24406.07")
        XCTAssertEqual(Fmt.numericText("010101001001"), "010101001001") // 编码不丢前导零
        XCTAssertEqual(Fmt.numericText("1234.500"), "1234.5")
        XCTAssertEqual(Fmt.numericText("abc"), "abc")
    }

    // MARK: Inflate（zlib 存储块合成）

    /// 构造 zlib 流：2 字节头 + raw deflate 存储块 + Adler32。
    static func zlibStored(_ payload: [UInt8]) -> Data {
        var out: [UInt8] = [0x78, 0x01, 0x01]
        let len = UInt16(payload.count)
        out += [UInt8(len & 0xFF), UInt8(len >> 8),
                UInt8(~len & 0xFF), UInt8(~len >> 8)]
        out += payload
        var a = 1, b = 0
        for byte in payload { a = (a + Int(byte)) % 65521; b = (b + a) % 65521 }
        let adler = UInt32(b << 16 | a)
        out += [UInt8(adler >> 24), UInt8(adler >> 16 & 0xFF),
                UInt8(adler >> 8 & 0xFF), UInt8(adler & 0xFF)]
        return Data(out)
    }

    func testInflateZlib() throws {
        let payload = [UInt8]("ThSware 清单查看器 inflate 测试".utf8)
        let data = try Inflate.zlib(Self.zlibStored(payload),
                                    expectedSize: payload.count)
        XCTAssertEqual([UInt8](data), payload)
    }

    // MARK: 斯维尔 Qdy 合成文件（1 张表）

    static func xorEncode(_ s: String) -> [UInt8] {
        let key = [UInt8]("#@matrix".utf8)
        return [UInt8](s.utf8).enumerated().map { $0.element ^ key[$0.offset % 8] }
    }
    static func u32(_ v: Int) -> [UInt8] {
        [UInt8(v & 0xFF), UInt8(v >> 8 & 0xFF), UInt8(v >> 16 & 0xFF), UInt8(v >> 24 & 0xFF)]
    }

    /// 合成 ThSware 文件：一张表 TDemo(ID double=1, Name string="测试工程")，1 行。
    static func syntheticQdy() -> Data {
        // 表体：15 字节头 + 2 个字段定义(各33) + u32 行数 + 1 行
        var body: [UInt8] = [UInt8](repeating: 0, count: 15)
        for (type, name) in [(2, "ID"), (4, "Name")] {
            var field: [UInt8] = [0x70, UInt8(type), UInt8(name.count)]
            field += xorEncode(name)
            field += [UInt8](repeating: 0, count: 33 - field.count)
            body += field
        }
        body += u32(1) // 行数
        let rowStart = body.count
        // 行：0x72 + u32 下一行偏移 + double(1.0) + u32 长 + 编码字符串
        let nameBytes = xorEncode("测试工程")
        let rowLen = 5 + 8 + 4 + nameBytes.count
        body += [0x72] + u32(rowStart + rowLen)
        var one = 1.0
        body += withUnsafeBytes(of: &one) { [UInt8]($0) } // 小端机器
        body += u32(nameBytes.count) + nameBytes

        // 表块：magic + u32 解压大小 + u8 表名长 + 编码表名 + zlib
        let tableName = xorEncode("TDemo")
        var block: [UInt8] = [0xAD, 0xE7, 0xFC, 0x77] + u32(body.count)
            + [UInt8(tableName.count)] + tableName
        block += [UInt8](zlibStored(body))

        // 文件头：偏移1 "ThSware Database V3.0"，偏移72 表数，76 起目录
        var file = [UInt8](repeating: 0, count: 76 + 8)
        let magic = [UInt8]("ThSware Database V3.0".utf8)
        file.replaceSubrange(1..<(1 + magic.count), with: magic)
        file.replaceSubrange(72..<76, with: u32(1))
        file.replaceSubrange(76..<80, with: u32(file.count))
        file.replaceSubrange(80..<84, with: u32(block.count))
        file += block
        return Data(file)
    }

    func testQdySynthetic() throws {
        let data = Self.syntheticQdy()
        XCTAssertTrue(QdyParser.isQdy(data.prefix(64)))
        let tables = try QdyParser.listTables(data)
        XCTAssertEqual(tables.count, 1)
        XCTAssertEqual(tables[0].name, "TDemo")
        XCTAssertEqual(tables[0].cols, ["ID", "Name"])
        XCTAssertEqual(tables[0].rowCount, 1)
        let rows = try QdyParser.loadRows(data, tables[0])
        XCTAssertEqual(rows, [["1", "测试工程"]])
    }

    // MARK: 广联达强加密识别

    func testGbqStrongHeader() {
        var head = [UInt8](repeating: 0x20, count: 468) // XOR 0x20 后为空格填充
        func put(_ s: String, at off: Int) {
            for (i, b) in [UInt8](s.utf8).enumerated() { head[off + i] = b ^ 0x20 }
        }
        put("0123456789abcdef0123456789abcdef", at: 4)
        put("{12345678-1234-1234-1234-123456789ABC}", at: 0x28)
        put("AI32XXXXX059", at: 0xA8)
        let data = Data(head)
        XCTAssertTrue(GbqParser.isGbq(data))
        let info = GbqParser.parse(head: data, fileSize: 1024)
        XCTAssertTrue(info.valid)
        XCTAssertEqual(info.guid, "{12345678-1234-1234-1234-123456789ABC}")
        XCTAssertEqual(info.maskedLock, "AI32****059")
        XCTAssertFalse(GbqParser.isGbq(Data(repeating: 0, count: 468)))
    }

    // MARK: CSV / ZIP

    func testCsv() throws {
        let csv = "编码,名称,金额\n0101,\"土方,开挖\",1234.5\n0102,回填,0\n"
        let sheet = try CsvParser.parse(Data(csv.utf8), name: "t.csv")
        XCTAssertEqual(sheet.cols, ["编码", "名称", "金额"])
        XCTAssertEqual(sheet.rows.count, 2)
        XCTAssertEqual(sheet.rows[0][1], "土方,开挖")
        XCTAssertEqual(sheet.rows[0][2], "1234.5")
    }

    func testZipStoreEntry() throws {
        // 合成 ZIP：一个 store 条目 a.txt = "hello"
        let name = [UInt8]("a.txt".utf8)
        let payload = [UInt8]("hello".utf8)
        var zip: [UInt8] = []
        zip += Self.u32(0x04034B50) + [20, 0, 0, 0, 0, 0, 0, 0, 0, 0]
        zip += Self.u32(0) + Self.u32(payload.count) + Self.u32(payload.count)
        zip += [UInt8(name.count), 0, 0, 0] + name + payload
        let cdStart = zip.count
        zip += Self.u32(0x02014B50) + [UInt8](repeating: 0, count: 42 - 4)
        // 上面占位后修正关键字段：方法(10) 压缩长(20) 原始长(24) 名长(28) 本地偏移(42)
        func setU16(_ off: Int, _ v: Int) {
            zip[cdStart + off] = UInt8(v & 0xFF); zip[cdStart + off + 1] = UInt8(v >> 8 & 0xFF)
        }
        func setU32(_ off: Int, _ v: Int) {
            for i in 0..<4 { zip[cdStart + off + i] = UInt8(v >> (8 * i) & 0xFF) }
        }
        setU32(20, payload.count); setU32(24, payload.count); setU16(28, name.count)
        zip += name
        let cdSize = zip.count - cdStart
        zip += Self.u32(0x06054B50) + [0, 0, 0, 0, 1, 0, 1, 0]
        zip += Self.u32(cdSize) + Self.u32(cdStart) + [0, 0]

        let reader = try ZipReader(data: Data(zip))
        XCTAssertEqual(reader.names, ["a.txt"])
        XCTAssertEqual(try reader.read(named: "a.txt"), Data(payload))
    }

    func testYidaDetection() {
        var head: [UInt8] = [0x0B] + [UInt8]("QDMASTER1.0".utf8)
        head += [UInt8](repeating: 0, count: 16)
        XCTAssertTrue(YidaParser.isYida(Data(head)))
        XCTAssertFalse(YidaParser.isYida(Data(repeating: 0, count: 32)))
    }
}
