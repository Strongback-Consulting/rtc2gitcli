<#
.SYNOPSIS
Migrates EWM z/OS streams into a Git repository for DBB zBuilder, one branch per stream.

.DESCRIPTION
PowerShell version of tools/migrate-zos. Steps:
  1. scm migrate-to-git --stream, once per stream: mirror of the stream's history, with .ewm/zos-metadata.json
     and z/OS code pages in .gitattributes (resumes when run again)
  2. ewm2zbuilder: shared zBuilder configuration and language-map.yaml from the system definitions
  3. ewm2zbuilder layout: the target repository with every branch, plus dbb-app.yaml from each branch's newest
     metadata

Environment: SCM (default: scm on the PATH) must be an SCM Tools with Enterprise Extensions and the
migrate-to-git plugin (tools\assemble-ee-scmtools.ps1, tools\install-scmtools-plugin.ps1); uv runs
ewm2zbuilder; git must be on the PATH. EWM2ZBUILDER_HOME must name a checkout of ewm2zbuilder, a separate
private repository (github.com/Strongback-Consulting/ewm2zbuilder).

.PARAMETER Repository
Repository URI or nickname for scm (log in first: scm login -r <uri> -u <user> -n <nick> -c).

.PARAMETER Stream
Streams to migrate, each optionally with its branch name: "<stream>[=<branch>]". The first stream is the main
line (branch main by default); every further stream becomes a branch (default: its name in lower case with
dashes) that starts at the newest commit whose configuration the stream contains.

.PARAMETER Export
System definition export (XML from the Build System Toolkit's ld: Ant tasks, tools\export-sysdefs.ps1).

.PARAMETER WorkDir
Work folder: the migration mirror of the first stream goes to <work>\mirror, those of the other streams to
<work>\streams\<branch> (linked worktrees of the mirror's repository), the shared zBuilder configuration to
<work>\zbuilder (all reused when the script runs again).

.PARAMETER Target
New repository in the target layout (zOSsrc -> src, dbb-app.yaml on every branch); must not exist.

.PARAMETER Properties
Migration properties (default: migration.properties of this repository).

.PARAMETER Schema
zBuilder JSON schema: every generated YAML file must validate against it.

.PARAMETER FoldMap
Fold map for ewm2zbuilder: language definitions to fold into one task, in addition to (and overriding) the
variant families it detects.

.PARAMETER SourceWorkspace
Name of the source repository workspace of the first stream (default: rtc2git-<stream>-source, as for the other
streams); created from the stream when it does not exist.

.PARAMETER TargetWorkspace
Name of the target repository workspace of the first stream (default: rtc2git-<stream>-target).

.EXAMPLE
tools\migrate-zos.ps1 -Repository ewm -Stream "Payments Dev", "Payments Test=test" -Export sysdefs.xml -WorkDir D:\migration\work -Target D:\migration\app -Schema schema.json
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)] [string] $Repository,
    [Parameter(Mandatory)] [string[]] $Stream,
    [Parameter(Mandatory)] [string] $Export,
    [Parameter(Mandatory)] [string] $WorkDir,
    [Parameter(Mandatory)] [string] $Target,
    [string] $Properties = (Join-Path $PSScriptRoot '..\migration.properties'),
    [string] $Schema,
    [string] $FoldMap,
    [string] $SourceWorkspace,
    [string] $TargetWorkspace
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

$here = Resolve-FullPath (Join-Path $PSScriptRoot '..')
$scm = if ($env:SCM) { $env:SCM } else { 'scm' }
$ewm2zbuilder = $env:EWM2ZBUILDER_HOME
if (-not $ewm2zbuilder -or -not (Test-Path (Join-Path $ewm2zbuilder 'pyproject.toml'))) {
    [Console]::Error.WriteLine('set EWM2ZBUILDER_HOME to a checkout of the ewm2zbuilder repository (see Get-Help)'); exit 2
}
# ewm2zbuilder runs in its own folder: make every path absolute first
$Export = Resolve-FullPath $Export
$WorkDir = Resolve-FullPath $WorkDir
$Target = Resolve-FullPath $Target
$Properties = Resolve-FullPath $Properties
if ($Schema) { $Schema = Resolve-FullPath $Schema }
if ($FoldMap) { $FoldMap = Resolve-FullPath $FoldMap }
if ($FoldMap -and -not (Test-Path $FoldMap -PathType Leaf)) { throw "fold map not found: $FoldMap" }
if (-not (Test-Path $Export -PathType Leaf)) { throw "system definition export not found: $Export" }
if ($Schema -and -not (Test-Path $Schema -PathType Leaf)) { throw "schema not found: $Schema" }
if (-not (Test-Path $Properties -PathType Leaf)) { throw "migration properties not found: $Properties" }
if (Test-Path $Target) { throw "target exists already: $Target" }
foreach ($tool in $scm, 'git', 'uv') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool not found (on the PATH or as SCM)" }
}

function ConvertTo-Slug([string] $Name) {
    return ($Name -replace '[^A-Za-z0-9]+', '-').Trim('-').ToLowerInvariant()
}
$schemaArgs = if ($Schema) { @('--schema', $Schema) } else { @() }
$foldArgs = if ($FoldMap) { @('--fold-map', $FoldMap) } else { @() }

$primary = $null
for ($index = 0; $index -lt $Stream.Count; $index++) {
    $spec = $Stream[$index]
    $name, $branch = $spec -split '=', 2
    $slug = ConvertTo-Slug $name
    $source = "rtc2git-$slug-source"
    $targetWs = "rtc2git-$slug-target"
    if ($index -eq 0) {
        if (-not $branch) { $branch = 'main' }
        $primary = $branch
        $sandbox = Join-Path $WorkDir 'mirror'
        if ($SourceWorkspace) { $source = $SourceWorkspace }
        if ($TargetWorkspace) { $targetWs = $TargetWorkspace }
        $branchArgs = @('-b', $branch)
    } else {
        if (-not $branch) { $branch = $slug }
        $sandbox = Join-Path $WorkDir "streams\$branch"
        $branchArgs = @('-b', $branch, '-g', (Join-Path $WorkDir 'mirror'))
    }
    # an empty .jazz5 makes a new directory acceptable to scm as the sandbox given with -d
    [void](New-Item -ItemType Directory -Force -Path (Join-Path $sandbox '.jazz5'))
    Write-Host "== 1/3 migrate [$name] ($($index + 1)/$($Stream.Count)) into $sandbox, branch $branch"
    Invoke-Native $scm (@('migrate-to-git', '-r', $Repository, '-m', $Properties, '--stream', $name, '-d', $sandbox) +
        $branchArgs + @($source, $targetWs))
    if ((Invoke-Native git '-C', $sandbox, 'rev-parse', '--verify', '-q', 'HEAD' -Quiet -AllowFailure) -ne 0) {
        throw 'migration produced no commits'
    }
    if ((Invoke-Native git '-C', $sandbox, 'cat-file', '-e', 'HEAD:.ewm/zos-metadata.json' -Quiet -AllowFailure) -ne 0) {
        Write-Warning "no .ewm/zos-metadata.json on branch $branch (no z/OS metadata in this stream?)"
    }
}

$zbuilder = Join-Path $WorkDir 'zbuilder'
Push-Location $ewm2zbuilder
try {
    Write-Host "== 2/3 shared zBuilder configuration from $Export into $zbuilder"
    Invoke-Native uv (@('run', 'ewm2zbuilder', $Export, '-o', $zbuilder, '--detect-variants') + $schemaArgs + $foldArgs)

    Write-Host "== 3/3 target repository $Target (every branch)"
    Invoke-Native uv (@('run', 'ewm2zbuilder', 'layout', (Join-Path $WorkDir 'mirror'), $Target, '--branch', $primary,
        '--language-map', (Join-Path $zbuilder 'language-map.yaml')) + $schemaArgs)
} finally {
    Pop-Location
}

Write-Host "Done. Review $(Join-Path $zbuilder 'conversion-report.txt'); the shared configuration in $zbuilder"
Write-Host "goes to the build configuration repository, $Target is the application repository."
