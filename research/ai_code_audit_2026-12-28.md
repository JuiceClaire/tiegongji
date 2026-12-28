# 88铁公鸡 WIP AI 代码审查与安全/需求审计

> **后续状态（2026-12-28）**：本文件是 v0.6.0 改造中间态的审计快照；其中 P0/P1 项已在最终 v0.6.0 中处理（关键词锚点/规则解析已删除，改为视觉分块 + Qwen3.5-0.8B + OCR 证据校验），最终状态以 `research/端侧AI改造实测报告与决策建议_2026-12-28.md` 与源码为准。


- 审计日期：2026-12-28
- 审计方式：只读源码与现有测试结果；未修改现有源码，未操作手机。
- 当前状态：旧 `RulesFastPath`、旧 `auto/parse/` 和读屏/通知自动通道已从源码树删除；截图链路改为 `PP-OCRv4 → ScreenshotAiParser → LiteRT-LM 本地模型 → 草稿`。当前仍是未提交 WIP。
- 现有 JVM 测试：`159` 个测试、`13` 个 suite，现有结果 `failures=0, errors=0`（`app/build/test-results/testDebugUnitTest`）。这些测试不能证明真机 OCR、LiteRT-LM、GPU/CPU fallback 或端到端记账可用。

## 结论摘要

**当前不能直接发布，也不能据此判断“已经完全由内置 AI 工作”。** 最严重的问题不是 prompt 措辞，而是链路仍把“是否出现某个支付关键词”当成订单存在的前置条件，并且会在模型不确定、页面过长、锚点超过上限或模型输出异常时直接把订单丢掉；这与“完全用 AI、拿不准也要留下待核对草稿、不要静默丢单”的目标冲突。

建议先修 3 个 P0（丢单/需求偏差），再处理 P1（错账、卡死、资源泄漏、模型完整性），最后补测试和 release 闸门。下面所有行号均对应当前工作区源码；`app/build/` 中的旧产物只作为交付风险单独列出。

## P0：直接导致丢单或违背“完全由 AI 解析”的目标

### [P0-1] 支付关键词锚点仍是订单存在的前置门禁，且模型看不到无锚点页面

- 位置：`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:45-48`、`:140-155`；`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:16`、`:35-36`。
- 证据：`ScreenshotAiParser.parse()` 先调用 `paymentAnchorIds()`，为空就立即 `return emptyList()`，根本不会调用模型；`buildWindowsAroundAnchors()` 也只围绕这些锚点切窗。`AiResponseValidator.validateWindow()` 再次在窗口内查找 `PAYMENT_ANCHOR`，没有锚点直接返回 `null`。锚点正则是固定中文词组（`付款成功|支付成功|交易成功|收款到账|...`）。
- 影响：OCR 把“支付成功”拆成两行/漏一个字、页面使用“支付完成/已付款/付款完成”等文案、账单列表没有成功文案、或支付结果页只显示金额和商户时，模型完全没机会判断，截图被当成“没有账单”。这不是“AI 解析”，而是关键词规则决定是否进入 AI。也会把 FAQ、营销页中出现“支付成功”的页面送入模型，产生另一类误报。
- 修复建议：把“是否存在订单”和“订单字段抽取”交给模型；至少不要用关键词结果直接 `return emptyList()`。若必须保留机械校验，它只能在模型产出后标记 `needsReview`，不能作为前置门禁。若担心模型在非账单图上乱出单，应让模型输出 `isOrder`/证据行并由校验器要求证据，而不是用固定关键词拦截。
- 需求判定：**不满足“完全用内置 AI、不要规则”的要求**。这是当前最大需求偏差。

### [P0-2] 模型不确定或金额为 0 时被当成“非订单”静默丢弃，而不是待核对草稿

- 位置：`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:38-40`、`:82-89`；`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:72-89`；`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:120-124`。
- 证据：`amountPaid` 为 `null`、非有限数或 `<= 0` 时 `validateWindow()` 直接返回 `null`；`ScreenshotAiParser` 将其记为 `window_no_order` 并 `continue`，不创建 `ParsedDraft`；UI 在 `found == 0` 时只显示“这张图里没有识别到账单”。`amountLine` 找不到证据时虽然会保留 `amountCents=null`，但前提是模型先给出正的 `amountPaid`。
- 影响：0.6B/0.8B 模型漏填字段、输出 0、被 JSON 约束解码截断、金额格式不符合 schema、或 native 推理异常时，用户看到的可能是“没有账单”，而不是“有一笔但待填”。这直接违反“金额认不出也出待填草稿，禁止静默丢弃”的产品红线，也让用户无法在草稿页修正。
- 修复建议：区分三种状态：①模型明确判定非订单；②模型认为可能有订单但字段不完整/校验失败；③基础设施错误。对②必须返回 `ParsedDraft(amountCents=null, needsReview=true, reviewReasons=[...])`；对③保留已成功的窗口结果并向用户显示可重试错误，不能伪装成“没有识别到账单”。同时删除/改写当前把“amountPaid=0 或 noAnchor 直接 null”当作正确行为的测试（`AiResponseValidatorTest.kt:73-78`）。

### [P0-3] 页面行数和锚点数硬截断，后续订单无提示丢失

- 位置：`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:34-45`、`:164-171`；`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:122-130`。
- 证据：OCR 行排序后 `.take(MAX_LINES_TO_MODEL)`，`MAX_LINES_TO_MODEL = 64`；锚点 `.take(MAX_ANCHORS)`，`MAX_ANCHORS = 6`。超出部分没有任何 `ParsedDraft`、没有“截断了 N 行/还有 N 笔未处理”的返回值或 UI 提示。代码注释写着“超出部分提示用户截更精确的图”，但实际没有对应提示。
- 影响：长截图、微信支付消息卡片流、账单列表页（当前手机上已出现 8 笔列表）会丢掉第 7 笔以后以及第 64 行以后的内容；用户会误以为全部识别完了。这属于静默丢单，不能靠“用户自己截短一点”解决。
- 修复建议：将覆盖范围作为解析结果的一部分返回（`coveredLines`、`truncated`、`unprocessedCount`），UI 必须明确显示“还有内容未处理，请补截”；更好的方案是按模型上下文分页/滑窗并允许重叠，或让模型先做整页订单分段，再逐段抽字段。任何截断都必须至少生成“待补全”草稿或显式阻断，不能静默返回空/少单。

## P1：错账、错误字段和运行时卡死风险

### [P1-1] 商户行只校验“行号存在”，没有校验它是否真的是商户

- 位置：`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:109-120`；`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:91-105`；`app/src/main/java/com/tiegongji88/ai/AiPromptBuilder.kt:92-110`。
- 证据：第二次 prompt 让模型从窗口所有行中选一行，schema 枚举包含金额行、日期行、按钮行；`parseMerchantLine()` 只检查 `L<id>` 是否存在于窗口，随后 `merchantText()` 直接返回该行文本并做冒号/“全称”清洗。没有任何“不是金额/日期/状态/按钮”的机械检查，也没有把异常选择标成 `needsReview`。如果模型选了 `￥19.38`，`merchant` 就变成 `￥19.38`，只要主字段没有其他 reasons，`needsReview` 仍可能为 `false`。
- 影响：小模型最常见的错误正是把金额、时间、付款方式或“付款成功”当商户；用户看到的是“高置信度”的错误商户，违反“商户识别准确”的要求。
- 修复建议：让模型同时输出商户原文/证据行并在校验层要求该行不是纯数字、货币金额、日期/时间、状态词或按钮词；更稳妥的是让模型输出商户文本和行号，再要求二者互相匹配，匹配失败或存在多个候选时 `needsReview=true`。不要把“选中了某一行”等同于“选对了商户”。

### [P1-2] 收支方向和 payApp 没有证据校验；非法方向还会静默默认成支出

- 位置：`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:78-86`、`:187-191`；`app/src/main/java/com/tiegongji88/ai/AiPromptBuilder.kt:57-63`。
- 证据：`kind` 只把模型字符串映射成 expense/income；解析失败时 `finalKind = kind ?: TxnKind.EXPENSE`，只添加 `kind` review reason，仍默认支出。`payApp` 只做代码到中文的映射，`未知` 才加 review；如果模型把支付宝详情页说成 `wechat`，代码完全接受，不检查 OCR 中是否有对应证据。`kind` 也没有和负号、收/支文案、金额方向做任何交叉验证。
- 影响：收入被记成支出、支付宝被标成微信，且可能显示为高置信度；分类即使匹配 `kind` 也不能证明方向正确。用户特别要求“方向、payApp 准确”，当前只靠模型自觉。
- 修复建议：至少对 `kind` 和 `payApp` 增加“模型字段 + 证据”双校验；无法确认时保留字段为未知/待核对，不要默认支出。将非法 kind 保留为 `needsReview` 的未知状态，或在 UI 强制用户选择方向后再允许确认。

### [P1-3] 金额证据提取只看每行第一个金额，并把日期/小数误当金额证据

- 位置：`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:17-18`、`:41-46`、`:142-151`。
- 证据：`extractAmountCents()` 对一行内所有匹配先 `mapNotNull`，最后 `firstOrNull`。因此 `订单金额 ￥19.70 实付 ￥19.38` 只返回 `1970`，模型正确选 `19.38` 也会找不到证据而把金额置空。没有货币符号时又退回 `DECIMAL_AMOUNT`，它会匹配日期/时间/版本号中的小数，例如 `2026.12.12` 可被当成 `2026.12` 之类的金额；校验器只比较数值，不检查金额语义。
- 影响：真实账单详情页经常同时出现“订单金额/优惠/实付”，会制造 false negative；日期行又可能制造 false positive。这是金额识别不稳定的直接根因之一。
- 修复建议：让提取函数返回该行所有候选金额及其文本范围，校验器比较完整候选集合；优先使用货币符号/金额字段上下文，明确排除日期、时间、百分比、版本号。对同一行多个金额和 `2026.12.12` 加回归测试；金额证据不足时保留 `amountCents=null + needsReview`，不要因为模型值看似合理就通过。

### [P1-4] 切窗并非注释所说的重叠窗口，锚点位置变化会把相邻订单行带进/带出窗口

- 位置：`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:140-155`；`app/src/main/java/com/tiegongji88/ai/AiModels.kt:27-32`。
- 证据：文档说“重叠窗口覆盖整页”，但实现用 `prev + 1` 和 `next - 1` 把相邻窗口切开，实际是不重叠的；窗口范围还由锚点 ID 的固定前后行数（10/28）决定。如果锚点在订单块开头而不是结尾，`prev + 1` 会把上一单的尾部带进当前窗口；如果锚点在块中间，金额/商户可能在固定 lookback 之外。`nearestAnchor()` 也是按行号距离而非坐标距离。
- 影响：多单截图中的商户、官方全称、日期、金额可能串到相邻订单；不同页面布局下同一套窗口参数会同时造成漏字段和串单。
- 修复建议：先用模型做订单边界/分段（或使用坐标和行块结构做真正的重叠窗口），再在每段内抽取；窗口结果去重应以“证据行坐标/锚点 ID/订单边界”而不是固定行号距离。增加微信支付消息卡片流和 8 笔账单列表的真实 OCR 回归测试。

### [P1-5] 本地推理没有超时/可中断机制，单个窗口失败会中断整张图；小内存设备可能长时间卡住

- 位置：`app/src/main/java/com/tiegongji88/ai/LocalAiEngine.kt:117-139`、`:143-197`；`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:64-71`、`:91-95`；`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:85-140`。
- 证据：`conversation.sendMessage()` 是同步阻塞 native 调用，虽然放在 `Dispatchers.Default`，但没有 `withTimeout`、取消令牌、进度回调或可终止的推理进程。`ScreenshotCard` 的 `runCatching` 会把 `CancellationException` 也当成普通失败；用户离开页面不会中断 native 推理。每个窗口通常调用两次模型（主字段 + 商户），最多 6 个窗口；一旦某次推理异常，`ScreenshotAiParser` 没有逐窗口 `try/catch`，之前已成功的窗口结果也不会返回。
- 影响：在小米 8 青春版（3.6GB RAM、Android 10）上，模型初始化/推理可能非常慢；UI 只能一直显示“本地 AI 正在理解账单…”，用户无法取消，系统还可能因内存压力杀进程。多窗口场景会把耗时成倍放大。
- 修复建议：给每次推理设置超时并允许取消；把 native 推理放进可终止的独立进程/服务，超时只杀推理进程而不是 UI；`generate()` 重新抛出 `CancellationException`，不要把它当 GPU 错误；逐窗口捕获失败并保留已成功草稿；UI 显示预计耗时/已处理窗口数和取消按钮。

### [P1-6] `maxNumTokens=8192` 与最多 64 行 × 240 字符的输入没有预算控制，存在上下文溢出和内存风险

- 位置：`app/src/main/java/com/tiegongji88/ai/LocalAiEngine.kt:77-83`；`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:34-42`、`:52-55`、`:164-171`。
- 证据：引擎固定 `maxNumTokens = 8192`；prompt 最多塞 64 行，每行最多 240 字符，再加指令和分类表。代码没有 token 计数、截断、分页或“超过上下文则报错”的明确分支。中文 OCR 文本通常接近一字符一 token，极端输入可明显超过 8192；在 3.6GB 设备上，过大的上下文/KV 缓存也会放大内存压力。
- 影响：长页面可能初始化成功但推理失败、输出被截断或触发 OOM；错误又会被当成“没有订单”或一般失败。
- 修复建议：根据模型真实 tokenizer/上下文长度计算输入预算；对窗口设置硬上限并显式分页；优先减少每个窗口的行数和重复 prompt，而不是固定 8192 硬顶。真机 benchmark 必须同时记录输入 token、输出 token、峰值内存和失败率。

### [P1-7] GPU 初始化失败路径没有关闭已创建的 Engine，且 fallback 捕获 `Throwable` 会吞掉取消和严重错误

- 位置：`app/src/main/java/com/tiegongji88/ai/LocalAiEngine.kt:73-111`、`:121-139`、`:199-208`。
- 证据：`val created = Engine(...)` 后调用 `created.initialize()`；如果 `initialize()` 抛异常，`catch (t: Throwable)` 只记录日志并继续 CPU 尝试，`created` 没有被 `close()`。老 Adreno 上 GPU 初始化失败正是当前已知场景，反复失败会积累 native 句柄。`generate()` 的 `catch (t: Throwable)` 会捕获 `CancellationException`、`OutOfMemoryError` 等并触发 `forceCpu=true`、关闭引擎、CPU 重试；取消也会变成一次额外推理。`close()` 用 `synchronized(this)`，而 `ensureEngine()` 使用 `initMutex`，并发关闭与初始化没有共同锁。
- 影响：GPU 失败重试/取消会泄漏 native 资源或执行用户已取消的长任务；并发关闭可能导致 native use-after-close。
- 修复建议：在初始化 catch 中 `runCatching { created.close() }`；只捕获明确的推理/初始化异常，重新抛出 `CancellationException` 和 `Error`；GPU 失败后设置一次性 `forceCpu`，后续初始化直接用 CPU；`close()` 与 `ensureEngine()` 使用同一互斥区，避免关闭正在使用的 Engine。

### [P1-8] 正常 App 路径不会关闭 OCR 引擎；构造失败还会泄漏已打开的 ONNX session

- 位置：`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:68-70`、`:158-191`；`app/src/main/java/com/tiegongji88/auto/ScreenshotOcr.kt:31-48`、`:51-58`、`:119-125`；`app/src/main/java/com/tiegongji88/auto/ocr/OcrEngine.kt:39-48`、`:302-305`。
- 证据：`ScreenshotCard` 用 `remember { ScreenshotOcr(context) }` 创建引擎，但没有 `DisposableEffect` 调用 `close()`；切 tab、旋转屏幕或重新进入“记一笔”时，新的 `ScreenshotOcr` 会再创建 3 个 ONNX session，旧对象没有显式释放。`OcrEngine` 的 `init` 先创建 `detSession`、再创建 `recSession`/`clsSession`/字典；其中任一步失败，已创建的 session 没有 finally 关闭。`ScreenshotOcr.close()` 也没有和 `engineMutex`/正在执行的 `recognize()` 同步。
- 影响：在 3.6GB 设备上反复进入页面会积累 native 内存和文件句柄；OCR 初始化失败时也会留下半套 session。并发关闭还可能造成 native 崩溃。
- 修复建议：用 `DisposableEffect` 在离开 composition 时关闭 OCR；把 `recognize()` 与 `close()` 放进同一生命周期/互斥保护；`OcrEngine` 构造使用局部变量 + `try/catch`，失败时关闭已创建的 session；把“初始化失败”作为可显示错误而不是静默残留。

### [P1-9] 模型文件提交顺序会造成“标记已通过但目标文件仍是旧/坏文件”的假 Ready

- 位置：`app/src/main/java/com/tiegongji88/ai/ModelStore.kt:255-258`、`:83-110`、`:151-186`。
- 证据：导入时先 `atomicReplace(markerTemp, marker)`，再 `atomicReplace(part, target)`。如果第二步失败（磁盘满、权限/文件系统异常、进程被杀），新的 `.sha256` 标记已经提交，而目标文件可能仍是旧的同大小坏文件；`status()` 只检查文件存在、长度等于 `expectedBytes` 和标记内容，不重新算 hash，于是会返回 `Ready`。`verifyHash()` 存在但生产路径没有调用（只看到定义）。
- 影响：模型文件损坏或旧内容可能被当成官方模型加载，轻则加载失败，重则 native 崩溃；用户看不到真实原因。
- 修复建议：先提交模型文件，再提交 marker，并为中断/失败提供清理或恢复；至少在首次加载或“Ready 但上次加载失败”时调用 `verifyHash()`。给 `ModelStore` 加可注入失败点的 JVM/Robolectric 测试，覆盖“marker 成功、模型 move 失败”和进程中断场景。

### [P1-10] 正式入账的指纹检查不是原子操作，`txn.fingerprint` 也不是唯一索引，可能重复入账

- 位置：`app/src/main/java/com/tiegongji88/data/db/Entities.kt:10-28`；`app/src/main/java/com/tiegongji88/data/db/Daos.kt:22-23`、`:67-68`；`app/src/main/java/com/tiegongji88/data/LedgerRepository.kt:352-384`。
- 证据：`confirmDraft()` 先 `txnDao.fingerprintExists(draft.fingerprint)`，再 `txnDao.insert(...)`，然后删草稿；没有 Room 事务/唯一约束。`txn.fingerprint` 只是普通索引（`Index("fingerprint")`），不是 unique。用户快速双击确认或两个协程同时确认同一指纹时，两边都可能看到不存在并各自插入。
- 影响：同一笔支付生成两条正式账目，破坏“自动通道防重复”的核心承诺；之后只能人工删除。
- 修复建议：将 `confirmDraft()` 的检查、插入、删草稿放进 `db.withTransaction`；给 `txn.fingerprint` 建唯一索引（或对非空指纹使用唯一部分索引/冲突策略），并处理冲突返回 `Duplicate`。需要数据库版本升级和迁移测试。

## P2：重要稳健性、模型适配和隐私问题

### [P2-1] 截图去重指纹只用“图片哈希 + 槽位号”，模型漏单/重排时会碰撞

- 位置：`app/src/main/java/com/tiegongji88/core/Hashing.kt:16-21`；`app/src/main/java/com/tiegongji88/data/LedgerRepository.kt:302-338`；`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:114-121`。
- 证据：`offerParsedDrafts()` 用 `Hashing.ocrSlotFingerprint(imageHash, index)`，index 是模型输出顺序。模型两次识别顺序变化、第一次漏一笔后第二次在槽位 0/1 产生不同订单，或同一图在重启后重新导入时，旧草稿会占住槽位，导致新订单被 `insertIgnore` 当重复丢掉，或者旧错误草稿无法更新。
- 影响：同一截图重复处理不可靠；模型输出越不稳定，越容易出现“明明识别出但提示已经记过”。
- 修复建议：指纹至少绑定稳定的 OCR 证据（锚点/坐标块/页面位置）或解析后归一化的订单身份；不要把可变输出顺序当身份。若要支持“重新识别同一图”，应提供明确的替换/合并策略并保留历史槽位。

### [P2-2] 识别失败/无订单也会被加入 `handledHashes`，用户无法在同一会话重试

- 位置：`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:97-101`、`:120-124`。
- 证据：`result.onSuccess` 无论 `found` 是否为 0 都执行 `handledHashes.add(hash)`；随后同一张图再次选择会直接提示“刚处理过了，跳过”。首次因 OCR 误读、模型漏单、无锚点或截断而返回 0 时，用户不能重新尝试。
- 修复建议：只有确实创建了草稿/确认重复时才标记 handled；`found == 0` 或解析不完整时允许重试，并保留失败原因/覆盖范围。

### [P2-3] 读取整张图片做 SHA-256 使用 `readBytes()`，没有大小上限

- 位置：`app/src/main/java/com/tiegongji88/ui/add/ScreenshotCard.kt:87-90`。
- 证据：`openInputStream(uri)?.use { it.readBytes() }` 把整个图片一次性读入堆内存；之后再解码 Bitmap、创建像素数组、运行 OCR 和模型。恶意/超大图片 URI 或异常相册文件会放大峰值内存。
- 修复建议：流式 `MessageDigest` + 固定缓冲计算 hash，并在解码前限制/检查尺寸和字节数；不要为了 hash 保留整张图片字节数组。

### [P2-4] 单个窗口的模型异常会丢掉此前已成功的订单

- 位置：`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:64-106`。
- 证据：`engine.generate(primaryPrompt, ...)` 和 `engine.generate(merchantPrompt, ...)` 没有逐窗口异常隔离；只有 `validateWindow()` 的 `AiParseException` 被捕获。第 2 个窗口 native 推理/约束解码异常会直接跳出整个 `parse()`，第 1 个窗口的 `bestByKey` 不会返回。
- 修复建议：逐窗口捕获并记录结构化错误，保留成功草稿；对失败窗口生成“待补全”或返回部分成功结果；UI 区分“全部成功/部分成功/失败”。

### [P2-5] 模型策略写死为单一 Qwen3.5-0.8B，无法在正式路径试验其他端侧模型

- 位置：`app/src/main/java/com/tiegongji88/ai/ModelFilePolicy.kt:13-17`；`app/src/main/java/com/tiegongji88/ai/ModelStore.kt:121-145`；`app/build.gradle.kts:127-133`。
- 证据：文件名、字节数和 SHA-256 全部固定为 `Qwen3.5-0.8B_mixed48_h1024.litertlm`；`ModelStore.importModel()` 只按这一组常量校验，正式 UI 无法加载 MiniCPM/Qwen3-0.6B 等其他模型。debug probe 可以用 `setDebugModelForProbe()` 绕过，但正式路径没有模型注册表或能力选择。`build.gradle.kts` 注释仍写 `Qwen3-0.6B.litertlm`，与当前策略不一致。
- 影响：用户要求“搜其他端侧模型并验证”，但当前发布路径只能接受一个硬编码模型；无法根据 3.6GB 设备的真实速度/准确率切换。
- 修复建议：引入显式的受支持模型清单（每个模型独立文件名校验、大小/hash、能力/内存/上下文约束），至少先在 debug/benchmark 路径做 Qwen3-0.6B、Qwen3.5-0.8B、MiniCPM5-1B 的 A/B；正式版本只启用通过真机准确率和内存闸门的模型。不要用一个常量代替模型选型。

### [P2-6] 高置信度是机械推导的，不包含模型不确定性，也没有商户/方向/payApp 的证据检查

- 位置：`app/src/main/java/com/tiegongji88/ai/AiResponseValidator.kt:93-105`；`app/src/main/java/com/tiegongji88/ai/AiModels.kt:43-55`；`app/src/main/java/com/tiegongji88/ai/ScreenshotAiParser.kt:99-105`。
- 证据：`confidence = if (reasons.isEmpty()) "high" else "low"`，`needsReview = reasons.isNotEmpty()`；模型没有输出概率/置信度，校验器也没有把商户选择异常、payApp 无证据、kind 无证据、窗口被截断等加入 reasons。一个看起来字段齐全但商户/方向错误的 0.6B 输出会显示“高”。
- 修复建议：把不确定性显式建模为 `reviewReasons`（`merchant_suspicious`、`kind_unverified`、`pay_app_unverified`、`coverage_truncated` 等），并在 UI 上区分“模型说完整”和“机械证据完整”；模型选择商户失败或存在多个候选时不得显示 high。

## P2/P3：Debug probe、日志、备份和交付风险

### [P2-7] debug probe 不会进 release，但 debug APK 的导出 Activity 会展示/落盘完整账单 OCR 和识别结果

- 位置：`app/src/debug/AndroidManifest.xml:4-9`；`app/src/debug/java/com/tiegongji88/debug/AiProbeActivity.kt:43-99`；`app/src/main/AndroidManifest.xml:28-60`。
- 证据：probe 位于 `app/src/debug` source set，release 源码清单没有它；但 debug manifest 把它声明为 `android:exported="true"`，并设置 `showWhenLocked/turnScreenOn`。Activity 会把完整 OCR 行、商户、金额、官方全称、日期、分类写入 `files/probe_results.txt`（`:79`、`:84-97`），并直接显示在锁屏可见的 TextView（`:99`）。异常路径也不会保证 `ocr.close()` 执行。
- 影响：debug 包安装期间，任何其他 App 都可以启动这个 exported Activity；个人账单文本会出现在锁屏和持久化结果文件中。它不属于正式 release 代码，但不能把 debug APK 当作安全包分发。
- 修复建议：保留 debug source set 隔离；把 probe 改为 `exported=false` 或只允许 adb/debug 签名调用；只输出脱敏指标（数量/耗时/错误码），不要落盘完整 OCR/商户/金额；结果文件用完删除；用 `try/finally` 关闭 OCR/Engine。

### [P3-1] `LocalAiEngine` 把异常 message 直接写入 logcat，绕过诊断日志的脱敏层

- 位置：`app/src/main/java/com/tiegongji88/ai/LocalAiEngine.kt:179-181`；`app/src/main/java/com/tiegongji88/diagnostics/DiagnosticLog.kt:18-24`、`:62-77`。
- 证据：`Log.e("TiegongjiAi", "infer failed: ${t.javaClass.simpleName}: ${t.message}")` 原样记录 `t.message`；`DiagLog` 对敏感键/长文本有脱敏，但这条 logcat 绕过了它。当前正常调用路径主要传元数据，不能证明所有 native 异常 message 都安全；若 LiteRT 把 prompt/输出片段带进异常文本，就会进入系统日志。
- 修复建议：logcat 只记录异常类型/错误码/后端和耗时；需要排查时用 `DiagLog` 的摘要机制，不直接拼接 `t.message`。`ScreenshotAiParser` 的 `Log.d` 只记录长度，当前没有账单原文，属于可保留项。

### [P3-2] 备份隐私边界基本正确，但 CSV 导出丢失官方商户全称

- 位置：`app/src/main/res/xml/backup_rules.xml:6-12`；`app/src/main/res/xml/data_extraction_rules.xml:3-12`；`app/src/main/java/com/tiegongji88/data/export/BackupCodec.kt:53-56`、`:112-119`；`app/src/main/java/com/tiegongji88/data/export/CsvExporter.kt:19-36`。
- 证据：`allowBackup=false`，备份规则排除了 database/sharedpref/file；JSON 备份包含 `merchantLegal`，但不包含草稿 `rawText` 或诊断日志；`CsvExporter` 表头只有“商家”，不导出 `merchantLegal`。因此备份隐私没有发现原文/模型泄漏，但用户用 CSV 导出时会丢失“收款方全称”这一新字段。
- 修复建议：如果 CSV 是给用户长期保存的账单格式，增加“商户全称”列并同步更新 CSV 测试；如果不希望改变表头，至少在导出说明中明确 CSV 不含该字段。

### [P3-3] 当前 build 目录的旧合并清单仍包含已删除的读屏/通知服务，交付前必须 clean 重建核验

- 位置（构建产物，不是源码）：`app/build/intermediates/merged_manifests/release/processReleaseManifest/arm64-v8a/AndroidManifest.xml:61-85`；`app/build/outputs/logs/manifest-merger-release-report.txt:85-92`。
- 证据：当前源码 `app/src/main/AndroidManifest.xml` 已没有旧服务，且显式 remove 了 INTERNET/ACCESS_NETWORK_STATE（`:16-26`）；但现有 `app/build` 的 release 合并清单仍列旧 `PaymentNotificationListener`、无障碍服务及旧 config。它说明工作区中有旧构建缓存/旧产物。
- 风险：如果直接用未重新构建的 APK 或增量缓存交付，用户可能拿到旧的无障碍/通知代码，或者误以为源码清理已经生效。
- 修复建议：发布流程必须 `clean` 后重新 `assembleRelease`，对最终 APK/合并清单再次检查：无 INTERNET/ACCESS_NETWORK_STATE、无旧服务、无 `AiProbeActivity`；同时删除/隔离旧 `dist` 产物，避免误分发。

## 已确认的安全/需求正面项

- **无 INTERNET 权限声明**：`app/src/main/AndroidManifest.xml:16-26` 显式移除 `INTERNET`、`ACCESS_NETWORK_STATE`、前台服务、WakeLock、BOOT_COMPLETED；源码中未发现网络客户端调用。最终仍必须检查 release 合并清单。
- **无模拟点击/手势**：源码搜索未发现 `performAction`、`dispatchGesture`、`canPerformGestures`；旧读屏/通知服务已从源码 manifest 移除。
- **原图不落盘**：`ScreenshotOcr` 只在内存解码并 `recycle()`（`ScreenshotOcr.kt:31-47`）；`ScreenshotCard` 只把图片 hash 和 OCR 文本交给草稿/DB，未保存原图。注意 debug probe 的 `probe_results.txt` 是调试文本结果，不是原图，但仍含敏感 OCR 文本。
- **诊断日志脱敏设计**：`DiagnosticLog` 对敏感键、控制字符、长字符串、6 位以上数字做了摘要/掩码（`DiagnosticLog.kt:18-24`、`:62-77`、`:304-345`），并限制 256KB；正常调用点的日志基本是计数/耗时/类名。例外是 `LocalAiEngine` 的 logcat `t.message` 和 debug probe 的完整结果。
- **数据库迁移**：`AppDatabase` 为 v2，新增 `merchantLegal` 的 `MIGRATION_1_2` 与 `2.json` schema 对得上（`AppDatabase.kt:23`、`:37-43`）；没有破坏式迁移。缺少迁移测试是覆盖缺口，不是已确认的迁移错误。
- **备份**：JSON 备份包含账目/分类/预算和 `merchantLegal`，不包含草稿原文、诊断日志或模型；系统备份规则排除 database/sharedpref/file。未发现通过备份把草稿 OCR 原文或模型文件带出手机的路径。

## 新增测试审查与覆盖缺口

当前 `159` 个 JVM 测试全绿，但覆盖结构与旧版相比明显收缩：

- 新增的 `AiPromptBuilderTest.kt` 只检查 prompt/schema 文本（`:23-62`），不验证真实模型是否遵守 schema。
- 新增的 `AiResponseValidatorTest.kt` 只测单个金额行、简单日期/分类和“有/无锚点”分支（`:50-125`）；其中 `:73-78` 还把“amountPaid=0 或 noAnchor 直接 null”固化为期望，正好掩盖了 P0-1/P0-2 的丢单问题。没有测试一行多个金额、日期小数误匹配、商户选了金额行、非法 kind、payApp 证据冲突。
- 新增的 `ModelFilePolicyTest.kt` 只测常量和纯函数，没有测试 `ModelStore` 流式导入、取消、原子提交、marker/模型不一致、损坏文件、hash 复核。
- 新增的 `ScreenshotImagePolicyTest.kt` 只测尺寸策略；没有 OCR 资源生命周期、并发 `close()`、构造失败清理测试。
- 新增的 `DiagnosticLogTest.kt` 对脱敏、并发、容量和异常降级覆盖较好（`:38-352`），这是当前新增测试中质量最高的一块。
- 旧 `RealScreenshotGateTest` 及旧解析/OCR 回归测试已从工作区删除（见 `git status` 的删除列表）；当前没有真实截图端到端闸门，也没有 `ScreenshotAiParser`、窗口切分、截断/漏单、模型失败部分成功、GPU→CPU fallback、数据库 v1→v2 迁移测试。159 个 JVM 测试不能替代这些闸门。

建议最少补以下测试/闸门后再决定发布：

1. 真实截图 OCR 回归：微信支付消息 feed 3 单、微信账单列表 8 单、微信/支付宝详情页、风景照/服务消息负样本；金额零容忍，商户/日期/方向/payApp 字段逐项断言。
2. 无锚点但含订单的页面、第 7 个锚点、超过 64 行页面、OCR 拆字/缺字页面，断言不会静默返回空且 UI 有未处理提示。
3. 模型返回空、0、非法 JSON、amount 不在 OCR 中、商户选金额行、kind/payApp 冲突，断言保留待核对草稿而不是丢单。
4. `ModelStore` 失败注入、取消、模型 hash 错误、marker/文件提交中断、重复导入。
5. Room v1→v2 迁移和 `confirmDraft` 并发双击测试。
6. 真机 GPU 初始化失败/推理失败/CPU fallback/内存峰值/取消耗时记录。

## 建议修复顺序（给后续开发决策）

1. **先止血（P0）**：移除“无锚点直接 return”，区分非订单与解析失败，所有不确定/截断/模型失败至少产出待核对草稿或明确阻断；给用户显示未处理数量。
2. **再修字段正确性（P1）**：多金额候选、日期排除、商户行语义校验、kind/payApp 证据校验；用真实截图逐字段回归。
3. **再修运行时（P1）**：超时/取消/独立推理进程、GPU 失败资源关闭、OCR 生命周期、上下文预算和 3.6GB 设备内存实测。
4. **再修数据与模型管理（P1/P2）**：模型原子提交与 hash 复核、正式入账事务/唯一索引、稳定去重指纹、可配置受支持模型清单。
5. **最后才做 release**：clean 重建、合并清单核验、无 INTERNET/无手势核验、debug probe 隔离、迁移和真机闸门全部通过后再定版。

## 审计边界说明

本报告只覆盖当前工作区源码和已有 JVM 测试结果；没有在手机上重新运行、没有修改源码，也没有把旧的 `research` 真机结果当作本 WIP 已通过的证据。报告中“手机/3.6GB”相关结论是结合当前代码风险与设备条件的审计判断；实际模型速度、OOM、GPU 行为和最终准确率仍必须在真机上逐项验证。