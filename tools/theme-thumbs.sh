#!/bin/bash
# The built-in themes' pictures for the theme sheet (ThemeThumbs): each theme put on the debug build in the emulator,
# the home screen with demo data at 1280×720, scaled to 320×180 webp into app/src/main/assets/theme-thumbs/<id>.webp.
# Run it again when a theme's look changes or one is added (ThemeThumbsTest checks every theme has its picture).
#
#   tools/theme-thumbs.sh [apk]      (an emulator at 1280×720 as -s $SERIAL, default emulator-5554)
#
# The app's settings are put aside for the run (a fresh set, so every picture has the default screen and accent) and
# put back byte for byte after it.
set -u
cd "$(dirname "$0")/.." || exit 1
ADB=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}
S="-s ${SERIAL:-emulator-5554}"
PKG=kg.forester.sg
OUT=app/src/main/assets/theme-thumbs
APK=${1:-app/build/outputs/apk/debug/$(ls app/build/outputs/apk/debug/ 2>/dev/null | grep '\.apk$' | head -1)}
MAX=40960
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$OUT"

# the ids, in the order of Palette.all
IDS=$(python3 -I - app/src/main/java/kg/forester/sg/ui/Palette.kt <<'EOF'
import re, sys
s = open(sys.argv[1], encoding="utf-8").read()
ids = dict(re.findall(r'val (\w+) = Palette\(\s*"([a-z_]+)"', s))
order = re.search(r'val all = listOf\(([^)]*)\)', s).group(1)
print(" ".join(ids[n.strip()] for n in order.split(",")))
EOF
)
[ -n "$IDS" ] || { echo "no theme ids found"; exit 1; }
echo "themes: $IDS"

size=$($ADB $S shell wm size | tail -1 | tr -d '\r' | awk '{print $NF}')
[ "$size" = "1280x720" ] || { echo "the emulator is $size, 1280x720 is needed (wm size 1280x720)"; exit 1; }

# the settings aside
$ADB $S shell run-as $PKG cat shared_prefs/settings.xml > "$TMP/settings.xml" 2>/dev/null
[ -f "$APK" ] && $ADB $S install -r "$APK" | tail -1
$ADB $S shell am force-stop $PKG
# a fresh set past the first start's questions and tips (the screen size, the hold-to-edit line), so only the theme differs
cat > "$TMP/blank.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="setupDone" value="true" />
    <boolean name="inchesAsked" value="true" />
    <boolean name="scaleMigrated" value="true" />
    <boolean name="scaleResetNotice" value="false" />
    <boolean name="homeTipSeen" value="true" />
</map>
XML
$ADB $S exec-in run-as $PKG sh -c "cat > /data/data/$PKG/shared_prefs/settings.xml" < "$TMP/blank.xml"

start() { $ADB $S shell am start -n $PKG/.MainActivity --ez skipSetup true --ez demo true "$@" > /dev/null 2>&1; }
first=1
for id in $IDS; do
  if [ $first = 1 ]; then start --es uiTheme "$id" --es openscreen Home; sleep 18; first=0
  else start --es uiTheme "$id" --es openscreen Home; sleep 5; fi
  $ADB $S exec-out screencap -p > "$TMP/$id.png"
  q=80
  while :; do
    if command -v cwebp > /dev/null; then cwebp -quiet -q $q -resize 320 180 "$TMP/$id.png" -o "$OUT/$id.webp"
    else ffmpeg -loglevel error -y -i "$TMP/$id.png" -vf scale=320:180 -c:v libwebp -quality $q "$OUT/$id.webp"; fi
    n=$(wc -c < "$OUT/$id.webp")
    [ "$n" -le $MAX ] || [ $q -le 40 ] && break
    q=$((q - 10))
  done
  echo "$id: $n bytes (q $q)"
done

# the settings back
$ADB $S shell am force-stop $PKG
if [ -s "$TMP/settings.xml" ]; then
  $ADB $S exec-in run-as $PKG sh -c "cat > /data/data/$PKG/shared_prefs/settings.xml" < "$TMP/settings.xml"
  $ADB $S exec-out run-as $PKG cat shared_prefs/settings.xml > "$TMP/after.xml"
  cmp -s "$TMP/settings.xml" "$TMP/after.xml" && echo "settings restored, identical" || echo "SETTINGS RESTORE DIFFERS"
else
  $ADB $S exec-in run-as $PKG sh -c "rm -f /data/data/$PKG/shared_prefs/settings.xml" < /dev/null
fi
