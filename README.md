# 斯维尔清单查看器（THSware Viewer）

在安卓手机上直接打开清华斯维尔清单计价工程文件，查看预算书报表。只读查看，不修改原文件、不重算造价。

当前版本：**v1.3**（包名 `com.kan.thswareviewer`，安卓 8.0 / API 26 及以上）

## 功能

- **打开斯维尔工程文件**
  - `.Qdy7` / `.Qdy` 单位工程文件：直接解析，显示预算书报表。
  - `.Qdg7` / `.Qdg` 项目工程文件（多子单位工程）：先显示项目汇总与子单位工程列表，点进每个子单位看报表。
  - 文件关联：在文件管理器里直接点 `.Qdy7` / `.Qdg7` 文件，可选本 App 打开（若列表里没有，长按文件 → 打开方式 → 其它，再选「斯维尔清单查看器」）。
- **预算书报表**：封面、D.1 工程项目最高投标限价汇总表、D.2 单位工程最高投标限价汇总表、E.1 分部分项工程项目清单计价表、E.2 措施项目清单计价表、E.5 增值税计价表（有总承包服务费时含 E.10）；分部节点递归展开，清单明细完整显示。
- **附带格式查看**：`.xlsx`（多工作表）、`.csv`、`.xml`、`.mdb` / `.accdb`。
- **搜索**：表内关键词过滤。
- **导出**：当前表导出 CSV（带 BOM，Excel 打开中文不乱码）；导出 PDF（A4，清单表横向、封面/汇总纵向，表头每页重复，页脚页码）。
- **表格缩放**：双指捏合缩放表格（30%–200%，双击恢复 100%），缩放后单指拖动平移，竖屏也能自己控制可见内容大小。
- **界面**：浅色双色交替行 + 行分隔线，分部/合计行浅色底加粗，金额右对齐、两位小数；长表右下角浮动按钮一键返回顶部；标题栏 ⋮ 菜单含「关于」。
- 原始数据表默认不显示，藏在「高级：原始数据表」入口里。

## 截图

<!-- 截图占位：把真机截图放到 screenshots/ 目录后取消下面注释
![报表列表](screenshots/report-list.png)
![分部分项清单](screenshots/e1.png)
-->

（截图待补充，见 `screenshots/` 目录。）

## 安装方法

1. 下载 APK（Releases 或自行构建，见下），传到手机安装。
2. 自签名包，安装时系统可能提示未知来源，允许即可。
3. 打开 App 点「选择文件」选工程文件，或在文件管理器里直接点 `.Qdy7` / `.Qdg7` 文件用本 App 打开。

## 构建方法

纯 Java 单 Activity 程序化 UI，手工构建（javac + d8 + aapt2 + zipalign + apksigner），无 Gradle。

环境：JDK 17、Android SDK build-tools 34.0.0、platform android-34。

```bash
cd app
# TOOLS 目录结构：$TOOLS/jdk-17*/（JDK17）、$TOOLS/sdk/build-tools/34.0.0、$TOOLS/sdk/platforms/android-34
TOOLS=/path/to/android-tools bash build.sh
```

产物 `app/thsware-viewer-v1.3.apk`。首次构建会自动生成 `debug.keystore` 自签名（不进仓库；与已发布 APK 签名可能不同，覆盖安装提示签名不一致时先卸载旧版）。

Python 参考解析器在 `python/`：

```bash
python3 python/qdy7_parser.py <文件.Qdy7> [导出.xlsx]
python3 python/build_qdg_report.py <文件.Qdg7> [输出.xlsx]
```

## 格式解析说明（概述）

斯维尔工程文件为私有格式 **ThSware Database V3.0**：文件头 + 表目录 + 每表一个 zlib 压缩块，解压后为结构化记录（字段定义、行记录、类型标记），文本字段另有一层字节编码。`.Qdg7` 项目文件在此基础上内嵌各子单位工程数据与项目级信息。

本项目通过对照斯维尔软件导出的 Excel 报表，逆向恢复了容器结构、记录格式与文本编码，解析结果与导出报表逐项核对一致。细节见 `docs/解析报告.md`（是否公开该文件由作者决定；源码中解析实现本身包含必要的解码逻辑）。

限制：

- 只读查看，不能编辑、不能保存回工程文件，也不会重算造价（表里存什么显示什么）。
- 仅验证过 ThSware Database V3.0 样本；其他版本/变体若结构不同会报中文错误提示。
- 封面建设单位/编制单位等信息若未随工程文件保存，报表中留空。
- 二进制字段只显示字节数；旧版 `.xls` 不支持，请另存为 `.xlsx`；有口令加密的 `.mdb` 打不开。

## 作者与声明

- 作者：Kan
- 作者邮箱：kanselina@usa.com
- 声明：**本工具仅供本人使用，不作商业用途。**

## 第三方署名

- Jackcess 4.0.8（MDB/ACCDB 读取）：Copyright Health Market Science, Inc.，Apache License 2.0。
- Apache Commons Lang 3.12.0、Apache Commons Logging 1.2：Apache License 2.0。

本工具与清华斯维尔软件科技有限公司无隶属关系；「斯维尔」为其商标，文件格式解析仅用于本人工程文件的互操作查看。
