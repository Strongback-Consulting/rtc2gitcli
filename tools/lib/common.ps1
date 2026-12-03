# Helpers shared by the PowerShell versions of the tools (dot-sourced). Windows PowerShell 5.1 and PowerShell 7.
# Keep this file and the scripts ASCII: Windows PowerShell reads a script without a byte order mark in the
# system code page.

Set-StrictMode -Version 3.0
$ErrorActionPreference = 'Stop'

function Test-Windows {
    return $env:OS -eq 'Windows_NT'
}

# Runs a native command and stops on a non-zero exit code (PowerShell itself does not). -Capture returns its
# output lines, -Quiet discards its output, -AllowFailure returns the exit code instead of stopping. The error action is
# relaxed while it runs: Windows PowerShell turns a native command's stderr into errors, which 'Stop' would throw.
function Invoke-Native {
    param(
        [Parameter(Mandatory)] [string] $Command,
        [string[]] $Arguments = @(),
        [switch] $AllowFailure,
        [switch] $Quiet,
        [switch] $Capture
    )
    $saved = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        if ($Capture) {
            # stderr still reaches the console, so a failing command explains itself
            $output = @(& $Command @Arguments | ForEach-Object { "$_" })
        } elseif ($Quiet) {
            & $Command @Arguments 2>$null | Out-Null
        } else {
            & $Command @Arguments
        }
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $saved
    }
    if ($code -ne 0 -and -not $AllowFailure) {
        throw "$Command $($Arguments -join ' ') failed with exit code $code"
    }
    if ($Capture) {
        return $output  # one line per item: callers wrap the call in @() for an array
    }
    if ($AllowFailure) {
        return $code
    }
}

# A path relative to the current PowerShell location, made absolute (the .NET current directory can differ).
function Resolve-FullPath {
    param([Parameter(Mandatory)] [string] $Path)
    return $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Path)
}

# Writes text as UTF-8 without a byte order mark (Windows PowerShell's -Encoding UTF8 writes one).
function Write-TextFile {
    param([Parameter(Mandatory)] [string] $Path, [Parameter(Mandatory)] [AllowEmptyString()] [string] $Text)
    [System.IO.File]::WriteAllText($Path, $Text, (New-Object System.Text.UTF8Encoding $false))
}

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

# Text of one entry of a zip or jar file, $null when it is missing or the file is not a zip.
function Read-ZipEntryText {
    param([Parameter(Mandatory)] [string] $ZipPath, [Parameter(Mandatory)] [string] $EntryName)
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    } catch {
        return $null
    }
    try {
        $entry = $zip.GetEntry($EntryName)
        if ($null -eq $entry) {
            return $null
        }
        $reader = New-Object System.IO.StreamReader($entry.Open(), [System.Text.Encoding]::UTF8)
        try {
            return $reader.ReadToEnd()
        } finally {
            $reader.Dispose()
        }
    } finally {
        $zip.Dispose()
    }
}

# Extracts a zip into a folder, overwriting existing files (as unzip -o does).
function Expand-ZipFile {
    param([Parameter(Mandatory)] [string] $ZipPath, [Parameter(Mandatory)] [string] $Destination)
    $root = [System.IO.Path]::GetFullPath($Destination).TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    try {
        foreach ($entry in $zip.Entries) {
            $target = [System.IO.Path]::GetFullPath((Join-Path $root $entry.FullName))
            if (-not $target.StartsWith($root, [System.StringComparison]::OrdinalIgnoreCase)) {
                throw "$ZipPath has an entry outside the destination: $($entry.FullName)"
            }
            if ($entry.Name -eq '') {
                [void][System.IO.Directory]::CreateDirectory($target)
                continue
            }
            [void][System.IO.Directory]::CreateDirectory([System.IO.Path]::GetDirectoryName($target))
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
        }
    } finally {
        $zip.Dispose()
    }
}

# The value of a main header of a jar manifest (continuation lines joined, attributes after ';' dropped).
function Get-ManifestHeader {
    param([Parameter(Mandatory)] [AllowEmptyString()] [string] $Manifest, [Parameter(Mandatory)] [string] $Name)
    foreach ($line in (($Manifest -replace '\r?\n ', '') -split '\r?\n')) {
        if ($line.StartsWith("${Name}:")) {
            return $line.Substring($Name.Length + 1).Split(';')[0].Trim()
        }
    }
    return $null
}

# A value for a Java properties file: backslashes (Windows paths) escaped, everything outside ASCII as \uXXXX
# (Ant reads property files as ISO-8859-1), a leading space kept.
function ConvertTo-PropertiesValue {
    param([Parameter(Mandatory)] [AllowEmptyString()] [string] $Value)
    $out = New-Object System.Text.StringBuilder
    foreach ($c in $Value.ToCharArray()) {
        $code = [int]$c
        if ($c -eq '\') {
            [void]$out.Append('\\')
        } elseif ($code -lt 0x20 -or $code -gt 0x7e) {
            [void]$out.Append(('\u{0:x4}' -f $code))
        } else {
            [void]$out.Append($c)
        }
    }
    $text = $out.ToString()
    if ($text.StartsWith(' ')) {
        $text = '\' + $text
    }
    return $text
}

# Reads a password without echoing it, as plain text for the one place that needs it.
function Read-Password {
    param([Parameter(Mandatory)] [string] $Prompt)
    $secure = Read-Host -Prompt $Prompt -AsSecureString
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        return [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}
