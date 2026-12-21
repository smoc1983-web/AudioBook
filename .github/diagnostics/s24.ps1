# Read-only AudioBook diagnostics. Paste the whole block into PowerShell in platform-tools.
& {
    $adb = Join-Path (Get-Location) 'adb.exe'
    if (!(Test-Path $adb)) { Write-Warning 'Open PowerShell inside platform-tools.'; return }
    $model = & $adb -d shell getprop ro.product.model
    if ($LASTEXITCODE -ne 0 -or "$model".Trim() -ne 'SM-S921B') {
        Write-Warning 'Connect one SM-S921B by USB and approve debugging on the phone.'; return
    }
    $pkg = 'com.audiobookdownloader.preview'
    $report = @('SM-S921B', "Android SDK: $(& $adb -d shell getprop ro.build.version.sdk)")
    $base = & $adb -d shell pm path $pkg
    $path = $base | Where-Object { $_ -match '^package:/data/app/[A-Za-z0-9._~=/+-]+/base\.apk$' } | Select-Object -First 1
    if ($path) {
        $report += (& $adb -d shell dumpsys package $pkg | Select-String '^\s*(versionCode|versionName|primaryCpuAbi)=' | ForEach-Object { $_.Line.Trim() })
        $hash = & $adb -d shell sha256sum ($path.Substring(8))
        if ("$hash" -match '^([0-9a-f]{64})') { $report += "Installed SHA256: $($Matches[1])" }
    } else { $report += 'Installed base.apk not found for this package and profile' }
    foreach ($file in 'Audiobook-Preview-arm64-v8a.apk','Audiobook-Preview.apk') {
        $hash = & $adb -d shell sha256sum "/sdcard/Download/$file" 2>$null
        if ("$hash" -match '^([0-9a-f]{64})') { $report += "$file SHA256: $($Matches[1])" }
        else { $report += "$file not readable in Download" }
    }
    $start = & $adb -d shell date '+%s'
    if ("$start" -notmatch '^\d{10}$') { Write-Warning 'No device clock'; return }
    Read-Host 'Open the ARM64 APK in My Files now. After the error press Enter here' | Out-Null
    $pattern = 'INSTALL_(?:FAILED|PARSE_FAILED)_[A-Z0-9_]+|STATUS_FAILURE[A-Z_]*|(?:status|returnCode|errorCode|legacyStatus)\s*[:=]\s*-?\d+|signature[s]? (?:do not match|mismatch)|invalid apk|failed to parse|permission denial|SecurityException|FileNotFoundException|blocked by policy|auto blocker'
    $codes = & $adb -d logcat -d -b main -b system -b events -v brief -t "${start}.000" |
        Where-Object { $_ -match 'PackageInstaller|PackageManager|PackageParser|Installd|MyFiles|audiobookdownloader|INSTALL_(FAILED|PARSE_FAILED)' } |
        ForEach-Object { [regex]::Matches($_,$pattern,'IgnoreCase') | ForEach-Object { $_.Value } } |
        Sort-Object -Unique
    if ($codes) { $report += $codes } else { $report += 'No matching installer code in accessible logs' }
    $report | Set-Content -Encoding UTF8 -Path './AudioBook-S24.txt'
    $report
}
