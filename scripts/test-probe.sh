#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
source_dir=app/src/main
classes=build/test-classes
mkdir -p "$classes"
javac -Xlint:all -Werror -d "$classes" \
  "$source_dir/java/io/github/csadow/brainrotfilter/ProbePolicy.java" \
  "$source_dir/java/io/github/csadow/brainrotfilter/ViewerBlocker.java" \
  tests/ProbePolicyTest.java tests/ViewerBlockerTest.java
java -cp "$classes" io.github.csadow.brainrotfilter.ProbePolicyTest
java -cp "$classes" io.github.csadow.brainrotfilter.ViewerBlockerTest
