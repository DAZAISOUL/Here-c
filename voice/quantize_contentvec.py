"""يضغط ContentVec (MatMul غير الانتباهي فقط)؛ onnxruntime على أندرويد لا يدعم ConvInteger."""
import os, numpy as np, onnx, onnxruntime as ort
from onnxruntime.quantization import quantize_dynamic, QuantType

m = onnx.load("contentvec_fp32.onnx")
excl = [n.name for n in m.graph.node if n.op_type == "MatMul" and "attention" in n.name.lower()]
allmm = [n.name for n in m.graph.node if n.op_type == "MatMul"]
print("matmuls", len(allmm), "excluded(attention)", len(excl))
quantize_dynamic("contentvec_fp32.onnx", "contentvec_q.onnx", op_types_to_quantize=["MatMul"],
                 weight_type=QuantType.QUInt8, nodes_to_exclude=excl)
print("sizes MB", os.path.getsize("contentvec_fp32.onnx") / 1e6, os.path.getsize("contentvec_q.onnx") / 1e6)

def sess(p):
    so = ort.SessionOptions(); so.intra_op_num_threads = 4
    return ort.InferenceSession(p, so, providers=["CPUExecutionProvider"])

a, b = sess("contentvec_fp32.onnx"), sess("contentvec_q.onnx")
rng = np.random.default_rng(0)
t = np.arange(16400) / 16000
cosl = []
for f0 in (130, 200, 260):
    wav = (0.2 * np.sin(2 * np.pi * f0 * t) + 0.1 * np.sin(2 * np.pi * 3 * f0 * t) + 0.03 * rng.standard_normal(t.size)).astype(np.float32)
    feeds = {"input_values": wav.reshape(1, -1), "attention_mask": np.ones((1, wav.size), np.int64)}
    fa = a.run(None, feeds)[0]; fb = b.run(None, feeds)[0]
    cosl.append(float((fa * fb).sum() / (np.linalg.norm(fa) * np.linalg.norm(fb))))
cos = min(cosl)
print("cosine fp32 vs partial-int8", cosl)
use_q = cos > 0.985
os.replace("contentvec_q.onnx" if use_q else "contentvec_fp32.onnx", "contentvec.onnx")
print("chosen:", "int8-ffn" if use_q else "fp32")
