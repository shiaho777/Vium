import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookies import SimpleCookie
from pathlib import Path
import re
import subprocess
import threading
import time
import xml.etree.ElementTree as ET


class FixtureHandler(BaseHTTPRequestHandler):
    article_paragraphs = (
        "The field station opened when the river was still high. Each team followed a separate "
        "route through the valley, measured the distance from the water, and recorded the local "
        "vegetation. The readings from the north bank changed less over the week than the "
        "measurements taken on the south bank, where the soil had absorbed the spring rain.",
        "The second visit took place after a spell of warm weather. In the early morning, the "
        "engineers checked the old bridge and compared the upstream and downstream observations. "
        "They noted exactly where the channels joined, then marked those locations on the map so "
        "the next group could repeat the measurements from the same points.",
        "The report includes a separate record for each site. It describes the equipment, gives "
        "the dates of every visit, and explains when the team took a second reading. These records "
        "will help future visitors return in different seasons and see how the river responds to "
        "changes in weather and vegetation.",
    )
    pages = {
        "/one": ("Vium Reference One", '<a href="/two">Open second fixture</a>'),
        "/two": ("Vium Reference Two", ""),
    }

    def do_GET(self):
        if self.path == "/article":
            title = "Vium Field Station Report"
            paragraphs = "".join(f"<p>{paragraph}</p>" for paragraph in self.article_paragraphs)
            page = (
                f'<!doctype html><title>{title}</title><meta property="og:type" content="article">'
                '<nav>Original Site Navigation</nav>'
                f'<article><h1>{title}</h1>{paragraphs}<a href="/one">Related Field Report</a>'
                '</article>'
            ).encode()
            self.send_page(page)
            return
        if self.path in ("/user-agent", "/user-agent-next"):
            user_agent = self.headers.get("User-Agent", "")
            platform = "Desktop" if "X11; Linux x86_64" in user_agent else "Mobile"
            self.send_page((f'<!doctype html><meta name="viewport" content="width=device-width">'
                            f'<h1>{platform} site requested</h1>'
                            '<a href="/user-agent-next">Check next navigation</a>').encode())
            return
        if self.path == "/bookmark":
            title = f"Vium Bookmark {self.server.server_port}"
            self.send_page((f'<!doctype html><meta name="viewport" content="width=device-width">'
                            f"<title>{title}</title><h1>Original bookmark fixture</h1>").encode())
            return
        if self.path == "/seed-cookies":
            self.send_page(
                b'<h1>Cookies set</h1><a href="/same-site-cookies">Check same-site cookies</a>',
                cookies=("vium_smoke_strict=present; SameSite=Strict; Path=/",
                         "vium_smoke_lax=present; SameSite=Lax; Path=/"),
            )
            return
        if self.path in ("/same-site-cookies", "/external-cookies"):
            cookies = SimpleCookie(self.headers.get("Cookie", ""))
            strict = "vium_smoke_strict" in cookies
            lax = "vium_smoke_lax" in cookies
            if self.path == "/same-site-cookies":
                label = "Both same-site cookies sent" if strict and lax else "Missing control cookies"
            else:
                label = ("Opaque app navigation" if lax and not strict and not self.headers.get("Referer")
                         else f"Unexpected app navigation cookies: strict={strict}, lax={lax}")
            self.send_page(f"<h1>{label}</h1>".encode())
            return
        if self.path not in self.pages:
            self.send_error(404)
            return
        title, body = self.pages[self.path]
        page = (
            '<!doctype html><meta name="viewport" content="width=device-width">'
            f"<title>{title}</title><h1>{title}</h1>{body}"
        ).encode()
        self.send_page(page)

    def send_page(self, page, cookies=()):
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(page)))
        for cookie in cookies:
            self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(page)

    def log_message(self, format, *args):
        pass


class AndroidBrowser:
    def __init__(self, serial, package, artifacts):
        self.serial = serial
        self.package = package
        self.artifacts = artifacts
        self.artifacts.mkdir(parents=True, exist_ok=True)

    def adb(self, *args):
        return subprocess.check_output(["adb", "-s", self.serial, *args], timeout=35)

    def require_foreground(self):
        activities = self.adb("shell", "dumpsys", "activity", "activities").decode()
        resumed = [line for line in activities.splitlines() if "topResumedActivity=" in line]
        if not any(f" {self.package}/" in line for line in resumed):
            raise RuntimeError(f"{self.package} lost the foreground on {self.serial}")

    def find(self, *, resource=None, text=None, description=None, timeout=18):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            output = self.adb("exec-out", "uiautomator", "dump", "/dev/tty")
            start = output.find(b"<?xml")
            end = output.find(b"</hierarchy>")
            if start >= 0 and end >= 0:
                document = output[start:end + len(b"</hierarchy>")]
                for node in ET.fromstring(document).iter("node"):
                    if resource is not None and node.get("resource-id") != f"{self.package}:id/{resource}":
                        continue
                    if text is not None and node.get("text") != text:
                        continue
                    if description is not None and node.get("content-desc") != description:
                        continue
                    return node, document
            time.sleep(0.2)
        raise AssertionError(f"Missing UI node: {resource=}, {text=}, {description=}")

    def tap(self, **selector):
        node, _ = self.find(**selector)
        if node.get("enabled") != "true":
            raise AssertionError(f"Disabled UI node: {selector}")
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
        self.require_foreground()
        self.adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def tap_menu_item(self, **selector):
        for _ in range(4):
            try:
                self.tap(**selector, timeout=2)
                return
            except AssertionError:
                menu, _ = self.find(resource="app_menu_list", timeout=2)
                if menu.get("scrollable") != "true":
                    raise
                left, top, right, bottom = map(int, re.findall(r"\d+", menu.get("bounds", "")))
                self.require_foreground()
                center = str((left + right) // 2)
                inset = (bottom - top) // 5
                self.adb("shell", "input", "swipe", center, str(bottom - inset),
                         center, str(top + inset), "350")
        self.tap(**selector, timeout=2)

    def capture(self, name, **selector):
        _, document = self.find(**selector)
        self.require_foreground()
        image = self.adb("exec-out", "screencap", "-p")
        self.require_foreground()
        (self.artifacts / f"{name}.png").write_bytes(image)
        (self.artifacts / f"{name}.xml").write_bytes(document)
        print(name, flush=True)

    def back(self):
        self.require_foreground()
        self.adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def navigate_from_home(self, url):
        self.tap(resource="search_box_text")
        field, _ = self.find(resource="url_bar")
        if field.get("focused") != "true":
            raise AssertionError("The browser address field did not receive focus")
        self.require_foreground()
        self.adb("shell", "input", "text", url)
        self.adb("shell", "input", "keyevent", "KEYCODE_ENTER")

    def open_url(self, url):
        self.adb(
            "shell", "am", "start", "-W", "-a", "android.intent.action.VIEW",
            "-d", url, "-p", self.package,
        )

    def open_reader_mode(self):
        self.tap(resource="menu_button")
        try:
            self.tap_menu_item(text="Show Reading mode")
        except AssertionError:
            self.back()
            self.tap(resource="menu_button")
            self.tap_menu_item(text="More tools")
            self.tap_menu_item(text="Show Reading mode")

    def test_reader_mode(self, base_url):
        self.open_url(f"{base_url}/article")
        self.capture("reader-source", text="Original Site Navigation")
        self.open_reader_mode()
        self.find(text="Reading mode")
        deadline = time.monotonic() + 18
        while True:
            _, document = self.find(text=FixtureHandler.article_paragraphs[0])
            if not any(node.get("text") == "Original Site Navigation"
                       for node in ET.fromstring(document).iter("node")):
                break
            if time.monotonic() >= deadline:
                raise AssertionError("Reading mode still shows the original site navigation")
            time.sleep(0.25)
        self.capture("reader-article", text="Vium Field Station Report")
        self.tap(text="Reading mode")
        self.capture("reader-original-preferences", resource="font_serif")
        self.tap(resource="font_serif")
        self.capture("reader-after-font-change", text="Vium Field Station Report")
        self.back()
        try:
            self.find(text="Original Site Navigation", timeout=3)
        except AssertionError:
            self.back()
        self.capture("reader-restored-source", text="Original Site Navigation")

    def test_desktop_site(self, base_url):
        self.navigate_from_home(f"{base_url}/user-agent")
        self.capture("desktop-site-mobile-default", text="Mobile site requested")
        self.tap(resource="menu_button")
        self.tap_menu_item(text="Desktop site")
        self.capture("desktop-site-enabled", text="Desktop site requested")
        self.tap(text="Check next navigation")
        self.capture("desktop-site-next-navigation", text="Desktop site requested")
        self.tap(resource="menu_button")
        self.tap_menu_item(text="Desktop site")
        self.capture("desktop-site-mobile-restored", text="Mobile site requested")

    def test_bookmarks(self, base_url, fixture_port):
        self.open_url(f"{base_url}/bookmark")
        self.capture("bookmark-original-page", text="Original bookmark fixture")
        self.tap(resource="menu_button")
        self.tap(description="Bookmark")
        self.capture("bookmark-saved", resource="improved_bookmark_save_flow")
        self.back()
        self.open_url(f"{base_url}/two")
        self.capture("bookmark-away", text="Vium Reference Two")
        self.tap(resource="menu_button")
        try:
            self.tap(text="Bookmarks", timeout=3)
        except AssertionError:
            self.tap(text="Bookmarks and lists")
            self.tap(text="Show all bookmarks")
        title = f"Vium Bookmark {fixture_port}"
        try:
            self.find(text=title, timeout=3)
        except AssertionError:
            self.tap(text="Mobile bookmarks")
        self.capture("bookmark-list", text=title)
        self.tap(text=title)
        self.capture("bookmark-reopened", text="Original bookmark fixture")

    def test_external_origin(self, base_url):
        self.navigate_from_home(f"{base_url}/seed-cookies")
        self.capture("external-cookie-seeded", text="Cookies set")
        self.tap(text="Check same-site cookies")
        self.capture("external-cookie-control", text="Both same-site cookies sent")
        self.open_url(f"{base_url}/external-cookies")
        self.capture("external-cookie-context", text="Opaque app navigation")


def run(browser, extended=False, use_address_bar=False, reader_mode=False, desktop_site=False,
        bookmarks=False, external_origin=False):
    if reader_mode or bookmarks:
        browser.require_foreground()
    else:
        browser.capture("home", resource="search_box_text")
    with ThreadingHTTPServer(("127.0.0.1", 0), FixtureHandler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        port = f"tcp:{server.server_port}"
        browser.adb("reverse", port, port)
        try:
            base_url = f"http://127.0.0.1:{server.server_port}"
            if reader_mode:
                browser.test_reader_mode(base_url)
                return
            if desktop_site:
                browser.test_desktop_site(base_url)
                return
            if bookmarks:
                browser.test_bookmarks(base_url, server.server_port)
                return
            if external_origin:
                browser.test_external_origin(base_url)
                return
            url = f"{base_url}/one"
            if use_address_bar:
                browser.navigate_from_home(url)
            else:
                browser.open_url(url)
            browser.capture("navigation-one", text="Vium Reference One")
            browser.tap(text="Open second fixture")
            browser.capture("navigation-two", text="Vium Reference Two")
            browser.back()
            browser.capture("navigation-back", text="Vium Reference One")
            if extended:
                browser.tap(resource="menu_button")
                browser.tap(description="Forward")
                browser.capture("navigation-forward", text="Vium Reference Two")
                browser.tap(resource="tab_switcher_button")
                browser.capture("tab-switcher", text="Vium Reference Two")
                browser.back()
                browser.tap(resource="menu_button")
                browser.tap_menu_item(text="New Incognito tab")
                browser.capture("incognito", text="You’ve gone Incognito")
                browser.tap(resource="menu_button")
                browser.tap_menu_item(text="Settings")
                browser.capture("settings", text="Settings")
                browser.tap(text="Privacy and security")
                browser.capture("privacy-settings", text="Privacy and security")
                browser.tap(text="Delete browsing data")
                browser.capture("delete-browsing-data", text="Time range")
                browser.adb("shell", "am", "force-stop", browser.package)
                browser.adb(
                    "shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.LAUNCHER", "-p", browser.package,
                )
                browser.tap(resource="tab_switcher_button")
                browser.capture("process-restore", resource="tab_title", text="Vium Reference Two")
                browser.tap(resource="tab_title", text="Vium Reference Two")
                browser.capture("process-restore-page", text="Vium Reference Two")
                field, _ = browser.find(resource="url_bar")
                address = f"127.0.0.1:{server.server_port}/two"
                if not re.match(rf"^(?:http://)?{re.escape(address)}(?:[. ]|$)",
                                field.get("text", "")):
                    raise AssertionError("The restored tab did not reopen the current test fixture")
                browser.back()
                browser.capture("process-restore-back", text="Vium Reference One")
        finally:
            browser.adb("reverse", "--remove", port)
            server.shutdown()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--device", required=True)
    parser.add_argument("--package", default="org.chromium.chrome")
    parser.add_argument("--artifacts", required=True, type=Path)
    parser.add_argument("--extended", action="store_true")
    parser.add_argument("--address-bar", action="store_true")
    feature = parser.add_mutually_exclusive_group()
    feature.add_argument("--reader-mode", action="store_true")
    feature.add_argument("--desktop-site", action="store_true")
    feature.add_argument("--bookmarks", action="store_true")
    feature.add_argument("--external-origin", action="store_true")
    arguments = parser.parse_args()
    run(
        AndroidBrowser(arguments.device, arguments.package, arguments.artifacts),
        arguments.extended,
        arguments.address_bar,
        arguments.reader_mode,
        arguments.desktop_site,
        arguments.bookmarks,
        arguments.external_origin,
    )
