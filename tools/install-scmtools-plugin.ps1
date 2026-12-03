<#
.SYNOPSIS
Installs (or upgrades) the migrate-to-git extension into an EWM 7.x SCM Tools installation.

.DESCRIPTION
PowerShell version of tools/install-scmtools-plugin.sh. EWM 7.x SCM Tools start bundles through
simpleconfigurator, which ignores dropins\, so the bundle is copied into eclipse\plugins and registered in
bundles.info. Older registrations of the bundle are removed and the OSGi framework cache is cleared so an
upgrade takes effect. An SCM Tools under C:\Program Files needs an elevated PowerShell; a copy elsewhere
does not.

.PARAMETER ScmTools
The jazz\scmtools folder (contains eclipse\plugins).

.PARAMETER BundleJar
Defaults to rtc2git.cli.extension\target\to.rtc.cli.migrate-*.jar (run mvnw verify first, or copy the jar
built elsewhere and pass its path).

.EXAMPLE
tools\install-scmtools-plugin.ps1 D:\EWM\ee\scmtools .\to.rtc.cli.migrate-2.0.0-SNAPSHOT.jar
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory, Position = 0)] [string] $ScmTools,
    [Parameter(Position = 1)] [string] $BundleJar
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

$bsn = 'to.rtc.cli.migrate'
$eclipse = Join-Path (Resolve-FullPath $ScmTools) 'eclipse'
$bundlesInfo = Join-Path $eclipse 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'

if ($BundleJar) {
    $jar = Resolve-FullPath $BundleJar
} else {
    $built = Get-ChildItem (Join-Path $PSScriptRoot "..\rtc2git.cli.extension\target") -Filter "$bsn-*.jar" -ErrorAction SilentlyContinue |
        Select-Object -First 1
    $jar = if ($built) { $built.FullName } else { $null }
}
if (-not $jar -or -not (Test-Path $jar -PathType Leaf)) {
    throw 'bundle jar not found; run mvnw verify or pass its path'
}
if (-not (Test-Path $bundlesInfo -PathType Leaf)) {
    throw "not an SCM Tools installation: $bundlesInfo missing"
}

$manifest = Read-ZipEntryText $jar 'META-INF/MANIFEST.MF'
$version = if ($manifest) { Get-ManifestHeader $manifest 'Bundle-Version' } else { $null }
if (-not $version) {
    throw "no Bundle-Version in $jar"
}
$target = "plugins/${bsn}_$version.jar"

# drop earlier versions, both the jar and its registration
Get-ChildItem (Join-Path $eclipse 'plugins') -Filter "${bsn}_*.jar" | Remove-Item -Force
$text = [System.IO.File]::ReadAllText($bundlesInfo)
$newline = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
$lines = @($text -split '\r?\n' | Where-Object { $_ -ne '' -and -not $_.StartsWith("$bsn,") })
$lines += "$bsn,$version,$target,4,false"
Copy-Item -Force $jar (Join-Path $eclipse $target)
Write-TextFile $bundlesInfo (($lines | ForEach-Object { $_ + $newline }) -join '')
# the framework cache keeps the previous bundle's wiring after an upgrade; it is rebuilt on the next start
$cache = Join-Path $eclipse 'configuration\org.eclipse.osgi'
if (Test-Path $cache) {
    Remove-Item -Recurse -Force $cache
}

Write-Host "Installed $bsn $version into $eclipse"
$scm = if (Test-Windows) { Join-Path $eclipse 'scm.exe' } else { Join-Path $eclipse 'scm' }
Write-Host "Check with: & '$scm' help migrate-to-git"
