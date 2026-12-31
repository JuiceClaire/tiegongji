# AGENTS.md —— 88铁公鸡（个人记账 Android App）

> 本文件面向接手仓库的 AI 编码智能体。当前状态核实日期：2026-12-30。
> **动手前先读仓库根目录的 `HANDOVER.md`**（踩坑史 / 规则词表现状 / 真机调试手册 / 禁止事项）。
> 文档冲突时权威顺序：**源码 > `research/端侧AI改造实测报告与决策建议_2026-12-28.md` > 本文件 > README.md**。

## 1. 项目定位与当前版本

**一句话**：给自己用的纯离线安卓记账 App——手动记账 + 统计 + 预算 + **本地 AI 截图记账** + **无障碍自动记账（只读、确认才入账）** + 导出备份恢复 + 微信/支付宝账单导入，**全程无 INTERNET 权限，账单数据不出手机**。

- 当前版本：**v0.7.5（versionCode 13）**，以 `app/build.gradle.kts` 为准。
- 发布包：`dist/88铁公鸡-v0.7.5-arm64.apk`（约 78.0 MB；SHA-256 见 `research/release_notes_v0.7.5.md`）。对外分发走 GitHub Releases，`dist/` 不进 git。
- 本地 AI 模型：**Qwen3.5-0.8B mixed48**（`Qwen3.5-0.8B_mixed48_h1024.litertlm`，486,539,264 字节，Apache-2.0），不随 APK 打包，用户通过 SAF 导入一次；GitHub Release 同时附模型文件。
- v0.7.0 关键变化：
  - **截图识别修复**：真机实测 LiteRT-LM GPU/OpenCL 后端在骁龙 7+ Gen2 上“能跑但输出乱码/数值全错”；`LocalAiEngine` 默认改 **CPU/4 线程**（真机整张详情截图约 9.4 秒），GPU 只在 debug 探针 `enableGpuExperiment()` 里可开；
  - **无障碍自动记账回归**（按 `D:\SaveHub_Zcode\自动记账执行命令.md` 实现）：`com.tiegongji88.autobook` 全套（7 场景/清洗/指纹/TTL 去重/本地启发式解析/悬浮窗确认/草稿状态机/事务入账）；设置页总开关默认关 + 首次说明页；Release 无障碍配置只监听微信+支付宝；
  - Room 升到 version 3（`MIGRATION_2_3` + `3.json`）：`draft` 加 scene/parseMode/accountHint/confidence/status，`txn.draftId` 唯一索引，新表 `dedup_records`；
  - 修复 v0.6.0 内置分类被并发插两份的 bug（`seedCategories` 加 Mutex + 启动时 `repairDuplicateBuiltInCategories`）；
  - 目标机（红米 Note 12 Turbo）已真机走通：截图识别、debug 自动记账全链路（7 场景→悬浮窗→确认/取消/超时/无权限/多笔）。
- 目标机：Redmi Note 12 Turbo（骁龙 7+ Gen2 / 12GB，主目标）；小米 8 青春版（SD660 / 3.6GB / Android 10）作为最低配兼容机，GPU OpenCL 不兼容只能 CPU，单张详情约 2 分钟。
- 仓库 GPL-3.0；remote `https://github.com/JuiceClaire/tiegongji`。

## 2. 构建环境与命令

| 项 | 值 |
|---|---|
| Gradle | 8.14.3 |
| AGP / Kotlin / KSP | 8.13.2 / 2.5.0 / 2.3.15 |
| JDK | 17，`D:\Program Files\Java\jdk-17.0.4` |
| compile/target/minSdk | 36 / 36 / 26 |
| Android SDK | `C:\Users\86183\AppData\Local\Android\Sdk` |
| 关键依赖 | Compose BOM 2026.06.01、Room 2.8.5、onnxruntime-android 1.32.0、litertlm-android 0.21.0、coroutines 1.11.0 |

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"
.\gradlew.bat :app:testDebugUnitTest --offline    # 266 tests / 24 suites
.\gradlew.bat :app:assembleRelease --offline      # arm64 release
```

构建硬约束：

- ABI 只分发 `arm64-v8a`；`app-universal-release.apk` 不进 dist / Release。
- release 用 debug 签名（个人自用，覆盖安装保留数据）。
- R8 fullMode 开启；`app/proguard-rules.pro` 整包 keep `ai.onnxruntime.**` 与 `com.google.ai.edge.litertlm.**` / `litert.**`，别删。
- `localeFilters` 只留 zh；`noCompress += "onnx"`；debug 包 `applicationIdSuffix=".debug"`。
- `BuildConfig.VERSION_NAME` 用于设置页版本号，别硬编码。

## 3. 架构地图

```
app/src/main/java/com/tiegongji88/
├── ai/
│   ├── AiModels.kt                   AiOcrLine / ParsedDraft / 异常
│   ├── AiPromptBuilder.kt            单块 4 字段短合同 + 全称小上下文提示
│   ├── AiResponseValidator.kt        金额/商户/日期/方向/全称 OCR 证据校验
│   ├── LocalAiEngine.kt              LiteRT-LM 0.21.0 封装，关闭 thinking，GPU→CPU 回落
│   ├── ModelFilePolicy.kt            模型文件名/大小/SHA-256 策略
│   ├── ModelStore.kt                 SAF 流式导入、哈希、原子提交、状态
│   ├── ScreenshotAiParser.kt         分块→模型→校验→单笔全称补充→草稿
│   └── ScreenshotLayoutPlanner.kt    通用 OCR 坐标分块（不认支付关键词）
├── auto/
│   ├── BudgetNotifier.kt             唯一主动通知：预算提醒
│   ├── ScreenshotOcr.kt              PP-OCRv4 识字入口，原图内存解码后回收
│   ├── ScreenshotImagePolicy.kt      缩放策略 + 文件名 payApp 提示
│   └── ocr/OcrEngine.kt              PP-OCRv4 det/cls/rec + ONNX Runtime（拾账 MIT 移植）
├── autobook/                         无障碍自动记账（v0.7.0）
│   ├── model/ core/                  纯 Kotlin：快照/判定/清洗/场景/指纹/去重/流水线（可 JVM 单测）
│   ├── parse/                        BillParser / LocalHeuristicParser / RemoteBillParser / AutoBillParser
│   ├── service/                      PaymentAutoBookService / SnapshotAdapter / EventDebouncer
│   ├── overlay/                      OverlayController（XML View + TYPE_APPLICATION_OVERLAY）
│   └── runtime/                      AutoBookRuntime / AutoBookPrefs / AutoBookPermissions / AutoBookEventLog / RoomDedupStore
├── core/                             Money / Dates / Hashing
├── data/
│   ├── db/                           Room v3（txn/draft/category/budget/dedup_records）
│   ├── export/                       CSV / JSON 备份 / 安全合并
│   ├── importer/                     微信/支付宝 xlsx/CSV 导入
│   └── LedgerRepository.kt           唯一业务入口
├── diagnostics/                      脱敏本地诊断日志（256KB 上限）
├── ui/                               home / add / stats / budget / settings
├── MainActivity.kt
└── TiegongjiApp.kt
app/src/debug/                       仅 debug：AiProbeActivity 模型探针 + DebugPayActivity（7 场景模拟页）+ DebugLogActivity
```

截图 AI 主数据流：

```
截图 URI（只在内存解码）
 → ScreenshotOcr（PP-OCRv4）
 → ScreenshotLayoutPlanner（按 OCR 坐标切视觉块）
 → Qwen3.5-0.8B（每块只提取一笔：amount / merchant / date / kind）
 → AiResponseValidator（模型值必须绑定 OCR 原文；金额行必须短金额；日期取唯一日期行；± 决定方向）
 → 单笔详情页：模型在“全称”标签同横带 + 下一行小上下文抄商户全称
 → ParsedDraft（分类留空给用户选）→ LedgerRepository.offerParsedDrafts → DraftEntity
 → 用户确认 → TxnEntity
```

产品红线：

- **只有用户确认才入账**；自动结果永不直接写 txn（自动记账草稿落 draft 表 status=PENDING，用户点确认才写 txn）。
- **无 INTERNET / ACCESS_NETWORK_STATE**（Manifest 显式 remove，含第三方 AAR 传递权限）；远程解析器有实现但 Release 固定走 LOCAL。
- **无模拟点击/手势**：全工程不得出现 `performAction` / `dispatchGesture` / `canPerformGestures` / `GestureDescription`。
- **一个只读无障碍服务 + 一个悬浮窗权限**（v0.7.0 起）：`PaymentAutoBookService` 仅监听微信/支付宝（Release 配置只列两个包），总开关默认关，首次开启有说明页；另保留 `POST_NOTIFICATIONS`（预算提醒）。**不得再加通知监听/读屏之外的 App。**
- **原图不保存、不上传**：只进内存，OCR 后 recycle；不写公共目录。
- **模型文件私有保存**：SAF 导入到 `filesDir/models`，大小 + SHA-256 校验，原子落盘。
- **金额一律 Long 分**；显示用 `Money.formatCents`；浮点不得进账本。
- **拿不准/分类缺失**：保留草稿并标 `needsReview` / `needsCloudHelp`，禁止静默丢单。
- **注释中文、讲为什么**；移植文件保留归属头；新第三方代码/模型登记 `THIRD_PARTY_NOTICES.md`。

## 4. 数据库与模型

- Room 当前 version = 3，五张表 `txn / draft / category / budget / dedup_records`。
- v1→v2 `MIGRATION_1_2`（merchantLegal）；v2→v3 `MIGRATION_2_3`（draft 加 scene/parseMode/accountHint/confidence/status + index_draft_status；txn.draftId + 唯一索引 index_txn_draftId；新表 dedup_records）。schema 在 `app/schemas/com.tiegongji88.data.db.AppDatabase/{2,3}.json`。
- 禁止 `fallbackToDestructiveMigration`；以后改 Entity 必须 bump version + Migration + 提交 schema JSON + 验证老库迁移（`2.json` 是 v0.6.0 冻结版，别让它被 KSP 覆盖——改 Entity 前先 bump version）。
- 草稿状态：`PENDING / CONFIRMED / DISMISSED / EXPIRED`（`DraftStatus`）；`observeAll/observeCount` 只算 PENDING；确认入账是 Room 事务（`markConfirmed` 行数!=1 即中止 + `txn.draftId` 唯一索引）；`dedup_records` 存指纹 TTL（10 分钟）/失败冷却（30 秒）。
- 模型策略：`ModelFilePolicy.fileName = Qwen3.5-0.8B_mixed48_h1024.litertlm`，大小 `486_539_264`，SHA-256 `61C65DBCAA86461184DF1B60A82941C5D3E65FB535411D1B2192CCF222E98B35`。
- `LocalAiEngine`：`maxNumTokens=2048`、`ThinkingConfig(false,0)`、`enableResponseFormat=true`、**默认 `Backend.CPU(threadCount=4)`**（`allowGpu` 默认 false；`enableGpuExperiment()` 仅 debug 探针）；`generate(..., accept)` 校验不过时 GPU→CPU 重跑一次。
- 模型不随 APK：release 资产同时附 APK + 模型；用户首次到「设置 → 本地 AI 模型」导入。
- 内置分类：`DefaultCategories` 含支出「转账」「红包」、收入「收款」；老库启动时 `ensureAutoBookCategories` 幂等补齐，`repairDuplicateBuiltInCategories` 修重复。

## 5. 测试与回归

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"
.\gradlew.bat :app:testDebugUnitTest --offline
```

当前 **266 tests / 24 suites 全绿**：

- 核心：Money / Dates / BudgetProgress / ExportBackup / 账单导入 / xlsx 读取
- AI 纯逻辑：`AiPromptBuilderTest`、`AiResponseValidatorTest`、`ScreenshotLayoutPlannerTest`
- 真实截图闸门：`FixtureModelOutputRegressionTest`
  - 8 张真实样本 OCR JSON + Qwen3.5-0.8B 真实输出回放（`app/src/test/resources/research/qwen35_model_outputs_2026-12-28.json`）
  - 断言订单数、金额零错误、商户/日期/方向匹配、负样本 0 单
- 自动记账（v0.7.0 新增 99 条）：`PageDetectorTest`、`TextSanitizerTest`、`SceneClassifierTest`、`FingerprintTest`、`DedupStoreTest`、`AutoBookPipelineTest`、`LocalHeuristicParserTest`、`AutoBillParserTest`、`RemoteBillParserTest`（本地 ServerSocket 测试服务器，离线没有 MockWebServer）；fixture 在 `app/src/test/resources/autobook/`（7 正 + 3 负）。
- `app/src/test/resources/research/` 下的 OCR JSON、annotations 与模型输出回放是回归资产，别删。
- 真机验证见 `research/自动记账与截图修复验收报告_2026-12-28.md`；v0.6.0 历史小米 8 青春版实测见 `research/端侧AI改造实测报告与决策建议_2026-12-28.md`。

## 6. 血泪教训与注意点

1. **R8 不能剥 ONNX Runtime / LiteRT-LM 的 JNI 反向调用成员**：v0.5.0 曾因 R8 剥掉 `OnnxModelMetadata` 构造器选图即 SIGABRT；`proguard-rules.pro` 的整包 keep 不能删。
2. **GPU/OpenCL 后端在本模型上不可信**：小米 8 青春版（Adreno 512）初始化报 `Invalid work group size`；红米 Note 12 Turbo（骁龙 7+ Gen2）**能初始化、能跑完，但输出乱码或“结构合法数值全错”的 JSON**。所以 v0.7.0 起默认 `Backend.CPU(4 线程)`（实测比 GPU 失败路径更快），`allowGpu` 默认 false；`generate(..., accept)` 仍保留 GPU 输出不合格→CPU 重跑的保护。别再把 GPU 设回默认。
3. **Qwen3/Qwen3.5 thinking 必须关闭**：否则输出预算耗在 `<think>`，JSON 为空/截断。
4. **0.6B–1B 模型不要让它一次读整页多单**：实测会漏单/串单/抄示例；必须走通用视觉分块 + 单块单订单 + 机械证据校验。
5. **不要恢复支付关键词锚点门禁**：旧 `PAYMENT_ANCHOR` 会把没有“交易成功”字样的 8 单列表整页丢掉。
6. **`FLOAT16` 不是通用修复**：Qwen3.5 GPU 路径声明需要 FP32 激活，激活类型交给模型 metadata；不要硬写 FLOAT16。
7. **Windows PowerShell 5.1 脚本需 UTF-8 BOM**；读 XML 用显式 UTF-8；仓库文本文件保持 UTF-8 BOM。
8. **模型导入提交顺序**：先原子提交模型文件，再提交 `.sha256` 标记，避免假 Ready。
9. **`seedCategories` 必须串行**：建库回调与 App 启动会并发调用，v0.6.0 因此插了两份 18 个内置分类（真机 DB 实锤）；已加 Mutex + `repairDuplicateBuiltInCategories`。新增启动期 seed 也要幂等。
10. **改 Entity 前先 bump `@Database(version=...)`**：否则 KSP 会用新实体覆盖旧版本 schema JSON（本次 2.json 被覆盖过一次，已从 git 恢复）。
11. **MIUI 上 `adb shell uiautomator dump` 会把已开启的无障碍服务全量关掉再恢复**：用 adb 验收自动记账时别在服务运行期间 dump（用 `screencap` 截图看界面）。

12. **MIUI 会冻结后台进程（GreezeManager），无障碍事件随之断供**：实测切桌面约 1 分钟后 App 被冻结、付款时收不到事件。v0.7.1 起无障碍服务在总开关打开时 startForeground（specialUse，低优先级常驻通知）；别删 FOREGROUND_SERVICE / FOREGROUND_SERVICE_SPECIAL_USE 权限与 service 的 foregroundServiceType。

## 7. 发布流程

```
1. 确认 app/build.gradle.kts versionCode / versionName
2. :app:testDebugUnitTest --offline 全绿
3. :app:assembleRelease --offline
4. 核验 release 权限：aapt dump permissions 只有 POST_NOTIFICATIONS + SYSTEM_ALERT_WINDOW + 动态 receiver；无 INTERNET/ACCESS_NETWORK_STATE；无障碍配置只有微信+支付宝；无 AiProbeActivity/DebugPayActivity/DebugLogActivity
5. 拷贝 app/build/outputs/apk/release/app-arm64-v8a-release.apk
   → dist/88铁公鸡-vX.Y.Z-arm64.apk（universal 不进 dist）
6. 写 research/release_notes_vX.Y.Z.md（含 SHA-256、已知限制、模型 SHA-256）
7. git add / commit / push origin main
8. 发 GitHub Release：tag vX.Y.Z，资产名用 ASCII：
   - tiegongji88-vX.Y.Z-arm64.apk
   - Qwen3.5-0.8B_mixed48_h1024.litertlm（v0.6.0 起必须附模型）
   用 research/repro/gh_auth.ps1 运行时读 Windows 凭据管理器 token，不落盘
```

> v0.7.0 已在红米 Note 12 Turbo 真机走通截图识别与 debug 自动记账全链路；真实微信/支付宝支付页仍未实测，发布说明须如实写明。

## 8. 第三方归属（详见 THIRD_PARTY_NOTICES.md）

- 拾账 Photo Ledger（MIT）：`auto/ocr/OcrEngine.kt`
- PaddleOCR PP-OCRv4 mobile（Apache-2.0）：`app/src/main/assets/ocr/` 三个 ONNX
- ONNX Runtime（MIT）：`onnxruntime-android:1.32.0`
- LiteRT-LM（Apache-2.0）：`litertlm-android:0.21.0`
- Qwen3.5-0.8B LiteRT-LM 模型（Apache-2.0）：`Qwen3.5-0.8B_mixed48_h1024.litertlm`

## 9. 已知边界与后续计划

- 小米 8 青春版 CPU 单张详情约 123 秒；红米 Note 12 Turbo CPU/4T 单张详情约 9.4 秒（v0.7.0 实测）。
- 自动记账：本地启发式解析（金额/场景/分类/商户），`LocalHeuristicParser` 只出 1 条；页面文案不含 7 场景关键词时 `SCENE_UNKNOWN` 忽略；**真实微信/支付宝支付页尚未实测**。
- 自动记账的 `SessionProvider` 恒 true（本 App 无登录体系），总开关是唯一门槛。
- 远程解析（`/api/voice/parse`）只有实现+单测，Release 无 INTERNET，固定 LOCAL。
- 小米/澎湃：需允许「受限设置」+ 省电无限制，否则无障碍服务可能被系统关掉；目前没有“服务被关后提醒”。
- 已结束草稿（DISMISSED/EXPIRED/CONFIRMED）暂留档不自动清理（`purgeFinished` 已备）。
- 分类：截图记账仍留空给用户确认；自动记账按场景默认填「转账/红包/收款」。
- 云端兜底（Cloudflare Worker 等）未做且默认不启用；若要加必须重新确认隐私边界并加回 INTERNET 权限。
- `research/models_llm/` 为本机模型缓存（gitignored）；GitHub Release 附 Qwen3.5 模型供用户下载。
