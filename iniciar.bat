@echo off
chcp 65001 >nul
cd /d "%~dp0"
where node >nul 2>nul
if errorlevel 1 (
  echo Node.js nao encontrado. Instale em https://nodejs.org ^(versao LTS^) e rode este arquivo de novo.
  pause
  exit /b 1
)
if not exist licenca-config.json (
  echo AVISO: arquivo licenca-config.json nao encontrado. Peca ao fornecedor do sistema.
)
if not exist node_modules (
  echo Instalando dependencias, aguarde...
  call npm install --omit=dev
)
start "" http://localhost:8080/admin
node server.js
pause
