"""يحوّل نموذج RVC v2 (E-Woman.pth) إلى ONNX بتنسيق يناسب onnxruntime على أندرويد."""
import inspect, sys, torch
sys.path.insert(0, "rvc")
from infer.lib.infer_pack.models_onnx import SynthesizerTrnMsNSFsidM

cpt = torch.load("E-Woman.pth", map_location="cpu", weights_only=False)
cfg = list(cpt["config"])
cfg[-3] = cpt["weight"]["emb_g.weight"].shape[0]
print("config", cfg, "sr", cpt.get("sr"), "f0", cpt.get("f0"), "version", cpt.get("version"))

params = inspect.signature(SynthesizerTrnMsNSFsidM.__init__).parameters
kw = {}
if "version" in params: kw["version"] = cpt.get("version", "v2")
if "encoder_dim" in params: kw["encoder_dim"] = 768
if "is_half" in params: kw["is_half"] = False
net = SynthesizerTrnMsNSFsidM(*cfg, **kw)
if hasattr(net, "enc_q"): del net.enc_q
print(net.load_state_dict(cpt["weight"], strict=False))
net.eval().float()

T = 200
args = (
    torch.rand(1, T, 768), torch.LongTensor([T]), torch.randint(5, 254, (1, T)),
    torch.rand(1, T) * 300 + 80, torch.LongTensor([0]), torch.rand(1, 192, T),
)
last = None
for opset in (18, 17, 16, 14):
    try:
        torch.onnx.export(
            net, args, "g.onnx",
            dynamic_axes={"phone": [1], "pitch": [1], "pitchf": [1], "rnd": [2]},
            do_constant_folding=False, opset_version=opset, verbose=False,
            input_names=["phone", "phone_lengths", "pitch", "pitchf", "ds", "rnd"],
            output_names=["audio"],
        )
        print("exported with opset", opset)
        break
    except Exception as e:  # noqa
        last = e
        print("opset", opset, "failed:", e)
else:
    raise last
