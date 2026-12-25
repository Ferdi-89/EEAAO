@echo off
setlocal
set CSC=C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe
if not exist "%CSC%" (
  echo csc.exe ^(.NET Framework 4.x^) tidak ditemukan.
  exit /b 1
)
if not exist "%~dp0dist" mkdir "%~dp0dist"
"%CSC%" /nologo /target:winexe /optimize+ /out:"%~dp0dist\EEAAO-Desktop.exe" ^
  /r:System.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll ^
  /r:System.Net.Http.dll /r:System.Security.dll /r:System.Web.Extensions.dll ^
  "%~dp0EeaaoDesktop.cs"
if errorlevel 1 exit /b 1
echo Built: %~dp0dist\EEAAO-Desktop.exe
