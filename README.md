# 88铁公鸡

一毛不拔，笔笔清楚。给自己用的安卓记账 App。**纯离线、不联网、账单不出手机。**

**当前版本 v0.7.5（versionCode 13）**：手动记账 + 统计 + 预算 + **本地 AI 截图记账** +
**无障碍自动记账（只读、确认才入账）** + 微信/支付宝账单文件导入（xlsx / CSV）+ 导出备份恢复。

> v0.7.5：设置里新增「**无需弹窗自动记账入账**」开关（默认关＝付款后弹窗确认；开＝识别成功直接入账）；没悬浮窗权限时发通知兜底提醒；诊断信息可导出文件。
> v0.7.2：新增「支付宝付款 / 微信付款」两个消费场景（原来 7 场景只有转账/收款/红包，普通支付判不出来）。
> v0.7.1 修补：小米/澎湃系统会在 App 退到后台后把进程冻结，导致无障碍服务收不到付款事件（实测付款没反应）——
> 现在自动记账开启时会挂一条低优先级常驻通知「自动记账运行中」把服务抬成前台（关掉开关立即消失）。
> 
> v0.7.0 变化：
> - **修复截图识别不了**：LiteRT-LM 的 GPU/OpenCL 后端在真机上“能跑但输出乱码/数值全错”，
>   旧代码只在抛异常时才回退 CPU。现在本地模型默认走 CPU/4 线程（真机实测整张详情截图约 9.4 秒）。
> - **无障碍自动记账回归**（按《自动记账执行命令》文档实现）：总开关默认关 + 首次说明页 + 只读无障碍服务
>   （Release 只监听微信/支付宝）+ 7 种支付场景 + 指纹去重 + 悬浮窗确认（可改金额/分类/商户/备注，30 秒超时）
>   + 确认才入账 + 没有悬浮窗权限就留在首页「待确认」。
> - 数据库升到 v3：草稿状态/场景/解析方式、`txn.draftId` 唯一索引、`dedup_records`；
>   老用户自动补「转账 / 红包(支出) / 收款」分类，并修复 v0.6.0 内置分类被并发插两份的 bug。
> - 仍然**没有 INTERNET 权限**、没有通知监听、没有模拟点击/手势。

---

## 下载安装

**推荐方式**：到 [GitHub Releases](https://github.com/JuiceClaire/tiegongji/releases/latest) 下载两个文件：

1. `tiegongji88-v0.7.5-arm64.apk`（约 74 MiB，内置离线中文 OCR 模型）
2. `Qwen3.5-0.8B_mixed48_h1024.litertlm`（约 464 MiB，本地 AI 模型，SHA-256 见 Release 说明）

先安装 APK，再打开 App：

```
设置 → 本地 AI 模型 → 选择模型文件
```

在系统文件选择器里找到 `Download/Qwen3.5-0.8B_mixed48_h1024.litertlm`，选中并等导入完成即可。导入只需一次。

> 只打了 arm64-v8a（红米 Note 12 Turbo、小米 8 青春版等 arm64 机型可用）。
> release 包继续使用 debug 签名（个人自用，覆盖安装保留账本数据）。

**数据线安装**

```
adb install -r tiegongji88-v0.7.5-arm64.apk
```

---

## 使用方式

### 自动记账（无障碍，只读 + 确认才入账）

1. 打开「设置 → 自动记账（无障碍）」，打开总开关（**默认关闭**，第一次会先弹说明页）。
2. 按卡片上的按钮：
   - 「去开启」→ 系统「无障碍」里打开 **88铁公鸡 自动记账**；
   - 「去授权」→ 允许「显示在其他应用上层」（悬浮窗，用来显示待确认草稿）。
   - 小米/澎湃系统若提示「受限设置」：先到 应用信息 → 右上角菜单 → 允许受限设置，再回来开无障碍；
     另外建议在应用详情把省电策略设为「无限制」，否则锁屏后系统可能不让你无障碍服务继续跑。
3. 正常用微信/支付宝。只有**支付成功页面**才会被识别：
   - 监听范围：Release 只监听 `com.tencent.mm`、`com.eg.android.AlipayGphone`；
   - 7 种场景：微信转出、微信收款、微信发红包、微信收红包、支付宝发红包、支付宝收红包、支付宝收款；
   - 识别结果弹一个小窗（最多 10 条，默认全选，金额/分类/商户/备注可改），30 秒不操作自动关闭；
     点「确认入账」才写账本，点「全部取消」标 DISMISSED，超时标 EXPIRED，都不会入账。
   - 没有悬浮窗权限时不弹窗、不崩溃，草稿留在首页「待确认」里，授权后去那边确认即可。
4. 不想用了：把总开关关掉，或到系统无障碍设置里关掉本服务。

技术事实（也是隐私边界）：

- **只读**：不点击、不滑动、不模拟手势（全工程没有 `performAction` / `dispatchGesture` / `GestureDescription`）。
- **只在本机解析**：`LocalHeuristicParser` 提取金额/方向/分类/商户，绝不联网（App 没有 INTERNET 权限）。
- **去重**：SHA-256 指纹 + 并发锁 + 持久化 TTL 10 分钟（同一页面 10 分钟内不重复弹）；解析失败冷却 30 秒。
  ⚠️ 取舍：同一商户同金额短时间重复支付可能被页面级去重，可手动补一笔。
- **幂等**：确认入账是 Room 事务；`txn.draftId` 唯一索引保证同一张草稿只落一笔账。
- 文档里的远程解析接口（`/api/voice/parse`）只保留实现与单测（`RemoteBillParser`/`AutoBillParser`），
  Release 不申请联网权限，实际永远走 LOCAL。

### 截图记账（本地 AI）

- **App 内选图**：打开「记一笔」→「截图记账」→「从相册选支付截图」
- **相册分享**：相册打开支付截图 → 分享 → 选「88铁公鸡」

```
支付截图（只在内存中解码）
  → PP-OCRv4 本地识字
  → 通用视觉分块（只按 OCR 坐标切小块，不认支付关键词、不选字段）
  → Qwen3.5-0.8B 本地模型（CPU/4 线程）逐块理解金额 / 商户 / 日期 / 收支方向
  → 机械证据校验（模型选的值必须能在 OCR 原文找到）
  → 单笔详情页再让模型在“商户全称/收款方全称”附近抄全称
  → 生成待确认草稿
  → 用户核对并选择分类 → 确认后才入账
```

- 本地模型默认走 **CPU/4 线程**：LiteRT-LM 的 GPU/OpenCL 后端在骁龙 7+ Gen2 上实测“能跑但输出乱码/数值全错”，
  小米 8 青春版 Adreno 512 初始化就失败，所以默认不用 GPU（只在 debug 探针里可显式打开做实验）。
- 自动结果**永远只进草稿表**，不会直接写正式账目；分类留给用户在确认页选择。
- `payApp` 标签优先读取截图文件名里的包名；改名或转发的截图显示「未知」，不影响金额和商户。
- 原图不保存、不上传，解析完全在本机完成。

### 手动记账 / 统计 / 预算

- 首页：本月收支概览 + 待确认入口 + 最近账单
- 记一笔：手动记账 + 截图记账 + 待确认草稿
- 统计：按分类排行
- 预算：月度总预算/分类预算，80% 和 100% 时通知提醒一次（唯一主动通知）

### 账单文件导入 / 导出备份

- 设置页支持微信/支付宝官方账单 xlsx/CSV 导入，按交易单号去重，导入前预览确认
- CSV 导出（UTF-8 BOM，Excel 直接打开）
- JSON 备份/恢复（安全合并，绝不覆盖已有账目）
- 所有文件读写走系统 SAF 选择器，零存储权限

---

## 隐私与安全边界（v0.7.0）

| 权限 / 能力 | 用途 | 说明 |
|---|---|---|
| `POST_NOTIFICATIONS` | 预算提醒 | 唯一主动通知；不再有“自动识别草稿通知” |
| `SYSTEM_ALERT_WINDOW` | 自动记账确认悬浮窗 | 只显示待确认草稿；没授权就不弹，草稿落待确认 |
| 无障碍服务（`PaymentAutoBookService`） | 只读识别微信/支付宝支付成功页文字 | Release 配置只列两个支付包；不点击、不滑动、不自动入账 |
| INTERNET / ACCESS_NETWORK_STATE | **没有** | Manifest 显式 `tools:node="remove"` 移除 |
| 通知监听 / 通讯录 / 短信 / 定位 / 相机 / 录音 | **没有** | — |

- **零模拟点击/手势**：代码里无 `performAction` / `dispatchGesture` / `canPerformGestures` / `GestureDescription`
- **原图不落盘**：截图只在内存里 OCR 后回收；**模型文件私有保存**：SAF 导入 + SHA-256 + 原子落盘
- **系统备份排除**：`allowBackup=false`，数据库/偏好/文件不进系统云备份
- **密码节点不采集**：`isPassword` 节点整棵子树跳过
- **Release 不打印页面正文**：诊断日志只存脱敏元数据（时长、原因码、计数）；模型原文日志只在 debug 构建

---

## 在电脑上构建

环境：JDK 17（`D:\Program Files\Java\jdk-17.0.4`）、Gradle wrapper 8.14.3、compile/target 36、minSdk 26。

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"
.\gradlew.bat clean :app:testDebugUnitTest :app:assembleDebug --offline
.\gradlew.bat :app:assembleRelease --offline
```

产物：`app/build/outputs/apk/release/app-arm64-v8a-release.apk`（arm64 发布包，别分发 universal 包）。

---

## 测试与覆盖矩阵

当前 **266 个 JVM 单测 / 24 个 suite**（v0.6.0 为 167/15，本版新增 99 条）：

| 领域 | 测试 | 覆盖 |
|---|---|---|
| 自动记账核心 | `PageDetectorTest` `TextSanitizerTest` `SceneClassifierTest` `FingerprintTest` `DedupStoreTest` `AutoBookPipelineTest` `LocalHeuristicParserTest` `AutoBillParserTest` `RemoteBillParserTest` | AC-06～AC-13、AC-21：7 场景/3 负样本 fixture、页面判定、清洗、指纹、TTL/冷却、并发锁、12→10、AUTO 降级、HTTP 契约 |
| 截图 AI | `ScreenshotLayoutPlannerTest` `AiResponseValidatorTest` `AiPromptBuilderTest` `FixtureModelOutputRegressionTest` `ModelFilePolicyTest` `ScreenshotImagePolicyTest` | 8 张真实样本回放：金额零错误、订单数一致、负样本 0 单 |
| 核心/数据 | `MoneyTest` `DatesTest` `BudgetProgressTest` `ExportBackupTest` `BillImportMergerTest` `BillTableParserTest` `WechatXlsxSampleTest` `XlsxReaderTest` `DiagnosticLogTest` | 账务/导入导出/诊断脱敏 |

真机验证记录（红米 Note 12 Turbo，Android 13）见 `research/自动记账与截图修复验收报告_2026-12-28.md`。
注意：JVM 单测不经过 R8、不加载 native 库；真实微信/支付宝支付页尚未实测（见“已知限制”）。

### 已知限制

- 自动记账的本地解析是启发式（金额/场景/商户）；页面文案完全不含 7 场景关键词时会忽略（宁可不弹，不误记）。
- 自动记账**还没在真实微信/支付宝支付成功页上实测**（模拟页 + 单测已通过）。
- 小米/澎湃系统：需要允许「受限设置」并把省电策略设为「无限制」，否则无障碍服务可能被系统关掉。
- GPU/OpenCL 后端在本模型上实测不可信，默认禁用。
- 已结束草稿（DISMISSED/EXPIRED/CONFIRMED）目前留档，未自动清理。

---

## 目录结构

```
app/src/main/java/com/tiegongji88/
├── ai/                    本地 AI 截图解析（LiteRT-LM 0.21.0，默认 CPU）
│   ├── AiModels.kt / AiPromptBuilder.kt / AiResponseValidator.kt
│   ├── LocalAiEngine.kt           引擎封装（校验失败自动 GPU→CPU，默认 CPU/4T）
│   ├── ModelFilePolicy.kt / ModelStore.kt
│   ├── ScreenshotAiParser.kt / ScreenshotLayoutPlanner.kt
├── autobook/              无障碍自动记账（纯 Kotlin 核心 + Android 集成）
│   ├── model/ core/               快照/判定/清洗/场景/指纹/去重/流水线
│   ├── parse/                     BillParser / LocalHeuristicParser / RemoteBillParser / AutoBillParser
│   ├── service/                   PaymentAutoBookService / SnapshotAdapter / EventDebouncer
│   ├── overlay/                   OverlayController（XML View + WindowManager）
│   └── runtime/                   AutoBookRuntime / 设置 / 权限检查 / 环形日志 / RoomDedupStore
├── auto/                  截图 OCR 与预算提醒（BudgetNotifier / ScreenshotOcr / ocr/OcrEngine）
├── core/                  Money / Dates / Hashing
├── data/                  Room 数据库 v3、导入导出、备份合并
├── diagnostics/           脱敏本地诊断日志
├── ui/                    Compose 界面（含 settings/AutoBookCard）
├── MainActivity.kt / TiegongjiApp.kt

app/src/debug/             仅 debug：模型探针 AiProbeActivity + 自动记账调试页 DebugPayActivity / DebugLogActivity
research/                  调研报告、真实回归样本与发布说明
dist/                      本地发布 APK 存档（不进 git）
```

---

## 文档索引

- [HANDOVER.md](HANDOVER.md) —— **交接手册**：踩坑编年史、规则现状、真机取证手册（下一个接手的 AI 先读这个）
- [AGENTS.md](AGENTS.md) —— 给后续 AI 编码智能体的项目说明
- [v0.7.0 验收报告（自动记账 + 截图修复）](research/自动记账与截图修复验收报告_2026-12-28.md)
- [v0.7.0 Release Notes](research/release_notes_v0.7.0.md)
- [截图识别失败根因调查](research/截图识别失败根因调查_2026-12-28.md)
- [v0.6.0 实测报告与决策建议](research/端侧AI改造实测报告与决策建议_2026-12-28.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) —— 第三方代码与模型归属