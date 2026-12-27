import hashlib
from pathlib import Path
from urllib.request import urlopen

packages = {
    "translate.aar": (
        "https://dl.google.com/dl/android/maven2/com/google/mlkit/translate/17.0.3/translate-17.0.3.aar",
        "b6194f7b42034309cf8299784b2d5d70a82a2e9287fbe1650dea4d1f3ad1fe55",
    ),
    "okhttp-3.14.9.jar": (
        "https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/3.14.9/okhttp-3.14.9.jar",
        "2570fab55515cbf881d7a4ceef49fc515490bc027057e666776a2832465aeca0",
    ),
}


def fetch():
    directory = Path(__file__).resolve().parent / "artifacts"
    directory.mkdir(exist_ok=True)
    for name, (url, digest) in packages.items():
        path = directory / name
        if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == digest:
            continue
        with urlopen(url, timeout=90) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Incorrect SHA-256 for {name}")
        temp = path.with_suffix(".part")
        temp.write_bytes(data)
        temp.replace(path)


if __name__ == "__main__":
    fetch()
