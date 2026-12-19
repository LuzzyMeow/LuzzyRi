param(
    [string]$ManifestPath = (Join-Path $PSScriptRoot '../app/src/main/assets/craft/manifest.json'),
    [string]$RootManifestPath = (Join-Path $PSScriptRoot '../../craft/manifest.json'),
    [string]$DownloadDir = 'D:\.Luzzy\Temp\craft-manifest',
    [switch]$CheckOnly
)

$ErrorActionPreference = 'Stop'
$manifestPath = (Resolve-Path $ManifestPath).Path
$manifest = Get-Content -Raw -LiteralPath $manifestPath | ConvertFrom-Json
$backup = Join-Path $DownloadDir ('manifest-before-' + [Guid]::NewGuid().ToString('N') + '.json')
New-Item -ItemType Directory -Force -Path $DownloadDir | Out-Null
Copy-Item -LiteralPath $manifestPath -Destination $backup

$headers = @{
    'Accept' = 'application/vnd.github+json'
    'User-Agent' = 'LuzzyRi-Craft-Manifest-Updater'
}

$abiPatterns = @{
    'arm64-v8a' = '*linux-aarch64.tar.gz'
    'x86_64'    = '*linux-x86_64.tar.gz'
}

foreach ($app in $manifest.apps) {
    $releases = Invoke-RestMethod -Headers $headers -Uri "https://api.github.com/repos/storytold/$($app.id)/releases?per_page=20"
    $release = $releases | Where-Object { -not $_.draft -and -not $_.prerelease } | Select-Object -First 1
    if ($null -eq $release) {
        throw "$($app.id) 没有稳定的正式 release"
    }
    $oldVersion = $app.version
    $version = $release.tag_name -replace '^v', ''
    $updatedAbis = @()
    foreach ($abi in @($app.assets.PSObject.Properties.Name)) {
        $pattern = $abiPatterns[$abi]
        if ($null -eq $pattern) { continue }
        $asset = $release.assets | Where-Object { $_.name -like $pattern } | Select-Object -First 1
        if ($null -eq $asset) {
            throw "$($app.id) $($release.tag_name) 没有 $abi 对应的 $pattern 资产"
        }

        $sha256 = $null
        if ($asset.digest -match '^sha256:([0-9a-fA-F]{64})$') {
            $sha256 = $Matches[1].ToLowerInvariant()
        } else {
            $archive = Join-Path $DownloadDir $asset.name
            Invoke-WebRequest -Headers $headers -Uri $asset.browser_download_url -OutFile $archive
            $sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $archive).Hash.ToLowerInvariant()
            Remove-Item -LiteralPath $archive -Force
        }

        $assetNode = $app.assets.PSObject.Properties[$abi].Value
        $assetNode.url = $asset.browser_download_url
        $assetNode.sha256 = $sha256
        $assetNode.size = [long]$asset.size
        $updatedAbis += "$abi $([math]::Round($asset.size / 1MB, 1)) MB"
    }

    $app.version = $version
    Write-Host "$($app.id): $oldVersion -> $version ($($updatedAbis -join ', '))"
}

$manifest.generatedAt = (Get-Date).ToString('yyyy-MM-dd')
$json = $manifest | ConvertTo-Json -Depth 20
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$candidate = Join-Path $DownloadDir 'manifest-candidate.json'
[System.IO.File]::WriteAllText($candidate, $json + [Environment]::NewLine, $utf8NoBom)
$rootManifestPath = [System.IO.Path]::GetFullPath($RootManifestPath)
if (-not $CheckOnly) {
    [System.IO.File]::WriteAllText($manifestPath, $json + [Environment]::NewLine, $utf8NoBom)
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $rootManifestPath) | Out-Null
    [System.IO.File]::WriteAllText($rootManifestPath, $json + [Environment]::NewLine, $utf8NoBom)
}

Write-Host ''
Write-Host 'Manifest diff:'
$diffOutput = & git diff --no-index -- $backup $candidate 2>&1
$diffOutput | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -gt 1) { throw "git diff failed: $LASTEXITCODE" }
if (Test-Path -LiteralPath $rootManifestPath) {
    $rootDiff = & git diff --no-index -- $rootManifestPath $candidate 2>&1
    $rootDiff | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -gt 1) { throw "git diff failed: $LASTEXITCODE" }
}
Write-Host ''
Write-Host "Backup: $backup"
Write-Host "Repository manifest: $rootManifestPath"
if ($CheckOnly) {
    Write-Host 'CheckOnly: manifests were not modified.'
} else {
    Write-Host 'Manifests updated. Review the diff before committing.'
}
