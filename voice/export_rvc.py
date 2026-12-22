"""يحوّل نموذج RVC v2 (E-Woman.pth) إلى ONNX بتنسيق يناسب onnxruntime على أندرويد."""
import importlib, inspect, os, sys, torch

sys.path.insert(0, os.path.abspath("rvc"))
mod = importlib.import_module("infer.module.models")
cls = mod.SynthesizerTrnMs768NSFsid
print("ctor", inspect.signature(cls.__init__))
print(inspect.getsource(cls.infer))

cpt = torch.load("E-Woman.pth", map_location="cpu", weights_only=False)
cfg = list(cpt["config"])
cfg[-3] = cpt["weight"]["emb_g.weight"].shape[0]
print("config", cfg, "sr", cpt.get("sr"), "f0", cpt.get("f0"), "version", cpt.get("version"))

net = cls(*cfg, is_half=False)
if hasattr(net, "enc_q"): del net.enc_q
print(net.load_state_dict(cpt["weight"], strict=False))
net.eval().float()
for m in net.modules():  # إزالة weight_norm لتبسيط الرسم
    pass
try:
    net.dec.remove_weight_norm()
except Exception as e:  # noqa
    print("remove_weight_norm skipped:", e)

class W(torch.nn.Module):
    def __init__(self, n):
        super().__init__(); self.n = n
    def forward(self, phone, phone_lengths, pitch, pitchf, ds):
        o = self.n.infer(phone, phone_lengths, pitch, pitchf, ds)[0]
        return o.reshape(-1)

T = 100  # الرسم يثبّت الطول أثناء التتبّع، فنصدّره بنافذة ثابتة 1 ثانية (100 إطار)
args = (
    torch.rand(1, T, 768), torch.LongTensor([T]), torch.randint(5, 254, (1, T)),
    torch.rand(1, T) * 300 + 80, torch.LongTensor([0]),
)
w = W(net).eval()
with torch.no_grad():
    print("torch out", w(*args).shape)
last = None
for opset in (18, 17, 16, 14):
    try:
        torch.onnx.export(
            w, args, "g.onnx",
            do_constant_folding=True, opset_version=opset, verbose=False,
            input_names=["phone", "phone_lengths", "pitch", "pitchf", "ds"],
            output_names=["audio"],
        )
        print("exported with opset", opset)
        break
    except Exception as e:  # noqa
        last = e
        print("opset", opset, "failed:", str(e)[:400])
else:
    raise last
