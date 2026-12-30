import argparse
import base64
import hashlib
import json
import re
import struct
import subprocess
import tempfile
import zipfile
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import padding

from distribute import ENGINES, ROOT, digest


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_alignment(apk):
    libraries = 0
    with zipfile.ZipFile(apk) as package:
        for member in package.infolist():
            if not member.filename.endswith('.so'):
                continue
            name = member.filename
            with package.open(member) as stream:
                header = stream.read(64)
                require(len(header) == 64 and header[:6] == b'\x7fELF\x02\x01', f'Invalid 64-bit ELF {name}')
                require(struct.unpack_from('<H', header, 18)[0] == 183, f'Unexpected architecture {name}')
                offset = struct.unpack_from('<Q', header, 32)[0]
                size, count = struct.unpack_from('<HH', header, 54)
                require(56 <= size <= 256 and 0 < count <= 4096 and offset + count * size <= member.file_size,
                        f'Invalid program headers {name}')
                stream.seek(offset)
                segments = 0
                for _ in range(count):
                    kind, _, position, address, _, _, _, align = struct.unpack('<IIQQQQQQ',stream.read(size)[:56])
                    if kind != 1:
                        continue
                    require(align >= 16384 and align & (align - 1) == 0 and (address - position) % 16384 == 0,
                            f'Incompatible 16 KB ELF segment {name}')
                    segments += 1
                require(segments, f'No loadable segments {name}')
            libraries += 1
    require(libraries, 'No native libraries')
    return libraries


def check_envelope(raw, fingerprint):
    envelope = json.loads(raw)
    certificate = x509.load_der_x509_certificate(base64.b64decode(envelope['certificate'], validate=True))
    require(certificate.fingerprint(hashes.SHA256()) == fingerprint, 'Untrusted certificate')
    data = base64.b64decode(envelope['payload'], validate=True)
    certificate.public_key().verify(base64.b64decode(envelope['signature'], validate=True), data,
                                    padding.PKCS1v15(), hashes.SHA256())
    obj = json.loads(data)
    require(obj['api'] == 1, 'Unsupported protocol')
    return obj


def check(directory, tools):
    registry = next((ROOT.parents[1]/'overlay/chrome/browser/engine/android').rglob('EngineRegistry.java'))
    fingerprint = base64.b64decode(re.search(r'CERTIFICATE = "([^"]+)"', registry.read_text())[1])
    catalog = check_envelope((directory/'index.json').read_bytes(), fingerprint)['engines']
    seen = set()
    require(0 < len(catalog) <= len(ENGINES), 'Unexpected catalog size')
    for entry in catalog:
        engine = entry['id']
        require(engine in ENGINES and engine not in seen, 'Unknown or duplicate engine')
        seen.add(engine)
        require(entry['file'] == f"{engine}-{int(entry['build'])}.zip", 'Unexpected filename')
        path = directory/entry['file']
        require(0 < path.stat().st_size == entry['size'] <= 384*1024*1024, 'Invalid ZIP size')
        require(digest(path) == entry['zipHash'], 'ZIP digest mismatch')
        with zipfile.ZipFile(path) as z, tempfile.TemporaryDirectory() as tmp:
            names = z.namelist()
            require(len(names) == len(set(names)) <= 256, 'Unexpected ZIP entries')
            require(all(not Path(n).is_absolute() and '..' not in Path(n).parts and
                        (n in ('manifest.json','engine.apk') or n.startswith(('source/','licenses/')))
                        for n in names), 'Unexpected archive path')
            manifest = check_envelope(z.read('manifest.json'), fingerprint)
            require(manifest == {k:v for k,v in entry.items() if k not in ('file','size','zipHash')},
                    'Catalog and package disagree')
            require(0 < z.getinfo('engine.apk').file_size <= 384*1024*1024, 'Invalid APK size')
            apk = Path(z.extract('engine.apk', tmp))
            if engine not in ('webkit','servo') or entry['build'] >= {'webkit':7,'servo':8}[engine]:
                print(engine,check_alignment(apk),'aligned libraries')
            require(digest(apk) == manifest['sha256'], 'APK digest mismatch')
            cert = subprocess.check_output([tools/'apksigner','verify','--print-certs',apk],text=True)
            require(fingerprint.hex() in cert, 'Unexpected APK signer')
            info = subprocess.check_output([tools/'aapt','dump','badging',apk],text=True)
            package = dict(re.findall(r"(\w+)='([^']*)'",info.splitlines()[0]))
            require(package['name'] == 'vium.engine.'+engine and int(package['versionCode']) == entry['build']
                    and package['versionName'] == entry['version'], 'Unexpected APK metadata')
            require("native-code: 'arm64-v8a'" in info and "application-debuggable" not in info, 'Invalid ABI or build type')
            require(f"sdkVersion:'{entry['minSdk']}'" in info, 'Unexpected minimum SDK')
            require('licenses/SOURCE.md' in names and 'source/LICENSE' in names, 'Missing notices')
            print(entry['file'], hashlib.sha256(path.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path)
    parser.add_argument('--tools', type=Path, required=True)
    options = parser.parse_args()
    check(options.directory,options.tools)
