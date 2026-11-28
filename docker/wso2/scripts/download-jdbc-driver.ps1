
$ErrorActionPreference = "Stop"

# Artifact configuration
$version = "42.7.15"
$fingerprint = "86C0144909739E0EE3D1B545305F296EAC47556B"

$wso2Directory = Split-Path $PSScriptRoot -Parent
$driverDirectory = Join-Path $wso2Directory "drivers"
$keyDirectory = Join-Path $wso2Directory "keys"

$fileName = "postgresql-$version.jar"

$baseUrl = "https://repo.maven.apache.org/maven2/org/postgresql/postgresql/$version"
$publicKeyUrl = "https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x$fingerprint"

function Download-Artifact {
    param(
        [Parameter(Mandatory)]
        [string]$Name,

        [Parameter(Mandatory)]
        [string]$Url,

        [Parameter(Mandatory)]
        [string]$Destination
    )

    if (Test-Path -LiteralPath $Destination -PathType Leaf) {
        Write-Host "[SKIP] $Name already exists" `
            -ForegroundColor Yellow

        return
    }

    $temporaryFile = "$Destination.download"

    try {
        Write-Host "[INFO] Downloading $Name" `
            -ForegroundColor Cyan

        Invoke-WebRequest `
            -Uri $Url `
            -OutFile $temporaryFile `
            -UseBasicParsing `
            -TimeoutSec 120

        if ((Get-Item -LiteralPath $temporaryFile).Length -eq 0) {
            throw "Downloaded artifact is empty: $Name"
        }

        Move-Item `
            -LiteralPath $temporaryFile `
            -Destination $Destination

        Write-Host "[OK] $Name downloaded" `
            -ForegroundColor Green
    }
    finally {
        if (Test-Path -LiteralPath $temporaryFile) {
            Remove-Item -LiteralPath $temporaryFile -Force
        }
    }
}

# Prepare directories
New-Item -ItemType Directory -Path $driverDirectory -Force | Out-Null
New-Item -ItemType Directory -Path $keyDirectory -Force | Out-Null

# Download JDBC driver
Download-Artifact `
    -Name "PostgreSQL JDBC $version" `
    -Url "$baseUrl/$fileName" `
    -Destination (Join-Path $driverDirectory $fileName)

# Download PGP signature
Download-Artifact `
    -Name "PGP signature" `
    -Url "$baseUrl/$fileName.asc" `
    -Destination (Join-Path $driverDirectory "$fileName.asc")

# Download publisher public key
Download-Artifact `
    -Name "Publisher public key" `
    -Url $publicKeyUrl `
    -Destination (Join-Path $keyDirectory "pgjdbc-release-key.asc")

# Display artifact summary
Write-Host "`n========== ARTIFACT SUMMARY ==========" `
    -ForegroundColor Cyan

Get-ChildItem $driverDirectory, $keyDirectory -File |
        Select-Object Name, Length |
        Format-Table -AutoSize

Write-Host "[OK] Artifact preparation completed" `
    -ForegroundColor Green

Write-Host "[WARN] Artifacts require security verification" `
    -ForegroundColor Yellow
