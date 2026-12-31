#!/bin/bash
set -eu
dir=../tools/robo
cp=$(find "$dir" -name '*.jar' ! -name 'android-all*' | paste -sd:)
mkdir -p build/ui
ffmpeg -loglevel error -y -f lavfi -i testsrc2=s=640x360:r=12:d=15 -c:v libx264 -threads 2 -crf 25 -preset ultrafast -pix_fmt yuv420p -movflags +faststart build/sample.mp4
java -jar ../tools/ecj.jar -proc:none -8 -bootclasspath "../tools/android-35/android.jar:../tools/android-15/core-lambda-stubs.jar" -encoding UTF-8 -warn:none -cp "$cp" -d build/ui src tests/AlbumTest.java tests/VideoTest.java tests/ExportTest.java tests/SelectionTest.java
java -Drobolectric.offline=true -Drobolectric.dependency.dir="$dir" -cp "build/ui:$cp:../tools/android-35/android.jar" org.junit.runner.JUnitCore ${TESTS:-cn.cangguang.album.VideoTest cn.cangguang.album.AlbumTest cn.cangguang.album.ExportTest cn.cangguang.album.SelectionTest}
