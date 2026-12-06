# 铁公鸡 · Tiegongji

> 一只不联网的铁公鸡。Android 纯离线记账 App，Kotlin + Jetpack Compose，单账本。

![License](https://img.shields.io/badge/license-GPL--3.0-blue.svg)
![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-brightgreen.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF.svg)
![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4.svg)
![APK](https://img.shields.io/badge/APK-1.26%20MB-success.svg)

铁公鸡是一个**只在你自己手机里活着**的记账 App：没有服务器、没有账号、没有云同步、没有统计上报，`AndroidManifest.xml` 里连 `INTERNET` 权限都没有申请。

它的「自动记账」靠本机规则引擎解析微信 / 支付宝 / 银行的通知，解析结果先落进「待确认」，你点一下才真正入账——宁可我多点一次，也不让错账污染账本。

## 为什么做这个

市面上带「自动记账」的记账 App，大多会把识别到的支付文字发到自己的服务器，用大模型解析。这没问题，但意味着：

- 你每一笔支付凭证都要过一次别人的服务器；
- 这个 App 必须联网、必须登录、必须接受一份会变的隐私政策；
- 服务端一停，你的自动记账就没了。

铁公鸡的取舍是反过来的：**解析放在本地，用规则而不是大模型。** 支付/账单文案高度模板化（`¥23.50 | 微信支付 | 向星巴克付款 | 零钱`），规则引擎 + 用户纠错词典对常见场景足够准，而且可解释、可测试、零延迟、零流量。

代价也要说清楚：没有云端大模型，罕见文案会漏；没有联网，规则没法远程热更新（只能改文件重新打包）。对一个个人自用的记账工具，我认为这笔交易划算。

## 功能

- **通知自动记账（半自动）**：监听微信 / 支付宝 / 银行 App 的交易通知，本地解析成草稿，进「待确认」。
- **手动记账**：计算器式金额键盘 + 分类 + 账户 + 备注，20 秒一笔。
- **账单导入**：微信支付、支付宝导出的 CSV / zip 账单，自动去重（跨源 ±60s 模糊匹配 + 文件内去重键）。
- **统计**：月度收支、每日支出柱状图、分类占比。
- **导出 / 备份**：CSV（Excel 友好）、JSON 全量备份与恢复。
- **调试页**：查看最近抓到的通知原文和每个解析阶段的中间结果——没有服务器时，这是迭代规则的唯一入口。

## 自动记账能覆盖什么（先看这段）

微信和支付宝的**站内支付不一定会发系统通知**。能稳定拿到通知的主要是：

- 微信 / 支付宝的**收款到账**；
- **银行 App** 的动账提醒（消费、入账、扣款）；
- 部分商户的付款推送。

识别不到的通知会被**静默丢弃**（调试页能看到原文和拒绝原因），不会生成脏数据。历史账单请用「导入账单」补齐。

想要真正的全自动（读支付页文字），需要无障碍服务——**已列入 v0.3 计划**，但会做成需要用户明确开启、只读、只盯两个 App 的可选功能。

## 安装

1. 到 [Releases](https://github.com/baichuanjiang2-cell/tiegongji/releases/latest) 下载 `tiegongji-v0.1.0.apk`（约 1.2 MB）。
2. 安装（需要允许安装未知来源应用）。
3. 首次打开，允许通知权限（Android 13+）。
4. **设置 → 通知读取权限 → 去开启**，在系统列表里勾选「铁公鸡记账助手」，回到 App 点「刷新权限状态」。
5. 默认只读微信和支付宝；银行 App 可以在「通知白名单」里勾选（列表会显示已经抓到过通知的包名）。
6. 建议先「备份为 JSON」。

> 包名 `com.tiegongji`，minSdk 26（Android 8.0），targetSdk 36。

## 隐私

这是本项目的核心设计，不是宣传语：

| 项 | 事实 |
|---|---|
| 网络权限 | **没有 `INTERNET`**，App 在系统层面就无法联网 |
| 第三方 SDK | 无（无统计、无崩溃上报、无推送、无广告、无支付） |
| 数据存储 | 本机 SQLite，应用私有目录 |
| 系统备份 | `allowBackup=false`，Android 云备份不会带走账本 |
| 权限 | 通知使用权（读通知）+ `POST_NOTIFICATIONS`（发提醒），仅此两项 |

验证方式：系统「设置 → 应用 → 铁公鸡 → 权限」里没有网络相关项；或对 APK 执行 `aapt2 dump badging app-release.apk`，`uses-permission` 只有通知类。

卸载 App 会连同数据库一起删除，换机前请先导出 JSON 备份。

## 体积与性能（实测）

| 指标 | 结果 |
|---|---|
| Release APK | **1,262,036 字节 ≈ 1.26 MB**（R8 full mode + 资源压缩） |
| 运行时依赖 | 6 个：core-ktx / activity-compose / compose ui / foundation / material3 / coroutines |
| native 库 | 无（无 OCR、无 NDK 代码） |
| 单元测试 | 19 个全绿（含 15 条解析 Golden Test、Robolectric 运行时冒烟） |

## 技术栈

- Kotlin 2.5 / Jetpack Compose（Material3）
- 原生 SQLite（不用 Room：省一个注解处理器和一个运行时依赖）
- 单 Activity + 自研页面状态机（不引 Navigation）
- 手写依赖容器（不引 Hilt / Koin）
- 纯 JVM 可测的领域层：`Money`、`TjClock`、9 阶段解析流水线

## 架构

```
采集层                    领域层（纯 Kotlin）             数据层
Notifications ─┐      ┌─ 文本归一化                     ┌─ SQLite (DAO/Repository)
手动输入      ─┼─────►├─ 金额提取                       ├─ SharedPreferences
CSV 账单导入  ─┘      ├─ 场景识别（微信/支付宝/银行）    └─ 规则文件 assets/rules.json
                      ├─ 收支方向
                      ├─ 商户提取
                      ├─ 分类（用户词典 > 关键词）
                      ├─ 账户识别
                      ├─ 指纹去重
                      └─ 置信度打分
                              │
                     高置信度 ──► 待确认 / 自动入账
                     低置信度 ──► 只记原始事件（调试页可查）
```

每个阶段都是纯函数，中间结果会序列化进 `raw_event` 表，调试页可以逐阶段查看——这是「无服务器」条件下唯一的排障手段。

## 从源码构建

环境：JDK 17、Android SDK（platform 36 / build-tools 36.0.0）。

```bash
# 1. 配置 SDK 路径（或设置 ANDROID_HOME）
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# 2. Debug
./gradlew assembleDebug

# 3. Release（R8 + 资源压缩）
./gradlew assembleRelease

# 4. 单元测试
./gradlew testDebugUnitTest
```

- Gradle 8.14.3 / AGP 8.13.2 / Kotlin 2.5.0 / compileSdk 36。
- `gradle/wrapper/gradle-wrapper.properties` 的 `distributionUrl` 默认指向腾讯云镜像（国内网络友好），海外可改回官方地址。
- Release 构建默认用 debug 签名（方便个人直接安装）。长期使用请换成你自己的 keystore。
- Windows 下如果项目路径含中文，`gradle.bat` 传参可能被 cmd 转成乱码；可建 ASCII 目录联接后从联接路径构建。

## 测试

```bash
./gradlew testDebugUnitTest
```

- `ParsePipelineGoldenTest`：15 条真实格式的解析用例，断言金额 / 方向 / 场景 / 商户 / 分类 / 置信度下限；改 `rules.json` 必须全绿。
- `RuntimeSmokeTest`（Robolectric）：真实 SQLite 建库 + 种子分类、手动记账落库读回、assets 规则加载、通知文本 → 草稿 → 确认、同通知指纹去重。
- `MoneyTest` / `FingerprintTest` / `CsvTest` / `BillImporterTest`：基础工具与账单解析。

添加解析规则的正确姿势：

1. 在 App 的「通知调试页」找到一条没被识别的真实通知；
2. 脱敏后加进 `app/src/test/resources/golden/cases.json`；
3. 跑测试看失败信息，调整 `app/src/main/assets/rules/rules.json`；
4. 全绿后提交。

## 项目结构

```
app/src/main/java/com/tiegongji/
├── core/          Money（Long 分）、TjClock（可注入时间）、Hashing
├── domain/        纯 Kotlin：模型 + 9 阶段解析流水线（零 Android 依赖）
├── data/          原生 SQLite + Repository + 规则加载 + 通知 + SAF 导入导出
├── capture/       NotificationListenerService、通知文本抽取、CSV 账单解析
├── feature/       home / entry / review / stats / settings / debug
└── ui/            Compose 主题、通用组件、单 Activity 自研导航
```

设计文档见 [铁公鸡_技术方案.md](铁公鸡_技术方案.md)（范围边界、ADR、数据模型、体积预算、里程碑、实施偏差）。

## 路线图

- **v0.1（当前）**：手动记账 + 通知解析 + 账单导入导出 + 统计 + 调试页。
- **v0.2**：每日待确认提醒、国产 ROM 自启动/电池白名单引导、更多银行通知样本。
- **v0.3**：无障碍服务（可选开关，只读微信/支付宝支付页），实现真正的全自动。
- **v0.4**：截图 OCR / 语音记账（做成可选下载组件，不增加主包体积）。

## 已知限制

- 通知覆盖率受系统与 App 行为限制（见上文）；
- 商户名是启发式提取，可能不准；可在详情页改分类，会写进本地商户词典，下次自动记住；
- 只支持微信 / 支付宝官方导出的账单格式；
- 数据库升级需手写迁移（`TjDb.onUpgrade`），不做破坏性重建；
- 暂无多账本、云同步（这是设计取舍，不是待办）；
- 无障碍功能尚未实现。

## 免责声明

本项目按 GPL-3.0「按原样」提供，不附带任何担保。记账结果请自行核对，不构成任何财务建议。本项目与任何第三方记账 App 无关联。

## 贡献

欢迎提 Issue / PR，尤其是**真实格式的通知与账单样本**（请先脱敏：删掉姓名、卡号、单号）。

改解析规则请务必附带对应的 Golden Test 用例。

## License

[GNU General Public License v3.0](LICENSE)
