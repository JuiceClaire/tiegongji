# -*- coding: utf-8 -*-
"""冒烟测试：验证下载的 PP-OCRv4 ONNX 模型能加载并识别中文支付页样式文本。
注意：合成图仅验证引擎可用性，不能替代真实支付截图的质量评测。
用法: python -I smoke_ocr.py
"""
import os
import sys
import time

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = os.path.dirname(os.path.abspath(__file__))
MODELS = os.path.join(HERE, "..", "models_ppocr")
OUT = os.path.join(HERE, "..", "smoke_out")
os.makedirs(OUT, exist_ok=True)

from PIL import Image, ImageDraw, ImageFont

# 1) 画一张仿微信支付成功页的合成图（白底黑字，典型字号）
W, H = 1080, 1400
img = Image.new("RGB", (W, H), "white")
d = ImageDraw.Draw(img)

font_path = None
for cand in [r"C:\Windows\Fonts\msyh.ttc", r"C:\Windows\Fonts\simhei.ttf", r"C:\Windows\Fonts\simsun.ttc"]:
    if os.path.exists(cand):
        font_path = cand
        break
if not font_path:
    print("FAIL: 找不到中文字体")
    sys.exit(1)

def put(text, y, size, color=(0, 0, 0), x=80):
    d.text((x, y), text, font=ImageFont.truetype(font_path, size), fill=color)

put("微信支付", 60, 44, (87, 107, 149))
put("支付成功", 160, 64)
put("￥25.50", 280, 96)
put("收款方", 460, 40, (120, 120, 120))
put("测试商户有限公司", 520, 48)
put("当前状态", 640, 40, (120, 120, 120))
put("支付成功", 700, 48)
put("支付时间", 820, 40, (120, 120, 120))
put("2026年12月16日 23:30:00", 880, 48)
put("交易单号", 1000, 40, (120, 120, 120))
put("4200001234202612161234567890", 1060, 40)
put("支付方式", 1180, 40, (120, 120, 120))
put("零钱", 1240, 48)

synth = os.path.join(OUT, "synthetic_wechat_pay.png")
img.save(synth)
print("合成图已生成:", synth)

# 2) 用下载的 v4 模型跑 RapidOCR
from rapidocr_onnxruntime import RapidOCR

engine = RapidOCR(
    det_model_path=os.path.join(MODELS, "ch_PP-OCRv4_det_mobile.onnx"),
    rec_model_path=os.path.join(MODELS, "ch_PP-OCRv4_rec_mobile.onnx"),
    cls_model_path=os.path.join(MODELS, "ch_ppocr_mobile_v2.0_cls_mobile.onnx"),
)
t0 = time.time()
result, elapse = engine(synth)
dt = time.time() - t0
print(f"耗时: {dt:.2f}s")
if not result:
    print("FAIL: 没有识别出任何文字")
    sys.exit(1)
texts = []
for box, text, score in result:
    texts.append(text)
    print(f"  [{float(score):.2f}] {text}")
joined = "".join(texts)
checks = {
    "金额25.50": "25.50" in joined,
    "支付成功": "支付成功" in joined,
    "收款方": "收款方" in joined,
    "年份2026": "2026" in joined,
    "零钱": "零钱" in joined,
}
print("\n关键信息命中:")
ok = True
for k, v in checks.items():
    print(f"  {'PASS' if v else 'FAIL'} {k}")
    ok = ok and v
print("\n冒烟结论:", "引擎可用" if ok else "有关键信息未识别，需排查")
sys.exit(0 if ok else 2)