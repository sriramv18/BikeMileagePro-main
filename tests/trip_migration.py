"""Exercise the app's v5 -> v6 SQL using SQLite, including a pending ride."""
from pathlib import Path
import re
import sqlite3

source = next(Path("app/src/main").rglob("TripDatabase.kt")).read_text()
db = sqlite3.connect(":memory:")
for ddl in re.findall(r'"""(CREATE TABLE .*?)"""', source, re.S):
    db.execute(ddl)
db.execute("INSERT INTO trips(uid,vehicle_id,date,distance_km,max_speed,route) VALUES('ride',1,'2026-01-02',7.42,10,'13,80')")
db.execute("INSERT INTO active_points(uid,lat,lon) VALUES('pending',13,80)")
upgrade = source.split("private fun addIntegrityColumns")[1].split("private fun insertVehicle")[0]
for statement in re.findall(r'db.execSQL\\?\("([^"]+)"', upgrade):
    if "$name" in statement:
        for name in re.findall(r'"(\w+_ms)"', upgrade.split("listOf(")[1].split(")")[0]):
            db.execute(statement.replace("$name", name))
    else:
        db.execute(statement)
assert db.execute("SELECT distance_km,route,quality,total_ms,moving_ms,paused_ms,unknown_ms FROM trips").fetchone() == (7.42,"13,80","LEGACY",None,None,None,None)
assert db.execute("SELECT uid,lat,lon,boundary,accuracy,fix_ms FROM active_points").fetchone() == ("pending",13,80,None,None,None)
print("v5 -> v6 preserved legacy trips and active points")
