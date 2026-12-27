# timetable-train-widget
widget for Android and iphone that allows to recover information about a timetable train or tram and be visible in a widget on your phone screen to avoid to search every time for your commute train or the bus line or tram line that you usually take from home

## Status

Work in progress. `lyon_transit.py` is a script that reads realtime departures from the
[Navitia API](https://www.navitia.io) (free token). It is the data backend for a phone widget;
the Android and iPhone widgets are not built yet.


## TCL tram passages (T3 and T6, Gare de Villeurbanne)

Source: Data Grand Lyon, SIRI Lite estimated timetables. Needs the Data platform login
(not the GrandLyon Connect password; set it on the forgotten-password page at data.grandlyon.com).

```bash
export TCL_USER="your-data-platform-username"
export TCL_PASSWORD="your-data-platform-password"
python3 tcl_passages.py          # next passages, Paris time
python3 tcl_passages.py --json   # JSON for a widget
```

## Notes

- T3 uses stop 35664. T6 uses 48283 (outbound) and 48284 (inbound).
- TER Part-Dieu to Bourgoin-Jallieu is not built yet.
- The stop names come from the TCL GTFS file (2022); the live feed uses the same IDs.
