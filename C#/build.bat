@echo off
rem Builds QrSnip.exe with the C# compiler that ships with Windows.
cd /d "%~dp0"
"%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /codepage:65001 /optimize+ /target:winexe /out:QrSnip.exe /win32manifest:src\app.manifest /r:lib\zxing.dll /resource:lib\zxing.dll,zxing.dll src\QrSnip.cs
exit /b %ERRORLEVEL%
