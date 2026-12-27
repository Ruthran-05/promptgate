[CmdletBinding()]
param(
    [switch]$Postgres,
    [switch]$Groq,
    [ValidateRange(1,65535)][int]$Port = 8080
)

$ErrorActionPreference = 'Stop'
$jar = Join-Path $PSScriptRoot 'target\promptgate-6.1-SNAPSHOT.jar'
if (!(Test-Path -LiteralPath $jar -PathType Leaf)) { throw 'Build the JAR with mvn verify first.' }
$java = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
$profileName = if ($Postgres) { 'postgres' } else { 'memory' }
$start = [System.Diagnostics.ProcessStartInfo]::new()
$start.FileName = $java
$start.UseShellExecute = $false
$start.WorkingDirectory = $PSScriptRoot
$arguments = "-jar ""$jar"" --spring.config.location=classpath:/ --spring.profiles.active=$profileName --server.address=127.0.0.1 --server.port=$Port"
# Avoid inherited provider keys, Spring overrides, JVM debugging flags and log destinations.
$childEnv = $start.EnvironmentVariables
$childEnv.Clear()
foreach ($name in 'SystemRoot','WINDIR','TEMP','TMP','USERPROFILE','LOCALAPPDATA','PATH') {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($value) { $childEnv[$name] = $value }
}
# A PATH shim may spawn a second java.exe that outlives the launcher.
# Resolve the actual JVM before collecting any credentials.
$start.RedirectStandardError = $true
$start.Arguments = '-XshowSettings:properties -version'
$probe = [Diagnostics.Process]::Start($start)
try {
    $settings = $probe.StandardError.ReadToEnd()
    $probe.WaitForExit()
    if ($probe.ExitCode -ne 0 -or $settings -notmatch '(?m)^\s*java\.home = (.+?)\r?$') {
        throw 'Cannot locate a Java runtime. Check the JDK on PATH.'
    }
    $start.FileName = Join-Path $Matches[1] 'bin\java.exe'
} finally {
    $probe.Dispose()
}
$start.Arguments = $arguments
if ($Groq) {
    foreach ($name in 'GROQ_MODEL','GROQ_PACING_MS','GROQ_MAX_REQUESTS','GROQ_MAX_TOKENS') {
        $value = [Environment]::GetEnvironmentVariable($name)
        if ($value) { $childEnv[$name] = $value }
    }
}

function Read-PromptGateSecret([string]$Name, [string]$Prompt) {
    $secret = Read-Host -Prompt $Prompt -AsSecureString
    try {
        if (!$secret -or !$secret.Length) { throw 'A required credential was empty.' }
        $childEnv[$Name] = [System.Net.NetworkCredential]::new('', $secret).Password
    } finally {
        if ($secret) { $secret.Dispose() }
    }
}

$started = $false
$server = [System.Diagnostics.Process]::new()
try {
    if ($Postgres) {
        Read-PromptGateSecret 'PROMPTGATE_DB_USER' 'Local PostgreSQL user'
        Read-PromptGateSecret 'PROMPTGATE_DB_PASSWORD' 'Local PostgreSQL password'
    }
    if ($Groq) { Read-PromptGateSecret 'GROQ_API_KEY' 'Groq API key' }

    # Database driver diagnostics may include the login name. Discard both streams.
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    $server.StartInfo = $start
    $started = $server.Start()
    if (!$started) { throw 'Java failed to start.' }
    $childEnv.Clear()
    $stdout = $server.StandardOutput.BaseStream.CopyToAsync([IO.Stream]::Null)
    $stderr = $server.StandardError.BaseStream.CopyToAsync([IO.Stream]::Null)
    Write-Host "Starting PromptGate ($profileName) at http://127.0.0.1:$Port/ . Press Ctrl+C to stop."
    while (!$server.HasExited) { Start-Sleep -Milliseconds 300 }
    if ($server.ExitCode -ne 0) { throw 'PromptGate stopped. Check Java 17+, port availability and any requested local database settings.' }
} finally {
    $childEnv.Clear()
    if ($started -and !$server.HasExited -and !$server.WaitForExit(2000)) { $server.Kill() }
    $server.Dispose()
}
