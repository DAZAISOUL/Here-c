"""يقسم المولّد إلى مرحلتين لتشغيل لحظي: A (مشفّر+تدفق، نافذة ثابتة) و B (فك الترميز، طول متغير قصير)."""
import importlib, os, sys, torch
sys.path.insert(0, os.path.abspath("rvc"))
cls = importlib.import_module("infer.module.models").SynthesizerTrnMs768NSFsid
cpt = torch.load("E-Woman.pth", map_location="cpu", weights_only=False)
cfg = list(cpt["config"]); cfg[-3] = cpt["weight"]["emb_g.weight"].shape[0]
net = cls(*cfg, is_half=False)
if hasattr(net, "enc_q"): del net.enc_q
net.load_state_dict(cpt["weight"], strict=False)
net.eval().float()
try: net.dec.remove_weight_norm()
except Exception as e: print("rwn", e)

class A(torch.nn.Module):
    def __init__(s, n): super().__init__(); s.n = n
    def forward(s, phone, phone_lengths, pitch, ds):
        g = s.n.emb_g(ds).unsqueeze(-1)
        m_p, logs_p, x_mask = s.n.enc_p(phone, pitch, phone_lengths)
        z_p = (m_p + torch.exp(logs_p) * torch.randn_like(m_p) * 0.66666) * x_mask
        z = s.n.flow(z_p, x_mask, g=g, reverse=True)
        return z * x_mask

class B(torch.nn.Module):
    def __init__(s, n): super().__init__(); s.n = n
    def forward(s, z, pitchf, ds):
        g = s.n.emb_g(ds).unsqueeze(-1)
        return s.n.dec(z, pitchf, g=g).reshape(-1)

import os as _os
T = int(_os.environ.get("GA_FRAMES", "100"))  # عدد إطارات المرحلة A الثابت
a_args = (torch.rand(1, T, 768), torch.LongTensor([T]), torch.randint(5, 254, (1, T)), torch.LongTensor([0]))
with torch.no_grad():
    za = A(net).eval()(*a_args); print("A out", za.shape)
    torch.onnx.export(A(net).eval(), a_args, "ga.onnx", opset_version=18, do_constant_folding=True,
                      input_names=["phone", "phone_lengths", "pitch", "ds"], output_names=["z"])
    Tb = 40
    b_args = (torch.rand(1, 192, Tb), torch.rand(1, Tb) * 300 + 80, torch.LongTensor([0]))
    print("B out", B(net).eval()(*b_args).shape)
    torch.onnx.export(B(net).eval(), b_args, "gb.onnx", opset_version=18, do_constant_folding=True,
                      dynamic_axes={"z": {2: "t"}, "pitchf": {1: "t"}},
                      input_names=["z", "pitchf", "ds"], output_names=["audio"])
    torch.onnx.export(B(net).eval(), b_args, "gb40.onnx", opset_version=18, do_constant_folding=True,
                      input_names=["z", "pitchf", "ds"], output_names=["audio"])  # شكل ثابت (40 إطارًا) لـ NNAPI
print("split export ok")
