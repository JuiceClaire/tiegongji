# 端侧模型候选与兼容性调研（小米 8 青春版 / LiteRT-LM 0.21.0）

> **后续结论（2026-12-28）**：本文件是模型调研快照；真机与桌面综合对照后，最终选择 **Qwen3.5-0.8B mixed48**（通用视觉分块 + 单块短合同），MiniCPM5-1B 因多字段稳定性/内存占用未采用。见 `research/端侧AI改造实测报告与决策建议_2026-12-28.md`。


- 日期：2026-12-28
- 目标机：小米 8 青春版（MI 8 Lite / platina），Snapdragon 660，Adreno 512，约 3.64 GiB 物理内存，Android 10（API 29），MIUI 12.5.1，arm64
- 调研边界：只做公开资料核验、HF 文件核对、桌面 LiteRT-LM 0.21.0 冒烟测试和一个模型下载；**没有改 App 代码，也没有操作手机**
- 目标：筛选 0.5B–1.5B、中文可用、能在 LiteRT-LM 0.21.0 上加载并做账单字段抽取、文件体积 <= 1 GB 的候选

## 先说结论

1. **MiniCPM5-1B 的 W4 混合量化 GPU 优化版是本次最值得新增测试的候选**：
   - 精确文件：`minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm`
   - 精确大小：**793,029,040 B（756.29 MiB，0.793 GB）**
   - 许可：Apache-2.0；上游明确支持中文/英文
   - 已下载到 `research/models_llm/minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm`
   - 下载文件 SHA-256 与 Hugging Face LFS 值一致：`40ffba999ca45223c1713f130299e69b798b72fd561ea420300beb0adb49e191`
2. **LiteRT-LM 0.21.0 的二进制兼容性已经确认**：AAR `minSdkVersion=24`，Android 10/API 29 满足；模型在 Windows CPU 上使用官方 `litert-lm==0.21.0` 实际加载并推理成功，`ResponseFormat.json` + LLGuidance 约束解码也实际跑通。
3. **但“能加载”不等于“在小米 8 青春版上够快/够准”**：官方模型卡没有 Adreno 512 或 Android 10 的验证数据；3.64 GiB 内存和 Cortex-A73/A53 CPU 都很紧。必须按“GPU 尽力、CPU 保底”设计，并在真机上量初始化时间、单次推理时间和峰值内存。
4. **如果 MiniCPM5-1B 真机仍太慢或内存超限，下一顺位是 `Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`（343,490,560 B，327.58 MiB）**；它最小、官方推荐，但尚未下载，避免本次同时增加第二个大文件。
5. **Qwen3.5-0.8B mixed48 不再优先**：理论上中文更强，但架构更复杂（GatedDeltaNet 混合层）、桌面峰值内存 2.68–2.93 GiB，而且同一台手机上一条实测线索已经出现 GPU 初始化失败、CPU 单次约 228 秒。

## 1. LiteRT-LM 0.21.0 的硬门槛核对

### 1.1 Android / ABI / 权限边界

- 本地 Gradle 缓存中的 `com.google.ai.edge.litertlm:litertlm-android:0.21.0` AAR Manifest：`minSdkVersion="24"`。小米 8 青春版的 API 29 满足要求。
- 0.21.0 官方 Android 指南说明：从 0.21.0 起 `litertlm-android` 依赖 `litert-gpu`。
- 官方 Android GPU 示例要求 `<application>` 内同时声明：
  - `libvndksupport.so`（`android:required="false"`）
  - `libOpenCL.so`（`android:required="false"`）
- **只记录、不修改**：当前仓库 `app/src/main/AndroidManifest.xml` 只看到 `libOpenCL.so`。如果后续要判断 GPU 失败到底是 Adreno 512 驱动问题还是 manifest/链接器问题，主代理应先核对是否缺少 `libvndksupport.so` 声明；本调研任务没有改 App 代码。

### 1.2 JSON Schema 约束解码（0.21.0 已支持）

- Kotlin API：`ConversationConfig(enableResponseFormat = true)`，发送消息时传 `ResponseFormat.json(schema)` 或 `ResponseFormat.regex(pattern)`。
- Python API：`ConstrainedDecodingConfig(enable=True, provider=LiteRtLmConstraintProviderType.LL_GUIDANCE)`，发送消息时传 `ResponseFormat.json(schema)`。
- 底层是 LLGuidance：支持 JSON Schema、Regex（C++ 文档还列出 Lark grammar）。
- **重要边界**：约束解码只保证“输出语法符合 schema”，不保证金额、商户、方向等语义正确。必须保留端侧机械校验，绝不能因为 JSON 能解析就直接入账。
- 已知历史问题：`ResponseFormat.json` 与 MTP/投机解码组合在 0.17–0.18 曾出现 grammar 破坏（issue #3944，后已修复）。本项目的短 JSON 抽取建议**关闭投机解码**，不要引入不必要变量。

### 1.3 思考模式

- 0.21.0 Kotlin：`ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)` 可显式关闭思考。
- Qwen3 / Qwen3.5 的官方模板通常默认开启 thinking；关闭它可避免 `<think>` 耗尽输出预算或循环。
- MiniCPM5 的包内模板默认 `enable_thinking=false`（已在本机下载文件的模板字符串中核对到 `enable_thinking | default(false)`），但正式接入仍建议显式传 `ThinkingConfig(false, 0)`，不要依赖默认值。

## 2. 候选清单与精确文件核验

| 排名 | 候选 / 精确文件 | 大小 | 许可 / 语言 | LiteRT-LM 要求 | 目标机结论 |
|---:|---|---:|---|---|---|
| 1 | `litert-community/MiniCPM5-1B` / `minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm` | 793,029,040 B（756.29 MiB） | Apache-2.0；en/zh | 0.18.0+（模型卡实测 0.18.0；0.21.0 桌面已跑通） | **先测这个**；1B 标准 Llama 架构，GPU 优化，体积 < 1 GB |
| 2 | `litert-community/Qwen3-0.6B` / `Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm` | 343,490,560 B（327.58 MiB） | Apache-2.0；中文强 | CPU 0.18.0+，GPU 0.19.0+ | 最小、最低内存的保底候选；未下载 |
| 3 | `litert-community/Qwen3.5-0.8B` / `Qwen3.5-0.8B_mixed48_h1024.litertlm` | 486,539,264 B（464.00 MiB） | Apache-2.0；中文强 | 0.20.0+ | 理论中文强，但同机 GPU 失败/CPU 慢，内存风险高；已有文件，暂列观察 |
| 4 | `litert-community/Gemma3-1B-IT` / `gemma3-1b-it-int4.litertlm` | 584,417,280 B（557.34 MiB） | Gemma 许可；HF gated | 已提供 LiteRT-LM 文件 | 中文不是主卖点，仓库需接受 Gemma 条款，且无 thinking/JSON 原生卖点；低优先 |
| 5 | `Qwen2.5-1.5B-Instruct` / `...q8_ekv4096.litertlm` | 1,597,922,856 B（1.60 GB） | Apache-2.0 | 0.18.0+ | 超过 1 GB 限制；官方卡片 CPU 峰值 RSS 约 2.0 GB，3.64 GiB 手机风险高，淘汰 |
| — | `Qwen2.5-0.5B-Instruct` | 546,660,344 B（q8 `.task`） | Apache-2.0 | 仓库只有 `.task`，未列 `.litertlm` | 不是 LiteRT-LM `.litertlm` 资产，不能作为直接候选 |
| — | `MiniCPM-OCR-1.0` | 1.55–1.99 GB | Apache-2.0 | 0.20.1+（GPU composite） | 远超 1 GB；1.3B 视觉 OCR，Galaxy S26 单页 25–26 秒、峰值约 2.9 GB；不适合 3.64 GiB 老机 |
| — | `Xiaomi-OCR-0` | 1.27–1.31 GB | Apache-2.0 | 0.20.1+（GPU composite） | 超过 1 GB；官方卡片显示 Android 机峰值可达 3.8–4.2 GiB，直接淘汰 |

### 2.1 MiniCPM5-1B：精确文件与兼容性

来源：
- 仓库：https://huggingface.co/litert-community/MiniCPM5-1B
- 上游：https://huggingface.co/openbmb/MiniCPM5-1B

精确文件（HF LFS 元数据核对）：

| 文件 | 字节数 | 说明 |
|---|---:|---|
| `minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm` | 793,029,040 | 本次下载；GPU 优化，W4 混合量化 |
| `minicpm_wi4b32_wi8_afp32.litertlm` | 792,619,648 | 同量化非 GPU 优化版 |
| `MiniCPM5-1B_dynamic_wi8_afp32.litertlm` | 1,105,464,896 | 动态 INT8，超过 1 GB |

- 量化：linear 层混合 INT4-block32 + embedding/lmhead INT8，FP32 activations（`afp32`）；`gpu_opt` 与普通版同量化配方，但针对 GPU 执行优化。模型卡在 Apple M4 Max 上报告 GPU 优化版 decode 相比非优化版约 +18%。
- 架构：1,080,632,832 参数，标准 `LlamaForCausalLM`，24 层，GQA 16Q/2KV，上游原生上下文 131,072；这比 Qwen3.5 的 GatedDeltaNet 混合架构更接近 LiteRT-LM 的成熟 Llama 路径。
- 许可：Apache-2.0；上游语言标签含 English + Chinese。
- 思考：模型卡明确“thinking 默认关闭，除非 `enable_thinking=true`，reasoning 走 thought channel，工具调用由 runtime 解析”。本机下载文件模板中也核对到 `enable_thinking | default(false)`。
- 已知模板坑：当 conversation 只有 preface/tools/extra context 而**没有 messages** 时，模板会读取 `messages[0]` 并报 `Failed to apply template: undefined value`；避免在空消息时打开 `prefillPrefaceOnInit`，或确保有正常 user/system message。
- JSON 约束：由 LiteRT-LM 0.21.0 的 LLGuidance 提供，与模型权重无关，负责强制合法 JSON；模型本身是否抽对字段仍要实测。

### 2.2 本次下载与下载后核验

- 下载路径：`research/models_llm/minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm`
- 下载方式：系统代理 `http://127.0.0.1:7890`，curl 支持断点续传
- 实际大小：**793,029,040 B**（与 HF `X-Linked-Size` 一致）
- 实际 SHA-256：**40ffba999ca45223c1713f130299e69b798b72fd561ea420300beb0adb49e191**
- HF LFS SHA-256：**40ffba999ca45223c1713f130299e69b798b72fd561ea420300beb0adb49e191**（一致）
- 没有覆盖已有文件：下载前目录中不存在该文件名。

### 2.3 0.21.0 桌面冒烟测试（不是手机成绩）

在 Windows x64 CPU 上安装官方 `litert-lm==0.21.0`，实际运行刚下载的模型：

1. 普通提示（要求输出固定 JSON）：`EXIT=0`，约 **3.13 秒**，输出：
   `{"amount":12.34,"merchant":"示例生活超市1"}`
2. 使用 LLGuidance 约束 JSON Schema：成功加载并输出合法 JSON，约 **6.85 秒**，但一次极简合成提示的字段语义出现错误（金额 0、方向 income、商户少一个“1”）。
3. 同一台电脑、同一 schema、同一段支付宝详情 OCR 风格文本下，已存在的 `Qwen3-0.6B.litertlm` 输出金额 `-12.34`、日期 `2026-12-12`、方向 `expense` 正确，但商户为空；MiniCPM5-1B 的金额和方向不正确。

**结论**：MiniCPM5-1B 在 LiteRT-LM 0.21.0 上的**加载、推理、模板和 JSON 约束都真实可用**；但上面只是一条合成提示的冒烟，不能代表真实截图的准确率，也不能直接判定哪个模型最终胜出。下一步必须用 6 张真机截图跑准确率和耗时。

## 3. 同机已知线索（来自主代理交接，非本子任务复测）

以下不是本次桌面测试得到的结论，但会直接影响优先级：

- `Qwen3.5-0.8B_mixed48_h1024.litertlm` 在这台小米 8 青春版上：
  - GPU 初始化出现 `Failed to create litert::ml_drift::DelegateKernelLiteRt: NOT_FOUND: No dispatch parameters to launch kernel`
  - CPU 初始化约 15.9 秒，单张推理约 228 秒
- `Qwen3-0.6B.litertlm`：
  - GPU 推理出现 `Invalid work group size: {256, 1, 1}`，自动回退 CPU
  - CPU 单张约 290 秒
- 因此，**“GPU 引擎能创建”与“GPU 推理能完成”在原机上是两个不同门槛**；Adreno 512 + Android 10 的 OpenCL 兼容性必须视为高风险。

### 3.1 对目标机的现实判断

- Adreno 512 是 2017 年级 GPU；模型卡公开测过的 Adreno 主要是骁龙 8 系（如 SM8850 / Adreno 830），没有 Adreno 512 + Android 10 的官方验证。
- MiniCPM5-1B 是标准 Llama 路径，理论上比 Qwen3.5 的 GatedDeltaNet 混合算子更容易编译和回退；但 1B / FP32 activations / 3.64 GiB RAM 仍然很紧。
- Qwen3-0.6B W4 只有 327.58 MiB，是内存压力最小的候选；如果 MiniCPM 出现 OOM 或超过 60 秒，应立刻换它，而不是继续调 prompt。

## 4. 推荐测试顺序

1. **第一轮（新增模型）**：`minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm`
   - 先测 GPU（best effort），初始化失败或推理异常就自动落 CPU；
   - `maxNumTokens = 1024` 或 `2048`，`maxOutputToken = 128–192`，`ThinkingConfig(false, 0)`；
   - `enableResponseFormat=true`，`ResponseFormat.json`，**不要开 MTP/投机解码**；
   - 记录 engine init、单图推理、总耗时、峰值内存、是否 OOM/进程重启。
2. **第二轮（如果第 1 轮 OOM 或 >60 秒）**：`Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`（343,490,560 B）
   - 这是最小、最可能留在 3.64 GiB 内存里的方案；
   - 它仍需 0.19+ 的 GPU 路径，但已知 W8 在这台机上 GPU 失败，因此必须准备 CPU 路径和可接受超时；
   - 同样必须显式 `enable_thinking=false`。
3. **第三轮（仅当前两者都不行时）**：再评估 Qwen3.5-0.8B 或更重的 2B 模型；但 3.64 GiB 机器上 2B 文件通常 >2 GB，内存/时间风险极高，不建议直接尝试。

## 5. 明确不建议的路线

- **不要下载/塞入 APK**：MiniCPM5-1B 文件 756 MiB，打包进 APK 会把安装包和安装后占用推到不可接受水平；坚持模型导入/选择文件，避免增加 `INTERNET` 权限。
- **不要用 OCR 专用大模型替代当前 PP-OCR + LLM 路线**：`MiniCPM-OCR-1.0` 与 `Xiaomi-OCR-0` 都 >1 GB，且是视觉 OCR 模型，在 S26 上已要 10–26 秒/页并占数 GB 内存，放到小米 8 青春版只会更差。
- **不要把 Gemma3-1B 作为中文首选**：HF 仓库是 gated，需接受 Gemma 条款；官方模型卡没有中文账单/JSON 优势，上下文 2048，优先级低于 Qwen/MiniCPM。
- **不要继续靠调 prompt 死磕最小值模型**：如果 MiniCPM5-1B 和 Qwen3-0.6B W4 都出现金额/商户语义错误，应把问题定性为“0.5B–1B 模型容量不足”或“字段抽取需要更强模型”，而不是继续无限加规则或改提示词。

## 6. 参考链接

- LiteRT-LM v0.21.0 constrained decoding 文档：https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/docs/api/cpp/constrained-decoding.md
- LiteRT-LM v0.21.0 Kotlin ResponseFormat：https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/kotlin/java/com/google/ai/edge/litertlm/ResponseFormat.kt
- LiteRT-LM v0.21.0 Kotlin Config（ThinkingConfig / ConversationConfig）：https://github.com/google-ai-edge/LiteRT-LM/blob/v0.21.0/kotlin/java/com/google/ai/edge/litertlm/Config.kt
- LiteRT-LM Android 指南：https://developers.google.com/edge/litert-lm/android
- MiniCPM5-1B LiteRT 仓库：https://huggingface.co/litert-community/MiniCPM5-1B
- MiniCPM5-1B 上游：https://huggingface.co/openbmb/MiniCPM5-1B
- Qwen3.5-0.8B LiteRT 仓库：https://huggingface.co/litert-community/Qwen3.5-0.8B
- Qwen3-0.6B LiteRT 仓库：https://huggingface.co/litert-community/Qwen3-0.6B
- Gemma3-1B-IT 仓库：https://huggingface.co/litert-community/Gemma3-1B-IT
- Qwen2.5-1.5B-Instruct 仓库：https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct
- Qwen2.5-0.5B-Instruct 仓库：https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct
- MiniCPM-OCR-1.0 仓库：https://huggingface.co/litert-community/MiniCPM-OCR-1.0
- Xiaomi-OCR-0 仓库：https://huggingface.co/litert-community/Xiaomi-OCR-0
- 已知 JSON + 投机解码历史问题（已关闭）：https://github.com/google-ai-edge/LiteRT-LM/issues/3944

## 7. 本次改动文件

- 新增：`research/models_llm/minicpm_wi4b32_wi8_afp32_gpu_opt.litertlm`（793,029,040 B，SHA-256 已核对）
- 新增：`research/model_candidates_2026-12-28.md`（本报告，UTF-8 BOM）
- 修改：`.gitignore`，加入 `.firecrawl/`（调研缓存不进入版本库）
- 未修改任何 `app/` 或 Gradle 代码；未操作手机。