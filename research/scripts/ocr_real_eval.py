# -*- coding: utf-8 -*-
"""真实截图 OCR 基线评测：PP-OCRv4 ONNX（与拟内置引擎同款）跑用户8张真截图。
输出每行 文本+置信度+包围盒 到 json，供后续解析器开发与闸门标注使用。
用法: python -I ocr_real_eval.py
"""
import json
import os
import sys
import time

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = os.path.dirname(os.path.abspath(__file__))
MODELS = os.path.join(HERE, "..", "models_ppocr")
FIX = os.path.join(HERE, "..", "fixtures_real")
OUT = os.path.join(HERE, "..", "ocr_out")
os.makedirs(OUT, exist_ok=True)

from rapidocr_onnxruntime import RapidOCR

engine = RapidOCR(
    det_model_path=os.path.join(MODELS, "ch_PP-OCRv4_det_mobile.onnx"),
    rec_model_path=os.path.join(MODELS, "ch_PP-OCRv4_rec_mobile.onnx"),
    cls_model_path=os.path.join(MODELS, "ch_ppocr_mobile_v2.0_cls_mobile.onnx"),
)

summary = []
for name in sorted(os.listdir(FIX)):
    if not name.endswith(".png"):
        continue
    path = os.path.join(FIX, name)
    t0 = time.time()
    result, _ = engine(path)
    dt = time.time() - t0
    lines = []
    if result:
        for box, text, score in result:
            lines.append({"text": text, "score": float(score), "box": box})
    with open(os.path.join(OUT, name.replace(".png", ".json")), "w", encoding="utf-8") as f:
        json.dump({"image": name, "seconds": round(dt, 2), "lines": lines}, f, ensure_ascii=False, indent=1)
    summary.append((name, len(lines), round(dt, 2)))
    print(f"\n===== {name}  ({len(lines)}行, {dt:.2f}s) =====")
    for ln in lines:
        ys = [p[1] for p in ln["box"]]
        print(f"  y={min(ys):6.0f} [{ln['score']:.2f}] {ln['text']}")

print("\n===== 汇总 =====")
for name, n, dt in summary:
    print(f"{name}: {n}行 {dt}s")