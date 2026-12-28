#!/usr/bin/env python3
"""
TER trains between Lyon Part-Dieu and Bourgoin-Jallieu.

- To Bourgoin: the first 3 trains leaving Part-Dieu from 05:00, or from now if the
  date is today and it is later than 05:00.
- To Part-Dieu: every train from Bourgoin arriving at Part-Dieu in [17:00, 19:00).

Timetable: SNCF GTFS zip (about 5 MB), downloaded into ./cache/ next to this
script and refreshed when older than 24 hours.
Delays: SNCF GTFS-RT Trip Updates, which only cover roughly the next 60 minutes.
They are optional and need:  pip install gtfs-realtime-bindings

Stdlib only otherwise (Python 3.9+).

Usage:
    python3 ter_trains.py            # human-readable list
    python3 ter_trains.py --json     # JSON for a widget

Options: --date YYYY-MM-DD (default: today, Paris time).
         --now HH:MM or YYYY-MM-DDTHH:MM (default: now, Paris time).
"""
import argparse
import csv
import http.client
import io
import json
import os
import sys
import tempfile
import time
import urllib.request
import zipfile
import zlib
from datetime import date, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

GTFS_URL = "https://eu.ftp.opendatasoft.com/sncf/plandata/Export_OpenData_SNCF_GTFS_NewTripId.zip"
RT_URL = "https://proxy.transport.data.gouv.fr/resource/sncf-gtfs-rt-trip-updates"
CACHE = Path(__file__).resolve().parent / "cache" / "sncf_gtfs.zip"
MAX_AGE = 24 * 3600
PARIS = ZoneInfo("Europe/Paris")

MORNING_COUNT = 3  # trains listed to Bourgoin
EVENING_HOURS = (17, 19)  # arrivals at Part-Dieu in [17:00, 19:00), all of them

PART_DIEU = "StopPoint:OCETrain TER-87723197"
BOURGOIN = "StopPoint:OCETrain TER-87723429"


def download():
    """Fetch the GTFS zip and replace the cached copy only if it is a valid zip."""
    CACHE.parent.mkdir(exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=CACHE.parent, suffix=".part")
    try:
        with os.fdopen(fd, "wb") as out, urllib.request.urlopen(GTFS_URL, timeout=600) as r:
            while chunk := r.read(65536):
                out.write(chunk)
        if not zipfile.is_zipfile(tmp):
            raise ValueError("downloaded timetable is not a zip file")
        os.replace(tmp, CACHE)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)


def ensure_timetable():
    if not CACHE.exists():
        download()
    elif time.time() - CACHE.stat().st_mtime > MAX_AGE:
        try:
            download()
        except (OSError, ValueError, http.client.HTTPException) as e:  # an old timetable is better than none
            print(f"Warning: timetable not refreshed, using cached copy: {e}", file=sys.stderr)


def rows(archive, name):
    with archive.open(name) as f:
        yield from csv.DictReader(io.TextIOWrapper(f, "utf-8-sig"))


def gtfs_datetime(day, value):
    """'25:10:00' on `day` -> 01:10 the next day, Paris time."""
    h, m, s = (int(x) for x in value.split(":"))
    return datetime(day.year, day.month, day.day, tzinfo=PARIS) + timedelta(hours=h, minutes=m, seconds=s)


def load_trains(day):
    """All trains running on `day` that serve both stations."""
    ymd = day.strftime("%Y%m%d")
    with zipfile.ZipFile(CACHE) as z:
        info = next(rows(z, "feed_info.txt"))
        if not info["feed_start_date"] <= ymd <= info["feed_end_date"]:
            raise ValueError(f"{day} is outside the timetable ({info['feed_start_date']}-{info['feed_end_date']})")
        added, removed = set(), set()
        for r in rows(z, "calendar_dates.txt"):
            if r["date"] == ymd:
                (added if r["exception_type"] == "1" else removed).add(r["service_id"])
        running = {r["trip_id"] for r in rows(z, "trips.txt") if r["service_id"] in added - removed}
        stops = {}
        for r in rows(z, "stop_times.txt"):
            if r["stop_id"] in (PART_DIEU, BOURGOIN) and r["trip_id"] in running:
                stops.setdefault(r["trip_id"], {})[r["stop_id"]] = r

    trains = []
    for trip_id, s in stops.items():
        if len(s) < 2:
            continue
        origin, dest = sorted(s.values(), key=lambda r: int(r["stop_sequence"]))
        trains.append({
            "trip_id": trip_id,
            "from": origin["stop_id"],
            "departure": gtfs_datetime(day, origin["departure_time"]),
            "arrival": gtfs_datetime(day, dest["arrival_time"]),
        })
    return trains


def parse_now(value):
    """--now value -> aware Paris datetime. 'HH:MM' means today at that time."""
    now = datetime.now(PARIS)
    if not value:
        return now
    if "-" not in value:
        t = datetime.strptime(value, "%H:%M")
        return now.replace(hour=t.hour, minute=t.minute, second=0, microsecond=0)
    dt = datetime.fromisoformat(value)
    return dt.astimezone(PARIS) if dt.tzinfo else dt.replace(tzinfo=PARIS)


def morning_cutoff(day, now):
    """05:00, or `now` when `day` is today and it is already later."""
    five = datetime(day.year, day.month, day.day, 5, tzinfo=PARIS)
    return max(five, now) if day == now.date() else five


def select(trains, day, cutoff):
    start = datetime(day.year, day.month, day.day, tzinfo=PARIS)
    to_bourgoin = sorted(
        (t for t in trains if t["from"] == PART_DIEU and t["departure"] >= cutoff),
        key=lambda t: t["departure"],
    )[:MORNING_COUNT]
    first, last = (start.replace(hour=h) for h in EVENING_HOURS)
    to_part_dieu = sorted(
        (t for t in trains
         if t["from"] == BOURGOIN and first <= t["arrival"] < last),
        key=lambda t: t["arrival"],
    )
    return to_bourgoin, to_part_dieu


def trip_key(trip_id):
    """Trip ID without its last field, a date that differs between the static and realtime feeds."""
    return trip_id.rsplit(":", 1)[0]


def fetch_realtime(day):
    """trip key -> TripUpdate for `day`, or None if realtime is unavailable."""
    try:
        from google.protobuf.message import DecodeError
        from google.transit import gtfs_realtime_pb2
    except ImportError:  # realtime is optional
        return None
    try:
        feed = gtfs_realtime_pb2.FeedMessage()
        with urllib.request.urlopen(RT_URL, timeout=20) as r:
            feed.ParseFromString(r.read())
    except (OSError, ValueError, http.client.HTTPException, DecodeError) as e:
        print(f"Warning: no realtime: {e or type(e).__name__}", file=sys.stderr)
        return None
    ymd = day.strftime("%Y%m%d")
    return {
        trip_key(e.trip_update.trip.trip_id): e.trip_update
        for e in feed.entity
        if e.HasField("trip_update") and e.trip_update.trip.start_date in ("", ymd)
    }


def realtime_status(train, update):
    """(delay in minutes or None, cancelled) for one train."""
    if update is None:
        return None, False
    # TripDescriptor 3 = CANCELED; StopTimeUpdate 1 = SKIPPED.
    cancelled = update.trip.schedule_relationship == 3
    by_stop = {u.stop_id: u for u in update.stop_time_update}
    cancelled = cancelled or any(
        by_stop[s].schedule_relationship == 1 for s in (PART_DIEU, BOURGOIN) if s in by_stop
    )
    # The delay at Part-Dieu matters most; fall back to the one at Bourgoin.
    leaving = train["from"] == PART_DIEU
    for stop, event in ((PART_DIEU, "departure" if leaving else "arrival"),
                        (BOURGOIN, "arrival" if leaving else "departure")):
        u = by_stop.get(stop)
        if u is not None and u.HasField(event) and getattr(u, event).HasField("delay"):
            return round(getattr(u, event).delay / 60), cancelled
    return None, cancelled


def output(train, updates):
    delay, cancelled = realtime_status(train, (updates or {}).get(trip_key(train["trip_id"])))
    return {
        "departure": train["departure"].strftime("%H:%M"),
        "arrival": train["arrival"].strftime("%H:%M"),
        "trip_id": train["trip_id"],
        "delay_min": delay,
        "cancelled": cancelled,
    }


def line(t):
    if t["cancelled"]:
        status = "CANCELLED or stop skipped"
    elif t["delay_min"] is None:
        status = "no realtime"
    else:
        status = f"delay {t['delay_min']} min"
    return f"  {t['departure']} -> {t['arrival']}  {status}  {t['trip_id']}"


def main():
    parser = argparse.ArgumentParser(description="TER trains Part-Dieu <-> Bourgoin-Jallieu")
    parser.add_argument("--json", action="store_true", help="JSON output")
    parser.add_argument("--date", help="YYYY-MM-DD (default: today, Paris time)")
    parser.add_argument("--now", help="HH:MM or YYYY-MM-DDTHH:MM (default: now, Paris time)")
    args = parser.parse_args()

    try:
        now = parse_now(args.now)
        day = date.fromisoformat(args.date) if args.date else now.date()
        ensure_timetable()
        cutoff = morning_cutoff(day, now)
        to_bourgoin, to_part_dieu = select(load_trains(day), day, cutoff)
    # network, bad file or bad date: one line, exit 1
    except (OSError, ValueError, KeyError, TypeError, StopIteration, csv.Error,
            zipfile.BadZipFile, zlib.error, http.client.HTTPException) as e:
        sys.exit(f"Error: {' '.join(str(e).split()) or type(e).__name__}")

    updates = fetch_realtime(day)
    result = {
        "date": day.isoformat(),
        "to_bourgoin": [output(t, updates) for t in to_bourgoin],
        "to_part_dieu": [output(t, updates) for t in to_part_dieu],
    }
    if args.json:
        print(json.dumps(result, indent=2))
        return
    for key, title in (("to_bourgoin", f"Part-Dieu -> Bourgoin-Jallieu (first {MORNING_COUNT} from {cutoff:%H:%M})"),
                       ("to_part_dieu", "Bourgoin-Jallieu -> Part-Dieu (arriving 17:00-19:00)")):
        print(f"{title}, {result['date']}")
        print("\n".join(line(t) for t in result[key]) or "  no train")


if __name__ == "__main__":
    main()
