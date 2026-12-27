from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[2]
ENGINE = ROOT / "chrome/browser/engine/android"
PACKAGE = "org/chromium/chrome/browser/engine"
API = ENGINE / "java/src" / PACKAGE
WEBVIEW = ENGINE / "webview/java/src" / PACKAGE / "webview"
ANNOTATIONS = ROOT / "build/android/java/src/org/chromium/build/annotations"
TESTS = ROOT / "vium/tests/browsing"


def main():
    with tempfile.TemporaryDirectory(prefix="vium-browsing-") as tmp:
        subprocess.run([
            "javac", "-proc:none", "-d", tmp,
            ANNOTATIONS / "NullMarked.java", ANNOTATIONS / "Nullable.java",
            API / "SavedPageState.java", API / "SavedPageStateCodec.java",
            API / "NavigationRequest.java", WEBVIEW / "WebViewPageStateCodec.java",
            ROOT / "chrome/android/webview/java/src/org/chromium/chrome/browser/local/QuickOrder.java",
            TESTS / "QuickOrderTest.java",
            TESTS / "Bundle.java", TESTS / "ReadingStateTest.java",
        ], check=True)
        subprocess.run([
            "java", "-ea", "-classpath", tmp,
            "org.chromium.chrome.browser.engine.webview.ReadingStateTest",
        ], check=True)
        subprocess.run([
            "java", "-ea", "-classpath", tmp,
            "org.chromium.chrome.browser.local.QuickOrderTest",
        ], check=True)


if __name__ == "__main__":
    main()
