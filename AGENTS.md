# AGENTS.md —— 88铁公鸡（个人记账 Android App）

> 本文件面向接手仓库的 AI 编码智能体。文中所有路径、命令、版本号、测试数都在 2026-12-17 对代码与真机记录核实过。
> 文档冲突时权威顺序：**源码 > `反省报告与开发计划_2026-12-16.md` > 本文件 > README.md**。README 已于 2026-12-17 重写对齐 v0.5.1；反省报告仍是最完整的决策过程与真机实测记录。

## 1. 项目定位与当前版本

**一句话**：给自己用的纯离线安卓记账 App——手动记账 + 统计 + 预算 + 自动记账三通道（通知栏 / 无障碍读屏 / 截图 OCR）+ 导出备份恢复 + 微信/支付宝账单导入，**全程无 INTERNET 权限，账单数据不出手机**。

- 当前版本：**v0.5.1（versionCode 6）**，以 `app/build.gradle.kts` 的 `versionName` / `versionCode` 为准（v0.5.1 = v0.5.0 + R8 闪退修复，见 §6；README 已对齐）。
- v0.5.0 是「心脏移植」版：截图 OCR 从 ML Kit 升级为 **PP-OCRv4 mobile ONNX 三件套 + ONNX Runtime 1.32.0**（模型内置 assets，约 15.4MB），解析管线移植拾账 Photo Ledger（MIT）引擎；另含微信/支付宝 xlsx 账单导入、通知权限运行时申请。
- 发布包：`dist/88铁公鸡-v0.5.1-arm64.apk`（51.65 MB；SHA-256 等校验记录在 `research/release_notes_v0.5.1.md`）。对外分发走 GitHub Releases，`dist/` 本身不进 git。
- 仓库以 **GPL-3.0** 开源（LICENSE，2026-12-17 起同步到 github.com/JuiceClaire/tiegongji）；`.gitignore` 排除了构建产物、dist/、本机配置与含个人信息的真机截图。
- 目标机：Redmi Note 12 Turbo（23049RAD8C / marble），Android 13，MIUI 14，骁龙 7+ Gen2，arm64，12GB 内存版。

## 2. 构建环境与命令

### 2.1 工具链一览（均以代码为准）

| 项 | 值 | 出处 |
|---|---|---|
| Gradle | 8.14.3（发行包走腾讯云镜像） | `gradle/wrapper/gradle-wrapper.properties` |
| AGP / Kotlin / KSP | 8.13.2 / 2.5.0 / 2.3.15 | 根 `build.gradle.kts` |
| JDK | 17，`D:\Program Files\Java\jdk-17.0.4` | `gradle.properties` 的 `org.gradle.java.home` |
| compile/target/minSdk | 36 / 36 / 26 | `app/build.gradle.kts` |
| Android SDK | `C:\Users\86183\AppData\Local\Android\Sdk` | `local.properties` |
| 关键依赖 | Compose BOM 2026.06.01、Room 2.8.5（KSP）、onnxruntime-android 1.32.0、coroutines 1.11.0 | `app/build.gradle.kts` |

### 2.2 环境约束（这台电脑）

- **JAVA_HOME 未设置**；PATH 里的 `java` 是 Oracle javapath shim（`C:\Program Files\Common Files\Oracle\Java\javapath\java.exe`，恰好也是 17.0.4）。Gradle 走 `org.gradle.java.home` 指定的 JDK 17，不受影响；其它工具需要 JAVA_HOME 时手动 `$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"`。
- AGP 8.13 不支持 Studio 自带的 JDK 25，所以 `org.gradle.java.home` 钉死 JDK 17。**换电脑只改这一行。**
- 依赖镜像：阿里云优先（`settings.gradle.kts`），回落 google()/mavenCentral()/gradlePluginPortal；`FAIL_ON_PROJECT_REPOS` 已开，**不要在子项目里加 repositories{}**。
- 本地缓存齐全，**可以 `--offline` 构建**（2026-12-17 实测：测试全量一轮 1m05s）。

### 2.3 gradlew.bat 用法（2026-12-17 已修复 wrapper 脚本）

历史坑：旧版 `gradlew.bat` 的 `set CLASSPATH=` 是空串且混用 `-classpath … -jar …`，
配合 PATH 上的 Oracle javapath shim 会报 `Error: -classpath requires class path specification`。
**已恢复官方写法**（`CLASSPATH=%APP_HOME%\gradle\wrapper\gradle-wrapper.jar` +
`org.gradle.wrapper.GradleWrapperMain`），设好 JAVA_HOME 后 `.\gradlew.bat` 直接可用
（assembleRelease / testDebugUnitTest 均实测通过）。

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"   # 本机 JAVA_HOME 未设，必须先指定
.\gradlew.bat :app:testDebugUnitTest --offline        # 298 个单测
.\gradlew.bat :app:assembleRelease                    # 发布包
```

等价备用命令（不依赖 bat）：
`& "D:\Program Files\Java\jdk-17.0.4\bin\java.exe" -jar gradle\wrapper\gradle-wrapper.jar :app:testDebugUnitTest`

### 2.4 构建硬约束（build.gradle.kts 里别动这些）

- **ABI 只打 arm64-v8a**（`splits.abi`，目标机骁龙 7+ Gen2，砍掉其它架构省一半 OCR 库体积）。`isUniversalApk=true` 会顺带产出 universal 包（160MB+），**别分发它**。
- **release 用 debug 签名**（`signingConfigs.getByName("debug")`）——个人自用已知取舍，保证直接能装。
- **R8 fullMode 开着**（`gradle.properties`：`android.enableR8.fullMode=true`），release `isMinifyEnabled` + `isShrinkResources`。**这是 §6 事故的根源；`app/proguard-rules.pro` 是保命文件，别乱动。**
- `localeFilters` 只留 zh（砍上百种语言）；`noCompress += "onnx"`（模型不压缩，省安装解压、读取更快）。
- debug 包 `applicationIdSuffix = ".debug"`，可与 release 同机共存。
- `buildConfig = true`：设置页版本号读 `BuildConfig.VERSION_NAME`，**别在 UI 硬编码版本号**（历史上犯过）。
- `packaging.resources.excludes` 已排除 DebugProbesKt.bin 等（发布包不含调试探针）。

### 2.5 产物位置

| 产物 | 路径 |
|---|---|
| release arm64 包 | `app\build\outputs\apk\release\app-arm64-v8a-release.apk`（约 51.7MB） |
| debug arm64 包 | `app\build\outputs\apk\debug\app-arm64-v8a-debug.apk`（约 68.3MB） |
| R8 mapping | `app\build\outputs\mapping\release\mapping.txt`（混淆类事故先查这里） |
| Manifest 合并报告 | `app\build\outputs\logs\manifest-merger-release-report.txt`（权限核验用，见 §4 第 1 条） |

## 3. 架构地图

### 3.1 包结构（app/src/main/java/com/tiegongji88/）

```
core/                     Money（金额分/Long）、Dates（本地时区、按发生日归月）
auto/                     自动记账三通道 + 规则
  BillParser.kt               文字→账单线索（金额/商家/方向/分类）+ 各种指纹
  PaymentPageRules.kt         读屏页面识别规则（四 App 类名+文字、列表页排除、清洗）
  TriggerThrottle.kt          读屏事件节流（事件 2s / 页面 3s 双冷却）
  PageSeenMemory.kt           读屏内容指纹记忆（SHA-256 + 30 分钟 TTL）
  PaymentAccessibilityService.kt  读屏通道（只读，DFS ≤800 节点）
  PaymentNotificationListener.kt  通知通道（只读通知）
  AutoSettings.kt             双锁开关（系统授权 + App 内开关）与授权状态查询
  DraftNotifier.kt            草稿提醒 / 预算警告 / 微信读屏受限提示
  ScreenshotOcr.kt            截图→OCR 行封装（模型拷贝 / 图片缩放 / 引擎互斥）
  ScreenshotParser.kt         旧的文字级截图解析（现仍用于 payApp 来源判定）
  ocr/OcrEngine.kt            PP-OCRv4 det/cls/rec 推理（移植自拾账，MIT）
  parse/                      新解析管线（拾账移植 + 自研版面解析）
    ScreenshotPipeline.kt     总入口路由：卡片流→列表页→详情页→通用兜底
    CardFlowParser.kt         微信「支付消息」卡片流，一屏拆多单
    BillLayoutParser.kt       账单详情页/列表页（按行坐标版面判断）
    OcrPostProcessor.kt       置信过滤/噪音剔除/订单拆块（移植自拾账）
    RulesFastPath.kt          规则快路径：有把握出草稿，拿不准出「待填」（拾账改造）
    Draft.kt / DraftNormalizer.kt / MerchantMatcher.kt / DefaultMerchants.kt  移植自拾账
    ParsedDraft.kt            管线输出（金额分 / dateIso / needsReview / sourceLines）
data/
  LedgerRepository.kt         唯一业务入口（账目/草稿/预算/导入导出全在这）
  db/                         Room：AppDatabase / Entities / Daos / Converters
  export/                     CsvExporter / BackupCodec / BackupMerger
  importer/                   BillTableReader / BillTableParser / BillImportMerger（xlsx/CSV 导入）
  model/                      TxnKind / TxnSource / PayApp / DefaultCategories
ui/
  LedgerViewModel.kt          单 VM 管全 App（flatMapLatest 切月）
  home/ add/ stats/ budget/ settings/ components/ theme/
MainActivity.kt（根目录）     5 个 tab + intent 信号；TiegongjiApp.kt 持有 repository
```

### 3.2 自动记账主数据流（三通道，同一出口）

```
通知栏（PaymentNotificationListener）   ┐
读屏（PaymentAccessibilityService）     ├→ BillParser / 解析管线 → 金额/商家/方向/分类
截图（ScreenshotOcr → ScreenshotPipeline）┘        ↓
                          防重复指纹（§3.4）
                                    ↓
                DraftEntity 存 draft 表（fingerprint 唯一索引兜底）
                                    ↓
                DraftNotifier 发通知栏提醒（没通知权限就静默跳过）
                                    ↓
            用户在「待确认」页核对（可改方向/金额/分类，可看识别原文）
                                    ↓
          confirmDraft：金额≤0 拒绝（NeedAmount，草稿保留）；指纹重复→Duplicate
                                    ↓
                          才落成 TxnEntity 正式账目
```

产品红线（改代码别破坏）：
- **只有用户确认才入账**，自动通道永不直接写 txn 表。
- **金额认不出（≤0）的草稿也入库**、标记待填——比丢一笔好；确认时才拦。
- 读屏/通知通道**完全只读**：只收集 text/contentDescription，零 `performAction`/`dispatchGesture`。
- 微信读屏被服务器侧限制（按账号灰度，真机实测 8.0.80 也命中）：`PaymentPageRules.isBlankOrNavigationOnly` 检测空白页 → `DraftNotifier.notifyWechatBlocked` 引导改截图记账，**不做任何绕过**（封号风险）。

### 3.3 截图 OCR 管线（v0.5.0 主力通道）

1. 入口两条：App 内「从相册选支付截图」（PickVisualMedia）；相册里「分享」给本 App（MainActivity 的 `ACTION_SEND image/*` intent-filter）。
2. `ScreenshotOcr`：assets 里三个 ONNX 模型先拷到 `filesDir`（.tmp + 字节数校验防半截文件）；bitmap 最长边 ≤1600 缩放；引擎在 Mutex 里创建防并发重复；**原图只进内存、用完 recycle()，不落盘**。
3. `OcrEngine`（移植自拾账）：det（限边 960 → 32 倍数、归一化 `(x/255-0.5)/0.5`、DB 概率图阈值 0.3、4 连通域 + AABB、unclip = 1.6×面积/周长、**坐标还原按 x/y 轴分离缩放**）→ rec（高归一 48、宽按比例、零填充到 32 倍数、CTC 解码、**识字字典从 ONNX metadata 读**，即 `loadDictFromMetadata`）→ cls 可选。`EngineLine` 在边界拍平成 8 元 `OcrLine.box`。
   - 该文件注释记录了踩过的坑：误用 ImageNet 归一化参数（票 04）、按 pad 后全幅采样导致各向异性拉伸 y 轴多压 ~4%（票 26）、固定 1.5px 扩边太紧把「天」裁成「大」。**改参数前先读注释、跑 §5.2 闸门。**
4. `ScreenshotPipeline.parse(lines, contextYear)` 按优先级路由：
   ① 微信「支付消息」卡片流 → `CardFlowParser`（锚 = 整行「付款成功/支付成功」，每锚一单；卡片流置信底线 0.6，低于通用值）；
   ② 账单列表页 → `BillLayoutParser.parseList`（±带符号金额行拆单；页头汇总是汇总不是账单）；
   ③ 账单详情页 → `BillLayoutParser.parseDetail`（大字金额用相对行高；「订单金额」是原价，绝不能当实付）；
   ④ 通用兜底 → `OcrPostProcessor.trimNoiseTail`（置信 ≥0.78）→ 收/支信号词门 → `splitOrderBlocks` 拆块 → `RulesFastPath.tryBuild`（实付强锚 70 分 / 多候选分差 20 分；**拿不准不丢弃，出 amountCents=null + needsReview 草稿**）；
   ⑤ 都不是（服务消息/风景照）→ 空列表，不出单。
5. `LedgerRepository.offerParsedDrafts`：指纹 = `contentFingerprint("ocr:<图片SHA-256>#<序号>|方向|金额|商户|日期")`——**不含时间，同图重选天然去重**；解析出日期时 occurredAt 用当天中午（+12h）避免时区边界跨天。

### 3.4 防重复指纹体系（四层）

| 层 | 算法 | 位置 |
|---|---|---|
| 通知通道 | SHA-256(包名\|方向\|金额\|商家\|时间桶)，桶现行为 30 分钟（`BillParser.fingerprint` 的 `bucketMillis` 默认值） | 入库前 |
| 读屏通道 | SHA-256(包名\|清洗后全文) + `PageSeenMemory` 30 分钟 TTL；`TriggerThrottle` 事件/页面双冷却 | 入库前 |
| 截图通道 | SHA-256(图片内容哈希\|方向\|金额\|商户\|日期) + 会话内图片哈希跳过（`ScreenshotCard.handledHashes`） | 入库前 |
| 存储兜底 | `draft.fingerprint` 唯一索引 + `offerDraft` 查 draft/txn 两表 + `confirmDraft` 入账前再查 | 数据库层 |

注意：个别旧注释/README 还写着「5 分钟时间桶」，**以代码为准**（现为 30 分钟）。

### 3.5 Room 数据库与迁移约定

- 库名 `tiegongji88.db`（App 私有目录），`AppDatabase` **version = 1**，四张表：`txn` / `draft` / `category` / `budget`。
- `exportSchema = true`，KSP 把 schema 导出到 `app/schemas/com.tiegongji88.data.db.AppDatabase/<version>.json`（目前只有 `1.json`）。
- **改 Entity 时**：bump `version` + 写 `Migration` + 把新 schema JSON 提交进仓库。这是个人账本数据，**禁止破坏式迁移**（别用 fallbackToDestructiveMigration 之类）。
- 金额列一律 INTEGER（分）；时间列一律 epoch 毫秒（本地时区语义，见 `core/Dates`：按「哪天发生」归月、月区间左闭右开）。
- `budget` 对 (monthKey, categoryId) 唯一索引；`warned80/warned100` 防重复提醒；`draft.fingerprint` 唯一索引；`txn.fingerprint` 普通索引（可空，手填账无指纹）。

### 3.6 导出 / 备份 / 导入合并策略

- CSV 导出（`CsvExporter`）：UTF-8 **BOM**（没有 BOM Excel 中文乱码）、RFC4180 转义、文件名 `88铁公鸡账单-<日期>.csv`。
- JSON 备份（`BackupCodec`）：magic `tiegongji88-backup`、`formatVersion=1`，用 org.json 手写编解码——**别引序列化库**。
- 备份恢复合并（`BackupMerger`），原则「**绝不覆盖已有账**」：分类按 名字+方向 配对（复用本机 id）；账目按指纹去重，无指纹退「日期+方向+金额+分类+备注」；预算按 月+分类 覆盖（预算是设置不是账）。新分类用**负数占位 id**，`applyImport` 落库时映射真实 id。`planImport` 只算方案不写库，**用户确认摘要后才落库**。
- 账单导入（`data/importer/`）：`BillTableReader` 用 **SAX + ZipInputStream 手读 xlsx**（不用 POI：安卓上类冲突、混淆 keep 坑、体积涨几 MB）；按文件头 magic 分流（PK→xlsx；`D0 CF`→老 .xls 明确报错；其余按 CSV）；单条目 ≤32MB 防恶意文件；Excel 日期序列号靠单元格样式识别（金额也是数字，不能光看大小）。`BillTableParser` 表头自动定位（往下最多找 100 行）、列名模糊映射认微信/支付宝/本 App 三种表头，认不出的行进 failed 带原因、**绝不瞎猜金额方向**；抬头声明「收入：X笔 Y元」做对账校验（不一致只提示不阻断）。`BillImportMerger` 去重优先**交易单号**，无单号退「精确到秒时间+方向+金额+对方」；**绝不新建分类**（同名匹配→关键词猜→落「其他」）。
- 所有文件读写走 **SAF 系统选择器**（CreateDocument/OpenDocument），零存储权限。

## 4. 代码风格与硬约束（不可妥协）

1. **永不加回联网权限**。manifest 用 `tools:node="remove"` 显式移除 `INTERNET` 与 `ACCESS_NETWORK_STATE`（ONNX Runtime 的 AAR 会自己带进来；合并报告里可见其被 REJECTED）。加任何第三方库后**重新核验**合并产物（`app/build/outputs/logs/manifest-merger-*.txt`），不能只看自己写的那几行。`network_security_config.xml` 的 `cleartextTrafficPermitted="false"` 保持不变。
2. **零模拟点击/手势**：全工程不得出现 `performAction`、`dispatchGesture`、`canPerformGestures`。读屏/通知通道只读。
3. **只盯四个支付 App**（6 个包名）：微信 / 支付宝 / 美团 / 美团外卖 / 抖音 / 抖音极速版（`PayApp.watchedPackages`）；抖音系按 `com.ss.android.ugc` 前缀认。名单外的 App 页面、通知一律不看。
4. **原图不保存不上传**：OCR 只解码到内存；解析全在本机；`allowBackup=false` 且 `backup_rules.xml`/`data_extraction_rules.xml` 把数据库/偏好/文件排除出系统备份；两个服务只能被系统绑定（BIND_ACCESSIBILITY_SERVICE / BIND_NOTIFICATION_LISTENER_SERVICE），别的 App 冒充不了。
5. **金额一律「分」为单位的 Long**（`core/Money`）：解析只接受「可选符号 + 数字 + 最多两位小数」，认不出返回 null（宁可让用户手填，也不猜错金额）；显示用 `formatCents`/`display`。Double 只允许出现在移植的拾账后处理层内部，**出层用 `Math.round(x*100)` 转分**（`ParsedDraft.yuanToCents`），浮点不进账本。
6. **草稿优先**：自动识别结果只进 draft 表，用户确认才落 txn；拿不准就出「待填/需核对」草稿（`needsReview`、`needsCloudHelp`、金额 0），**禁止静默丢弃**。
7. **注释用中文、讲「为什么」而不是「是什么」**；关键阈值带真机案例（0.78 置信线、960 det 限边、1.6 unclip、0.6 卡片流底线等），改参数前先读注释。
8. **移植文件保留归属头**：拾账移植文件头部有 `// 移植自拾账… MIT… 票xx/ADR-xxxx` 注释（票 04/12/20/26/27/30、ADR-0004 等是上游票号）。**改动时别删归属和票号引用**；新增第三方代码必须登记进 `THIRD_PARTY_NOTICES.md`（§9）。
9. UI 文案全中文、口语化、不吓用户；发通知的代码捕获 `SecurityException` 静默跳过（没权限不打扰，草稿仍在 App 里等着）。

## 5. 测试约定

### 5.1 JVM 单测（298 个，2026-12-17 实测全绿）

```powershell
# 仓库根目录执行（gradlew.bat 坏着的原因见 §2.3）
& "C:\Program Files\Common Files\Oracle\Java\javapath\java.exe" -jar gradle\wrapper\gradle-wrapper.jar :app:testDebugUnitTest --offline
# HTML 报告：app\build\reports\tests\testDebugUnitTest\index.html
# XML 结果： app\build\test-results\testDebugUnitTest\
```

298 = 18 个 suite（构成：原 133 + xlsx 导入 68 + 心脏移植/止血 97）：
BillParser 33 / PaymentPageRules 26 / ScreenshotParser 16 / PageSeenMemory 5 / WechatBlankDetection 5（与 PageSeenMemoryTest 同文件）/ OcrPostProcessor 50 / DraftNormalizer 8 / MerchantMatcher 10 / RulesFastPath 9 / RealScreenshotGate 8 / Money 18 / Dates 9 / BudgetProgress 8 / ExportBackup 25 / BillImportMerger 22 / BillTableParser 21 / WechatXlsxSample 9 / XlsxReader 16。

- 测试依赖含 `org.json:json`（安卓的 org.json 在纯 JVM 单测里是空壳）——**只 testImplementation，绝不进 apk**。
- 测试资源：`app/src/test/resources/research/*.json`（8 张真实截图的 OCR 输出 + 人工标注）、`wechat_bill_202611.xlsx`（真实微信账单样本）。这些是解析管线的回归基线，别删别改坏。
- JVM 单测**不经过 R8、不加载 native 库**——拦不住混淆/JNI 问题（§6），不能替代真机闸门。

### 5.2 真实截图闸门测试（金额零容忍）

位置：`app/src/test/java/com/tiegongji88/auto/parse/RealScreenshotGateTest.kt`，随 §5.1 命令一起跑；只跑它可加参数 `--tests "com.tiegongji88.auto.parse.RealScreenshotGateTest"`。

读测试资源里 8 张真实截图的 OCR JSON 与人工标注（annotations.json），逐图跑 `ScreenshotPipeline`，口径：
- **金额错零容忍**：任何一单金额错 → 直接 FAIL；
- 标注的噪音值（运费/优惠/积分等）**不得**出现在任何草稿金额里（与合法单同值时豁免）；
- 负样本图（服务消息/风景照）出单数必须 = 0；feed/列表图拆单数 = 标注数；
- 硬字段（金额/方向/日期）准确率 ≥95%。

**改动 OcrPostProcessor / RulesFastPath / CardFlowParser / BillLayoutParser / ScreenshotPipeline / OcrEngine 必先过这道闸门。** 新增真实截图的流程：PNG 放 `research/fixtures_real/` → 桌面跑 OCR 出 JSON（脚本参考 `research/scripts/`）→ 人工标注 → 拷进 `app/src/test/resources/research/`。

### 5.3 真机回归闸门（每次发 release 前必跑）

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File research\repro\repro_picker.ps1
```

- 全自动约 40 秒：启动 App → 「记一笔」→「从相册选支付截图」→ 系统相册选微信支付截图 → OCR → 监测 25 秒。
- **GREEN**（exit 0）：进程存活 25s 无崩溃，截图存到 `research/repro/green_result.png`。
- **RED**（exit 1）：进程死亡或 crash buffer 出现本包崩溃（会打印 Abort message）；（exit 2）：前提不满足（首页没起来/找不到选图按钮/相册里没有测试截图）。
- 前提：手机连 adb、屏幕亮着已解锁、相册里有 2026-12-17 00:18:44 的微信支付截图（示例超市 ¥XX.XX）。换测试图用 `-descPattern "HH:MM:SS"`；监测时长 `-WaitSec`；包名 `-Pkg`。
- adb 路径硬编码在脚本里：`C:\Users\86183\AppData\Local\Android\Sdk\platform-tools\adb.exe`。
- Compose 语义节点 bounds 为 0，脚本点「记一笔」tab 用的是已验证固定坐标 (320, 2199)，**UI 大改后需复核该坐标**。

## 6. 血泪教训专区（动手前先读）

### 6.1 v0.5.0 事故：R8 剥掉 ONNX Runtime JNI 成员，选图即 SIGABRT 闪退

完整记录：`research/截图记账闪退排查报告_2026-12-17.md`；原始崩溃日志：`research/crash_buffer.txt`。一句话版：

> R8 fullMode 混淆把 ONNX Runtime 被 JNI 反向调用的 Java 成员（`OnnxModelMetadata` 构造器等）剥掉，native 侧 `GetMethodID`/`NewObject` 拿到 null，ART CheckJNI 直接 SIGABRT——「从相册选支付截图」选图即闪退，不是「识别失败」提示。

关键事实链：
- 崩溃签名：`JNI DETECTED ERROR IN APPLICATION: mid == null in call to NewObject from ai.onnxruntime.OnnxModelMetadata … OrtSession.constructMetadata`。
- 触发路径：`OcrEngine.init` 末尾 `loadDictFromMetadata(recSession)` 读识字字典 → `session.metadata` → native `NewObject` 构造 `OnnxModelMetadata`。该构造器只被 C++ 侧调用，Java 侧「看起来没人用」→ 被 R8 剥光。
- ORT 1.32.0 AAR 自带 consumer 规则**只保 telemetry 几个类，不保核心 API**；mapping.txt 实锤 `OnnxModelMetadata` 类名在、成员一个不剩。
- **298 个单测拦不住**（JVM 不经过 R8、不加载 native）；「真机安装启动零崩溃」也只验了启动、没验 OCR 路径。
- **这种 native abort 无法被 Kotlin try/catch/runCatching 捕获**——进程直接死，所以任何「加个异常处理」的修复方向都无效。
- 修复（已在 `app/proguard-rules.pro`，**别删**）：

```
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
```

整包 keep 是社区通行做法（JNI 反射面太大，逐类保容易漏），体积代价约 +33KB。
- 验证：修复前旧包 RED×2、修复后新包 GREEN×2；识别结果全对（示例超市 ¥XX.XX / 方向 / 日期 / 分类）。「闪退」和「识别不了」两个症状同根因，一并消失。修复包先覆盖 `dist/` 的 v0.5.0，随后正式定版 **v0.5.1（versionCode 6）** 发布（release 说明见 `research/release_notes_v0.5.1.md`）。

铁律：
1. **每次发 release 包前必跑 §5.3 真机闸门，GREEN 才发包。**
2. `-keep class ai.onnxruntime.**` 永远留着；升级 ORT 版本时留意其 AAR consumer 规则变化。
3. 排查「一点就崩」类问题，先看 `adb logcat -b crash` 和 mapping.txt，别盲改业务代码。
4. 可选加固（未做）：OCR 放独立进程（`android:process=":ocr"`），native 崩溃只死子进程、主界面能弹「识别失败」。

### 6.2 MIUI / 真机的坑

- **`adb shell am start --grant-read-uri-permission` 在 MIUI 上对 MediaStore URI 授权不生效**：App 报 `has no access to content://media/...`，根本没进 OCR 引擎，差点被误判 GREEN。闸门脚本因此改用 uiautomator 驱动真实相册选择路径。**写真机脚本别走这个捷径。**
- MIUI「支付保护」会阻止支付页上弹悬浮窗（业界通病），确认交互靠通知栏 + App 内双保险。
- 「允许受限制的设置」不开 → 无障碍服务开关是灰的（§7）。
- 真机环境事实：微信 8.0.80（读屏限制按账号服务器灰度，8.0.80 也实测命中空白页）；机上另有小米钱包「钱包AI记账」借用类名的无障碍服务在运行，与本 App 可共存不冲突。

### 6.3 Windows PowerShell 5.1 编码坑

- **脚本文件必须存成 UTF-8 带 BOM**：PS 5.1 读无 BOM 的 .ps1 按 GBK，中文注释/字符串全乱码。
- **读 XML/文件必须显式 UTF-8**：用 `[System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)`，别用默认编码的重载。
- `research/repro/repro_picker.ps1` 已按上述两点写好（其 `Dump-Ui` 函数），新写真机脚本照抄它的做法。
- 本仓库 .md/.pro 等文本文件均为 UTF-8 带 BOM，新文件保持一致。

### 6.4 反省报告的过程教训（2026-12-16）

出处：`反省报告与开发计划_2026-12-16.md`（含 2026-12-17 凌晨真机实测进展附录，是仓库里最权威的状态文档）。

1. **假数据自嗨**：早期 133 个测试全是编造文案，「全绿」掩盖了「识别全错」。从此识别类功能必须过**真实样本闸门**（§5.2）——「测试通过 ≠ 功能可用」。
2. **接线层无人负责**：解析→入库→通知→确认，每一环单独看都「写了」，串起来全是断的（金额认不出的草稿被静默丢、通知权限从未申请等，阶段 0 已全修）。**改动后必须做端到端验收，不是只看单测数。**
3. **README 承诺超出实现**：文档和代码要对账；当前 README 已过时（§10），冲突时信代码。
4. **真正的差距在后处理**：同一套 OCR 模型，做不做足拾账式后处理（置信过滤/噪音剔除/候选打分/交叉验证），准确率差一档。
5. **外部风险要例行核查**：微信读屏限制 12-09 就公告了，方案还假设读屏永远可用。支付 App 的版本/机制变化要纳入例行核查。

## 7. 红米保活与权限引导要点

MIUI/HyperOS 默认掐后台，不做这些自动记账全部失灵（SettingsScreen 里有同样的图文引导 + 直达按钮）：

1. **允许受限制的设置** ← 最关键，不做这步无障碍开关是灰的（应用信息 → 高级设置；HyperOS 3 改在：应用信息 → 权限管理 → 右上角三个点）
2. 允许自启动（应用信息 → 权限管理 → 自启动）
3. 省电策略设为「无限制」（应用信息 → 省电策略）
4. 最近任务加锁（上滑打开最近任务，长按本 App 卡片 → 点锁图标）

系统权限两条通道各一张卡、各一把锁：**系统授权（无障碍 / 通知使用权）+ App 内开关，两道都开才工作**，卡片实时显示缺哪步。Android 13+ 的 `POST_NOTIFICATIONS` 在 App 启动时运行时申请（拒绝不拦使用，提醒通知静默跳过、草稿仍在 App 里等）。

## 8. 发布流程

```
1. 改版本：app/build.gradle.kts 的 versionCode +1、versionName 更新
   （设置页版本号自动读 BuildConfig.VERSION_NAME，别处不用改）
2. 单测：298 全绿（§5.1 命令）
3. 构建：§2.3 命令、任务名 :app:assembleRelease
   → app\build\outputs\apk\release\app-arm64-v8a-release.apk
4. 真机闸门：adb install -r 该包 → research\repro\repro_picker.ps1 → 必须 GREEN（§5.3）
5. 更新 dist：拷贝为 dist\88铁公鸡-vX.Y.Z-arm64.apk
   （命名约定：88铁公鸡-v<版本号>-arm64.apk；旧版本保留在 dist/；universal 包不进 dist。
    dist/ 被 .gitignore 排除——APK 不进 git，对外走 GitHub Releases 分发）
6. 提交推送：git add / commit / push（remote origin = https://github.com/JuiceClaire/tiegongji）
   ⚠️ 接手先 git status 对账本地改动；v0.5.1 已于 2026-12-17 提交并推送到 origin/main。
7. 发 GitHub Release：附 dist 里的 apk + 版说明（资产名用 ASCII：tiegongji88-vX.Y.Z-arm64.apk——GitHub 会把非 ASCII 资产名sanitize成点；上传用 curl --data-binary 最稳）（格式参考 research/release_notes_v0.5.1.md，
   带 SHA-256 校验值）。本机未装 gh CLI；可用 research/repro/gh_auth.ps1 在运行时从
   Windows 凭据管理器读 GitHub token（. .\gh_auth.ps1 后用 Invoke-GH 调 REST API），token 不落盘。
8. 装机：adb install -r "dist\88铁公鸡-vX.Y.Z-arm64.apk"（debug 签名，覆盖安装即可）
```

release 包不含测试库和调试探针（packaging excludes 已配置）；混淆后若再出崩溃，先查 mapping.txt（§6.1）。

## 9. 第三方归属（详见 THIRD_PARTY_NOTICES.md）

| 来源 | 许可 | 用了什么 |
|---|---|---|
| 拾账 Photo Ledger（github.com/p-nickzhang-q/photo-ledger） | MIT，Copyright (c) 2026 p-nickzhang-q | `auto/ocr/OcrEngine.kt`；`auto/parse/` 的 OcrPostProcessor / Draft / DraftNormalizer / RulesFastPath / MerchantMatcher / DefaultMerchants；及对应 3 个测试文件 |
| PaddleOCR PP-OCRv4 mobile 模型 | Apache-2.0 | `app/src/main/assets/ocr/` 三个 .onnx（det 4.5MB / rec 10.4MB / cls 0.6MB，经 RapidOCR 转 ONNX） |
| ONNX Runtime | MIT（Microsoft） | `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` |
| fen（github.com/Aj002Th/fen） | Apache-2.0 | 支付页识别**思路**参考，规则是自己实现的（参考存档在仓库外） |
| Momi 记账 | — | 仅逆向分析学习（双锁/指纹/文字清洗思路），**零代码引入** |

约定：① 改动移植文件时保留头部归属注释与票号/ADR 引用；② LLM 相关（PromptBuilder / GrammarGenerator / LiteRT / cloud）未移植，**别自行补上**；③ 新增第三方代码/模型必须登记进 `THIRD_PARTY_NOTICES.md`，署名不能丢。

## 10. 已知边界与后续计划（别擅自做）

- **开源化进行中**：LICENSE = GPL-3.0（2026-12-17 新增）；`.gitignore` 已排除构建产物、dist/、local.properties、.cloudflare/、真机个人截图（research/repro 下的 jpg/png/xml/app_log）与 Momi 逆向资料。**新增含个人信息的文件先想清楚要不要加排除规则，别把隐私推上 GitHub。** README 已重写对齐 v0.5.1，但决策过程与真机实测细节仍以反省报告为准。
- 阶段 2（未动工）：LiteRT-LM 0.20.1 + Qwen3-0.6B 端侧模型兜底（模型在 `research/models_llm/Qwen3-0.6B.litertlm` ≈585MB，已推手机 `/sdcard/Download/` 且 SHA256 校验一致；**尚未接入 App**；桌面 JVM 闸门需 Java 21）。
- 阶段 3（未动工）：悬浮窗确认、下拉磁贴截图（`takeScreenshot`，API 30+，有频率限制与 SECURE_WINDOW 失败可能）、可选 Cloudflare Worker 云端兜底（**默认关**，开启前必须明确告知「文字会上传」；workers.dev 国内被污染 + 域名 NS 问题是已知阻塞）。
- 已知小瑕疵：确认入账的 snackbar 会短暂挡住下一单确认按钮（约 4 秒自消）；ONNX telemetry 有一条无害 E 级日志（可关 telemetry）。
- `research/` 目录是闸门资产与真机证据：`fixtures_real/`（8 张真实截图）、`ocr_out/`、`models_llm/`、`crash_buffer.txt`、`repro/` 等**别删**；`smoke_out/` 是历史冒烟截图输出，可归档。
- git 状态：remote 指向 github.com/JuiceClaire/tiegongji，v0.5.1 已提交推送（2026-12-17，保留 v0.1.0 原始提交历史）；接手先 `git status` 对账本地改动；`dist/` 是权威产物存档（不进 git）。
