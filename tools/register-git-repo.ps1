<#
.SYNOPSIS
Registers a migrated Git repository with EWM through the EWM Git Server Toolkit, so that EWM links work items
to the commits pushed to it (see docs/ewm-git-integration.md).

.DESCRIPTION
PowerShell version of tools/register-git-repo. The toolkit asks for the password itself (prompt:true), so it
is never on the command line. Needs Node.js and the toolkit's dependencies (npm install in
<toolkit>\rtcgit-admin-scripts). Map branches to team areas afterwards with the toolkit's
UpdateGitRepository.js (refMappings).

.PARAMETER Toolkit
Folder of the extracted Git Server Toolkit (contains rtcgit-admin-scripts).

.PARAMETER Repository
EWM repository URI, for example https://host:9443/ccm.

.PARAMETER User
User ID; the toolkit asks for the password.

.PARAMETER ProjectArea
Project area that owns the Git repository.

.PARAMETER Name
Name of the Git repository in EWM.

.PARAMETER GitUrl
URL developers clone the repository from (the URL EWM shows in commit links).

.PARAMETER HostingServer
NONE (Node.js or Apache server with the toolkit's hooks, default), GITHUB, GITHUB_ENTERPRISE, GITLAB or GERRIT.

.PARAMETER Description
Default: "Migrated from EWM by rtc2gitcli".

.PARAMETER NoProcess
EWM's process (ownerPresent) does not apply to pushes to this repository.

.PARAMETER Insecure
Do not verify EWM's TLS certificate (test servers with a self-signed certificate).

.PARAMETER PrintCommand
Print the toolkit command instead of running it.

.EXAMPLE
tools\register-git-repo.ps1 -Toolkit D:\EWM\GitServerToolkit -Repository https://ewm:9443/ccm -User jdoe -ProjectArea "Payments" -Name payments -GitUrl https://git.example.com/payments.git -HostingServer GITLAB
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)] [string] $Toolkit,
    [Parameter(Mandatory)] [string] $Repository,
    [Parameter(Mandatory)] [string] $User,
    [Parameter(Mandatory)] [string] $ProjectArea,
    [Parameter(Mandatory)] [string] $Name,
    [Parameter(Mandatory)] [string] $GitUrl,
    [ValidateSet('NONE', 'GITHUB', 'GITHUB_ENTERPRISE', 'GITLAB', 'GERRIT')] [string] $HostingServer = 'NONE',
    [string] $Description = 'Migrated from EWM by rtc2gitcli',
    [switch] $NoProcess,
    [switch] $Insecure,
    [switch] $PrintCommand
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

$scripts = Join-Path (Resolve-FullPath $Toolkit) 'rtcgit-admin-scripts'
if (-not (Test-Path (Join-Path $scripts 'RegisterGitRepository.js'))) {
    throw "no rtcgit-admin-scripts in $Toolkit"
}

# key:value arguments as the toolkit expects them; the password is asked for (prompt:true)
$arguments = @("hostUrl:$Repository", "userId:$User", 'prompt:true', "projectareaName:$ProjectArea", "url:$GitUrl",
    "repoName:$Name", "description:$Description", "hostingServer:$HostingServer", 'showRegisteredRepo:true')
# without it the toolkit applies EWM's process (its default)
if ($NoProcess) {
    $arguments += 'ownerPresent:false'
}
if ($Insecure) {
    $arguments += 'verifySSLCert:false'
}
if ($PrintCommand) {
    Write-Output ("cd '$scripts'; node RegisterGitRepository.js " + (($arguments | ForEach-Object { "'$_'" }) -join ' '))
    return
}
if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    throw 'Node.js not found on the PATH'
}
if (-not (Test-Path (Join-Path $scripts 'node_modules'))) {
    throw "run 'npm install' in $scripts first"
}

# fixes for the toolkit on current Node.js and EWM 7.2 (see the file); only for this run
$compat = Join-Path $PSScriptRoot 'lib\toolkit-node-compat.js'
# Node reads a backslash inside a quoted NODE_OPTIONS value as an escape character
$quoted = '"' + ($compat -replace '\\', '\\' -replace '"', '\"') + '"'
$savedOptions = $env:NODE_OPTIONS
$env:NODE_OPTIONS = (@($savedOptions, "--require $quoted") | Where-Object { $_ }) -join ' '
Push-Location $scripts
try {
    Invoke-Native node (@('RegisterGitRepository.js') + $arguments)
} finally {
    Pop-Location
    $env:NODE_OPTIONS = $savedOptions
}
