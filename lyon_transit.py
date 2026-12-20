#!/usr/bin/env python3
"""
Lyon transit board: realtime departures from Navitia (SNCF/TER + TCL data).

Stdlib only (runs on a PC, or on Android with Termux: `pkg install python`).

Setup:
    export NAVITIA_TOKEN="your-free-token"        # from https://www.navitia.io

Usage:
    python3 lyon_transit.py stop  "Villeurbanne"          # find stop ids
    python3 lyon_transit.py board                         # T3/T6 at Villeurbanne, both directions
    python3 lyon_transit.py trains                        # TER Part-Dieu -> Bourgoin (first 3 in the morning)
                                                          # and Part-Dieu departures 17:00-18:00
    python3 lyon_transit.py board --json                  # JSON output for a widget

Stop ids are read from stops.json (created by `stop` / `board` once you set them),
so you only need to look them up once.
"""
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, date

API = "https://api.navitia.io/v1"
HERE = os.path.dirname(os.path.abspath(__file__))
STOPS_FILE = os.path.join(HERE, "stops.json")

# Names to search for. Adjust if Navitia labels differ.
TRAM_LINES = {"T3", "T6"}
TRAM_STOP_QUERY = "Gare de Villeurbanne"
TER_FROM_QUERY = "Lyon Part-Dieu"
TER_TO_QUERY = "Bourgoin"


def api_get(path, params=None):
    token = os.environ.get("NAVITIA_TOKEN")
    if not token:
        sys.exit("Set NAVITIA_TOKEN first (free key from navitia.io).")
    url = f"{API}{path}"
    if params:
        url += "?" + urllib.parse.urlencode(params, doseq=True)
    req = urllib.request.Request(url, headers={"Authorization": token})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 401:
            sys.exit("Navitia rejected the token (401). Check NAVITIA_TOKEN at navitia.io.")
        sys.exit(f"Navitia error {e.code}: {e.reason}")
    except urllib.error.URLError as e:
        sys.exit(f"Network error: {e.reason}")


def load_stops():
    if os.path.exists(STOPS_FILE):
        with open(STOPS_FILE, encoding="utf-8") as f:
            return json.load(f)
    return {}


def save_stops(data):
    with open(STOPS_FILE, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)


def find_stop_points(query):
    """Return stop_point places matching the query (any coverage)."""
    data = api_get("/places", {"q": query, "type[]": "stop_point", "count": 15})
    return [p for p in data.get("places", []) if p.get("embedded_type") == "stop_point"]


def departures(stop_id, when, count=10, duration=3600):
    """Departures from a stop_point starting at `when` (datetime)."""
    data = api_get(
        f"/stop_points/{urllib.parse.quote(stop_id, safe='')}/departures",
        {
            "from_datetime": when.strftime("%Y%m%dT%H%M%S"),
            "duration": duration,
            "count": count,
            "data_freshness": "realtime",
        },
    )
    rows = []
    for d in data.get("departures", []):
        info = d["display_informations"]
        when_str = d["stop_date_time"].get("departure_date_time", "")
        rows.append({
            "time": datetime.strptime(when_str, "%Y%m%dT%H%M%S").strftime("%H:%M") if when_str else "?",
            "line": info.get("code") or info.get("label"),
            "direction": info.get("direction"),
            "network": info.get("network"),
            "mode": info.get("commercial_mode"),
        })
    return rows


def cmd_stop(query):
    for p in find_stop_points(query):
        print(f"{p['id']}\t{p['name']}")


def resolve(key, query, cache, prefer_line=None):
    """Find a stop id for `key`, caching the result in stops.json."""
    if key in cache:
        return cache[key]
    candidates = find_stop_points(query)
    if not candidates:
        sys.exit(f"No stop found for '{query}'. Run: lyon_transit.py stop '{query}'")
    # Pick the first match; print alternatives so you can fix stops.json by hand.
    chosen = candidates[0]
    cache[key] = chosen["id"]
    save_stops(cache)
    print(f"[info] {key} -> {chosen['name']} ({chosen['id']})", file=sys.stderr)
    return chosen["id"]


def cmd_board(as_json):
    cache = load_stops()
    stop = resolve("tram_villeurbanne", TRAM_STOP_QUERY, cache)
    rows = departures(stop, datetime.now(), count=30, duration=7200)
    rows = [r for r in rows if (r["line"] or "").upper() in TRAM_LINES]
    if as_json:
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return
    if not rows:
        print("No T3/T6 departures in the next 2 hours.")
    for r in rows:
        print(f"{r['time']}  {r['line']:<4} -> {r['direction']}")


def cmd_trains(as_json):
    cache = load_stops()
    frm = resolve("ter_part_dieu", TER_FROM_QUERY, cache)
    today = date.today()
    out = {"to_bourgoin_morning": [], "to_part_dieu_17_18": []}

    # Morning: first 3 departures Part-Dieu -> Bourgoin (from 05:00)
    morning = departures(frm, datetime.combine(today, datetime.min.time()).replace(hour=5), count=40, duration=6*3600)
    to_bourgoin = [r for r in morning if "bourgoin" in (r["direction"] or "").lower()]
    out["to_bourgoin_morning"] = to_bourgoin[:3]

    # Evening: Part-Dieu departures 17:00-18:00 (all directions, filter by destination if wanted)
    evening = departures(frm, datetime.combine(today, datetime.min.time()).replace(hour=17), count=40, duration=3600)
    out["to_part_dieu_17_18"] = [r for r in evening if "17:00" <= r["time"] < "18:00"]

    if as_json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
        return
    print("Part-Dieu -> Bourgoin, first 3 this morning:")
    for r in out["to_bourgoin_morning"] or [{"time": "-", "line": "", "direction": "none found"}]:
        print(f"  {r['time']}  {r['line']}  -> {r['direction']}")
    print("Part-Dieu departures 17:00-18:00:")
    for r in out["to_part_dieu_17_18"] or [{"time": "-", "line": "", "direction": "none found"}]:
        print(f"  {r['time']}  {r['line']}  -> {r['direction']}")


def main(argv):
    if not argv or argv[0] in {"-h", "--help"}:
        print(__doc__)
        return
    as_json = "--json" in argv
    cmd = argv[0]
    if cmd == "stop" and len(argv) > 1:
        cmd_stop(" ".join(a for a in argv[1:] if a != "--json"))
    elif cmd == "board":
        cmd_board(as_json)
    elif cmd == "trains":
        cmd_trains(as_json)
    else:
        print(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
