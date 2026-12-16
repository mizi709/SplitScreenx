#!/bin/bash
set -eu
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$d" integration/*.java
java -cp "$d" com.splitscreenx.auto.ui.GeometryTest
