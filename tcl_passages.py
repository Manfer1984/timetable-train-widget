#!/usr/bin/env python3
"""
Next passages of TCL tram lines T3 and T6 at Gare de Villeurbanne.

Source: Data Grand Lyon "Positions en temps réel ... TCL" (SIRI Lite), estimated timetables:
    https://data.grandlyon.com/siri-lite/2.0/estimated-timetables.json
This endpoint needs the Data platform login (HTTP Basic auth), not the GrandLyon Connect one.

Stdlib only (Python 3.9+). Set the login on your PC:
    export TCL_USER="your-data-platform-username"
    export TCL_PASSWORD="your-data-platform-password"

Usage:
    python3 tcl_passages.py            # human-readable list
    python3 tcl_passages.py --json     # JSON for a widget
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

URL = "https://data.grandlyon.com/siri-lite/2.0/estimated-timetables.json"
PARIS = ZoneInfo("Europe/Paris")

# Stop IDs from the TCL GTFS file (stop_name "Gare de Villeurbanne").
# 35664 is used by T3 (outbound). T6 uses 48283 (outbound) and 48284 (inbound).
GARE_VILLEURBANNE = {"35664": "T3", "48283": "T6", "48284": "T6"}
LINES = {"T3", "T6"}
STOP_PREFIX = "ActIV:StopArea:SP:"
STOP_SUFFIX = ":SYTRAL"


def fetch():
    req = urllib.request.Request(URL)
    user, pwd = os.environ.get("TCL_USER"), os.environ.get("TCL_PASSWORD")
    if user and pwd:
        token = base64.b64encode(f"{user}:{pwd}".encode()).decode()
        req.add_header("Authorization", f"Basic {token}")
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 401:
            sys.exit("Access refused (401). Check TCL_USER and TCL_PASSWORD (Data platform account).")
        sys.exit(f"Data Grand Lyon error {e.code}: {e.reason}")
    except urllib.error.URLError as e:
        sys.exit(f"Network error: {e.reason}")


def to_paris(ts):
    """ISO time from the feed (UTC, ends in Z) -> 'HH:MM' in Paris time."""
    dt = datetime.strptime(ts.replace("Z", "+00:00")[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc)
    return dt.astimezone(PARIS).strftime("%H:%M")


def passages(data):
    journeys = data["Siri"]["ServiceDelivery"]["EstimatedTimetableDelivery"][0]["EstimatedJourneyVersionFrame"][0]["EstimatedVehicleJourney"]
    rows = []
    for j in journeys:
        line = j["LineRef"]["value"].split("::")[-1].split(":")[0]
        if line not in LINES:
            continue
        for call in j["EstimatedCalls"]["EstimatedCall"]:
            stop = call["StopPointRef"]["value"]
            if not (stop.startswith(STOP_PREFIX) and stop.endswith(STOP_SUFFIX)):
                continue
            stop_id = stop[len(STOP_PREFIX):-len(STOP_SUFFIX)]
            if stop_id not in GARE_VILLEURBANNE:
                continue
            when = call.get("ExpectedDepartureTime") or call.get("ExpectedArrivalTime")
            rows.append({
                "line": line,
                "stop_id": stop_id,
                "direction": j["DirectionRef"]["value"],
                "destination_id": j["DestinationRef"]["value"].split(":")[-2],
                "time": to_paris(when) if when else None,
                "cancelled": bool(call.get("Cancellation")),
            })
    # Sort: timed passages first, in time order; untimed last.
    rows.sort(key=lambda r: (r["time"] is None, r["time"] or "", r["line"]))
    return rows


def main(argv):
    rows = passages(fetch())
    if "--json" in argv:
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return
    if not rows:
        print("No T3/T6 passages at Gare de Villeurbanne in the feed right now.")
        return
    for r in rows:
        when = r["time"] or "no time"
        flag = "  (cancelled)" if r["cancelled"] else ""
        print(f"{when:>8}  {r['line']}  {r['direction']:<8} stop {r['stop_id']}{flag}")


if __name__ == "__main__":
    main(sys.argv[1:])
