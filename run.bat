@echo off
REM SmartVision+ - build and run (Windows)
cd /d "%~dp0"
chcp 65001 >nul

where javac >nul 2>&1 || (echo [ERROR] Java JDK 11 or newer is required. Install it and try again. & pause & exit /b 1)

dir /b lib\mysql-connector*.jar >nul 2>&1 || (
  echo Downloading MySQL JDBC driver...
  curl -L --fail -o lib\mysql-connector-j-8.4.0.jar https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar || (
    echo [ERROR] Could not download the driver. Download mysql-connector-j-8.4.0.jar manually into the lib folder.
    pause & exit /b 1
  )
)

if not exist config.properties (
  copy config.example.properties config.properties >nul
  echo Created config.properties from config.example.properties - set your MySQL login there.
)

echo Compiling...
if exist out rmdir /s /q out
javac -encoding UTF-8 -d out src\*.java || (pause & exit /b 1)

echo Starting SmartVision+ ...
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "out;lib\*" SmartVisionServer
pause
