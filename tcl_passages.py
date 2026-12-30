#!/usr/bin/env python3
"""
Next passages of TCL trams T3 and T6 at Gare de Villeurbanne and bus TB12 at Montchat Place Ronde.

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
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

URL = "https://data.grandlyon.com/siri-lite/2.0/estimated-timetables.json"
PARIS = ZoneInfo("Europe/Paris")

# Stop IDs from the TCL GTFS file -> stop_name. Outbound / inbound:
# T3 35664 / 35665, T6 48283 / 48284, TB12 50240 / 50241.
STOPS = {
    "35664": "Gare de Villeurbanne", "35665": "Gare de Villeurbanne",
    "48283": "Gare de Villeurbanne", "48284": "Gare de Villeurbanne",
    "50240": "Montchat Place Ronde", "50241": "Montchat Place Ronde",
}
LINES = {"T3", "T6", "TB12"}
STOP_PREFIX = "ActIV:StopArea:SP:"
STOP_SUFFIX = ":SYTRAL"
# Short destination names by destination stop ID (TCL GTFS), used by the widgets as group headers.
DESTINATIONS = {
    "46207": "Meyzieu", "48285": "La Doua", "50260": "Kimmerling",
    "45848": "Part-Dieu Villette", "47287": "Debourg", "47323": "Mermoz",
    "44038": "Part-Dieu V.Merle",
}


def fetch():
    req = urllib.request.Request(URL)
    user, pwd = os.environ.get("TCL_USER"), os.environ.get("TCL_PASSWORD")
    if user and pwd:
        token = base64.b64encode(f"{user}:{pwd}".encode()).decode()
        # Unredirected: the login must not follow a redirect to another address.
        req.add_unredirected_header("Authorization", f"Basic {token}")
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.load(r)


def parse_utc(ts):
    """ISO time from the feed (usually ends in Z) -> aware UTC datetime."""
    dt = datetime.strptime(ts[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc)
    offset = re.search(r"([+-])(\d\d):?(\d\d)$", ts)
    if offset:
        sign = 1 if offset[1] == "+" else -1
        dt -= sign * timedelta(hours=int(offset[2]), minutes=int(offset[3]))
    return dt


def near(dt, now):
    """Keep the time of day of `dt`, on the day that puts it closest to `now`.

    Some Aimed times in the feed are dated a day early, so their date is ignored.
    """
    same_day = now.replace(hour=dt.hour, minute=dt.minute, second=dt.second, microsecond=0)
    return min((same_day + timedelta(days=d) for d in (-1, 0, 1)), key=lambda c: abs(c - now))


def call_time(call, arriving_only, now):
    """(UTC datetime, "live" or "scheduled") for one call, or (None, None)."""
    kinds = ("ArrivalTime", "DepartureTime") if arriving_only else ("DepartureTime", "ArrivalTime")
    for prefix, source in (("Expected", "live"), ("Aimed", "scheduled")):
        for kind in kinds:
            value = call.get(prefix + kind)
            if value:
                dt = parse_utc(value)
                return (dt if source == "live" else near(dt, now)), source
    return None, None


def is_cancelled(item):
    """True if a journey or call is flagged as cancelled."""
    return bool(item.get("Cancellation")) or any(
        str(item.get(key, "")).lower() == "cancelled" for key in ("DepartureStatus", "ArrivalStatus")
    )


def journeys(data):
    """Every vehicle journey of every delivery and frame.

    A reply without Siri/ServiceDelivery is broken (KeyError); missing frames just give nothing.
    """
    delivery = data["Siri"]["ServiceDelivery"]
    for d in delivery.get("EstimatedTimetableDelivery") or []:
        for frame in d.get("EstimatedJourneyVersionFrame") or []:
            yield from frame.get("EstimatedVehicleJourney") or []


def passages(all_journeys, now):
    rows = []
    for j in all_journeys:
        line = j.get("LineRef", {}).get("value", "").split("::")[-1].split(":")[0]
        if line not in LINES:
            continue
        destination = j.get("DestinationRef", {}).get("value", "").split(":")
        destination_id = destination[-2] if len(destination) > 1 else None
        for call in j.get("EstimatedCalls", {}).get("EstimatedCall") or []:
            stop = call.get("StopPointRef", {}).get("value", "")
            if not (stop.startswith(STOP_PREFIX) and stop.endswith(STOP_SUFFIX)):
                continue
            stop_id = stop[len(STOP_PREFIX):-len(STOP_SUFFIX)]
            if stop_id not in STOPS:
                continue
            when, source = call_time(call, destination_id == stop_id, now)
            rows.append((when, {
                "line": line,
                "stop_id": stop_id,
                "stop_name": STOPS[stop_id],
                "direction": j.get("DirectionRef", {}).get("value", ""),
                "destination_id": destination_id,
                "destination_name": DESTINATIONS.get(destination_id, ""),
                "time": when.astimezone(PARIS).strftime("%H:%M") if when else None,
                "source": source,
                "cancelled": is_cancelled(j) or is_cancelled(call),
            }))
    # Rule: next passages after now, in order of the full UTC datetime (not the "HH:MM"
    # text), so 00:05 comes after 23:55. Passages more than 1 minute old are dropped;
    # calls without any time go last.
    limit = now - timedelta(minutes=1)
    rows = [(w, r) for w, r in rows if w is None or w >= limit]
    rows.sort(key=lambda x: (x[0] is None, x[0] or now, x[1]["line"]))
    return [r for _, r in rows]


def main(argv):
    try:
        all_journeys = list(journeys(fetch()))
        rows = passages(all_journeys, datetime.now(timezone.utc))
    except urllib.error.HTTPError as e:
        if e.code == 401:
            sys.exit("Access refused (401). Check TCL_USER and TCL_PASSWORD (Data platform account).")
        sys.exit(f"Data Grand Lyon error {e.code}: {e.reason}")
    except (OSError, http.client.HTTPException) as e:
        sys.exit(f"Network error: {getattr(e, 'reason', e) or type(e).__name__}")
    except (ValueError, KeyError, TypeError, AttributeError) as e:
        sys.exit(f"Broken reply from Data Grand Lyon ({type(e).__name__}).")
    if not all_journeys:
        # On stderr with --json so that stdout stays valid JSON.
        print("No data in the feed.", file=sys.stderr if "--json" in argv else sys.stdout)
    if "--json" in argv:
        print(json.dumps(rows, ensure_ascii=False, indent=2))
        return
    if not rows:
        if all_journeys:
            print("No T3/T6/TB12 passages at the watched stops in the feed right now.")
        return
    for r in rows:
        when = r["time"] or "no time"
        flag = "  (scheduled)" if r["source"] == "scheduled" else ""
        flag += "  (cancelled)" if r["cancelled"] else ""
        print(f"{when:>8}  {r['line']:<4}  {r['direction']:<8} stop {r['stop_id']}{flag}")


if __name__ == "__main__":
    main(sys.argv[1:])
