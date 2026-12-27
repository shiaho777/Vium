import argparse
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("src", type=Path)
    args = parser.parse_args()
    tests = args.src.resolve() / "vium/android/src/androidTest"
    asset = tests / "assets/vium_loopback_tls.p12"
    cert = tests / "res/raw/vium_test_tls_root.pem"
    if not (tests / "AndroidManifest.xml").is_file():
        parser.error("Apply the Vium sources first")
    if asset.exists() or cert.exists():
        parser.error("Test credentials already exist. Refusing to replace them.")
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        root = secrets.token_hex(18)

        def keytool(alias, action, *options):
            password = root if alias == "root" else "vium-loopback-fixture"
            subprocess.run([
                "keytool", "-J-Dkeystore.pkcs12.legacy", action,
                "-keystore", "root.p12" if password == root else "test.p12",
                "-storetype", "PKCS12", "-storepass", password, "-alias", alias,
                *options,
            ], cwd=work, check=True)

        key = ["-keyalg", "RSA", "-keysize", "2048", "-validity", "3650"]
        keytool("root", "-genkeypair", *key, "-dname", "CN=Vium Local Test Root",
                "-ext", "BC:critical=ca:true", "-ext", "KU:critical=keyCertSign,cRLSign")
        keytool("root", "-exportcert", "-rfc", "-file", "root.pem")
        leaf = "vium-loopback"
        keytool(leaf, "-genkeypair", *key, "-dname", "CN=127.0.0.1")
        keytool(leaf, "-certreq", "-file", "leaf.csr")
        keytool("root", "-gencert", "-infile", "leaf.csr", "-outfile", "leaf.crt",
                "-validity", "365", "-ext", "BC=ca:false", "-ext", "EKU=serverAuth",
                "-ext", "SAN=IP:127.0.0.1")
        keytool("test-root", "-importcert", "-file", "root.pem", "-noprompt")
        keytool(leaf, "-importcert", "-file", "leaf.crt", "-noprompt")
        keytool("test-root", "-delete")
        for original, output in [(work / "root.pem", cert), (work / "test.p12", asset)]:
            output.parent.mkdir(parents=True, exist_ok=True)
            with original.open("rb") as source, output.open("xb") as dest:
                shutil.copyfileobj(source, dest)
    print("Created Android loopback test credentials")


if __name__ == "__main__":
    main()
