# Emulyatorda to'liq sinov: papka tanlash, ruxsatlar, yuklash, saralash, Wi-Fi uzib-ulash, vidjet
import subprocess,re,time,os,urllib.request,hashlib,sys
import xml.etree.ElementTree as ET
os.makedirs('shots',exist_ok=True); n=[0]; fails=[]
def sh(c,t=60): return subprocess.run(['adb','shell',c],capture_output=True,text=True,timeout=t).stdout
def shot(name):
    n[0]+=1; open(f'shots/{n[0]:02d}_{name}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout)
def nodes():
    sh('uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
    try: return list(ET.fromstring(x[x.index('<?xml'):]).iter('node'))
    except Exception: return []
def tap(rx,tries=12,must=True):
    for _ in range(tries):
        ns=nodes()
        if any("isn't responding" in e.get('text','') for e in ns): rx0,rx=rx,'^Wait$'
        else: rx0=None
        for e in ns:
            if re.search(rx,e.get('text','')) or re.search(rx,e.get('content-desc','')):
                a=list(map(int,re.findall(r'\d+',e.get('bounds')))); sh(f'input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}'); time.sleep(2); print('tap',rx)
                if rx0: rx=rx0; break
                return True
        if rx0: rx=rx0
        time.sleep(1)
    shot('NOTFOUND'); print('topilmadi',rx,[e.get('text') for e in nodes() if e.get('text')])
    if must: fails.append('tap '+rx)
    return False
def check(name,ok): print('OK  ' if ok else 'FAIL',name,flush=True); ok or fails.append(name)
def info():
    try: return urllib.request.urlopen('http://127.0.0.1:18765/info',timeout=4).read().decode()
    except Exception as e: return None
def wait(want,sec):
    t=time.time()
    while time.time()-t<sec:
        if bool(info())==want: return True
        time.sleep(1)
    return False
def put(path,data):
    r=urllib.request.Request('http://127.0.0.1:18765/upload?path='+urllib.request.quote(path,safe=''),data=data,method='PUT')
    return urllib.request.urlopen(r,timeout=120).read().decode()
def dump():
    import base64,glob
    f=sorted(glob.glob('shots/*.png'))
    subprocess.run(['montage','-label','%f']+f+['-resize','250x','-tile','7x','-geometry','+4+4','-quality','72','sheet.jpg'])
    b=base64.b64encode(open('sheet.jpg','rb').read()).decode()
    for k in range(0,len(b),3000): print('B64:'+b[k:k+3000])
import atexit; atexit.register(dump)
P='uz.mr.wifiyuklash'
subprocess.run(['adb','install','-r','WiFiYuklash.apk'],check=True)
subprocess.run(['adb','forward','tcp:18765','tcp:8765'])
sh('settings put global hide_error_dialogs 1'); time.sleep(25)
sh('mkdir -p /sdcard/Kompyuter'); sh('settings put secure location_mode 3')
sh(f'pm grant {P} android.permission.POST_NOTIFICATIONS')
sh(f'am start -n {P}/.MainActivity'); time.sleep(5); shot('ochildi')
# 1) papka tanlanmagan: ilova o'zi yaratadi
tap("O'CHIQ"); tap('(?i)keyinroq'); shot('yoqildi1')
check('papkasiz yoqildi', wait(True,15)); print(info(), put('Bir.mp3',b'1'), put('Bir.mp3',b'2'), put('Jild/a.txt',b'3'))
ls=sh('cd "/sdcard/Download/WiFi Yuklash" && find . -type f | sort'); print(ls)
check("o'zi papka yaratdi", sorted(ls.split())==sorted('./Jild/a.txt ./mp3/Bir (1).mp3 ./mp3/Bir.mp3'.split()))
pg=urllib.request.urlopen('http://127.0.0.1:18765/').read().decode(); check('sahifa', pg==open('app/src/main/assets/index.html').read())
# sekin yuklash paytida ekran
import threading,socket
def slow():
    s=socket.create_connection(('127.0.0.1',18765)); s.sendall(b'PUT /upload?left=7&path=Katta%20klip.mp4 HTTP/1.1\r\nContent-Length: 40000000\r\n\r\n')
    for i in range(40): s.sendall(bytes(1000000)); time.sleep(.4)
    print('slow',s.recv(100))
th=threading.Thread(target=slow); th.start(); time.sleep(6); shot('jarayon'); check('foiz korinadi', any(re.fullmatch(r'.*navbatda 7 ta',e.get('text','')) for e in nodes())); th.join()
# 2) papka tanlash
sh('input swipe 500 1700 500 500'); time.sleep(1); shot('pastki0'); tap('Papkani tanlash'); time.sleep(3); shot('picker')
if not tap('^Kompyuter$',4,False):
    tap('Show roots',3,False); shot('roots'); tap('sdk_|Android SDK|AOSP',3,False); time.sleep(1); tap('^Kompyuter$')
tap('USE THIS FOLDER'); tap('^ALLOW$|^Allow$'); time.sleep(2); shot('ruxsat1')
tap('Ruxsat kerak'); tap('(?i)davom etish'); shot('ruxsat2'); tap('(?i)while using'); tap('(?i)davom etish'); shot('ruxsat3'); tap('(?i)allow all the time')
sh('input keyevent 4'); time.sleep(2); shot('batareya'); tap('^(?i:allow)$',5,False); time.sleep(4); shot('yoqiq')
check('server yoqildi', wait(True,15)); print(info())
big=os.urandom(60_000_000)
for f,d in [('Dastur.apk',b'a'*5000),('Qoshiq.MP3',b'b'*5000),('Klip.mp4',big),('Klip.mp4',b'c'*10),('rasm.JPEG',b'd'),('nomsiz',b'e'),('ruscha файл.txt',b'f'),('Papka/ich/x.pdf',b'g')]:
    try: print(put(f,d))
    except Exception as e: fails.append('put '+f+' '+str(e))
ls=sh('cd /sdcard/Kompyuter; find . -type f | sort'); print(ls)
want=['./Papka/ich/x.pdf','./apk/Dastur.apk','./boshqa/nomsiz','./jpg/rasm.JPEG','./mp3/Qoshiq.MP3','./mp4/Klip (1).mp4','./mp4/Klip.mp4','./txt/ruscha файл.txt']
check('saralash', sorted(ls.split('\n')[:-1])==sorted(want))
check('60MB butun', hashlib.md5(big).hexdigest() in sh('md5sum /sdcard/Kompyuter/mp4/Klip.mp4'))
shot('fayllardan_keyin'); print(sh(f'run-as {P} cat shared_prefs/wy.xml'))
sh('input keyevent 3')
sh('svc wifi disable'); check("Wi-Fi uzildi -> o'chdi", wait(False,40)); 
sh('svc wifi enable'); check('Wi-Fi ulandi -> ozi yoqildi', wait(True,90))
# vidjet
sh(f'am start -n {P}/.MainActivity'); time.sleep(3); sh('input swipe 500 1500 500 400'); time.sleep(1); shot('pastki'); tap("Vidjetni bosh"); shot('pin'); tap('(?i)add to home|add auto|^add$'); sh('input keyevent 3'); time.sleep(3); shot('vidjet')
if tap('^Yoqiq$',5):
    check("vidjet o'chirdi", wait(False,10)); shot('vidjet_ochiq')
    sh('svc wifi disable; sleep 2; svc wifi enable'); 
    tap('^Kutmoqda$',5); check('vidjet yoqdi', wait(True,15)); shot('vidjet_yoqiq')
# foydalanuvchi o'chirsa, o'sha Wi-Fi'da o'zi yoqilmasin
sh('cmd statusbar expand-notifications'); time.sleep(2); shot('bildirishnoma'); sh('cmd statusbar collapse')
# qayta yuklash
subprocess.run(['adb','reboot']); time.sleep(20); subprocess.run(['adb','wait-for-device'],timeout=200)
for _ in range(90):
    if sh('getprop sys.boot_completed').strip()=='1': break
    time.sleep(2)
subprocess.run(['adb','forward','tcp:18765','tcp:8765'])
check('telefon qayta yondi -> ozi yoqildi', wait(True,150)); shot('reboot')
open('shots/log.txt','w').write(subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout[-400000:])
print('XATOLAR:',fails); sys.exit(1 if fails else 0)
