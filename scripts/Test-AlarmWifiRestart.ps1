param(
    [Parameter(Mandatory = $true)]
    [string] $Serial,
    [string] $Adb = 'G:\Programme\AndroidSdk\platform-tools\adb.exe',
    [switch] $SkipBuild
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$targetPackage = 'io.github.nini1988.nightdream.noGms.alarmtests'
$testClass = 'com.firebirdberlin.nightdream.services.AlarmWifiRestartDeviceTest'
$runner = "$targetPackage.test/androidx.test.runner.AndroidJUnitRunner"
$results = Join-Path $projectRoot 'app\build\reports\alarm-wifi-restart-device'
New-Item -ItemType Directory -Force -Path $results | Out-Null

# Only this disposable installation is cleared or stopped, never the normal app.
function Reset-TestInstallation {
    $result = & $Adb -s $Serial shell pm clear $targetPackage
    if ($LASTEXITCODE -ne 0 -or "$result" -notmatch 'Success') {
        throw "Could not clear isolated test installation: $result"
    }
}

function Invoke-TestCase([string] $Method) {
    $output = & $Adb -s $Serial shell am instrument -w -r `
        -e hostRestartTest true -e class "$testClass#$Method" $runner
    $output | Set-Content -Encoding UTF8 (Join-Path $results "$Method.txt")
    $output | Write-Host
    return ($LASTEXITCODE -eq 0 -and "$output" -match 'OK \(1 test\)')
}

Push-Location $projectRoot
try {
    if (!$SkipBuild) {
        $env:JAVA_HOME = 'G:\Programme\AndroidStudio\jbr'
        $env:ANDROID_HOME = 'G:\Programme\AndroidSdk'
        & .\gradlew.bat -PisolatedAlarmTests=true :app:assembleNoGmsDebug `
            :app:assembleNoGmsDebugAndroidTest --console=plain
        if ($LASTEXITCODE -ne 0) { throw 'Instrumentation build failed' }
        & $Adb -s $Serial install -r 'app\build\outputs\apk\noGms\debug\app-noGms-debug.apk'
        if ($LASTEXITCODE -ne 0) { throw 'Isolated app installation failed' }
        & $Adb -s $Serial install -r `
            'app\build\outputs\apk\androidTest\noGms\debug\app-noGms-debug-androidTest.apk'
        if ($LASTEXITCODE -ne 0) { throw 'Test APK installation failed' }
    }

    Reset-TestInstallation
    Write-Host 'Control: scheduled alarm, regular stop, radio start/stop, shutdown job requested'
    $controlPassed = Invoke-TestCase 'orderlyAlarmStopThenRadioSchedulesWifiShutdown'
    if (!$controlPassed) { throw 'Control failed; restart reproduction is not yet meaningful' }

    foreach ($scenario in @(
        'orderlyAlarmStopThenReopenedAppAndRadioSchedulesWifiShutdown',
        'backgroundAlarmKeepsWifiAcrossActivityRestart',
        'backgroundRadioKeepsWifiAcrossActivityRestart',
        'oneMinuteRadioSnoozeKeepsWifi',
        'fourMinuteRadioSnoozeKeepsWifi'
    )) {
        Reset-TestInstallation
        Write-Host "Lifecycle scenario: $scenario"
        if (!(Invoke-TestCase $scenario)) { throw "Lifecycle test failed: $scenario" }
    }

    Reset-TestInstallation
    Write-Host 'Restart: wait for actual alarm playback, then force-stop its process'
    $prepareOutput = Join-Path $results 'prepareAlarmForAbruptRestart.txt'
    $prepareErrors = Join-Path $results 'prepareAlarmForAbruptRestart.stderr.txt'
    $prepare = Start-Process -FilePath $Adb -ArgumentList @(
        '-s', $Serial, 'shell', 'am', 'instrument', '-w', '-r',
        '-e', 'hostRestartTest', 'true',
        '-e', 'class', "$testClass#prepareAlarmForAbruptRestart", $runner
    ) -WindowStyle Hidden -PassThru -RedirectStandardOutput $prepareOutput `
        -RedirectStandardError $prepareErrors
    try {
        $deadline = (Get-Date).AddSeconds(100)
        $alarmProcessId = $null
        while ((Get-Date) -lt $deadline) {
            $marker = & $Adb -s $Serial shell `
                "run-as $targetPackage cat files/alarm-restart-ready.txt 2>/dev/null"
            if ($LASTEXITCODE -eq 0 -and "$marker".Trim() -match '^\d+$') {
                $alarmProcessId = "$marker".Trim()
                break
            }
            if ($prepare.HasExited) { break }
            Start-Sleep -Milliseconds 500
        }
        if (!$alarmProcessId) {
            Get-Content $prepareOutput | Write-Host
            throw 'Preparation never reached real alarm playback; no reproduction established'
        }
        $running = & $Adb -s $Serial shell pidof $targetPackage
        if (("$running".Trim() -split ' ') -notcontains $alarmProcessId) {
            throw 'Prepared alarm process is no longer alive'
        }
        Write-Host "Force-stopping live alarm process $alarmProcessId"
        & $Adb -s $Serial shell am force-stop $targetPackage
        if (!$prepare.WaitForExit(10000)) { throw 'Instrumentation did not exit after force-stop' }
        $remaining = & $Adb -s $Serial shell pidof $targetPackage
        if ("$remaining".Trim()) { throw "App process survived force-stop: $remaining" }

        Write-Host 'New process: real radio playback, radio stop, verify shutdown job requested'
        $restartPassed = Invoke-TestCase 'radioAfterAbruptRestartSchedulesWifiShutdown'
    } finally {
        if (!$prepare.HasExited) {
            & $Adb -s $Serial shell am force-stop $targetPackage
            $prepare.WaitForExit(10000) | Out-Null
        }
        $prepare.Dispose()
    }
    Write-Host "Control passed: $controlPassed; restart passed: $restartPassed"
    Write-Host "Reports: $results"
    if (!$controlPassed -or !$restartPassed) { throw 'Device regression test failed; see reports' }
} finally {
    & $Adb -s $Serial logcat -d -s AlarmWifiRestartDeviceTest:I AlarmWifiService:I `
        RadioStreamService:D '*:S' | Set-Content -Encoding UTF8 (Join-Path $results 'logcat.txt')
    # The test requires WiFi initially on; also restore it if a preparation failure interrupted it.
    & $Adb -s $Serial shell svc wifi enable
    & $Adb -s $Serial shell am force-stop $targetPackage
    Pop-Location
}
