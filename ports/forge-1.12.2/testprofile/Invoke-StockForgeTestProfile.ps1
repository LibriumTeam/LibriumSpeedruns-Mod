param(
    [Parameter(Mandatory)][string]$Java8,
    [Parameter(Mandatory)][string]$RunDir,
    [Parameter(Mandatory)][string]$ArtifactDir,
    [Parameter(Mandatory)][string]$ModJar,
    [Parameter(Mandatory)][string]$DriverJar,
    [Parameter(Mandatory)][string]$ServerJar,
    [string]$GradleCache = (Join-Path $env:USERPROFILE '.gradle/caches'),
    [ValidateSet('gameplay', 'realtime', 'realtime-seed', 'realtime-restore')]
    [string]$Mode = 'gameplay',
    [int]$FixturePort = 0,
    [int]$TimeoutSeconds = 240
)

# Independent Forge 1.12.2 test profile. It launches the exact stock Forge universal JAR
# (verified by SHA-1, size and fixed SHA-256) plus the vanilla client JAR on a local-only
# classpath. It never downloads game assets or touches the global Gradle cache, and it
# prepares a fresh isolated run directory with a loopback-only dedicated server config.

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$root = $PSScriptRoot

function Get-FileHashHex([string]$Path, [string]$Algorithm) {
    $algorithmObject = [Security.Cryptography.HashAlgorithm]::Create($Algorithm)
    try {
        $stream = [IO.File]::OpenRead($Path)
        try {
            return ([BitConverter]::ToString($algorithmObject.ComputeHash($stream)) -replace '-', '').ToLowerInvariant()
        } finally { $stream.Dispose() }
    } finally { $algorithmObject.Dispose() }
}

$forge = Get-Content -LiteralPath (Join-Path $root 'version.json') -Raw | ConvertFrom-Json
$gameCache = Join-Path $GradleCache 'forge_gradle/minecraft_repo/versions/1.12.2'
$mojang = Get-Content -LiteralPath (Join-Path $gameCache 'version.json') -Raw | ConvertFrom-Json
$expectedForgeSha256 = 'ff578d670d2c720a72f8fff31ea3d6868595c7e980ecdecba3254f307ef2c2a9'
$expectedServerSha1 = '886945bfb2b978778c3a0288fd7fab09d315b25f'
$expectedServerSize = 30222121

$run = [IO.Path]::GetFullPath($RunDir)
$artifacts = [IO.Path]::GetFullPath($ArtifactDir)
$serverJarFull = [IO.Path]::GetFullPath($ServerJar)
$modJarFull = [IO.Path]::GetFullPath($ModJar)
$driverJarFull = [IO.Path]::GetFullPath($DriverJar)

$restoreMode = $Mode -eq 'realtime-restore'
if (Test-Path -LiteralPath $run) {
    if ($restoreMode) {
        if (-not (Test-Path -LiteralPath (Join-Path $run 'config/librium-speedruns.json'))) {
            throw "Restore mode requires an existing refresh-only config in RunDir: $run"
        }
    } elseif ((Get-ChildItem -LiteralPath $run -Force | Measure-Object).Count -gt 0) {
        throw "RunDir must be fresh and empty for the isolated Forge test profile: $run"
    }
}
if ($restoreMode -and $FixturePort -le 0) {
    $existingConfigPath = Join-Path $run 'config/librium-speedruns.json'
    $existingConfig = Get-Content -LiteralPath $existingConfigPath -Raw | ConvertFrom-Json
    $existingSite = [Uri][string]$existingConfig.site
    if (-not $existingSite.IsAbsoluteUri -or $existingSite.Scheme -ne 'http' -or
        $existingSite.Host -ne '127.0.0.1' -or $existingSite.Port -le 0) {
        throw "Restore mode requires the preserved loopback fixture port in config: $existingConfigPath"
    }
    $FixturePort = $existingSite.Port
}
if (-not (Test-Path -LiteralPath $serverJarFull) -or (Get-Item -LiteralPath $serverJarFull).Length -ne $expectedServerSize -or
    (Get-FileHashHex $serverJarFull 'SHA1') -ne $expectedServerSha1) {
    throw "Official Minecraft 1.12.2 server JAR is missing or has wrong size/SHA-1: $serverJarFull"
}
if (-not (Test-Path -LiteralPath $modJarFull)) { throw "Packaged product JAR is missing: $modJarFull" }
if (-not (Test-Path -LiteralPath $driverJarFull)) { throw "Test profile driver JAR is missing: $driverJarFull" }

New-Item -ItemType Directory -Force -Path $run | Out-Null
New-Item -ItemType Directory -Force -Path $artifacts | Out-Null
$mods = Join-Path $run 'mods'
$logs = Join-Path $run 'logs'
$natives = Join-Path $run 'natives'
$config = Join-Path $run 'config'
$serverDir = Join-Path $run 'server'
New-Item -ItemType Directory -Force -Path $mods, $logs, $natives, $config, $serverDir | Out-Null
Copy-Item -LiteralPath $modJarFull -Destination (Join-Path $mods (Split-Path -Leaf $modJarFull))
Copy-Item -LiteralPath $driverJarFull -Destination (Join-Path $mods 'speedruns-test-profile-driver.jar')
if (-not $restoreMode) {
    '{"site":"http://127.0.0.1:1","api":"http://127.0.0.1:1/speedruns","refreshToken":""}' |
        Set-Content -LiteralPath (Join-Path $config 'librium-speedruns.json') -Encoding ASCII
}

@('version:1343', 'guiScale:2', 'renderDistance:4', 'fullscreen:false', 'realmsNotifications:false',
  'pauseOnLostFocus:false', 'lang:en_us', 'soundCategory_master:0.0', 'soundCategory_music:0.0',
  'soundCategory_record:0.0', 'soundCategory_weather:0.0', 'soundCategory_block:0.0') |
    Set-Content -LiteralPath (Join-Path $run 'options.txt') -Encoding ASCII

'eula=true' | Set-Content -LiteralPath (Join-Path $serverDir 'eula.txt') -Encoding ASCII
@('server-ip=127.0.0.1', 'server-port=25575', 'online-mode=false', 'level-name=world',
  'level-type=FLAT', 'spawn-protection=0', 'max-players=2', 'allow-nether=false',
  'enable-rcon=false', 'spawn-monsters=false', 'spawn-npcs=false', 'spawn-animals=false',
  'difficulty=0', 'pvp=false', 'gamemode=0', 'force-gamemode=true', 'view-distance=4',
  'motd=Librium Forge Test Server') |
    Set-Content -LiteralPath (Join-Path $serverDir 'server.properties') -Encoding ASCII

function Get-CachedLibraryPath($coordinate, $leaf, $sha1) {
    $parts = $coordinate.Split(':')
    $candidates = @()
    $moduleDir = Join-Path $GradleCache "modules-2/files-2.1/$($parts[0])/$($parts[1])/$($parts[2])"
    if (Test-Path -LiteralPath $moduleDir) {
        $candidates += @(Get-ChildItem -LiteralPath $moduleDir -Recurse -Filter $leaf -ErrorAction SilentlyContinue).FullName
    }
    $mavenDir = Join-Path $GradleCache "forge_gradle/maven_downloader/$($parts[0].Replace('.', '/'))/$($parts[1])/$($parts[2])"
    if (Test-Path -LiteralPath $mavenDir) {
        $candidates += @(Get-ChildItem -LiteralPath $mavenDir -Recurse -Filter $leaf -ErrorAction SilentlyContinue).FullName
    }
    foreach ($candidate in $candidates) {
        if ((Test-Path -LiteralPath $candidate) -and (Get-FileHashHex $candidate 'SHA1') -eq $sha1) {
            return $candidate
        }
    }
    throw "No verified cached library exists for $coordinate ($leaf, sha1 $sha1). The test profile never downloads assets or production data."
}

$stagedLibs = Join-Path (Split-Path -Parent $run) 'staged-libs'
New-Item -ItemType Directory -Force -Path $stagedLibs | Out-Null

function Stage-VerifiedLibrary([string]$coordinate, [string]$leaf, [string]$sha1, [string]$sourcePath) {
    $safeCoordinate = ($coordinate -replace '[^A-Za-z0-9._-]', '_')
    $targetDir = Join-Path $stagedLibs $safeCoordinate
    New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
    $target = Join-Path $targetDir $leaf
    if (-not (Test-Path -LiteralPath $target -PathType Leaf) -or (Get-FileHashHex $target 'SHA1') -ne $sha1) {
        Copy-Item -LiteralPath $sourcePath -Destination $target -Force
    }
    if ((Get-FileHashHex $target 'SHA1') -ne $sha1) {
        throw "Staged library failed SHA-1 verification: $target ($coordinate)"
    }
    return $target
}

$seen = [Collections.Generic.HashSet[string]]::new()
$classPath = New-Object System.Collections.Generic.List[string]
foreach ($library in (@($forge.libraries) + @($mojang.libraries))) {
    $allow = !$library.rules
    if ($library.rules) {
        foreach ($rule in $library.rules) {
            if (!$rule.os -or $rule.os.name -eq 'windows') { $allow = $rule.action -eq 'allow' }
        }
    }
    if (!$allow) { continue }
    $key = ($library.name.Split(':') | Select-Object -First 2) -join ':'
    if ($library.downloads.artifact -and $seen.Add($key)) {
        $artifact = $library.downloads.artifact
        $leaf = Split-Path -Leaf $artifact.path
        $path = $null
        if ($key -eq 'net.minecraftforge:forge') {
            $candidate = Join-Path $GradleCache 'forge_gradle/maven_downloader/net/minecraftforge/forge/1.12.2-14.23.5.2864/forge-1.12.2-14.23.5.2864-universal.jar'
            if ((Test-Path -LiteralPath $candidate) -and (Get-FileHashHex $candidate 'SHA1') -eq $artifact.sha1 -and
                (Get-FileHashHex $candidate 'SHA256') -eq $expectedForgeSha256 -and
                (Get-Item -LiteralPath $candidate).Length -eq $artifact.size) {
                $path = $candidate
            }
        }
        if (!$path) { $path = Get-CachedLibraryPath $key $leaf $artifact.sha1 }
        $staged = Stage-VerifiedLibrary $library.name $leaf $artifact.sha1 $path
        $classPath.Add($staged)
    }
    $classifier = $library.natives.windows
    if ($classifier) {
        $native = $library.downloads.classifiers.($classifier.Replace('${arch}', '64'))
        $nativeLeaf = Split-Path -Leaf $native.path
        $nativeJar = Get-CachedLibraryPath $library.name $nativeLeaf $native.sha1
        $stagedNative = Stage-VerifiedLibrary "$($library.name):$classifier" $nativeLeaf $native.sha1 $nativeJar
        $zip = [IO.Compression.ZipFile]::OpenRead($stagedNative)
        try {
            foreach ($entry in $zip.Entries | Where-Object { $_.FullName -eq $_.Name -and $_.Name.EndsWith('.dll') }) {
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $natives $entry.Name), $true)
            }
        } finally { $zip.Dispose() }
    }
}
$client = Join-Path $gameCache 'client.jar'
if (-not (Test-Path -LiteralPath $client) -or (Get-FileHashHex $client 'SHA1') -ne $mojang.downloads.client.sha1) {
    throw 'Minecraft client JAR checksum mismatch'
}
$classPath.Add((Stage-VerifiedLibrary "minecraft:client:$($forge.id)" 'client.jar' $mojang.downloads.client.sha1 $client))
$assets = Join-Path $GradleCache 'forge_gradle/assets'
if (-not (Test-Path -LiteralPath $assets)) {
    throw "Local game resource cache is missing: $assets (the test profile does not download assets)"
}
$expectedMods = @((Split-Path -Leaf $modJarFull), 'speedruns-test-profile-driver.jar')
foreach ($existingMod in @(Get-ChildItem -LiteralPath $mods -Filter '*.jar' -ErrorAction SilentlyContinue)) {
    if ($expectedMods -notcontains $existingMod.Name) {
        throw "Isolated test profile contains an unexpected mod JAR: $($existingMod.FullName)"
    }
}

$stdout = Join-Path $logs 'stdout.log'
$stderr = Join-Path $logs 'stderr.log'
$psi = [Diagnostics.ProcessStartInfo]::new((Join-Path $Java8 'bin/java.exe'))
$psi.WorkingDirectory = $run
$psi.UseShellExecute = $false
$psi.CreateNoWindow = $true
$psi.RedirectStandardOutput = $true
$psi.RedirectStandardError = $true
$modeArgs = @("-Dspeedruns.test.mode=$Mode")
if ($FixturePort -gt 0) { $modeArgs += "-Dspeedruns.test.fixturePort=$FixturePort" }
foreach ($arg in (@('-Xms512m', '-Xmx1536m', "-Djava.library.path=$natives",
    "-Dspeedruns.test.artifactDir=$artifacts", "-Dspeedruns.test.expectedGameDir=$run",
    "-Dspeedruns.test.serverJar=$serverJarFull", "-Dspeedruns.test.expectedServerSha1=$expectedServerSha1",
    "-Dspeedruns.test.expectedServerSize=$expectedServerSize", '-Dspeedruns.test.serverAddress=127.0.0.1:25575') +
    $modeArgs + @(
    '-cp', ($classPath -join ';'), $forge.mainClass, '--username', 'TestRunner', '--version', $forge.id,
    '--gameDir', $run, '--assetsDir', $assets, '--assetIndex', $mojang.assets,
    '--uuid', '00000000000000000000000000000000', '--accessToken', '0', '--userType', 'legacy',
    '--width', '854', '--height', '480',
    '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge'))) {
    $psi.ArgumentList.Add($arg)
}
$game = [Diagnostics.Process]::Start($psi)
$streams = @([IO.File]::Open($stdout, 'Create', 'Write', 'ReadWrite'), [IO.File]::Open($stderr, 'Create', 'Write', 'ReadWrite'))
$copies = @($game.StandardOutput.BaseStream.CopyToAsync($streams[0]), $game.StandardError.BaseStream.CopyToAsync($streams[1]))
$timer = [Diagnostics.Stopwatch]::StartNew()
$observationName = switch ($Mode) {
    'realtime' { 'realtime-observations.json' }
    'realtime-seed' { 'realtime-seed-observations.json' }
    'realtime-restore' { 'session-restore-observations.json' }
    default { 'ui-observations.json' }
}
$observations = Join-Path $artifacts $observationName
$seenComplete = $false
try {
    while (!$game.HasExited -and $timer.Elapsed.TotalSeconds -lt $TimeoutSeconds) {
        Start-Sleep -Milliseconds 500
        if ((Test-Path -LiteralPath $observations) -and !$seenComplete) {
            $seenComplete = $true
            $gameLog = Join-Path $logs 'latest.log'
            if ((Test-Path -LiteralPath $gameLog) -and (Get-Content -LiteralPath $gameLog | Select-String -Pattern 'Forge test profile observation written' -Quiet)) {
                break
            }
        }
    }
    if (!$seenComplete -and !(Test-Path -LiteralPath $observations)) {
        throw "Forge test profile did not write observations within $TimeoutSeconds seconds. Logs: $logs"
    }
    if (!$game.HasExited) {
        if (!$game.WaitForExit(30000)) {
            $game.Kill($true)
            $game.WaitForExit()
            throw "Forge test profile did not stop gracefully after writing observations. Logs: $logs"
        }
    }
    if (-not (Test-Path -LiteralPath $observations)) {
        throw "Forge test profile produced no observations. Logs: $logs"
    }
    $ui = Get-Content -LiteralPath $observations -Raw | ConvertFrom-Json
    if ($ui.profileError) { throw "Forge test profile failed: $($ui.profileError). Logs: $logs" }
    if (-not $ui.completed) { throw "Forge test profile did not complete. Logs: $logs" }
    if ($Mode -eq 'gameplay') {
        foreach ($required in @('effectiveLoopbackVerified', 'freshSessionVerified', 'runDirVerifiedBeforeClicks',
            'serverJarSha1Verified', 'emptyReloadObserved', 'assignmentLoadedByPolling', 'assignmentPollingStopped',
            'layoutStatusClearOfButtons', 'layoutDetailClearOfStatus', 'layoutButtonsInsideViewport',
            'layoutNarrowAndWideFit', 'longLocalizedNameFits', 'negativeItemsRejected', 'heartbeatAccepted',
            'pauseAccepted', 'pausedTimerFrozen', 'resumeCardLoaded', 'reconnectedSameRunId',
            'resumedTimerAdvanced', 'deathResetCreatedNewRun', 'respawnedAndStartedNewRun',
            'finishStableNoDuplicates')) {
            if (-not $ui.$required) { throw "Forge test profile missing required observation: $required. Logs: $logs" }
        }
        if ($ui.rawTargetId -ne 'minecraft:grass' -or $ui.finishTargetId -ne 'minecraft:grass') {
            throw "Forge test profile did not preserve raw minecraft:grass targetId. Logs: $logs"
        }
        if ($ui.acceptedFinishEvents -ne 1) { throw "Forge test profile expected one accepted finish. Logs: $logs" }
    } elseif ($Mode -eq 'realtime') {
        foreach ($required in @('effectiveLoopbackVerified', 'freshSessionVerified', 'runDirVerifiedBeforeActions',
            'fallback404Observed', 'manualRestFallbackLoadedRun', 'fallbackNoAutoReconnect',
            'authenticatedUpgrade', 'upgradeAuthorized', 'helloVerified', 'helloNoCredentials',
            'connectionReadyRestSync', 'runChangedRestSync', 'openRunOpenedCard',
            'duplicateNoSecondEffect', 'duplicateAckCountUnchanged', 'duplicateScreenPreserved',
            'abruptDisconnectReconnected', 'reconnectHelloSent', 'reconnectRestSync',
            'supersededPausesReconnect', 'supersededRetainsSession', 'explicitResumeReconnected',
            'explicitResumeRestSync', 'revokedClearsSession', 'revokedNoReconnect',
            'revokedConfigTokenCleared')) {
            if (-not $ui.$required) { throw "Forge realtime profile missing required observation: $required. Logs: $logs" }
        }
        if ($ui.fallbackState -ne 'MANUAL_SYNC' -or $ui.manualRestFallbackState -ne 'MANUAL_SYNC') {
            throw "Forge realtime profile did not stay in MANUAL_SYNC for 404 fallback. Logs: $logs"
        }
        if ($ui.upgradeTokenInUrl -or $ui.fallbackTokenInUrl) {
            throw "Forge realtime profile leaked a token into the WebSocket URL. Logs: $logs"
        }
        if ($ui.openRunAckStatus -ne 'opened' -or $ui.openRunAckCount -ne 1) {
            throw "Forge realtime profile did not ACK the open command exactly once. Logs: $logs"
        }
        if ($ui.duplicateRawSends -ne 1) {
            throw "Forge realtime profile did not observe exactly one duplicate delivery. Logs: $logs"
        }
        if ($ui.realtimeTransportClass -notlike '*NvWebSocketTransport') {
            throw "Forge realtime profile did not use NvWebSocketTransport: $($ui.realtimeTransportClass). Logs: $logs"
        }
    } elseif ($Mode -eq 'realtime-seed') {
        foreach ($required in @('freshSessionVerified', 'accountLinked', 'seedRefreshTokenStored',
            'seedAccessTokenAbsent', 'seedTokenApiMatchesApi', 'seedCompleted')) {
            if (-not $ui.$required) { throw "Forge realtime seed missing required observation: $required. Logs: $logs" }
        }
    } elseif ($Mode -eq 'realtime-restore') {
        foreach ($required in @('existingRefreshOnlyConfigBeforeStart', 'configAccessTokenAbsent',
            'configRefreshTokenPresentBeforeStart', 'restoredEffectiveLoopbackVerified', 'restoredNickname',
            'restoredAuthenticatedUpgrade', 'restoredHelloSent', 'restoredRealtimeConnected',
            'restoredRestSync', 'configStillRefreshOnly', 'separateJvmSessionRestore')) {
            if (-not $ui.$required) { throw "Forge session restore missing required observation: $required. Logs: $logs" }
        }
        if ($ui.restoredRefreshRequestCount -ne 1) {
            throw "Forge session restore expected exactly one refresh request. Logs: $logs"
        }
    }
    if ($game.ExitCode -and $game.ExitCode -ne 0) { throw "Forge test profile exited $($game.ExitCode). Logs: $logs" }
    if ($Mode -eq 'gameplay') {
        "Forge gameplay test profile completed. Observations: $observations. Logs: $logs"
    } else {
        "Forge $Mode test profile completed. Observations: $observations. Logs: $logs"
    }
} finally {
    if (!$game.HasExited) { $game.Kill($true); $game.WaitForExit() }
    [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]$copies)
    $streams | ForEach-Object Dispose
    $game.Dispose()
}
