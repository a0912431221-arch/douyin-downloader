$ErrorActionPreference = 'Stop'
$reportDirectory = Join-Path $PSScriptRoot ('validation/manual-startup/' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$executable = Join-Path $PSScriptRoot 'dist/win-unpacked/DouyinDownloader.exe'
$previousDiagnosticDirectory = $env:DOUYIN_DIAGNOSTIC_DIR
$result = [ordered]@{
    checkedAt = (Get-Date).ToUniversalTime().ToString('o')
    finished = $false
    exitCode = $null
    loaded = $false
    smokeReportExists = $false
    startupLogExists = $false
    error = $null
}
$successful = $false
try {
    New-Item -ItemType Directory -Path $reportDirectory -Force | Out-Null
    if (-not (Test-Path -LiteralPath $executable -PathType Leaf)) {
        throw 'Missing dist/win-unpacked/DouyinDownloader.exe. Extract or build the complete application directory first.'
    }
    $env:DOUYIN_DIAGNOSTIC_DIR = $reportDirectory
    $profileDirectory = Join-Path $reportDirectory 'profile'
    $process = Start-Process -FilePath $executable -WorkingDirectory (Split-Path $executable -Parent) -ArgumentList @('--smoke-test', ('--user-data-dir="' + $profileDirectory + '"'), '--enable-logging=stderr') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $reportDirectory 'stdout.txt') -RedirectStandardError (Join-Path $reportDirectory 'stderr.txt') -PassThru
    # Keep a process handle so Windows PowerShell retains the exit code of a fast crash.
    $null = $process.Handle
    $result.finished = $process.WaitForExit(20000)
    if ($result.finished) { $result.exitCode = $process.ExitCode }
    $smokeReport = Join-Path $reportDirectory 'smoke-result.json'
    $result.smokeReportExists = Test-Path -LiteralPath $smokeReport -PathType Leaf
    $result.startupLogExists = Test-Path -LiteralPath (Join-Path $reportDirectory 'startup.jsonl') -PathType Leaf
    if ($result.smokeReportExists) {
        $report = Get-Content -LiteralPath $smokeReport -Raw -Encoding UTF8 | ConvertFrom-Json
        $result.loaded = $report.loaded -eq $true
    }
    $successful = $result.loaded -and $result.finished -and $result.exitCode -eq 0
} catch {
    $result.error = $_.Exception.Message
} finally {
    $env:DOUYIN_DIAGNOSTIC_DIR = $previousDiagnosticDirectory
    if (Test-Path -LiteralPath $reportDirectory -PathType Container) {
        $result | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $reportDirectory 'result.json') -Encoding UTF8
    }
}
if ($successful) {
    Write-Host '窗口启动检查通过。此检查不代表视频下载已验证。' -ForegroundColor Green
} else {
    Write-Host '窗口启动检查未通过，请查看 result.json 和日志。' -ForegroundColor Yellow
    if (-not $result.finished -and -not $result.error) { Write-Host '等待已达 20 秒；未强制结束程序。' }
}
Write-Host ('诊断目录：' + $reportDirectory)
if ($result.error) { Write-Host $result.error }
if ($successful) { exit 0 } else { exit 1 }
