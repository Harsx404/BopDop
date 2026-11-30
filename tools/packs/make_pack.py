"""
Build and sign a BopDop theme pack.

    python tools/packs/make_pack.py tools/packs/samples/spooky-night [out_dir]

The folder holds pack.json (the manifest, without "format" and "files") and the images it names.
The tool checks names and sizes the way the app will, adds every file's SHA-256 to the manifest,
signs the manifest with keys/pack-signing.pem (ECDSA P-256, SHA-256) and writes <id>.bopdop.
Only packs signed with that key install in BopDop. Keep the key private: anyone with it can make
packs the app trusts.
"""
import base64, hashlib, json, os, re, sys, zipfile
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
KEY = os.path.join(ROOT, "keys", "pack-signing.pem")
NAME = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}\.(png|webp|json)$")
ID = re.compile(r"^[a-z0-9][a-z0-9-]{1,47}$")
MAX_FILE = 10 * 1024 * 1024
MAX_PACK = 30 * 1024 * 1024
TOKENS = {"ink", "text2", "text3", "pearl", "veil", "onMedia", "onMedia2", "onMedia3", "like", "accent", "mediaAccent"}
STYLES = {"WAVE", "LINE", "BARS", "DOTS", "COIL", "PULSE"}


def fail(msg):
    raise SystemExit("make_pack: " + msg)


def png_size(data):
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")
    return None


def main(src, out_dir):
    with open(os.path.join(src, "pack.json"), encoding="utf-8") as f:
        m = json.load(f)
    if not ID.match(m.get("id", "")):
        fail("id must be 2-48 lowercase letters, digits or dashes")
    for side, colors in (m.get("colors") or {}).items():
        if side not in ("light", "dark"):
            fail("colors has only light and dark")
        for k, v in colors.items():
            if k not in TOKENS:
                fail(f"unknown colour token {k} (known: {', '.join(sorted(TOKENS))})")
            if not re.match(r"^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$", v):
                fail(f"{k} must be #RRGGBB or #AARRGGBB")
    seek = m.get("seekbar") or {}
    if seek.get("style") and seek["style"].upper() not in STYLES:
        fail(f"seekbar style must be one of {', '.join(sorted(STYLES))}")

    named = set()
    bd = m.get("backdrop") or {}
    named |= {bd[k] for k in ("light", "dark") if bd.get(k)}
    icons = m.get("icons") or []
    if icons and len(icons) != 3:
        fail("icons are three sheets (a, b, c), each 96x96: a 4x4 grid of 24px icons in BopDop's festive order")
    named |= set(icons)
    if (m.get("mascot") or {}).get("sheet"):
        named.add(m["mascot"]["sheet"])
    if m.get("preview"):
        named.add(m["preview"])
    player = m.get("player") or {}
    if player.get("horizon"):
        named.add(player["horizon"])
    if player.get("ground") and not re.match(r"^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$", player["ground"]):
        fail("player.ground must be #RRGGBB or #AARRGGBB")

    files = {}
    total = 0
    for n in sorted(named):
        if not NAME.match(n):
            fail(f"bad file name {n}: lowercase letters, digits, - and _, ending .png .webp or .json")
        with open(os.path.join(src, n), "rb") as f:
            data = f.read()
        if len(data) > MAX_FILE:
            fail(f"{n} is over 10 MB")
        size = png_size(data)
        if size and max(size) > 4096:
            fail(f"{n} is over 4096 px")
        if n in icons and size and size != (96, 96):
            fail(f"{n} must be 96x96")
        if n == (m.get("mascot") or {}).get("sheet") and size and size != (256, 256):
            fail(f"{n} must be 256x256 (a 4x4 grid of 64px frames)")
        total += len(data)
        files[n] = (data, hashlib.sha256(data).hexdigest())
    if total > MAX_PACK:
        fail("pack is over 30 MB")

    manifest = dict(m, format=1, files={n: h for n, (_, h) in files.items()})
    manifest_bytes = json.dumps(manifest, indent=2, ensure_ascii=False).encode("utf-8")
    if not os.path.exists(KEY):
        fail(f"no signing key at {KEY}")
    with open(KEY, "rb") as f:
        key = serialization.load_pem_private_key(f.read(), password=None)
    signature = base64.b64encode(key.sign(manifest_bytes, ec.ECDSA(hashes.SHA256()))).decode()

    os.makedirs(out_dir, exist_ok=True)
    out = os.path.join(out_dir, m["id"] + ".bopdop")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", manifest_bytes)
        z.writestr("signature", signature)
        for n, (data, _) in files.items():
            z.writestr(n, data)
    print(f"{out}  ({os.path.getsize(out) // 1024} KB, {len(files)} files)")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        fail("usage: make_pack.py <pack folder> [out dir]")
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "dist", "packs"))
