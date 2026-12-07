param(
  [string]$OutDir = 'dist/fix-0.1.4',
  [string]$Archive = 'dist/douyin-downloader-windows-x64-0.1.4.zip'
)
$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$parent = Split-Path $project -Parent
$env:ELECTRON_BUILDER_CACHE = Join-Path $parent '.tools/electron-builder-cache'
$env:CSC_IDENTITY_AUTO_DISCOVERY = 'false'
$env:PATH = (Join-Path $parent '.tools/windows-build-bin') + [IO.Path]::PathSeparator + $env:PATH
$cli = Join-Path $parent 'desktop/node_modules/electron-builder/out/cli/cli.js'
$runtime = Join-Path $parent '.tools/electron-dist/electron-v45.6.1-win32-x64.zip'
Push-Location -LiteralPath $project
try {
  & node $cli --win --dir --x64 --publish never ('--config.electronDist=' + $runtime) ('--config.directories.output=' + $OutDir)
  if ($LASTEXITCODE -ne 0) { throw 'Windows packaging failed.' }
  $unpacked = Join-Path $project (Join-Path $OutDir 'win-unpacked')
  $archivePath = Join-Path $project $Archive
  Compress-Archive -Path (Join-Path $unpacked '*') -DestinationPath $archivePath -Force -CompressionLevel Fastest
  Get-FileHash -LiteralPath $archivePath -Algorithm SHA256
} finally { Pop-Location }
