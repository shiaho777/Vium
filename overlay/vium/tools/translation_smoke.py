import argparse
import threading
import time
import xml.etree.ElementTree as ET
from http.server import ThreadingHTTPServer
from pathlib import Path

from reference_smoke import AndroidBrowser, FixtureHandler

TITLE = "Bonjour, comment allez-vous aujourd'hui ?"
BODY = (
    "Les chercheurs ont observé le niveau du fleuve pendant plusieurs semaines. "
    "Ils ont mesuré la température, étudié les plantes et comparé les résultats "
    "des différents sites."
)
PROTECTED = "Ceci reste en français."


class Article(FixtureHandler):
    def do_GET(self):
        self.send_page(f"""<!doctype html><html lang="fr">
            <meta name="viewport" content="width=device-width">
            <title>Article en français</title>
            <style>
                body {{font:18px/1.48 sans-serif;margin:22px;color:#152136}}
                h1 {{font-size:25px;color:#00485c}}
                aside {{background:#e5f6fa;padding:14px}}
            </style>
            <h1>{TITLE}</h1><p>{BODY}</p><aside translate="no">{PROTECTED}</aside>
            <p>Les données recueillies permettront de mieux comprendre les changements saisonniers.</p>
            </html>""".encode())


def labels(document):
    return {node.get("text") for node in ET.fromstring(document).iter("node")}


def check(browser, url, allow_download):
    browser.open_url(url)
    browser.capture("original", text=TITLE)
    browser.tap(resource="menu_button")
    browser.tap_menu_item(text="Translate…")
    deadline = time.monotonic() + 190
    while time.monotonic() < deadline:
        _, document = browser.find()
        visible = labels(document)
        if "Download offline translation?" in visible:
            if not allow_download:
                raise AssertionError("Missing language model. Use --allow-download to proceed.")
            browser.capture("download", text="Download")
            browser.tap(text="Download")
            allow_download = False
        elif "Translate page?" in visible and "Translate" in visible:
            browser.tap(text="Translate")
        elif "Page translated" in visible and "Undo" in visible:
            if TITLE in visible or BODY in visible or PROTECTED not in visible:
                raise AssertionError("Original text still present or protected text modified")
            if not any("how are you" in (value or "").lower() for value in visible):
                raise AssertionError("Expected an English translation")
            (browser.artifacts / "translated.xml").write_bytes(document)
            (browser.artifacts / "translated.png").write_bytes(
                browser.adb("exec-out", "screencap", "-p"))
            browser.tap(text="Undo", timeout=4)
            browser.capture("restored", text=TITLE)
            restored = labels((browser.artifacts / "restored.xml").read_bytes())
            if not {TITLE, BODY, PROTECTED} <= restored:
                raise AssertionError("Undo failed")
            return
        time.sleep(0.4)
    raise AssertionError("Translation timed out")


def run(browser, allow_download):
    with ThreadingHTTPServer(("127.0.0.1", 0), Article) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        port = f"tcp:{server.server_port}"
        browser.adb("reverse", port, port)
        try:
            check(browser, f"http://127.0.0.1:{server.server_port}/article", allow_download)
        finally:
            browser.adb("reverse", "--remove", port)
            server.shutdown()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--device", required=True)
    parser.add_argument("--package", default="org.chromium.chrome")
    parser.add_argument("--artifacts", type=Path, required=True)
    parser.add_argument("--allow-download", action="store_true")
    args = parser.parse_args()
    run(AndroidBrowser(args.device, args.package, args.artifacts), args.allow_download)
