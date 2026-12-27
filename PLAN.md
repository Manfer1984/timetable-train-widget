# Plan: Lyon transit data for a phone widget

Goal: show the next departures of tram T3 and T6 at Gare de Villeurbanne (both directions),
and TER trains Lyon Part-Dieu -> Bourgoin-Jallieu (first 3 in the morning) and Part-Dieu
departures 17:00-18:00, for a widget on Android and iPhone.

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

No GTFS-RT feed for TCL was confirmed. Stop and line IDs for T3/T6 at Gare de Villeurbanne
are not confirmed in any feed.

## Status update (2026-12-27)

- Data Grand Lyon login works (Data platform account, HTTP Basic auth).
- TCL realtime: `tcl_passages.py` reads the estimated-timetables feed and prints the next T3 and T6
  passages at Gare de Villeurbanne. Stops: T3 35664; T6 48283 (outbound) and 48284 (inbound).
- Stop names come from the TCL GTFS file (dated 2022); the live feed uses the same IDs.
- TER trains: `ter_trains.py` reads the SNCF static timetable and the GTFS-RT trip updates (about 60 minutes ahead). Done and checked against live data.
- `lyon_transit.py` (Navitia) is obsolete and was removed.

## Steps

1. **Allow the portals** (needs user approval): transport.data.gouv.fr, data.grandlyon.com,
   data.sncf.com. Without this nothing below can be verified.
2. **Read the dataset pages** and record licence, account requirement, format, update date,
   and whether `stop_times.txt` contains T3/T6 and the Gare de Villeurbanne stop.
3. **Choose the sources:** static GTFS for the timetable, TER GTFS-RT for TER delays,
   and TCL realtime if an account is granted.
4. **Adapt the script** (`lyon_transit.py`) to read GTFS static files (zip) and the
   GTFS-RT protobuf feed. Remove the Navitia dependency.
5. **Test on live data** on the user's PC: stop lookup, morning TER trains, 17:00-18:00 window.
6. **Widget:** Android (Termux:Widget or a native app) and iPhone (Scriptable), reading the
   script's JSON output.

## Open questions for the user

- Can you create a free account on data.grandlyon.com, and do you accept the licence terms?
- Do you want the widget on the phone only, or a small server that runs the script and serves JSON?
