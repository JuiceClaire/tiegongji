## 88铁公鸡 v0.6.0（versionCode 7）

**本地 AI 截图记账重构版**：彻底移除无障碍读屏、通知监听、`RulesFastPath` 和支付关键词锚点，改由本地大模型做截图语义解析。

### 主要变化

- **修复“正常用微信/支付宝却莫名读取支付状态”**
  - 删除无障碍读屏服务、通知监听服务及相关权限和配置。
  - 现在 App 只申请 `POST_NOTIFICATIONS`（仅预算提醒），无 `INTERNET`、无 `ACCESS_NETWORK_STATE`、无任何模拟点击/手势。
  - 自动识别只保留用户主动选截图 / 分享截图的截图记账通道。

- **删除规则解析，改用本地 AI**
  - 删除 `RulesFastPath`、`PAYMENT_ANCHOR` 关键词门禁、旧 `auto/parse/` 版式规则和自动读屏/通知解析。
  - 新链路：`PP-OCRv4 → 通用视觉分块 → Qwen3.5-0.8B 本地模型 → OCR 证据校验 → 草稿 → 用户确认`。
  - 模型负责金额、商户、日期、收支方向、商户全称的语义选择；程序只校验模型选择必须能在 OCR 原文找到证据，防止原价/立减/统计汇总误当实付。
  - 分类暂不交给 0.8B 模型猜，留空让用户在确认页选择；payApp 优先从截图文件名包名提示。

- **模型切换为 Qwen3.5-0.8B mixed48 + LiteRT-LM 0.21.0**
  - 显式关闭 thinking；2048 上下文；GPU 优先，GPU 推理失败自动回落 CPU/4 线程。
  - 模型不随 APK 打包，请同时下载 Release 里的 `Qwen3.5-0.8B_mixed48_h1024.litertlm`，首次打开 App 后到「设置 → 本地 AI 模型」导入一次。

- **数据库与模型安全**
  - Room 升到 version 2：新增 `txn.merchantLegal`、`draft.merchantLegal`，提供 `MIGRATION_1_2` 无损升级（已有 v0.5.x 数据保留）。
  - 模型文件只通过 SAF 流式导入到 App 私有目录，边写边算 SHA-256，校验大小和指纹后原子落盘。

### 安装方式

1. 下载两个 Release 资产：
   - `tiegongji88-v0.6.0-arm64.apk`
   - `Qwen3.5-0.8B_mixed48_h1024.litertlm`
2. 安装 APK（仅 arm64-v8a，Android 8.0+；release 仍用 debug 签名，可直接覆盖 v0.5.x）。
3. 把模型文件放到手机 `Download/`，打开「88铁公鸡」→「设置 → 本地 AI 模型」→ 选择 `Qwen3.5-0.8B_mixed48_h1024.litertlm` 完成导入。

### 验证与已知限制

- JVM 单测：**167 tests / 15 suites 全绿**。
- 真实截图回归闸门：8 张真实样本回放（含负样本、统计页、8 单微信列表）金额零错误、订单数一致、负样本 0 单。
- 按用户要求，**本次发布前不再追加真机测试**；已有小米 8 青春版测试记录见仓库 `research/端侧AI改造实测报告与决策建议_2026-12-28.md`：
  - 全新安装 + 模型校验导入 + 单张支付宝详情截图端到端通过（OCR + AI 约 123 秒，金额/商户/全称/日期/方向正确）。
  - 小米 8 青春版（骁龙 660 / Adreno 512）GPU 不兼容 LiteRT-LM，只能 CPU 推理，老机速度较慢；红米 Note 12 Turbo 尚未做 v0.6.0 最终真机验收。
- 分类需用户确认时选择；改名/转发截图可能显示 `payApp=未知`，不影响金额、商户和日期。

### 校验值

- APK：`tiegongji88-v0.6.0-arm64.apk`
  - 大小：77,946,394 字节（约 77.9 MB）
  - SHA-256：`d43d15a54eeebf1dcf8567a3ea5f0983b8e853ecf82631f892d2037ec2b8d80b`
- 模型：`Qwen3.5-0.8B_mixed48_h1024.litertlm`
  - 大小：486,539,264 字节（约 464 MB）
  - SHA-256：`61c65dbcaa86461184df1b60a82941c5d3e65fb535411d1b2192ccf222e98b35`
