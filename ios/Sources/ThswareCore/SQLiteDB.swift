import Foundation
import SQLite3

/// 系统 SQLite3 C API 的最小只读封装（易达 report.dat 报表库）。
/// 数据库字节先落临时文件再以只读方式打开，查完即删。
public enum SQLiteValue {
    case null
    case text(String)
    case double(Double)
    public var string: String {
        switch self {
        case .null: return ""
        case .text(let s): return s
        case .double(let v): return Fmt.num(v)
        }
    }
    public var double: Double {
        switch self {
        case .null: return 0
        case .text(let s): return Double(s) ?? 0
        case .double(let v): return v
        }
    }
    public var isNull: Bool { if case .null = self { return true }; return false }
}

public final class SQLiteDB {
    private var db: OpaquePointer?
    private let tempURL: URL

    public init(data: Data) throws {
        tempURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("thsware-\(UUID().uuidString).db")
        try data.write(to: tempURL)
        var handle: OpaquePointer?
        let rc = sqlite3_open_v2(tempURL.path, &handle, SQLITE_OPEN_READONLY, nil)
        guard rc == SQLITE_OK, let handle = handle else {
            try? FileManager.default.removeItem(at: tempURL)
            throw ViewerError.message("报表库打开失败（SQLite 错误 \(rc)）。")
        }
        db = handle
    }
    deinit {
        if let db = db { sqlite3_close(db) }
        try? FileManager.default.removeItem(at: tempURL)
    }

    public func query(_ sql: String) throws -> [[SQLiteValue]] {
        guard let db = db else { throw ViewerError.message("报表库已关闭。") }
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, let stmt = stmt else {
            let msg = String(cString: sqlite3_errmsg(db))
            throw ViewerError.message("报表查询失败：\(msg)")
        }
        defer { sqlite3_finalize(stmt) }
        var rows: [[SQLiteValue]] = []
        while true {
            let rc = sqlite3_step(stmt)
            if rc == SQLITE_DONE { break }
            guard rc == SQLITE_ROW else {
                throw ViewerError.message("报表读取失败（SQLite 错误 \(rc)）。")
            }
            let n = sqlite3_column_count(stmt)
            var row: [SQLiteValue] = []
            for i in 0..<n {
                switch sqlite3_column_type(stmt, i) {
                case SQLITE_NULL:
                    row.append(.null)
                case SQLITE_FLOAT, SQLITE_INTEGER:
                    row.append(.double(sqlite3_column_double(stmt, i)))
                default:
                    if let c = sqlite3_column_text(stmt, i) {
                        row.append(.text(String(cString: c)))
                    } else {
                        row.append(.null)
                    }
                }
            }
            rows.append(row)
        }
        return rows
    }
}
