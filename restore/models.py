"""Gets the restoration models and stores their weights at half size (they are widened again when loaded)."""
import os, urllib.request, numpy as np, onnx, torch
from onnx import helper, numpy_helper, TensorProto
from torch import nn
from torch.nn import functional as F
R = 'https://github.com/xinntao/Real-ESRGAN/releases/download/'
def get(u, f): urllib.request.urlretrieve(u, f); print(f, os.path.getsize(f) // 1000, 'kB')
def weights(f):
    d = torch.load(f, map_location='cpu', weights_only=True); return d.get('params_ema', d.get('params', d))

class Compact(nn.Module):  # SRVGGNetCompact, the small general model
    def __init__(s, n=64, k=32, up=4):
        super().__init__(); s.up = up; s.body = nn.ModuleList([nn.Conv2d(3, n, 3, 1, 1), nn.PReLU(n)])
        for _ in range(k): s.body.append(nn.Conv2d(n, n, 3, 1, 1)); s.body.append(nn.PReLU(n))
        s.body.append(nn.Conv2d(n, 3 * up * up, 3, 1, 1))
    def forward(s, x):
        o = x
        for b in s.body: o = b(o)
        return F.pixel_shuffle(o, s.up) + F.interpolate(x, scale_factor=s.up, mode='nearest')
class RDB(nn.Module):
    def __init__(s, n=64, g=32):
        super().__init__()
        for i in range(1, 6): setattr(s, f'conv{i}', nn.Conv2d(n + (i - 1) * g, n if i == 5 else g, 3, 1, 1))
    def forward(s, x):
        c = [x]
        for i in range(1, 5): c.append(F.leaky_relu(getattr(s, f'conv{i}')(torch.cat(c, 1)), 0.2))
        return s.conv5(torch.cat(c, 1)) * 0.2 + x
class RRDB(nn.Module):
    def __init__(s): super().__init__(); s.rdb1, s.rdb2, s.rdb3 = RDB(), RDB(), RDB()
    def forward(s, x): return s.rdb3(s.rdb2(s.rdb1(x))) * 0.2 + x
class Big(nn.Module):  # RRDBNet, the large model
    def __init__(s):
        super().__init__(); c = lambda a, b: nn.Conv2d(a, b, 3, 1, 1)
        s.conv_first = c(3, 64); s.body = nn.Sequential(*[RRDB() for _ in range(23)]); s.conv_body = c(64, 64)
        s.conv_up1, s.conv_up2, s.conv_hr, s.conv_last = c(64, 64), c(64, 64), c(64, 64), c(64, 3)
    def forward(s, x):
        f = s.conv_first(x); f = f + s.conv_body(s.body(f)); l = lambda v: F.leaky_relu(v, 0.2); up = lambda v: F.interpolate(v, scale_factor=2, mode='nearest')
        return s.conv_last(l(s.conv_hr(l(s.conv_up2(up(l(s.conv_up1(up(f)))))))))

def export(m, f): torch.onnx.export(m.eval(), torch.rand(1, 3, 64, 64), f, input_names=['input'], output_names=['output'], opset_version=17, dynamic_axes={'input': {2: 'h', 3: 'w'}, 'output': {2: 'H', 3: 'W'}}, dynamo=False)
def halve(f, out):
    m = onnx.load(f); g = m.graph; n = []; keep = []
    for t in g.initializer:
        if t.data_type == TensorProto.FLOAT and np.prod(t.dims) > 256:
            a = numpy_helper.to_array(t); assert np.abs(a).max() < 60000, t.name
            keep.append(numpy_helper.from_array(a.astype(np.float16), t.name + '_h')); n.append(helper.make_node('Cast', [t.name + '_h'], [t.name], to=TensorProto.FLOAT))
        else: keep.append(t)
    names = {x.name for x in keep} | {y for x in n for y in x.output}
    ins = [i for i in g.input if i.name not in names]; old = list(g.node)
    for field, v in (('initializer', keep), ('node', n + old), ('input', ins)): g.ClearField(field); getattr(g, field).extend(v)
    onnx.save(m, out); onnx.checker.check_model(out); print(out, os.path.getsize(out) // 1000, 'kB')

os.makedirs('tmp', exist_ok=True); os.makedirs('app/src/main/assets', exist_ok=True); A = 'app/src/main/assets/'
get(R + 'v0.2.5.0/realesr-general-x4v3.pth', 'tmp/g.pth'); get(R + 'v0.2.5.0/realesr-general-wdn-x4v3.pth', 'tmp/w.pth'); get(R + 'v0.1.0/RealESRGAN_x4plus.pth', 'tmp/b.pth')
g, w = weights('tmp/g.pth'), weights('tmp/w.pth'); m = Compact(); m.load_state_dict({k: g[k] * 0.8 + w[k] * 0.2 for k in g}); export(m, 'tmp/fast.onnx'); halve('tmp/fast.onnx', A + 'fast.onnx')
m = Big(); m.load_state_dict(weights('tmp/b.pth')); export(m, 'tmp/best.onnx'); halve('tmp/best.onnx', A + 'best.onnx')
get('https://github.com/facefusion/facefusion-assets/releases/download/models-3.0.0/gfpgan_1.4.onnx', 'tmp/face.onnx'); halve('tmp/face.onnx', A + 'face.onnx')
