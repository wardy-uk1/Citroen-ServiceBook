#!/usr/bin/env python3
"""Save raw copies of a few workshop-manuals.com pages (politely: one at a time, 1 s apart)
so the app's page reader can be written against the real markup."""
import re, sys, time, urllib.request, urllib.parse, os, json

BASE = "https://workshop-manuals.com"
UA = "ServiceBook-sampler/1.0 (+https://github.com/wardy-uk1/Citroen-ServiceBook)"
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
seeds = [
    "/assets/css/site.css?v=20261216w", "/assets/logos/citroen.svg", "/assets/logos/ford.svg",
    "/assets/images/cars/ford-bronco-400.webp",
    "/citroen/c4_picasso_b78_2013_2018/fullindex/chapter-1/", "/ford/contour/v6-153_2.5l_dohc/fullindex/chapter-2/",
    "/citroen/c4_picasso_b78_2013_2018/fullindex/?q=timing", "/search/?q=focus", "/ford/ranger/",
    "/citroen/c4_picasso_b78_2013_2018/assets/b1bb0vtd.jpg",
    "/", "/aboutus/", "/ford/", "/ford/contour/", "/ford/contour/v6-153_2.5l_dohc/fullindex/",
    "/ford/contour/v6-153_2.5l_dohc/engine_cooling_and_exhaust/engine/compression_check/system_information/specifications/",
    "/citroen/", "/citroen/c4_picasso/", "/citroen/c4_picasso_2006_2013/fullindex/",
    "/ford/Fiesta_1996_08.1995-02.2002/", "/bmw/", "/sitemap-core.xml",
    "/search?q=timing+belt", "/search/?q=timing+belt",
]
done, index = set(), []

def get(path):
    url = urllib.parse.urljoin(BASE, path)
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "text/html,*/*"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.geturl(), r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return url, e.code, dict(e.headers), e.read()
    except Exception as e:
        return url, 0, {}, str(e).encode()

def save(path):
    if path in done or len(done) >= 45: return None
    done.add(path)
    final, status, headers, body = get(path)
    name = re.sub(r"[^A-Za-z0-9._-]+", "_", path.strip("/") or "home")[:150] + ".html"
    open(os.path.join(OUT, name), "wb").write(body)
    index.append({"path": path, "final": final, "status": status, "bytes": len(body), "file": name,
                  "type": headers.get("Content-Type"), "cache": headers.get("Cache-Control")})
    print(status, len(body), path, "->", final)
    time.sleep(1)
    return body.decode("utf-8", "replace")

for s in seeds:
    html = save(s)
    if not html: continue
    links = [l for l in re.findall(r'href="(/[^"#?]*)"', html) if not l.startswith(("/assets", "/cdn-cgi"))]
    # follow a couple of deeper links from manual pages to see chapter / section / page markup
    if "fullindex" in s or s.endswith("/specifications/"):
        for l in [l for l in links if l.count("/") >= 5][:6]:
            save(l)
    if s in ("/citroen/c4_picasso/", "/ford/contour/"):
        for l in [l for l in links if "fullindex" in l][:2]:
            sub = save(l)
            if sub:
                for l2 in [x for x in re.findall(r'href="(/[^"#?]*)"', sub) if x.count("/") >= 4 and "fullindex" not in x][:3]:
                    save(l2)
json.dump(index, open(os.path.join(OUT, "index.json"), "w"), indent=1)
