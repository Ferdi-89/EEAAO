$ErrorActionPreference = "Stop"
$csc = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if (-not (Test-Path $csc)) {
    throw "csc.exe (.NET Framework 4.x) tidak ditemukan."
}
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$dist = Join-Path $here "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$outExe = Join-Path $dist "EEAAO-Desktop.exe"
$src = Join-Path $here "EeaaoDesktop.cs"

& $csc /nologo /target:winexe /optimize+ /out:$outExe `
    /r:System.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll `
    /r:System.Net.Http.dll /r:System.Security.dll /r:System.Web.Extensions.dll `
    $src
if ($LASTEXITCODE -ne 0) { throw "Build EEAAO-Desktop.exe gagal." }

$sizeKb = [math]::Round((Get-Item $outExe).Length / 1KB, 1)
Write-Host "Built: $outExe ($sizeKb KB)"
