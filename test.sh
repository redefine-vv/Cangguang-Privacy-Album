#!/bin/bash
set -eu
mkdir -p build/tests
java -jar ../tools/ecj.jar -proc:none -17 -encoding UTF-8 -d build/tests src/cn/cangguang/album/Vault.java tests/VaultTest.java
java -cp build/tests cn.cangguang.album.VaultTest
