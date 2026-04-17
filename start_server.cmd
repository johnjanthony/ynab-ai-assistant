@echo off
:: Read YNAB credentials fresh from the Windows user-level registry so the
:: PAT never needs to be hardcoded in any MCP client config file.
for /f "usebackq tokens=*" %%a in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('YNAB_PERSONAL_TOKEN','User')"`) do set YNAB_PERSONAL_TOKEN=%%a
for /f "usebackq tokens=*" %%a in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('YNAB_DEFAULT_BUDGET_ID','User')"`) do set YNAB_DEFAULT_BUDGET_ID=%%a
python C:/Work/YNAB_mcp/server.py
