& {
    $ErrorActionPreference = 'Stop'
    if (Test-Path Variable:PSNativeCommandUseErrorActionPreference) { $PSNativeCommandUseErrorActionPreference = $false }
    $passed = 0
    $failed = 0
    function Check([string]$Name, [bool]$Condition) {
        if ($Condition) { Write-Host "[PASS] $Name" -ForegroundColor Green }
        else { Write-Host "[FAIL] $Name" -ForegroundColor Red }
        return [int]$Condition
    }
    function Native([string[]]$Arguments) {
        $result = & docker @Arguments
        if ($LASTEXITCODE -ne 0) { throw "Docker inspection or syntax check failed" }
        return $result
    }
    function PermanentState {
        $raw = Native @('inspect','--type','container','dbops-wso2-postgres')
        $items = @(($raw -join "`n") | ConvertFrom-Json)
        if ($items.Count -ne 1) { throw 'Unexpected container inventory' }
        $c = $items[0]
        $pg = @($c.Config.Env | Where-Object { $_.StartsWith('PGDATA=', [StringComparison]::Ordinal) })
        if ($pg.Count -ne 1) { throw 'PGDATA missing or ambiguous' }
        $dir = $pg[0].Substring(7)
        if ($dir -notmatch '^/[^\r\n]+$') { throw 'Invalid PGDATA' }
        $marker = $dir.TrimEnd('/') + '/.wso2-initialized'
        $mounts = @($c.Mounts | Where-Object { $_.Type -eq 'volume' -and $_.Destination -eq '/var/lib/postgresql/data' })
        if ($mounts.Count -ne 1 -or -not $mounts[0].Name) { throw 'Unexpected permanent volume' }
        $null = Native @('exec',$c.Id,'test','-f',$marker)
        $null = Native @('exec',$c.Id,'test','!','-L',$marker)
        $hex = ((Native @('exec',$c.Id,'od','-An','-v','-tx1','--',$marker)) -join '') -replace '\s',''
        if ($hex -cne '57534f325f49535f372e332e300a') { throw 'Unexpected permanent marker' }
        if (-not $c.State.Running -or $c.State.Health.Status -ne 'healthy') { throw 'Permanent container not healthy' }
        [pscustomobject]@{ Id=$c.Id; Started=$c.State.StartedAt; Restarts=$c.RestartCount; Volume=$mounts[0].Name; Health=$c.State.Health.Status; Marker=$hex }
    }
    $root = (git rev-parse --show-toplevel) -join ''
    if ($LASTEXITCODE -ne 0) { throw 'Git root unavailable' }
    $root = [IO.Path]::GetFullPath($root)
    if ($root -ine 'D:\demo\assurance-database-operations') { throw 'Unexpected root' }
    $branch = (git branch --show-current) -join ''
    if ($LASTEXITCODE -ne 0 -or $branch -cne 'feature/project-level-authorization') { throw 'Unexpected branch' }
    $base = Join-Path $root 'docker/wso2/database'
    $file = Join-Path $base 'tests/verify-runtime-permissions.sh'
    $security = Join-Path $base 'tests/verify-database-security.sh'
    $agent = Join-Path $base 'schemas/agent.sql'
    $before = PermanentState
    $hash = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
    $s = [IO.File]::ReadAllText($file)
    $bytes = [IO.File]::ReadAllBytes($file)
    $checks = [ordered]@{
        'Nonempty source' = ($bytes.Length -gt 0)
        'No BOM' = (-not ($bytes.Length -ge 3 -and $bytes[0] -eq 239 -and $bytes[1] -eq 187 -and $bytes[2] -eq 191))
        'LF only' = (-not $s.Contains("`r"))
        'POSIX shebang' = $s.StartsWith("#!/bin/sh`n")
        'Expected runtime total' = ($s -match '(?m)^EXPECTED_TOTAL=93$')
        'Three database invocations' = ([regex]::Matches($s,'(?m)^    verify_database (IDENTITY|SHARED|AGENT) ').Count -eq 3)
        'Disposable mode' = $s.Contains('--disposable-only')
        'Sentinel' = $s.Contains('.dbops-regression-disposable')
        'V2 marker' = $s.Contains('WSO2_IS_7.3.0_SCHEMA_V2')
        'Cluster control inspection' = $s.Contains('pg_controldata')
        'Server identity' = $s.Contains('pg_catalog.pg_control_system()')
        'Canonical directory checks' = ([regex]::Matches($s,'realpath -e --').Count -eq 2)
        'Guard before database invocation' = ($s.IndexOf('verify_disposable_guard "$@"') -lt $s.IndexOf('verify_database IDENTITY'))
        'Read-only default' = $s.Contains('default_transaction_read_only=on')
        'Explicit read-only transaction' = $s.Contains('BEGIN READ ONLY;')
        'Statement timeout' = $s.Contains('statement_timeout=10000')
        'Lock timeout' = $s.Contains('lock_timeout=3000')
        'Global ACL fallback' = ([regex]::Matches($s,'acldefault\(').Count -eq 3)
        'ACL expansion' = ([regex]::Matches($s,'aclexplode\(').Count -eq 6)
        'Security source preserved' = ((Get-FileHash -LiteralPath $security -Algorithm SHA256).Hash -ceq 'A26E5BF08AD1000FFAFC9D14D8D2BD7C8280517CF42F368923B1B104F628B26A')
        'Agent vendor source preserved' = ((Get-FileHash -LiteralPath $agent -Algorithm SHA256).Hash -ceq '23C3394E6168871A5528E15AC3ABC122873BB7A62D48A5AAABE393547009EAB1')
    }
    foreach ($key in $checks.Keys) { $passed += Check $key $checks[$key] }
    for ($i=1; $i -le 39; $i++) {
        $id = 'B{0:00}' -f $i
        $prefix = if ($i -le 27) { '\$label ' } else { '' }
        $pattern = '(?m)^\s+(?:assert_sql|pass) "' + $prefix + $id + ' '
        $passed += Check "Unique assertion $id" ([regex]::Matches($s,$pattern).Count -eq 1)
    }
    $image = 'docker.io/library/postgres@sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7'
    $null = Native @('run','--rm','--pull','never','--platform','linux/amd64','--network','none','--read-only','--cap-drop','ALL','--security-opt','no-new-privileges:true','--memory','128m','--cpus','0.5','--pids-limit','32','--user','65534:65534','--mount',"type=bind,source=$file,target=/tmp/validate.sh,readonly",'--entrypoint','/bin/sh',$image,'-n','/tmp/validate.sh')
    $passed += Check 'POSIX shell syntax' $true
    $passed += Check 'Runtime source unchanged' ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ceq $hash)
    $after = PermanentState
    foreach ($key in @('Id','Started','Restarts','Volume','Health','Marker')) { $passed += Check "Permanent $key unchanged" ($before.$key -ceq $after.$key) }
    $expected = 68
    $registered = $checks.Count + 39 + 1 + 1 + 6
    $failed = $registered - $passed
    Write-Host "`n========== VALIDATION SUMMARY =========="
    Write-Host "Expected static checks : $expected"
    Write-Host "Registered checks      : $registered"
    Write-Host "Passed checks          : $passed"
    Write-Host "Failed checks          : $failed"
    Write-Host 'Runtime assertions     : 93 (planned)'
    Write-Host 'SQL executed           : No (by validation)'
    Write-Host 'Migration executed     : No'
    Write-Host "Permanent health       : $($after.Health)"
    Write-Host "Marker hex             : $($after.Marker)"
    if ($registered -ne $expected -or $failed -ne 0) { throw 'Static validation failed' }
    Write-Host '[OK] Runtime permission static validation completed' -ForegroundColor Green
}
