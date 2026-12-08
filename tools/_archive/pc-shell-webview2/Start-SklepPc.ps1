# Uruchamia Sklep Unilever PC (WebView2 shell — F4).
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$exe = Join-Path $root 'dist\win-x64\SklepUnileverPc.exe'
if (-not (Test-Path $exe)) {
    Write-Host "Brak builda. Buduję…"
    $dotnet = Join-Path $env:USERPROFILE 'dotnet-sdk-8\dotnet.exe'
    if (-not (Test-Path $dotnet)) { $dotnet = 'dotnet' }
    & $dotnet publish -c Release -r win-x64 --self-contained true `
        -p:PublishSingleFile=true `
        -p:IncludeNativeLibrariesForSelfExtract=true `
        -o (Join-Path $root 'dist\win-x64')
}
Start-Process -FilePath $exe -WorkingDirectory (Split-Path $exe)
Write-Host "Uruchomiono: $exe"
