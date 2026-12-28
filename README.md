# 88铁公鸡

一毛不拔，笔笔清楚。给自己用的安卓记账 App。**纯离线、不联网、账单不出手机。**

**当前版本 v0.6.0（versionCode 7）**：手动记账 + 统计 + 预算 + **本地 AI 截图记账**
+ 微信/支付宝账单文件导入（xlsx / CSV）+ 导出备份恢复。

> v0.6.0 是一次架构大改：
> - 删除无障碍读屏和通知监听服务，不再自动读取微信/支付宝页面；
> - 删除 `RulesFastPath`、支付关键词锚点和旧版式规则解析；
> - 截图记账改为 `PP-OCRv4 → 通用视觉分块 → Qwen3.5-0.8B 本地大模型 → OCR 证据校验 → 草稿`；
> - 模型不随 APK 打包，首次使用时导入一次 `Qwen3.5-0.8B_mixed48_h1024.litertlm`。

---

## 下载安装

**推荐方式**：到 [GitHub Releases](https://github.com/JuiceClaire/tiegongji/releases/latest) 下载两个文件：

1. `tiegongji88-v0.6.0-arm64.apk`（约 78 MB，内置离线中文 OCR 模型）
2. `Qwen3.5-0.8B_mixed48_h1024.litertlm`（约 464 MB，本地 AI 模型，SHA-256 见 Release 说明）

把两个文件传到手机（或直接用手机下载），先安装 APK，再打开 App：

```
设置 → 本地 AI 模型 → 选择模型文件
```

在系统文件选择器里找到 `Download/Qwen3.5-0.8B_mixed48_h1024.litertlm`，选中并等导入完成即可。导入只需一次。

> 只打了 arm64-v8a（红米 Note 12 Turbo、小米 8 青春版等 arm64 机型可用）。
> release 包继续使用 debug 签名（个人自用，覆盖安装保留账本数据）。

**数据线安装**

```
adb install -r tiegongji88-v0.6.0-arm64.apk
```

---

## 使用方式

### 截图记账（唯一自动识别通道）

- **App 内选图**：打开「记一笔」→「截图记账」→「从相册选支付截图」
- **相册分享**：相册打开支付截图 → 分享 → 选「88铁公鸡」

流程：

```
支付截图（只在内存中解码）
  → PP-OCRv4 本地识字
  → 通用视觉分块（只按 OCR 坐标切小块，不认支付关键词、不选字段）
  → Qwen3.5-0.8B 本地模型逐块理解金额 / 商户 / 日期 / 收支方向
  → 机械证据校验（模型选的值必须能在 OCR 原文找到）
  → 单笔详情页再让模型在“商户全称/收款方全称”附近抄全称
  → 生成待确认草稿
  → 用户核对并选择分类 → 确认后才入账
```

- 自动结果**永远只进草稿表**，不会直接写正式账目。
- 分类故意留给用户在确认页选择，避免小模型猜错分类。
- `payApp` 标签会优先读取截图文件名里的包名（微信 / 支付宝 / 美团 / 抖音）；改名或转发的截图会显示「未知」，不影响金额和商户。
- 原图不保存、不上传，解析完全在本机完成。

### 手动记账 / 统计 / 预算

- 首页：本月收支概览 + 最近账单
- 记一笔：手动记账 + 截图记账 + 待确认草稿
- 统计：按分类排行
- 预算：月度总预算/分类预算，80% 和 100% 时通知提醒一次（唯一主动通知）

### 账单文件导入 / 导出备份

- 设置页支持微信/支付宝官方账单 xlsx/CSV 导入，按交易单号去重，导入前预览确认
- CSV 导出（UTF-8 BOM，Excel 直接打开）
- JSON 备份/恢复（安全合并，绝不覆盖已有账目）
- 所有文件读写走系统 SAF 选择器，零存储权限

---

## 隐私与安全边界

- **无 INTERNET 权限**：Manifest 显式 `tools:node="remove"` 移除 `INTERNET`、`ACCESS_NETWORK_STATE`
- **无无障碍读屏、无通知监听**：只保留预算提醒所需的 `POST_NOTIFICATIONS`
- **零模拟点击/手势**：代码中无 `performAction` / `dispatchGesture` / `canPerformGestures`
- **原图不落盘**：截图只在内存里 OCR 后回收
- **模型文件私有保存**：只通过 SAF 导入，边写边算 SHA-256，原子落盘，不进入公共目录
- **系统备份排除**：`allowBackup=false`，数据库/偏好/文件不进入系统云备份

---

## 在电脑上构建

环境：

- JDK 17：`D:\Program Files\Java\jdk-17.0.4`
- Gradle wrapper 8.14.3
- Android compile/target 36，minSdk 26

```powershell
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17.0.4"
.\gradlew.bat :app:testDebugUnitTest --offline
.\gradlew.bat :app:assembleRelease --offline
```

产物：

- `app/build/outputs/apk/release/app-arm64-v8a-release.apk`（arm64 发布包，别分发 universal 包）
- `app/build/outputs/mapping/release/mapping.txt`（R8 mapping）

---

## 测试与回归闸门

当前 **167 个 JVM 单测 / 15 个 suite**：

- 核心：Money / Dates / BudgetProgress / ExportBackup / 账单导入 / xlsx 读取
- 截图 AI：`ScreenshotLayoutPlannerTest`、`AiResponseValidatorTest`、`AiPromptBuilderTest`
- 真实截图回归：`FixtureModelOutputRegressionTest`
  - 用 Qwen3.5-0.8B 在桌面 LiteRT-LM 0.21.0 的真实输出回放 Android 端同一套分块 + 校验逻辑
  - 8 张真实样本（含负样本、统计页、8 单微信列表）：金额零错误、订单数一致、负样本 0 单

注意：JVM 单测不经过 R8、不加载 native 库。v0.6.0 发布前按用户要求未追加真机回归测试；
已有小米 8 青春版真机记录见 `research/端侧AI改造实测报告与决策建议_2026-12-28.md`。

---

## 目录结构

```
app/src/main/java/com/tiegongji88/
├── ai/                    本地 AI 解析
│   ├── AiModels.kt
│   ├── AiPromptBuilder.kt
│   ├── AiResponseValidator.kt
│   ├── LocalAiEngine.kt           LiteRT-LM 0.21.0 + GPU/CPU fallback
│   ├── ModelFilePolicy.kt
│   ├── ModelStore.kt              SAF 模型导入 + SHA-256
│   ├── ScreenshotAiParser.kt
│   └── ScreenshotLayoutPlanner.kt 通用 OCR 坐标分块
├── auto/                  截图 OCR 与预算提醒
│   ├── BudgetNotifier.kt
│   ├── ScreenshotOcr.kt
│   ├── ScreenshotImagePolicy.kt
│   └── ocr/OcrEngine.kt           PP-OCRv4 + ONNX Runtime
├── core/                  Money / Dates / Hashing
├── data/                  Room 数据库 v2、导入导出、备份合并
├── diagnostics/           脱敏本地诊断日志
├── ui/                    Compose 界面
├── MainActivity.kt
└── TiegongjiApp.kt

app/src/debug/             仅 debug 的模型探针（release 不包含）
research/                  调研报告、真实回归样本与发布说明
dist/                      本地发布 APK 存档（不进 git）
```

---

## 文档索引

- [AGENTS.md](AGENTS.md) —— 给后续 AI 编码智能体的项目说明
- [v0.6.0 实测报告与决策建议](research/端侧AI改造实测报告与决策建议_2026-12-28.md)
- [v0.6.0 Release Notes](research/release_notes_v0.6.0.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) —— 第三方代码与模型归属
- [反省报告与开发计划](反省报告与开发计划_2026-12-16.md) —— 历史复盘
