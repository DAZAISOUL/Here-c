"""يضغط ContentVec (MatMul فقط) لأن onnxruntime على أندرويد لا يدعم ConvInteger، ثم يقارن بالأصل."""
import os, numpy as np, onnxruntime as ort
from onnxruntime.quantization import quantize_dynamic, QuantType

quantize_dynamic("contentvec_fp32.onnx", "contentvec_q.onnx", op_types_to_quantize=["MatMul"],
                 weight_type=QuantType.QUInt8)
print("sizes MB", os.path.getsize("contentvec_fp32.onnx") / 1e6, os.path.getsize("contentvec_q.onnx") / 1e6)

def sess(p):
    so = ort.SessionOptions(); so.intra_op_num_threads = 4
    return ort.InferenceSession(p, so, providers=["CPUExecutionProvider"])

a, b = sess("contentvec_fp32.onnx"), sess("contentvec_q.onnx")
inp = a.get_inputs()[0]
print("input", inp.name, inp.shape, inp.type)
rng = np.random.default_rng(0)
t = np.arange(32000) / 16000
wav = (0.2 * np.sin(2 * np.pi * 180 * t) + 0.1 * np.sin(2 * np.pi * 540 * t) + 0.02 * rng.standard_normal(t.size)).astype(np.float32)
print("inputs", [(i.name, i.shape, i.type) for i in a.get_inputs()], "outputs", [(o.name, o.shape) for o in a.get_outputs()])
feeds = {inp.name: wav.reshape(1, -1), "attention_mask": np.ones((1, wav.size), np.int64)}
fa = a.run(None, feeds)[0]
fb = b.run(None, feeds)[0]
cos = float((fa * fb).sum() / (np.linalg.norm(fa) * np.linalg.norm(fb)))
print("feature shape", fa.shape, "cosine fp32 vs int8", cos)
os.replace("contentvec_q.onnx" if cos > 0.98 else "contentvec_fp32.onnx", "contentvec.onnx")
print("chosen:", "int8" if cos > 0.98 else "fp32")
