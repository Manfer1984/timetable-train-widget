# Plan: Lyon transit data for a phone widget

Goal: show the next departures of tram T3 and T6 at Gare de Villeurbanne (both directions),
and TER trains Lyon Part-Dieu -> Bourgoin-Jallieu (first 3 in the morning) and trains from
Bourgoin-Jallieu arriving at Part-Dieu 17:00-18:00, for a widget on Android and iPhone.

## Status of the data sources (2026-12-27)

Navitia (api.navitia.io) is blocked: the token request gave no answer, and the registration
page redirects to another domain. It is dropped for now.

| Source | What it gives | Access | Status |
|---|---|---|---|
| TCL/SYTRAL static GTFS (transport.data.gouv.fr, data.grandlyon.com) | Theoretical timetables, T3/T6 stops | Free; account may be needed on data.grandlyon.com | Not opened: portals not reachable from this session. Licence text conflicts across sources. |
| TCL realtime "prochains passages" (data.grandlyon.com) | Next passages | Free account + access request (unverified) | Not opened |
| TCL SIRI-Lite vehicle monitoring (data.grandlyon.com) | Vehicle positions | Account needed (unverified) | Not opened |
| TER AURA / SNCF GTFS-RT on transport.data.gouv.fr (dataset "horaires-sncf", offer 415) | Trip updates (about 2 min refresh, next 60 min) | Apparently no key (unverified) | Not opened. Licence conflicts (ODbL vs SNCF Open Data licence). |
| Community GitHub project gtfs-lyon | Confirms TCL GTFS is from SYTRAL, ODbL | Free | Opened; no feed URL for T3/T6 |

No GTFS-RT feed for TCL was confirmed. (This table is the first survey; see the status update
below for what works now.)

## Status update (2026-12-27)

- Data Grand Lyon login works (Data platform account, HTTP Basic auth).
- TCL realtime: `tcl_passages.py` reads the estimated-timetables feed and prints the next T3 and T6
  passages at Gare de Villeurbanne. Stops: T3 35664 (outbound) and 35665 (inbound); T6 48283 (outbound) and 48284 (inbound).
- Stop names come from the TCL GTFS file (dated 2022); the live feed uses the same IDs.
- TER trains: `ter_trains.py` reads the SNCF static timetable and the GTFS-RT trip updates (about 60 minutes ahead). Trips are matched on the trip ID without its date field.
- `lyon_transit.py` (Navitia) is obsolete and was removed.

## Steps

1. **Done:** data scripts `tcl_passages.py` and `ter_trains.py`, both with `--json`.
2. **To check:** TER delays on a commute train, during commute hours.
3. **Widget:** Android (Termux:Widget or a native app) and iPhone (Scriptable), reading the
   scripts' JSON output.

## Open questions for the user

- Do you want the widget on the phone only, or a small server that runs the scripts and serves JSON?

## Widget plan (iPhone and Android)

Principle: the phones never hold the Data Grand Lyon login and never run Python.
A job builds a small JSON file, and each widget reads that file.

### Architecture
1. **Collector (server side):** runs `tcl_passages.py` and `ter_trains.py` every 5 to 10 minutes,
   and writes `passages.json` (TCL T3/T6 at Gare de Villeurbanne) and `trains.json` (TER Part-Dieu / Bourgoin).
   Credentials (TCL_USER, TCL_PASSWORD) live only on this side.
2. **Publication:** the JSON is served over HTTPS at a fixed URL. It holds only times, no login.
3. **Widgets:** iPhone reads the JSON with Scriptable; Android reads it with a native Glance widget.

### Where the collector runs (decision needed)
- **GitHub Actions (recommended):** free, runs on a schedule, stores the TCL login as a repository secret,
  and publishes the JSON to GitHub Pages. Scheduled runs can be delayed by a few minutes; that is fine for timetables.
- **Home PC:** works only while it is on, so not reliable for widgets.
- **Small server or VPS:** reliable, but has a monthly cost.

### Refresh reality
- iPhone and Android widgets do not refresh every minute. Android Glance refreshes at most every 15 minutes.
  The data is good enough for timetables, but it is not second-by-second.
- TER realtime only covers about the next 60 minutes; the widget should show the scheduled time when there is no delay.

### Steps
1. Add a GitHub Actions workflow: run both scripts, write `docs/passages.json` and `docs/trains.json`,
   publish with GitHub Pages. Store TCL_USER and TCL_PASSWORD as secrets. Check the public JSON has no login.
2. **iPhone:** a Scriptable script that downloads both JSON files and shows the next passages in a
   small or medium widget. Check Scriptable's docs first (not yet verified from this session).
3. **Android:** a small Kotlin app with a Glance widget that downloads the same JSON, refreshed by WorkManager.
   Termux with Termux:Widget can be a quick test only, since it is fragile.
4. Test each widget on a real phone during service hours; check the stale-data message when the JSON is old.
5. Attribution: the data is under the Mobilité licence (TCL) and ODbL (SNCF); show "Source: Data Grand Lyon / SNCF"
   in the widget or README.

### Open decisions
- GitHub Actions and GitHub Pages (recommended), or another host?
- Build the iPhone widget first, or the Android one?
