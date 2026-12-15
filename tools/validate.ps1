$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$androidProtocol = Join-Path $projectRoot "android-camera-remote\app\src\main\java\com\peter\garmin\camera\RemoteProtocol.kt"
$watchProtocol = Join-Path $projectRoot "garmin-watch-remote\source\RemoteProtocol.mc"
$manifest = Join-Path $projectRoot "garmin-watch-remote\manifest.xml"

$xmlErrors = @()
Get-ChildItem -Path $projectRoot -Recurse -Filter "*.xml" | ForEach-Object {
    try {
        $text = [System.IO.File]::ReadAllText($_.FullName, [System.Text.Encoding]::UTF8)
        $document = New-Object System.Xml.XmlDocument
        $document.LoadXml($text)
    }
    catch {
        $xmlErrors += "$($_.FullName): $($_.Exception.Message)"
    }
}

if ($xmlErrors.Count -gt 0) {
    throw "Invalid XML:`n$($xmlErrors -join "`n")"
}

$manifestText = [System.IO.File]::ReadAllText($manifest)
$androidText = [System.IO.File]::ReadAllText($androidProtocol)
$watchText = [System.IO.File]::ReadAllText($watchProtocol)
$uuidPattern = '[0-9a-f]{32}'
$manifestUuid = [regex]::Match($manifestText, "id=`"($uuidPattern)`"").Groups[1].Value
$androidUuid = [regex]::Match($androidText, "WATCH_APP_ID = `"($uuidPattern)`"").Groups[1].Value

if ([string]::IsNullOrWhiteSpace($manifestUuid) -or $manifestUuid -ne $androidUuid) {
    throw "Watch application UUID does not match Android protocol UUID."
}

$requiredTypes = @(
    "hello",
    "capture",
    "ready",
    "capture_started",
    "captured",
    "error"
)

foreach ($messageType in $requiredTypes) {
    if (-not $androidText.Contains("`"$messageType`"")) {
        throw "Android protocol is missing message type: $messageType"
    }
    if (-not $watchText.Contains("`"$messageType`"")) {
        throw "Watch protocol is missing message type: $messageType"
    }
}

$wrapperJar = Join-Path $projectRoot "android-camera-remote\gradle\wrapper\gradle-wrapper.jar"
if (-not (Test-Path -LiteralPath $wrapperJar)) {
    throw "Gradle wrapper JAR is missing."
}

$fileCount = (Get-ChildItem -Path $projectRoot -Recurse -File).Count
Write-Output "Validation passed."
Write-Output "Files: $fileCount"
Write-Output "Protocol UUID: $manifestUuid"
Write-Output "XML files: valid"
Write-Output "Message types: $($requiredTypes -join ', ')"

