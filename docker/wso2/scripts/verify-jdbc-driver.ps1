$ErrorActionPreference = "Stop"

Set-StrictMode -Version Latest

$version = "42.7.15"
$imageName = "dbops-gpg:1.0.0"

$wso2Directory = Split-Path $PSScriptRoot -Parent
$driverDirectory = Join-Path $wso2Directory "drivers"
$keyDirectory = Join-Path $wso2Directory "keys"

$fileName = "postgresql-$version.jar"
$driverPath = Join-Path $driverDirectory $fileName
$signaturePath = "$driverPath.asc"
$checksumPath = "$driverPath.sha256"
$publicKeyPath = Join-Path $keyDirectory "pgjdbc-release-key.asc"

# Validate required artifacts

foreach ($artifact in @($driverPath, $signaturePath, $publicKeyPath)) {
    if (-not (Test-Path -LiteralPath $artifact -PathType Leaf)) {
        throw "Artifact not found: $artifact"
    }

    if ((Get-Item -LiteralPath $artifact).Length -eq 0) {
        throw "Artifact is empty: $artifact"
    }

    Write-Host "[OK] Artifact found: $(Split-Path $artifact -Leaf)" `
        -ForegroundColor Green
}

# Resolve Docker image

$imageId = docker image inspect --format '{{.Id}}' $imageName

if ($LASTEXITCODE -ne 0 -or -not $imageId) {
    throw "Docker verification image not found: $imageName"
}

Write-Host "[OK] Docker verification image available" `
    -ForegroundColor Green

# Prepare read-only mounts

$driverMount = "type=bind,source=$driverDirectory,target=/artifacts/drivers,readonly"
$keyMount = "type=bind,source=$keyDirectory,target=/artifacts/keys,readonly"

$initialHash = (
Get-FileHash -LiteralPath $driverPath -Algorithm SHA256
).Hash.ToLowerInvariant()

# Execute Docker-based verification

Write-Host "[INFO] Starting isolated Docker verification" `
    -ForegroundColor Cyan

$dockerArguments = @(
    "run",
    "--rm",
    "--pull", "never",
    "--network", "none",
    "--cap-drop", "ALL",
    "--security-opt", "no-new-privileges",
    "--memory", "256m",
    "--cpus", "1.0",
    "--pids-limit", "64",
    "--mount", $driverMount,
    "--mount", $keyMount,
    "--entrypoint", "/bin/sh",
    $imageId,
    "/usr/local/bin/verify-jdbc"
)

$verificationOutput = & docker @dockerArguments

if ($LASTEXITCODE -ne 0) {
    throw "Docker-based JDBC verification failed"
}

# Extract verified SHA-256

$hashRecords = @(
$verificationOutput |
        Where-Object {
            $_ -cmatch '^VERIFIED_SHA256=[a-f0-9]{64}$'
        }
)

if ($hashRecords.Count -ne 1) {
    throw "Expected exactly one verified SHA-256 result"
}

$verifiedHash = $hashRecords[0].Substring(
        "VERIFIED_SHA256=".Length
)

# Cross-check host checksum

$actualHash = (
Get-FileHash -LiteralPath $driverPath -Algorithm SHA256
).Hash.ToLowerInvariant()

if ($initialHash -cne $actualHash) {
    throw "JDBC driver changed during verification"
}

if ($verifiedHash -cne $actualHash) {
    throw "Container and host checksum mismatch"
}

# Generate or validate pinned checksum

$expectedChecksum = "$verifiedHash  $fileName"

if (Test-Path -LiteralPath $checksumPath) {
    $existingChecksum = (
    Get-Content -LiteralPath $checksumPath -Raw
    ).Trim()

    if ($existingChecksum -ne $expectedChecksum) {
        throw "Pinned SHA-256 checksum mismatch"
    }

    Write-Host "[OK] Existing SHA-256 checksum verified" `
        -ForegroundColor Green
}
else {
    [System.IO.File]::WriteAllText(
            $checksumPath,
            "$expectedChecksum`n",
            [System.Text.Encoding]::ASCII
    )

    Write-Host "[OK] SHA-256 checksum generated" `
        -ForegroundColor Green
}

# Verification summary

Write-Host ""
Write-Host "========== VERIFICATION SUMMARY ==========" `
    -ForegroundColor Cyan

Write-Host "[OK] Driver: $fileName" -ForegroundColor Green
Write-Host "[OK] Verification engine: Docker GnuPG" -ForegroundColor Green
Write-Host "[OK] Publisher fingerprint: VALID" -ForegroundColor Green
Write-Host "[OK] PGP signature: VALID" -ForegroundColor Green
Write-Host "[OK] SHA-256: $verifiedHash" -ForegroundColor Green
Write-Host "[OK] JDBC driver verification completed" -ForegroundColor Green
