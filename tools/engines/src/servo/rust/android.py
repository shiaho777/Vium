import hashlib
import media
import os
import json
import shutil
import platform
import subprocess
import sys
from pathlib import Path


def patch_fonts(metadata, target):
    info, = (p for p in metadata['packages'] if p['name'] == 'servo-fonts' and p['version'] == '0.9.0')
    shutil.copytree(Path(info['manifest_path']).parent, target, dirs_exist_ok=True)
    source = target / 'platform/freetype/android/font_list.rs'
    code = source.read_text()
    edits = [
        ('struct Font {', 'struct Font {\n    index: u16,'),
        ('filename: item.1.into(),', 'filename: item.1.into(),\n                    index: 0,'),
        ('filename: f.clone(),', 'filename: f.clone(),\n                    index: 0,'),
        ('out.push(Font {', '''out.push(Font {
                index: Self::find_attrib("index", attrs).and_then(|s| s.parse().ok()).unwrap_or(0),'''),
        ('face_index: 0,', 'face_index: font.index,'),
        ('''let name = if let Some(name) = Self::find_attrib("name", attrs) {
            name
        } else {
            return;
        };''', '''let name = match Self::find_attrib("name", attrs) {
            Some(name) => name,
            None => match Self::find_attrib("lang", attrs).as_deref() {
                Some("zh-Hans" | "zh-CN" | "zh") => "Noto Sans CJK SC".into(),
                Some("zh-Hant" | "zh-TW") => "Noto Sans CJK TC".into(),
                Some("ja") => "Noto Sans CJK JP".into(),
                Some("ko") => "Noto Sans CJK KR".into(),
                _ => return,
            },
        };'''),
        ('families.push("Noto Sans CJK JP");', '''families.push("Noto Sans CJK SC");
                    families.push("Noto Sans CJK TC");
                    families.push("Noto Sans CJK JP");
                    families.push("Noto Sans CJK KR");'''),
    ]
    for old, new in edits:
        if code.count(old) != 1:
            raise RuntimeError(f'Unexpected Android font list near {old}')
        code = code.replace(old, new)
    source.write_text(code)


def main():
    root = Path(__file__).resolve().parent
    output = Path(sys.argv[1]).resolve() / 'arm64-v8a'
    output.mkdir(parents=True, exist_ok=True)
    target = Path(os.getenv('CARGO_TARGET_DIR', str(output.parents[1] / 'cargo'))).resolve()
    target.mkdir(parents=True, exist_ok=True)
    triple = 'aarch64-linux-android'
    archive = target / f'libmozjs-{triple}.tar.gz'
    if not archive.exists():
        subprocess.run(['gh', 'release', 'download', 'mozjs-sys-v153.8.0-0', '--repo', 'servo/mozjs',
                        '--pattern', archive.name, '--dir', str(target)], check=True)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != '258416a2c814f314b6483894477cc3af697f3cd43b7e3da1cd67dc36bedc10b8':
        raise RuntimeError('Unexpected SpiderMonkey archive')
    sdk = Path(os.environ['ANDROID_HOME'])
    ndk = sdk / 'ndk/28.2.13676358'
    host = 'darwin-x86_64' if platform.system() == 'Darwin' else 'linux-x86_64'
    bin_dir = ndk / 'toolchains/llvm/prebuilt' / host / 'bin'
    compiler = bin_dir / (triple + '30-clang')
    if host == 'darwin-x86_64':
        developer = subprocess.check_output(['xcode-select', '-p'], text=True).strip()
        os.environ.setdefault('LIBCLANG_PATH', developer + '/Toolchains/XcodeDefault.xctoolchain/usr/lib')
    os.environ.update(
        ANDROID_NDK_ROOT=str(ndk), ANDROID_NDK_HOME=str(ndk), ANDROID_NDK=str(ndk),
        ANDROID_API_LEVEL='30', MOZJS_ARCHIVE=str(archive), CARGO_TARGET_DIR=str(target),
        CC_aarch64_linux_android=str(compiler), CXX_aarch64_linux_android=str(compiler) + '++',
        AR_aarch64_linux_android=str(bin_dir / 'llvm-ar'), RANLIB_aarch64_linux_android=str(bin_dir / 'llvm-ranlib'),
        CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=str(compiler),
        BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android=f'--sysroot={bin_dir}/../sysroot --target=aarch64-linux-android30 -isystem {bin_dir}/../sysroot/usr/include/c++/v1',
        CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS='-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--gc-sections',
        CMAKE_GENERATOR='Ninja', PATH=str(sdk / 'cmake/3.22.1/bin') + os.pathsep + os.environ['PATH'])
    metadata = json.loads(subprocess.check_output(['cargo', 'metadata', '--locked', '--format-version', '1',
                                                   '--filter-platform', triple],cwd=root))
    script = target / 'patched/servo-script'
    net = target / 'patched/servo-net'
    fonts = target / 'patched/servo-fonts'
    stamp = target / 'patched/version'
    version = hashlib.sha256(b''.join((root / file).read_bytes() for file in
                             ('android.py','media.py','devices.rs','streams.rs','playback.rs','response.rs','forms.rs','attachment.rs','Cargo.lock'))).hexdigest()
    if not stamp.exists() or stamp.read_text()!=version or not all(
            (stamp.parent / module / 'Cargo.toml').exists()
            for module in ('servo-script','servo-net','servo-script-bindings','servo-media-dummy','servo-fonts')):
        patch_fonts(metadata, fonts)
        script_info, = (p for p in metadata['packages'] if p['name']=='servo-script' and p['version']=='0.9.0')
        shutil.copytree(Path(script_info['manifest_path']).parent, script, dirs_exist_ok=True)
        with (script/'lib.rs').open('a') as lib:
            lib.write("""
pub static VIUM_SCRIPT_ENABLED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(true);
pub static VIUM_FORM: std::sync::OnceLock<fn(bool,serde_json::Value)> = std::sync::OnceLock::new();
pub static VIUM_TAKE: std::sync::OnceLock<fn(&str)->Option<serde_json::Value>> = std::sync::OnceLock::new();
pub static VIUM_CERTIFICATE: std::sync::OnceLock<fn(&str,&[Vec<u8>])> = std::sync::OnceLock::new();
    """)
        owner = script/'dom/html/form_controls/htmlformelement.rs'
        hook = '                load_data.method = Method::POST;'
        code = owner.read_text()
        if code.count(hook) != 1:
            raise ValueError('Unsupported Servo form submission')
        owner.write_text(code.replace(hook, hook+"""
                    if doc == target_document && submit_method_flag == SubmittedFrom::NotFromForm {
                        vium_forms::submit(cx, self, load_data.url.as_str());
                    }
    """))
        with owner.open('a') as form:
            form.write('\n'+(root/'forms.rs').read_text())
        picker = script/'dom/html/form_controls/input_type/file_input_type.rs'
        code = picker.read_text()
        start = code.index('        } else if let Some(exts) = mime_guess::get_mime_extensions_str(p)')
        end = code.index('\n        }',start)
        picker.write_text(code[:start]+"""
        } else if p.len() < 256 && p.split_once('/').is_some_and(|(kind,subtype)|
                !kind.is_empty() && !subtype.is_empty() && !subtype.contains('/')) &&
                p.bytes().all(|c|c.is_ascii_alphanumeric() || b"!#$&^_.+-/*".contains(&c)) {
            filter.push(FilterPattern(p.to_ascii_lowercase()));
"""+code[end:])
        module = 'crate::dom::html::form_controls::htmlformelement::vium_forms'
        event = script/'dom/event/event.rs'
        code = event.read_text()
        hook = '        self.dispatch_inner(cx, target, legacy_target_override, None)'
        if code.count(hook)!=1:
            raise ValueError('Unsupported Servo DOM event handler')
        event.write_text(code.replace(hook, '        '+module+'::event(cx,self,target);\n'+hook))
        thread = script/'event_loop/script_thread.rs'
        code = thread.read_text()
        hook = '        window.init_document(&document);'
        if code.count(hook) != 1:
            raise ValueError('Unsupported Servo document initialization')
        code = code.replace(hook,hook+"""
        if incomplete.parent_info.is_none() && metadata.final_url.scheme() == "https" &&
            let Some(info) = &metadata.tls_security_info &&
            matches!(info.state, net_traits::TlsSecurityState::Secure) &&
            let Some(report) = crate::VIUM_CERTIFICATE.get() {
            report(metadata.final_url.as_str(), &info.certificate_chain_der);
        }
""")
        start = code.index('    fn handle_evaluate_javascript(')
        after = code.index('        rooted!(&in(cx) let mut return_value',start)
        thread.write_text(code[:after]+"""
            let script = if let Some(request) = script.strip_prefix("vium:fill:") {
                """+module+"""::apply(cx,&window.Document(),request);
                String::from("void 0")
            } else {
                script
            };
    """+code[after:])
        package, = (p for p in metadata['packages'] if p['name']=='servo-net' and p['version']=='0.9.0')
        shutil.copytree(Path(package['manifest_path']).parent, net, dirs_exist_ok=True)
        with (net/'lib.rs').open('a') as lib:
            lib.write('\npub static VIUM_DOWNLOAD: std::sync::OnceLock<fn(&str,&str,&str,&[u8])> = std::sync::OnceLock::new();\n')
        with (net / 'lib.rs').open('a') as lib:
            lib.write("""
pub static VIUM_ALLOW_THIRD_PARTY: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
static VIUM_FIRST_PARTY: std::sync::Mutex<Option<servo_url::ImmutableOrigin>> = std::sync::Mutex::new(None);

fn vium_cookies(url: &servo_url::ServoUrl) -> bool {
    VIUM_ALLOW_THIRD_PARTY.load(std::sync::atomic::Ordering::Acquire) ||
        VIUM_FIRST_PARTY.lock().ok().is_some_and(|origin| origin.as_ref().is_some_and(|top|
            net_traits::pub_domains::is_same_site(top,&url.origin())))
}
""")
        def insert(path,needle,code):
            content = path.read_text()
            if content.count(needle) != 1:
                raise ValueError(f'Unexpected Servo implementation: {needle}')
            path.write_text(content.replace(needle,code))
        enabled = '    pub(crate) fn scripting_enabled(&self) -> bool {'
        insert(script / 'dom/document/document.rs',enabled,enabled+"""
        if !crate::VIUM_SCRIPT_ENABLED.load(std::sync::atomic::Ordering::Acquire) { return false; }""")
        http = net / 'http_loader.rs'
        credentials = '    let include_credentials = match http_request.credentials_mode {'
        insert(http,credentials,"""
    if http_request.destination == Destination::Document {
        if let Ok(mut origin) = crate::VIUM_FIRST_PARTY.lock() {
            *origin = Some(http_request.current_url().origin());
        }
    }
"""+credentials)
        insert(http,'    if include_credentials {','    if include_credentials && crate::vium_cookies(&current_url) {')
        insert(http,'    if credentials_flag {','    if credentials_flag && crate::vium_cookies(&url) {')
        resource = net / 'resource_thread.rs'
        setter = '        if let Some(cookie) = ServoCookie::new_wrapped(cookie, request, source) {'
        insert(resource,setter,'        if !crate::vium_cookies(request) { return; }\n'+setter)
        for method,empty in [('GetCookieStringForUrl','None'),('GetCookiesForUrl','Vec::new()')]:
            signature = f'            CoreResourceMsg::{method}(url, consumer, source) => {{'
            insert(resource,signature,signature+"""
                if !crate::vium_cookies(&url) {
                    consumer.send_or_ignore("""+empty+""");
                } else {""")
            start = resource.read_text().index(signature)
            content = resource.read_text()
            end = content.index('\n            },',start)
            resource.write_text(content[:end]+'\n                }'+content[end:])
        cache = net / 'disk_cache.rs'
        code = cache.read_text()
        signature = 'fn storage_dir() -> Option<PathBuf> {'
        if code.count(signature) != 1:
            raise ValueError('Unsupported Servo disk cache')
        cache.write_text(code.replace(signature, signature+'\n    if servo_config::opts::get().temporary_storage { return None; }'))
        source = net / 'fetch/methods.rs'
        content = source.read_text()
        needle = '\n    target.process_response(request, &response);'
        if content.count(needle) != 1:
            raise ValueError('Unsupported Servo response handler')
        source.write_text(content.replace(needle,'\n'+(root/'attachment.rs').read_text()+needle))
        media.patch(root,stamp.parent,metadata,script)
        stamp.write_text(version)
    subprocess.run(['cargo', 'build', '--config', 'paths='+json.dumps([str(net),str(script),str(fonts),str(stamp.parent/'servo-script-bindings'),str(stamp.parent/'servo-media-dummy')]), '--locked' , '--release', '--target', triple, '--jobs',
                    os.getenv('CARGO_BUILD_JOBS', '4')], cwd=root, check=True)
    for lib in [target / triple / 'release/libviumservo.so',
                bin_dir.parent / 'sysroot/usr/lib' / triple / 'libc++_shared.so']:
        subprocess.run([bin_dir / 'llvm-strip', '--strip-unneeded', '-o', output / lib.name, lib], check=True)


if __name__ == '__main__':
    main()
