"""Madina sinovi: turli ovoz, tezlik va mashina shovqini bilan buyruqlarni aytib, Vosk nima eshitishini yozadi."""
import asyncio, json, subprocess, wave, sys
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
m = Model("vosk-model-small-uz-0.22")

CASES = [
 ("Chevrolet", "WAKE"), ("Ayim Chevrolet", "WAKE"), ("Shevrolet", "WAKE"), ("Ayim Shevrolet", "WAKE"),
 ("Chevrolet, qo'shiqni o'tkaz", "NEXT"), ("Ayim Chevrolet, ob-havoni ayt", "WEATHER"), ("Shevrole", "WAKE"),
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
json.dump(out, open("vosk_wake.json", "w"), ensure_ascii=False, indent=0)
