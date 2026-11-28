"""Temporary: check which book types the series books endpoint serves."""
import json

import requests

BASE = "https://www.dcuniverseinfinite.com"
API = BASE + "/api"
s = requests.Session()
s.headers.update({
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
    "Referer": BASE + "/", "Origin": BASE, "x-consumer-key": "DA59dtVXYLxajktV",
})


def find_series(q):
    body = {"page": 1, "per_page": 5, "document_types": ["comicseries"], "q": q,
            "filters": {"comicseries": {}}, "apply_transform": True}
    recs = next(iter(s.post(API + "/search_proxy/1/search", json=body, timeout=30).json().get("records", {}).values()), [])
    for r in recs:
        print(f"  found: {r.get('title')} {r.get('uuid')} books={r.get('books_count')} issues={r.get('issue_count')}")
    return recs


for q in ["Batman (2016-)", "Watchmen"]:
    print(f"\n### {q}")
    recs = find_series(q)
    if not recs:
        continue
    rec = recs[0]
    uuid = rec["uuid"]
    for t in ["", "issue", "collected", "collection", "collections", "trade", "tpb", "graphic_novel",
              "graphic-novel", "omnibus", "hardcover", "annual", "special", "all", "book", "volume"]:
        path = f"/comics/1/series/{uuid}/books" + (f"/{t}" if t else "") + "?page=1&trans=en"
        r = s.get(API + path, timeout=30)
        info = ""
        if r.status_code == 200:
            try:
                j = r.json()
                vals = j.get("values", []) if isinstance(j, dict) else []
                types = sorted({str(v.get("book_type") or v.get("type") or v.get("format")) for v in vals})
                info = f"total={j.get('total')} pages={j.get('num_pages')} types={types} first={[v.get('title') for v in vals[:3]]}"
                if vals and t in ("", "collected"):
                    info += f"\n      book keys: {sorted(vals[0].keys())}"
            except Exception as e:
                info = f"non-json {r.text[:100]}"
        print(f"  {r.status_code} books/{t or '(none)'}: {info}")
    r = s.get(f"{API}/comics/1/series/{uuid}/?trans=en", timeout=30)
    j = r.json()
    print("  series keys:", sorted(j.keys()))
    for k, v in j.items():
        if any(w in k for w in ("book", "count", "type", "collect")):
            print(f"    {k}: {json.dumps(v)[:200]}")
