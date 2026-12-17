# 88铁公鸡

一毛不拔，笔笔清楚。给自己用的安卓记账 App。**纯离线、不联网、账单不出手机。**

**当前版本 v0.5.1**：手动记账 + 统计 + 预算 + 自动记账（读屏 / 通知 / 截图三通道）
+ 微信/支付宝账单文件导入（xlsx / CSV）+ 导出备份恢复 + 红米保活引导。

> v0.5.1 修复了 v0.5.0 截图记账选图即闪退的严重 bug（R8 混淆剥掉 ONNX Runtime
> 的 JNI 反射目标）。详见 [排查报告](research/截图记账闪退排查报告_2026-12-17.md)。
> **用 v0.5.0 的请直接覆盖安装本版。**

---

## 下载安装

**方式零（推荐）**：去 [GitHub Releases](https://github.com/JuiceClaire/tiegongji/releases/latest)
下载 `tiegongji88-v0.5.1-arm64.apk`（约 54 MB，含离线中文 OCR 模型），传到手机点开安装。
小米会提示「未知来源」，允许即可。

> 只打了 arm64 架构（红米 Note 12 Turbo 是这个）。装到 32 位老手机会失败，那是预期的。

**方式一（数据线）**
1. 手机：设置 → 我的设备 → 全部参数 → 连点「OS 版本」7 次，打开开发者模式
2. 设置 → 更多设置 → 开发者选项 → 打开「USB 调试」
3. 数据线连电脑，手机弹窗点「允许」
4. 电脑上执行：
   ```
   adb install -r "tiegongji88-v0.5.1-arm64.apk"
   ```
   adb 在 `C:\Users\86183\AppData\Local\Android\Sdk\platform-tools\adb.exe`

> release 包用的是 debug 签名（个人自用够了）。要长期用建议换成自己的 keystore。

---

## 开启自动记账（三步）

### 第一步：红米保活设置（必做）

MIUI/HyperOS 默认会掐后台，不做这些自动记账会失灵：

1. **允许受限制的设置** ← **最关键，不做这步无障碍开关是灰的**
   应用信息 → 高级设置 → 允许受限制的设置
   （HyperOS 3 改到了：应用信息 → 权限管理 → 右上角三个点）
2. **允许自启动**：应用信息 → 权限管理 → 自启动
3. **省电策略设为「无限制」**：应用信息 → 省电策略
4. **最近任务加锁**：上滑打开最近任务，长按本 App 卡片 → 点锁图标

App 的「设置」页有同样的图文引导和直达按钮。

### 第二步：给系统权限

进 App「设置」页，两条通道各有一张卡片：

- **读屏自动记账（推荐）**：点「去开无障碍」→ 找到"88铁公鸡·自动记账"→ 打开
- **通知栏记账（保险丝）**：点「去给通知使用权」→ 找到"88铁公鸡·通知记账"→ 打开

### 第三步：打开 App 内开关

**两道锁都要开**：系统权限给了之后，还要把卡片右边的开关打开才工作。
卡片上会显示当前状态（"无障碍已开启" / "还没开无障碍"），缺哪步一目了然。

### 第三条通道：截图记账（兜底）

自动记账失灵、或你不想开无障碍时用：
- **相册分享**：在相册里打开支付截图 → 分享 → 选「88铁公鸡」→ 自动识别 → 弹草稿
- **App 内选图**：「记一笔」页顶部「从相册选支付截图」

识字用 **PP-OCRv4 mobile 三件套**（det/cls/rec ONNX 模型内置 assets）+ ONNX Runtime
推理，引擎移植自开源项目拾账（MIT）。**不联网、不需要谷歌服务**，原图不保存不上传。
账单详情页（没有支付成功字样的）也能认，但会标记不太确定让你核对方向。

### 账单文件导入

微信/支付宝官方导出的账单文件（xlsx 或 CSV）：设置页 → 导入账单 → 选文件。
自研轻量 xlsx 读取（zip+XML，不引 Apache POI），按交易单号去重，导入前预览确认。

### 试一笔

去微信/支付宝付一笔小额，付完看通知栏有没有弹"支出 ¥X.XX　点一下核对入账"。
点进去核对金额和分类，**点确认才入账**。

---

## 自动记账怎么工作的

```
支付成功页 / 支付通知 / 支付截图
        ↓
  只盯四个 App（微信/支付宝/美团/抖音，含极速版和美团外卖）
        ↓
  排除列表页、首页、验证码、活动推送
        ↓
  本地规则解析：金额、商家、收支方向、猜分类
  （截图通道：PP-OCRv4 识字 → 版面解析管线）
        ↓
  算防重复指纹（App+方向+金额+商家+5分钟时间桶）
        ↓
  存成待确认草稿 → 通知栏提醒
        ↓
  你核对 → 点确认 → 才落成正式账目
```

**明确不做的事**
- 不模拟任何点击、滑动、手势（代码里零 `performAction` / `dispatchGesture`）
- 不看名单外的任何 App
- App 内开关关掉就立刻停止
- 抓到的文字只在本机解析，**没有 INTERNET 权限，传不出去**

认不出金额时也会存草稿，但标记"金额待填"让你核对——比丢掉一笔账好。

---

## 在电脑上构建

```bash
./gradlew :app:assembleDebug        # 调试包
./gradlew :app:assembleRelease      # 发布包（R8 混淆 + 资源收缩）
./gradlew :app:testDebugUnitTest    # 298 个单元测试
```

> **发 release 前必跑真机冒烟**：JVM 单测不经过 R8，拦不住 JNI/混淆类问题
> （v0.5.0 截图记账选图闪退就是这么漏出去的）。手机连 adb、屏幕亮着时执行：
> `powershell -NoProfile -ExecutionPolicy Bypass -File research\repro\repro_picker.ps1`
> 输出 GREEN 才发包。原委见 [排查报告](research/截图记账闪退排查报告_2026-12-17.md)。

**环境**
- JDK 17：`D:\Program Files\Java\jdk-17.0.4`（已写进 `gradle.properties`；
  本机 JAVA_HOME 未设，命令行构建前先 `$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"`）
- Android SDK：`C:\Users\86183\AppData\Local\Android\Sdk`（见 `local.properties`）
- Gradle 8.14.3 走腾讯云镜像，依赖走阿里云镜像——不开代理也能构建
- git 访问 GitHub 需走系统代理（`-c http.proxy=http://127.0.0.1:7890`）

**体积说明**：v0.3.0 是 1.37 MB（ML Kit 版）；v0.5.x 换 PP-OCRv4 ONNX 三件套后
arm64 包约 54 MB（模型 16 MB + ONNX Runtime native 库）。识别质量比 ML Kit 中文好一档
（小字/负号/店名），代价是体积。APK 通过 GitHub Releases 分发，不进 git。

**R8 血泪教训**：`proguard-rules.pro` 里 `-keep class ai.onnxruntime.** { *; }`
**绝对不能删**。ONNX Runtime 的 Java 成员大量被 JNI C++ 侧反向调用，R8 看不见这些引用，
一剥就是 native SIGABRT 闪退，try/catch 救不了。

---

## 隐私与安全

- **没有 INTERNET 权限**。第三方 AAR 可能合并进 INTERNET / ACCESS_NETWORK_STATE，
  manifest 里用 `tools:node="remove"` 显式移除。加任何第三方库后都要重新核验权限。
- 数据存在 App 私有数据库 `tiegongji88.db`。
- 系统云备份**已明确排除**账单数据库、偏好和文件。备份用 App 内导出（已实现）。
- 网络安全配置明确 `cleartextTrafficPermitted="false"`。
- 两个服务都只能被系统绑定（`BIND_ACCESSIBILITY_SERVICE` / `BIND_NOTIFICATION_LISTENER_SERVICE`），
  别的 App 冒充不了。无障碍服务用自己的类名，不借用其它组件的名字。
- 截图识字全本地：原图不保存不上传，识别完即回收。

---

## 设计取舍与第三方归属

学了 Momi 记账（逆向分析，报告仅本地存档）的优点：自动抓到的账单先进草稿、
防重复指纹、只读屏不模拟操作、权限克制；避开它被批评的问题：明文传输写死 false、
备份排除敏感数据、发布包不含调试探针。

- 支付页识别规则参考开源项目 [fen](https://github.com/Aj002Th/fen)（Apache-2.0）的思路。
- OCR 引擎移植自 **拾账 Photo Ledger**（MIT），见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 仓库许可证 GPL-3.0（见 LICENSE）。

---

## 测试覆盖（298 个，全绿）

| 测试文件 | 数量 | 覆盖什么 |
|---|---|---|
| MoneyTest | 18 | 金额解析：货币符号、千分位、超两位小数拒绝、溢出、往返一致 |
| DatesTest | 9 | 月份区间左闭右开、跨年、闰年二月、月末归属 |
| BudgetProgressTest | 8 | 进度计算、超支、零额度不除零、进度条封顶 |
| BillParserTest | 33 | 四个 App 的真实通知文案、噪音排除、方向判断、指纹去重 |
| PaymentPageRulesTest | 26 | 支付页识别、列表页排除、文字清洗、包名过滤、端到端解析 |
| PageSeenMemoryTest | 10 | 页面去重记忆 |
| ExportBackupTest | 25 | CSV BOM/转义、备份往返、合并去重、坏文件拒绝、空备份 |
| ScreenshotParserTest | 16 | 四个 App 截图、账单详情页兜底、方向不误判、风景照拒绝 |
| OcrPostProcessorTest | 50 | OCR 后处理：文本清洗、坐标规整、置信度过滤 |
| MerchantMatcherTest | 10 | 商家名归一与匹配 |
| DraftNormalizerTest | 8 | 草稿规范化 |
| RulesFastPathTest | 9 | 规则快路径 |
| RealScreenshotGateTest | 8 | 真实截图闸门：OCR 行+坐标 → 解析管线 → 逐单核对硬字段 |
| BillImportMergerTest | 22 | 账单导入合并去重 |
| BillTableParserTest | 21 | 微信/支付宝表头识别、列映射 |
| XlsxReaderTest | 16 | 自研 xlsx 读取：共享字符串、内联字符串、空单元格 |
| WechatXlsxSampleTest | 9 | 微信官方导出样本端到端 |

注意：JVM 单测**不经过 R8、不加载 native 库**。混淆/JNI 类问题只有真机冒烟能拦
（见上文闸门脚本）。真实截图 fixture 含个人交易数据，公开仓库中的处理方式见 AGENTS.md。

---

## 里程碑

- [x] **M1** 骨架 + 手动记账 + Room + 统计 + 预算 + 设置引导
- [x] **M2** 通知栏通道 + 草稿确认 + 防重复指纹 + 通知提醒
- [x] **M3** 无障碍读屏 + 四 App 页面规则 + 双锁开关控制台
- [x] **M4a** CSV 导出 + JSON 备份 + 安全合并恢复（SAF 选择器，零存储权限）
- [x] **M4b** 截图 OCR 兜底（PP-OCRv4 ONNX 纯离线，相册选图 + 分享入口）
- [x] **M4c** 微信/支付宝账单文件导入（xlsx/CSV，交易单号去重）
- [ ] **M5** 云端 AI 兜底（Cloudflare Worker，可选开关默认关）

二期待议：语音记账、多账本、报销退款、加密云备份、消费人格。

---

## 目录

```
app/src/main/java/com/tiegongji88/
├── core/              Money（金额用分存）、Dates（本地时区归月）
├── auto/              自动记账
│   ├── BillParser.kt              文字 → 账单（金额/商家/方向/分类）
│   ├── PaymentPageRules.kt        支付页识别规则
│   ├── TriggerThrottle.kt         事件节流
│   ├── PageSeenMemory.kt          页面去重记忆
│   ├── PaymentAccessibilityService.kt   读屏通道（只读）
│   ├── PaymentNotificationListener.kt   通知通道
│   ├── AutoSettings.kt            双锁开关 + 授权状态
│   ├── DraftNotifier.kt           通知栏提醒
│   ├── ScreenshotOcr.kt           截图识字入口（模型拷贝/缩放/引擎生命周期）
│   ├── ScreenshotParser.kt        截图 App 识别
│   ├── ocr/OcrEngine.kt           PP-OCRv4 det/cls/rec + ONNX Runtime 推理
│   └── parse/                     版面解析管线（卡片流/版面/快路径/商家匹配/草稿规范化）
├── data/
│   ├── db/            Room 实体、DAO、数据库（schemas 导出在 app/schemas）
│   ├── model/         枚举、预置分类
│   ├── export/        CSV 导出、JSON 备份编解码、安全合并策略
│   ├── importer/      微信/支付宝账单文件导入（自研 xlsx 读取）
│   └── LedgerRepository.kt   业务入口
├── ui/
│   ├── home/          首页：概览 + 公鸡说话 + 按天账单 + 编辑
│   ├── add/           记一笔 + 截图记账卡片 + 待确认草稿
│   ├── stats/         统计排行
│   ├── budget/        预算
│   ├── settings/      自动记账控制台 + 导出备份 + 导入 + 红米引导
│   ├── components/    分类图标
│   └── theme/         墨绿 + 金黄配色
├── MainActivity.kt    底部导航 + 分享/通知入口
└── TiegongjiApp.kt    Application

app/src/test/java/     298 个单元测试
research/              排查报告、真机回归闸门脚本
dist/                  本地构建的可安装 apk（不进 git，走 Releases）
```

---

## 文档索引

- [AGENTS.md](AGENTS.md) —— 给 AI 编码智能体的项目说明（架构、约束、构建排错、发布流程）
- [排查报告](research/截图记账闪退排查报告_2026-12-17.md) —— v0.5.0 闪退根因与修复验证
- [反省报告与开发计划](反省报告与开发计划_2026-12-16.md) —— 开发复盘与计划
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) —— 第三方代码归属