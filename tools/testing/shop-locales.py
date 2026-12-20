"""Offline shop resource check against actual installed content. Run from the repository root."""
import json
from pathlib import Path
import re
import sys
import zipfile

mods = Path(sys.argv[1])
shop = Path("src/main/java/com/makar/utopia/shop")
catalog = (shop / "ShopCatalog.java").read_text(encoding="utf-8")
supplies = (shop / "SupplyPrices.java").read_text(encoding="utf-8")
variants = set(re.findall(r'\b(gun|ammo|attachment)\("([^"]+)"', catalog))
ordinary = set(re.findall(r'\bgear\("(\w+:\w+)"', catalog))
ordinary |= {"packengine:" + x for x in re.findall(r'plate\("([^"]+)"', catalog)}
ordinary.add("packengine:fracturepoint_kevlar_plate_level_iiia")
ordinary |= {"utopia:" + x for x in re.findall(r'withTag\(\w+,"(\w+)"', catalog)}
food, medicine = supplies.split("List<Offer> MEDICINE =")
for prefix, group in (("utopia:", food), ("moderndamage:", medicine)):
    ordinary |= {prefix + x for x in re.findall(r'new Offer\("(\w+)"', group)}
ordinary |= {"utopia:electric_fuse", "utopia:industrial_battery", "utopia:courier_tag", "utopia:player_dog_tag"}

def dependency(pattern):
    jar, = mods.glob(pattern)
    print(jar.name)
    return zipfile.ZipFile(jar)

def check(lines, key):
    value = lines[key]
    assert value.strip() and not re.search(r"\w+_\w+|\b(?:item|tooltip|shop|tacz)\.|\bNBT\b|[a-z]+:[a-z_]+", value), (key, value)

mdc = dependency("moderndamage-*.jar")
tacz = dependency("tacz-*.jar")
base = "assets/tacz/custom/tacz_default_gun/"
data = base + "data/tacz/"
def field(file, key):
    # TaCZ content contains JSON with comments.
    return re.search('"' + key + r'"\s*:\s*"([^"]+)"', tacz.read(data + file).decode())[1]

def tags(name, seen=()):
    assert name not in seen
    file = data + "tacz_tags/attachments/" + name + ".json"
    values = set()
    for prefix, ref in re.findall(r'"(#?)tacz:([\w/]+)"', tacz.read(file).decode()):
        values.update(tags(ref, seen + (name,)) if prefix else [ref])
    return values

guns = [Path(f).stem for f in tacz.namelist() if f.startswith(data + "index/guns/") and f.endswith(".json")]
allowed = {g: tags("allow_attachments/" + g) for g in guns
           if data + "tacz_tags/attachments/allow_attachments/" + g + ".json" in tacz.namelist()}
assert "sight_okp7" in allowed["uzi"]
for lang in ("ru_ru", "en_us"):
    local = json.loads(Path("src/main/resources/assets/utopia/lang", lang+".json").read_text(encoding="utf-8"))
    medical = json.loads(mdc.read("assets/moderndamage/lang/"+lang+".json"))
    names = json.loads(tacz.read(base+"assets/tacz/lang/"+lang+".json"))
    for sku in sorted(ordinary):
        domain, path = sku.split(":")
        if domain == "moderndamage":
            check(medical, "item.moderndamage."+path)
            check(medical, "tooltip.moderndamage."+path)
            continue
        if domain != "minecraft":
            check(local, ("item.utopia." if domain == "utopia" else "shop.utopia.name.") + path)
        key = {"portable_signal_antenna": "tooltip.utopia.antenna", "master_key": "tooltip.utopia.key"}.get(path)
        check(local, key or "shop.utopia.info."+path)
    for category, variant in variants | {("gun", gun) for gun in guns}:
        directory = category if category == "ammo" else category+"s"
        index = "index/"+directory+"/"+variant+".json"
        check(names, field(index, "name"))
        if category == "gun":
            path = field(index, "data").split(":")[1]
            ammo = field("data/guns/"+path+".json", "ammo").split(":")[1]
            check(names, field("index/ammo/"+ammo+".json", "name"))
        check(local, "shop.utopia.info."+category)
    for key in ("no_matches", "select"):
        check(local, "shop.utopia.info."+key)
    for reason in range(1,12):
        check(local, "shop.utopia.logistics.reason."+str(reason))
    for key in local:
        if key.startswith("shop.utopia."):
            check(local, key)
    print(lang, "OK", len(ordinary), "ordinary incl. trainer/quest items,", len(variants), "TaCZ SKUs,", len(guns), "gun names and calibers")
