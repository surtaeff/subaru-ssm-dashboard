#!/usr/bin/env python3
"""
Builds CarPulse's content packs (carpulse-handoff/specs/addons.md, section 8) from packs-src/:

  * one deterministic zip per pack (entries sorted, STORED, fixed times), named <id>-<first 12 of its sha256>.zip, so a
    file an older APK points to is never replaced on the «packs» release;
  * app/src/main/assets/packs/catalog.json, the list the APK carries with each file's size and sha256 (the APK's
    signature vouches for it; the downloader refuses anything else) and the sha256 of the source tree it was built from
    (PackCatalogTest fails when packs-src changed and the catalog wasn't rebuilt);
  * app/src/main/assets/car_thumbs/<id>.webp, each body's straight rear frame: the model chooser shows it before the
    body is downloaded;
  * the colour screens' firmware (hardware/usbscreen/bin, where build-bin.sh writes it): one file pack per image,
    usbfw_<board>[_pre3]-<sha12>.bin, left out of the APK (app/build.gradle.kts) unless -PbundlePacks=true;
  * the packs hosted elsewhere (tools/packs/external.json, the speech models on the «voice-model» release): copied into
    the catalog as they are, with their own addresses, so the one installer fetches and checks them too.

  python3 tools/packs/build_packs.py            # into build/packs/, then upload those files to the «packs» release
  python3 tools/packs/build_packs.py --check    # nothing written: exit 1 if the catalog or the thumbnails are stale

Everything is deterministic: the same packs-src gives byte-identical zips, the same names and the same catalog.
"""
import argparse, hashlib, io, json, os, re, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(REPO, 'packs-src')
ASSETS = os.path.join(REPO, 'app/src/main/assets')
CATALOG = os.path.join(ASSETS, 'packs/catalog.json')
THUMBS = os.path.join(ASSETS, 'car_thumbs')
VIEWER = os.path.join(REPO, 'app/src/main/java/kg/forester/sg/ui/CarViewer.kt')
SCREENS = os.path.join(REPO, 'app/src/main/java/kg/forester/sg/data/UsbScreen.kt')
FIRMWARE = os.path.join(REPO, 'hardware/usbscreen/bin')
EXTERNAL = os.path.join(HERE, 'external.json')
BASE = 'https://github.com/surtaeff/subaru-ssm-dashboard/releases/download/packs/'
STAMP = (1980, 1, 1, 0, 0, 0)

ENGINES = {
    'engine_ej_t': 'Мотор EJ турбо в 3D',
    'engine_ej_na': 'Мотор EJ атмосферный в 3D',
    'engine_fa': 'Мотор FA/FB в 3D',
}


def sha256(b):
    return hashlib.sha256(b).hexdigest()


def files_of(root):
    """Relative paths under root, sorted, hidden files left out."""
    out = []
    for d, dirs, names in os.walk(root):
        dirs[:] = sorted(x for x in dirs if not x.startswith('.'))
        for n in names:
            if n.startswith('.'):
                continue
            out.append(os.path.relpath(os.path.join(d, n), root).replace(os.sep, '/'))
    return sorted(out)


def tree_digest(root):
    """What PackCatalogTest recomputes: sha256 over "path\\0sha256(file)\\n" of every file, sorted by path."""
    h = hashlib.sha256()
    for rel in files_of(root):
        with open(os.path.join(root, rel), 'rb') as f:
            h.update((rel + '\0' + sha256(f.read()) + '\n').encode('utf8'))
    return h.hexdigest()


def make_zip(root):
    bo = io.BytesIO()
    with zipfile.ZipFile(bo, 'w', zipfile.ZIP_STORED) as z:
        for rel in files_of(root):
            zi = zipfile.ZipInfo(rel, STAMP)
            zi.compress_type = zipfile.ZIP_STORED
            zi.create_system = 0
            zi.external_attr = 0
            with open(os.path.join(root, rel), 'rb') as f:
                z.writestr(zi, f.read())
    return bo.getvalue()


def body_titles():
    """CarModels3d's names ("SH" to "Forester SH") straight from the Kotlin list, so the two never disagree."""
    src = open(VIEWER, encoding='utf8').read()
    block = src[src.index('val CarModels3d'):]
    block = block[:block.index('\n)')]
    return {m.group(1).lower(): m.group(2) for m in re.finditer(r'"(\w+)" to "([^"]+)"', block)}


def packs():
    titles = body_titles()
    out = []
    for name in sorted(os.listdir(SRC)):
        root = os.path.join(SRC, name)
        if not os.path.isdir(root) or name.startswith('.'):
            continue
        if name.startswith('car_'):
            model = name[len('car_'):]
            if model not in titles:
                sys.exit(f'{name}: no such model in CarModels3d ({VIEWER})')
            out.append(dict(id=name, group='body', addon='car3d', title='Кузов ' + titles[model], probe='meta.json', root=root))
        elif name.startswith('engine_'):
            out.append(dict(id=name, group='engine', addon='car3d', title=ENGINES.get(name, name), probe='anchors.json', root=root))
        elif name == 'boards3d':
            out.append(dict(id=name, group='boards3d', addon='sensorbox', title='Платы SensorBox в 3D', probe='nano/meta.json', root=root))
        else:
            sys.exit(f'packs-src/{name}: unknown kind of pack')
    return out


def screen_titles():
    """ScreenModel's names ("ws_amoled_18" to "Waveshare ESP32-S3 AMOLED 1,8\"") straight from the Kotlin enum."""
    src = open(SCREENS, encoding='utf8').read()
    block = src[src.index('enum class ScreenModel'):]
    block = block[:block.index('\n    ;')]
    kt = r'"((?:[^"\\]|\\.)*)"'
    return {m.group(1): m.group(2).replace('\\"', '"') for m in re.finditer(r'\b[A-Z0-9_]+\(' + kt + ', ' + kt, block)}

def firmware():
    """One file pack per image in hardware/usbscreen/bin: usbscreen-<board>.bin and a P4's usbscreen-<board>-pre3.bin."""
    titles = screen_titles()
    out = []
    for name in sorted(os.listdir(FIRMWARE)):
        m = re.fullmatch(r'usbscreen-([a-z0-9_]+?)(-pre3)?\.bin', name)
        if not m:
            continue
        board, pre3 = m.group(1), bool(m.group(2))
        if board not in titles:
            sys.exit(f'{name}: no such board in ScreenModel ({SCREENS})')
        with open(os.path.join(FIRMWARE, name), 'rb') as f:
            b = f.read()
        sha = sha256(b)
        pid = 'usbfw_' + board + ('_pre3' if pre3 else '')
        title = 'Прошивка: ' + titles[board] + (', чип до ревизии 3' if pre3 else '')
        out.append((dict(
            id=pid, group='usbscreen_fw', addon='usb_screen', title=title, file=f'{pid}-{sha[:12]}.bin', format='file',
            strip=0, size=len(b), unpacked=len(b), files=1, sha256=sha, dir='packs/' + pid,
            asset='usbscreen/bin/' + name, probe='', tree='',
        ), b))
    return out

def external():
    """The packs hosted elsewhere, as tools/packs/external.json writes them (nothing of theirs is built here)."""
    if not os.path.isfile(EXTERNAL):
        return []
    return json.load(open(EXTERNAL, encoding='utf8'))

def thumb(root):
    meta = json.load(open(os.path.join(root, 'meta.json'), encoding='utf8'))
    frame = meta.get('driveFrame', 0)
    with open(os.path.join(root, 'car_%03d.webp' % frame), 'rb') as f:
        return f.read()


def build():
    entries, blobs, thumbs = [], {}, {}
    for p in packs():
        root = p.pop('root')
        z = make_zip(root)
        sha = sha256(z)
        names = files_of(root)
        file = f"{p['id']}-{sha[:12]}.zip"
        entries.append(dict(
            id=p['id'], group=p['group'], addon=p['addon'], title=p['title'], file=file, format='zip', strip=0,
            size=len(z), unpacked=sum(os.path.getsize(os.path.join(root, n)) for n in names), files=len(names),
            sha256=sha, dir='packs/' + p['id'], asset=p['id'], probe=p['probe'], tree=tree_digest(root),
        ))
        blobs[file] = z
        if p['group'] == 'body':
            thumbs[p['id'] + '.webp'] = thumb(root)
    for e, b in firmware():
        entries.append(e)
        blobs[e['file']] = b
    entries.extend(external())
    catalog = json.dumps(dict(v=1, base=BASE, packs=entries), ensure_ascii=False, indent=1) + '\n'
    return catalog, blobs, thumbs


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=os.path.join(REPO, 'build/packs'))
    ap.add_argument('--check', action='store_true')
    a = ap.parse_args()
    catalog, blobs, thumbs = build()
    if a.check:
        stale = []
        if not os.path.isfile(CATALOG) or open(CATALOG, encoding='utf8').read() != catalog:
            stale.append(CATALOG)
        for n, b in thumbs.items():
            f = os.path.join(THUMBS, n)
            if not os.path.isfile(f) or open(f, 'rb').read() != b:
                stale.append(f)
        if stale:
            print('stale, run tools/packs/build_packs.py:\n  ' + '\n  '.join(stale))
            sys.exit(1)
        print(f'ok: {len(blobs)} packs, catalog up to date')
        return
    os.makedirs(a.out, exist_ok=True)
    for n, b in blobs.items():
        with open(os.path.join(a.out, n), 'wb') as f:
            f.write(b)
    with open(os.path.join(a.out, 'SHA256SUMS'), 'w') as f:
        for n, b in sorted(blobs.items()):
            f.write(f'{sha256(b)}  {n}\n')
    os.makedirs(os.path.dirname(CATALOG), exist_ok=True)
    with open(CATALOG, 'w', encoding='utf8') as f:
        f.write(catalog)
    os.makedirs(THUMBS, exist_ok=True)
    for n, b in thumbs.items():
        with open(os.path.join(THUMBS, n), 'wb') as f:
            f.write(b)
    total = sum(len(b) for b in blobs.values())
    print(f'{len(blobs)} packs, {total / 1048576:.1f} MB in {a.out}; catalog {CATALOG}; {len(thumbs)} thumbnails')


if __name__ == '__main__':
    main()
