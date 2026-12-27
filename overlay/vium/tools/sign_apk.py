import argparse
import getpass
import os
from pathlib import Path
import subprocess
import sys
import tempfile

PACKAGE = "vium.browser"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--keystore", type=Path)
    parser.add_argument("--alias", default="vium")
    args = parser.parse_args()
    if args.output.resolve() == args.apk.resolve():
        parser.error("Choose a separate output for the signed APK")
    tools = args.build_tools
    badging = subprocess.check_output([tools / "aapt", "dump", "badging", args.apk], text=True)
    if not badging.startswith(f"package: name='{PACKAGE}' ") or "application-debuggable" in badging:
        parser.error(f"Expected a non-debuggable {PACKAGE} APK")
    if args.keystore:
        key = args.keystore
        password = getpass.getpass("Keystore password: ").encode() + b"\n"
    elif sys.platform == "darwin":
        key = Path.home() / "Library/Application Support/Vium/signing/vium.browser.p12"
        password = subprocess.check_output([
            "security", "find-generic-password", "-s", "vium.browser.signing", "-a", PACKAGE, "-w"
        ])
    else:
        parser.error("Supply --keystore for the distribution certificate")
    signer = tools / "apksigner"
    with tempfile.TemporaryDirectory(dir=args.output.parent) as work:
        signed = Path(work) / "Vium.apk"
        subprocess.run([
            signer, "sign", "--ks", key, "--ks-key-alias", args.alias, "--ks-pass", "stdin",
            "--v4-signing-enabled", "false", "--out", signed, args.apk
        ], input=password, check=True)
        subprocess.run([signer, "verify", "--verbose", "--print-certs", signed], check=True)
        subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", signed], check=True)
        os.replace(signed, args.output)


if __name__ == "__main__":
    main()
