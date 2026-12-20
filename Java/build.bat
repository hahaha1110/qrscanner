@echo off
rem Builds QrSnip.jar (one file, libraries included). Needs JDK 9 or later on PATH.
setlocal
cd /d "%~dp0"
if exist build rmdir /s /q build
mkdir build

javac --release 8 -Xlint:-options -encoding UTF-8 -cp "lib/*" -d build src/qrsnip/*.java || exit /b 1

cd build
for %%J in (..\lib\*.jar) do jar xf "%%J" || exit /b 1
rem Keep only the Windows native libraries of JNA.
for /d %%D in (com\sun\jna\*-*) do (
  echo %%~nxD| findstr /b /c:"win32-" >nul || rmdir /s /q "%%D"
)
del /q META-INF\MANIFEST.MF module-info.class 2>nul
if exist META-INF\versions rmdir /s /q META-INF\versions
cd ..

>build\manifest.txt echo Main-Class: qrsnip.Main
>>build\manifest.txt echo Enable-Native-Access: ALL-UNNAMED
move /y build\manifest.txt manifest.tmp >nul
jar cfm QrSnip.jar manifest.tmp -C build . || exit /b 1
del manifest.tmp
rmdir /s /q build
echo Built QrSnip.jar
