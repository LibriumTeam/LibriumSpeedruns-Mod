param(
    [Parameter(Mandatory)][ValidateSet('jar', 'gameplay', 'realtime', 'realtime-seed', 'realtime-restore')]
    [string]$Mode,
    [string]$ProductJar = '',
    [string]$DriverJar = '',
    [string]$Java8 = '',
    [string]$ServerJar = '',
    [string]$GradleCache = ''
)

# CI adapter for Forge 1.12.2. It runs the stock Forge test profile unchanged and writes
# JUnit XML only from confirmed observations JSON and PNG artifacts. If the stock wrapper
# fails, only a failing wrapper testcase is recorded; unverified properties are not emitted.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$script:Results = [Collections.Generic.List[object]]::new()
$stopwatch = [Diagnostics.Stopwatch]::StartNew()

$projectRoot = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent (Split-Path -Parent $projectRoot)
$buildDir = Join-Path $projectRoot 'build'
$ciDir = Join-Path $buildDir 'ci'
$ciFull = [IO.Path]::GetFullPath($ciDir).TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)
$junitDir = Join-Path $buildDir 'test-results'
$reportPath = Join-Path $junitDir "TEST-forge-1.12.2-$Mode.xml"
$suiteName = "forge-1.12.2-$Mode"
$className = 'com.libriumteam.speedruns_mod.ci.ForgeProfileTest'

$script:ModVersion = ''
$rootProperties = Join-Path $repoRoot 'gradle.properties'
if (Test-Path -LiteralPath $rootProperties -PathType Leaf) {
    foreach ($line in Get-Content -LiteralPath $rootProperties) {
        if ($line -match '^version=(.+)$') { $script:ModVersion = $Matches[1].Trim(); break }
    }
}
if (-not $script:ModVersion) { throw "Cannot read product version from $rootProperties" }

function ConvertTo-XmlText([string]$Value) {
    if ($null -eq $Value) { return '' }
    $clean = $Value -replace "[\x00-\x08\x0B\x0C\x0E-\x1F]", ''
    return $clean.Replace('&', '&amp;').Replace('<', '&lt;').Replace('>', '&gt;').Replace('"', '&quot;').Replace("'", '&apos;')
}

function Add-Result([string]$Name, [string]$Failure) {
    [void]$script:Results.Add([pscustomobject]@{ Name = $Name; Failure = if ([string]::IsNullOrWhiteSpace($Failure)) { $null } else { $Failure } })
}

function Write-JUnitReport {
    $failures = @($script:Results | Where-Object { $_.Failure }).Count
    $seconds = $stopwatch.Elapsed.TotalSeconds.ToString('0.000', [Globalization.CultureInfo]::InvariantCulture)
    $builder = [Text.StringBuilder]::new()
    [void]$builder.AppendLine('<?xml version="1.0" encoding="UTF-8"?>')
    [void]$builder.AppendLine("<testsuite name=""$(ConvertTo-XmlText $suiteName)"" tests=""$($script:Results.Count)"" failures=""$failures"" errors=""0"" skipped=""0"" time=""$seconds"">")
    foreach ($result in $script:Results) {
        $name = ConvertTo-XmlText $result.Name
        $class = ConvertTo-XmlText $className
        if ($result.Failure) {
            $message = ($result.Failure -replace '\r?\n', ' ')
            [void]$builder.AppendLine("  <testcase classname=""$class"" name=""$name""><failure message=""$(ConvertTo-XmlText $message)"">$(ConvertTo-XmlText $result.Failure)</failure></testcase>")
        } else {
            [void]$builder.AppendLine("  <testcase classname=""$class"" name=""$name""/>")
        }
    }
    [void]$builder.AppendLine('</testsuite>')
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $reportPath))
    [IO.File]::WriteAllText($reportPath, $builder.ToString(), [Text.UTF8Encoding]::new($false))
    return $failures
}

function Get-NormalizedFullPath([string]$Path) {
    if ([string]::IsNullOrWhiteSpace($Path)) { throw 'Refusing recursive delete with an empty target path.' }
    return [IO.Path]::GetFullPath($Path).TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)
}

function Test-PathWithinCi([string]$Path) {
    $comparison = if ($IsWindows) { [StringComparison]::OrdinalIgnoreCase } else { [StringComparison]::Ordinal }
    $full = Get-NormalizedFullPath $Path
    if ($full.Equals($ciFull, $comparison)) { return $true }
    return $full.StartsWith($ciFull + [IO.Path]::DirectorySeparatorChar, $comparison)
}

function Resolve-ReparsePointTarget([IO.FileSystemInfo]$Item) {
    try {
        $target = $Item.ResolveLinkTarget($true)
        if ($null -ne $target) { return Get-NormalizedFullPath $target.FullName }
    } catch { }
    try {
        if ($Item.PSObject.Properties['Target'] -and $Item.Target) {
            $raw = [string]@($Item.Target)[0]
            if (-not [string]::IsNullOrWhiteSpace($raw)) {
                if (-not [IO.Path]::IsPathRooted($raw)) { $raw = Join-Path (Split-Path -Parent $Item.FullName) $raw }
                return Get-NormalizedFullPath $raw
            }
        }
    } catch { }
    return $null
}

function Assert-SafeCiDeleteTarget([string]$Path) {
    $full = Get-NormalizedFullPath $Path
    $comparison = if ($IsWindows) { [StringComparison]::OrdinalIgnoreCase } else { [StringComparison]::Ordinal }
    if (-not (Test-PathWithinCi $full) -or $full.Equals($ciFull, $comparison)) {
        throw "Refusing recursive delete outside build/ci: $Path (resolved: $full)"
    }
    $relative = [IO.Path]::GetRelativePath($ciFull, $full)
    $cursor = $ciFull
    foreach ($part in @($relative -split '[\\/]' | Where-Object { $_ })) {
        $cursor = Join-Path $cursor $part
        if (-not (Test-Path -LiteralPath $cursor)) { continue }
        $item = Get-Item -LiteralPath $cursor -Force
        if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
            $resolved = Resolve-ReparsePointTarget $item
            if ([string]::IsNullOrWhiteSpace($resolved) -or -not (Test-PathWithinCi $resolved)) {
                throw "Refusing recursive delete through junction/reparse point outside build/ci: $cursor -> $resolved"
            }
        }
    }
    if (-not (Test-Path -LiteralPath $full)) { return }
    $rootItem = Get-Item -LiteralPath $full -Force
    if ($rootItem -isnot [IO.DirectoryInfo]) { return }
    $stack = [Collections.Generic.Stack[string]]::new()
    $stack.Push($full)
    while ($stack.Count -gt 0) {
        $directory = $stack.Pop()
        foreach ($child in @(Get-ChildItem -LiteralPath $directory -Force -ErrorAction Stop)) {
            if (($child.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
                $resolved = Resolve-ReparsePointTarget $child
                if ([string]::IsNullOrWhiteSpace($resolved) -or -not (Test-PathWithinCi $resolved)) {
                    throw "Refusing recursive delete of a directory containing a junction/reparse point outside build/ci: $($child.FullName) -> $resolved"
                }
                continue
            }
            if ($child -is [IO.DirectoryInfo]) { $stack.Push($child.FullName) }
        }
    }
}

function Reset-Directory([string]$Path) {
    Assert-SafeCiDeleteTarget $Path
    if (Test-Path -LiteralPath $Path) { Remove-Item -LiteralPath $Path -Recurse -Force }
    [void][IO.Directory]::CreateDirectory($Path)
}

function Copy-DirectoryFiles([string]$Source, [string]$Destination) {
    if (-not (Test-Path -LiteralPath $Source -PathType Container)) { return }
    [void][IO.Directory]::CreateDirectory($Destination)
    foreach ($file in @(Get-ChildItem -LiteralPath $Source -Recurse -File -ErrorAction SilentlyContinue)) {
        $relative = [IO.Path]::GetRelativePath($Source, $file.FullName)
        $target = Join-Path $Destination $relative
        [void][IO.Directory]::CreateDirectory((Split-Path -Parent $target))
        Copy-Item -LiteralPath $file.FullName -Destination $target -Force
    }
}

function Test-SamePath([string]$Left, [string]$Right) {
    if ([string]::IsNullOrWhiteSpace($Left) -or [string]::IsNullOrWhiteSpace($Right)) { return $false }
    try {
        return [IO.Path]::GetFullPath($Left).TrimEnd('\', '/').Equals(
            [IO.Path]::GetFullPath($Right).TrimEnd('\', '/'),
            [StringComparison]::OrdinalIgnoreCase)
    } catch { return $false }
}

function Test-Truthy($Object, [string]$Name) {
    if ($null -eq $Object) { return $false }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $false }
    $value = $property.Value
    if ($null -eq $value) { return $false }
    if ($value -is [bool]) { return $value }
    if ($value -is [string]) { return -not [string]::IsNullOrWhiteSpace($value) }
    if ($value -is [ValueType]) { return [double]$value -ne 0 }
    return $false
}

function Add-Observation([object]$Observations, [string]$Name) {
    $property = $Observations.PSObject.Properties[$Name]
    if ($null -eq $property) {
        Add-Result "observation.$Name" "missing observation property '$Name'"
    } elseif (Test-Truthy $Observations $Name) {
        Add-Result "observation.$Name" $null
    } else {
        Add-Result "observation.$Name" "observation '$Name' is not true (value: $($property.Value))"
    }
}

function Add-Check([string]$Name, [bool]$Passed, [string]$Detail) {
    if ($Passed) { Add-Result $Name $null } else { Add-Result $Name $Detail }
}

function Get-PngFailure([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return "missing PNG: $Path" }
    $stream = [IO.File]::OpenRead($Path)
    try {
        $header = New-Object byte[] 24
        $read = $stream.Read($header, 0, 24)
        if ($read -lt 24) { return "PNG is too small: $Path" }
        $signature = @(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        for ($index = 0; $index -lt 8; $index++) {
            if ($header[$index] -ne $signature[$index]) { return "invalid PNG signature: $Path" }
        }
        if ($header[12] -ne 0x49 -or $header[13] -ne 0x48 -or $header[14] -ne 0x44 -or $header[15] -ne 0x52) {
            return "missing PNG IHDR chunk: $Path"
        }
        $width = ([int]$header[16] -shl 24) -bor ([int]$header[17] -shl 16) -bor ([int]$header[18] -shl 8) -bor [int]$header[19]
        $height = ([int]$header[20] -shl 24) -bor ([int]$header[21] -shl 16) -bor ([int]$header[22] -shl 8) -bor [int]$header[23]
        if ($width -le 0 -or $height -le 0) { return "invalid PNG dimensions ${width} x ${height}: $Path" }
        return $null
    } finally { $stream.Dispose() }
}

function Add-Screenshots([string]$Directory, [string[]]$Names) {
    foreach ($name in $Names) {
        $failure = Get-PngFailure (Join-Path $Directory $name)
        Add-Check "screenshot.$name" ($null -eq $failure) $failure
    }
}

function Add-RuntimeCheck([object]$Observations) {
    $ok = ([string]$Observations.minecraftVersion -eq '1.12.2') -and
          ([string]$Observations.loaderMinecraftVersion -eq '1.12.2') -and
          ([string]$Observations.forgeVersion -eq '14.23.5.2864') -and
          ([string]$Observations.modVersion -eq $script:ModVersion) -and
          ([string]$Observations.productModId -eq 'speedruns-mod') -and
          ([string]$Observations.javaVersion -like '1.8.*') -and
          ([bool]$Observations.productInitialized)
    Add-Check 'runtime.identifiesMinecraft1122ForgeJava8' $ok (
        "runtime identity mismatch: minecraft=$($Observations.minecraftVersion), loader=$($Observations.loaderMinecraftVersion), " +
        "forge=$($Observations.forgeVersion), mod=$($Observations.modVersion), product=$($Observations.productModId), " +
        "java=$($Observations.javaVersion), initialized=$($Observations.productInitialized)")
}

function Read-ZipEntryText([IO.Compression.ZipArchiveEntry]$Entry) {
    $stream = $Entry.Open()
    try {
        $reader = [IO.StreamReader]::new($stream, [Text.Encoding]::UTF8)
        try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
    } finally { $stream.Dispose() }
}

function Test-JarMode {
    if ([string]::IsNullOrWhiteSpace($ProductJar)) {
        $candidate = Join-Path $buildDir "libs/speedruns-mod-1.12.2-$($script:ModVersion).jar"
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { $ProductJar = $candidate }
    }
    $jarExists = (-not [string]::IsNullOrWhiteSpace($ProductJar)) -and (Test-Path -LiteralPath $ProductJar -PathType Leaf) -and ((Get-Item -LiteralPath $ProductJar).Length -gt 0)
    Add-Check 'jar.existsAndNonEmpty' $jarExists "release JAR is missing or empty: $ProductJar"
    if (-not $jarExists) { return }

    $zip = [IO.Compression.ZipFile]::OpenRead($ProductJar)
    try {
        $entries = @($zip.Entries)
        $entryNames = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
        foreach ($entry in $entries) { [void]$entryNames.Add($entry.FullName) }

        $mcmod = $entries | Where-Object { $_.FullName -eq 'mcmod.info' } | Select-Object -First 1
        $metadataOk = $false; $metadataDetail = 'mcmod.info is missing from release JAR'
        if ($null -ne $mcmod) {
            $text = Read-ZipEntryText $mcmod
            $metadataOk = $text.Contains('"modid": "speedruns-mod"') -and
                          $text.Contains("`"version`": `"$($script:ModVersion)`"") -and
                          $text.Contains('"mcversion": "1.12.2"')
            if (-not $metadataOk) { $metadataDetail = "mcmod.info does not declare speedruns-mod/$($script:ModVersion)/1.12.2" }
        }
        Add-Check 'jar.mcmodMetadataMatches' $metadataOk $metadataDetail

        $productClasses = @($entries | Where-Object { $_.FullName -like 'com/libriumteam/speedruns_mod/*' -and $_.FullName.EndsWith('.class') })
        $requiredClasses = @(
            'com/libriumteam/speedruns_mod/LibriumForgeMod.class',
            'com/libriumteam/speedruns_mod/client/LibriumRealtime.class',
            'com/libriumteam/speedruns_mod/client/LibriumService.class',
            'com/libriumteam/speedruns_mod/client/forge/ForgeClientPlatform.class',
            'com/libriumteam/speedruns_mod/client/forge/ForgeConfigGuiFactory.class',
            'com/libriumteam/speedruns_mod/client/compat/NvWebSocketTransport.class'
        )
        $missingClasses = @($requiredClasses | Where-Object { -not $entryNames.Contains($_) })
        Add-Check 'jar.containsForgeProductClasses' (($productClasses.Count -gt 0) -and ($missingClasses.Count -eq 0)) (
            "missing required product classes: $($missingClasses -join ', ')")

        $forbiddenEntries = @($entries | Where-Object {
            $name = $_.FullName
            $name -match '(?i)(testprofile|LocalLibrium|LocalRealtime|speedruns-test-profile-driver|fabric\.mod\.json|\.mixins\.json$)' -or
            $name.EndsWith('.java') -or $name.StartsWith('src/') -or $name.StartsWith('build/')
        } | ForEach-Object { $_.FullName })
        Add-Check 'jar.excludesTestFixturesAndSources' ($forbiddenEntries.Count -eq 0) (
            "release JAR contains test/source entries: $($forbiddenEntries -join ', ')")

        $tooNew = [Collections.Generic.List[string]]::new()
        $classCount = 0
        foreach ($entry in $entries) {
            if (-not $entry.FullName.EndsWith('.class')) { continue }
            $classCount++
            $stream = $entry.Open()
            try {
                $header = New-Object byte[] 8
                $read = $stream.Read($header, 0, 8)
                if ($read -lt 8) { [void]$tooNew.Add("$($entry.FullName):truncated"); continue }
                $major = ([int]$header[6] -shl 8) -bor [int]$header[7]
                if ($major -gt 52) { [void]$tooNew.Add("$($entry.FullName):$major") }
            } finally { $stream.Dispose() }
        }
        Add-Check 'jar.allClassesJava8Compatible' (($classCount -gt 0) -and ($tooNew.Count -eq 0)) (
            "classes above Java 8 (or empty JAR): $($tooNew -join ', ')")

        $wsClasses = @($entries | Where-Object { $_.FullName -like 'com/neovisionaries/*' -and $_.FullName.EndsWith('.class') })
        $hasLicense = $entryNames.Contains('META-INF/LICENSE-nv-websocket-client.txt')
        $hasModLicense = $entryNames.Contains('LICENSE_speedruns-mod-1.12.2')
        Add-Check 'jar.bundlesLegacyWebSocketAndLicenses' (($wsClasses.Count -gt 0) -and $hasLicense -and $hasModLicense) (
            "legacy WebSocket or licenses missing (ws=$($wsClasses.Count), nvLicense=$hasLicense, modLicense=$hasModLicense)")

        $manifest = $entries | Where-Object { $_.FullName -eq 'META-INF/MANIFEST.MF' } | Select-Object -First 1
        $manifestOk = $false
        if ($null -ne $manifest -and (Read-ZipEntryText $manifest) -match "(?m)^Implementation-Version:\s*$([regex]::Escape($script:ModVersion))\s*$") {
            $manifestOk = $true
        }
        Add-Check 'jar.manifestVersionMatches' $manifestOk "manifest Implementation-Version does not match $($script:ModVersion)"
    } finally { $zip.Dispose() }
}

function Invoke-StockProfile([string]$RunDir, [string]$ArtifactDir, [string]$LogDir) {
    $stockScript = Join-Path $PSScriptRoot 'Invoke-StockForgeTestProfile.ps1'
    if ([string]::IsNullOrWhiteSpace($Java8)) { throw 'Java8 path is required for Forge profile modes' }
    if ([string]::IsNullOrWhiteSpace($ServerJar)) { throw 'ServerJar path is required for Forge profile modes' }
    if ([string]::IsNullOrWhiteSpace($DriverJar) -or -not (Test-Path -LiteralPath $DriverJar -PathType Leaf)) {
        throw "Test profile driver JAR is missing: $DriverJar"
    }
    if ([string]::IsNullOrWhiteSpace($ProductJar) -or -not (Test-Path -LiteralPath $ProductJar -PathType Leaf)) {
        throw "Release product JAR is missing: $ProductJar"
    }
    $pwsh = if ($IsWindows) { Join-Path $PSHOME 'pwsh.exe' } else { Join-Path $PSHOME 'pwsh' }
    $arguments = @(
        '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $stockScript,
        '-Java8', $Java8,
        '-RunDir', $RunDir,
        '-ArtifactDir', $ArtifactDir,
        '-ModJar', $ProductJar,
        '-DriverJar', $DriverJar,
        '-ServerJar', $ServerJar,
        '-Mode', $Mode,
        '-TimeoutSeconds', '240'
    )
    if (-not [string]::IsNullOrWhiteSpace($GradleCache)) { $arguments += @('-GradleCache', $GradleCache) }
    if ($Mode -eq 'realtime-restore') {
        $seedPath = Join-Path $ciDir 'artifacts/realtime-seed/realtime-seed-observations.json'
        $seed = Get-Content -LiteralPath $seedPath -Raw | ConvertFrom-Json
        $fixturePort = [int]$seed.fixturePort
        if (!$seed.completed -or !$seed.fixtureLoopback -or $fixturePort -lt 1 -or $fixturePort -gt 65535) {
            throw 'Session restore requires a successful seed profile with a valid loopback port'
        }
        $arguments += @('-FixturePort', [string]$fixturePort)
    }
    $psi = [Diagnostics.ProcessStartInfo]::new($pwsh)
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.WorkingDirectory = $projectRoot
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    foreach ($argument in $arguments) { [void]$psi.ArgumentList.Add([string]$argument) }
    $process = [Diagnostics.Process]::Start($psi)
    $stdoutTask = $process.StandardOutput.ReadToEndAsync()
    $stderrTask = $process.StandardError.ReadToEndAsync()
    $process.WaitForExit()
    $combined = $stdoutTask.Result + $stderrTask.Result
    $invokeLog = Join-Path $LogDir 'invoke.log'
    [IO.File]::WriteAllText($invokeLog, $combined, [Text.UTF8Encoding]::new($false))
    if ($combined) {
        $combinedText = $combined.TrimEnd()
        Write-Host $combinedText
        if ($process.ExitCode -ne 0) {
            [Console]::Error.WriteLine($combinedText)
        }
    }
    return $process.ExitCode
}

function Test-ProfileMode {
    $observationName = switch ($Mode) {
        'realtime' { 'realtime-observations.json' }
        'realtime-seed' { 'realtime-seed-observations.json' }
        'realtime-restore' { 'session-restore-observations.json' }
        default { 'ui-observations.json' }
    }
    $sharedRun = $Mode -in @('realtime-seed', 'realtime-restore')
    $runDir = if ($sharedRun) { Join-Path $ciDir 'run/realtime-session' } else { Join-Path $ciDir "run/$Mode" }
    $artifactDir = Join-Path $ciDir "artifacts/$Mode"
    $logDir = Join-Path $ciDir "logs/$Mode"
    $screenshotDir = Join-Path $ciDir "screenshots/$Mode"
    Reset-Directory $artifactDir
    Reset-Directory $logDir
    Reset-Directory $screenshotDir
    if ($Mode -ne 'realtime-restore') {
        Assert-SafeCiDeleteTarget $runDir
        if (Test-Path -LiteralPath $runDir) { Remove-Item -LiteralPath $runDir -Recurse -Force }
    }

    $wrapperExit = -1
    $wrapperError = ''
    try {
        $wrapperExit = Invoke-StockProfile $runDir $artifactDir $logDir
    } catch {
        $wrapperError = $_.Exception.Message
        [IO.File]::WriteAllText((Join-Path $logDir 'invoke.log'), $wrapperError, [Text.UTF8Encoding]::new($false))
        Write-Host "Forge CI child profile invocation failed: $wrapperError"
        [Console]::Error.WriteLine("Forge CI child profile invocation failed: $wrapperError")
    }

    Copy-DirectoryFiles (Join-Path $runDir 'logs') $logDir
    $latestLog = Join-Path $logDir 'latest.log'
    $debugLog = Join-Path $logDir 'debug.log'
    $stdoutLog = Join-Path $logDir 'stdout.log'
    $stderrLog = Join-Path $logDir 'stderr.log'
    $clientLogsPresent = (Test-Path -LiteralPath $latestLog -PathType Leaf) -and
                         ((Get-Item -LiteralPath $latestLog).Length -gt 0) -and
                         (Test-Path -LiteralPath $debugLog -PathType Leaf) -and
                         (Test-Path -LiteralPath $stdoutLog -PathType Leaf) -and
                         (Test-Path -LiteralPath $stderrLog -PathType Leaf)
    Add-Check 'logs.clientLogsPresent' $clientLogsPresent (
        "missing or empty client logs in ${logDir}: latest=$latestLog debug=$debugLog stdout=$stdoutLog stderr=$stderrLog")
    $observationPath = Join-Path $artifactDir $observationName
    if (Test-Path -LiteralPath $observationPath -PathType Leaf) {
        Copy-Item -LiteralPath $observationPath -Destination (Join-Path $logDir $observationName) -Force
    }
    foreach ($png in @(Get-ChildItem -LiteralPath $artifactDir -Filter '*.png' -File -ErrorAction SilentlyContinue)) {
        Copy-Item -LiteralPath $png.FullName -Destination (Join-Path $screenshotDir $png.Name) -Force
    }

    if ($wrapperExit -ne 0) {
        $tail = ''
        $invokeLog = Join-Path $logDir 'invoke.log'
        if (Test-Path -LiteralPath $invokeLog -PathType Leaf) {
            $lines = @(Get-Content -LiteralPath $invokeLog | Where-Object { $_.Trim().Length -gt 0 })
            if ($lines.Count -gt 0) { $tail = ($lines | Select-Object -Last 8) -join ' | ' }
        }
        $message = if ($wrapperError) { "Stock Forge wrapper failed before launch: $wrapperError" } else { "Stock Forge test profile exited with code $wrapperExit" }
        if ($tail) { $message += ". Log tail: $tail" }
        Write-Host $message
        [Console]::Error.WriteLine($message)
        Add-Result 'wrapperExecution' $message
        return
    }

    if (-not (Test-Path -LiteralPath $observationPath -PathType Leaf)) {
        Add-Result 'observationsJson' "missing observations JSON: $observationPath"
        return
    }
    $observations = $null
    try {
        $observations = Get-Content -LiteralPath $observationPath -Raw -Encoding UTF8 | ConvertFrom-Json
    } catch {
        Add-Result 'observationsJson' "observations JSON is not valid: $($_.Exception.Message)"
        return
    }
    Add-Check 'profile.completedWithoutError' (([bool]$observations.completed) -and -not $observations.profileError) (
        "profile did not complete cleanly (completed=$($observations.completed), profileError=$($observations.profileError))")
    Add-Check 'profile.runDirectoryMatchesIsolatedRun' (
        (Test-SamePath ([string]$observations.actualGameDir) $runDir) -and
        (Test-SamePath ([string]$observations.expectedGameDir) $runDir)) (
        "runDir mismatch: expected=$runDir, expectedGameDir=$($observations.expectedGameDir), actualGameDir=$($observations.actualGameDir)")
    $verifiedLoopback = if ($Mode -eq 'realtime-restore') {
        Test-Truthy $observations 'restoredEffectiveLoopbackVerified'
    } else {
        ([bool]$observations.verificationBrowserSuppressed) -and
            (Test-Truthy $observations 'effectiveLoopbackVerified')
    }
    Add-Check 'profile.isolatedLoopbackFixture' (
        ([bool]$observations.fixtureLoopback) -and $verifiedLoopback
    ) 'fixture is not isolated loopback or the active profile did not verify its effective settings'
    Add-RuntimeCheck $observations

    if ($Mode -eq 'gameplay') {
        $required = @(
            'effectiveLoopbackVerified', 'freshSessionVerified', 'runDirVerifiedBeforeClicks',
            'serverJarSha1Verified', 'emptyReloadObserved', 'assignmentLoadedByPolling',
            'assignmentPollingStopped', 'layoutStatusClearOfButtons', 'layoutDetailClearOfStatus',
            'layoutButtonsInsideViewport', 'layoutNarrowAndWideFit', 'longLocalizedNameFits',
            'negativeItemsRejected', 'heartbeatAccepted', 'pauseAccepted', 'pausedTimerFrozen',
            'resumeCardLoaded', 'reconnectedSameRunId', 'resumedTimerAdvanced',
            'deathResetCreatedNewRun', 'respawnedAndStartedNewRun', 'finishStableNoDuplicates')
        foreach ($name in $required) { Add-Observation $observations $name }
        Add-Check 'gameplay.preservesRawGrassTargetId' (
            ([string]$observations.rawTargetId -eq 'minecraft:grass') -and
            ([string]$observations.finishTargetId -eq 'minecraft:grass')) (
            "targetId mismatch: raw=$($observations.rawTargetId), finish=$($observations.finishTargetId)")
        Add-Check 'gameplay.singleAcceptedFinish' ([int]$observations.acceptedFinishEvents -eq 1) (
            "acceptedFinishEvents=$($observations.acceptedFinishEvents), expected 1")
        Add-Check 'gameplay.modsConfigEntryPresent' (
            ([bool]$observations.modsListEntryPresent) -and ([bool]$observations.modsConfigButtonPresent)) (
            "standard Forge Mods list/config button missing: entry=$($observations.modsListEntryPresent), button=$($observations.modsConfigButtonPresent)")
        Add-Check 'gameplay.modsConfigEntryOpensLibriumScreen' (
            ([bool]$observations.modsConfigEntryOpened) -and
            ([string]$observations.modsConfigScreenClass -like '*ForgeLibriumScreen')) (
            "Mods Config entry did not open ForgeLibriumScreen: opened=$($observations.modsConfigEntryOpened), screen=$($observations.modsConfigScreenClass)")
        $serverLog = Join-Path $logDir 'standalone-server.log'
        $serverLogOk = $false
        if (Test-Path -LiteralPath $serverLog -PathType Leaf) {
            $serverText = Get-Content -LiteralPath $serverLog -Raw -Encoding UTF8
            $serverLogOk = $serverText.Contains('Starting minecraft server version 1.12.2') -and
                           $serverText.Contains('Starting Minecraft server on 127.0.0.1:25575')
        }
        Add-Check 'gameplay.officialServerLogIs1122Loopback' $serverLogOk (
            "standalone-server.log missing or does not show Minecraft 1.12.2 on 127.0.0.1:25575: $serverLog")
        Add-Screenshots $artifactDir @(
            '00-mods-config-button.png', '01-main-menu.png', '02-librium-menu.png',
            '03-link-account.png', '04-linked-account.png',
            '05-empty-assignment.png', '05-run-card-grass.png', '06-joined-started.png', '07-hud-timer.png',
            '08-negative-items.png', '09-paused.png', '10-resume-card.png', '11-resumed.png',
            '12-death-reset.png', '13-respawn-started.png', '14-finished.png', '15-finished-stable.png')
    } elseif ($Mode -eq 'realtime') {
        $required = @(
            'effectiveLoopbackVerified', 'freshSessionVerified', 'runDirVerifiedBeforeActions',
            'fallback404Observed', 'manualRestFallbackLoadedRun', 'fallbackNoAutoReconnect',
            'authenticatedUpgrade', 'upgradeAuthorized', 'helloVerified', 'helloNoCredentials',
            'connectionReadyRestSync', 'runChangedRestSync', 'openRunOpenedCard',
            'duplicateNoSecondEffect', 'duplicateAckCountUnchanged', 'duplicateScreenPreserved',
            'abruptDisconnectReconnected', 'reconnectHelloSent', 'reconnectRestSync',
            'supersededPausesReconnect', 'supersededRetainsSession', 'explicitResumeReconnected',
            'explicitResumeRestSync', 'revokedClearsSession', 'revokedNoReconnect',
            'revokedConfigTokenCleared')
        foreach ($name in $required) { Add-Observation $observations $name }
        Add-Check 'realtime.fallbackStaysManualSync' (
            ([string]$observations.fallbackState -eq 'MANUAL_SYNC') -and
            ([string]$observations.manualRestFallbackState -eq 'MANUAL_SYNC')) (
            "fallback state mismatch: fallback=$($observations.fallbackState), manualRest=$($observations.manualRestFallbackState)")
        Add-Check 'realtime.noTokenInWebSocketUrl' (
            (-not [bool]$observations.upgradeTokenInUrl) -and (-not [bool]$observations.fallbackTokenInUrl) -and
            (-not [bool]$observations.upgradeQueryPresent)) (
            "token or query leaked into WebSocket URL: upgradeToken=$($observations.upgradeTokenInUrl), fallbackToken=$($observations.fallbackTokenInUrl), query=$($observations.upgradeQueryPresent)")
        Add-Check 'realtime.openRunAckOpenedOnce' (
            ([string]$observations.openRunAckStatus -eq 'opened') -and
            ([int]$observations.openRunAckCount -eq 1)) (
            "openRunAck status=$($observations.openRunAckStatus), count=$($observations.openRunAckCount)")
        Add-Check 'realtime.singleDuplicateDelivery' ([int]$observations.duplicateRawSends -eq 1) (
            "duplicateRawSends=$($observations.duplicateRawSends), expected 1")
        Add-Check 'realtime.usesLegacyNvWebSocketTransport' (
            ([string]$observations.realtimeTransportClass -like '*NvWebSocketTransport')) (
            "realtimeTransportClass=$($observations.realtimeTransportClass)")
        Add-Check 'realtime.helloMinecraft1122' (
            ([string]$observations.helloMinecraftVersion -eq '1.12.2') -and
            ([string]$observations.helloModVersion -eq $script:ModVersion)) (
            "hello version mismatch: minecraft=$($observations.helloMinecraftVersion), mod=$($observations.helloModVersion)")
        Add-Screenshots $artifactDir @(
            'rt-01-main-menu.png', 'rt-02-linked-fallback.png', 'rt-03-404-manual-rest.png',
            'rt-04-authenticated-hello.png', 'rt-05-run-changed.png', 'rt-06-open-run-ack.png',
            'rt-07-duplicate-ignored.png', 'rt-08-reconnected.png', 'rt-09-superseded.png',
            'rt-10-revoked.png')
    } elseif ($Mode -eq 'realtime-seed') {
        foreach ($name in @('freshSessionVerified', 'accountLinked', 'seedRefreshTokenStored',
            'seedAccessTokenAbsent', 'seedTokenApiMatchesApi', 'seedCompleted')) {
            Add-Observation $observations $name
        }
        Add-Check 'seed.linkedAccountName' ([string]$observations.nickname -eq 'TestRunner') (
            "nickname=$($observations.nickname), expected TestRunner")
        Add-Screenshots $artifactDir @('rt-01-main-menu.png')
    } elseif ($Mode -eq 'realtime-restore') {
        foreach ($name in @('existingRefreshOnlyConfigBeforeStart', 'configAccessTokenAbsent',
            'configRefreshTokenPresentBeforeStart', 'restoredEffectiveLoopbackVerified',
            'restoredNickname', 'restoredAuthenticatedUpgrade', 'restoredHelloSent',
            'restoredRealtimeConnected', 'restoredRestSync', 'configStillRefreshOnly',
            'separateJvmSessionRestore')) {
            Add-Observation $observations $name
        }
        Add-Check 'restore.singleRefreshRequest' ([int]$observations.restoredRefreshRequestCount -eq 1) (
            "restoredRefreshRequestCount=$($observations.restoredRefreshRequestCount), expected 1")
        Add-Check 'restore.noTokenInWebSocketUrl' (-not [bool]$observations.restoredTokenInUrl) (
            "restoredTokenInUrl=$($observations.restoredTokenInUrl)")
        Add-Check 'restore.restoredNickname' ([string]$observations.restoredNickname -eq 'TestRunner') (
            "restoredNickname=$($observations.restoredNickname), expected TestRunner")
        $seedObservationPath = Join-Path $ciDir 'artifacts/realtime-seed/realtime-seed-observations.json'
        $separateJvm = $false; $jvmDetail = "seed observations missing: $seedObservationPath"
        if (Test-Path -LiteralPath $seedObservationPath -PathType Leaf) {
            try {
                $seedObs = Get-Content -LiteralPath $seedObservationPath -Raw -Encoding UTF8 | ConvertFrom-Json
                $seedJvm = [string]$seedObs.jvmName
                $restoreJvm = [string]$observations.jvmName
                $separateJvm = (-not [string]::IsNullOrWhiteSpace($seedJvm)) -and
                               (-not [string]::IsNullOrWhiteSpace($restoreJvm)) -and ($seedJvm -ne $restoreJvm)
                if (-not $separateJvm) { $jvmDetail = "seed jvmName=$seedJvm, restore jvmName=$restoreJvm" }
            } catch { $jvmDetail = "cannot parse seed observations: $($_.Exception.Message)" }
        }
        Add-Check 'restore.separateJvmFromSeed' $separateJvm $jvmDetail
        Add-Screenshots $artifactDir @('restore-01-connected.png')
    }
}

try {
    if ($Mode -eq 'jar') {
        Test-JarMode
    } else {
        Test-ProfileMode
    }
} catch {
    Add-Result 'runnerExecution' "Forge CI runner failed: $($_.Exception.Message)"
}

$failureCount = Write-JUnitReport
if ($failureCount -gt 0) {
    Write-Host "Forge CI profile '$Mode' failed with $failureCount failed check(s). JUnit: $reportPath"
    exit 1
}
Write-Host "Forge CI profile '$Mode' passed ($($script:Results.Count) checks). JUnit: $reportPath"
exit 0
