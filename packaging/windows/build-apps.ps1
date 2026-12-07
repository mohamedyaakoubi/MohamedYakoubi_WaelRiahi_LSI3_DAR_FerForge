<#
Builds the Windows app folders of the three desktop apps (judge app, organizer console, projector),
each with its own Java runtime, so a classmate's PC needs no Java (design N8). Then checks them for
secrets (threat model T96, T99), writes the sandbox file (T97), zips each folder and writes the
SHA-256 sums (T98).

Output, all under out\installers (ignored by git):
  apps\FerForgeJudge, apps\FerForgeConsole, apps\FerForgeProjector   the app folders
  FerForgeJudge.zip, FerForgeConsole.zip, FerForgeProjector.zip      what classmates download
  SHA256SUMS.txt                                                      the zips' fingerprints
  clean-pc.wsb                                                        the Windows Sandbox test

Needs, on Windows: a JDK 25 (jlink, jdeps, jpackage), Docker (the Maven build runs in a container,
like CI) and Python 3 (the checker). Every path can be given through a parameter.

Usage, from any folder:
  pwsh -File packaging\windows\build-apps.ps1 [-SkipMaven] [-Jdk DIR] [-Docker EXE] [-Python EXE]
#>
param(
    [switch]$SkipMaven,
    [string]$Jdk = $(if ($env:FERFORGE_JDK) { $env:FERFORGE_JDK } else { $env:JAVA_HOME }),
    [string]$Docker = 'C:\Program Files\Docker\Docker\resources\bin\docker.exe',
    [string]$Python = $(if ($env:FERFORGE_PYTHON) { $env:FERFORGE_PYTHON } else { 'python' }),
    [string]$AppVersion = '0.2.1'
)
$ErrorActionPreference = 'Stop'
$Repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$Out = Join-Path $Repo 'out\installers'
$Stage = Join-Path $Repo 'out\installers-stage'
$Apps = Join-Path $Out 'apps'

function Invoke-Tool {
    param([string]$Exe, [string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$([IO.Path]::GetFileName($Exe)) failed with exit code $LASTEXITCODE" }
}

# 0. Tools and disk space. A runtime is about 60 MB; three app folders, their zips and the stage fit in 1 GB.
if (-not $Jdk -or -not (Test-Path (Join-Path $Jdk 'bin\jpackage.exe'))) { throw 'Give a JDK 25 with -Jdk (or set FERFORGE_JDK).' }
$bin = Join-Path $Jdk 'bin'
$freeGb = [math]::Round((Get-PSDrive ($Repo.Substring(0, 1))).Free / 1GB, 1)
if ($freeGb -lt 2) { throw "Only $freeGb GB free on the build drive; 2 GB are needed." }
Write-Output "JDK: $(& (Join-Path $bin 'java.exe') -version 2>&1 | Select-Object -First 1); free space: $freeGb GB"

# 1. Maven build in a container, with the Windows JavaFX jars (javafx.platform=win) and every
#    runtime dependency copied to each module's target\dependency. Tests run too (verify).
if (-not $SkipMaven) {
    $env:PATH = "$(Split-Path $Docker);$env:PATH"   # the credential helper sits next to docker.exe
    Invoke-Tool $Docker @('run', '--rm', '-v', "${Repo}:/w", '-v', 'ferforge-m2:/root/.m2', '-w', '/w',
        'maven:3.9-eclipse-temurin-25', 'mvn', '-B', '-ntp', '-pl', 'judge-app,organizer-console,projector-app', '-am',
        '-Djavafx.platform=win', 'clean', 'verify',
        'org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies', '-DincludeScope=runtime')
}

# 2. A clean output folder; nothing from an earlier build or from elsewhere on the PC is reused.
foreach ($dir in @($Out, $Stage)) { if (Test-Path $dir) { Remove-Item -Recurse -Force $dir } }
New-Item -ItemType Directory -Force $Apps, (Join-Path $Stage 'javafx') | Out-Null

$appList = @(
    @{ Name = 'FerForgeJudge';     Module = 'judge-app';         Main = 'tn.fss.ferforge.judge.JudgeApp';         Title = 'Fer forge judge' },
    @{ Name = 'FerForgeConsole';   Module = 'organizer-console'; Main = 'tn.fss.ferforge.console.ConsoleApp';     Title = 'Fer forge organizer console' },
    @{ Name = 'FerForgeProjector'; Module = 'projector-app';     Main = 'tn.fss.ferforge.projector.ProjectorApp'; Title = 'Fer forge projector' }
)

# 3. Stage each app's jars: the module's own jar and its runtime dependencies, nothing else (T96).
#    JavaFX goes into the runtime instead, as named modules.
foreach ($app in $appList) {
    $target = Join-Path $Repo "$($app.Module)\target"
    $mainJar = Get-ChildItem $target -Filter "ferforge-*-$AppVersion-SNAPSHOT.jar" | Select-Object -First 1
    if (-not $mainJar) { throw "No jar in $target; run without -SkipMaven." }
    $inDir = Join-Path $Stage $app.Name
    New-Item -ItemType Directory -Force $inDir | Out-Null
    Copy-Item $mainJar.FullName $inDir
    foreach ($dep in Get-ChildItem (Join-Path $target 'dependency') -Filter '*.jar') {
        if ($dep.Name -like 'javafx-*') {
            if ($dep.Name -like 'javafx-*-win.jar') { Copy-Item $dep.FullName (Join-Path $Stage 'javafx') -Force }
        } else {
            Copy-Item $dep.FullName $inDir
        }
    }
    $app.MainJar = $mainJar.Name
    $app.Input = $inDir
}
if (-not (Get-ChildItem (Join-Path $Stage 'javafx') -Filter 'javafx-graphics-*-win.jar')) { throw 'The Windows JavaFX jars are missing.' }

# 4. One runtime for the three apps, made by jlink: the JDK modules jdeps finds, JavaFX, and the JNDI
#    provider for rmi:// names, which is loaded by name and so is invisible to jdeps.
$javafxPath = Join-Path $Stage 'javafx'
$modules = New-Object System.Collections.Generic.SortedSet[string]
foreach ($app in $appList) {
    $jars = @(Get-ChildItem $app.Input -Filter '*.jar' | ForEach-Object FullName)
    $found = & (Join-Path $bin 'jdeps.exe') --multi-release 25 --ignore-missing-deps --print-module-deps `
        --module-path $javafxPath --class-path ($jars -join ';') @jars 2>$null
    if ($LASTEXITCODE -ne 0) { throw "jdeps failed for $($app.Name)" }
    foreach ($m in ($found | Select-Object -Last 1).Split(',')) { if ($m.Trim()) { [void]$modules.Add($m.Trim()) } }
}
foreach ($m in @('javafx.controls', 'jdk.naming.rmi', 'jdk.unsupported')) { [void]$modules.Add($m) }
Write-Output "runtime modules: $($modules -join ',')"
$runtime = Join-Path $Stage 'runtime'
Invoke-Tool (Join-Path $bin 'jlink.exe') @('--module-path', $javafxPath, '--add-modules', ($modules -join ','),
    '--strip-debug', '--no-header-files', '--no-man-pages', '--compress', 'zip-6', '--output', $runtime)

# 5. jpackage app images. The filter pattern comes from the parent pom, the one source of truth; jpackage
#    expands $NAME in options, so its one $ is escaped as \$ (T99). Each app also checks it at start.
$pattern = ([xml](Get-Content (Join-Path $Repo 'pom.xml') -Raw)).project.properties.'ferforge.serialFilter'
if (-not $pattern -or -not $pattern.EndsWith('!*')) { throw 'The serial filter pattern was not found in pom.xml.' }
$option = '-Djdk.serialFilter=' + $pattern.Replace('$', '\$')
foreach ($app in $appList) {
    Invoke-Tool (Join-Path $bin 'jpackage.exe') @('--type', 'app-image', '--name', $app.Name,
        '--app-version', $AppVersion, '--vendor', 'Fer forge team', '--description', $app.Title,
        '--input', $app.Input, '--main-jar', $app.MainJar, '--main-class', $app.Main,
        '--runtime-image', $runtime, '--java-options', $option, '--dest', $Apps)
    Copy-Item (Join-Path $PSScriptRoot 'README-app.txt') (Join-Path $Apps "$($app.Name)\README-FIRST.txt")
}

# 6. The sandbox file maps the app folders only, read-only (T97).
$wsb = Join-Path $Out 'clean-pc.wsb'
(Get-Content (Join-Path $PSScriptRoot 'clean-pc.wsb.template') -Raw).Replace('@APPS_FOLDER@', $Apps) |
    Set-Content -Path $wsb -Encoding utf8

# 7. Check before anything is zipped; a problem stops the build.
$checker = Join-Path $PSScriptRoot 'check_package.py'
Invoke-Tool $Python @('-I', $checker, '--apps', $Apps, '--pom', (Join-Path $Repo 'pom.xml'), '--wsb', $wsb)

# 8. Zips and their SHA-256 sums (T98), then the same check with the sums.
$sums = foreach ($app in $appList) {
    $zip = Join-Path $Out "$($app.Name).zip"
    Compress-Archive -Path (Join-Path $Apps $app.Name) -DestinationPath $zip -CompressionLevel Optimal
    "$((Get-FileHash $zip -Algorithm SHA256).Hash.ToLower())  $($app.Name).zip"
}
$sumsFile = Join-Path $Out 'SHA256SUMS.txt'
$sums | Set-Content -Path $sumsFile -Encoding ascii
Invoke-Tool $Python @('-I', $checker, '--apps', $Apps, '--pom', (Join-Path $Repo 'pom.xml'), '--wsb', $wsb, '--sums', $sumsFile)
Remove-Item -Recurse -Force $Stage

foreach ($app in $appList) {
    $size = (Get-ChildItem (Join-Path $Apps $app.Name) -Recurse -File | Measure-Object Length -Sum).Sum
    $zipSize = (Get-Item (Join-Path $Out "$($app.Name).zip")).Length
    Write-Output ('{0}: folder {1:N1} MB, zip {2:N1} MB' -f $app.Name, ($size / 1MB), ($zipSize / 1MB))
}
Get-Content $sumsFile
