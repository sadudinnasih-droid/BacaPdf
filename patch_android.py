# Menambahkan izin kamera ke AndroidManifest.xml setelah folder android/ dibuat oleh Capacitor.
# Dijalankan otomatis oleh GitHub Actions (build-apk.yml).
import sys

path = 'android/app/src/main/AndroidManifest.xml'
with open(path, encoding='utf-8') as f:
    s = f.read()

if 'android.permission.CAMERA' in s:
    print('Izin kamera sudah ada.')
    sys.exit(0)

block = (
    '    <uses-permission android:name="android.permission.CAMERA" />\n'
    '    <uses-feature android:name="android.hardware.camera" android:required="false" />\n\n'
    '    <application'
)
if s.count('<application') != 1:
    sys.exit('Tag <application> tidak ditemukan tepat satu kali di AndroidManifest.xml')

s = s.replace('<application', block, 1)
with open(path, 'w', encoding='utf-8') as f:
    f.write(s)
print('Izin kamera berhasil ditambahkan.')
