# HANDOVER.md —— 给下一个接手「88铁公鸡」的 AI 智能体

> 写给**下一个接手这个项目的 AI 编码智能体**。2026-12-30 定稿，对应版本 **v0.7.4（versionCode 12）**。
> 这里只写“文档里没写、但踩过才知道”的东西：踩过的坑、为什么这么改、别碰哪里、下一步该做什么。
> 权威顺序仍然是：**源码 > research/ 里的实测报告 > AGENTS.md > README.md > 本文件**。

---

## 0. 三十秒速览

- 纯离线安卓记账 App（Kotlin + Compose + Room v3），**没有 INTERNET 权限**，单用户自用，remote = `git@github.com:JuiceClaire/tiegongji`。
- 两条自动通道，都遵守“**用户点确认才入账**”：
  1. **截图记账**：用户选图/分享图 → PP-OCRv4 → 通用视觉分块 → Qwen3.5-0.8B（**CPU/4 线程**）→ OCR 证据校验 → 草稿。
  2. **无障碍自动记账（v0.7.0 回归）**：只读无障碍服务（Release 只监听微信 `com.tencent.mm` + 支付宝 `com.eg.android.AlipayGphone`）→ 快照 → 清洗 → 页面判定 → 场景分类 → 指纹去重 → 本地启发式解析 → 悬浮窗确认 → 事务入账。
- 手机：红米 Note 12 Turbo（23049RAD8C，Android 13 / 澎湃）。所有真机结论都来自这台机器。
- 当前测试：**279 tests / 24 suites**（`.\gradlew.bat :app:testDebugUnitTest --offline`）。
- 已发布：v0.7.0 → v0.7.4 五个 Release（tag 同名），资产 `tiegongji88-vX.Y.Z-arm64.apk` + `Qwen3.5-0.8B_mixed48_h1024.litertlm`。

---

## 1. 先读什么（建议顺序）

1. `AGENTS.md`（现状/红线/构建/发布流程）
2. 本文件（血泪史 + 规则现状）
3. `research/release_notes_v0.7.0.md` → `v0.7.4.md`（每一版修了什么、证据是什么）
4. `research/自动记账与截图修复验收报告_2026-12-28.md`（AC 验收 + v0.7.0~0.7.3 的排查记录）
5. `research/截图识别失败根因调查_2026-12-28.md`（GPU 乱码的深层调查）
6. 源码：`app/src/main/java/com/tiegongji88/autobook/**`

---

## 2. 环境 / 构建 / 发布

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"
Set-Location D:\SaveHub_Zcode\test2
.\gradlew.bat :app:testDebugUnitTest --offline     # 279 tests / 24 suites
.\gradlew.bat :app:assembleRelease --offline      # 产物 app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

- 发版：bump `versionCode/versionName` → 测试 → assembleRelease → `aapt2 dump permissions` 核验 → 拷 `dist/88铁公鸡-vX.Y.Z-arm64.apk` → 写 `research/release_notes_vX.Y.Z.md` → commit+push → 打 tag → GitHub Release（用 `research/repro/gh_auth.ps1` 读凭据管理器 token）→ 上传 APK + 模型两个资产。
- 上传大文件用 `curl.exe --data-binary @file`（PowerShell `Invoke-RestMethod` 传 486MB 模型/78MB APK 会卡住；curl 十几秒搞定）。**注意**：PowerShell 里 `"$up?name=..."` 会把 `$up?name` 当变量名 → 必须用 `$up + "?name=..."`。
- Release 权限必须只有：`POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`（+ 系统动态 receiver）。**没有 INTERNET / ACCESS_NETWORK_STATE**。
- Release 的无障碍配置必须只有 `com.tencent.mm,com.eg.android.AlipayGphone`（debug 覆盖配置在 `src/debug/res/xml/accessibility_service_config.xml`，多一个 `com.tiegongji88.debug`）。
- Release 不能有 `DebugPayActivity / DebugLogActivity / AiProbeActivity`。

---

## 3. 代码地图（只列“关键中的关键”）

```
com.tiegongji88.autobook/                 ← 无障碍自动记账（v0.7.0 起）
  model/AutoBookModels.kt                 NodeSnapshot/PageSnapshot/SceneType(9个)/RuleConfig/SceneRuleSet/…
  core/PageDetector.kt                    白名单 + 否定信号一票否决 + (强信号≥1 或 弱信号≥2)
  core/TextSanitizer.kt                   text+contentDescription、跳 password 子树、导航词整行过滤、保序去重、NFKC、2000字截断、<4字→空
  core/SceneClassifier.kt                 按 SceneRuleSet 顺序匹配；非微信/支付宝包（仅 debug 模拟页）按文案里「微信/支付宝」推平台
  core/Fingerprint.kt                     sha256("pkg|SCENE|去空白小写文本")
  core/DedupStore.kt                      接口 + InMemoryDedupStore(TTL 10min / 失败冷却 30s)
  core/AutoBookPipeline.kt                开关→包名→overlayBusy→清洗→判定→场景→in-flight锁+去重→解析→过滤→markPrepared/markFailed
  parse/LocalHeuristicParser.kt           ★ 金额/商户/付款方式/分类 的规则全在这（改这里要看第 6、7 节）
  parse/RemoteBillParser.kt / AutoBillParser.kt   远程解析（有单测，Release 无 INTERNET 恒走 LOCAL）
  service/PaymentAutoBookService.kt       ★ 无障碍服务：快照 + 前台保活（startForeground）+ 事件防抖
  service/SnapshotAdapter.kt              深度≤30、节点≤600、isPassword 子树跳过
  service/EventDebouncer.kt               每包 350ms
  overlay/OverlayController.kt            单实例 TYPE_APPLICATION_OVERLAY，30s 超时，可改金额/分类/商户/备注，勾选确认
  runtime/AutoBookRuntime.kt              ★ 集成层：pipeline→软去重→落草稿→弹窗；确认/取消/超时回调
  runtime/RoomDedupStore.kt               dedup_records 表
  runtime/AutoBookPrefs.kt                SharedPreferences("autobook"): enabled / onboarding_accepted
  runtime/AutoBookPermissions.kt          无障碍是否开启（先读 Settings.Secure 字符串，再兜底 AccessibilityManager）
  runtime/AutoBookEventLog.kt             内存环形日志（DebugLogActivity 展示）

com.tiegongji88.data/                     Room v3: txn/draft/category/budget/dedup_records
com.tiegongji88.ai/                       截图 AI（LocalAiEngine 默认 CPU/4T；ScreenshotAiParser；AiResponseValidator…）
com.tiegongji88.ui/settings/AutoBookCard.kt   设置页「自动记账（无障碍）」卡片（总开关/说明页/权限引导）
com.tiegongji88.ui/add/AddScreen.kt       DraftsScreen（待确认卡片、看识别原文、来源标签）
app/src/debug/…                            DebugPayActivity（7 场景模拟页）/ DebugLogActivity（环形日志）/ AiProbeActivity
```

---

## 4. 数据模型要点（Room v3）

- `draft` 关键列：`kind, amountCents, suggestedCategoryId, merchant, merchantLegal, note, source, payApp, occurredAt, createdAt, fingerprint(UNIQUE), rawText, needsCloudHelp, accountHint, confidence(REAL), scene, parseMode, status`。
  - `status`：`PENDING / CONFIRMED / DISMISSED / EXPIRED`；待确认列表只显示 PENDING；取消/超时改状态留档（不再 delete）。
  - `rawText` 存的是**清洗后的页面原文**（≤1200 字）——待确认卡片「看识别原文」读的就是它，**它是排查解析问题最值钱的现场**。
- `txn` 关键列：`draftId`（唯一索引，防同草稿入账两次）、`fingerprint`、`source`、`merchant`、`merchantLegal`。
- `dedup_records`：`fingerprint PK, firstSeenAt, lastSeenAt, expiresAt, kind`。
- 迁移：`MIGRATION_1_2`、`MIGRATION_2_3`（`app/schemas/.../{2,3}.json`）。**改 Entity 前先 bump `@Database(version)`**，否则 KSP 会把旧版本 json 覆盖掉（见过一次，从 git 恢复）。
- `seedCategories` 有 `Mutex`（并发插两份的坑，见 6.3）；启动时还会 `repairDuplicateBuiltInCategories()` 与 `ensureAutoBookCategories()`（补支出「转账」「红包」、收入「收款」）。

---

## 5. 两条链路的实现细节

### 5.1 截图记账
- `ScreenshotOcr`（PP-OCRv4 det/rec/cls，ONNX Runtime）→ 结果带坐标；`ScreenshotLayoutPlanner` 只按 OCR 坐标切“通用视觉块”（**不认支付关键词**）。
- 每块给 Qwen 的 prompt 是 4 字段短合同 `{amount,merchant,date,kind}`，`enableResponseFormat=true` + JSON schema；`ThinkingConfig(false,0)` 必须关 thinking。
- `AiResponseValidator.parseBlock` 把模型选择**绑定回 OCR 原文证据**（金额必须是短金额行、商户能回绑到同一块的行、日期取唯一日期行、± 号决定方向、全称必须是“全称”标签附近的原文）。
- `LocalAiEngine.generate(..., accept)`：`accept = AiResponseValidator::isJsonObject`。GPU 输出若是坏 JSON 会自动切 CPU 重跑并**本进程不再用 GPU**。
- **GPU/OpenCL 在本模型上不可信**（见 6.1/6.2）→ 默认 `Backend.CPU(threadCount=4)`；`allowGpu` 默认 false，只有 `enableGpuExperiment()`（debug 探针）能开。**别把 GPU 设回默认**。
- 截图草稿由 `LedgerRepository.offerParsedDrafts(drafts, imageHash, rawText)` 写入，指纹 = `Hashing.ocrSlotFingerprint(imageHash, index)`。

### 5.2 无障碍自动记账
1. `PaymentAutoBookService.onAccessibilityEvent`：只收 `TYPE_WINDOW_STATE_CHANGED|TYPE_WINDOW_CONTENT_CHANGED`；包名必须 ∈ `watchedPackages()`（Release = 微信 + 支付宝）；`AutoBookPrefs.enabled` 为 true；`!OverlayController.isShowing`；`EventDebouncer` 350ms/包。
2. `SnapshotAdapter.capture(rootInActiveWindow)`（同步，深度≤30、节点≤600）。
3. `scope.launch { app.autoBook.handlePage(snapshot) }` → `AutoBookPipeline.process(page)`：
   `DISABLED → NOT_LOGGED_IN(恒 true) → PACKAGE_NOT_ALLOWED → OVERLAY_BUSY → EMPTY_TEXT/TEXT_TOO_SHORT → NOT_PAYMENT_PAGE → SCENE_UNKNOWN → (in-flight 锁 + dedup.isDuplicate) → DUPLICATE → parser.parse → 过滤 amountCents>0 → take(10) → markPrepared/markFailed → Success/Ignored`。
4. `AutoBookRuntime.onSuccess`：
   - **软去重**（v0.7.4）：`repo.hasRecentSameAmount(amount, kind, now-10min)` 命中 → 记 `SOFT_DUPLICATE` 直接 return（不建草稿不弹窗）。
   - `repo.offerAutoBookDrafts(...)`：指纹 `fp = 流水线指纹`（第 0 条）或 `sha256("fp#i")`；已入账 → 跳过；已 PENDING → 跳过；DISMISSED/EXPIRED 的同指纹旧草稿会被**重新激活**。
   - 无悬浮窗权限 → `overlay_permission_missing`，草稿留 PENDING；有权限 → `OverlayController.show(...)`（主线程）。
5. 悬浮窗回调：`onConfirm(edits)` → 逐条 `repo.confirmDraft(...)`（Room 事务：`markConfirmed` 行数!=1 中止 → insert txn（draftId 唯一））；`onCancel` → `dismissDraft`（DISMISSED）；`onTimeout`（30s 无操作）→ `expireDrafts`（EXPIRED）；确认后查预算提醒。
6. 前台保活（v0.7.1）：`onServiceConnected` / `onAccessibilityEvent` / `onStartCommand` 都会 `syncForeground()`：`enabled && 无障碍已开` → `startForeground(1001, 低优先级常驻通知「自动记账运行中」)`，否则 `stopForeground`。**这是小米上能收到事件的前提**。

---

## 6. 踩坑编年史（最重要的一章：每条都是真机实锤）

### 6.1 v0.5.0 —— R8 剥掉 ONNX Runtime JNI 反向调用成员 → 选图即 SIGABRT
- **现象**：截图记账一点“从相册选支付截图”进程直接死（native abort）。
- **根因**：R8 fullMode 把 `OnnxModelMetadata` 构造器等“Java 侧看似没人用”的成员改名/剥掉，native 侧 `GetMethodID` 拿不到 → JNI Check abort。
- **修复**：`app/proguard-rules.pro` 整包 `-keep class ai.onnxruntime.** { *; }`（LiteRT-LM 同理 `com.google.ai.edge.litertlm.**`、`litert.**`）。**不能删**。
- 详见 `research/截图记账闪退排查报告_2026-12-17.md`。

### 6.2 v0.6.0 → v0.7.0 —— 「截图识别不了」：GPU/OpenCL 输出乱码
- **现象**：导入最新模型、选支付截图 → “识别失败”（诊断：`engine_init_ok backend=GPU/OpenCL` → `block_parse_failed AiParseException`）。
- **根因**：骁龙 7+ Gen2 上 LiteRT-LM GPU/OpenCL **能初始化、能跑完 128 步**，但输出是乱码，甚至“结构合法数值全错”的 JSON（`{"amount":")","merchant":"-",…}`）。旧代码只把“抛异常”当失败 → 垃圾被当成“没识别到账单”。小米 8 青春版（Adreno 512）则是 GPU 初始化就报 `Invalid work group size`。
- **修复**：`LocalAiEngine` 默认 `Backend.CPU(threadCount=4)`（真机一张详情约 9.4s，比 GPU 失败路径还快）；保留 `generate(accept)` 的 GPU→CPU 兜底；`enableGpuExperiment()` 仅 debug 探针；debug 构建才打印模型原文；`ScreenshotCard` 的 `stage` 不再被提前清空。
- 详见 `research/截图识别失败根因调查_2026-12-28.md`。

### 6.3 v0.7.0 —— 内置分类被插了两份（并发 seed）
- **现象**：`category` 表里 18 个内置分类出现两份（id 1~18、19~36）。
- **根因**：`AppDatabase.Callback.onCreate` 与 `TiegongjiApp.onCreate` **并发**调 `seedCategories`，两边都看到 count==0。
- **修复**：`seedMutex`（Mutex）串行化 + 启动时 `repairDuplicateBuiltInCategories()`（把重复分类下的 txn/draft/budget 迁到保留项再删；只动 builtIn）。

### 6.4 v0.7.0 —— 开发期踩到的小坑（都修了，别踩回去）
- **KSP 覆盖旧 schema**：改了 Entity 但没 bump `@Database(version)`，KSP 直接把 `2.json` 写成了新结构。→ 改 Entity 前先 bump。
- **`uiautomator dump` 会临时关掉无障碍服务**：MIUI 上每次 `adb shell uiautomator dump` 都会让已开启的无障碍服务 `enable=false→true` 一轮（服务 `onDestroy`→`onServiceConnected`）。**验收自动记账期间别 dump**（用 `screencap` 看界面；要读文字先确认无损）。
- **debug 模拟页的文字会被读进快照**：服务开了 `FLAG_INCLUDE_NOT_IMPORTANT_VIEWS`，`importantForAccessibility=noHideDescendants` 也挡不住；DebugPayActivity 的按钮/状态文字必须用「中性词」（不能出现 微信/支付宝/红包/转账/收款/支付），并且“触发内容变化”只能切 1x1 隐形 View 的显隐（不改文字），否则指纹会变。
- **SceneClassifier 的平台判定**：debug 模拟页的包名是 `com.tiegongji88.debug`，不是微信/支付宝包 → `platformOf()` 在非两个包时按文案里「微信/支付宝」推平台；Release 走不到（白名单先拦）。
- **`SessionProvider` 恒 true**：本 App 没有登录体系；`NOT_LOGGED_IN` 分支只有单测覆盖。

### 6.5 v0.7.1 —— 付款时收不到事件：MIUI 后台冻结（Greeze）
- **现象**：v0.7.0 装好、权限都给、切到支付宝付款，App 毫无反应；诊断日志整段空白。
- **根因**：MIUI 的 `GreezeManager` 会把退到后台约 1 分钟的 App 进程**冻结**（系统日志可见 `THAW uid=10341 … reason: Activity Front`），冻结期间无障碍事件不送达。
- **修复**：`PaymentAutoBookService` 在 `enabled && 无障碍已开` 时 `startForeground(1001, 低优先级常驻通知)`，`foregroundServiceType="specialUse"`，声明 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` 权限、`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`；关开关即 `stopForeground`。设置页切开关后 `PaymentAutoBookService.requestSync()` 立即同步。
- **验证方法**：`adb shell "dumpsys activity services com.tiegongji88 | grep isForeground"` 应 `isForeground=true`；切桌面 80s 后拉支付宝，日志里应能看到 `ignored … package=com.eg.android.AlipayGphone` 且**没有** 10341 的 Greeze THAW。

### 6.6 v0.7.2 —— 「支付了没反应」：7 基线场景没有「普通消费付款」
- **现象**：v0.7.1 后事件都收到了（`NOT_PAYMENT_PAGE`/`SCENE_UNKNOWN`/`EMPTY_TEXT` 十几条），但支付宝付款后不弹窗。
- **根因**：文档的 7 场景只有 转账/收款/发红包/收红包，**没有「支付宝/微信普通消费付款」**。用户从浏览器拉起支付宝收银台（`MspUniRenderActivity` → `MspContainerActivity`）付款，结果页被判成 `SCENE_UNKNOWN`。
- **修复**：新增 `ALIPAY_PAY`、`WECHAT_PAY`（支出，默认分类「其他」），关键词 `支付成功/付款成功/交易成功/支付完成/付款完成`；排除收款/红包词与账单详情特征（`当前状态/交易单号/账单服务/申请电子凭证`），避免翻旧账单重复弹。
- 诊断增强：`Ignored` 时补 `length / payOk / yuan / okWord` 4 个不含正文的特征，下次判不出能一眼定位。

### 6.7 v0.7.3 —— 支付宝结果页：商户名错成「式」、分类只会「其他」
- **真机原文**（从「看识别原文」+ 图库截图拿到）：
  `支付成功¥1.00 / 支付成功 / 1.00 / 帆芯电子 / ¥1.00 / 付款方式 / 广发银行储蓄卡(1105) / 回首页`
- **Bug**：① 店名「帆芯电子」是**没有标签的独立一行**，旧逻辑只认 `收款方/商户 xxx`；② 正则用「付款方」前缀命中了「付款方式」→ 截出商户「式」；③ 「付款方式」和值分两行 → `accountHint` 取不到；④ 分类只回退「其他」。
- **修复**：标签后必须是 冒号/空白/行尾（正则 `(?:\s*[:：]\s*|\s+|$)`）；新增**裸行店名兜底**（2~24 字、不含数字/¥/含噪声词/冒号结尾）；`付款方式` 标签单独一行时取下一行作为 accountHint；`chooseCategory()` 关键词表（电子→购物…）；DraftCard/悬浮窗标题显示付款方式；来源标签「旧版自动（可能误判）」→「自动记账」。
- 回归 fixture：`alipay_pay_result.txt`。

### 6.8 v0.7.4 —— 微信扫码 ¥22：弹窗重复弹、确认后打开微信还弹
- **现象**：16:56 微信扫码支付成功（H5「支付完成/支付成功 ¥22/商户名称 泗纶生记烧腊」）弹窗正确；之后**微信会话列表**上反复弹「微信转出 · ¥22 · 转账 · 浮窗」，确认后重开微信还弹；账本被写入 7 条 22.00。
- **证据**：录屏 `Screenrecorder-2026-12-30-17-04-57-953.mp4`、截图 `Screenshot_2026-12-30-16-56-37-909_com.tencent.mm.jpg`、诊断 `prepared scene=WECHAT_TRANSFER_OUT fingerprint=e7d61fc5`。
- **根因**：
  1. 微信会话列表「微信支付」那行的消息预览是 **`[3条] 已支付¥22.00`**，而 `WECHAT_TRANSFER_OUT` 的 requiredAny 里有 **「已支付」** → 整个会话列表被当成转账成功页。
  2. 会话列表文字会变（新消息 / 未读数 / 时间）→ 指纹变 → 再当新的一笔 → 再弹；**同一张 H5 结果页**文字也会变（广告位等）→ 同笔产生多个不同指纹。
  3. 会话列表的「浮窗」、H5 页的「实付：」被裸行兜底当成了商户名。
- **修复**（四层）：
  1. **删掉弱关键词「已支付 / 已付款」**（WECHAT_TRANSFER_OUT / WECHAT_PAY / ALIPAY_PAY）。→ 别再往 requiredAny 里加它们。
  2. `negativeSignals` 加「文件传输助手」「已登录平板」（微信会话列表固定特征）→ `NOT_PAYMENT_PAGE`。
  3. **软去重**：`AutoBookRuntime.onSuccess` 先查 `repo.hasRecentSameAmount(amount, kind, now-10min)`（txn.createdAt>=since 或 PENDING draft.createdAt>=since）→ 命中记 `SOFT_DUPLICATE` 不建草稿不弹窗。
  4. 商户噪声词扩充（浮窗/文件传输助手/订阅号/服务号/公众号/微信团队/已登录平板/折叠/置顶/实付/应付/下单/时间/单号/编号/流水/广告）+ 冒号结尾标签行不当商户；餐饮词表补 烧腊/烧鹅/烧鸭/叉烧/卤味/粤菜/粥/饭/面/火锅… 
- 回归：`wechat_chat_list.txt`（不算支付页、不命中场景）、`wechat_pay_h5.txt`（命中 WECHAT_PAY，¥22 / 泗纶生记烧腊 / 餐饮）。

### 6.9 v0.7.5 —— 「付款后不弹窗」：悬浮窗权限被系统清掉了 + 新增自动入账开关

- **现象**：2026-12-31 03:39 与 15:31 两笔支付宝付款（¥5.00 帆芯电子等）识别成功、草稿进了「待确认」，但**没有弹悬浮窗**，用户只能开 App 手动确认。
- **取证**：v0.7.5 新增的「导出诊断文件」（写到 `/sdcard/Android/data/com.tiegongji88/files/diagnostics_export.txt`）里：
  `15:31:07 prepared ALIPAY_PAY fp=c97d4867` → `15:31:07 overlay_permission_missing draftCount=1`（03:39 同）；
  而 21:30 那笔是 `prepared → overlay_confirmed`（正常）。
  → **根因：那一刻 SYSTEM_ALERT_WINDOW（显示在其他应用上层）权限不在**（`appops get com.tiegongji88 SYSTEM_ALERT_WINDOW` 的访问时间只到 21:30）。
  权限为何丢的不确定（换版本 / 系统清理都有可能），但代码本来的行为就是「没权限 → 不弹窗、草稿留待确认」——**没告诉用户**是真问题。
- **修复**：
  1. **设置 → 自动记账卡片 → 新增开关「无需弹窗自动记账入账」**（`AutoBookPrefs.autoConfirm`，默认 false）：
     开 → `AutoBookRuntime.autoConfirmDrafts()` 直接把 PENDING 草稿 `confirmDraft` 入账（不弹窗）；
     关 → 老流程：悬浮窗 → 确认入账。
  2. **兜底通知**：`AutoBookNotifier.notifyPending()` —— 无悬浮窗权限 / `OverlayController.show()` 失败时，
     发通知「自动记账：待你确认（¥xx）」，点击走 `MainActivity.ACTION_OPEN_DRAFTS` 进待确认页。
  3. **可观测**：`OverlayController.show()` 返回 `String?`（null=成功；否则 `NOT_MAIN_THREAD / ALREADY_SHOWING / EMPTY_ITEMS / NO_OVERLAY_PERMISSION / NO_WINDOW_MANAGER / ADD_FAILED:<异常>`），
     runtime 写诊断 `overlay_not_shown{reason:…}`；`isShowing` 与 `rootView` 不一致时自动纠正；
     `AutoBookPermissions.canDrawOverlays()` 在 `Settings.canDrawOverlays` 为 false 时再用 `AppOpsManager.checkOpNoThrow` 复核一次。
  4. **导出诊断**：设置 → 诊断信息 →「导出诊断文件（存到本机）」→ `DiagLog.exportToExternal(context)`。
- **验证**：debug 包真机走通 auto-confirm：`prepared ALIPAY_RECEIVE` → `auto_confirmed confirmed=1 requested=1`，无悬浮窗窗口，DB draft=CONFIRMED + txn 落库（draftId 唯一）。
- **教训**：任何“静默失败”的分支（没权限/加窗失败/被系统清权限）都必须①写诊断原因②给用户一个可见的兜底反馈。`overlay_permission_missing` 以前只写诊断，用户啥也看不到。

---

## 7. 规则与词表现状（改词之前的必读）

### 7.1 SceneRuleSet.DEFAULT 顺序（=优先级）
1. `WECHAT_RED_PACKET_SEND`：requiredAll 红包 + requiredAny 已发出/红包已发出/发出红包/发送成功
2. `WECHAT_RED_PACKET_RECEIVE`：requiredAll 红包 + requiredAny 已领取/领取成功/已存入零钱/已收
3. `ALIPAY_RED_PACKET_SEND`：红包 + 已发出/发出红包/发送成功/已发送
4. `ALIPAY_RED_PACKET_RECEIVE`：红包 + 已领取/领取成功/已收/收到
5. `WECHAT_TRANSFER_OUT`：requiredAny **转账成功/已转账/转账给/付款成功**（**已删 已支付**）；excluded 收款到账/已收款/待收款
6. `WECHAT_RECEIVE`：收款到账/已收款/收款成功/二维码收款/已存入零钱
7. `ALIPAY_RECEIVE`：收款成功/已收款/到账/收钱码/已存入余额
8. `ALIPAY_PAY`（v0.7.2 扩展）：**支付成功/付款成功/交易成功/支付完成/付款完成**；excluded 收款成功/已收款/收款到账/已存入余额/二维码收款/收钱码/红包 + 当前状态/交易单号/转账单号/账单服务/申请电子凭证
9. `WECHAT_PAY`：同上关键词 + excluded 再加 已存入零钱/转账成功/已转账/转账给

### 7.2 RuleConfig
- strongSignals：支付成功, 付款成功, 交易成功, 转账成功, 已转账, 收款成功, 已收款, 到账, 红包已发出, 红包已领取, 已存入零钱, 已存入余额
- weakSignals：转账, 红包, 收款, 付款, 支付（金额正则 `[¥￥]\s*\d+(\.\d{1,2})?` 另算 1 个弱信号）
- negativeSignals：待收款, 待支付, 支付失败, 交易关闭, 已取消, 未支付, **文件传输助手, 已登录平板**
- navigationWords（清洗时整行删）：返回, 关闭, 更多, 微信, 支付宝, 查看详情, 完成, 取消, 账单, 详情
- 数值：maxTextChars 2000 / minTextChars 4 / maxDrafts 10 / dedupTtlMs 600_000 / failCooldownMs 30_000 / debounceMs 350 / 软去重窗口 600_000

### 7.3 LocalHeuristicParser 的三个正则/词表（都在这个文件里）
- 金额：keywordAmountRegex（实付|应付|付款|支付|转账|收款|金额|余额 + 数字）、currencyAmountRegex（¥/￥）、bareAmountRegex（带小数的裸数字）→ 优先关键/货币组，多候选取最大。
- 商户：`merchantRegex` 标签后必须有 冒号/空白/行尾；`merchantNoiseKeywords` 噪声词表；`extractBareMerchant` 裸行兜底（2..24 字、不含数字/¥/冒号结尾/噪声词）。
- 商户标签：收款方名称|收款方|收款人|付款方|商户名称|商户全称|商户|商家|转账给|转给|付款给|商品说明|商品
- 付款方式：`accountHintRegex` `^(支付方式|付款方式|扣款方式)\s*[:：]?\s*(.*)$`；空值取下一行。
- 分类关键词（仅 PAY 场景）：餐饮/交通/购物/日用/住房/通讯/娱乐/医疗/学习/宠物 → 猜不到才「其他」。
- **改词表的纪律**：别把 `已支付/已付款` 加回 requiredAny；别把「浮窗/服务号/订阅号/文件传输助手/公众号」从噪声词里删；别把「文件传输助手」从 negativeSignals 删。每次改都要在 `app/src/test/resources/autobook/` 里加一条**真机原文 fixture** 再改。

---

## 8. 真机取证 & 调试手册（adb）

- 设备：`adb devices -l` → `11bbeb83`（Redmi Note 12 Turbo，Android 13）。包名：release `com.tiegongji88` / debug `com.tiegongji88.debug`。
- **诊断日志**（release 只有脱敏元数据，无正文）：打开 App → 设置 → 滑到底「诊断信息」→「看看记录」→ uiautomator dump 那个 `text='{…}'` 的节点（只有最后 30 行）；或「复制诊断信息」。
- **看识别原文**：待确认卡片 → 「看识别原文」→ uiautomator dump 该节点 = 清洗后的页面原文（最值钱）。
- **截图/录屏取证**：图库最近文件：`/sdcard/DCIM/Screenshots/`、`/sdcard/DCIM/ScreenRecorder/`（录屏可用 `ffmpeg -vf fps=1,scale=270:-1,tile=5x3` 拼帧速览）。
- **Greeze 检查**：`adb logcat -d -v time | grep Greeze | grep 10341` → 有 `THAW … Activity Front` 说明刚被冻结过。
- **无障碍状态**：`adb shell settings get secure enabled_accessibility_services`（用户原有 3 个服务 + `com.tiegongji88/com.tiegongji88.autobook.service.PaymentAutoBookService`，**不要删别人的**）。
- **悬浮窗权限**：`adb shell appops set com.tiegongji88 SYSTEM_ALERT_WINDOW allow`；检查 `appops get`。
- **前台保活**：`adb shell "dumpsys activity services com.tiegongji88 | grep isForeground"`。
- **注意 1**：`uiautomator dump` 会关掉/重开无障碍服务（MIUI）——要观察是否弹窗请用 `screencap`；dump 后记得再看一眼 `enabled_accessibility_services`。
- **注意 2**：`adb shell input text` 不能输入中文（会 NPE）——要填中文只能用别人手机的输入法或 UI 手动。
- **注意 3**：release 包不可 `run-as`（非 debuggable），读不了 DB / 文件；要用 debug 包或让 App 自己显示（诊断/看识别原文）。
- 截图分析：把图拉到 `%TEMP%\tg\` 用 `view_image` 看；录屏先抽帧。

---

## 9. 使用体验上的不足（下一个 Agent 优先做的）

按优先级：
1. **分类猜不全**：`guessCategory` 只是关键词表，命中不了就「其他」。可考虑：用户确认时的分类选择 → 记住“商户→分类”映射（本地偏好）下次自动带出；或补更多商户关键词。
2. **商户名偶尔为空**：H5 页面文字结构不稳定（标签/值同行或换行、无标签）；「看识别原文」是最好的一手资料。
3. **同一笔仍可能产生多条草稿**（H5 文字变）：目前靠软去重（同金额同方向 10 分钟内）挡；软去重也会**误伤**“10 分钟内同额同方向的第二笔真实消费”（当前接受这个取舍）。想更准：可把「同商户+同金额+同天」组合当软键，或对文本做归一化（去时间/条数/广告）再做指纹。
4. **无障碍被系统关掉没提醒**：`AutoBookPermissions.isAccessibilityEnabled` 已有，可在 App 回到前台时检查并提示/一键跳转。
5. **Debug 工具只在 debug 包**：`DebugPayActivity`（7 场景）、`DebugLogActivity`（环形日志）——release 不包含。
6. **已结束草稿不清理**：`DraftDao.purgeFinished(cutoff)` 已备，可在启动/定期调用。
7. **截图 AI 速度**：CPU/4T 一张详情约 9.4s（比 v0.6 的 GPU 失败路径快），可再试线程数/分块合并优化（别回 GPU）。
8. **远程解析**：`RemoteBillParser`/`AutoBillParser` 有实现和单测，但 Release 无 INTERNET、固定 LOCAL。要启用远程必须重新确认隐私边界 + 加回 INTERNET 权限（并更新 red line 文档）。
9. **尚未实测的真实场景**：微信红包收发、微信收款、支付宝红包、支付宝收款 的真实页面（目前实测覆盖：支付宝收银台消费、微信扫码 H5 消费、微信会话列表误触、支付宝账单详情排除）。

---

## 10. 这台设备（用户手机）的当前状态备忘（2026-12-30 晚）

- App：`com.tiegongji88` **v0.7.4**，无障碍已开、悬浮窗已授权、前台保活运行中；`autobook` prefs: enabled=true, onboarding_accepted=true。
- 账本：12月30日 1 条「餐饮 / 泗纶生记烧腊 / -22.00」（已从 7 条重复清理为 1 条并改餐饮）；12月15日「餐饮 / 帆芯电子 / -4.99」；12月28日「购物 / (商户名已清空) / -1.00」（旧 bug 的「式」已清掉，用户可自行补商户名）。
- 4 条「浮窗」垃圾草稿已清空（清空全部待确认）。
- 用户安装的是 release（debug 签名）。每次覆盖安装保留数据；`adb install -r app-arm64-v8a-release.apk`。
- 用户很在意“真的能用”：每次改完务必真机复测（微信扫码 / 支付宝收银台 / 微信会话列表 / 微信聊天页）。

---

## 11. 发布记录

| 版本 | versionCode | 关键内容 |
|---|---|---|
| v0.7.0 | 8 | 截图 GPU→CPU 修复；无障碍自动记账回归；DB v3；分类去重修复 |
| v0.7.1 | 9 | 前台保活（FOREGROUND_SERVICE specialUse 常驻通知）修 MIUI Greeze 冻结 |
| v0.7.2 | 10 | ALIPAY_PAY / WECHAT_PAY 消费付款场景；诊断特征 |
| v0.7.3 | 11 | 真机原文修正：无标签店名、付款方式换行、分类词表 |
| v0.7.4 | 12 | 会话列表误判（去 已支付 词 / 否定信号 / 软去重 / 噪声词 / 餐饮词表） |

每个 tag 都有同名 GitHub Release（APK + 模型两个资产）。本地 `dist/` 归档了各版本 arm64 APK（gitignored）。

---

## 12. 交接自检清单（Do / Don't）

**Do**
- 改规则前先写/改 fixture（`app/src/test/resources/autobook/*.txt`，优先用真机原文）。
- 改完跑 `:app:testDebugUnitTest --offline`（当前 279/24）。
- 真机验证：微信会话列表（不应弹）→ 微信扫码支付（应弹 1 次、同页文字再变也不重复）→ 支付宝收银台支付（应弹 1 次，同笔不重复）→ 账单详情页（不应弹）。
- 每次发版写 `research/release_notes_vX.Y.Z.md` 并更新 README/AGENTS 的版本号。
- 用户手机上做过的数据清理/修改要写进 `research/自动记账与截图修复验收报告_2026-12-28.md`。

**Don't**
- 不要删 `proguard-rules.pro` 的 `ai.onnxruntime.**` / `litertlm` keep。
- 不要把 `LocalAiEngine` 的默认后端改回 GPU。
- 不要在 requiredAny 里加回「已支付/已付款」；不要删 `文件传输助手/已登录平板` 否定信号；不要删噪声词里的「浮窗/服务号/订阅号/公众号/实付」。
- 不要给 Release 加 INTERNET 权限（隐私承诺）。
- 不要在任何代码里用 `performAction` / `dispatchGesture` / `GestureDescription`（红线）。
- 不要把 `uiautomator dump` 当作自动记账验收的实时观测手段（会打断无障碍服务）。
- 不要动用户原有的 3 个无障碍服务项（助盲类），只能追加/移除我们自己的 service。