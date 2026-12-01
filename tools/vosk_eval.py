"""Madina sinovi: turli ovoz, tezlik va mashina shovqini bilan buyruqlarni aytib, Vosk nima eshitishini yozadi."""
import asyncio, json, subprocess, wave, sys
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
m = Model("vosk-model-small-uz-0.22")

CASES = [
 ("Madina", "WAKE"),
 ("Madina, qo'shiqni o'tkaz", "NEXT"), ("Madina, keyingi qo'shiq", "NEXT"), ("Madina, keyingi qo'shiqni qo'y", "NEXT"),
 ("Madina, qo'shiqni keyingisiga o'tkaz", "NEXT"), ("Madina, o'tkazib yubor", "NEXT"), ("Madina, keyingisi", "NEXT"),
 ("Madina, oldingi qo'shiq", "PREV"), ("Madina, qo'shiqni qaytar", "PREV"), ("Madina, oldingi qo'shiqni qo'y", "PREV"),
 ("Madina, qo'shiqni to'xtat", "PAUSE"), ("Madina, musiqani to'xtat", "PAUSE"), ("Madina, pauza qil", "PAUSE"), ("Madina, qo'shiqni o'chir", "PAUSE"),
 ("Madina, davom et", "PLAY"), ("Madina, qo'shiqni qo'y", "PLAY"), ("Madina, musiqani yoq", "PLAY"),
 ("Madina, YouTubeni kattalashtir", "YT_BIG"), ("Madina, YouTube ekranini kattalashtir", "YT_BIG"), ("Madina, videoni kattalashtir", "YT_BIG"),
 ("Madina, YouTubeni kichraytir", "YT_SMALL"), ("Madina, videoni kichraytir", "YT_SMALL"),
 ("Madina, Yandeks ekranni kattalashtir", "NAV_BIG"), ("Madina, navigatorni kattalashtir", "NAV_BIG"), ("Madina, Yandeks ekranni kichraytir", "NAV_SMALL"),
 ("Madina, qo'shiq qidir", "YT_SEARCH"), ("Madina, YouTubedan qidir", "YT_SEARCH"), ("Madina, qidiruv", "YT_SEARCH"),
 ("Madina, xorazmcha qo'shiqlar qidir", "YT_SEARCH"), ("Madina, YouTubedan o'zbekcha qo'shiqlar qidir", "YT_SEARCH"), ("Madina, qo'shiq top", "YT_SEARCH"),
 ("Madina, ovozni balandlat", "VOL_UP"), ("Madina, ovozni ko'tar", "VOL_UP"), ("Madina, zvukni balandlat", "VOL_UP"), ("Madina, ovozni pasaytir", "VOL_DOWN"),
 ("Madina, ovozni o'chir", "MUTE"), ("Madina, ovozni ellik foiz qil", "VOL_SET"),
 ("Madina, ob-havoni ayt", "WEATHER"), ("Madina, havo qanday", "WEATHER"), ("Madina, tezlikni ayt", "SPEED_SAY"), ("Madina, soat necha", "TIME_SAY"),
 ("Madina, bugun qancha yurdik", "TRIP_SAY"), ("Madina, bugun nechanchi sana", "DATE_SAY"),
 ("Madina, Telegramni och", "TELEGRAM"), ("Madina, Yandeks musiqani och", "MUSIC"), ("Madina, antiradarni och", "RADAR"),
 ("Madina, uyga yo'l", "ROUTE_HOME"), ("Madina, ishga yo'l", "ROUTE_WORK"), ("Madina, menyuni och", "APPS"),
 ("Madina, batareyka foizini ko'rsat", "SHOW_BATTERY"), ("Madina, soatni ko'rsat", "CLOCK"), ("Madina, ekranni o'chir", "SCREEN_OFF"),
 ("Madina, Bluetoothga ulan", "BLUETOOTH"), ("Madina, vayfayga ulan", "WIFI"), ("Madina, yorqinlikni oshir", "BRIGHT_UP"),
 ("Madina, jim bo'l", "SLEEP"), ("Madina, rahmat", "THANKS"),
 ("Madina, qo'shiqni almashtir", "NEXT"), ("Madina, bu qo'shiq yoqmadi", "NEXT"), ("Madina, boshqa qo'shiq qo'y", "NEXT"),
 ("Madina, keyingisiga o't", "NEXT"), ("Madina, o'zbekcha qo'shiq qo'y", "YT_SEARCH"), ("Madina, xorazmcha qo'shiqlar qo'y", "YT_SEARCH"),
 ("Madina, musiqa qo'y", "PLAY"), ("Madina, to'xta", "PAUSE"), ("Madina, ovozni ko'paytir", "VOL_UP"), ("Madina, balandroq", "VOL_UP"),
 ("Madina, pastroq", "VOL_DOWN"), ("Madina, ovozni kamaytir", "VOL_DOWN"), ("Madina, yana", "REPEAT"),
 ("Madina, xaritani och", "NAV_BACK"), ("Madina, navigatorni och", "NAV_BACK"), ("Madina, uyga olib bor", "ROUTE_HOME"),
 ("Madina, ekranni kattaroq qil", "YT_BIG"), ("Madina, havo qanaqa", "WEATHER"), ("Madina, soat nechchi bo'ldi", "TIME_SAY"),
 ("Madina, telegram", "TELEGRAM"), ("Madina, ekranni blokla", "SCREEN_OFF"), ("Madina, yorqinlikni pasaytir", "BRIGHT_DOWN"),
 ("Madina, o'n soniya oldinga", "SEEK_FWD"), ("Madina, qo'shiqni boshidan qo'y", "RESTART"), ("Madina, moy almashtirishga qancha qoldi", "OIL_SAY"),
]
VOICES = ["uz-UZ-SardorNeural", "uz-UZ-MadinaNeural"]
VARIANTS = [("+0%", None), ("+12%", "car")]  # oddiy va tezroq + mashina shovqini

async def tts(text, voice, rate):
    import edge_tts
    await edge_tts.Communicate(text, voice, rate=rate).save("t.mp3")

def decode(path):
    wf = wave.open(path)
    r = KaldiRecognizer(m, 16000)
    r.SetMaxAlternatives(4)
    while True:
        d = wf.readframes(4000)
        if not d: break
        r.AcceptWaveform(d)
    res = json.loads(r.FinalResult())
    return [a["text"] for a in res.get("alternatives", [])] or [res.get("text", "")]

out = []
for voice in VOICES:
    for rate, noise in VARIANTS:
        for text, exp in CASES:
            for attempt in range(3):
                try:
                    asyncio.run(tts(text, voice, rate)); break
                except Exception:
                    pass
            if noise:
                # Mashina ichidagi past chastotali shovqin (yo'l, motor) — signal/shovqin ~12 dB
                subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", "t.mp3",
                    "-f", "lavfi", "-i", "anoisesrc=color=brown:amplitude=0.08",
                    "-filter_complex", "[0:a]aresample=16000,pan=mono|c0=c0[a];[1:a]aresample=16000,lowpass=f=900[n];[a][n]amix=inputs=2:duration=first:weights=1 0.6",
                    "-ac", "1", "-ar", "16000", "t.wav"], check=True)
            else:
                subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", "t.mp3", "-ac", "1", "-ar", "16000", "t.wav"], check=True)
            alts = decode("t.wav")
            out.append({"voice": voice[6:-6], "v": rate + (" shovqin" if noise else ""), "said": text, "exp": exp, "alts": alts})
            print(voice[6:-6], rate, noise or "", "|", text, "=>", alts[:2], flush=True)
json.dump(out, open("vosk_eval.json", "w"), ensure_ascii=False, indent=0)
