"""Exercise the actual SQL statements embedded in History.java on disposable in-memory data."""
from pathlib import Path
import re
import sqlite3

text = (Path(__file__).resolve().parents[1] / "app/src/main/java/cn/storage/keeper/History.java").read_text(encoding="utf8")
db = sqlite3.connect(":memory:")
for sql in re.findall(r'db\.execSQL\("(CREATE [^"]+)"', text):
    db.execute(sql)
prune = re.findall(r'db\.execSQL\("(DELETE FROM (?:round|sample)[^"]+)"(?:,new Object\[\]\{([^}]+)\})?\)', text)
latest = re.search(r'String sql="(SELECT a\.k[^"]+)"', text).group(1)
assert len(prune) == 5
day = 86400000
start = 20000 * day

def record(offset, rows):
    t = start + offset
    db.execute("INSERT INTO round VALUES(?,0,10000000)", (t,))
    for key, data, cache in rows:
        db.execute("INSERT INTO sample VALUES(?,?,?,?,?,?,?,?,?)", (t,key,key.split("|")[0],key,10000,data,cache,0,1))
    values = {"s.time": t, "start": t // 900000 * 900000, "old": t - 2*day, "cut": t - 30*day}
    for command, args in prune:
        db.execute(command, tuple(values[a] for a in args.split(",") if a))
    return {row[0]:row for row in db.execute(latest, (t-day,t-day*3//2,t))}

a = ("a", 1000, 10)
record(0,[a])
record(100,[a,("b|1",13000000,5000000)])
r=record(200,[a,("b|1",37000000,15000000)])
b=r["b|1"]
assert b[8]==start+100 and b[3]+b[4]-b[9]==24000000 and b[5]-b[10]==10000000
print("PASS new package keeps its own 24 MB total / 10 MB cache growth")
for tick in range(3,100):
    r=record(tick*100,[a,("b|1",37000000,15000000)])
assert db.execute("SELECT count(*) FROM sample").fetchone()[0]==4
print("PASS manual refreshes are compacted without losing the first reading")
r=record(12000,[a,("b|2",800000,9000)])
assert r["b|2"][8] is None
print("PASS reinstall starts a separate history")
r=record(2*day+20000,[a,("b|2",900000,30000)])
assert r["b|2"][8] is None
print("PASS old records are excluded from the rolling growth window")
r=record(3*day+80000,[a,("b|2",5200000000,30000)])
assert r["b|2"][8]==start+2*day+20000 and r["b|2"][4]+r["b|2"][3]-r["b|2"][9]==5199100000
print("PASS a delayed daily sample still detects growth after 24 h 1 min")
r=record(3*day+120000,[a,("b|2",5200000000,30000)])
assert r["b|2"][8]==start+3*day+80000
print("PASS a reading in the regular 24 h window takes precedence")
for i in range(3*24+1,34*24):
    record(i*3600000,[a,("b|2",900000+i,30000)])
assert db.execute("SELECT min(t) FROM sample").fetchone()[0] >= start+4*day-3600000
assert db.execute("SELECT count(*) FROM round").fetchone()[0] < 170
print("PASS simulated month rolls off and older points downsample")
