## 88铁公鸡 v0.5.1（versionCode 6）

**严重 bug 修复版，v0.5.0 用户请立即覆盖安装。**

### 修复
- **截图记账选图即闪退**：v0.5.0 的 release 包因 R8 混淆剥掉 ONNX Runtime 被 JNI 反向调用的
  Java 成员（`OnnxModelMetadata` 构造器等），选图初始化 OCR 引擎时 native 层 SIGABRT，
  表现为闪退且无法识别。修复：`proguard-rules.pro` 整包 keep `ai.onnxruntime.**`。
  真机验证：修复前稳定复现崩溃 ×2，修复后闸门 GREEN ×2，
  微信支付截图正确识别为「支出 ¥XX.XX · 示例超市A店 · 购物」待确认草稿。
  详见仓库 `research/截图记账闪退排查报告_2026-12-17.md`。

### 自 v0.1.0 以来的主要变化（仓库首次同步到 v0.5.x 架构）
- 包名重构为 `com.tiegongji88`，全新架构（auto/data/ui 分层）
- 自动记账三通道：无障碍读屏 + 通知栏 + 截图 OCR（PP-OCRv4 mobile ONNX 三件套，纯离线）
- 微信/支付宝账单文件导入（xlsx/CSV，自研轻量 xlsx 读取，交易单号去重）
- CSV 导出 + JSON 备份 + 安全合并恢复
- 统计排行、预算、红米保活引导、双锁开关控制台
- 298 个 JVM 单元测试 + 真机回归闸门脚本

### 安装
- 仅 arm64-v8a（红米 Note 12 Turbo 等骁龙 7+ Gen2 机型）
- 覆盖安装：`adb install -r 88铁公鸡-v0.5.1-arm64.apk`，或传到手机直接点开
- release 包为 debug 签名（个人自用）；数据与旧版兼容（同包名覆盖安装保留数据库）

### 验证
- `testDebugUnitTest`：298 全绿
- 真机闸门 `research/repro/repro_picker.ps1`：GREEN（Redmi 23049RAD8C / Android 13 / MIUI 14）

### 校验
- 文件：`88铁公鸡-v0.5.1-arm64.apk`（51.6 MB）
- SHA-256：`880c4c5fec29d6b5f26c91073f3737ec8a6f532e0c8f8a23b753329e4612f818`