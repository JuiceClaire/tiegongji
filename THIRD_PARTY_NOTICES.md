# Third-Party Notices

本项目（88铁公鸡）包含以下第三方开源代码/模型。

## 拾账 Photo Ledger（MIT License）

来源：https://github.com/p-nickzhang-q/photo-ledger （本地参考副本：拾账 · Photo Ledger）

移植的文件（改包名/适配，逻辑见各文件头部注释）：

- `app/src/main/java/com/tiegongji88/auto/ocr/OcrEngine.kt`
  （原 `app/src/main/java/io/github/pnickzhangq/photoledger/ocr/OcrEngine.kt`）
- `app/src/main/java/com/tiegongji88/auto/parse/OcrPostProcessor.kt`
- `app/src/main/java/com/tiegongji88/auto/parse/Draft.kt`
- `app/src/main/java/com/tiegongji88/auto/parse/DraftNormalizer.kt`
- `app/src/main/java/com/tiegongji88/auto/parse/RulesFastPath.kt`
- `app/src/main/java/com/tiegongji88/auto/parse/MerchantMatcher.kt`
- `app/src/main/java/com/tiegongji88/auto/parse/DefaultMerchants.kt`
- `app/src/test/java/com/tiegongji88/auto/parse/OcrPostProcessorTest.kt`
- `app/src/test/java/com/tiegongji88/auto/parse/DraftNormalizerTest.kt`
- `app/src/test/java/com/tiegongji88/auto/parse/MerchantMatcherTest.kt`

未移植：LLM 相关（PromptBuilder/GrammarGenerator/LiteRT/cloud）留待后续阶段。

```
MIT License

Copyright (c) 2026 p-nickzhang-q

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## PP-OCRv4 mobile ONNX 模型（Apache-2.0）

`app/src/main/assets/ocr/` 下的三个模型文件来自 PaddleOCR
（https://github.com/PaddlePaddle/PaddleOCR ，Apache License 2.0），
经 RapidOCR 项目转换为 ONNX 格式：

- ch_PP-OCRv4_det_mobile.onnx
- ch_PP-OCRv4_rec_mobile.onnx
- ch_ppocr_mobile_v2.0_cls_mobile.onnx

Apache License 2.0 全文见 https://www.apache.org/licenses/LICENSE-2.0 。

## ONNX Runtime（MIT License）

依赖 `com.microsoft.onnxruntime:onnxruntime-android`，
Copyright (c) Microsoft Corporation，MIT License，
见 https://github.com/microsoft/onnxruntime 。