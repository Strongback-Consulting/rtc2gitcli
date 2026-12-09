<#
.SYNOPSIS
Assembles an EWM 7.2 SCM Tools with the Enterprise Extensions (z/OS system definition) bundles on Windows.

.DESCRIPTION
Windows counterpart of tools/assemble-ee-scmtools.sh. Instead of the Build System Toolkit's Installation Manager
repository it takes the plain SCM Tools zip (EWM-scmTools-Win64-7.2.0.zip) and an Eclipse plugins folder that
already contains the EE bundles of the same EWM release, such as an IBM Developer for z/OS installation.

The zip is extracted to <Dest> (giving <Dest>\jazz\scmtools and <Dest>\jazz\jre). The system definition bundles,
plus every bundle they require that the SCM Tools lack, are copied from <EeBundles> into the SCM Tools plugins
folder and registered in bundles.info. Use <Dest>\jazz\scmtools as SCMTOOLS_HOME.

.PARAMETER ScmToolsZip
The SCM Tools zip for Windows (contains jazz/scmtools and jazz/jre).

.PARAMETER EeBundles
An Eclipse plugins folder holding com.ibm.team.enterprise.systemdefinition.* of the same build, for example
"C:\...\IBM Developer for zOS\plugins".

.PARAMETER Dest
New folder to extract into.

.PARAMETER Vm
Optional folder containing javaw.exe/java.exe (for example "<IDz>\jdk\bin") to run scm with instead of the
bundled jazz\jre. Written to scm.ini as -vm.

.EXAMPLE
tools\assemble-ee-scmtools.ps1 -ScmToolsZip $HOME\Downloads\EWM-scmTools-Win64-7.2.0.zip `
    -EeBundles "$HOME\IBM\IBM Developer for zOS\plugins" -Dest $HOME\IBM\EWM-scmTools-7.2.0
#>
[CmdletBinding()]
param(
	[Parameter(Mandatory)][string]$ScmToolsZip,
	[Parameter(Mandatory)][string]$EeBundles,
	[Parameter(Mandatory)][string]$Dest,
	[string]$Vm
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

# the system definition bundles the z/OS code imports (see META-INF/MANIFEST.MF)
$roots = 'com.ibm.team.enterprise.systemdefinition.common', 'com.ibm.team.enterprise.systemdefinition.client'

if (-not (Test-Path -LiteralPath $ScmToolsZip -PathType Leaf)) { throw "zip not found: $ScmToolsZip" }
if (-not (Test-Path -LiteralPath $EeBundles -PathType Container)) { throw "plugins folder not found: $EeBundles" }
$scmtools = Join-Path $Dest 'jazz\scmtools'
if (Test-Path -LiteralPath (Join-Path $scmtools 'eclipse')) { throw "$scmtools\eclipse exists already" }

New-Item -ItemType Directory -Force -Path $Dest | Out-Null
Write-Host "Extracting $ScmToolsZip to $Dest"
[IO.Compression.ZipFile]::ExtractToDirectory((Resolve-Path -LiteralPath $ScmToolsZip).Path, (Resolve-Path -LiteralPath $Dest).Path)
$eclipse = Join-Path $scmtools 'eclipse'
$plugins = Join-Path $eclipse 'plugins'
$info = Join-Path $eclipse 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
if (-not (Test-Path -LiteralPath $info)) { throw "not an SCM Tools zip: $info missing after extraction" }

function Read-Manifest([string]$path) {
	try {
		if (Test-Path -LiteralPath $path -PathType Container) {
			$text = [IO.File]::ReadAllText((Join-Path $path 'META-INF\MANIFEST.MF'))
		} else {
			$zip = [IO.Compression.ZipFile]::OpenRead($path)
			try {
				$entry = $zip.GetEntry('META-INF/MANIFEST.MF')
				if (-not $entry) { return $null }
				$reader = New-Object IO.StreamReader($entry.Open())
				try { $text = $reader.ReadToEnd() } finally { $reader.Close() }
			} finally { $zip.Dispose() }
		}
	} catch { return $null }
	$headers = @{}
	foreach ($line in (($text -replace "\r?\n ", '') -split "\r?\n")) {
		$i = $line.IndexOf(':')
		if ($i -gt 0) { $headers[$line.Substring(0, $i)] = $line.Substring($i + 1).Trim() }
	}
	$headers
}

# splits a manifest header at commas outside quotes, e.g. 'a;bundle-version="[1,2)",b'
function Split-Clauses([string]$value) {
	if (-not $value) { return @() }
	$clauses = @(); $current = ''; $quoted = $false
	foreach ($c in $value.ToCharArray()) {
		if ($c -eq '"') { $quoted = -not $quoted }
		if ($c -eq ',' -and -not $quoted) { $clauses += $current.Trim(); $current = '' } else { $current += $c }
	}
	if ($current.Trim()) { $clauses += $current.Trim() }
	$clauses
}

function Get-Bundles([string]$dir) {
	$bundles = @{}
	foreach ($item in Get-ChildItem -LiteralPath $dir) {
		if ($item.Name -like 'org.eclipse.equinox.launcher*') { continue }
		if (-not $item.PSIsContainer -and $item.Extension -ne '.jar') { continue }
		$m = Read-Manifest $item.FullName
		if (-not $m -or -not $m['Bundle-SymbolicName']) { continue }
		$bsn = ($m['Bundle-SymbolicName'] -split ';')[0].Trim()
		if ($bsn.EndsWith('.source')) { continue }
		$bundles[$bsn] = [pscustomobject]@{ Name = $bsn; Version = ($m['Bundle-Version'] -split ';')[0].Trim(); Item = $item; Manifest = $m }
	}
	$bundles
}

# package name -> bundle symbolic name, for Export-Package; a clause may list several packages before its attributes
function Get-Exports($bundles) {
	$exports = @{}
	foreach ($bundle in $bundles.Values) {
		foreach ($clause in Split-Clauses $bundle.Manifest['Export-Package']) {
			foreach ($part in $clause -split ';') {
				if ($part -match '[=:]') { break }
				if (-not $exports.ContainsKey($part.Trim())) { $exports[$part.Trim()] = $bundle.Name }
			}
		}
	}
	$exports
}

$present = Get-Bundles $plugins
$available = Get-Bundles $EeBundles
$presentExports = Get-Exports $present
$availableExports = Get-Exports $available

# copy the roots and, transitively, every mandatory Require-Bundle and Import-Package that SCM Tools lack
$queue = New-Object System.Collections.Queue
$roots | ForEach-Object { $queue.Enqueue($_) }
$copy = [ordered]@{}
$missing = @()
while ($queue.Count) {
	$name = $queue.Dequeue()
	if ($present.ContainsKey($name) -or $copy.Contains($name)) { continue }
	if (-not $available.ContainsKey($name)) { $missing += "bundle $name"; continue }
	$bundle = $available[$name]
	$copy[$name] = $bundle
	foreach ($clause in Split-Clauses $bundle.Manifest['Require-Bundle']) {
		if ($clause -match 'resolution:=\s*"?optional') { continue }
		$queue.Enqueue(($clause -split ';')[0].Trim())
	}
	foreach ($clause in Split-Clauses $bundle.Manifest['Import-Package']) {
		if ($clause -match 'resolution:=\s*"?optional') { continue }
		foreach ($part in $clause -split ';') {
			if ($part -match '[=:]') { break }
			$package = $part.Trim()
			# provided by SCM Tools or by the JRE (java.*, javax.*, org.w3c.*, org.xml.* come from the system bundle)
			if ($presentExports.ContainsKey($package) -or $package -match '^(java|javax|org\.w3c|org\.xml|org\.ietf|org\.omg)\.') { continue }
			if ($availableExports.ContainsKey($package)) { $queue.Enqueue($availableExports[$package]) } else { $missing += "package $package" }
		}
	}
}
if ($missing) { Write-Warning "required by the copied bundles but found neither in SCM Tools nor in ${EeBundles}: $(($missing | Sort-Object -Unique) -join ', ')" }

$lines = @()
foreach ($bundle in $copy.Values) {
	Copy-Item -LiteralPath $bundle.Item.FullName -Destination $plugins -Recurse
	$rel = 'plugins/' + $bundle.Item.Name
	if ($bundle.Item.PSIsContainer) { $rel += '/' }
	$lines += "$($bundle.Name),$($bundle.Version),$rel,4,false"
	Write-Host "  + $($bundle.Name) $($bundle.Version)"
}
# bundles.info uses LF line endings
[IO.File]::AppendAllText($info, (($lines | ForEach-Object { "$_`n" }) -join ''))
Write-Host "registered $($lines.Count) additional bundles"

if ($Vm) {
	$ini = Join-Path $eclipse 'scm.ini'
	$content = [IO.File]::ReadAllText($ini)
	$vmPath = (Resolve-Path -LiteralPath $Vm).Path
	$content = $content -replace '(?m)^-vm\r?\n[^\r\n]*', ("-vm`r`n" + $vmPath.Replace('$', '$$'))
	# Java 24+ warns on every start that the bundled Equinox uses sun.misc.Unsafe; older Java rejects the option
	$release = Join-Path (Split-Path $vmPath -Parent) 'release'
	if ((Test-Path -LiteralPath $release) -and (Get-Content -LiteralPath $release -Raw) -match 'JAVA_VERSION="(\d+)' -and [int]$Matches[1] -ge 24) {
		$content = $content -replace '(?m)^-vmargs\r?$', "-vmargs`r`n--sun-misc-unsafe-memory-access=allow"
	}
	[IO.File]::WriteAllText($ini, $content)
	Write-Host "scm.ini: -vm $vmPath"
}

Write-Host "EE-enabled SCM Tools in $scmtools (use it as SCMTOOLS_HOME)"
