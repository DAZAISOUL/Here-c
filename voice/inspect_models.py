"""يطبع مداخل/مخارج النماذج الثلاثة ويقيس سرعتها، ليُكتب محرك التطبيق على أساس حقيقي."""
import time, numpy as np, onnxruntime as ort

def load(p):
    so = ort.SessionOptions(); so.intra_op_num_threads = 4
    return ort.InferenceSession(p, so, providers=["CPUExecutionProvider"])

def show(name, s):
    print("==", name)
    for i in s.get_inputs(): print("  in ", i.name, i.shape, i.type)
    for o in s.get_outputs(): print("  out", o.name, o.shape, o.type)

cv = load("contentvec.onnx"); show("contentvec", cv)
g = load("g.onnx"); show("generator", g)

sr = 16000
wav = (np.sin(2 * np.pi * 220 * np.arange(16400) / sr) * 0.3).astype(np.float32)  # ثانية واحدة

def tryrun(name, s, feeds):
    try:
        t = time.time(); out = s.run(None, feeds); dt = time.time() - t
        print(f"{name}: ok {dt*1000:.0f} ms ->", [o.shape for o in out]); return out
    except Exception as e:
        print(f"{name}: FAIL", str(e)[:300]); return None

feeds = {"input_values": wav.reshape(1, -1), "attention_mask": np.ones((1, wav.size), np.int64)}
for _ in range(2): out = tryrun("contentvec 1s", cv, feeds)
feats = out[0] if out else np.random.rand(1, 50, 768).astype(np.float32)
print("feats", feats.shape)

T = 100
ph = np.repeat(feats, 2, axis=1)[:, :T].astype(np.float32)
print('phone', ph.shape)
pitchf = np.full((1, T), 220.0, np.float32)
mel = 1127 * np.log(1 + pitchf / 700); mn, mx = 1127 * np.log(1 + 50 / 700), 1127 * np.log(1 + 1100 / 700)
pitch = np.clip(np.rint((mel - mn) * 254 / (mx - mn) + 1), 1, 255).astype(np.int64)
feeds = {"phone": ph, "phone_lengths": np.array([T], np.int64), "pitch": pitch, "pitchf": pitchf,
         "ds": np.array([0], np.int64)}
for k in range(3):
    o = tryrun(f"generator T={T}", g, feeds)
if o:
    a = o[0].reshape(-1)
    print("audio samples", a.size, "finite", bool(np.isfinite(a).all()), "peak", float(np.abs(a).max()),
          "audio sec", a.size / 32000)

# ---- النموذج المقسوم A/B ----
print("---- split ----")
ga = load("ga.onnx"); gb = load("gb.onnx")
show("A", ga); show("B", gb)
feedsA = {"phone": ph, "phone_lengths": np.array([100], np.int64), "pitch": pitch, "ds": np.array([0], np.int64)}
for _ in range(3): oa = tryrun("A T=100", ga, feedsA)
z = oa[0] if oa else np.random.rand(1, 192, 100).astype(np.float32)
for Tb in (25, 40, 60):
    for _ in range(2):
        ob = tryrun(f"B Tb={Tb}", gb, {"z": z[:, :, :Tb], "pitchf": pitchf[:, :Tb], "ds": np.array([0], np.int64)})
    if ob: print("   B audio", ob[0].shape, "expected", Tb * 320, "finite", bool(np.isfinite(ob[0]).all()))
for sec in (0.5, 0.6, 0.8):
    n = int(16000 * sec) + 400
    w2 = np.zeros(n, np.float32) + 0.01 * np.random.randn(n).astype(np.float32)
    for _ in range(2): tryrun(f"contentvec {sec}s", cv, {"input_values": w2.reshape(1, -1), "attention_mask": np.ones((1, n), np.int64)})
