# The demo video, played on a 1080 x 2400 phone while screenrecord runs. Coordinates are for that screen.
# Open the first photo in Pocket Editor, then from the PC:
#   adb push demo/demo.sh /data/local/tmp/demo.sh
#   adb shell 'screenrecord --bit-rate 24000000 /sdcard/demo.mp4 & R=$!; sleep 0.5;
#              PHOTO2=content://media/external/images/media/<id> sh /data/local/tmp/demo.sh; kill -INT $R; wait $R'
#   adb pull /sdcard/demo.mp4
#   ffmpeg -i demo.mp4 -vf "fps=60,scale=720:1600:flags=lanczos,format=yuv420p" -c:v libx264 -crf 20 -movflags +faststart docs/demo.mp4

T() { input tap "$1" "$2"; }
S() { input swipe "$1" "$2" "$3" "$4" "$5"; }
LOOKS() { T 206 2244; }
LIGHT() { T 540 2244; }
CROP() { T 874 2244; }
RULER=2088
CHIP=1893

sleep 1.5
# ---- Looks: swipe the photo, the next look sweeps across it
S 900 1000 250 1000 500; sleep 1.2
S 900 1000 250 1000 500; sleep 1.2
S 900 1000 250 1000 500; sleep 1.2
S 900 1000 250 1000 500; sleep 1.2
S 250 1000 900 1000 500; sleep 1.0
# the thumbnails scroll; tap one
S 900 1864 260 1864 450; sleep 0.8
T 553 1864; sleep 1.6
# strength, then back up
S 540 $RULER 820 $RULER 900; sleep 0.5
S 820 $RULER 420 $RULER 900; sleep 0.8
# hold the photo: the original
S 540 1000 541 1000 1400; sleep 0.8

# ---- Light: the look's values are on the sliders
LIGHT; sleep 1.0
T 300 $CHIP; sleep 0.5
S 720 $RULER 470 $RULER 900; sleep 0.6
T 648 $CHIP; sleep 0.5
S 420 $RULER 640 $RULER 900; sleep 0.6
# tap the chosen one again: off, and on
T 648 $CHIP; sleep 1.0
T 648 $CHIP; sleep 0.8
# to the end of the row: vignette
S 1000 $CHIP 120 $CHIP 300; sleep 0.3
S 1000 $CHIP 120 $CHIP 300; sleep 0.3
S 1000 $CHIP 120 $CHIP 300; sleep 0.8
T 748 $CHIP; sleep 0.5
S 760 $RULER 480 $RULER 900; sleep 0.8
# undo, undo, redo
T 228 192; sleep 0.8
T 228 192; sleep 0.8
T 340 192; sleep 0.9

# ---- Crop
CROP; sleep 1.1
S 540 1818 380 1818 1200; sleep 0.7
T 547 1962; sleep 1.1
T 445 1962; sleep 1.1
T 394 2096; sleep 1.3
T 506 2096; sleep 1.3
T 506 2096; sleep 1.3
T 652 2096; sleep 1.2

# ---- Seam carving, on another photo
am start -a android.intent.action.VIEW -d "$PHOTO2" -t image/jpeg --grant-read-uri-permission \
    -n app.pocketeditor/.MainActivity > /dev/null
sleep 2.4
LIGHT; sleep 0.8
S 1000 $CHIP 120 $CHIP 300; sleep 0.3
S 1000 $CHIP 120 $CHIP 300; sleep 0.3
S 1000 $CHIP 120 $CHIP 300; sleep 0.8
T 938 $CHIP; sleep 0.6
S 820 $RULER 300 $RULER 1800; sleep 1.6
S 540 1000 541 1000 1400; sleep 0.8

# ---- Save
T 979 192; sleep 3.0
