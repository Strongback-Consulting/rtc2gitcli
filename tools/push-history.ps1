<#
.SYNOPSIS
Pushes a migrated repository in steps of a few commits per branch, so that every push event a webhook receives
lists all of its commits.

.DESCRIPTION
PowerShell version of tools/push-history. GitLab lists at most 20 commits in a push event and GitHub at most
2048. EWM can only link work items to the commits it is told about (see docs/ewm-git-integration.md).

Tags are pushed at the end. Branches that already exist on the remote continue from where they are. Git LFS
content is uploaded by git-lfs's pre-push hook when git-lfs is set up in the repository.

.PARAMETER Repository
The migrated repository (a sandbox or the application repository from ewm2zbuilder layout).

.PARAMETER Remote
Name of a configured remote (git remote add <name> <url>).

.PARAMETER Branch
Branches to push, oldest stream first (default: all local branches, the current one first).

.PARAMETER CommitsPerPush
Commits per push (default 20).

.EXAMPLE
tools\push-history.ps1 D:\migration\app origin main release-1 -CommitsPerPush 20
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory, Position = 0)] [string] $Repository,
    [Parameter(Mandatory, Position = 1)] [string] $Remote,
    [Parameter(Position = 2, ValueFromRemainingArguments)] [string[]] $Branch = @(),
    [ValidateRange(1, [int]::MaxValue)] [int] $CommitsPerPush = 20
)
. (Join-Path $PSScriptRoot 'lib\common.ps1')
# one line per failure, exit code 1 (as the shell versions)
trap { [Console]::Error.WriteLine("error: $($_.Exception.Message)"); exit 1 }

$Repository = Resolve-FullPath $Repository
function Invoke-Git([string[]] $Arguments, [switch] $Capture) {
    return Invoke-Native git (@('-C', $Repository) + $Arguments) -Capture:$Capture
}

[void](Invoke-Git 'remote', 'get-url', $Remote -Capture)
if ($Branch.Count -eq 0) {
    $current = @(Invoke-Git 'symbolic-ref', '--short', 'HEAD' -Capture)[0]
    $Branch = @($current) + @(Invoke-Git 'for-each-ref', '--format=%(refname:short)', 'refs/heads' -Capture | Where-Object { $_ -ne $current })
}

foreach ($name in $Branch) {
    Invoke-Git 'fetch', '-q', $Remote
    # first-parent commits the remote does not have yet, oldest first
    $commits = @(Invoke-Git 'rev-list', '--reverse', '--first-parent', $name, '--not', "--remotes=$Remote" -Capture)
    if ($commits.Count -eq 0) {
        # a branch that starts at a commit the remote already has: create it there
        Invoke-Git 'push', '-q', $Remote, "${name}:refs/heads/$name"
        Write-Host "${name}: nothing new"
        continue
    }
    for ($i = 1; $i -le $commits.Count; $i++) {
        if ($i % $CommitsPerPush -eq 0 -or $i -eq $commits.Count) {
            Invoke-Git 'push', '-q', $Remote, "$($commits[$i - 1]):refs/heads/$name"
            Write-Host "${name}: $i/$($commits.Count) commits"
        }
    }
}
Invoke-Git 'push', '-q', $Remote, '--tags'
Write-Host 'tags pushed'
