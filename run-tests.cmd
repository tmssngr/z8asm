@echo off
:start
go test ./...
pause
cls
goto start
