# 清单查看器 iOS 版 v0.1

斯维尔清单查看器的 iOS 移植（SwiftUI，只读）。解析逻辑逐项移植自安卓版
`app/src/com/kan/thswareviewer/*.java` 与 `python/*.py`，不回写、不重算造价，
金额取文件内数值。作者 Kan（kanselina@usa.com），本工具仅供本人使用，不作商业用途。

## 工程结构

```
ios/
  Package.swift            解析核心 Swift Package（macOS 上 swift build / swift test 验证）
  project.yml              XcodeGen 工程定义（生成 ThswareViewer.xcodeproj，不进仓库）
  App/                     SwiftUI 界面 + Info.plist（UTI/文档类型声明）
    ThswareViewerApp.swift 入口
    ContentView.swift      文件选择(fileImporter)/分享打开(onOpenURL)/报表列表/关于
    SheetTableView.swift   表格横竖滚动+双指缩放30%–200%/搜索/双色交替行
  Sources/ThswareCore/     解析核心（与 App 同一 module 编译，故 App 不 import 它）
    Inflate.swift          zlib/raw deflate（Compression framework，见下说明）
    ZipReader.swift        最小 ZIP 读取（中央目录，store/deflate）
    QdyParser.swift        斯维尔 ThSware V3.0 .Qdy7/.Qdg7
    QdyReport.swift        封面/D.1/D.2/E.1/E.2/E.5/E.10
    YidaParser.swift       易达 .YQGMG（变体 ZIP + report.dat）
    SQLiteDB.swift         系统 SQLite3 C API 只读封装
    GbqOpenParser.swift    广联达未加密 .GBQ7（ZIP+GSP 表块）
    GbqParser.swift        广联达强加密识别 + 指引页（不破解）
    CsvXlsx.swift          csv / xlsx 基础查看
    DocumentLoader.swift   按文件头+扩展名分发
  Tests/ThswareCoreTests/  合成样本单元测试（不依赖真实工程文件）
.github/workflows/ios.yml  macos runner：swift test + 模拟器构建 + 未签名 IPA artifact
```

关于 zlib：Apple Compression framework 的 `COMPRESSION_ZLIB` 实际是 raw DEFLATE
（RFC 1951），不含 zlib 的 2 字节头与 Adler32 尾。`Inflate.swift` 对 zlib 流
（斯维尔表块、广联达 GSP 块）先剥 2 字节头再解，ZIP/易达条目本身是 raw deflate
直接解。无需手写 inflate。

## 完成范围（v0.1）

| 功能 | 状态 | 说明 |
|---|---|---|
| 斯维尔 .Qdy7 | ✅ 移植 | ThSware V3.0、XOR 8 字节密钥 `#@matrix`、全部表解析（样本 38 表）、封面/D.1/D.2/E.1/E.2/E.5/E.10、原始表高级入口 |
| 斯维尔 .Qdg7 | ✅ 移植 | 项目汇总 D.1 + 工程建设其他费 + 子单位列表，点进各子单位看报表 |
| 易达 .YQGMG | ✅ 移植 | 变体 ZIP 条目解压 + report.dat（SQLite3 C API）6 张报表；报表取自文件内、不重算，未保存的改动可能不是最新 |
| 广联达未加密 .GBQ7 | ✅ 移植 | ZIP + Overview.ini `Encrypt=0` + GSP 表块：封面/汇总/分部分项/定额子目/措施/清单特征/人材机；清单 12 位编码+综合单价逐项表不在明文块中（与安卓版相同局限） |
| 广联达强加密 .GBQ7 | ✅ 指引页 | 只识别头部 GUID/打码锁号并给导出 Excel 指引，不破解、不解析密文 |
| .xlsx | ⚠️ 基础 | ZIP+XML 简易解析：sharedStrings/多工作表/内联字符串/缓存值；不算公式、不处理样式与日期格式 |
| .csv | ✅ | 引号/内嵌换行/分隔符嗅探（`,` `;` Tab）/UTF-8 与 GBK |
| .xml / .mdb | ❌ 未移植 | 安卓版有，iOS v0.1 未做 |
| 导出 CSV/PDF | ❌ 未移植 | 安卓版有，iOS v0.1 未做（可长按选中单元格文本复制） |
| UI | ✅ | fileImporter 选文件、微信/文件 App 分享打开（Info.plist 声明 qdy7/qdg7/yqgmg/gbq7 的 UTI 与文档类型）、报表列表、表格横竖滚动、双指缩放 30%–200%（双击恢复 100%）、搜索过滤、浅色双色交替行+分隔线、数值两位小数、关于（v0.1/作者 Kan/kanselina@usa.com/声明） |
| App 图标 | ✅ | 与安卓版同一张橙色建筑图，1024×1024 全幅（`App/Assets.xcassets/AppIcon.appiconset/`）；PNG 另存一份 `icon-1024.png.b64` 文本，GitHub Actions 构建前自动还原 |

## 构建

### 方式一：GitHub Actions（无需 Mac）

推送后 `.github/workflows/ios.yml` 在 macos runner 上自动：
`swift test`（核心库）→ XcodeGen 生成工程 → 模拟器 `xcodebuild` →
真机未签名构建并打包 `ThswareViewer-unsigned.ipa` 作为 artifact。

**未签名 IPA 不能直接安装**，必须用自己的 Apple ID 重新签名（见下）。

### 方式二：本地 Mac + Xcode

```bash
brew install xcodegen
xcodegen generate --spec ios/project.yml --project ios
open ios/ThswareViewer.xcodeproj
# Xcode 里选自己的 Team（免费 Apple ID 即可），连 iPhone 点运行
swift test --package-path ios   # 只测解析核心
```

## 装到自己 iPhone 的三条路

1. **免费自签（7 天）**：免费 Apple ID 在 Xcode 里直装，或用 AltStore/Sideloadly
   给未签名 IPA 签名安装。签名 **7 天过期**，到期需重新签/刷新；免费账号同时
   最多装 3 个自签 App。适合自己用。
2. **TestFlight（99 美元/年）**：加入 Apple Developer Program（99 美元/年）后，
   可经 TestFlight 分发，构建有效期 90 天，可邀请他人测试。
3. **App Store**：同样需 99 美元/年开发者账号并过审；本工具定位仅供本人使用，
   不打算上架。

## 回归对照（与安卓/Python 版一致性）

解析逻辑为逐项移植，关键常量与算法与安卓版相同：XOR 密钥、表块 magic、
字段/行结构、报表取数表与筛选条件、易达 6 张报表 SQL、广联达锚点规则。
真实样本不进仓库（见根 .gitignore），以下为安卓版已验证的对照值，
iOS 版在有 Mac/真机时应逐项复核：

| 样本 | 对照值（安卓版已验证） |
|---|---|
| 斯维尔 .Qdy7 样本 | 38 张表、12,605 行；9 条分部分项清单编码/名称/单位/工程量及金额与对照 Excel 一致 |
| 第一生活区4栋外墙修补工程 .Qdy7 | 38 表解析成功，总价 24,406.07 元，清单 8 项 |
| 易达 248_2026.YQGMG | 与对照 Excel 逐项一致，工程总价 248,033.39 元 |
| 广联达未加密 .GBQ7 样本 | 「某训练场维护整修工程」总价 1,380,769.03 元，7 张报表内部自洽 |

桌面复核方法：`python3 python/qdy7_parser.py <文件.Qdy7>` 看表数/行数，
与 iOS 版高级入口的原始表列表对照；报表金额与安卓版同文件逐项对照。
单元测试（合成样本）覆盖：zlib 解压、合成 ThSware 表解析、强加密头部识别、
CSV、ZIP store 条目、数值格式化、易达文件头识别。

## 未验证项（如实说明）

- **无 Mac/真机验证**：本版源码在 Linux 上编写，未经 Xcode 编译与真机运行；
  首次验证靠 GitHub Actions 的 macos 构建与 `swift test`，可能需修编译问题。
- 微信分享打开链路（UTI 匹配、临时授权读取）未经真机验证。
- 双指缩放与 ScrollView 的手势共存效果未经真机验证。
- 各格式仅按安卓版已验证样本的逻辑移植；新样本（尤其广联达/易达变体）
  可能出现安卓版同样存在的解析偏差。
- 未签名 IPA 需自签后才能安装（见上），CI artifact 本身装不上。
