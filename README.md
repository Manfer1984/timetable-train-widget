# timetable-train-widget
widget for Android and iphone that allows to recover information about a timetable train or tram and be visible in a widget on your phone screen to avoid to search every time for your commute train or the bus line or tram line that you usually take from home

## Status

Work in progress. `tcl_passages.py` (tram) and `ter_trains.py` (train) are the data backend for a
phone widget; the Android and iPhone widgets are not built yet.

Both need Python 3.9+ and time zone data. On Termux (Android) run `pip install tzdata`.


## TCL tram passages (T3 and T6, Gare de Villeurbanne)

Source: Data Grand Lyon, SIRI Lite estimated timetables. Needs the Data platform login
(not the GrandLyon Connect password; set it on the forgotten-password page at data.grandlyon.com).

```bash
export TCL_USER="your-data-platform-username"
export TCL_PASSWORD="your-data-platform-password"
python3 tcl_passages.py          # next passages, Paris time
python3 tcl_passages.py --json   # JSON for a widget
```

Each passage is `live` (the feed's Expected time) or `scheduled` (no live time, so the Aimed time;
only its time of day is used, because some Aimed dates in the feed are a day early). They are listed
in order of the next passages after now, including after midnight; older ones are dropped.

## TER trains Part-Dieu - Bourgoin-Jallieu

Shows the first 3 trains from Part-Dieu to Bourgoin-Jallieu, and every train from Bourgoin
arriving at Part-Dieu from 17:00 up to, but not including, 19:00. No login needed.

Morning rule: if the date is today, the list starts at the later of 05:00 and now (so later in the
day it shows the next 3 trains). For any other date it starts at 05:00. The cut uses the scheduled
departure, so a late train whose scheduled time has passed is not listed.

```bash
python3 ter_trains.py          # today, Paris time
python3 ter_trains.py --json   # JSON for a widget
python3 ter_trains.py --date 2026-12-28
python3 ter_trains.py --now 06:30                # pretend it is 06:30 today
python3 ter_trains.py --now 2026-12-28T06:30
pip install gtfs-realtime-bindings   # optional, for delays
```

Times come from the static SNCF GTFS timetable (about 5 MB, cached in `cache/`, refreshed daily).
Delays come from the SNCF realtime feed, which only covers roughly the next 60 minutes; other
trains show "no realtime". Trips are matched on the trip ID without its last field (a date that
differs between the two feeds). Trains added only in the realtime feed are not shown.

## Notes

- T3 uses stops 35664 (outbound) and 35665 (inbound). T6 uses 48283 (outbound) and 48284 (inbound).
- TER trains (Part-Dieu - Bourgoin-Jallieu) are in `ter_trains.py`; see the section above.
- The stop names come from the TCL GTFS file (2022); the live feed uses the same IDs.

## iPhone widget (Scriptable)

File: `ios/lyon_widget.js`. It reads the JSON published by GitHub Pages, so it needs no login.

1. Install **Scriptable** from the App Store.
2. In Scriptable, create a new script, paste the content of `ios/lyon_widget.js`, and name it `Lyon transit`.
3. On the home screen, long-press, tap **+**, choose **Scriptable**, choose the medium size, and select the script.

The widget shows the next T3 and T6 passages at Gare de Villeurbanne (↑ outbound, ↓ inbound; `*` = scheduled, not live),
the next trains to Bourgoin-Jallieu, and the trains arriving at Part-Dieu between 17:00 and 19:00.
If the data is more than 30 minutes old, it shows a warning.
