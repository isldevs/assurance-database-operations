param([string]$Repository = 'D:\demo\assurance-database-operations', [switch]$RunIsolated)
if ($PSVersionTable.PSVersion -lt [version]'7.3') { throw 'PowerShell 7.3+ required for reliable native argument passing. Run using pwsh.' }
$PSNativeCommandArgumentPassing = 'Standard'
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
Set-Location -LiteralPath $Repository
$root = (Get-Location).Path
$base = Join-Path $root 'docker/wso2/database'
$package = $PSScriptRoot
$image = 'docker.io/library/postgres@sha256:e711be2c7ff64c9eb8883fc87571621be6caa2f943d825a49e5d20ac5b0221d7'
$historical = '148ce5c22d4b33d6eaee10fff0c6da1bad0f4c70'
$run = [guid]::NewGuid().ToString('N')
$prefix = "dbops-wso2-test-$run"
$network = "$prefix-network"
$work = Join-Path ([IO.Path]::GetTempPath()) $prefix
$utf8 = [Text.UTF8Encoding]::new($false)
function Require([bool]$Condition,[string]$Message) { if (-not $Condition) { throw $Message } }
function Native([string]$Program,[string[]]$Arguments) {
    $output = & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed (exit $LASTEXITCODE): $($Arguments[0])" }
    return $output
}
function D([string[]]$Arguments) { Native 'docker' $Arguments }
function Hash([string]$Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash }
function Pin([string]$Path,[string]$Expected) { Require ((Hash $Path) -eq $Expected) "Hash mismatch: $Path" }
Require ((Native 'git' @('branch','--show-current')) -ceq 'feature/project-level-authorization') 'Unexpected branch'
Require ((Native 'git' @('rev-parse','HEAD')) -ceq $historical) 'Unexpected HEAD; review historical baseline before proceeding'
Pin (Join-Path $base 'tests/verify-runtime-permissions.sh') '2B5ED6067B32E80CFF769D35E2AF35F143FEFA5BD398DA0B93D0748588409776'
$pins = @{
 'tests/verify-database-security.sh'='A26E5BF08AD1000FFAFC9D14D8D2BD7C8280517CF42F368923B1B104F628B26A'
 'init/01-create-databases.sh'='78B8A66F1419069CE6294B36CC80566CFB1D0596D6C248CF026A270B2C347446'
 'init/02-initialize-schemas.sh'='39CCE6C25A19C9C564C24C19E07DFB31AA68FCAAE8EB84E073C74DFEA9ECFD13'
 'init/03-configure-permissions.sh'='078860FCCC0E7D7C5B962E8CEDA48F12EF5157CEE10A42D8707359D7E70A227A'
 'init/04-verify-initialization.sh'='0863F69F133A6303BAFCD5C7BB5CA7DE35B84301B06FC012C327DDA84711180E'
 'migrations/001-add-agent-database.sh'='3D1716FD5127AFC6DA74B8EA580B29B30756F48D2685E70E13E7C6EF8C917C81'
 'migrations/verify-v1-security.sh'='AA33BFE44D6C7B1560CB69E9D3828CAC3154BFED4E4EECB4B94345D8C76220CB'
 'schemas/agent.sql'='23C3394E6168871A5528E15AC3ABC122873BB7A62D48A5AAABE393547009EAB1'
 'schemas/consent.sql'='A8E96470CF7C040EBB25FC6A76E306C69DF73F583AC5ACAA9A8F78F44EEB8EC5'
 'schemas/identity.sql'='8E9C5A141AC0C3C2AEFD61D549DD6D88486ADBBFFC6E81973F4E82EA9BC5E7B2'
 'schemas/shared.sql'='C370705096E200A26904FE6F10367650C23F4D4085F541C313F313EC7D6B34CE'
 'schemas/SHA256SUMS.sha256'='D0EB19734FFEE89A510C65051D018B20C1BF86096C560894A253DB552601E255'
}
foreach ($key in $pins.Keys) { Pin (Join-Path $base $key) $pins[$key] }
$packagePins = @{
 'verify-runtime-permissions.sh'='2b5ed6067b32e80cff769d35e2af35f143fefa5bd398da0b93d0748588409776'
 'verify-agent-migration.sh'='0416973feb3555c125150431247fbcea117beb4d2129328ec76b1d4137241284'
 'verify-negative-regression.sh'='3bd15913de0a698d37f6a7603deec051362e11aaf03373169742524be85beecf'
}
foreach ($key in $packagePins.Keys) { Pin (Join-Path $package $key) $packagePins[$key] }
Native 'git' @('diff','--check') | Out-Host
Native 'git' @('diff','--cached','--check') | Out-Host
Write-Host '[PASS] Source and package hashes'
if (-not $RunIsolated) { Write-Host '[OK] Static preflight only. No Docker or SQL executed.'; return }
# Never use a remote Docker context or inherited Docker host override.
Require (-not $env:DOCKER_HOST -and -not $env:DOCKER_CONTEXT) 'Remove Docker host/context overrides first'
$context = Native 'docker' @('context','show')
Require ($context -in @('desktop-linux','default')) 'Unexpected Docker context'
D @('image','inspect',$image,'--format','{{.Id}}') | Out-Null
function Inspect([string]$Id) { $x = @( (D @('inspect','--type','container',$Id) | Out-String | ConvertFrom-Json) ); Require ($x.Count -eq 1) 'Container inspection ambiguous'; $x[0] }
function PermanentState {
    $c = Inspect 'dbops-wso2-postgres'
    Require ($c.State.Running -and $c.State.Health.Status -eq 'healthy') 'Permanent PostgreSQL not healthy'
    $pg = @($c.Config.Env | Where-Object { $_.StartsWith('PGDATA=') })
    Require ($pg.Count -eq 1) 'Permanent PGDATA ambiguous'
    $path = $pg[0].Substring(7).TrimEnd('/') + '/.wso2-initialized'
    Require ($path.StartsWith('/') -and $path -notmatch '[\r\n]') 'Unsafe PGDATA'
    D @('exec',$c.Id,'test','-f',$path) | Out-Null
    & docker exec $c.Id test -L $path | Out-Null
    Require ($LASTEXITCODE -eq 1) 'Permanent marker symlink or inspection failure'
    $hex = ((D @('exec',$c.Id,'od','-An','-v','-tx1','--',$path)) -join '') -replace '\s',''
    Require ($hex -ceq '57534f325f49535f372e332e300a') 'Permanent marker not V1'
    $vol = @($c.Mounts | Where-Object { $_.Destination -eq '/var/lib/postgresql/data' -and $_.Type -eq 'volume' })
    Require ($vol.Count -eq 1) 'Permanent volume ambiguous'
    return (@($c.Id,$c.State.StartedAt,$c.RestartCount,$vol[0].Name,$pg[0],$hex,$c.State.Health.Status) -join '|')
}
$permanent = PermanentState
$permanentId = $permanent.Split('|')[0]
$permanentVolume = $permanent.Split('|')[3]
$labels = @('--label','com.isldevs.dbops.purpose=iam-regression','--label',"com.isldevs.dbops.run-id=$run",'--label','com.isldevs.dbops.disposable=true')
function CheckLabels($Object) {
    Require ($Object.'com.isldevs.dbops.run-id' -ceq $run -and $Object.'com.isldevs.dbops.disposable' -ceq 'true' -and $Object.'com.isldevs.dbops.purpose' -ceq 'iam-regression') 'Disposable label mismatch'
}
function Guard([string]$Id,[string]$Volume) {
    $c = Inspect $Id
    Require ($c.Id -ceq $Id -and $Id -cne $permanentId -and $c.Name.StartsWith("/$prefix-")) 'Unsafe fixture identity'
    CheckLabels $c.Config.Labels
    Require (-not $c.HostConfig.Privileged -and -not $c.HostConfig.PublishAllPorts -and ($null -eq $c.HostConfig.PortBindings -or @($c.HostConfig.PortBindings.PSObject.Properties).Count -eq 0)) 'Unsafe fixture privileges/ports'
    $nets = @($c.NetworkSettings.Networks.PSObject.Properties.Name)
    Require ($nets.Count -eq 1 -and $nets[0] -ceq $network) 'Unexpected fixture network'
    $v = @($c.Mounts | Where-Object { $_.Type -eq 'volume' })
    Require ($v.Count -eq 1 -and $v[0].Name -ceq $Volume -and $Volume -cne $permanentVolume -and $v[0].Destination -ceq '/var/lib/postgresql/data') 'Unsafe fixture volume'
    foreach ($m in $c.Mounts) { if ($m.Type -eq 'bind') { Require (-not $m.RW -and $m.Destination -notmatch 'docker.sock') 'Unsafe bind mount' } }
    $vi = (D @('volume','inspect',$Volume) | Out-String | ConvertFrom-Json)
    CheckLabels $vi.Labels
    $ni = (D @('network','inspect',$network) | Out-String | ConvertFrom-Json)
    CheckLabels $ni.Labels
    Require ($ni.Internal -and $ni.Driver -eq 'bridge') 'Unsafe network'
}
function Password { $b = New-Object byte[] 32; $rng = [Security.Cryptography.RandomNumberGenerator]::Create(); try { $rng.GetBytes($b) } finally { $rng.Dispose() }; return ([BitConverter]::ToString($b).Replace('-','').ToLowerInvariant()) }
function NewEnv([string]$Path) {
    $lines = @('POSTGRES_DB=postgres','POSTGRES_USER=dbops_admin',"POSTGRES_PASSWORD=$(Password)",'POSTGRES_INITDB_ARGS=--auth-host=scram-sha-256 --auth-local=scram-sha-256')
    foreach ($kind in @('IDENTITY','SHARED','AGENT')) { $lower=$kind.ToLowerInvariant(); $lines += @("WSO2_${kind}_DB_NAME=wso2_$lower","WSO2_${kind}_DB_USERNAME=wso2_${lower}_app","WSO2_${kind}_DB_PASSWORD=$(Password)") }
    [IO.File]::WriteAllText($Path,($lines -join "`n")+"`n",$utf8)
}
function StartFixture([string]$Name,[string]$Volume,[string]$Source,[string]$EnvFile) {
    $a = @('run','-d','--pull','never','--platform','linux/amd64','--name',$Name,'--network',$network,'--restart','no','--security-opt','no-new-privileges:true','--memory','1g','--cpus','2','--shm-size','256m','--pids-limit','256','--env-file',$EnvFile) + $labels
    $a += @('--mount',"type=volume,source=$Volume,target=/var/lib/postgresql/data")
    foreach ($pair in @(@('bootstrap/00-initialize-wso2.sh','/docker-entrypoint-initdb.d/00-initialize-wso2.sh'),@('init','/opt/wso2/database/init'),@('schemas','/opt/wso2/database/schemas'))) {
        $src = Join-Path $Source $pair[0]; Require (Test-Path -LiteralPath $src) "Missing mount: $src"
        $a += @('--mount',"type=bind,source=$src,target=$($pair[1]),readonly")
    }
    $a += @('--mount',"type=bind,source=$(Join-Path $base 'migrations'),target=/opt/wso2/database/migrations,readonly",'--mount',"type=bind,source=$(Join-Path $base 'tests'),target=/existing-tests,readonly",'--mount',"type=bind,source=$package,target=/package,readonly",$image,'-c','password_encryption=scram-sha-256','-c','max_connections=50','-c','timezone=UTC')
    $id = (D $a) -join ''
    Require ($id -match '^[0-9a-f]{64}$') 'Invalid fixture ID'
    Guard $id $Volume
    return $id
}
function Ready([string]$Id,[string]$Volume,[string]$Marker) {
    for ($i=0; $i -lt 180; $i++) {
        Guard $Id $Volume
        $c=Inspect $Id; Require $c.State.Running 'Fixture exited; inspect disposable logs locally'
        # TCP only; the entrypoint temporary initialization server is socket-only.
        & docker exec $Id sh -c 'pg_isready -h 127.0.0.1 -p 5432 -q && test -f "$PGDATA/.wso2-initialized"' | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $actual=(D @('exec',$Id,'sh','-c','cat "$PGDATA/.wso2-initialized"')) -join ''
            Require ($actual -ceq $Marker) 'Unexpected fixture marker'
            return
        }
        Start-Sleep -Seconds 2
    }
    throw 'Fixture initialization timeout'
}
function Authorize([string]$Id,[string]$Volume) {
    Guard $Id $Volume
    $cluster = (D @('exec','--user','postgres',$Id,'sh','-c','LC_ALL=C pg_controldata "$PGDATA" | sed -n "s/^Database system identifier:[[:space:]]*//p"')) -join ''
    Require ($cluster -match '^[0-9]+$') 'Invalid fixture cluster identifier'
    D @('exec','--user','postgres',$Id,'sh','-c','set -eu; umask 077; test ! -L "$PGDATA/.dbops-regression-disposable"; printf "%s\n%s\n" "$1" "$2" > "$PGDATA/.dbops-regression-disposable"','sh',$run,$cluster) | Out-Null
    return $cluster
}
function ExecTest([string]$Id,[string]$Volume,[string]$Cluster,[string]$Script,[string[]]$Options) {
    Guard $Id $Volume
    D (@('exec','--user','postgres','-e',"DBOPS_REGRESSION_RUN_ID=$run",'-e',"DBOPS_REGRESSION_CLUSTER_ID=$Cluster",$Id,'/bin/sh',$Script)+$Options)
}
function Suites([string]$Id,[string]$Volume,[string]$Cluster) {
    foreach ($suite in @(@('/existing-tests/verify-database-security.sh',70),@('/package/verify-runtime-permissions.sh',93))) {
        $out = @(ExecTest $Id $Volume $Cluster $suite[0] @('--disposable-only'))
        $out | Out-Host
        Require (($out -join "`n") -match "(?m)^Passed\s*:\s*$($suite[1])\s*$") 'Unexpected suite pass count'
        Require (($out -join "`n") -match '(?m)^Failed\s*:\s*0\s*$') 'Unexpected suite failure count'
    }
}
function ExpectFailure([string]$Id,[string]$Volume,[string]$Cluster,[string]$Expected,[string]$RunId=$run) {
    Guard $Id $Volume
    $out = & docker exec --user postgres -e "DBOPS_REGRESSION_RUN_ID=$RunId" -e "DBOPS_REGRESSION_CLUSTER_ID=$Cluster" $Id /bin/sh /package/verify-runtime-permissions.sh --disposable-only 2>&1
    $code=$LASTEXITCODE; $text=$out -join "`n"
    Require ($code -ne 0 -and $text -match $Expected) "Negative regression did not detect: $Expected"
    Write-Host "[PASS] Negative scenario: $Expected"
}
New-Item -ItemType Directory -Path $work | Out-Null
$envFiles = @()
try {
    # Syntax checks execute only the pinned shell, without network or database mounts.
    foreach ($key in $packagePins.Keys) { D @('run','--rm','--pull','never','--platform','linux/amd64','--network','none','--read-only','--cap-drop','ALL','--security-opt','no-new-privileges:true','--user','65534:65534','--mount',"type=bind,source=$(Join-Path $package $key),target=/tmp/check.sh,readonly",'--entrypoint','/bin/sh',$image,'-n','/tmp/check.sh') | Out-Null }
    D (@('network','create','--internal','--driver','bridge')+$labels+@($network)) | Out-Null
    $freshVol="$prefix-fresh-data"; $migrationVol="$prefix-migration-data"
    foreach ($v in @($freshVol,$migrationVol)) { D (@('volume','create')+$labels+@($v)) | Out-Null }
    $freshEnv=Join-Path $work 'fresh.env'; $envFiles+= $freshEnv; NewEnv $freshEnv
    $migrationEnv=Join-Path $work 'migration.env'; $envFiles+= $migrationEnv; NewEnv $migrationEnv
    $fresh=StartFixture "$prefix-fresh" $freshVol $base $freshEnv
    Ready $fresh $freshVol 'WSO2_IS_7.3.0_SCHEMA_V2'
    $fc=Authorize $fresh $freshVol
    Suites $fresh $freshVol $fc
    ExpectFailure $fresh $freshVol $fc 'sentinel does not match' ('0'*32)
    ExecTest $fresh $freshVol $fc '/package/verify-negative-regression.sh' @('extra-sequence') | Out-Null
    ExpectFailure $fresh $freshVol $fc '(?m)^\[FAIL\] B29 Exact AgentIdentity sequence inventory'
    ExecTest $fresh $freshVol $fc '/package/verify-negative-regression.sh' @('restore-sequence') | Out-Null
    ExecTest $fresh $freshVol $fc '/package/verify-negative-regression.sh' @('disabled-triggers') | Out-Null
    ExpectFailure $fresh $freshVol $fc '(?m)^\[FAIL\] B31 Exact constraint definitions'
    ExecTest $fresh $freshVol $fc '/package/verify-negative-regression.sh' @('restore-triggers') | Out-Null
    Suites $fresh $freshVol $fc
    $archive=Join-Path $work 'v1.tar'; $historicalDir=Join-Path $work 'v1'
    New-Item -ItemType Directory -Path $historicalDir | Out-Null
    Native 'git' @('archive','--format=tar',"--output=$archive",$historical,'docker/wso2/database') | Out-Null
    Native 'tar' @('-xf',$archive,'-C',$historicalDir) | Out-Null
    $v1base=Join-Path $historicalDir 'docker/wso2/database'
    $migration=StartFixture "$prefix-migration-v1" $migrationVol $v1base $migrationEnv
    Ready $migration $migrationVol 'WSO2_IS_7.3.0'
    $mc=Authorize $migration $migrationVol
    ExecTest $migration $migrationVol $mc '/package/verify-agent-migration.sh' @('V1','seed') | Out-Null
    $before=@(ExecTest $migration $migrationVol $mc '/package/verify-agent-migration.sh' @('V1','snapshot')) -join "`n"
    Guard $migration $migrationVol
    D @('stop','--time','60',$migration) | Out-Null
    D @('rm',$migration) | Out-Null
    $migration=StartFixture "$prefix-migration-v2" $migrationVol $base $migrationEnv
    Ready $migration $migrationVol 'WSO2_IS_7.3.0'
    $mc2=Authorize $migration $migrationVol
    Require ($mc2 -ceq $mc) 'Migration cluster changed'
    ExecTest $migration $migrationVol $mc '/opt/wso2/database/migrations/001-add-agent-database.sh' @('--preflight-only') | Out-Host
    $preflight=@(ExecTest $migration $migrationVol $mc '/package/verify-agent-migration.sh' @('V1','snapshot')) -join "`n"
    Require ($before -ceq $preflight) 'Preflight changed source data/schema/OIDs'
    ExecTest $migration $migrationVol $mc '/opt/wso2/database/migrations/001-add-agent-database.sh' @('--apply') | Out-Host
    Ready $migration $migrationVol 'WSO2_IS_7.3.0_SCHEMA_V2'
    $after=@(ExecTest $migration $migrationVol $mc '/package/verify-agent-migration.sh' @('V2','snapshot')) -join "`n"
    Require ($before -ceq $after) 'Migration changed Identity/Shared data/schema/OIDs'
    Suites $migration $migrationVol $mc
    ExecTest $migration $migrationVol $mc '/opt/wso2/database/migrations/001-add-agent-database.sh' @('--apply') | Out-Host
    $repeat=@(ExecTest $migration $migrationVol $mc '/package/verify-agent-migration.sh' @('V2','snapshot')) -join "`n"
    Require ($after -ceq $repeat) 'Repeated migration changed existing data/schema/OIDs'
    Suites $migration $migrationVol $mc
    Require ((PermanentState) -ceq $permanent) 'Permanent infrastructure changed'
    foreach ($key in $pins.Keys) { Pin (Join-Path $base $key) $pins[$key] }
    Pin (Join-Path $base 'tests/verify-runtime-permissions.sh') '2B5ED6067B32E80CFF769D35E2AF35F143FEFA5BD398DA0B93D0748588409776'
    foreach ($key in $packagePins.Keys) { Pin (Join-Path $package $key) $packagePins[$key] }
    foreach ($pair in @(@($fresh,$freshVol),@($migration,$migrationVol))) { Guard $pair[0] $pair[1]; D @('stop','--time','60',$pair[0]) | Out-Null; D @('rm',$pair[0]) | Out-Null; D @('volume','rm',$pair[1]) | Out-Null }
    D @('network','rm',$network) | Out-Null
    Require ((PermanentState) -ceq $permanent) 'Permanent infrastructure changed during cleanup'
    Write-Host '[OK] Isolated fresh and migration regression passed; permanent V1 unchanged.'
    Write-Host '[OK] No permanent migration or repository source installation performed.'
} catch {
    Write-Host "[FAIL] Run $run. Disposable resources retained for diagnosis. Do not prune volumes." -ForegroundColor Red
    throw
} finally {
    foreach ($file in $envFiles) { if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file -Force } }
}
