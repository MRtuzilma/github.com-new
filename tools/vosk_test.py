import json, subprocess, sys, wave, asyncio, os
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
m = Model("vosk-model-small-uz-0.22")
G = json.load(open("tools/grammar.json"))
tests = json.load(open("tools/tests.json"))
async def tts(text, voice, out):
    import edge_tts
    await edge_tts.Communicate(text, voice).save("t.mp3")
    subprocess.run(["ffmpeg","-loglevel","error","-y","-i","t.mp3","-ac","1","-ar","16000",out],check=True)
def rec(path, grammar):
    wf = wave.open(path)
    r = KaldiRecognizer(m, 16000, json.dumps(grammar)) if grammar else KaldiRecognizer(m, 16000)
    while True:
        d = wf.readframes(4000)
        if not d: break
        r.AcceptWaveform(d)
    return json.loads(r.FinalResult())["text"]
for voice in ["uz-UZ-SardorNeural", "uz-UZ-MadinaNeural"]:
    print("=====", voice)
    for t in tests:
        asyncio.run(tts(t, voice, "t.wav"))
        print(f"{t!r:45} | grammar: {rec('t.wav', G)!r:40} | erkin: {rec('t.wav', None)!r}")
