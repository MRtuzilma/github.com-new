#!/usr/bin/env python3
"""Avto Launcher ovoz yozuvlari: bitta ovoz (Madina, o'zbekcha ayol ovozi) bilan barcha gaplar.

Natija: app/src/main/assets/voice/index.json + vNNN.ogg
index.json kalitlari ObHavoOvoz.Ovoz.key() bilan aynan bir xil qoida bo'yicha.
"""
import asyncio, json, os, subprocess, sys, tempfile

VOICE = os.environ.get("VOICE", "uz-UZ-MadinaNeural")
OUT = "app/src/main/assets/voice"

ones = ["nol", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz"]
tens = ["", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson"]

def num(n):
    if n < 0:
        return "minus " + num(-n)
    if n < 10:
        return ones[n]
    t, o = tens[n // 10], n % 10
    return t if o == 0 else t + " " + ones[o]

PHRASES = ["Xayrli tong.", "Xayrli kun.", "Xayrli kech.", "Xayrli tun.", "Oq yo'l!"]
# "Madina" ovozli yordamchisi javoblari
# Sonlar (bo'laklab aytiladi: "ming", "ikki yuz", "qirq besh"), tartib sonlar, oylar
PHRASES += [num(n) for n in range(0, 100)]
PHRASES += ["yuz"] + [ones[k] + " yuz" for k in range(2, 10)] + ["ming", "minus"]
def ordinal(d):
    w = num(d)
    return w + ("nchi" if w[-1] in "aeiou" else "inchi")
PHRASES += [ordinal(d) for d in range(1, 32)]
PHRASES += ["yanvar", "fevral", "mart", "aprel", "may", "iyun", "iyul", "avgust", "sentabr", "oktabr", "noyabr", "dekabr"]
PHRASES += ["Hozirgi tezlik", "kilometr soat.", "Chegara", "Bugun", "kilometr yurdik.", "Umumiy probeg", "kilometr.",
            "Moy almashtirishga", "kilometr qoldi.", "Moy almashtirish vaqti o'tgan!", "Servis daftarchasi to'ldirilmagan.",
            "Soat", "Arzimaydi!", "Xo'p, o'n daqiqa jim turaman.", "Topilmadi."]
# Tezlik cheklovi o'zgarganda va maktab/bog'cha oldidan ogohlantirish
PHRASES += ["Tezlik cheklovi", "Oldinda maktab bor. Ehtiyot bo'ling!", "Oldinda bog'cha bor. Ehtiyot bo'ling!"]
PHRASES += ["Labbay.", "Eshityapman.", "Sizni eshityapman.", "Tushunmadim.", "Xo'p.", "Nimani qidiray?", "Iltimos, takrorlang."]
PHRASES += ["Havo " + num(t) + " daraja." for t in range(-40, 51)]
PHRASES += [
    # Nuqta bilan — "Sovuq" dan keyin aniq to'xtam bo'lsin (kalit baribir vergulli matnga mos keladi)
    "Juda sovuq. Qalin kiyinishni unutmang.",
    "Sovuq. Issiq kiyinishni unutmang.",
    "Salqin. Ustingizga kurtka oling.",
    "Issiq. Ko'proq suv iching.",
    "Qor yog'ish ehtimoli bor. Yo'lda ehtiyot bo'ling.",
    "Momaqaldiroq bo'lish ehtimoli bor. Ehtiyot bo'ling.",
    "Yomg'ir yog'ish ehtimoli bor. Soyabon olishni unutmang.",
    "Tuman tushgan. Yo'lda ehtiyot bo'ling.",
    "Kuchli shamol esmoqda.",
]

def key(s):
    s = s.lower()
    for a in "‘’ʻʼ`":
        s = s.replace(a, "'")
    out, space = [], False
    for c in s:
        if c.isalnum() or c in "'-":
            if space and out:
                out.append(" ")
            out.append(c)
            space = False
        else:
            space = True
    return "".join(out)

def speakable(s):
    # O'zbek lotin yozuvi: o' / g' uchun to'g'ri belgi — ovoz yaxshiroq o'qiydi
    return s.replace("o'", "oʻ").replace("g'", "gʻ").replace("O'", "Oʻ").replace("G'", "Gʻ")

_seen = set()
PHRASES = [x for x in PHRASES if not (key(x) in _seen or _seen.add(key(x)))]

async def main():
    import edge_tts
    os.makedirs(OUT, exist_ok=True)
    for f in os.listdir(OUT):
        os.remove(os.path.join(OUT, f))
    index = {}
    tmp = tempfile.mkdtemp()
    for i, p in enumerate(PHRASES, 1):
        name = "v%03d.ogg" % i
        mp3 = os.path.join(tmp, "a.mp3")
        for attempt in range(5):
            try:
                await edge_tts.Communicate(speakable(p), VOICE, rate="-8%").save(mp3)
                break
            except Exception as e:
                print("qayta:", p, e, file=sys.stderr)
                await asyncio.sleep(3)
        else:
            raise SystemExit("ovoz yaratilmadi: " + p)
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", mp3, "-ac", "1", "-ar", "24000",
                        "-c:a", "libvorbis", "-q:a", "4", os.path.join(OUT, name)], check=True)
        index[key(p)] = name
        print(name, p)
    json.dump(index, open(os.path.join(OUT, "index.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    print(len(index), "ta gap")

asyncio.run(main())
