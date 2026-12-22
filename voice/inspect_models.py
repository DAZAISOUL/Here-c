"""يطبع مداخل/مخارج النماذج الثلاثة ويقيس سرعتها، ليُكتب محرك التطبيق على أساس حقيقي."""
import time, numpy as np, onnxruntime as ort

def load(p):
    so = ort.SessionOptions(); so.intra_op_num_threads = 4
    return ort.InferenceSession(p, so, providers=["CPUExecutionProvider"])

def show(name, s):
    print("==", name)
    for i in s.get_inputs(): print("  in ", i.name, i.shape, i.type)
    for o in s.get_outputs(): print("  out", o.name, o.shape, o.type)

cv = load("contentvec_q8.onnx"); show("contentvec", cv)
rm = load("rmvpe_q8.onnx"); show("rmvpe", rm)
g = load("g.onnx"); show("generator", g)

sr = 16000
wav = (np.sin(2 * np.pi * 220 * np.arange(sr * 2) / sr) * 0.3).astype(np.float32)

def tryrun(name, s, feeds):
    try:
        t = time.time(); out = s.run(None, feeds); dt = time.time() - t
        print(f"{name}: ok {dt*1000:.0f} ms ->", [o.shape for o in out]); return out
    except Exception as e:
        print(f"{name}: FAIL", str(e)[:300]); return None

inp = cv.get_inputs()[0]
out = None
for shape in ([1, 1, len(wav)], [1, len(wav)]):
    if len(inp.shape) == len(shape):
        out = tryrun(f"contentvec {shape}", cv, {inp.name: wav.reshape(shape)})
        if out: break
feats = out[0] if out else np.random.rand(1, 100, 768).astype(np.float32)
print("feats", feats.shape)

# rmvpe: إما موجة أو مل-سبكترو
ri = rm.get_inputs()
for desc, arr in (("mel 128", np.random.rand(1, 128, 200).astype(np.float32)),
                  ("wave", wav.reshape(1, -1))):
    feeds = {ri[0].name: arr}
    if len(ri) > 1:
        feeds[ri[1].name] = np.array([0.03], dtype=np.float32)
    if tryrun(f"rmvpe {desc}", rm, feeds): break

T = feats.shape[1] * 2
ph = np.repeat(feats, 2, axis=1)[:, :T].astype(np.float32)
pitchf = np.full((1, T), 220.0, np.float32)
mel = 1127 * np.log(1 + pitchf / 700); mn, mx = 1127 * np.log(1 + 50 / 700), 1127 * np.log(1 + 1100 / 700)
pitch = np.clip(np.rint((mel - mn) * 254 / (mx - mn) + 1), 1, 255).astype(np.int64)
feeds = {"phone": ph, "phone_lengths": np.array([T], np.int64), "pitch": pitch, "pitchf": pitchf,
         "ds": np.array([0], np.int64), "rnd": np.random.rand(1, 192, T).astype(np.float32)}
for k in range(3):
    o = tryrun(f"generator T={T}", g, feeds)
if o:
    a = o[0].reshape(-1)
    print("audio samples", a.size, "finite", bool(np.isfinite(a).all()), "peak", float(np.abs(a).max()),
          "audio sec", a.size / 32000)
