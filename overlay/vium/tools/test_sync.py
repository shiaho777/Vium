import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[2]
LOCAL = ROOT / "chrome/android/webview/java/src/org/chromium/chrome/browser/local"
TESTS = ROOT / "vium/tests"
PACKAGE = "org.chromium.chrome.browser.local"


def compile_java(destination, jars, sources):
    subprocess.run([
        "javac", "-J-XX:ActiveProcessorCount=2", "-J-Xmx512m", "-proc:none",
        "-classpath", os.pathsep.join(map(str, jars)), "-d", str(destination),
        *map(str, sources),
    ], check=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out", type=Path)
    parser.add_argument("--json-jar", type=Path, required=True)
    parser.add_argument("--android-jar", type=Path)
    args = parser.parse_args()
    net = args.out / "obj/net/android/net_java.javac.jar"
    for path in [net, args.json_jar, args.android_jar]:
        if path is not None and not path.is_file():
            parser.error(f"Missing dependency {path}")
    with tempfile.TemporaryDirectory(prefix="vium-sync-") as tmp:
        if args.android_jar:
            config = args.out / "gen/chrome/android/chrome_java.javac.build_config.json"
            deps = json.loads(config.read_text())["javac_full_interface_classpath"]
            compile_java(Path(tmp) / "android", [
                args.android_jar, args.out / "obj/chrome/android/chrome_java.javac.jar",
                *(args.out / dep for dep in deps),
            ], sorted(LOCAL.glob("*.java")))
            print("PASS Android Java compilation", flush=True)
        tests = sorted(TESTS.glob("*Test.java"))
        host = Path(tmp) / "host"
        jars = [net, args.json_jar]
        compile_java(host, jars, [
            LOCAL / "Vault.java", LOCAL / "SyncEngine.java", LOCAL / "DriveStore.java", *tests,
        ])
        classpath = os.pathsep.join(map(str, [host, *jars]))
        for test in tests:
            subprocess.run([
                "java", "-XX:ActiveProcessorCount=2", "-Xmx256m", "-ea",
                "-classpath", classpath, f"{PACKAGE}.{test.stem}",
            ], check=True)


if __name__ == "__main__":
    main()
