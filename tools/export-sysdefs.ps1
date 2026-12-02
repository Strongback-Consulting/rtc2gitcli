<#
.SYNOPSIS
Exports the z/OS system definitions (data set definitions, translators, language definitions) of a project
area to XML with the Build System Toolkit's Ant tasks; the input of ewm2zbuilder.

.DESCRIPTION
PowerShell version of tools/export-sysdefs. The password is asked for (not echoed, not on the command line) and
handed to Ant in a properties file in the user's own temp folder, which is deleted afterwards. Needs Apache Ant
1.10+ and Java 17+ on the PATH.

.PARAMETER Toolkit
Folder with the Build System Toolkit jars: unzip both native\...buildtoolkit.<platform>_*.zip and
native\...buildtoolkit.common.ext_*.zip of the toolkit's Installation Manager repository into it.

.PARAMETER Repository
Repository URI, for example https://host:9443/ccm.

.PARAMETER User
User ID.

.PARAMETER ProjectArea
Project area that owns the system definitions.

.PARAMETER Output
Export file to write.

.EXAMPLE
tools\export-sysdefs.ps1 -Toolkit D:\EWM\buildtoolkit -Repository https://ewm:9443/ccm -User jdoe -ProjectArea "Payments" -Output sysdefs.xml
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)] [string] $Toolkit,
    [Parameter(Mandatory)] [string] $Repository,
    [Parameter(Mandatory)] [string] $User,
    [Parameter(Mandatory)] [string] $ProjectArea,
    [Parameter(Mandatory)] [string] $Output
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

$Toolkit = Resolve-FullPath $Toolkit
$Output = Resolve-FullPath $Output
if (-not (Get-ChildItem $Toolkit -Filter 'com.ibm.team.enterprise.zos.systemdefinition.toolkit_*.jar' -ErrorAction SilentlyContinue)) {
    throw "no Build System Toolkit jars in $Toolkit"
}
if (-not (Get-ChildItem $Toolkit -Filter 'com.ibm.team.build.extensions.toolkit_*.jar' -ErrorAction SilentlyContinue)) {
    throw "$Toolkit lacks the toolkit's common.ext jars (unzip native\...buildtoolkit.common.ext_*.zip into it)"
}
if (-not (Get-Command ant -ErrorAction SilentlyContinue)) {
    throw 'Apache Ant not found on the PATH'
}

$work = Join-Path ([System.IO.Path]::GetTempPath()) ("export-sysdefs-" + [System.Guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $work)
try {
    Write-TextFile (Join-Path $work 'export.xml') @'
<project name="export-sysdefs" default="export"
         xmlns:ld="antlib:com.ibm.team.enterprise.zos.systemdefinition.toolkit">
  <target name="export">
    <ld:init repositoryAddress="${repo}" userId="${user}" password="${password}" projectArea="${projectArea}"/>
    <ld:export file="${out}"/>
    <ld:term/>
  </target>
</project>
'@
    # the password goes to Ant in a private properties file, never on a command line
    $password = Read-Password "Password for $User at $Repository"
    $properties = @(
        "repo=$(ConvertTo-PropertiesValue $Repository)",
        "user=$(ConvertTo-PropertiesValue $User)",
        "projectArea=$(ConvertTo-PropertiesValue $ProjectArea)",
        "out=$(ConvertTo-PropertiesValue $Output)",
        "password=$(ConvertTo-PropertiesValue $password)"
    )
    $password = $null
    Write-TextFile (Join-Path $work 'login.properties') (($properties -join "`n") + "`n")
    $properties = $null

    $started = Get-Date
    Invoke-Native ant '-noinput', '-lib', $Toolkit, '-propertyfile', (Join-Path $work 'login.properties'),
        '-f', (Join-Path $work 'export.xml')
} finally {
    Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
}
# ant.bat does not pass on Ant's exit code everywhere: check that the export was written
if (-not (Test-Path $Output -PathType Leaf) -or (Get-Item $Output).LastWriteTime -lt $started.AddSeconds(-2)) {
    throw "Ant did not write $Output"
}
Write-Host "Exported the system definitions of [$ProjectArea] to $Output"
