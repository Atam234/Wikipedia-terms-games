#!/usr/bin/env python3
"""Flashcard data pipeline.

    python3 tools/flashcards.py add data/batches/FILE.txt   # parse pasted batches, skip duplicates
    python3 tools/flashcards.py images                      # find + download a photo for terms without one
    python3 tools/flashcards.py credits                     # fill in author/license for photos fetched while rate-limited
    python3 tools/flashcards.py gen                         # write Terms.java for the Android app
    python3 tools/flashcards.py sheet OUT.png               # contact sheet of all photos, for checking

All terms live in data/terms.json. Photos come from the term's Wikipedia article
(its lead image) via Wikimedia Commons, and are saved to android/assets/pics/.
To choose a different photo for a term, add a line to data/image_overrides.txt:
    Term|Wikipedia article title        or        Term|File:Commons file name.jpg
then delete that term's "img" in terms.json (or run: images --redo "Term").
"""
import io
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data", "terms.json")
OVERRIDES = os.path.join(ROOT, "data", "image_overrides.txt")
PICS = os.path.join(ROOT, "android", "assets", "pics")
JAVA = os.path.join(ROOT, "android", "src", "com", "wikiterms", "flashcards", "Terms.java")
CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", ".wikicache.json")
UA = {"User-Agent": "FlashcardsBuilder/1.0 (educational flashcard app)"}

# Section headings -> category. Decided by the first word of the heading.
CATS = {
    "s": ["science", "technology", "engineering", "math", "mathematics", "physics", "chemistry",
          "biology", "optics", "medicine", "health", "astronomy", "computing", "electrical", "aviation"],
    "c": ["society", "philosophy", "culture", "history", "literature", "psychology", "language",
          "geography", "belief", "religion", "arts", "art"],
    "p": ["politics", "economics", "law", "finance", "business", "governance", "measurement",
          "geopolitics", "government", "money"],
}


def load():
    if os.path.exists(DATA):
        return json.load(open(DATA, encoding="utf-8"))
    return []


def save(terms):
    with open(DATA, "w", encoding="utf-8") as f:
        json.dump(terms, f, ensure_ascii=False, indent=1)
        f.write("\n")


def key(term):
    """Duplicate key: case, spacing and punctuation are ignored. A '(...)' part is
    ignored when it only spells out or repeats the term (BIOS (Basic ...), Bubble
    (Economic Bubble)); one that tells two meanings apart (Bridge (Civil Engineering))
    is kept."""
    m = re.match(r"^(.*?)\s*\((.*?)\)\s*$", term)
    if m:
        base, par = m.group(1), m.group(2)
        abbr = lambda x: re.fullmatch(r"[A-Z0-9\-/&]{2,}", x.replace(" ", "")) is not None
        if abbr(base) or abbr(par) or base.lower() in par.lower() or len(par.split()) > 2 \
                or par.lower()[:3] == base.lower()[:3]:
            term = base
    return re.sub(r"[^a-z0-9]", "", term.lower())


SUFFIXES = ("ship", "ness", "ity", "ism", "ence", "ent", "ance", "ant")


def stem(term):
    """Near-duplicate key for one-word terms: Banal = Banality, Benevolence = Benevolent."""
    k = key(term)
    if " " in term.strip() or len(k) < 5:
        return None
    for suf in SUFFIXES:
        if k.endswith(suf) and len(k) - len(suf) >= 4:
            return k[: -len(suf)]
    return k


def near_overrides():
    """data/near_duplicates.txt: 'New term|Existing term' pairs to treat as duplicates."""
    out = {}
    fn = os.path.join(ROOT, "data", "near_duplicates.txt")
    if os.path.exists(fn):
        for line in open(fn, encoding="utf-8"):
            if "|" in line and not line.startswith("#"):
                a, b = line.strip().split("|", 1)
                out[key(a)] = b
    return out


def slug(term):
    return re.sub(r"[^a-z0-9]+", "-", re.sub(r"\(.*?\)", "", term).lower()).strip("-")


def category(heading):
    words = re.findall(r"[a-z]+", heading.lower())
    for w in words:
        for c, names in CATS.items():
            if w in names:
                return c
    return None


def parse(text):
    """Pasted batch text -> list of {term, cat, def, pal}."""
    out, cat, cur, field = [], "s", None, None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        m = re.match(r"^[*•\-]\s*(Definition|Paliwanag)\s*:\s*(.*)$", line, re.I)
        if m and cur is not None:
            field = "def" if m.group(1).lower() == "definition" else "pal"
            cur[field] = m.group(2).strip()
            continue
        m = re.match(r"^[*•\-]\s*(.+)$", line)
        if m and not re.match(r"^(Definition|Paliwanag)", m.group(1), re.I):
            name = m.group(1).strip()
            if re.search(r"\buse\s*:", name, re.I):        # "Bicameral? Already done. Use: Blues"
                name = re.split(r"\buse\s*:", name, flags=re.I)[-1].strip()
            if not name or name.endswith("?"):        # "Barista? Skip... Use:" -> real term is next bullet
                cur, field = None, None
                continue
            cur = {"term": name, "cat": cat, "def": "", "pal": ""}
            out.append(cur)
            field = None
            continue
        c = category(line) if len(line) < 70 and not line.endswith("?") and not line.endswith(":") else None
        if c:
            cat, cur, field = c, None, None
            continue
        if field and cur is not None and not line.endswith("?") and not line.endswith(":"):
            cur[field] += " " + line   # wrapped continuation line
    return [t for t in out if t["def"] and t["pal"]]


def cmd_add(files):
    terms = load()
    seen = {key(t["term"]): t["term"] for t in terms}
    stems = {stem(t["term"]): t["term"] for t in terms if stem(t["term"])}
    near = near_overrides()
    added, dup = [], []
    for fn in files:
        for t in parse(open(fn, encoding="utf-8").read()):
            k = key(t["term"])
            other = seen.get(k) or stems.get(stem(t["term"])) or near.get(k)
            if other:
                dup.append((t["term"], other))
                continue
            seen[k] = t["term"]
            if stem(t["term"]):
                stems[stem(t["term"])] = t["term"]
            terms.append(t)
            added.append(t["term"])
    save(terms)
    print(f"Added {len(added)} new terms (total {len(terms)}).")
    if dup:
        print(f"Skipped {len(dup)} duplicates:")
        for a, b in dup:
            print(f"  {a}  (already have: {b})")


# ---------- images ----------
def get(url, as_json=True, tries=12):
    for i in range(tries):
        try:
            b = urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=40).read()
            if as_json:
                j = json.loads(b)
                if "error" in j:
                    raise RuntimeError(j["error"].get("info"))
                return j
            return b
        except Exception as e:
            if getattr(e, "code", None) == 404:
                raise
            print("   retry:", str(e)[:40], url[:90], flush=True)
            time.sleep(min(20 + i * 20, 120))
    raise RuntimeError("giving up on " + url)


def api(host, tries=12, **params):
    params.update(format="json", formatversion=2)
    return get(f"https://{host}/w/api.php?" + urllib.parse.urlencode(params), tries=tries)


def overrides():
    o = {}
    if os.path.exists(OVERRIDES):
        for line in open(OVERRIDES, encoding="utf-8"):
            line = line.strip()
            if line and not line.startswith("#") and "|" in line:
                a, b = line.split("|", 1)
                o[key(a)] = b.strip()
    return o


def lead_images_rest(titles, failed=None):
    """Wikipedia article titles -> lead image file name (Commons images only).
    Uses the REST page summary, which is far less rate-limited than the action API.
    Titles that stay rate-limited go into `failed` (not cached, so the next run tries again)."""
    found = {}
    for t in titles:
        try:
            j = get("https://en.wikipedia.org/api/rest_v1/page/summary/"
                    + urllib.parse.quote(t.replace(" ", "_"), safe=""), tries=3)
        except Exception as e:
            if failed is not None and getattr(e, "code", None) != 404:
                failed.add(t)
            continue
        src = (j.get("originalimage") or {}).get("source", "")
        if "/wikipedia/commons/" in src:
            parts = src.split("?")[0].split("/")
            name = urllib.parse.unquote(parts[-2] if "/thumb/" in src else parts[-1])
            found[t] = "File:" + name.replace("_", " ")
        print("   lookup", t, "->", found.get(t), flush=True)
        time.sleep(4)
    return found


def lead_images(titles, tries=12):
    """Wikipedia article titles -> lead image file name (free images only), 40 titles per request."""
    found = {}
    for i in range(0, len(titles), 40):
        chunk = titles[i:i + 40]
        j = api("en.wikipedia.org", action="query", titles="|".join(chunk), prop="pageimages",
                piprop="name", redirects=1, tries=tries)
        q = j["query"]
        back = {}
        for n in q.get("normalized", []):
            back[n["to"]] = back.get(n["from"], n["from"])
        for r in q.get("redirects", []):
            back[r["to"]] = back.get(r["from"], r["from"])
        for p in q.get("pages", []):
            src = p["title"]
            while src in back and back[src] != src:
                src = back[src]
            if p.get("pageimage"):
                found[src] = "File:" + p["pageimage"].replace("_", " ")
        time.sleep(2)
    return found


def thumb_host(u):
    """Scaled thumbnails come from thumb.wikimedia.org; originals only from upload.wikimedia.org."""
    if "/thumb/" in u:
        return u.replace("upload.wikimedia.org", "thumb.wikimedia.org")
    return u.replace("thumb.wikimedia.org", "upload.wikimedia.org")


def direct_info(f):
    """Thumbnail URL computed from the Commons file name (no API call); credits pending."""
    import hashlib
    name = f[5:].replace(" ", "_")
    h = hashlib.md5(name.encode("utf-8")).hexdigest()
    q = urllib.parse.quote(name)
    ext = name.rsplit(".", 1)[-1].lower()
    tn = "960px-" + q + (".png" if ext == "svg" else ".jpg" if ext in ("tif", "tiff") else "")
    if ext in ("tif", "tiff"):
        tn = "lossy-page1-" + tn
    return {"file": f, "thumb": f"https://thumb.wikimedia.org/wikipedia/commons/thumb/{h[0]}/{h[:2]}/{q}/{tn}",
            "orig": f"https://upload.wikimedia.org/wikipedia/commons/{h[0]}/{h[:2]}/{q}",
            "source": "https://commons.wikimedia.org/wiki/" + urllib.parse.quote(f.replace(" ", "_")),
            "author": "see source", "license": "see source", "pending": True}


def file_info(files, tries=12):
    info = {}
    for i in range(0, len(files), 40):
        j = api("commons.wikimedia.org", action="query", titles="|".join(files[i:i + 40]),
                prop="imageinfo", iiprop="url|extmetadata|mime", iiurlwidth=960, tries=tries)
        norm = {n["to"]: n["from"] for n in j["query"].get("normalized", [])}
        for p in j["query"].get("pages", []):
            if not p.get("imageinfo"):
                continue
            ii = p["imageinfo"][0]
            m = ii.get("extmetadata", {})
            g = lambda k: re.sub(r"\s+", " ", re.sub("<[^>]+>", "", m.get(k, {}).get("value", ""))).strip()
            rec = {"file": p["title"], "thumb": thumb_host(ii.get("thumburl", "")),
                   "source": ii.get("descriptionurl", ""), "author": g("Artist")[:100] or "Unknown",
                   "license": g("LicenseShortName") or "see source"}
            info[p["title"]] = rec
            info[norm.get(p["title"], p["title"])] = rec
        time.sleep(2)
    return info


def save_pic(data, path):
    from PIL import Image
    im = Image.open(io.BytesIO(data))
    if im.mode in ("RGBA", "LA", "P"):
        im = im.convert("RGBA")
        bg = Image.new("RGB", im.size, "white")
        bg.paste(im, mask=im.split()[-1])
        im = bg
    im = im.convert("RGB")
    im.thumbnail((800, 800), Image.LANCZOS)
    im.save(path, quality=82, optimize=True)


def candidates(term, ov):
    if key(term) in ov:
        return [ov[key(term)]]
    base = re.sub(r"\s*\(.*?\)\s*", " ", term).strip()
    c = [base, base[:1].upper() + base[1:].lower()]
    m = re.search(r"\((.*?)\)", term)
    if m:
        c.append(m.group(1))
    return list(dict.fromkeys(c))


def cmd_images(redo=()):
    terms = load()
    redo = {key(r) for r in redo}
    for t in terms:
        if key(t["term"]) in redo:
            t.pop("img", None)
    todo = [t for t in terms if not t.get("img")]
    if not todo:
        print("Every term already has a photo.")
        return
    os.makedirs(PICS, exist_ok=True)
    ov = overrides()
    want = {}
    for t in todo:
        want[t["term"]] = candidates(t["term"], ov)
    direct = {term: c[0] for term, c in want.items() if c[0].startswith("File:")}
    articles = sorted({c for term, cs in want.items() if term not in direct for c in cs})
    cache = json.load(open(CACHE)) if os.path.exists(CACHE) else {"leads": {}, "info": {}}
    need = [a for a in articles if a not in cache["leads"]]
    failed = set()
    while need:  # 40 titles per action-API call when allowed, else one through the REST summary
        part = need[:40]
        try:
            got = lead_images(part, tries=1)
        except Exception:
            part = need[:1]
            got = lead_images_rest(part, failed)
        for a in part:
            if a not in failed:
                cache["leads"][a] = got.get(a)
        need = need[len(part):]
        json.dump(cache, open(CACHE, "w"))
    leads = {a: cache["leads"][a] for a in articles if cache["leads"].get(a)}
    chosen = {}
    for term, cs in want.items():
        if term in direct:
            chosen[term] = direct[term]
            continue
        for c in cs:
            if c in leads:
                chosen[term] = leads[c]
                break
    files = sorted(set(chosen.values()))
    need = [f for f in files if f not in cache["info"]]
    for i in range(0, len(need), 20):
        part = need[i:i + 20]
        try:
            got = file_info(part, tries=2)
        except Exception:
            print("   Commons info is rate-limited; using direct thumbnails (credits filled in later)", flush=True)
            break
        for f in part:
            cache["info"][f] = got.get(f)
        json.dump(cache, open(CACHE, "w"))
    info = {f: cache["info"][f] or direct_info(f) for f in files if f in cache["info"]}
    for f in files:
        if f not in info:
            info[f] = direct_info(f)
    missing = []
    for t in todo:
        f = chosen.get(t["term"])
        rec = info.get(f) if f else None
        if not rec or not rec["thumb"]:
            missing.append(t["term"])
            continue
        name = slug(t["term"]) + ".jpg"
        if any(o is not t and (o.get("img") or {}).get("pic") == name for o in terms):
            # e.g. "Cortex (Plant)" next to "Cortex (Cerebral Cortex)": keep the bracket in the name
            name = re.sub(r"[^a-z0-9]+", "-", t["term"].lower()).strip("-") + ".jpg"
        try:
            try:
                data = get(rec["thumb"], as_json=False, tries=4)
            except Exception:
                if not rec.get("orig"):
                    raise
                data = get(rec["orig"], as_json=False, tries=4)  # small originals have no 960px thumb
            for attempt in range(3):
                try:
                    save_pic(data, os.path.join(PICS, name))
                    break
                except Exception:
                    if attempt == 2:
                        raise
                    time.sleep(15)  # a rate-limit page instead of the picture: wait and fetch again
                    data = get(rec["thumb"], as_json=False, tries=4)
        except Exception as e:
            print("  could not save", t["term"], e)
            missing.append(t["term"])
            continue
        t["img"] = {"pic": name, "file": rec["file"], "author": rec["author"],
                    "license": rec["license"], "source": rec["source"]}
        if rec.get("pending"):
            t["img"]["pending"] = True
        print(f"  {t['term']}  ->  {rec['file']}  ({rec['license']})", flush=True)
        save(terms)
        time.sleep(1.5)
    save(terms)
    if missing:
        print("No photo found for:", ", ".join(missing))
        print("Add them to data/image_overrides.txt and run images again.")


# ---------- outputs ----------
def jstr(s):
    return json.dumps(s, ensure_ascii=False)


def cmd_gen():
    terms = load()
    rows = []
    for t in terms:
        im = t.get("img") or {}
        rows.append("        {" + ", ".join(jstr(x) for x in [
            t["term"], t["cat"], t.get("emoji", ""), t["def"], t["pal"],
            im.get("author", ""), im.get("license", ""), im.get("source", ""), im.get("pic", "")]) + "}")
    src = ("package com.wikiterms.flashcards;\n\n"
           "/** Generated by tools/flashcards.py from data/terms.json. Do not edit by hand.\n"
           " *  {term, category (s/c/p), emoji, definition, paliwanag, photo author, photo license, photo source page, photo file} */\n"
           "final class Terms {\n    static final String[][] A = {\n" + ",\n".join(rows) + "\n    };\n}\n")
    open(JAVA, "w", encoding="utf-8").write(src)
    n = sum(1 for t in terms if t.get("img"))
    print(f"Wrote {len(terms)} terms ({n} with photos) to {os.path.relpath(JAVA, ROOT)}")


def cmd_credits():
    """Fill in author and license for photos downloaded while the Commons API was rate-limited."""
    terms = load()
    todo = [t for t in terms if (t.get("img") or {}).get("pending")]
    files = sorted({t["img"]["file"] for t in todo})
    print(f"{len(todo)} photos need credits ({len(files)} files).")
    for i in range(0, len(files), 20):
        got = file_info(files[i:i + 20])
        for t in todo:
            rec = got.get(t["img"]["file"])
            if rec:
                t["img"].update(author=rec["author"], license=rec["license"], source=rec["source"])
                t["img"].pop("pending", None)
        save(terms)
    left = [t["term"] for t in terms if (t.get("img") or {}).get("pending")]
    print("Still pending:", ", ".join(left) if left else "none")


def cmd_sheet(out, start=0, count=60):
    from PIL import Image, ImageDraw
    terms = load()[start:start + count]
    cols = 6
    sheet = Image.new("RGB", (cols * 260, ((len(terms) + cols - 1) // cols) * 230), "gray")
    for i, t in enumerate(terms):
        tile = Image.new("RGB", (260, 230), "white")
        p = os.path.join(PICS, (t.get("img") or {}).get("pic", "-"))
        if os.path.exists(p):
            im = Image.open(p)
            im.thumbnail((256, 200))
            tile.paste(im, ((260 - im.width) // 2, 0))
        ImageDraw.Draw(tile).text((4, 210), f"{start + i} {t['term'][:36]}", fill="black")
        sheet.paste(tile, ((i % cols) * 260, (i // cols) * 230))
    sheet.save(out)


if __name__ == "__main__":
    a = sys.argv[1:]
    if not a:
        print(__doc__)
    elif a[0] == "add":
        cmd_add(a[1:])
    elif a[0] == "images":
        cmd_images(a[a.index("--redo") + 1:] if "--redo" in a else ())
    elif a and a[0] == "credits":
        cmd_credits()
    elif a[0] == "gen":
        cmd_gen()
    elif a[0] == "sheet":
        cmd_sheet(a[1], int(a[2]) if len(a) > 2 else 0, int(a[3]) if len(a) > 3 else 60)
    else:
        print(__doc__)
