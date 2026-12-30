import argparse
import base64
import hashlib
import json
import os
import subprocess
import zipfile
from pathlib import Path
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.serialization.pkcs12 import load_key_and_certificates

ROOT = Path(__file__).resolve().parent
ENGINES = {
    'servo': ('Servo', 30, 'https://servo.org/', 'https://www.mozilla.org/MPL/2.0/'),
    'gecko': ('GeckoView', 30, 'https://mozilla.github.io/geckoview/', 'https://www.mozilla.org/MPL/2.0/'),
    'chromium': ('Chromium · Cefrium', 30, 'https://codeberg.org/cefrium/cef-android', 'https://www.gnu.org/licenses/lgpl-3.0.html'),
    'webkit': ('WPE WebKit', 31, 'https://github.com/Igalia/wpe-android', 'https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html')
}

def encode(data):
    return base64.b64encode(data).decode()

def digest(path):
    with path.open('rb') as f:
        h = hashlib.sha256()
        for b in iter(lambda: f.read(131072), b''):
            h.update(b)
        return encode(h.digest())

def main():
    args = argparse.ArgumentParser()
    args.add_argument('directory', type=Path)
    args.add_argument('ids', nargs='+', choices=list(ENGINES))
    args.add_argument('--previous-index', type=Path)
    args.add_argument('--keystore', type=Path, default=Path.home() / 'Library/Application Support/Vium/signing/engines.p12')
    args.add_argument('--tools',type=Path,default=Path(os.getenv('ANDROID_HOME',''))/'build-tools/37.0.0')
    options = args.parse_args()
    password = os.getenv('VIUM_ENGINE_PASSWORD')
    if not password:
        password = subprocess.check_output(['security','find-generic-password','-s','vium.engine.signing','-a','vium.engine','-w']).strip()
    else:
        password = password.encode()
    key, cert, _ = load_key_and_certificates(options.keystore.read_bytes(), password)
    def signed(obj):
        payload = json.dumps(obj, ensure_ascii=False, separators=(',',':')).encode()
        return json.dumps(dict(payload=encode(payload),
                certificate=encode(cert.public_bytes(serialization.Encoding.DER)),
                signature=encode(key.sign(payload,padding.PKCS1v15(),hashes.SHA256())))).encode()
    if len(set(options.ids)) != len(options.ids):
        raise ValueError('Duplicate engine')
    entries=[]
    if options.previous_index:
        from verify import check_envelope
        prior = check_envelope(options.previous_index.read_bytes(), cert.fingerprint(hashes.SHA256()))
        seen = set()
        for record in prior['engines']:
            name = record['id']
            if name not in ENGINES or name in seen or record['file'] != f"{name}-{int(record['build'])}.zip":
                raise ValueError('Invalid previous entry')
            seen.add(name)
            if name in options.ids:
                continue
            package = options.directory/record['file']
            if package.stat().st_size != record['size'] or digest(package) != record['zipHash']:
                raise ValueError('Previous package mismatch')
            entries.append(record)
    for engine in options.ids:
        name, sdk, source, license_url = ENGINES[engine]
        apk=options.directory/(engine+'.apk')
        signer=subprocess.check_output([options.tools/'apksigner','verify','--print-certs',apk],text=True)
        if cert.fingerprint(hashes.SHA256()).hex() not in signer:
            raise ValueError('Unexpected signing certificate')
        attrs=subprocess.check_output([options.tools/'aapt','dump','badging',apk],text=True).splitlines()[0]
        info=dict(__import__('re').findall(r"(\w+)='([^']*)'",attrs))
        if info['name']!='vium.engine.'+engine:
            raise ValueError('Package name mismatch')
        if engine == 'gecko':
            script = ROOT.parents[1]/'overlay/chrome/browser/engine/android/webview/assets/viumpage/mobile-video.js'
            with zipfile.ZipFile(apk) as package:
                if package.read('assets/viumpage/mobile-video.js') != script.read_bytes():
                    raise ValueError('Rebuild GeckoView with the current mobile video script')
        record=dict(id=engine,version=info['versionName'],build=int(info['versionCode']),
                    api=1,minSdk=sdk,abi='arm64-v8a',name=name,sha256=digest(apk),source=source,license=license_url)
        filename=engine+'-'+str(record['build'])+'.zip'
        path=options.directory/filename
        with zipfile.ZipFile(path,'w',zipfile.ZIP_STORED) as out:
            out.writestr('manifest.json',signed(record))
            out.write(apk,'engine.apk')
            for folder in ['main',engine]:
                for f in (ROOT/'src'/folder).rglob('*'):
                    if f.is_file() and not f.is_symlink() and "__pycache__" not in f.parts and f.suffix != ".pyc":
                        out.write(f,'source/'+str(f.relative_to(ROOT)))
            if engine == 'gecko':
                out.write(script,'source/src/gecko/assets/viumpage/mobile-video.js')
            for filename2 in ['settings.gradle','build.gradle','gradle.properties','distribute.py','verify.py']:
                out.write(ROOT/filename2,'source/'+filename2)
            out.write(ROOT.parents[1]/'LICENSE','source/LICENSE')
            notices=ROOT/'notices'/engine
            if notices.exists():
                for note in notices.rglob('*'):
                    if note.is_file(): out.write(note, 'licenses/'+str(note.relative_to(notices)))
        entries.append(dict(record,file=filename,size=path.stat().st_size,zipHash=digest(path)))
        print(engine,record['version'],path.stat().st_size)
    (options.directory/'index.json').write_bytes(signed(dict(api=1,engines=entries)))

if __name__=='__main__':
    main()
