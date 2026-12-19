#!/bin/bash
# 把 App 的 K 线在电脑上渲染成 PNG 并和网页画布拼图对比。
# 用法：tools/chart-render/render.sh <cmp 数据目录> <输出目录> code...
set -e
cd "$(dirname "$0")/../.."
G=~/.gradle/caches/modules-2/files-2.1
J=~/android-tools/jdk17/bin
find1() { find $G -name "$1" | head -1; }
KC=$(find1 kotlin-compiler-embeddable-1.9.24.jar)
STD=$(find1 kotlin-stdlib-1.9.24.jar)
CP="$KC:$STD:$(find1 kotlin-script-runtime-1.9.24.jar):$(find1 kotlin-reflect-1.9.20.jar):$(find1 trove4j-1.0.20200330.jar):$(find1 kotlin-daemon-embeddable-1.9.24.jar):$(find1 'annotations-13.0.jar')"
JSON=$(find1 json-20240303.jar)
OUT=/tmp/chart-render-classes
rm -rf $OUT; mkdir -p $OUT
SRC="app/src/main/java/com/gushiin/app/chart"
FILES=$(ls $SRC/*.kt | grep -v AndroidGfx.kt)
$J/java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -cp "$STD:$JSON" -d $OUT -jvm-target 17 -nowarn $FILES tools/chart-render/*.kt
$J/java -Djava.awt.headless=true -cp "$OUT:$STD:$JSON" com.gushiin.app.chart.RenderKt "$1" app "$2" "${@:3}"
