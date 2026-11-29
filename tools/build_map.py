#!/usr/bin/env python3
"""O'zbekiston oflayn xaritasi: aholi punktlari va trassalar (OpenStreetMap, Overpass).

Natija: app/src/main/assets/uz_map.bin
  "UZM1"
  int32 n_places; n_places * (int32 lat*1e6, int32 lon*1e6, uint8 kind, uint16 radius_m)
     kind: 1=shahar (city), 2=aholi punkti, 3=shaharcha/tuman markazi (town)
  int32 n_road;   n_road * (int32 lat*1e6, int32 lon*1e6)   — trassa nuqtalari (har ~120 m)
  (UZM2 da qo'shimcha) int32 n_poly; har biri: uint16 n, n * (int32 lat*1e6, int32 lon*1e6)
     — turar-joy hududlari (landuse=residential) chegaralari, soddalashtirilgan
Hammasi big-endian.
"""
import json, math, struct, sys, time, urllib.parse, urllib.request

SERVERS = ["https://overpass-api.de/api/interpreter",
           "https://overpass.kumi.systems/api/interpreter",
           "https://maps.mail.ru/osm/tools/overpass/api/interpreter"]

def overpass(q):
    last = None
    for attempt in range(8):
        for s in SERVERS:
            try:
                data = urllib.parse.urlencode({"data": q}).encode()
                req = urllib.request.Request(s, data=data, headers={"User-Agent": "AvtoLauncher-mapbuild/1"})
                with urllib.request.urlopen(req, timeout=900) as r:
                    return json.loads(r.read().decode())
            except Exception as e:
                last = e
                print("xato", s, e, file=sys.stderr)
                time.sleep(30)
    raise last

AREA = 'area["ISO3166-1"="UZ"][admin_level=2]->.uz;'

def radius(tags):
    p = tags.get("place")
    pop = 0
    try:
        pop = int(str(tags.get("population", "0")).replace(" ", "").split(";")[0])
    except Exception:
        pop = 0
    if p == "city":
        return 1, int(min(15000, max(3500, 600 + 7 * math.sqrt(pop)))) if pop else 4000
    if p == "town":
        return 3, int(min(5000, max(1500, 600 + 7 * math.sqrt(pop)))) if pop else 2000
    if p == "village":
        return 2, int(min(1500, max(600, 300 + 6 * math.sqrt(pop)))) if pop else 700
    return 2, 400  # hamlet

def simplify(pts, tol):
    """Douglas-Peucker (metrlarda, taxminiy)."""
    if len(pts) < 4:
        return pts
    lat0 = math.radians(pts[0][0])
    kx = 111320.0 * math.cos(lat0)
    ky = 110540.0
    P = [((p[1]) * kx, (p[0]) * ky) for p in pts]
    keep = [False] * len(P)
    keep[0] = keep[-1] = True
    stack = [(0, len(P) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = P[a]; bx, by = P[b]
        dx, dy = bx - ax, by - ay
        L = math.hypot(dx, dy) or 1e-9
        best, bi = -1, -1
        for i in range(a + 1, b):
            px, py = P[i]
            d = abs(dy * px - dx * py + bx * ay - by * ax) / L
            if d > best:
                best, bi = d, i
        if best > tol:
            keep[bi] = True
            stack.append((a, bi)); stack.append((bi, b))
    return [p for p, k in zip(pts, keep) if k]

def area_m2(pts):
    lat0 = math.radians(pts[0][0])
    kx = 111320.0 * math.cos(lat0); ky = 110540.0
    s = 0.0
    for (la1, lo1), (la2, lo2) in zip(pts, pts[1:] + pts[:1]):
        s += (lo1 * kx) * (la2 * ky) - (lo2 * kx) * (la1 * ky)
    return abs(s) / 2

def residential():
    res = overpass('[out:json][timeout:1500][maxsize:2000000000];' + AREA +
                   '(way(area.uz)[landuse=residential];relation(area.uz)[landuse=residential];);out geom;')["elements"]
    rings = []
    for e in res:
        if e["type"] == "way":
            g = e.get("geometry") or []
            if len(g) >= 4:
                rings.append([(p["lat"], p["lon"]) for p in g])
        else:
            for m in e.get("members", []):
                if m.get("role") == "outer" and m.get("geometry") and len(m["geometry"]) >= 4:
                    rings.append([(p["lat"], p["lon"]) for p in m["geometry"]])
    out = []
    for r in rings:
        if r[0] == r[-1]:
            r = r[:-1]
        if len(r) < 3 or area_m2(r) < 8000:   # 0.8 ga dan kichik bo'laklar kerak emas
            continue
        # Yopiq halqa: eng uzoq nuqtada ikkiga bo'lib soddalashtiramiz
        far = max(range(len(r)), key=lambda i: (r[i][0] - r[0][0]) ** 2 + (r[i][1] - r[0][1]) ** 2)
        if far == 0:
            continue
        s = simplify(r[:far + 1], 15.0)[:-1] + simplify(r[far:] + [r[0]], 15.0)[:-1]
        if len(s) >= 3:
            out.append(s[:65535])
    print("turar-joy hududlari:", len(rings), "->", len(out), "nuqta:", sum(len(x) for x in out))
    return out

def from_pbf(path):
    """Geofabrik O'zbekiston fayli (barqaror, Overpass'ga bog'liq emas)."""
    import osmium

    places, ways, rings = [], [], []

    class H(osmium.SimpleHandler):
        def node(self, n):
            p = n.tags.get("place")
            if p in ("city", "town", "village", "hamlet"):
                places.append({"lat": n.location.lat, "lon": n.location.lon,
                               "tags": {k.k: k.v for k in n.tags}})

        def way(self, w):
            if w.tags.get("highway") in ("motorway", "trunk"):
                try:
                    ways.append({"geometry": [{"lat": nd.lat, "lon": nd.lon} for nd in w.nodes]})
                except Exception:
                    pass

        def area(self, a):
            if a.tags.get("landuse") == "residential":
                for outer in a.outer_rings():
                    try:
                        rings.append([(nd.lat, nd.lon) for nd in outer])
                    except Exception:
                        pass

    H().apply_file(path, locations=True)
    return places, ways, rings

def finish_polys(rings):
    out = []
    for r in rings:
        if len(r) >= 2 and r[0] == r[-1]:
            r = r[:-1]
        if len(r) < 3 or area_m2(r) < 8000:   # 0.8 ga dan kichik bo'laklar kerak emas
            continue
        far = max(range(len(r)), key=lambda i: (r[i][0] - r[0][0]) ** 2 + (r[i][1] - r[0][1]) ** 2)
        if far == 0:
            continue
        s = simplify(r[:far + 1], 15.0)[:-1] + simplify(r[far:] + [r[0]], 15.0)[:-1]
        if len(s) >= 3:
            out.append(s[:65535])
    print("turar-joy hududlari:", len(rings), "->", len(out), "nuqta:", sum(len(x) for x in out))
    return out

def main(out, pbf=None):
    if pbf:
        places, roads, rings = from_pbf(pbf)
        polys = finish_polys(rings)
    else:
        places = overpass('[out:json][timeout:900];' + AREA +
                          'node(area.uz)[place~"^(city|town|village|hamlet)$"];out;')["elements"]
        roads = overpass('[out:json][timeout:900];' + AREA +
                         'way(area.uz)[highway~"^(motorway|trunk)$"];out geom;')["elements"]
        polys = residential()
    print("aholi punktlari:", len(places))
    print("trassa bo'laklari:", len(roads))

    prec = []
    for e in places:
        kind, r = radius(e.get("tags", {}))
        prec.append((int(round(e["lat"] * 1e6)), int(round(e["lon"] * 1e6)), kind, min(r, 65535)))

    pts = set()
    STEP = 120.0
    for w in roads:
        g = w.get("geometry") or []
        for a, b in zip(g, g[1:]):
            la1, lo1, la2, lo2 = a["lat"], a["lon"], b["lat"], b["lon"]
            dy = (la2 - la1) * 111320.0
            dx = (lo2 - lo1) * 111320.0 * math.cos(math.radians(la1))
            n = max(1, int(math.hypot(dx, dy) / STEP))
            for i in range(n + 1):
                t = i / n
                la = la1 + (la2 - la1) * t
                lo = lo1 + (lo2 - lo1) * t
                # ~11 m aniqlikda takrorlarni olib tashlaymiz
                pts.add((int(round(la * 1e4)) * 100, int(round(lo * 1e4)) * 100))
    print("trassa nuqtalari:", len(pts))

    with open(out, "wb") as f:
        f.write(b"UZM2")
        f.write(struct.pack(">i", len(prec)))
        for la, lo, k, r in prec:
            f.write(struct.pack(">iiBH", la, lo, k, r))
        f.write(struct.pack(">i", len(pts)))
        for la, lo in sorted(pts):
            f.write(struct.pack(">ii", la, lo))
        f.write(struct.pack(">i", len(polys)))
        for poly in polys:
            f.write(struct.pack(">H", len(poly)))
            for la, lo in poly:
                f.write(struct.pack(">ii", int(round(la * 1e6)), int(round(lo * 1e6))))
    if len(prec) < 1000 or len(pts) < 1000 or (pbf and len(polys) < 1000):
        raise SystemExit("ma'lumot juda kam — xato bo'lishi mumkin")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/uz_map2.bin",
         sys.argv[2] if len(sys.argv) > 2 else None)
