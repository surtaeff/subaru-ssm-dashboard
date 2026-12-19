#!/usr/bin/env python3
"""
Checks that every pack in the APK's catalog can be fetched and is what the catalog says (size and sha256), before the
APK that carries the catalog goes out. Reads only.

  python3 tools/packs/verify_release.py                 # each file from the catalog's base URL (the «packs» release)
  python3 tools/packs/verify_release.py --dir build/packs   # the files built locally, before the upload (the packs
                                                          # hosted elsewhere, the speech models, are skipped there)

Exit 1 when one is missing or differs: then the APK must not be released (its bodies would never download).
"""
import argparse, hashlib, json, os, sys, urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
CATALOG = os.path.join(REPO, 'app/src/main/assets/packs/catalog.json')


def digest(stream):
    h, n = hashlib.sha256(), 0
    while True:
        b = stream.read(1 << 16)
        if not b:
            return h.hexdigest(), n
        h.update(b)
        n += len(b)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dir')
    ap.add_argument('--catalog', default=CATALOG)
    a = ap.parse_args()
    cat = json.load(open(a.catalog, encoding='utf8'))
    bad = 0
    for p in cat['packs']:
        urls = p.get('urls') or [cat['base'] + p['file']]
        if a.dir and p.get('urls'):
            # hosted elsewhere (tools/packs/external.json): nothing of it is built here, only the online check reads it
            print(f'online  {p["file"]}: hosted at {urls[0]}, checked without --dir')
            continue
        try:
            if a.dir:
                with open(os.path.join(a.dir, p['file']), 'rb') as f:
                    sha, n = digest(f)
            else:
                req = urllib.request.Request(urls[0], headers={'User-Agent': 'carpulse-release-check'})
                with urllib.request.urlopen(req, timeout=60) as r:
                    sha, n = digest(r)
        except Exception as e:
            print(f'MISSING {p["file"]}: {e}')
            bad += 1
            continue
        if sha != p['sha256'] or n != p['size']:
            print(f'WRONG   {p["file"]}: {n} B sha {sha[:12]}, the catalog says {p["size"]} B sha {p["sha256"][:12]}')
            bad += 1
        else:
            print(f'ok      {p["file"]} ({n / 1048576:.1f} MB)')
    if bad:
        sys.exit(f'{bad} of {len(cat["packs"])} packs are not right')
    print(f'all {len(cat["packs"])} packs ok')


if __name__ == '__main__':
    main()
