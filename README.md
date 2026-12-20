# timetable-train-widget
widget for Android and iphone that allows to recover information about a timetable train or tram and be visible in a widget on your phone screen to avoid to search every time for your commute train or the bus line or tram line that you usually take from home

## Status

Work in progress. `lyon_transit.py` is a script that reads realtime departures from the
[Navitia API](https://www.navitia.io) (free token). It is the data backend for a phone widget;
the Android and iPhone widgets are not built yet.

## Script

Requires Python 3 (standard library only). On Android, use Termux (`pkg install python`).

```bash
export NAVITIA_TOKEN="your-free-token"
python3 lyon_transit.py stop "Villeurbanne"   # find stop ids
python3 lyon_transit.py board                 # T3 and T6 at Gare de Villeurbanne, next 2 hours
python3 lyon_transit.py trains                # Part-Dieu -> Bourgoin (first 3 this morning), Part-Dieu 17:00-18:00
python3 lyon_transit.py board --json          # JSON output for a widget
```

Stop ids are cached in `stops.json` after the first lookup.

## Notes

- The stop and line names are matched by text search; check the first match for each stop.
- The script has not yet been run against live data. Check the output before relying on it.
