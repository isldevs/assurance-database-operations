param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("dev", "uat", "stage")]
    [string]$DeploymentProfile,

    [switch]$ValidateOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $projectRoot ".env"
$gradleWrapper = Join-Path $projectRoot "gradlew.bat"

$DeploymentProfile = $DeploymentProfile.ToLowerInvariant()

function Read-EnvironmentFile {

    param(
        [Parameter(Mandatory = $true)]
        [string]$Path
    )

    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "Environment file not found."
    }

    $values = @{}
    $lineNumber = 0

    foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {

        $lineNumber++
        $line = $line.Trim()

        if ([string]::IsNullOrWhiteSpace($line) -or
            $line.StartsWith("#")) {
            continue
        }

        if ($line -notmatch '^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
            throw "Invalid environment entry at line $lineNumber."
        }

        $name = $Matches[1]
        $value = $Matches[2].Trim()

        if ($values.ContainsKey($name)) {
            throw "Duplicate environment variable: $name"
        }

        if ($value.StartsWith('"') -or $value.StartsWith("'")) {

            $quote = $value.Substring(0, 1)

            if ($value.Length -lt 2 -or
                -not $value.EndsWith($quote)) {
                throw "Invalid quoted value for $name."
            }

            $value = $value.Substring(1, $value.Length - 2)

            if ($value.Contains($quote)) {
                throw "Unsupported embedded quote for $name."
            }

        } elseif ($value -match '\s+#') {

            throw "Unsupported inline comment for $name."
        }

        if ($name -eq "WSO2_CA_CERTIFICATE") {

            $userHome = [System.Environment]::GetEnvironmentVariable(
                    "USERPROFILE",
                    "Process"
            )

            if ([string]::IsNullOrWhiteSpace($userHome)) {
                throw "USERPROFILE environment variable is unavailable."
            }

            $normalizedUserHome = $userHome.Replace('\', '/')

            $value = $value.Replace(
                    '${USERPROFILE}',
                    $normalizedUserHome
            )
        }

        if ($value -match '\$\{|\$\(') {
            throw "Unsupported interpolation for $name."
        }

        $values[$name] = $value
    }

    return $values
}

function Get-RequiredVariables {

    param(
        [Parameter(Mandatory = $true)]
        [string]$Root,

        [Parameter(Mandatory = $true)]
        [string]$ActiveProfile
    )

    $configFiles = @(
        (Join-Path $Root "src\main\resources\application.yaml"),
        (Join-Path $Root "src\main\resources\application-$ActiveProfile.yml")
    )

    $variables = foreach ($file in $configFiles) {

        if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
            throw "Required configuration file not found: $file"
        }

        $content = Get-Content -LiteralPath $file -Raw

        $placeholders = [regex]::Matches(
            $content,
            '\$\{([A-Z][A-Z0-9_]*)\}'
        )

        foreach ($placeholder in $placeholders) {
            $placeholder.Groups[1].Value
        }
    }

    return @($variables | Sort-Object -Unique)
}

$environmentValues = Read-EnvironmentFile -Path $envFile

$requiredVariables = @(
    Get-RequiredVariables `
        -Root $projectRoot `
        -ActiveProfile $DeploymentProfile
)

$missingVariables = @(
    foreach ($name in $requiredVariables) {

        if (-not $environmentValues.ContainsKey($name) -or
            [string]::IsNullOrWhiteSpace($environmentValues[$name])) {

            $name
        }
    }
)

Write-Host "`n===== DBOPS LOCAL STARTUP =====" -ForegroundColor Cyan
Write-Host "Profile            : $($DeploymentProfile.ToUpperInvariant())"
Write-Host "Required variables : $($requiredVariables.Count)"
Write-Host "Missing variables  : $($missingVariables.Count)"

if ($missingVariables.Count -gt 0) {

    foreach ($name in $missingVariables) {
        Write-Host "[MISSING] $name" -ForegroundColor Red
    }

    throw "Required environment configuration is incomplete."
}

Write-Host "[OK] Required environment values are available." -ForegroundColor Green

if ($ValidateOnly) {

    Write-Host "[OK] Validation completed. Application not started." -ForegroundColor Green
    return
}

if (-not (Test-Path -LiteralPath $gradleWrapper -PathType Leaf)) {
    throw "Gradle wrapper not found."
}

$previousEnvironment = @{}

$managedVariables = @(
    $requiredVariables
    "SPRING_PROFILES_ACTIVE"
) | Sort-Object -Unique

Push-Location $projectRoot

try {

    foreach ($name in $managedVariables) {

        $previousEnvironment[$name] =
            [System.Environment]::GetEnvironmentVariable(
                $name,
                "Process"
            )
    }

    foreach ($name in $requiredVariables) {

        [System.Environment]::SetEnvironmentVariable(
            $name,
            $environmentValues[$name],
            "Process"
        )
    }

    [System.Environment]::SetEnvironmentVariable(
        "SPRING_PROFILES_ACTIVE",
        $DeploymentProfile,
        "Process"
    )

    Write-Host "[OK] Required process environment loaded." -ForegroundColor Green
    Write-Host "[STARTING] Spring Boot application..." -ForegroundColor Cyan

    & $gradleWrapper bootRun --no-daemon

    if ($LASTEXITCODE -ne 0) {
        throw "Application execution failed with exit code $LASTEXITCODE."
    }

} finally {

    foreach ($name in $previousEnvironment.Keys) {

        [System.Environment]::SetEnvironmentVariable(
            $name,
            $previousEnvironment[$name],
            "Process"
        )
    }

    Pop-Location

    Write-Host "[OK] Previous process environment restored." -ForegroundColor Green
}
