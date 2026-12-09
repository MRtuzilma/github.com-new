#!/usr/bin/env python3
"""Oq sedan (3D) — launcher xaritasidagi mashina belgisi.

Mashina 3D model sifatida quriladi va xarita kamerasi burchagidan (58° qiyalik,
orqadan-yuqoridan) z-bufer bilan rasmga tushiriladi. Natija:
  car.png        — oddiy
  car_brake.png  — stop chiroqlari yongan
  car_night.png  — kechasi (gabarit + old faralar nuri)
  car_night_brake.png
Hammasi bir xil o'lchamda; mashina markazi — rasm markazida.
"""
import math, sys, os
import numpy as np
from PIL import Image, ImageFilter

SS = 3                    # supersampling
W, H = 260, 260           # natija o'lchami (px)
SCALE = 46.0              # 1 metr = 46 px
ELEV = math.radians(32)   # kamera ko'tarilishi (90-58)
CAM_R = 22.0              # kamera masofasi (perspektiva yengil)

# ---------- Kuzov shakli (metr) ----------
L2 = 2.237   # yarim uzunlik
W2 = 0.865   # yarim kenglik

def half_width(y):
    t = min(1.0, abs(y) / L2)
    return W2 * max(0.0, 1 - t ** 7) ** (1 / 5)

def deck(y):
    if y < -1.36:   # yukxona
        t = (-1.36 - y) / (L2 - 1.36)
        return 1.0 - 0.05 * t ** 3
    if y > 1.26:    # kapot
        t = (y - 1.26) / (L2 - 1.26)
        return 1.0 - 0.15 * t ** 1.4
    return 1.0

def cabin(y):
    """Tomning balandligi (None — kabina yo'q)."""
    if -1.40 <= y < -0.78:
        t = (y + 1.40) / 0.62
        return 1.0 + 0.45 * (math.sin(t * math.pi / 2) ** 0.9), "rear"
    if -0.78 <= y <= 0.42:
        t = (y + 0.18) / 0.6
        return 1.465 - 0.02 * t * t, "roof"
    if 0.42 < y <= 1.30:
        t = (y - 0.42) / 0.88
        return 1.445 - 0.445 * (t ** 1.15), "wind"
    return None, None

def top_z(u, y):
    d = deck(y) - 0.11 * abs(u) ** 5
    c, part = cabin(y)
    if c is None:
        return d, "body"
    au = abs(u)
    if au <= 0.64:
        f = 1.0
    elif au >= 0.93:
        f = 0.0
    else:
        f = 1 - (au - 0.64) / 0.29
        f = f ** 0.8
    z = d + (c - d) * f
    if f <= 0.0:
        return d, "body"
    if part == "roof":
        part = "roof" if au <= 0.64 else "side"
    elif au > 0.64:
        part = "side"
    return max(z, d), part

# ---------- Kamera ----------
ROT = 0.0   # mashina yo'nalishi ekranga nisbatan (soat mili bo'yicha, radian)

def set_camera(elev_deg, rot_deg):
    global cosE, sinE, cam, fwd, up, right, ROT
    e = math.radians(max(elev_deg, 0.5))
    if elev_deg >= 89.5:
        e = math.radians(89.5)
    cosE, sinE = math.cos(e), math.sin(e)
    cam = np.array([0.0, -CAM_R * cosE, CAM_R * sinE])
    fwd = -cam / np.linalg.norm(cam)
    up = np.array([0.0, sinE, cosE])
    right = np.cross(fwd, up)
    ROT = math.radians(rot_deg)

set_camera(32, 0)

def rot(p):
    x, y, z = p
    c, s_ = math.cos(ROT), math.sin(ROT)
    return (x * c + y * s_, -x * s_ + y * c, z)

CENTER_Z = 0.0

def project(p):
    v = np.asarray(p, float) - cam - np.array([0, 0, CENTER_Z])
    depth = v @ fwd
    s = CAM_R / depth
    x = (v @ right) * s
    y = (v @ up) * s
    return (W * SS / 2 + x * SCALE * SS, H * SS / 2 - y * SCALE * SS, depth)

LIGHT = np.array([-0.35, -0.25, 0.90]); LIGHT /= np.linalg.norm(LIGHT)

# ---------- Rasterizatsiya (z-bufer) ----------
img = np.zeros((H * SS, W * SS, 4), float)
zbuf = np.full((H * SS, W * SS), np.inf)
emis = np.zeros((H * SS, W * SS, 3), float)   # yonayotgan chiroqlar (glow uchun)

def tri(p0, p1, p2, color, n=None, spec=0.25, glow=None, alpha=1.0):
    p0, p1, p2 = rot(p0), rot(p1), rot(p2)
    a, b, c = project(p0), project(p1), project(p2)
    if n is None:
        n = np.cross(np.subtract(p1, p0), np.subtract(p2, p0))
        ln = np.linalg.norm(n)
        if ln == 0:
            return
        n = n / ln
    xs = [a[0], b[0], c[0]]; ys = [a[1], b[1], c[1]]
    x0 = max(int(math.floor(min(xs))), 0); x1 = min(int(math.ceil(max(xs))), W * SS - 1)
    y0 = max(int(math.floor(min(ys))), 0); y1 = min(int(math.ceil(max(ys))), H * SS - 1)
    if x0 > x1 or y0 > y1:
        return
    den = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
    if abs(den) < 1e-9:
        return
    X, Y = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
    w0 = ((b[1] - c[1]) * (X - c[0]) + (c[0] - b[0]) * (Y - c[1])) / den
    w1 = ((c[1] - a[1]) * (X - c[0]) + (a[0] - c[0]) * (Y - c[1])) / den
    w2 = 1 - w0 - w1
    m = (w0 >= -1e-6) & (w1 >= -1e-6) & (w2 >= -1e-6)
    if not m.any():
        return
    z = w0 * a[2] + w1 * b[2] + w2 * c[2]
    sub = zbuf[y0:y1 + 1, x0:x1 + 1]
    m &= z < sub - 1e-4
    if not m.any():
        return
    # yoritish
    view = -fwd
    lam = max(0.0, float(n @ LIGHT))
    h = LIGHT + view; h /= np.linalg.norm(h)
    sp = max(0.0, float(n @ h)) ** 40 * spec
    sky = 0.5 + 0.5 * float(n[2])
    col = np.array(color[:3], float)
    if color is GLASS:
        # oyna: qorong'i, osmon aksi tekis
        shade = col + np.array([0.10, 0.12, 0.15]) * (0.4 + 0.6 * sky)
    else:
        shade = col * (0.42 + 0.42 * lam + 0.20 * sky) + sp
    shade = np.clip(shade, 0, 1)
    sub[m] = z[m]
    reg = img[y0:y1 + 1, x0:x1 + 1]
    reg[m, :3] = shade
    reg[m, 3] = alpha
    if glow is not None:
        e = emis[y0:y1 + 1, x0:x1 + 1]
        e[m] = glow
    else:
        e = emis[y0:y1 + 1, x0:x1 + 1]
        e[m] = 0

def quad(p0, p1, p2, p3, color, **kw):
    tri(p0, p1, p2, color, **kw)
    tri(p0, p2, p3, color, **kw)

WHITE = (0.93, 0.94, 0.95)
GLASS = (0.10, 0.13, 0.17)
BLACK = (0.10, 0.10, 0.11)
CHROME = (0.75, 0.77, 0.80)

def build(brake, night):
    img[:] = 0; zbuf[:] = np.inf; emis[:] = 0
    NY, NU = 90, 34
    ys = np.linspace(-L2, L2, NY)
    us = np.linspace(-1, 1, NU)

    def P(u, y):
        z, part = top_z(u, y)
        return (u * half_width(y), y, z), part

    # Ust qismi (tom, kapot, yukxona, oynalar)
    for i in range(NY - 1):
        for j in range(NU - 1):
            (a, pa) = P(us[j], ys[i]); (b, pb) = P(us[j + 1], ys[i])
            (c, pc) = P(us[j + 1], ys[i + 1]); (d, pd) = P(us[j], ys[i + 1])
            parts = {pa, pb, pc, pd}
            ym = (ys[i] + ys[i + 1]) / 2
            um = abs((us[j] + us[j + 1]) / 2)
            col = WHITE
            spec = 0.35
            glassy = False
            if "wind" in parts and um < 0.60 and 0.47 < ym < 1.25:
                glassy = True
            if "rear" in parts and um < 0.60 and -1.35 < ym < -0.82:
                glassy = True
            if "side" in parts:
                zt = (a[2] + c[2]) / 2
                if -1.22 < ym < 1.12 and zt > 1.06 and not (-0.30 < ym < -0.18):
                    glassy = True
            if glassy:
                col = GLASS; spec = 0.0
            quad(a, b, c, d, col, spec=spec)

    # Yon devorlar (eshiklar, bamperlar) — perimetr bo'ylab pastga
    per = []
    for y in ys:
        per.append((1.0, y))
    for y in ys[::-1]:
        per.append((-1.0, y))
    for k in range(len(per)):
        u1, y1 = per[k]; u2, y2 = per[(k + 1) % len(per)]
        (t1, _) = P(u1, y1); (t2, _) = P(u2, y2)
        # pastki chiziq: biroz ichkariga
        def low(t, y):
            hw = half_width(y)
            f = 0.965
            zb = 0.30 if abs(y) < L2 - 0.25 else 0.36
            return (t[0] * f, t[1] * (0.995 if abs(y) > 2.0 else 1.0), zb)
        def mid(t, y):
            return (t[0] * 1.005, t[1], 0.72)
        m1, m2 = mid(t1, y1), mid(t2, y2)
        l1, l2 = low(t1, y1), low(t2, y2)
        quad(t1, t2, m2, m1, WHITE, spec=0.3)
        rear = y1 < -L2 + 0.05 and y2 < -L2 + 0.05
        col = WHITE
        quad(m1, m2, l2, l1, col, spec=0.2)

    # Orqa yuz (yukxona qopqog'i va bamper) — ichini yopish
    def face(sign):
        y = sign * (L2 - 0.001)
        ring = []
        for u in np.linspace(-1, 1, NU):
            ring.append(P(u, y)[0])
        # u bo'ylab yon tomonlar allaqachon devor bilan yopilgan; markaziy yuz:
        for j in range(NU - 1):
            a = ring[j]; b = ring[j + 1]
            quad(a, b, (b[0], y, 0.36), (a[0], y, 0.36), WHITE, spec=0.25)
    # (oxirgi stansiyada kenglik ~0, shuning uchun yuz devorlardan iborat)

    # Orqa chiroqlar (keng, gorizontal, burchakka o'raladi)
    lit = brake
    tail_on = (1.0, 0.32, 0.26) if lit else ((0.75, 0.10, 0.10) if night else (0.62, 0.06, 0.07))
    glow = np.array([1.0, 0.10, 0.06]) * (4.5 if lit else (0.7 if night else 0.0))
    for side in (-1, 1):
        for k in range(12):
            t0 = k / 12; t1 = (k + 1) / 12
            ya = -L2 + 0.02 + t0 * 0.30; yb = -L2 + 0.02 + t1 * 0.30
            xa = side * half_width(ya) * 1.006; xb = side * half_width(yb) * 1.006
            # chiroq orqa yuzda burchakdan ichkariga qarab cho'zilgan
            if abs(xa) < 0.30 or abs(xb) < 0.30:
                continue
            quad((xa, ya - 0.004, 0.96), (xb, yb - 0.004, 0.96), (xb, yb - 0.004, 0.80), (xa, ya - 0.004, 0.80),
                 tail_on, spec=0.6, glow=glow if glow.any() else None)
        # orqa yuzdagi qismi
        xs = np.linspace(0.30, 0.82, 10)
        for k in range(len(xs) - 1):
            xa, xb = side * xs[k], side * xs[k + 1]
            ya = -L2 * (1 - (abs(xa) / W2) ** 7) ** (1 / 7) - 0.006
            yb = -L2 * (1 - (abs(xb) / W2) ** 7) ** (1 / 7) - 0.006
            quad((xa, ya, 0.97), (xb, yb, 0.97), (xb, yb, 0.81), (xa, ya, 0.81),
                 tail_on, spec=0.6, glow=glow if glow.any() else None)
    # Uchinchi (yuqori) stop chirog'i — orqa oyna tepasida
    if lit:
        for k in range(8):
            xa = -0.32 + k * 0.08; xb = xa + 0.08
            quad((xa, -0.84, 1.452), (xb, -0.84, 1.452), (xb, -0.90, 1.43), (xa, -0.90, 1.43),
                 (1.0, 0.30, 0.25), spec=0.2, glow=np.array([1.0, 0.10, 0.06]) * 4.5)
    # Orqa raqam (oq) va qora bamper pastki qismi
    yb = -L2 - 0.008
    quad((-0.28, yb + 0.002, 0.68), (0.28, yb + 0.002, 0.68), (0.28, yb + 0.002, 0.52), (-0.28, yb + 0.002, 0.52), (0.15, 0.15, 0.16), spec=0.1)
    quad((-0.26, yb, 0.665), (0.26, yb, 0.665), (0.26, yb, 0.535), (-0.26, yb, 0.535), (0.98, 0.98, 0.98), spec=0.1)
    quad((-0.25, yb - 0.001, 0.655), (-0.20, yb - 0.001, 0.655), (-0.20, yb - 0.001, 0.545), (-0.25, yb - 0.001, 0.545), (0.1, 0.35, 0.75), spec=0.1)
    for side in (-1, 1):
        pass
    xs = np.linspace(-0.78, 0.78, 20)
    for k in range(len(xs) - 1):
        xa, xb = xs[k], xs[k + 1]
        ya = -L2 * (1 - (abs(xa) / W2) ** 7) ** (1 / 7) - 0.01
        yb2 = -L2 * (1 - (abs(xb) / W2) ** 7) ** (1 / 7) - 0.01
        quad((xa, ya, 0.45), (xb, yb2, 0.45), (xb, yb2, 0.36), (xa, ya, 0.36), BLACK, spec=0.1)
    # Xrom chiziq chiroqlar orasida
    xs = np.linspace(-0.30, 0.30, 8)
    for k in range(len(xs) - 1):
        xa, xb = xs[k], xs[k + 1]
        ya = -L2 * (1 - (abs(xa) / W2) ** 7) ** (1 / 7) - 0.007
        yb2 = -L2 * (1 - (abs(xb) / W2) ** 7) ** (1 / 7) - 0.007
        quad((xa, ya, 0.90), (xb, yb2, 0.90), (xb, yb2, 0.875), (xa, ya, 0.875), CHROME, spec=1.0)

    # Old tomoni: faralar, panjara, pastki havo olgich
    def fy(x, off):
        return L2 * (1 - (abs(x) / W2) ** 7) ** (1 / 7) + off
    head_col = (1.0, 0.98, 0.90) if night else (0.55, 0.62, 0.70)
    head_glow = np.array([1.0, 0.95, 0.75]) * 1.2 if night else None
    for side in (-1, 1):
        xs = np.linspace(0.42, 0.83, 9)
        for k in range(len(xs) - 1):
            xa, xb = side * xs[k], side * xs[k + 1]
            ta = 0.83 - 0.09 * (abs(xa) - 0.42) / 0.41
            tb = 0.83 - 0.09 * (abs(xb) - 0.42) / 0.41
            quad((xa, fy(xa, 0.006), ta), (xb, fy(xb, 0.006), tb), (xb, fy(xb, 0.006), tb - 0.11), (xa, fy(xa, 0.006), ta - 0.11),
                 head_col, spec=0.9, glow=head_glow)
    xs = np.linspace(-0.42, 0.42, 12)
    for k in range(len(xs) - 1):
        xa, xb = xs[k], xs[k + 1]
        quad((xa, fy(xa, 0.007), 0.78), (xb, fy(xb, 0.007), 0.78), (xb, fy(xb, 0.007), 0.62), (xa, fy(xa, 0.007), 0.62), BLACK, spec=0.3)
        quad((xa, fy(xa, 0.007), 0.72), (xb, fy(xb, 0.007), 0.72), (xb, fy(xb, 0.007), 0.70), (xa, fy(xa, 0.007), 0.70), CHROME, spec=1.0)
    xs = np.linspace(-0.62, 0.62, 14)
    for k in range(len(xs) - 1):
        xa, xb = xs[k], xs[k + 1]
        quad((xa, fy(xa, 0.008), 0.47), (xb, fy(xb, 0.008), 0.47), (xb, fy(xb, 0.008), 0.37), (xa, fy(xa, 0.008), 0.37), BLACK, spec=0.1)
    quad((-0.26, fy(0, 0.009), 0.585), (0.26, fy(0, 0.009), 0.585), (0.26, fy(0, 0.009), 0.495), (-0.26, fy(0, 0.009), 0.495), (0.97, 0.97, 0.97), spec=0.1)

    # Ko'zgular
    for side in (-1, 1):
        x0 = side * 0.86; x1 = side * 1.02
        quad((x0, 0.95, 1.08), (x1, 0.92, 1.10), (x1, 0.80, 1.10), (x0, 0.78, 1.08), WHITE, spec=0.4)
        quad((x0, 0.78, 1.08), (x1, 0.80, 1.10), (x1, 0.80, 0.98), (x0, 0.78, 0.98), BLACK, spec=0.2)

    # G'ildiraklar (yondan biroz ko'rinadi)
    for sx in (-1, 1):
        for sy in (-1, 1):
            cy = sy * 1.33
            x = sx * 0.78
            n = 18
            for k in range(n):
                a0 = 2 * math.pi * k / n; a1 = 2 * math.pi * (k + 1) / n
                p0 = (x, cy + 0.31 * math.cos(a0), 0.31 + 0.31 * math.sin(a0))
                p1 = (x, cy + 0.31 * math.cos(a1), 0.31 + 0.31 * math.sin(a1))
                p0i = (x - sx * 0.2, p0[1], p0[2]); p1i = (x - sx * 0.2, p1[1], p1[2])
                quad(p0, p1, p1i, p0i, (0.07, 0.07, 0.08), spec=0.05)

    # ---- Natija ----
    rgba = img.copy()
    im = Image.fromarray((np.clip(rgba, 0, 1) * 255).astype(np.uint8), "RGBA")
    im = im.resize((W, H), Image.LANCZOS)

    base = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    # Yerdagi soya
    sh = Image.new("L", (W * SS, H * SS), 0)
    shp = np.zeros((H * SS, W * SS), np.uint8)
    pts = []
    for k in range(60):
        a = 2 * math.pi * k / 60
        pts.append(project(rot((math.cos(a) * 1.0, math.sin(a) * 2.45, 0.0))))
    from PIL import ImageDraw
    dr = ImageDraw.Draw(sh)
    dr.polygon([(p[0], p[1]) for p in pts], fill=150)
    sh = sh.resize((W, H), Image.LANCZOS).filter(ImageFilter.GaussianBlur(9))
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    shadow.putalpha(sh)
    base = Image.alpha_composite(base, shadow)

    if False:  # faralar nuri endi xaritada alohida qatlam
        # Old faralar nuri — yo'lga tushgan yorug'lik
        beam = Image.new("L", (W * SS, H * SS), 0)
        bd = ImageDraw.Draw(beam)
        for side in (-1, 1):
            poly = [project((side * 0.78, 2.0, 0.0)), project((side * 0.40, 2.0, 0.0)),
                    project((side * 0.1, 13.0, 0.0)), project((side * 2.6, 13.0, 0.0))]
            bd.polygon([(p[0], p[1]) for p in poly], fill=255)
        beam = beam.resize((W, H), Image.LANCZOS).filter(ImageFilter.GaussianBlur(10))
        b = np.array(beam, float) / 255.0
        # uzoqlashgan sari so'nadi
        yy = np.linspace(0, 1, H)[:, None]
        cy = project((0, 2.2, 0))[1] / SS
        fade = np.clip((yy * H - (cy - 200)) / 200, 0, 1) ** 0.7
        a = (np.clip(b * fade * 0.75, 0, 1) * 255).astype(np.uint8)
        light = Image.new("RGBA", (W, H), (255, 244, 200, 255))
        light.putalpha(Image.fromarray(a, "L"))
        base = Image.alpha_composite(base, light)

    base = Image.alpha_composite(base, im)

    # Chiroqlar nuri (glow)
    e = emis.copy()
    if e.max() > 0:
        eg = Image.fromarray((np.clip(e, 0, 1) * 255).astype(np.uint8), "RGB").resize((W, H), Image.LANCZOS)
        g1 = np.array(eg.filter(ImageFilter.GaussianBlur(6)), float) / 255.0
        g2 = np.array(eg.filter(ImageFilter.GaussianBlur(16)), float) / 255.0
        g3 = np.array(eg.filter(ImageFilter.GaussianBlur(30)), float) / 255.0
        if brake:
            g = np.clip(g1 * 3.0 + g2 * 2.6 + g3 * 2.2, 0, 1)
        else:
            g = np.clip(g1 * 1.4 + g2 * 1.1, 0, 1)
        alpha = np.clip(g.max(axis=2) * (1.0 if brake else 0.6), 0, 1)
        gl = np.zeros((H, W, 4), np.uint8)
        gl[..., :3] = (np.clip(g / np.maximum(g.max(axis=2, keepdims=True), 1e-6), 0, 1) * 255).astype(np.uint8)
        gl[..., 3] = (alpha * 255).astype(np.uint8)
        base = Image.alpha_composite(base, Image.fromarray(gl, "RGBA"))
    return base

def beam_image(path):
    """Faralar nuri — tepadan ko'rinish (xarita ustida yotadi). Pastki markaz = mashina markazi."""
    from PIL import ImageDraw
    ppm = 40.0       # px / metr (@2x)
    car_half = 2.25
    length = 10.0
    w = int(5.0 * ppm); h = int((car_half + length) * ppm)
    im = Image.new("L", (w * 2, h * 2), 0)
    d = ImageDraw.Draw(im)
    def P(x, y):  # metr -> px (y oldinga)
        return (w + x * ppm * 2 / 1, (h - (y + 0) * ppm) * 2)
    for side in (-1, 1):
        poly = [P(side * 0.72, car_half), P(side * 0.35, car_half),
                P(side * 0.15, car_half + length), P(side * 2.4, car_half + length)]
        d.polygon(poly, fill=255)
    im = im.resize((w, h), Image.LANCZOS).filter(ImageFilter.GaussianBlur(7))
    a = np.array(im, float) / 255.0
    yy = np.linspace(0, 1, h)[:, None]           # 0 — uzoq, 1 — mashina oldi
    fade = np.clip((yy * (car_half + length) - 0) / length, 0, 1) ** 0.8
    a = np.clip(a * fade * 0.7, 0, 1)
    out = np.zeros((h, w, 4), np.uint8)
    out[..., 0] = 255; out[..., 1] = 244; out[..., 2] = 200
    out[..., 3] = (a * 255).astype(np.uint8)
    Image.fromarray(out, "RGBA").save(path, "WEBP", quality=88, method=6, alpha_quality=90)

TILTS = [0, 20, 40, 58]          # xarita qiyaligi (MapLibre tilt)
ANGLES = list(range(0, 360, 10))
STATES = {"n": (False, False), "b": (True, False), "nn": (False, True), "nb": (True, True)}

def job(args):
    out, st, tilt, ang = args
    br, ni = STATES[st]
    set_camera(90 - tilt, ang)
    build(br, ni).save(os.path.join(out, f"{st}_{tilt}_{ang}.webp"), "WEBP", quality=88, method=6, alpha_quality=90)
    return 1

if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(out, exist_ok=True)
    if len(sys.argv) > 2 and sys.argv[2] == "preview":
        for st, t, a in [("n", 58, 0), ("n", 58, 40), ("n", 58, 90), ("n", 58, 180), ("b", 40, 220), ("nn", 20, 300), ("n", 0, 30)]:
            job((out, st, t, a))
        beam_image(os.path.join(out, "beam.webp"))
        sys.exit()
    from multiprocessing import Pool
    tasks = [(out, st, t, a) for st in STATES for t in TILTS for a in ANGLES]
    with Pool() as p:
        n = sum(p.map(job, tasks, chunksize=4))
    beam_image(os.path.join(out, "beam.webp"))
    print(n, "rasm")
