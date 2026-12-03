import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import re
import tempfile
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID


CDN = "https://dl.labymod.net"
USER_AGENT = "Clientmetics offline catalog fixture (https://github.com/ooTruffle/clientmetics)"
CAPE_ACCOUNT = "3a440181-e057-46ae-ad79-79873f03ddbe"
CATEGORIES = {
    "AURA", "AURAS", "BACK", "BODY", "BODYWEAR", "CLOAK", "FACE", "HAT",
    "HEADGEAR", "HEADWEAR", "LANYARD", "PETS", "UNDERGLOW", "WING",
}
REFERENCE_IDS = {45, 95, 963, 1699, 1730}


def download(root, path, refresh=False):
    target = root / path
    if target.is_file() and not refresh:
        return target
    try:
        with urlopen(Request(f"{CDN}/{path}", headers={"User-Agent": USER_AGENT}), timeout=12) as response:
            data = response.read(12 * 1024 * 1024 + 1)
    except HTTPError as error:
        if error.code == 404:
            return None
        raise
    if len(data) > 12 * 1024 * 1024:
        raise ValueError(f"Asset too large: {path}")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=target.parent, delete=False) as handle:
        temporary = Path(handle.name)
    try:
        temporary.write_bytes(data)
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)
    return target


def texture_path(item):
    if item.get("texture_type") not in {"TYPE_BOUND", "USER_BOUND"}:
        return None
    directory = item.get("texture_directory")
    if not isinstance(directory, str) or not re.fullmatch(r"[a-zA-Z0-9_-]{1,80}", directory):
        return None
    try:
        index = item.get("options", []).index("texture")
        variant = UUID(item["default_data"][index])
    except (AttributeError, IndexError, KeyError, TypeError, ValueError):
        return None
    return f"textures/{directory}/{variant}"


def has_mojang_skin(item):
    if str(item.get("category")).upper() != "PETS" or item.get("texture_type") != "MOJANG_BOUND":
        return False
    try:
        index = item.get("options", []).index("mojang_uuid")
        UUID(item["default_data"][index])
    except (AttributeError, IndexError, KeyError, TypeError, ValueError):
        return False
    return True


def cache_model(root, item):
    cosmetic_id = item["id"]
    texture = texture_path(item)
    geometry = download(root, f"cosmetics/{cosmetic_id}/geo.json")
    if geometry is None:
        return False
    model = json.loads(geometry.read_bytes())
    if not any(bone.get("cubes") for form in model.get("minecraft:geometry", []) for bone in form.get("bones", [])):
        return False
    if texture:
        image = download(root, texture)
        if image is None or not image.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"):
            return False
    download(root, f"cosmetics/{cosmetic_id}/animation.json")
    print(f"{item['category']}: {cosmetic_id} {item['name']}")
    return True


def cache_category(root, items, all_assets):
    kept = []
    for item in items:
        if cache_model(root, item):
            kept.append(item["id"])
            if not all_assets:
                break
    return kept


def main():
    parser = argparse.ArgumentParser(description="Download a local LabyMod catalog and preview assets.")
    parser.add_argument("directory", type=Path, help="Fixture directory, outside the mod jar")
    parser.add_argument("--all-assets", action="store_true",
                        help="Cache all supported default model and texture pairs instead of category samples")
    args = parser.parse_args()
    root = args.directory.resolve()
    index = download(root, "cosmetics/index.json", refresh=True)
    if index is None:
        raise SystemExit("The LabyMod catalog was unavailable.")
    entries = json.loads(index.read_bytes())["cosmetics"]
    groups = {category: [] for category in CATEGORIES}
    for item in entries.values():
        category = str(item.get("category")).upper()
        if category == "WINGS":
            category = "WING"
        attachment = item.get("attached_to")
        wearable = attachment in {"HEAD", "BODY"} or category == "PETS" and attachment == "ARM"
        if category in groups and wearable and not item.get("draft"):
            if texture_path(item) or has_mojang_skin(item):
                groups[category].append(item)
    for group in groups.values():
        group.sort(key=lambda item: (item["id"] not in REFERENCE_IDS, item["id"]))
    cape = download(root, f"capes/{CAPE_ACCOUNT}")
    with ThreadPoolExecutor(max_workers=3) as workers:
        jobs = {name: workers.submit(cache_category, root, items, args.all_assets)
                for name, items in sorted(groups.items())}
        results = {name: job.result() for name, job in jobs.items()}
    missing = [name for name, ids in results.items() if not ids]
    if missing:
        print("No model and PNG pair found for: " + ", ".join(missing))
    print(f"Catalog: {len(entries)} entries. Preview assets: {sum(map(len, results.values()))} models"
          f" and {int(cape is not None)} cape. Fixture: {root}")


if __name__ == "__main__":
    main()
