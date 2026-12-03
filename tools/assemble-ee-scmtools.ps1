<#
.SYNOPSIS
Assembles an EWM 7.2 SCM Tools with the Enterprise Extensions (z/OS system definition) bundles from the
Build System Toolkit's Installation Manager repository, without running Installation Manager.

.DESCRIPTION
PowerShell version of tools/assemble-ee-scmtools.sh. The result is used to build this project (the z/OS code
imports the EE packages) and to run z/OS migrations. Plain SCM Tools still run every non-z/OS command: the EE
imports are optional.

.PARAMETER OfferingRepository
The Build System Toolkit IM repository (contains native\).

.PARAMETER Destination
New folder; becomes the scmtools folder (contains eclipse\). Use it as SCMTOOLS_HOME.

.PARAMETER Platform
win32.win32.x86_64 (default on Windows), linux.gtk.x86_64 or macosx.cocoa.x86_64.

.EXAMPLE
tools\assemble-ee-scmtools.ps1 D:\EWM\BuildSystemToolkit D:\EWM\ee\scmtools
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory, Position = 0)] [string] $OfferingRepository,
    [Parameter(Mandatory, Position = 1)] [string] $Destination,
    [Parameter(Position = 2)] [string] $Platform
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

if (-not $Platform) {
    if (Test-Windows) {
        $Platform = 'win32.win32.x86_64'
    } elseif ((Invoke-Native uname -Capture) -eq 'Darwin') {
        $Platform = 'macosx.cocoa.x86_64'
    } else {
        $Platform = 'linux.gtk.x86_64'
    }
}
$native = Join-Path (Resolve-FullPath $OfferingRepository) 'native'
$Destination = Resolve-FullPath $Destination

function Get-OfferingZip([string] $Part) {
    $found = Get-ChildItem -Path $native -Filter "com.ibm.team.install.rtc.scmtools.${Part}_*.zip" -ErrorAction SilentlyContinue |
        Sort-Object Name | Select-Object -First 1
    if (-not $found) {
        throw "missing $(Join-Path $native "com.ibm.team.install.rtc.scmtools.${Part}_*.zip")"
    }
    return $found.FullName
}

$zips = @((Get-OfferingZip "$Platform.main"), (Get-OfferingZip 'common.ext.plugins'), (Get-OfferingZip 'common.fbz.plugins'))
$eclipse = Join-Path $Destination 'eclipse'
if (Test-Path $eclipse) {
    throw "$eclipse exists already"
}
[void](New-Item -ItemType Directory -Force -Path $Destination)
foreach ($zip in $zips) {
    Write-Host "unpacking $(Split-Path -Leaf $zip)"
    Expand-ZipFile $zip $Destination
}
if (-not (Test-Windows)) {
    # zip extraction drops the execute bits that Installation Manager sets
    Get-ChildItem (Join-Path $eclipse 'scripts/unix') -File -ErrorAction SilentlyContinue | ForEach-Object { Invoke-Native chmod '+x', $_.FullName }
    foreach ($launcher in 'scm', 'lscm') {
        $path = Join-Path $eclipse $launcher
        if (Test-Path $path) {
            Invoke-Native chmod '+x', $path
        }
    }
}

# The main package's bundles.info lists only the platform bundles; Installation Manager registers the EE bundles
# (fbz) during the install. Register every bundle in plugins\ that is not listed yet.
$info = Join-Path $eclipse 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
$text = [System.IO.File]::ReadAllText($info)
$newline = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
# (name, version) of the registered bundles; one registration each, even where plugins\ holds a bundle both as
# jar and as folder
$listed = @{}
foreach ($line in ($text -split '\r?\n')) {
    $fields = $line.Split(',')
    if (-not $line.StartsWith('#') -and $fields.Count -ge 2) {
        $listed["$($fields[0]),$($fields[1])"] = $true
    }
}
$added = New-Object System.Collections.Generic.List[string]
foreach ($item in (Get-ChildItem (Join-Path $eclipse 'plugins') | Sort-Object Name)) {
    if ($item.Name.StartsWith('org.eclipse.equinox.launcher')) {
        continue
    }
    if ($item.PSIsContainer) {
        $manifestFile = Join-Path $item.FullName 'META-INF\MANIFEST.MF'
        $manifest = if (Test-Path $manifestFile) { [System.IO.File]::ReadAllText($manifestFile) } else { $null }
    } else {
        $manifest = Read-ZipEntryText $item.FullName 'META-INF/MANIFEST.MF'
    }
    if (-not $manifest) {
        continue
    }
    $bsn = Get-ManifestHeader $manifest 'Bundle-SymbolicName'
    $version = Get-ManifestHeader $manifest 'Bundle-Version'
    if (-not $bsn -or -not $version -or $bsn.EndsWith('.source') -or $listed.ContainsKey("$bsn,$version")) {
        continue
    }
    $listed["$bsn,$version"] = $true
    $location = "plugins/$($item.Name)"
    if ($item.PSIsContainer) {
        $location += '/'
    }
    $added.Add("$bsn,$version,$location,4,false")
}
if ($added.Count -gt 0) {
    if (-not $text.EndsWith("`n")) {
        $text += $newline
    }
    Write-TextFile $info ($text + (($added | ForEach-Object { $_ + $newline }) -join ''))
}
Write-Host "registered $($added.Count) additional bundles"
$scm = if (Test-Windows) { Join-Path $eclipse 'scm.exe' } else { Join-Path $eclipse 'scm' }
Write-Host "EE-enabled SCM Tools in $Destination (use it as SCMTOOLS_HOME; check with $scm help zimport)"
