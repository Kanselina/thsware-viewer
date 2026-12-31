import Foundation
import Compression

/// zlib / raw deflate 解压。
///
/// 说明：Apple Compression framework 的 `COMPRESSION_ZLIB` 实际是
/// raw DEFLATE（RFC 1951），不含 zlib 的 2 字节头与 Adler32 尾。
/// 因此 zlib 流（斯维尔表块、广联达 GSP 块）先剥掉 2 字节头再解；
/// ZIP 条目与易达条目本身就是 raw deflate，直接解。
/// 无需手写 inflate，系统框架即完成全部解压。
public enum Inflate {
    /// 解压 zlib 流。strict=true 时要求完整解出 expectedSize（斯维尔表块）；
    /// strict=false 时容忍截断、返回已解出的部分（广联达块扫描，与安卓行为一致）。
    public static func zlib(_ data: Data, expectedSize: Int? = nil,
                            limit: Int = 512 * 1024 * 1024,
                            strict: Bool = true) throws -> Data {
        var payload = data
        if data.count >= 2 {
            let cmf = data.u8(0), flg = data.u8(1)
            if (cmf & 0x0F) == 8 && (UInt16(cmf) << 8 | UInt16(flg)) % 31 == 0 {
                payload = data.dropFirst(2)
            }
        }
        return try rawDeflate(payload, expectedSize: expectedSize, limit: limit, strict: strict)
    }

    public static func rawDeflate(_ data: Data, expectedSize: Int? = nil,
                                  limit: Int = 512 * 1024 * 1024,
                                  strict: Bool = true) throws -> Data {
        if data.isEmpty {
            if strict && (expectedSize ?? 0) > 0 {
                throw ViewerError.message("压缩数据为空，解压不完整。")
            }
            return Data()
        }
        var stream = compression_stream(
            dst_ptr: UnsafeMutablePointer<UInt8>(bitPattern: 1)!,
            dst_size: 0, src_ptr: UnsafePointer<UInt8>(bitPattern: 1)!, src_size: 0,
            state: nil)
        let initStatus = compression_stream_init(&stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB)
        guard initStatus != COMPRESSION_STATUS_ERROR else {
            throw ViewerError.message("解压初始化失败。")
        }
        defer { compression_stream_destroy(&stream) }

        var out = Data()
        if let e = expectedSize { out.reserveCapacity(e) }
        let chunkSize = 65536
        var dst = [UInt8](repeating: 0, count: chunkSize)

        let result: Result<Data, Error> = data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return .success(Data()) }
            stream.src_ptr = base.assumingMemoryBound(to: UInt8.self)
            stream.src_size = data.count
            while true {
                var produced = 0
                var status = COMPRESSION_STATUS_OK
                dst.withUnsafeMutableBufferPointer { buf in
                    stream.dst_ptr = buf.baseAddress!
                    stream.dst_size = chunkSize
                    status = compression_stream_process(&stream, 0)
                    produced = chunkSize - stream.dst_size
                }
                if produced > 0 {
                    out.append(contentsOf: dst[0..<produced])
                    if out.count > limit {
                        return .failure(ViewerError.message("解压后数据过大（超过 \(limit) 字节），文件可能损坏。"))
                    }
                }
                if status == COMPRESSION_STATUS_END { break }
                if status == COMPRESSION_STATUS_ERROR {
                    if !strict && !out.isEmpty { break }
                    return .failure(ViewerError.message("压缩数据异常，解压失败。"))
                }
                // status == OK：输入耗尽但流未结束 = 截断
                if stream.src_size == 0 && produced == 0 {
                    if !strict && !out.isEmpty { break }
                    return .failure(ViewerError.message("压缩数据截断，解压不完整（\(out.count) 字节）。"))
                }
                if let e = expectedSize, out.count >= e { break }
            }
            return .success(out)
        }
        let data2 = try result.get()
        if strict, let e = expectedSize, data2.count != e {
            throw ViewerError.message("解压不完整（\(data2.count)/\(e) 字节）。")
        }
        return data2
    }
}
