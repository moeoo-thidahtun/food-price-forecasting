param(
    [Parameter(Mandatory=$true)][string]$SpringProject,
    [Parameter(Mandatory=$true)][string]$BuildDirectory,
    [string]$SourceRoot = "",
    [string]$JdkHome = $env:JAVA_HOME,
    [string]$OutputDirectory = "$PSScriptRoot\..\tests\fixtures"
)
$ErrorActionPreference = 'Stop'
# Read-only use of the Spring project. Compile only into BuildDirectory.
$report = Join-Path $SpringProject 'target\surefire-reports\TEST-com.thida.foodpriceforecasting.service.ForecastPreparationServiceTest.xml'
[xml]$xml = Get-Content -LiteralPath $report -Raw
$classPath = ($xml.testsuite.properties.property | Where-Object name -EQ 'java.class.path').value
if (-not $classPath) { throw 'Run the existing Java preparation tests first to create the classpath report.' }
if (-not $SourceRoot) { $SourceRoot = Join-Path $SpringProject 'src\main\java' }
New-Item -ItemType Directory -Force -Path $BuildDirectory | Out-Null
$build = (Resolve-Path -LiteralPath $BuildDirectory).Path
$sources = @(Get-ChildItem -LiteralPath $SourceRoot -Recurse -Filter '*.java' | ForEach-Object FullName)
$sources += Join-Path $PSScriptRoot 'ExportStep2Fixture.java'
# javac argument file avoids Windows command-line length limits.
$arguments = @('-encoding', 'UTF-8', '-classpath', $classPath, '-d', $build) + $sources
$argFile = Join-Path $build 'javac.args'
$lines = $arguments | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }
[IO.File]::WriteAllLines($argFile, $lines, [Text.UTF8Encoding]::new($false))
$javac = if ($JdkHome) { Join-Path $JdkHome 'bin\javac.exe' } else { 'javac' }
$java = if ($JdkHome) { Join-Path $JdkHome 'bin\java.exe' } else { 'java' }
& $javac "@$argFile"
if ($LASTEXITCODE -ne 0) { throw 'Java fixture compilation failed.' }
$mockitoAgent = $classPath.Split(';') | Where-Object { $_ -match 'mockito-core-[0-9.]+\.jar$' } | Select-Object -First 1
if (-not $mockitoAgent) { throw 'Mockito core agent was not found on the Java test classpath.' }
& $java "-javaagent:$mockitoAgent" '-classpath' "$build;$classPath" ExportStep2Fixture $OutputDirectory
if ($LASTEXITCODE -ne 0) { throw 'Java fixture export failed.' }
