# Instala token-diet + skill-select no Claude Code (Windows). Idempotente.
$ErrorActionPreference = "Stop"
$Zip = "https://github.com/daniel-athanazio/teste/archive/refs/heads/token-diet.zip"
$C = Join-Path $env:USERPROFILE ".claude"
New-Item -ItemType Directory -Force -Path (Join-Path $C "skills") | Out-Null

$py = $null
foreach ($cand in @("py", "python", "python3")) {
  try {
    $exe = & $cand -c "import sys; print(sys.executable)" 2>$null
    if ($LASTEXITCODE -eq 0 -and $exe) { $py = $exe.Trim(); break }
  } catch {}
}
if (-not $py) { Write-Host "Python 3 nao encontrado. Instale em https://www.python.org/downloads/ e rode de novo." -ForegroundColor Red; return }

$T = Join-Path $env:TEMP ("token-diet-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $T | Out-Null
Invoke-WebRequest -UseBasicParsing $Zip -OutFile "$T\src.zip"
Expand-Archive "$T\src.zip" -DestinationPath $T
$SRC = (Get-ChildItem $T -Directory | Select-Object -First 1).FullName

foreach ($s in @("token-diet", "skill-select")) {
  $dst = Join-Path $C "skills\$s"
  if (Test-Path $dst) { Remove-Item -Recurse -Force $dst }
  Copy-Item -Recurse (Join-Path $SRC "skills\$s") $dst
}
$pyCmd = '"' + ($py -replace '\\', '/') + '"'
& $py (Join-Path $SRC "setup.py") $C $pyCmd
& $py (Join-Path $C "skills\skill-select\scripts\select.py") --quiet
& $py (Join-Path $C "skills\token-diet\scripts\diet.py") --apply --quiet
Remove-Item -Recurse -Force $T
Write-Host "token-diet + skill-select instalados. Reinicie o Claude Code." -ForegroundColor Green
