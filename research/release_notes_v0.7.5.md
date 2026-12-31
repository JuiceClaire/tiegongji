## 88铁公鸡 v0.7.5（versionCode 13）

**修复「付款后不弹窗」+ 新增「无需弹窗自动记账入账」开关。**

### 一、为什么 15:31 那笔支付宝付款没弹窗

用新加的「导出诊断文件」把完整诊断日志拉出来，15:31 前后写得清清楚楚：

```
15:31:07  prepared             scene=ALIPAY_PAY fingerprint=c97d4867 draftCount=1
15:31:07  overlay_permission_missing  draftCount=1
```

**根因：那一刻「悬浮窗权限（显示在其他应用上层）」没了** —— 识别、解析、落草稿全部正常，
只是 `AutoBookPermissions.canDrawOverlays()` 为 false，所以直接走了「不弹窗，草稿留在待确认」的分支，
而你完全没被通知到，只能自己开 App 去待确认里点。同一天 03:39 那笔（¥5.00）也是同样的情况。
21:30 那笔能正常弹（诊断里是 `prepared → overlay_confirmed`），说明中间权限被重新授予过了
（`appops` 访问时间显示 21:30:57 用的是那次）。权限怎么丢的没法定论（换版本/系统清理都可能），
所以这次重点做的是：**没权限时也要让你知道**。

### 二、修复与新增

1. **「无需弹窗自动记账入账」开关**（设置 → 自动记账（无障碍）卡片里，默认关）
   - 关（默认）：付款识别成功 → 弹悬浮窗 → 你点「确认入账」才写账本（老流程）；
   - 开：识别成功 → **不弹窗，直接按解析结果入账**（金额/分类/商户/付款方式/时间）；
   - 打开前有确认弹窗说明后果；随时可关回弹窗模式；自动入账同样走 Room 事务 + 唯一索引，不会重复入账。
2. **兜底提醒**：没有悬浮窗权限 / 悬浮窗加窗失败时，发一条普通通知
   「自动记账：待你确认（¥xx）」，点一下直达待确认页（不再静默）。
3. **诊断增强**：
   - `OverlayController.show()` 改为返回失败原因短码并写进诊断：
     `NOT_MAIN_THREAD / ALREADY_SHOWING / EMPTY_ITEMS / NO_OVERLAY_PERMISSION / NO_WINDOW_MANAGER / ADD_FAILED:<异常>`；
   - `isShowing` 与 rootView 不一致时自动纠正（防“卡死 true 再也弹不出来”）；
   - `canDrawOverlays()` 在 `Settings.canDrawOverlays` 返回 false 时用 `AppOpsManager.checkOpNoThrow` 再复核一次；
   - 设置 → 诊断信息新增「导出诊断文件（存到本机）」：写到
     `/sdcard/Android/data/com.tiegongji88/files/diagnostics_export.txt`，方便 `adb pull` 排查。
4. 文档里「不会自动入账」的措辞补上「（默认弹窗模式）」——开关打开时就直接入账。

### 三、怎么用

- 想要「付款后弹窗确认」（默认）：保持「无需弹窗自动记账入账」关闭；
  并确认 设置 → 自动记账（无障碍）里「悬浮窗权限」是「已授权」——如果被系统清了，点「去授权」。
- 想要「不用弹窗、付完直接入账」：把「无需弹窗自动记账入账」打开 → 确认弹窗选「同意并开启」。

### 四、验证

- JVM 单测 279 / 24 suites 全绿。
- debug 包真机走通「自动入账」链路：`prepared scene=ALIPAY_RECEIVE` → `auto_confirmed confirmed=1 requested=1`，
  无悬浮窗窗口，数据库 draft=CONFIRMED、txn 落库（draftId 唯一）。
- release 包 v0.7.5 已覆盖安装；设置页可见新开关（默认「已关闭：付款后弹悬浮窗…」）；
  当前系统权限：悬浮窗 allow、无障碍 enabled、前台保活 isForeground=true。

### 校验值

- APK：`tiegongji88-v0.7.5-arm64.apk`
  - 大小：78,000,518 字节
  - SHA-256：`1449e229ff8c5066425d586b90a8cdcb143003f6768658f792c93a95beca95f6`