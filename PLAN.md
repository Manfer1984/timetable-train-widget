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
