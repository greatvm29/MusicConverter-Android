#!/usr/bin/env bash
# Real-file tests: builds MP3s with ffmpeg, tags them with the Java core, reads them back with
# ffprobe (an independent implementation) and checks the audio is untouched.
# Needs: JDK (javac/java), ffmpeg + ffprobe (with libmp3lame), python3.
set -u
cd "$(dirname "$0")/.."
JAVAC="javac"; command -v javac >/dev/null 2>&1 || JAVAC="java -m jdk.compiler/com.sun.tools.javac.Main"
OUT=$(mktemp -d); W=$(mktemp -d)
$JAVAC -encoding UTF-8 -d "$OUT" app/src/main/java/com/musicconverter/app/core/*.java \
      tests/java/com/musicconverter/app/core/Cli.java 2>&1 | grep -v JAVA_TOOL
CLI="java -Dfile.encoding=UTF-8 -cp $OUT com.musicconverter.app.core.Cli"
cd "$W"; pass=0; fail=0
ok(){ pass=$((pass+1)); }; bad(){ fail=$((fail+1)); echo "FAIL: $1"; }

S="sine=frequency=440:duration"
mk(){ ffmpeg -v error -f lavfi -i "$S=$2" "${@:3}" "$1.mp3"; }
mk plain_cbr 12.34 -c:a libmp3lame -b:a 192k
mk v24 12.34 -c:a libmp3lame -b:a 192k -id3v2_version 4 -metadata title="OLD TITLE" -metadata artist="OLD"
mk v23 12.34 -c:a libmp3lame -b:a 192k -id3v2_version 3 -metadata title="OLD3"
mk v1 12.34 -c:a libmp3lame -b:a 192k -write_id3v1 1 -metadata title="V1"
mk vbr 61.5 -c:a libmp3lame -q:a 4
mk mono48 3.2 -c:a libmp3lame -b:a 320k -ar 48000 -ac 1
mk mpeg2_22k 20.1 -c:a libmp3lame -b:a 64k -ar 22050 -ac 1
mk mp3_32k 15.0 -c:a libmp3lame -b:a 128k -ar 32000
mk long 240.7 -c:a libmp3lame -b:a 192k
mk noxing 12.34 -c:a libmp3lame -b:a 192k -write_xing 0
ffmpeg -v error -f lavfi -i "testsrc=size=600x600:rate=1" -frames:v 1 -q:v 3 cover.jpg
cat > lyrics.txt <<'L'
[00:01.00]Look at the stars
[00:03.50]Look how they shine for you
[00:06.00]حبيبي يا نور العين
[00:08.00]你好，世界 🎵
L

echo "== duration reader vs ffprobe =="
for f in plain_cbr v24 v23 v1 vbr mono48 mpeg2_22k mp3_32k long noxing; do
  mine=$($CLI duration $f.mp3 2>/dev/null | tail -1)
  ref=$(ffprobe -v error -show_entries format=duration -of csv=p=0 $f.mp3)
  python3 -c "import sys; sys.exit(0 if abs($mine-$ref) < 0.1 else 1)" && ok || bad "duration $f ($mine vs $ref)"
done

echo "== tags readable by ffprobe, audio unchanged =="
for f in plain_cbr v24 v23 v1 vbr mono48 mpeg2_22k mp3_32k long noxing; do
  $CLI tag $f.mp3 out_$f.mp3 "Yellow" "Coldplay" "Coldplay" "Parachutes" "Rock" lyrics.txt cover.jpg 2>/dev/null
  json=$(ffprobe -v error -show_entries format_tags:stream=codec_name,codec_type,width,height -of json out_$f.mp3)
  python3 - "$json" "$f" <<'PY' || bad "tags $f"
import json,sys
d=json.loads(sys.argv[1]); tags={k.lower():v for k,v in d["format"].get("tags",{}).items()}
errs=[]
for k,v in (("title","Yellow"),("artist","Coldplay"),("album_artist","Coldplay"),("album","Parachutes"),("genre","Rock")):
    if tags.get(k)!=v: errs.append(f"{k}={tags.get(k)!r}")
lyr=[v for k,v in tags.items() if k.startswith("lyrics")]
if not lyr or "حبيبي يا نور العين" not in lyr[0] or "🎵" not in lyr[0] or "[00:03.50]" not in lyr[0]: errs.append("lyrics")
vids=[s for s in d["streams"] if s["codec_type"]=="video"]
if len(vids)!=1 or vids[0]["codec_name"]!="mjpeg" or (vids[0]["width"],vids[0]["height"])!=(600,600): errs.append("cover")
if [v for v in tags.values() if v in ("OLD TITLE","OLD","OLD3","V1")]: errs.append("old tag leaked")
sys.exit(1 if errs else 0)
PY
  [ $? -eq 0 ] && ok
  a=$(ffmpeg -v error -i $f.mp3 -map 0:a -f md5 - 2>&1); b=$(ffmpeg -v error -i out_$f.mp3 -map 0:a -f md5 - 2>&1)
  [ "$a" = "$b" ] && [ -n "$a" ] && ok || bad "audio changed $f"
  ffmpeg -v error -i out_$f.mp3 -f null - 2>err.txt; [ -s err.txt ] && bad "decode warnings $f" || ok
done

echo "== lyrics decision pipeline =="
printf "Look at the stars\nLook how they shine\nFor you it was all yellow\nI drew a line" > plain.txt
printf "[ar:Coldplay]\n[00:02.00]Look at the stars\n[00:04.50]Look how they shine\n[00:07.00]For you it was all yellow\n[00:10.00]I drew a line\n" > synced.txt
lyr(){ ffprobe -v error -show_entries format_tags=lyrics-eng -of default=nw=1:nk=1 "$1" | tr '\n' '|'; }
$CLI pipeline plain_cbr.mp3 pA.mp3 Yellow Coldplay Yellow Coldplay 12 plain.txt synced.txt >/dev/null 2>&1
lyr pA.mp3 | grep -q '^\[00:02.00\]Look at the stars|\[00:04.50\]' && ok || bad "synced when lengths match"
$CLI pipeline plain_cbr.mp3 pB.mp3 Yellow Coldplay Yellow Coldplay 200 plain.txt synced.txt >/dev/null 2>&1
L=$(lyr pB.mp3); echo "$L" | grep -q 'Look at the stars|' && ! echo "$L" | grep -q '\[0' && ok || bad "plain when lengths differ"
$CLI pipeline plain_cbr.mp3 pC.mp3 Yellow Coldplay Clocks Coldplay 12 plain.txt synced.txt >/dev/null 2>&1
[ -z "$(lyr pC.mp3)" ] && ok || bad "no lyrics for a different song"

echo; echo "integration: $pass passed, $fail failed"
[ $fail -eq 0 ]
