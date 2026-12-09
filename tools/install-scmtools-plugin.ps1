<#
.SYNOPSIS
Installs (or upgrades) the migrate-to-git extension into an EWM 7.x SCM Tools installation on Windows.

.DESCRIPTION
Windows counterpart of tools/install-scmtools-plugin.sh. EWM 7.x SCM Tools start bundles through
simpleconfigurator, which ignores dropins\, so the bundle is copied into eclipse\plugins and registered in
bundles.info. Older registrations of the bundle are removed and the OSGi framework cache is cleared so an upgrade
takes effect.

.PARAMETER ScmTools
The jazz\scmtools folder (contains eclipse\plugins). Defaults to SCMTOOLS_HOME.

.PARAMETER Jar
Defaults to rtc2git.cli.extension\target\to.rtc.cli.migrate-*.jar (run mvnw.cmd verify first).

.EXAMPLE
tools\install-scmtools-plugin.ps1 $env:SCMTOOLS_HOME
#>
[CmdletBinding()]
param(
	[string]$ScmTools = $env:SCMTOOLS_HOME,
	[string]$Jar
)
$ErrorActionPreference = 'Stop'
if (-not $ScmTools) { throw 'pass the jazz\scmtools folder or set SCMTOOLS_HOME' }
Add-Type -AssemblyName System.IO.Compression.FileSystem

$eclipse = Join-Path $ScmTools 'eclipse'
$info = Join-Path $eclipse 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
$bsn = 'to.rtc.cli.migrate'

if (-not $Jar) {
	$Jar = Get-ChildItem (Join-Path $PSScriptRoot "..\rtc2git.cli.extension\target") -Filter "$bsn-*.jar" -ErrorAction SilentlyContinue |
		Select-Object -First 1 -ExpandProperty FullName
}
if (-not $Jar -or -not (Test-Path -LiteralPath $Jar -PathType Leaf)) { throw 'bundle jar not found; run mvnw.cmd verify or pass its path' }
if (-not (Test-Path -LiteralPath $info)) { throw "not an SCM Tools installation: $info missing" }

$zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Jar).Path)
try {
	$reader = New-Object IO.StreamReader($zip.GetEntry('META-INF/MANIFEST.MF').Open())
	try { $manifest = $reader.ReadToEnd() } finally { $reader.Close() }
} finally { $zip.Dispose() }
$version = ([regex]::Match($manifest, '(?m)^Bundle-Version:\s*(\S+)')).Groups[1].Value
if (-not $version) { throw "no Bundle-Version in $Jar" }
$target = "plugins/${bsn}_$version.jar"

# drop earlier versions, both the jar and its registration (bundles.info keeps LF line endings)
Get-ChildItem (Join-Path $eclipse 'plugins') -Filter "${bsn}_*.jar" | Remove-Item -Force
$lines = [IO.File]::ReadAllText($info) -split "\r?\n" | Where-Object { $_ -and -not $_.StartsWith("$bsn,") }
$lines += "$bsn,$version,$target,4,false"
Copy-Item -LiteralPath $Jar -Destination (Join-Path $eclipse $target)
[IO.File]::WriteAllText($info, (($lines | ForEach-Object { "$_`n" }) -join ''))
# the framework cache keeps the previous bundle's wiring after an upgrade; it is rebuilt on the next start
$cache = Join-Path $eclipse 'configuration\org.eclipse.osgi'
if (Test-Path -LiteralPath $cache) { Remove-Item -LiteralPath $cache -Recurse -Force }

Write-Host "Installed $bsn $version into $eclipse"
Write-Host "Check with: & `"$eclipse\scm.exe`" help migrate-to-git"
