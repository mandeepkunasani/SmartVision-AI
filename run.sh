#!/usr/bin/env bash
# SmartVision+ - build and run (macOS / Linux)
set -e
cd "$(dirname "$0")"

command -v javac >/dev/null || { echo "[ERROR] Java JDK 11 or newer is required."; exit 1; }

if ! ls lib/mysql-connector*.jar >/dev/null 2>&1; then
  echo "Downloading MySQL JDBC driver..."
  curl -L --fail -o lib/mysql-connector-j-8.4.0.jar \
    https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar
fi

echo "Compiling..."
rm -rf out
javac -encoding UTF-8 -d out src/*.java

echo "Starting SmartVision+ ..."
exec java -Dfile.encoding=UTF-8 -cp "out:lib/*" SmartVisionServer
