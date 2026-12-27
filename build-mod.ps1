#Requires -Version 5.1
[CmdletBinding(DefaultParameterSetName = 'Selected')]
param(
    [Parameter(Position = 0, ParameterSetName = 'Selected')]
    [string[]]$Version,

    [Parameter(Mandatory, ParameterSetName = 'All')]
    [switch]$All,

    [Parameter(Mandatory, ParameterSetName = 'List')]
    [switch]$List
)

$ErrorActionPreference = 'Stop'
$runningOnWindows = $PSVersionTable.PSEdition -eq 'Desktop' -or $IsWindows
$matrix = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'mod-ci.json') -Encoding UTF8 -Raw | ConvertFrom-Json

if ($List -or (!$All -and !$Version)) {
    $matrix.versions | Format-Table @{Label = 'Minecraft'; Expression = { $_.minecraft }},
        @{Label = 'Loader'; Expression = { $_.loader }},
        @{Label = 'Gradle JDK'; Expression = { $_.java }} | Out-Host
    if ($List) { return }
    $selection = (Read-Host "Minecraft version (or all) [$($matrix.defaultMinecraftVersion)]").Trim()
    if ($selection -eq 'all') { $All = $true }
    elseif ($selection) { $Version = $selection }
    else { $Version = $matrix.defaultMinecraftVersion }
}

$targets = if ($All) { $matrix.versions } else {
    foreach ($id in $Version | Select-Object -Unique) {
        $target = $matrix.versions | Where-Object minecraft -eq $id
        if (!$target) { throw "Unsupported Minecraft version '$id'. Run ./build-mod.ps1 -List." }
        $target
    }
}

function Find-Jdk([int]$Major, [switch]$AllowNewer) {
    $variable = "JAVA_HOME_${Major}_X64"
    $candidates = @([Environment]::GetEnvironmentVariable($variable),
        [Environment]::GetEnvironmentVariable("JAVA_HOME_$Major"), $env:JAVA_HOME)
    if ($AllowNewer) {
        $candidates += (Get-ChildItem Env: | Where-Object Name -Match '^JAVA_HOME_\d+(_X64)?$').Value
    }
    $javac = if ($runningOnWindows) { 'javac.exe' } else { 'javac' }
    foreach ($command in Get-Command $javac -CommandType Application -All -ErrorAction SilentlyContinue) {
        $candidates += Split-Path -Parent (Split-Path -Parent $command.Source)
    }

    $roots = @(Join-Path $HOME '.jdks'; Join-Path $HOME '.sdkman/candidates/java')
    if ($runningOnWindows -and $env:ProgramFiles) {
        foreach ($vendor in @('Java', 'Eclipse Adoptium', 'Microsoft', 'Amazon Corretto', 'Zulu', 'BellSoft')) {
            $roots += Join-Path $env:ProgramFiles $vendor
        }
    } elseif ($IsMacOS) {
        $roots += @('/Library/Java/JavaVirtualMachines', (Join-Path $HOME 'Library/Java/JavaVirtualMachines'))
    } elseif ($IsLinux) {
        $roots += '/usr/lib/jvm'
    }
    foreach ($root in $roots | Where-Object { Test-Path -LiteralPath $_ -PathType Container }) {
        $candidates += (Get-ChildItem -LiteralPath $root -Directory).FullName
    }

    $fallback = $null
    $fallbackMajor = [int]::MaxValue
    foreach ($path in $candidates | Where-Object { $_ } | Select-Object -Unique) {
        $homePath = if ($path -like '*.jdk') { Join-Path $path 'Contents/Home' } else { $path }
        $release = Join-Path $homePath 'release'
        if (!(Test-Path -LiteralPath (Join-Path $homePath "bin/$javac") -PathType Leaf) -or
            !(Test-Path -LiteralPath $release -PathType Leaf)) { continue }
        $javaVersion = Select-String -LiteralPath $release -Pattern '^JAVA_VERSION="(?:1\.)?(\d+)' | Select-Object -First 1
        if (!$javaVersion) { continue }
        $foundMajor = [int]$javaVersion.Matches[0].Groups[1].Value
        if ($foundMajor -eq $Major) { return (Resolve-Path -LiteralPath $homePath).Path }
        if ($AllowNewer -and $foundMajor -gt $Major -and $foundMajor -lt $fallbackMajor) {
            $fallback = $homePath
            $fallbackMajor = $foundMajor
        }
    }
    if ($fallback) { return (Resolve-Path -LiteralPath $fallback).Path }

    $requirement = if ($AllowNewer) { "JDK $Major or newer" } else { "JDK $Major" }
    throw "$requirement was not found. Install it or set $variable to its JDK folder."
}

$versionProperty = Select-String -LiteralPath (Join-Path $PSScriptRoot 'gradle.properties') -Pattern '^version\s*=\s*(\S+)' |
    Select-Object -First 1
if (!$versionProperty) { throw 'Set the mod version in gradle.properties before building.' }
$modVersion = $versionProperty.Matches[0].Groups[1].Value
$dist = Join-Path $PSScriptRoot 'build/dist'

# Resolve toolchains first so a missing JDK does not interrupt a batch halfway through.
$jdks = @{}
foreach ($target in $targets) {
    $required = @([int]$target.java)
    switch ($target.minecraft) {
        '1.16.5' { $required += 8 }
        '1.18.2' { $required += 17 }
        '1.20.1' { $required += 17 }
    }
    foreach ($major in $required) {
        if (!$jdks.ContainsKey($major)) {
            $jdks[$major] = Find-Jdk $major -AllowNewer:($major -ge 25)
        }
    }
}

$originalJavaHomes = @{ JAVA_HOME = $env:JAVA_HOME }
$forgeCompiler = if ($targets.minecraft -contains '1.12.2') {
    $originalJavaHomes['SPEEDRUNS_BUILD_JDK_HOME'] = $env:SPEEDRUNS_BUILD_JDK_HOME
    Find-Jdk 17 -AllowNewer
}
foreach ($major in $jdks.Keys) {
    $name = "JAVA_HOME_${major}_X64"
    $originalJavaHomes[$name] = [Environment]::GetEnvironmentVariable($name)
}

try {
    if ($forgeCompiler) { $env:SPEEDRUNS_BUILD_JDK_HOME = $forgeCompiler }
    foreach ($major in $jdks.Keys) {
        [Environment]::SetEnvironmentVariable("JAVA_HOME_${major}_X64", $jdks[$major])
    }
    $toolchainVariables = ($jdks.Keys | Sort-Object | ForEach-Object { "JAVA_HOME_${_}_X64" }) -join ','
    foreach ($target in $targets) {
        $env:JAVA_HOME = $jdks[[int]$target.java]
        $project = Join-Path $PSScriptRoot $target.projectDirectory
        $gradleArgs = @('assemble') + @($target.gradleArgs | Where-Object { $_ })
        if ($target.loader -eq 'fabric') {
            $gradleArgs += "-Dorg.gradle.java.installations.fromEnv=$toolchainVariables"
        }

        Write-Host "Building Minecraft $($target.minecraft) ($($target.loader)) with $env:JAVA_HOME"
        Push-Location -LiteralPath $project
        try {
            $PSNativeCommandUseErrorActionPreference = $false
            if ($runningOnWindows) { & './gradlew.bat' @gradleArgs }
            else { & sh './gradlew' @gradleArgs }
            if ($LASTEXITCODE -ne 0) { throw "Gradle failed for Minecraft $($target.minecraft) (exit $LASTEXITCODE)." }
        } finally {
            Pop-Location
        }

        $jarName = "speedruns-mod-$($target.minecraft)-$modVersion.jar"
        $jar = Join-Path $project (Join-Path $matrix.artifacts.buildArtifacts $jarName)
        if (!(Test-Path -LiteralPath $jar -PathType Leaf)) { throw "Expected Gradle output is missing: $jar" }
        [IO.Directory]::CreateDirectory($dist) | Out-Null
        $destination = Join-Path $dist $jarName
        Copy-Item -LiteralPath $jar -Destination $destination -Force
        Write-Host "JAR: $destination"
    }
} finally {
    foreach ($name in $originalJavaHomes.Keys) {
        if ($null -eq $originalJavaHomes[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name, $originalJavaHomes[$name])
        }
    }
}
