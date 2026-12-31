#!/usr/bin/env python3
"""
Builds the base of the pre-1999 Subaru engine units that speak SSM1 (the old Select Monitor protocol, 1953 baud):

  app/src/main/assets/ssm1_engine.json

  {"source": "...",
   "mbs":  {"MB_VB": {"en": "Battery voltage", "unit": "V", "f": "*8/100", "p": 1}, ...},
   "dtcs": {"DTC_11": {"code": "11", "en": "Crank angle sensor"}, ...},
   "roms": [{"b1": 114, "b2": 37, "from": 16, "to": 31, "name": "...", "src": "FreeSSM",
             "mb": {"MB_VB": 4149, ...},
             "dc": [{"cur": 2950, "mem": 2946, "bits": {"8": "DTC_11", ...}}],
             "clear": [4246, 0],
             "seen": ["31", "45"], "area": [[95, 100], [102, 107]]}, ...]}

"seen" and "area" are of the units whose code bytes were found on a car, not in a table (SEEN_DC).


A ROM id is three bytes. A unit matches a "roms" entry when its first two bytes are b1 b2 and the third is within
from..to. Formulas ("f") are FreeSSM's: operators applied strictly left to right, operands may be signed ("*-64").
Bit numbers in "bits" are FreeSSM's, 1..8, bit n = mask 1 << (n - 1).

Sources (facts only: addresses, scalings, code numbers; credited on the screen):
  - FreeSSM, definitions/SSM1defs_Engine.xml (GPL-3.0), pinned to FREESSM_COMMIT: L-series/XT, SVX, early Legacy
    (EJ20G/EJ22) units with their measuring blocks, trouble code bits and the clear-memory address.
  - SelectMonitor.ini 1.1.0 (2008, JECSScan / SelectMonitor, the values contributed and tested by owners), as kept in
    silver13/Subaru_SSM1_arduino_display at SILVER13_COMMIT: WRX/STi 1994-96 (7440xx), Impreza GT 1997-98 and JDM
    GC8 STi 1997-98 (A30113), Forester 1999 EDM (A30117), early Legacy and SVX. The A301xx map was confirmed on a JDM
    GC8 STi 1997 by P1kachu/ssm1-gc8. The ini has no scalings: the FreeSSM ones of the same values are used, and
    pressures (their scaling is not known) are left out, but for the A301xx (INI_FAMILY_MB). The ini has no trouble codes
    either: those of the A301xx come from maps of a car's unit (SEEN_DC).

Run with `python3 -I`:

  python3 -I tools/ssm1/build_ssm1.py --freessm /path/to/SSM1defs_Engine.xml --ini /path/to/SelectMonitor.ini
"""

import argparse
import json
import re
import xml.etree.ElementTree as ET
from pathlib import Path

FREESSM_COMMIT = "1a0fa0934581b3383adfd2722050503695ca9dab"
SILVER13_COMMIT = "dd493d9a14ac63fc8ff830e4c26dc27a37c0e4cf"

OUT = Path(__file__).resolve().parents[2] / "app/src/main/assets/ssm1_engine.json"

# SelectMonitor.ini parameter -> FreeSSM measuring block (the scaling comes from that block)
INI_MB = {
    "BatteryVoltage": "MB_VB",
    "VehicleSpeed": "MB_VSP",
    "EngineSpeed": "MB_EREV",
    "CoolantTemp": "MB_TW",
    "IgnitionAdvance": "MB_ADVS",
    "AirflowSensor": "MB_QA",
    "EngineLoad": "MB_LDATA",
    "ThrottlePosition": "MB_THV",
    "InjectorPulseWidth": "MB_TIM",
    "ISUDutyValve": "MB_ISC",
    "O2Average": "MB_O2_R",
    "O2Minimum": "MB_O2_Rmin",
    "O2Maximum": "MB_O2_Rmax",
    # FreeSSM's -128/4 is of other units: an A30113 (2026-12-30) sends 0 almost always, 0-2 at most, which read as -32 deg
    "KnockCorrection": "MB_RTRDRAW",
    "AFCorrection": "MB_ALPHA_R",
    "BoostSolenoidDutyCycle": "MB_WGC",
}

# The pressures of the family whose map was confirmed on a car: the ini gives an address and no scaling, P1kachu/ssm1-gc8
# prints the byte as it is. By a ride of an A30113 (EJ20G, 2026-12-30) the manifold's is relative to the atmosphere, 128 the
# zero: 128 for 45 s with the ignition on and the engine off, 74 at idle, 51 on the overrun, 176 at the peak where the car's
# own boost gauge showed 0.5 bar. A step is 8 mmHg (1.0666 kPa): the atmosphere's stood at 94 = 752 mmHg on a day of 754,
# and the peak comes to 0.51 bar. The 1 kPa of SSM2's pair (x*37/255 psi) would make that day a 705 mmHg.
# Two more values of that family don't fit FreeSSM's scalings of other units (a ride of an A30113 with an EJ20G,
# 2026-12-30, 360 s with pulls):
# - the airflow is no sensor voltage: 0 with the engine off, 8 at idle, 255 from 4700 rpm at full throttle, and all the
#   way in proportion to revs x injection time (within 10 %), where a hot wire gives about 1 V at idle and a curve.
#   What a step is worth in g/s isn't known;
# - the lambda probe's average read up to 1.62 V by the /50, which no zirconia probe gives, while its maximum stayed at
#   0.72-0.90 V by the same /50. FreeSSM has the SVX's average at half the step of its maximum (*5/512 and *5/256):
#   so read, the full-throttle average is 0.65-0.79 V, under its maximum as it must be.
INI_FAMILY = "A301"
INI_FAMILY_MB = {"ManifoldPressure": "MB_MAPREL", "AtmosphericPressure": "MB_BAROKPA", "AirflowSensor": "MB_QARAW",
                 "O2Average": "MB_O2_R_JECS"}

# Where the A301xx keep their trouble codes, by maps of an A30113's first page on a car (2026-12-31). The pressure sensor
# unplugged, code 45 by the lamp: 0x0061 and 0x0068 got bit 5. The throttle sensor unplugged, 31 by the lamp: 0x005F and
# 0x0066 got bit 5, and the first of them lost it with the plug back on. So the byte of now is 7 below the one of the
# memory, and 45 and 31 have the bits they have in FreeSSM's 7234xx and 7334xx («2.0 TURBO»): the other codes of those two
# bytes are taken from there, and only those in "seen" have been seen on a car. The third byte of the 7234xx (11 to 17) is
# not found: the order of the bytes is another one here, so its codes are not listed. "area": what looks like code bytes,
# a bit there outside the table counts, and is told as unknown.
SEEN_DC = {"A301": {
    "dc": [
        {"cur": 0x5F, "mem": 0x66, "bits": {"1": "DTC_21", "2": "DTC_22", "3": "DTC_23_QA", "4": "DTC_24", "5": "DTC_31",
                                            "6": "DTC_32", "7": "DTC_33", "8": "DTC_35"}},
        {"cur": 0x61, "mem": 0x68, "bits": {"1": "DTC_57", "2": "DTC_42", "3": "DTC_43_ACCSW", "4": "DTC_44", "5": "DTC_45",
                                            "6": "DTC_49_SYS_ERR", "7": "DTC_51", "8": "DTC_52"}},
    ],
    "seen": ["31", "45"], "area": [[0x5F, 0x64], [0x66, 0x6B]],
}}

# the ini's ROM ids that FreeSSM already covers with its own (fuller) data: FreeSSM wins
INI_SKIP_PREFIX = {"7225"}

# switch bytes, not values: FreeSSM 72 34 has its switch blocks at 0x1343-0x1345 (0x1344: radiator fan, fuel pump,
# knock signal), and the ini's own notes say so of 744014's «BoostSolenoidDutyCycle» there ("probably not correct
# address", 744011: "this is the switches address"). It was shown as wastegate % and filled the snapshot's.
INI_SWITCH_BYTES = {0x1343, 0x1344, 0x1345}

# values whose address the ini itself doubts: kept on «Датчики» under a key of their own, out of the common snapshot
# (7440xx: "AFCorrection never changes, must be a different address?" - a constant trim would fool the mixture rules)
INI_UNCONFIRMED = {("AFCorrection", 0x1055): "MB_ALPHAU"}

# blocks the app adds: the same byte under a key the snapshot doesn't take (SsmP1Defs.baseKey takes two parts)
EXTRA_MBS = {
    # an advance at an address FreeSSM reads as non-linear (MB_ADVS_NONLINEAR, no formula): the raw byte, not degrees
    "MB_ADVSRAW": {"en": "Ignition advance (raw byte, non-linear)", "unit": "", "f": "*1", "p": 0},
    "MB_RTRDRAW": {"en": "Knock correction (raw byte, not degrees)", "unit": "", "f": "*1", "p": 0},
    "MB_QARAW": {"en": "Airflow (raw byte, not g/s)", "unit": "", "f": "*1", "p": 0},
    "MB_O2_R_JECS": {"en": "O2 sensor voltage right", "unit": "V", "f": "*5/512", "p": 2},
    "MB_MAPREL": {"en": "Manifold relative pressure", "unit": "kPa", "f": "-128*1.06658", "p": 1},
    "MB_BAROKPA": {"en": "Atmospheric pressure", "unit": "kPa", "f": "*1.06658", "p": 1},
}

# decimals the steps need: 0.25 deg (-128/4), 0.02 kg/h (-128/50)
PRECISION = {"MB_RTRD": 2, "MB_COADJ": 2}


def hexint(s):
    return int(s.strip(), 16)


def text(el, tag, lang=None):
    for c in el.findall(tag):
        if lang is None or c.get("lang") == lang:
            return (c.text or "").strip()
    return ""


def freessm(path):
    root = ET.parse(path).getroot()
    common = root.find("DATA_COMMON")
    mbs = {}
    for mb in common.findall("MB"):
        f = text(mb, "FORMULA")
        mbs[mb.get("id")] = {"en": text(mb, "TITLE", "en"), "unit": text(mb, "UNIT"), "f": f,
                             "p": int(text(mb, "PRECISION") or "0")}
    dtcs = {}
    for dc in common.findall("DC"):
        dtcs[dc.get("id")] = {"code": text(dc, "CODE"), "en": text(dc, "TITLE", "en")}

    roms = []

    def collect(el, inherited):
        """MBs, DC blocks and the clear address of [el], over what its parents gave."""
        d = {"mb": dict(inherited["mb"]), "dc": list(inherited["dc"]), "clear": inherited["clear"],
             "name": inherited["name"]}
        for mb in el.findall("MB"):
            a = text(mb, "ADDRESS")
            if a and re.fullmatch(r"0x[0-9A-Fa-f]+", a):
                d["mb"][mb.get("id")] = hexint(a)
        for blk in el.findall("DCBLOCK"):
            cur = mem = None
            for a in blk.findall("ADDRESS"):
                v = (a.text or "").strip()
                if not re.fullmatch(r"0x[0-9A-Fa-f]+", v):
                    continue
                if a.get("type") == "currentOrTempOrLatest":
                    cur = hexint(v)
                elif a.get("type") == "historicOrMemorized":
                    mem = hexint(v)
            bits = {}
            bf = blk.find("BITFIELD")
            if bf is not None:
                for dc in bf.findall("DC"):
                    b = text(dc, "BIT")
                    if b.isdigit() and 1 <= int(b) <= 8:
                        bits[b] = dc.get("id")
            if bits and (cur is not None or mem is not None):
                d["dc"].append({"cur": cur, "mem": mem, "bits": bits})
        cm = el.find("CLEARMEMORY")
        if cm is not None:
            a, v = text(cm, "ADDRESS"), text(cm, "VALUE")
            if re.fullmatch(r"0x[0-9A-Fa-f]+", a) and re.fullmatch(r"0x[0-9A-Fa-f]+", v):
                d["clear"] = [hexint(a), hexint(v) & 0xFF]
        parts = [text(el, "YEAR"), text(el, "MODELNAME"), text(el, "SYSTEMDESCRIPTION")]
        nm = " ".join(p for p in parts if p and p not in ("None",))
        if nm:
            d["name"] = nm
        return d

    base = {"mb": {}, "dc": [], "clear": None, "name": ""}
    defs = root.find("DEFINITIONS")
    for b1 in defs.findall("ID_BYTE1"):
        d1 = collect(b1, base)
        for b2 in b1.findall("ID_BYTE2"):
            d2 = collect(b2, d1)
            for b3 in b2.findall("ID_BYTE3"):
                d3 = collect(b3, d2)
                if not d3["mb"]:
                    continue
                roms.append({
                    "b1": hexint(b1.get("value")), "b2": hexint(b2.get("value")),
                    "from": hexint(b3.get("value_start")), "to": hexint(b3.get("value_end")),
                    "name": d3["name"], "src": "FreeSSM",
                    "mb": d3["mb"], "dc": d3["dc"], "clear": d3["clear"],
                })
    return mbs, dtcs, roms


def ini(path, mbs, nonlinear=frozenset()):
    roms = []
    sec = None
    vals = {}
    note = ""

    def flush():
        if sec is None:
            return
        rid = sec
        if "-" in rid or not re.fullmatch(r"[0-9A-Fa-f]{4}([0-9A-Fa-f]{2})?", rid) or rid[:4] in INI_SKIP_PREFIX:
            return
        mb = {}
        for k, key in (INI_MB | (INI_FAMILY_MB if rid.startswith(INI_FAMILY) else {})).items():
            a = vals.get(k + "Address", "").strip()
            if not a or not re.fullmatch(r"[0-9A-Fa-f]{1,4}", a):
                continue
            if int(a, 16) == 0 and k not in ("BatteryVoltage",):
                continue
            if vals.get(k + "Mode", "1").strip() in ("0", "-1"):
                continue
            addr = int(a, 16)
            if addr in INI_SWITCH_BYTES:
                continue
            key = INI_UNCONFIRMED.get((k, addr), key)
            if k == "IgnitionAdvance" and addr in nonlinear:
                key = "MB_ADVSRAW"
            if key in mbs:
                mb[key] = addr
        if not mb:
            return
        b1, b2 = int(rid[0:2], 16), int(rid[2:4], 16)
        lo, hi = (int(rid[4:6], 16),) * 2 if len(rid) == 6 else (0x00, 0xFF)
        roms.append({"b1": b1, "b2": b2, "from": lo, "to": hi,
                     "name": vals.get("Name", "").strip() or note, "src": "SelectMonitor.ini",
                     "mb": mb, "dc": [], "clear": None} | SEEN_DC.get(rid[:4].upper(), {}))

    for raw in Path(path).read_text(encoding="latin-1").splitlines():
        line = raw.strip()
        m = re.fullmatch(r"\[([^\]]+)\]", line)
        if m:
            flush()
            sec, vals = m.group(1).strip(), {}
            continue
        if line.startswith(";"):
            mm = re.match(r";\s*ROM ID 0x[0-9A-Fa-f]+X*:\s*(.+)", line)
            if mm:
                note = mm.group(1).strip()
            continue
        if "=" in line and sec is not None:
            k, v = line.split("=", 1)
            vals[k.strip()] = v.split(";")[0].strip()
    flush()
    return [r for r in roms if r["b1"] not in (0,) and not (r["b1"] == 0 and r["b2"] == 0)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--freessm", required=True)
    ap.add_argument("--ini", required=True)
    a = ap.parse_args()
    mbs, dtcs, roms = freessm(a.freessm)
    mbs.update(EXTRA_MBS)
    mbs["MB_ALPHAU"] = dict(mbs["MB_ALPHA_R"], en="A/F correction (address not confirmed)")
    for k, p in PRECISION.items():
        if k in mbs:
            mbs[k] = dict(mbs[k], p=p)
    nonlinear = {r["mb"]["MB_ADVS_NONLINEAR"] for r in roms if "MB_ADVS_NONLINEAR" in r["mb"]}
    extra = ini(a.ini, mbs, nonlinear)
    # a ROM range FreeSSM has stays FreeSSM's
    def covered(r):
        return any(f["b1"] == r["b1"] and f["b2"] == r["b2"] and not (r["to"] < f["from"] or r["from"] > f["to"]) for f in roms)
    roms += [r for r in extra if not covered(r)]
    used = {k for r in roms for k in r["mb"]}
    out = {
        "source": "FreeSSM SSM1defs_Engine.xml @%s (GPL-3.0); SelectMonitor.ini 1.1.0 @silver13/Subaru_SSM1_arduino_display %s"
                  % (FREESSM_COMMIT[:12], SILVER13_COMMIT[:12]),
        "mbs": {k: v for k, v in mbs.items() if k in used},
        "dtcs": {k: v for k, v in dtcs.items() if any(k in blk["bits"].values() for r in roms for blk in r["dc"])},
        "roms": roms,
    }
    OUT.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print("roms %d (FreeSSM %d, ini %d), mbs %d, dtcs %d -> %s (%d bytes)" % (
        len(roms), sum(r["src"] == "FreeSSM" for r in roms), sum(r["src"] != "FreeSSM" for r in roms),
        len(out["mbs"]), len(out["dtcs"]), OUT, OUT.stat().st_size))


if __name__ == "__main__":
    main()
