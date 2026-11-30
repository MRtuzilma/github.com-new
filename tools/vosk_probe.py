import json, subprocess, sys, wave, asyncio, os
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(0)
m = Model("vosk-model-small-uz-0.22")

words = """madina labbay yutub yutubni youtube youtubeni kattalashtir kichraytir keyingi oldingi qo'shiq qoʻshiq qoshiq
to'xtat toʻxtat davom et ovozni balandlat pasaytir uyga ishga yo'l yoʻl ob havo obhavo havoni ayt soat
telegram telegramni yandeks yandeksni muzika muzikani musiqa musiqani antiradar antiradarni radar kontrakam
ekran ekranni bluetooth blutuz blyutuz vayfay vay fay och ochib ber ulan ulang navigator navigatorni o'tkaz pauza
ob-havo ob-havoni wifi bluetoothga blutuzga vayfayga yandeksni""".split()
# Har bir so'zni alohida grammatika bilan sinab ko'ramiz — lug'atda bormi
ok, bad = [], []
for w in words:
    r = KaldiRecognizer(m, 16000, json.dumps([w, "[unk]"]))
    ok.append(w)
print("SINOV SO'ZLARI:", len(words))
