import SwiftUI
import UniformTypeIdentifiers

extension UTType {
    // 与 Info.plist UTExportedTypeDeclarations 一致
    static let qdy7 = UTType(importedAs: "com.kan.thswareviewer.qdy7")
    static let qdg7 = UTType(importedAs: "com.kan.thswareviewer.qdg7")
    static let yqgmg = UTType(importedAs: "com.kan.thswareviewer.yqgmg")
    static let gbq7 = UTType(importedAs: "com.kan.thswareviewer.gbq7")
    static let xlsx = UTType(filenameExtension: "xlsx") ?? .data
}

struct ContentView: View {
    @State private var document: LoadedDocument?
    @State private var status = "未打开文件"
    @State private var importing = false
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var showAbout = false
    @State private var showRawTables = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("斯维尔清单查看器")
                            .font(.title2.bold())
                        Text("直接打开斯维尔工程文件 .Qdy7/.Qdg7 与易达计价文件 .YQGMG 查看预算书报表（只读），也可打开 .xlsx/.csv；广联达 .GBQ7 未加密版可直接查看报表，强加密版给出导出指引。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Button {
                        importing = true
                    } label: {
                        Label("选择文件 (.Qdy/.Qdg/.YQGMG/.GBQ7/.xlsx/.csv)",
                              systemImage: "folder")
                    }
                    Text(status)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                if let doc = document {
                    if let guide = doc.guideText {
                        Section("广联达 GCCP7 工程文件 (.GBQ7)") {
                            Text(guide)
                                .font(.body)
                                .textSelection(.enabled)
                            Button("选择导出的 Excel (.xlsx) 打开") { importing = true }
                        }
                    }
                    if !doc.sheets.isEmpty {
                        Section(doc.units.isEmpty ? "报表" : "项目汇总") {
                            ForEach(doc.sheets) { sheet in
                                NavigationLink {
                                    SheetTableView(sheet: sheet)
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(sheet.name)
                                        Text("\(sheet.rows.count) 行")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                    }
                    if !doc.units.isEmpty {
                        Section("子单位工程") {
                            ForEach(doc.units) { unit in
                                NavigationLink {
                                    UnitView(unit: unit)
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(shortUnitName(unit.name, project: doc.title))
                                        Text("造价 \(Fmt.moneyAlways(unit.total)) 元")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                    }
                    if !doc.rawTables.isEmpty, let data = doc.qdyData {
                        Section {
                            DisclosureGroup("高级：原始数据表", isExpanded: $showRawTables) {
                                ForEach(doc.rawTables) { table in
                                    NavigationLink {
                                        RawTableView(data: data, table: table)
                                    } label: {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(table.name)
                                            Text("\(table.rowCount) 行 × \(table.cols.count) 字段")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("清单查看器")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关于") { showAbout = true }
                }
            }
            .overlay {
                if loading {
                    ProgressView("正在打开…")
                        .padding(24)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
                }
            }
            .fileImporter(isPresented: $importing,
                          allowedContentTypes: [.qdy7, .qdg7, .yqgmg, .gbq7,
                                                .xlsx, .commaSeparatedText, .data],
                          allowsMultipleSelection: false) { result in
                switch result {
                case .success(let urls):
                    if let url = urls.first { open(url) }
                case .failure(let error):
                    errorMessage = "选择文件失败：\(error.localizedDescription)"
                }
            }
            .onOpenURL { url in
                // 微信/文件 App 里点文件「用其他应用打开」→ 本查看器
                open(url)
            }
            .alert("打开失败", isPresented: Binding(
                get: { errorMessage != nil },
                set: { if !$0 { errorMessage = nil } })) {
                Button("知道了", role: .cancel) { errorMessage = nil }
            } message: {
                Text(errorMessage ?? "")
            }
            .alert("关于", isPresented: $showAbout) {
                Button("确定", role: .cancel) {}
            } message: {
                Text("斯维尔清单查看器 v0.1 (iOS)\n\n作者：Kan\n作者邮箱：kanselina@usa.com\n\n本工具仅供本人使用，不作商业用途。")
            }
        }
    }

    private func shortUnitName(_ name: String, project: String) -> String {
        if name.hasPrefix(project + "-") {
            return String(name.dropFirst(project.count + 1))
        }
        if name.hasPrefix(project) {
            var rest = String(name.dropFirst(project.count))
            if rest.hasPrefix("-") { rest.removeFirst() }
            return rest.isEmpty ? name : rest
        }
        return name
    }

    private func open(_ url: URL) {
        loading = true
        status = "正在打开：\(url.lastPathComponent) …"
        Task {
            do {
                let doc = try await Task.detached(priority: .userInitiated) {
                    () throws -> LoadedDocument in
                    let scoped = url.startAccessingSecurityScopedResource()
                    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                    let data = try Data(contentsOf: url)
                    return try DocumentLoader.load(data: data,
                                                   fileName: url.lastPathComponent)
                }.value
                document = doc
                status = doc.subtitle
                showRawTables = false
            } catch {
                status = "打开失败：\(url.lastPathComponent)"
                errorMessage = error.localizedDescription
            }
            loading = false
        }
    }
}

/// .Qdg7 子单位工程页：进入时生成该子单位报表。
struct UnitView: View {
    let unit: QdyUnit
    @State private var document: LoadedDocument?
    @State private var errorMessage: String?

    var body: some View {
        Group {
            if let doc = document {
                List {
                    Section {
                        Text(doc.subtitle)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Section("预算书报表") {
                        ForEach(doc.sheets) { sheet in
                            NavigationLink {
                                SheetTableView(sheet: sheet)
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(sheet.name)
                                    Text("\(sheet.rows.count) 行")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    if !doc.rawTables.isEmpty, let data = doc.qdyData {
                        Section {
                            DisclosureGroup("高级：原始数据表") {
                                ForEach(doc.rawTables) { table in
                                    NavigationLink {
                                        RawTableView(data: data, table: table)
                                    } label: {
                                        Text("\(table.name)（\(table.rowCount) 行）")
                                    }
                                }
                            }
                        }
                    }
                }
            } else if let errorMessage = errorMessage {
                VStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle")
                    Text("打开失败").font(.headline)
                    Text(errorMessage).foregroundStyle(.secondary)
                }
                .padding()
            } else {
                ProgressView("正在生成报表…")
            }
        }
        .navigationTitle(unit.name)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            do {
                document = try await Task.detached(priority: .userInitiated) {
                    try DocumentLoader.loadUnit(unit)
                }.value
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

/// 斯维尔原始表页（高级入口）：按需加载行。
struct RawTableView: View {
    let data: Data
    let table: QdyTable
    @State private var sheet: ReportSheet?
    @State private var errorMessage: String?

    var body: some View {
        Group {
            if let sheet = sheet {
                SheetTableView(sheet: sheet)
            } else if let errorMessage = errorMessage {
                VStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle")
                    Text("读取失败").font(.headline)
                    Text(errorMessage).foregroundStyle(.secondary)
                }
                .padding()
            } else {
                ProgressView("正在读取 \(table.name) …")
            }
        }
        .task {
            do {
                let rows = try await Task.detached(priority: .userInitiated) {
                    try QdyParser.loadRows(data, table)
                }.value
                sheet = ReportSheet(name: table.name, cols: table.cols, rows: rows)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}
