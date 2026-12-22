# .NET Framework 4.8 kutubxonalariga qarab yig'ish (Windows'da yo'q usullar ishlatilmasligi uchun)
A=/usr/lib/mono/4.8-api
mcs -target:winexe -codepage:utf8 -optimize+ -nostdlib -r:$A/mscorlib.dll -r:$A/System.dll -r:$A/System.Core.dll -r:$A/System.Drawing.dll -r:$A/System.Windows.Forms.dll -win32icon:app.ico -out:WiFiYuklash.exe WiFiYuklash.cs
