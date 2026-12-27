<#
.SYNOPSIS
  Convert the archive's WMA recordings to MP3 (next to the originals) so drsMOBILE / Android can play them.

.DESCRIPTION
  Runs on the archive server (Windows PowerShell 5+). ffmpeg runs at Idle priority. For every *.wma under -Root:
    - target: same folder, same name, .mp3  (skipped if it already exists -> resumable)
    - ffmpeg -> <name>.mp3.part, verified (exit code 0 + at least -MinPart of the source's duration, start offset removed), then renamed
    - timestamps copied from the WMA, so the IIS listing / app sorting stay the same
    - tags kept (-map_metadata 0); CBR bitrate matched to the source: <=100 kbps -> -LowKbps (96), else -HighKbps (128)
  Originals are kept unless -DeleteWma is given (then each WMA is deleted only after its MP3 verified OK).
  Stops before free space on the drive drops below -MinFreeGB.
  Log: <Root>\wma2mp3.log (tab-separated).

.EXAMPLE
  .\wma2mp3.ps1 -DryRun                 # list what would be converted, sizes, no changes
  .\wma2mp3.ps1 -Limit 3                # convert 3 files as a test
  .\wma2mp3.ps1 -Jobs 4                 # convert everything, 4 in parallel
  .\wma2mp3.ps1 -Jobs 4 -DeleteWma      # same, delete each WMA after its MP3 verified
#>
[CmdletBinding()]
param(
  [string]$Root = 'T:\tempWMrecordaRECORDINGS',
  [int]$Jobs = 1,                  # the server has 2 cores and also records: keep it low
  [int]$Limit = 0,
  [int]$LowKbps = 96,              # MP3 bitrate for <=100 kbps sources (the 64 kbps WMAs 2006-2013)
  [int]$HighKbps = 128,            # MP3 bitrate for everything above (the 128 kbps WMAs 2014-2017)
  [double]$MinPart = 0.97,         # MP3 must have this part of the WMA's stated length; damaged WMAs state more than they hold
  [int]$MinFreeGB = 15,
  [string]$FfmpegDir = 'C:\ffmpeg\bin',
  [switch]$DryRun,
  [switch]$DeleteWma
)
$ErrorActionPreference = 'Stop'
$log = Join-Path $Root 'wma2mp3.log'

function Log($status, $file, $msg) {
  $line = "{0}`t{1}`t{2}`t{3}" -f (Get-Date -Format s), $status, $file, $msg
  Add-Content -Path $log -Value $line
  Write-Host $line
}

function Get-FfmpegDir {
  $onPath = Get-Command ffmpeg -ErrorAction SilentlyContinue
  $cands = @($FfmpegDir)
  if ($onPath) { $cands += (Split-Path $onPath.Source) }
  foreach ($d in $cands) {
    if ($d -and (Test-Path (Join-Path $d 'ffmpeg.exe')) -and (Test-Path (Join-Path $d 'ffprobe.exe'))) { return $d }
  }
  Write-Host "ffmpeg not found - downloading the gyan.dev essentials build to C:\ffmpeg ..."
  [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
  $zip = Join-Path $env:TEMP 'ffmpeg-essentials.zip'
  Invoke-WebRequest -UseBasicParsing 'https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip' -OutFile $zip
  $tmp = Join-Path $env:TEMP 'ffmpeg-unzip'
  if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  [IO.Compression.ZipFile]::ExtractToDirectory($zip, $tmp)
  $bin = Get-ChildItem $tmp -Recurse -Filter ffmpeg.exe | Select-Object -First 1
  New-Item -ItemType Directory -Force 'C:\ffmpeg' | Out-Null
  Copy-Item (Join-Path $bin.Directory.Parent.FullName '*') 'C:\ffmpeg' -Recurse -Force
  return 'C:\ffmpeg\bin'
}

# Real audio length: many WMAs start at 0.6-4.6 s instead of 0, and the header duration includes that offset.
function Get-Duration($ffprobe, $file) {
  $v = @{}
  foreach ($line in (& $ffprobe -v error -show_entries format=start_time,duration -of default=nw=1 "$file" 2>$null)) {
    $k, $val = $line.Split('=', 2)
    $d = 0.0
    if ([double]::TryParse($val, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$d)) { $v[$k] = $d }
  }
  if (-not $v.ContainsKey('duration')) { return -1 }
  if ($v.ContainsKey('start_time')) { return $v['duration'] - $v['start_time'] }
  return $v['duration']
}

function Get-Kbps($ffprobe, $file) {
  $out = & $ffprobe -v error -select_streams a:0 -show_entries stream=bit_rate -of default=nw=1:nk=1 "$file" 2>$null
  $b = 0
  if ([int]::TryParse(($out | Select-Object -First 1), [ref]$b) -and $b -gt 0) { return [int]($b / 1000) }
  return 0
}

function Get-FreeGB { [Math]::Round((Get-PSDrive ($Root.Substring(0, 1))).Free / 1GB, 1) }

# ---- collect work ----  (-LiteralPath throughout: names like 'X[2].wma' are wildcards otherwise)
$all = Get-ChildItem -Path $Root -Recurse -Filter *.wma -File | Where-Object { $_.FullName -notmatch '\\CLONE\\' } | Sort-Object FullName
$todo = @($all | Where-Object { -not (Test-Path -LiteralPath ([IO.Path]::ChangeExtension($_.FullName, '.mp3'))) })
if ($Limit -gt 0) { $todo = @($todo | Select-Object -First $Limit) }
$gb = [Math]::Round(($todo | Measure-Object Length -Sum).Sum / 1GB, 1)
Write-Host ("WMA total: {0}  already converted: {1}  to do now: {2} ({3} GB)  free on drive: {4} GB  jobs: {5}" -f `
  $all.Count, ($all.Count - @($all | Where-Object { -not (Test-Path -LiteralPath ([IO.Path]::ChangeExtension($_.FullName, '.mp3'))) }).Count), $todo.Count, $gb, (Get-FreeGB), $Jobs)
if ($DryRun) { $todo | Select-Object -First 20 FullName, @{n = 'MB'; e = { [Math]::Round($_.Length / 1MB) } } | Format-Table -AutoSize; return }
if ($todo.Count -eq 0) { return }

$bin = Get-FfmpegDir
$ffmpeg = Join-Path $bin 'ffmpeg.exe'
$ffprobe = Join-Path $bin 'ffprobe.exe'
Log 'START' $Root "todo=$($todo.Count) jobs=$Jobs kbps=$LowKbps/$HighKbps delete=$DeleteWma ffmpeg=$ffmpeg"

# ---- run, $Jobs ffmpeg processes at a time ----
$running = @{}
$queue = New-Object System.Collections.Queue
$todo | ForEach-Object { $queue.Enqueue($_) }
$ok = 0; $fail = 0

function Finish($wma, $proc) {
  $mp3 = [IO.Path]::ChangeExtension($wma.FullName, '.mp3')
  $part = "$mp3.part"
  $src = Get-Duration $ffprobe $wma.FullName
  $dst = if (Test-Path -LiteralPath $part) { Get-Duration $ffprobe $part } else { -1 }
  if ($proc.ExitCode -eq 0 -and $src -gt 0 -and $dst -ge $src * $MinPart) {
    Move-Item -LiteralPath $part -Destination $mp3 -Force
    $f = Get-Item -LiteralPath $mp3
    $f.CreationTime = $wma.CreationTime; $f.LastWriteTime = $wma.LastWriteTime
    $script:ok++
    Log 'OK' $wma.FullName ("{0:F0}s  {1:F1}->{2:F1} MB" -f $dst, ($wma.Length / 1MB), ($f.Length / 1MB))
    if ($DeleteWma) { Remove-Item -LiteralPath $wma.FullName -Force; Log 'DELETED' $wma.FullName '' }
  } else {
    if (Test-Path -LiteralPath $part) { Remove-Item -LiteralPath $part -Force }
    $script:fail++
    Log 'FAIL' $wma.FullName "exit=$($proc.ExitCode) src=$src dst=$dst"
  }
}

while ($queue.Count -gt 0 -or $running.Count -gt 0) {
  foreach ($k in @($running.Keys)) {
    if ($running[$k].Proc.HasExited) { Finish $running[$k].Wma $running[$k].Proc; $running.Remove($k) }
  }
  while ($running.Count -lt $Jobs -and $queue.Count -gt 0) {
    if ((Get-FreeGB) -lt $MinFreeGB) { Log 'STOP' $Root "free space below $MinFreeGB GB"; $queue.Clear(); break }
    $wma = $queue.Dequeue()
    $part = [IO.Path]::ChangeExtension($wma.FullName, '.mp3') + '.part'
    $src = Get-Kbps $ffprobe $wma.FullName
    $kbps = if ($src -gt 0 -and $src -le 100) { $LowKbps } else { $HighKbps }
    $ffArgs = @('-hide_banner', '-loglevel', 'error', '-nostdin', '-y', '-i', "`"$($wma.FullName)`"", '-vn', '-map_metadata', '0',
              '-codec:a', 'libmp3lame', '-b:a', "${kbps}k", '-f', 'mp3', "`"$part`"")
    $p = Start-Process -FilePath $ffmpeg -ArgumentList $ffArgs -NoNewWindow -PassThru
    $null = $p.Handle   # keep the handle, otherwise ExitCode stays empty
    try { $p.PriorityClass = 'Idle' } catch { }   # never take CPU away from the recorder / IIS
    $running[$p.Id] = @{ Proc = $p; Wma = $wma }
  }
  Start-Sleep -Milliseconds 500
}
Log 'DONE' $Root "ok=$ok fail=$fail free=$(Get-FreeGB)GB"
