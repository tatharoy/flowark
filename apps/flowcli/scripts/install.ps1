# Installs flowcli, the Flowark setup tool, for the current user. No Go and no administrator rights needed.
# Works in Windows PowerShell 5.1 and in PowerShell 7.
#
#   irm https://github.com/tatharoy/flowark/releases/latest/download/install.ps1 | iex
#   .\install.ps1
#
# What it does: finds your processor, downloads the matching flowcli release file and SHA256SUMS from the Flowark
# GitHub releases, checks the checksum, puts flowcli.exe in %LOCALAPPDATA%\flowcli\bin and adds that folder to
# your user PATH if it is missing.
#
# Settings, all optional and all read from your own environment:
#   FLOWCLI_VERSION      a version such as 1.0.0 (or v1.0.0); default: the latest stable release
#   FLOWCLI_INSTALL_DIR  where to put flowcli.exe; default: %LOCALAPPDATA%\flowcli\bin
#   FLOWCLI_REPO         GitHub owner/name; default: tatharoy/flowark
#   FLOWCLI_BASE_URL     a folder (a mirror) that holds the release files and SHA256SUMS; needs FLOWCLI_VERSION
#   FLOWCLI_NO_MODIFY_PATH  set to 1 to leave your PATH alone
#   GITHUB_TOKEN / GH_TOKEN
#                        only while the repository or its releases are private: a token you created yourself that
#                        can read the repository. It is used for the downloads of this run and is never asked for,
#                        printed or stored.

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # the progress bar makes downloads very slow in Windows PowerShell 5.1
try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch { }

function Fail([string]$Message) {
    [Console]::Error.WriteLine("flowcli install: $Message")
    throw "flowcli install failed"
}

# A download answered 404: say what is needed.
function NotFound([string]$Url, [bool]$HasToken, [string]$Repo) {
    $lines = @("flowcli install: GitHub answered 404 (not found) for $Url", '')
    if (-not $HasToken) {
        $lines += 'This usually means the Flowark repository or its releases are not public. To install flowcli you need ONE of:'
        $lines += '  - a public release of Flowark (ask whoever publishes Flowark to make the releases public), or'
        $lines += '  - a GitHub token that you create yourself and that can read the repository, set in your own environment:'
        $lines += '        $env:GITHUB_TOKEN = "<your token>"'
        $lines += '        .\install.ps1'
        $lines += '    This script only reads GITHUB_TOKEN (or GH_TOKEN) from your environment for this run. It never asks for a'
        $lines += '    token and never stores one.'
        $lines += 'If the repository is public, there may be no stable release yet: set $env:FLOWCLI_VERSION to a pre-release,'
        $lines += 'for example "1.0.1-main.42", or check the spelling of FLOWCLI_REPO.'
    } else {
        $lines += 'A token was found in your environment, but GitHub still says "not found". The token may not be allowed to read'
        $lines += "$Repo (private repositories answer 404 instead of 403), may have expired, or that release does not exist."
    }
    [Console]::Error.WriteLine(($lines -join [Environment]::NewLine))
    throw "flowcli install failed"
}

# Returns the HTTP status of a failed web request, or 0.
function StatusOf($ErrorRecord) {
    $r = $ErrorRecord.Exception.Response
    if ($null -ne $r) { return [int]$r.StatusCode }
    return 0
}

$repo = if ($env:FLOWCLI_REPO) { $env:FLOWCLI_REPO } else { 'tatharoy/flowark' }
$token = if ($env:GITHUB_TOKEN) { $env:GITHUB_TOKEN } elseif ($env:GH_TOKEN) { $env:GH_TOKEN } else { '' }
$hasToken = $token -ne ''
$baseUrl = $env:FLOWCLI_BASE_URL
$version = if ($env:FLOWCLI_VERSION) { $env:FLOWCLI_VERSION.TrimStart('v') } else { '' }
$installDir = if ($env:FLOWCLI_INSTALL_DIR) { $env:FLOWCLI_INSTALL_DIR } else { Join-Path $env:LOCALAPPDATA 'flowcli\bin' }
$api = "https://api.github.com/repos/$repo"

# Processor, in the names the release files use.
$arch = $env:PROCESSOR_ARCHITECTURE
if ($env:PROCESSOR_ARCHITEW6432) { $arch = $env:PROCESSOR_ARCHITEW6432 }   # 32-bit PowerShell on a 64-bit Windows
switch ($arch) {
    'AMD64' { $goarch = 'amd64' }
    'ARM64' { $goarch = 'arm64' }
    default { Fail "this processor ($arch) is not supported. flowcli is built for amd64 and arm64." }
}

$work = Join-Path ([IO.Path]::GetTempPath()) ('flowcli-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null

try {
    # Plain download. With a token, the API asset URL answers a redirect to the real file; the redirect is followed
    # by hand WITHOUT the token so it is never sent to another host.
    function Download([string]$Url, [string]$OutFile, [bool]$Asset) {
        try {
            if ($Asset -and $hasToken) {
                $req = [Net.HttpWebRequest]::Create($Url)
                $req.AllowAutoRedirect = $false
                $req.UserAgent = 'flowcli-installer'
                $req.Accept = 'application/octet-stream'
                $req.Headers.Add('Authorization', "Bearer $token")
                $resp = $req.GetResponse()
                try {
                    $code = [int]$resp.StatusCode
                    if ($code -ge 300 -and $code -lt 400) {
                        $Url = $resp.Headers['Location']
                    } else {
                        $in = $resp.GetResponseStream()
                        $out = [IO.File]::Create($OutFile)
                        try { $in.CopyTo($out) } finally { $out.Dispose(); $in.Dispose() }
                        return
                    }
                } finally { $resp.Close() }
                Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $OutFile | Out-Null
            } else {
                $headers = @{ 'User-Agent' = 'flowcli-installer' }
                if ($hasToken) { $headers['Authorization'] = "Bearer $token"; $headers['Accept'] = 'application/vnd.github+json' }
                Invoke-WebRequest -UseBasicParsing -Uri $Url -Headers $headers -OutFile $OutFile | Out-Null
            }
        } catch {
            $status = StatusOf $_
            if ($status -eq 404) { NotFound $Url $hasToken $repo }
            Fail "downloading $Url failed ($($_.Exception.Message))."
        }
    }

    # Which version, and where the files are.
    $release = $null
    if ($baseUrl) {
        if (-not $version) { Fail 'FLOWCLI_BASE_URL needs FLOWCLI_VERSION.' }
    } elseif ($hasToken) {
        $endpoint = if ($version) { "$api/releases/tags/v$version" } else { "$api/releases/latest" }
        $json = Join-Path $work 'release.json'
        Download $endpoint $json $false
        $release = Get-Content -Raw -Path $json | ConvertFrom-Json
        if (-not $version) { $version = ([string]$release.tag_name).TrimStart('v') }
        if (-not $version) { Fail 'the latest release has no tag.' }
    } elseif (-not $version) {
        $latest = "https://github.com/$repo/releases/latest"
        try {
            $req = [Net.HttpWebRequest]::Create($latest)
            $req.AllowAutoRedirect = $false
            $req.UserAgent = 'flowcli-installer'
            $resp = $req.GetResponse()
            $location = $resp.Headers['Location']
            $resp.Close()
        } catch {
            if ((StatusOf $_) -eq 404) { NotFound $latest $false $repo }
            Fail "could not read $latest ($($_.Exception.Message))."
        }
        if (-not $location -or $location -notmatch '/releases/tag/([^/?#]+)$') { NotFound $latest $false $repo }
        $version = $Matches[1].TrimStart('v')
    }

    $asset = "flowcli_${version}_windows_${goarch}.zip"
    Write-Host "Installing flowcli $version for windows/$goarch"

    function GetAsset([string]$Name, [string]$OutFile) {
        if ($baseUrl) {
            Download ($baseUrl.TrimEnd('/') + '/' + $Name) $OutFile $false
        } elseif ($hasToken) {
            $entry = @($release.assets | Where-Object { $_.name -eq $Name })
            if ($entry.Count -eq 0) { Fail "release v$version has no file named $Name. Is there a flowcli build for windows/$goarch in it?" }
            Download ([string]$entry[0].url) $OutFile $true
        } else {
            Download "https://github.com/$repo/releases/download/v$version/$Name" $OutFile $false
        }
    }

    $zip = Join-Path $work $asset
    $sums = Join-Path $work 'SHA256SUMS'
    GetAsset $asset $zip
    GetAsset 'SHA256SUMS' $sums

    # Check the checksum: the SHA256SUMS line for exactly this file name.
    $expected = $null
    foreach ($line in (Get-Content -Path $sums)) {
        $parts = $line.Trim() -split '\s+', 2
        if ($parts.Count -eq 2 -and ($parts[1] -eq $asset -or $parts[1] -eq "*$asset")) { $expected = $parts[0]; break }
    }
    if (-not $expected) { Fail "SHA256SUMS has no entry for $asset. Nothing was installed." }
    $actual = (Get-FileHash -Algorithm SHA256 -Path $zip).Hash
    if ($actual.ToLowerInvariant() -ne $expected.ToLowerInvariant()) {
        Fail "checksum mismatch for $asset (expected $expected, got $actual). The download was NOT installed."
    }
    Write-Host 'Checksum OK'

    # Install. A running flowcli.exe cannot be overwritten, so say so instead of failing halfway.
    $unpack = Join-Path $work 'x'
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($zip, $unpack)
    $exe = Join-Path $unpack 'flowcli.exe'
    if (-not (Test-Path $exe)) { Fail "$asset does not contain flowcli.exe." }
    New-Item -ItemType Directory -Force -Path $installDir | Out-Null
    try {
        Copy-Item -Force -Path $exe -Destination (Join-Path $installDir 'flowcli.exe')
    } catch {
        Fail "could not write $installDir\flowcli.exe. If flowcli is running, close it and run this again."
    }
    Write-Host "Installed $installDir\flowcli.exe"

    # PATH: the user's own PATH (no administrator rights), kept unexpanded as Windows stores it.
    $newShell = $false
    if ($env:FLOWCLI_NO_MODIFY_PATH -eq '1') {
        Write-Host "Not changing your PATH (FLOWCLI_NO_MODIFY_PATH=1). Add $installDir to it yourself."
    } else {
    $envKey = Get-Item -Path 'HKCU:\Environment'
    $userPath = [string]$envKey.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    $entries = @($userPath -split ';' | Where-Object { $_ -ne '' })
    $normalized = $installDir.TrimEnd('\')
    $present = $false
    foreach ($e in $entries) {
        if ([Environment]::ExpandEnvironmentVariables($e).TrimEnd('\') -ieq $normalized) { $present = $true }
    }
    if (-not $present) {
        $newValue = (($entries + $installDir) -join ';')
        Set-ItemProperty -Path 'HKCU:\Environment' -Name 'Path' -Value $newValue -Type ExpandString
        Write-Host "Added $installDir to your PATH"
        $newShell = $true
    }
    # This window too.
    if (($env:Path -split ';' | ForEach-Object { $_.TrimEnd('\') }) -inotcontains $normalized) { $env:Path = "$env:Path;$installDir" }
    }

    Write-Host ''
    Write-Host 'Done. Next:'
    if ($newShell) { Write-Host '  (Windows apps started before now need a restart to see the new PATH; this window already has it.)' }
    Write-Host '  flowcli setup      # guided setup of Flowark'
    Write-Host '  flowcli doctor     # what is installed and what is missing'
} finally {
    Remove-Item -Recurse -Force -Path $work -ErrorAction SilentlyContinue
}
