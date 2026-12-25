@echo off
title Compilar AutoLitematica Builder (Minecraft 26.3)
echo ========================================================
echo   Compilando AutoLitematica Builder para Fabric 26.3
echo   Requiere Java 25 y Gradle 9.9.2 instalados en el PATH
echo ========================================================
echo.
gradle build
if %errorlevel% neq 0 (
    echo.
    echo [ERROR] No se pudo compilar. Verifica tener Java 25 y Gradle instalados,
    echo o sube esta carpeta a GitHub para que se compile automaticamente en la nube.
    pause
    exit /b 1
)
echo.
echo [LISTO] Tu archivo .jar esta en la carpeta: build\libs\
echo Copialo a la carpeta "mods" de tu instancia en Prism Launcher.
pause
