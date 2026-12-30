import hashlib
import os
import platform
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parent
PIN = '42de8086c8535c89711dd0b8fd8dab725ffc03f5'
VERSION = '2.55.2.4'
ARCHIVES = {
    '': '07b12540aa5c95efd686d8194fd0932c88fc81d8c628eb5e2d618e786f6c047e',
    '-runtime': '8b9a420609cc00f4cd7cc2a6581e57c480d3124d04730ca4dc158588842a5328'
}


def checkout(folder, tools):
    folder.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=folder) as tmp:
        tmp = Path(tmp)
        archive = tmp / 'wpe.tar.gz'
        with archive.open('wb') as output:
            subprocess.run(['gh', 'api', f'repos/Igalia/wpe-android/tarball/{PIN}'], stdout=output, check=True)
        source = tmp / 'source'
        source.mkdir()
        subprocess.run(['tar','-xzf',archive,'--strip-components','1','-C',source],check=True)
        packages = source / 'build'
        packages.mkdir(exist_ok=True)
        for key, digest in ARCHIVES.items():
            target = packages / f'wpewebkit-android-arm64-{VERSION}{key}.tar.xz'
            with urlopen(f'https://wpewebkit.org/android/bootstrap/{VERSION}/{target.name}', timeout=100) as response:
                with target.open('wb') as output:
                    shutil.copyfileobj(response,output)
            with target.open('rb') as stream:
                checksum = hashlib.sha256()
                for chunk in iter(lambda: stream.read(1048576),b''):
                    checksum.update(chunk)
                if checksum.hexdigest() != digest:
                    raise ValueError(f'Incorrect checksum for {target.name}')
        (tmp / 'readelf').symlink_to(tools / 'llvm-readelf')
        env = dict(os.environ,PATH=str(tmp)+os.pathsep+os.environ['PATH'])
        subprocess.run([sys.executable,'tools/scripts/bootstrap.py','--arch','arm64'],cwd=source,env=env,check=True)
        target = folder / 'wpeview/src/main'
        target.parent.mkdir(exist_ok=True,parents=True)
        (source / 'wpeview/src/main').rename(target)
        (folder / 'revision').write_text(PIN)


def javascript_settings(main):
    hooks = [
        ('java/org/wpewebkit/wpeview/WebSettings.java','    public boolean getDisableWebSecurity()',"""
    public void setJavaScriptEnabled(boolean enabled) {
        if (settings != null) settings.setJavaScriptEnabled(enabled);
    }
"""),
        ('java/org/wpewebkit/wpe/WebKitSettings.java','    public void setDisableWebSecurity(', """
    private native void nativeSetJavaScriptEnabled(long nativePtr, boolean enabled);
    public void setJavaScriptEnabled(boolean enabled) { nativeSetJavaScriptEnabled(mNativePtr, enabled); }
"""),
        ('cpp/capi/WebKitSettings.cpp','            JNI::NativeMethod<jboolean(jlong)>("nativeGetDisableWebSecurity"',"""
            JNI::NativeMethod<void(jlong, jboolean)>("nativeSetJavaScriptEnabled", nativeSetJavaScriptEnabled),
"""),
        ('cpp/capi/WebKitSettings.cpp','    DEFINE_BOOL_SETTER_GETTER(DisableWebSecurity,',"""
    DEFINE_BOOL_SETTER_GETTER(JavaScriptEnabled, enable_javascript)
""")
    ]
    for name, marker, addition in hooks:
        path = main / name
        text = path.read_text()
        if addition.strip() in text:
            continue
        if text.count(marker) != 1:
            raise ValueError(f'Unexpected WebKit settings in {name}')
        path.write_text(text.replace(marker,addition+marker))


def prepare(folder, tools):
    main = folder / 'wpeview/src/main'
    abi = 'arm64-v8a'
    imported = main / 'cpp/imported'
    include = imported / 'include'
    libs = imported / 'lib' / abi
    shutil.copy2(libs / 'libopenxr_loader.so',main / 'jniLibs' / abi)
    javascript_settings(main)
    if 'nativeListSites' not in (main / 'cpp/capi/WebKitWebsiteDataManager.cpp').read_text():
        subprocess.run(['patch','-p1','-i',str(ROOT/'sites.patch')],cwd=main,check=True)
    page = main / 'java/org/wpewebkit/wpeview/WebPage.java'
    text = page.read_text()
    field = 'private boolean cameraMuted;'
    trigger = 'boolean inBackground = !WPEActivityObserver.isInForeground();'
    if 'setEmbeddedVisible(' not in text:
        if text.count(field) != 1 or text.count(trigger) != 1:
            raise ValueError('Unexpected WebPage implementation')
        page.write_text(text.replace(field,field+"""
    private boolean embeddedVisible;
    public void setEmbeddedVisible(boolean value) {
        embeddedVisible = value;
        applyCaptureWishes();
    }""").replace(trigger,'boolean inBackground = !embeddedVisible && !WPEActivityObserver.isInForeground();'))
    if 'g_tls_file_database_new' not in (main / 'cpp/Service/EntryPoint.cpp').read_text():
        subprocess.run(['patch','-p1','-i',str(ROOT/'trust.patch')],cwd=main,check=True)
    if 'setFormListener(' not in page.read_text():
        subprocess.run(['patch','-p1','-i',str(ROOT/'forms.patch')],cwd=main,check=True)
    if 'setNetworkProxy(' not in (page.parent / 'WebView.java').read_text():
        subprocess.run(['patch','-p1','-i',str(ROOT/'proxy.patch')],cwd=main,check=True)
    if 'fallback.postDelayed' not in (page.parent / 'AndroidLocationSource.java').read_text():
        subprocess.run(['patch','-p1','-i',str(ROOT/'location.patch')],cwd=main,check=True)
    subprocess.run([tools / 'aarch64-linux-android31-clang', '-shared', '-fPIC', '-O2', '-Wl,-z,defs',
                    '-Wl,-z,max-page-size=16384', '-Wl,-soname,libgstviumcamera.so',
                    '-I', include / 'gstreamer-1.0', '-I', include / 'glib-2.0', '-I', libs / 'glib-2.0/include',
                    ROOT / 'camera.c', '-L', libs, '-lgstreamer-1.0', '-lgobject-2.0', '-lglib-2.0',
                    '-lcamera2ndk', '-llog', '-o', main / 'assets/gstreamer-1.0' / abi / 'libgstviumcamera.so'],check=True)


if __name__ == '__main__':
    folder = Path(os.getenv('VIUM_WPE_SRC', ROOT.parents[1] / 'build/wpe')).resolve()
    host = 'darwin-x86_64' if platform.system() == 'Darwin' else 'linux-x86_64'
    tools = Path(os.environ['ANDROID_HOME']) / 'ndk/28.2.13676358/toolchains/llvm/prebuilt' / host / 'bin'
    if 'VIUM_WPE_SRC' not in os.environ:
        if not (folder / 'revision').exists():
            checkout(folder,tools)
        elif (folder / 'revision').read_text() != PIN:
            raise ValueError('WPE checkout is stale')
    prepare(folder,tools)
