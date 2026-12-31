import SwiftUI

/// 报表表格页：横竖滚动、双指缩放 30%–200%（双击恢复 100%）、
/// 搜索过滤、浅色双色交替行 + 行分隔线、数值右对齐等宽数字。
/// 金额/工程量已在解析层格式化为两位小数。
struct SheetTableView: View {
    let sheet: ReportSheet
    @State private var search = ""
    @State private var scale: CGFloat = 1
    @GestureState private var pinch: CGFloat = 1
    @State private var shown = 500

    private var effectiveScale: CGFloat {
        min(2.0, max(0.3, scale * pinch))
    }
    private var filteredRows: [[String]] {
        let q = search.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty else { return sheet.rows }
        return sheet.rows.filter { row in
            row.contains { $0.lowercased().contains(q) }
        }
    }
    /// 每列宽度按内容估算（字符数），缩放时等比。
    private var columnWidths: [CGFloat] {
        var widths = sheet.cols.map { CGFloat(max(4, $0.count)) }
        for row in sheet.rows.prefix(300) {
            for (i, cell) in row.enumerated() where i < widths.count {
                let longest = cell.split(separator: "\n").map { $0.count }.max() ?? 0
                widths[i] = max(widths[i], CGFloat(longest))
            }
        }
        return widths.map { min(340, max(56, $0 * 15 + 20)) }
    }

    var body: some View {
        let rows = filteredRows
        let widths = columnWidths
        let fontSize = 14 * effectiveScale
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("\(sheet.rows.count) 行 × \(sheet.cols.count) 列")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer()
                Text("缩放 \(Int((effectiveScale * 100).rounded()))%（双指捏合 30%–200%，双击恢复）")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal)
            Text("显示 \(min(shown, rows.count)) / \(rows.count) 行")
                .font(.caption)
                .foregroundStyle(.secondary)
                .padding(.horizontal)

            ScrollView([.horizontal, .vertical]) {
                LazyVStack(alignment: .leading, spacing: 0) {
                    headerRow(widths: widths, fontSize: fontSize)
                    ForEach(Array(rows.prefix(shown).enumerated()), id: \.offset) { index, row in
                        dataRow(row, index: index, widths: widths, fontSize: fontSize)
                    }
                    if rows.count > shown {
                        Button("加载更多") { shown += 500 }
                            .padding()
                    }
                }
            }
            .background(Color.white)
            .simultaneousGesture(
                MagnificationGesture()
                    .updating($pinch) { value, state, _ in state = value }
                    .onEnded { value in
                        scale = min(2.0, max(0.3, scale * value))
                    }
            )
            .onTapGesture(count: 2) { scale = 1 }
        }
        .navigationTitle(sheet.name)
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $search, prompt: "搜索过滤当前表")
        .onChange(of: search) { _ in shown = 500 }
    }

    private func headerRow(widths: [CGFloat], fontSize: CGFloat) -> some View {
        HStack(spacing: 0) {
            ForEach(Array(sheet.cols.enumerated()), id: \.offset) { i, col in
                Text(col)
                    .font(.system(size: fontSize, weight: .bold))
                    .frame(width: widths[i] * effectiveScale, alignment: .leading)
                    .padding(.horizontal, 6 * effectiveScale)
                    .padding(.vertical, 7 * effectiveScale)
            }
        }
        .background(Color(red: 0.88, green: 0.93, blue: 0.97)) // 浅蓝表头
        .overlay(alignment: .bottom) {
            Rectangle().fill(Color(red: 0.83, green: 0.87, blue: 0.91)).frame(height: 1)
        }
    }

    private func dataRow(_ row: [String], index: Int,
                         widths: [CGFloat], fontSize: CGFloat) -> some View {
        HStack(spacing: 0) {
            ForEach(0..<sheet.cols.count, id: \.self) { i in
                let cell = i < row.count ? row[i] : ""
                Text(cell)
                    .font(.system(size: fontSize))
                    .monospacedDigit()
                    .frame(width: widths[i] * effectiveScale,
                           alignment: isNumeric(cell) ? .trailing : .leading)
                    .padding(.horizontal, 6 * effectiveScale)
                    .padding(.vertical, 6 * effectiveScale)
                    .textSelection(.enabled)
            }
        }
        // 浅色双色交替（白 / #EFF4F9），与安卓版一致
        .background(index % 2 == 0
                    ? Color.white
                    : Color(red: 0.94, green: 0.96, blue: 0.98))
        .overlay(alignment: .bottom) {
            Rectangle().fill(Color(red: 0.83, green: 0.87, blue: 0.91)).frame(height: 0.5)
        }
    }

    private func isNumeric(_ s: String) -> Bool {
        !s.isEmpty && Double(s) != nil
    }
}
