param([ValidateSet('Start','Test','Status','Stop')][string]$Action='Start')
$ErrorActionPreference='Stop'
if ($PSVersionTable.PSVersion -lt [version]'7.3') { throw 'Use PowerShell 7.3 or newer (pwsh).' }
$PSNativeCommandUseErrorActionPreference=$false
$PSNativeCommandArgumentPassing='Standard'
$root=Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root
function D([string[]]$a) { $r=& docker @a; if($LASTEXITCODE -ne 0){throw "Docker failed: $($a[0]) (exit $LASTEXITCODE)"}; $r }
if($env:DOCKER_HOST -or $env:DOCKER_CONTEXT){throw 'Remove Docker host/context overrides.'}
if((D @('context','show')) -notin @('desktop-linux','default')){throw 'Use local Docker Desktop Linux context.'}
$project='dbops-wso2-poc'
$local=Join-Path $root '.local'
New-Item -ItemType Directory -Force -Path $local | Out-Null
$envFile=Join-Path $local 'poc.env'
$utf8=[Text.UTF8Encoding]::new($false)
$keys=@('POSTGRES_PASSWORD','WSO2_IDENTITY_DB_PASSWORD','WSO2_SHARED_DB_PASSWORD','WSO2_AGENT_DB_PASSWORD','WSO2_ADMIN_PASSWORD')
foreach($key in $keys){if(Test-Path "Env:$key"){throw "Remove inherited $key before running."}}
function NewSecrets([string]$path){
    if(Test-Path -LiteralPath $path){throw 'Refusing to overwrite credentials.'}
    $lines=foreach($key in $keys){$bytes=[Security.Cryptography.RandomNumberGenerator]::GetBytes(32); "$key=$([Convert]::ToHexString($bytes).ToLowerInvariant())"}
    [IO.File]::WriteAllText($path,($lines -join "`n")+"`n",$utf8)
}
function C([string[]]$a){ D (@('compose','--project-name',$project,'--env-file',$envFile,'-f',(Join-Path $root 'compose.yaml'))+$a) }
if($Action -in @('Status','Stop')){
    if(!(Test-Path $envFile)){throw 'POC credentials not found.'}
    if($Action -eq 'Status'){C @('ps') | Out-Host}else{C @('stop') | Out-Host}; return
}
# Validate immutable vendor and JDBC artifacts before any container starts.
foreach($manifest in @('database/schemas/SHA256SUMS.sha256','drivers/postgresql-42.7.15.jar.sha256')){
    $dir=Split-Path -Parent $manifest
    foreach($line in Get-Content -LiteralPath $manifest){
        if($line -notmatch '^([0-9a-fA-F]{64})  ([a-zA-Z0-9_.-]+)$'){throw "Invalid manifest: $manifest"}
        $expected=$Matches[1];$name=$Matches[2]
        if((Get-FileHash -LiteralPath (Join-Path $dir $name)).Hash -ne $expected){throw "Checksum mismatch: $name"}
    }
}
if($Action -eq 'Test'){
    $run=[guid]::NewGuid().ToString('N');$project="dbops-wso2-test-$run"
    $envFile=Join-Path $local "$project.env";NewSecrets $envFile
    try {
        C @('up','-d','--wait','--wait-timeout','600','postgres') | Out-Host
        $id=(C @('ps','-q','postgres')) -join ''
        $obj=(D @('inspect',$id)|Out-String|ConvertFrom-Json)[0]
        if($obj.Config.Labels.'com.docker.compose.project' -cne $project -or $obj.HostConfig.Privileged -or $obj.HostConfig.PublishAllPorts -or ($obj.HostConfig.PortBindings -and @($obj.HostConfig.PortBindings.PSObject.Properties).Count -gt 0)){throw 'Fixture identity mismatch'}
        $vol=@($obj.Mounts|Where-Object Type -eq 'volume')
        if($vol.Count -ne 1 -or $vol[0].Name -cne "${project}_pgdata"){throw 'Fixture volume mismatch'}
        foreach($mount in $obj.Mounts){if($mount.Type -eq 'bind' -and ($mount.RW -or $mount.Destination -match 'docker.sock')){throw 'Unsafe fixture mount'}}
        $nets=@($obj.NetworkSettings.Networks.PSObject.Properties.Name)
        if($nets.Count -ne 1 -or $nets[0] -cne "${project}_database"){throw 'Fixture network mismatch'}
        $net=(D @('network','inspect',$nets[0])|Out-String|ConvertFrom-Json)[0]
        if(!$net.Internal -or $net.Labels.'com.docker.compose.project' -cne $project){throw 'Fixture network not isolated'}
        $cluster=(D @('exec','--user','postgres',$id,'sh','-c','LC_ALL=C pg_controldata "$PGDATA" | sed -n "s/^Database system identifier:[[:space:]]*//p"')) -join ''
        if($cluster -notmatch '^[0-9]+$'){throw 'Invalid cluster identifier'}
        D @('exec','--user','postgres',$id,'sh','-c','set -eu; umask 077; test ! -e "$PGDATA/.dbops-regression-disposable"; test ! -L "$PGDATA/.dbops-regression-disposable"; printf "%s\n%s\n" "$1" "$2" > "$PGDATA/.dbops-regression-disposable"','sh',$run,$cluster)|Out-Null
        foreach($suite in @(@('verify-database-security.sh',70),@('verify-runtime-permissions.sh',93))){
            $out=D @('exec','--user','postgres','-e',"DBOPS_REGRESSION_RUN_ID=$run",'-e',"DBOPS_REGRESSION_CLUSTER_ID=$cluster",$id,'sh',"/opt/wso2/database/tests/$($suite[0])",'--disposable-only')
            $out|Out-Host
            if(($out -join "`n") -notmatch "(?m)^Passed\s*:\s*$($suite[1])\s*$" -or ($out -join "`n") -notmatch '(?m)^Failed\s*:\s*0\s*$'){throw 'Suite counts mismatch'}
        }
        C @('down','--volumes')|Out-Host
        Remove-Item -LiteralPath $envFile
        Write-Host '[OK] Fresh isolated 70 + 93 assertions passed.'
    } catch {Write-Warning "Fixture retained: $project. Do not prune volumes.";throw}
    return
}
# Run fresh regression before starting the persistent POC.
& $PSCommandPath -Action Test
if(!(Test-Path -LiteralPath $envFile)){
    $volumes=D @('volume','ls','-q','--filter',"name=^${project}_pgdata$")
    if($volumes){throw 'Existing POC volume without credentials; refusing to regenerate.'}
    NewSecrets $envFile
}
# Build pinned image and read its actual vendor TOML; preserve unmodified sections and AgentIdentity id.
C @('build','identity')|Out-Host
$cid=(D @('create','--entrypoint','/bin/true','dbops-wso2-poc:7.3.0')) -join ''
$vendor=Join-Path $local 'vendor-deployment.toml'
try {D @('cp',"${cid}:/home/wso2carbon/wso2is-7.3.0/repository/conf/deployment.toml",$vendor)|Out-Null} finally {D @('rm',$cid)|Out-Null}
# Merge only the explicitly selected keys into existing vendor sections.
$sections=[ordered]@{};$section='';$sections[$section]=[Collections.Generic.List[string]]::new()
foreach($line in Get-Content -LiteralPath $vendor){
    if($line -match '^\s*\[([^\[\]]+)\]\s*$'){$section=$Matches[1];if($sections.Contains($section)){throw 'Duplicate vendor TOML section'};$sections[$section]=[Collections.Generic.List[string]]::new()}
    $sections[$section].Add($line)
}
$section=''
foreach($line in Get-Content -LiteralPath 'config/deployment.toml'){
    if($line -match '^\s*\[([^\[\]]+)\]\s*$'){$section=$Matches[1];if(!$sections.Contains($section)){throw "Vendor section missing: $section"};continue}
    if($line -match '^([a-zA-Z0-9_]+)\s*='){
        $key=$Matches[1];$list=$sections[$section];$found=$false
        for($i=0;$i -lt $list.Count;$i++){if($list[$i] -match "^\s*$([regex]::Escape($key))\s*=") {if($found){throw "Duplicate key $section.$key"};$list[$i]=$line;$found=$true}}
        if(!$found){$list.Add($line)}
    }
}
[IO.File]::WriteAllText((Join-Path $local 'deployment.toml'),(($sections.Values|ForEach-Object {$_}) -join "`n")+"`n",$utf8)
C @('config','--quiet')|Out-Null
C @('up','-d','--wait','--wait-timeout','600','postgres')|Out-Host
C @('up','-d','--no-build','identity')|Out-Host
# Diagnostic readiness only: no credentials or tokens are transmitted; vendor TLS is not yet trusted.
$ready=$false
for($i=0;$i -lt 120;$i++){
    $body=& curl.exe --silent --fail --insecure --max-time 5 'https://localhost:9443/oauth2/token/.well-known/openid-configuration'
    if($LASTEXITCODE -eq 0){try {$metadata=($body -join "`n")|ConvertFrom-Json; if($metadata.issuer -and $metadata.jwks_uri -and $metadata.token_endpoint){$ready=$true;break}}catch{}}
    Start-Sleep -Seconds 5
}
if(!$ready){throw 'WSO2 discovery endpoint not ready. Inspect identity logs; containers retained.'}
Write-Host '[OK] WSO2 discovery endpoint responded. Verify TLS trust and administrator login next.' 
Write-Host 'Console: https://localhost:9443/console'
Write-Host "Administrator: dbops-admin; password stored locally in $envFile (do not share)."
Write-Host 'Inspect startup: docker compose --project-name dbops-wso2-poc --env-file .local/poc.env logs --tail 100 identity'
