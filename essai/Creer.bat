@echo off
setlocal
title Creation de l'installeur BOBvr 0.9
set "SRC=%USERPROFILE%\SlimeVR-Server"
set "GUI=%SRC%\gui"
set "BM=%GUI%\build-mod"
set "OUT=%USERPROFILE%\Desktop\BOBvr 0.9 - Installeur"
set "DRIVER_URL=https://github.com/SlimeVR/SlimeVR-OpenVR-Driver/releases/latest/download/slimevr-openvr-driver-win64.zip"

echo === Creation de l'installeur BOBvr 0.9 (separe de BOBvr 1.1) ===
echo Ca prend plusieurs minutes. Ferme SlimeVR avant de continuer.
pause

cd /d "%SRC%" || goto :err
if not exist "%BM%" mkdir "%BM%"

echo.
echo [1/6] Construction du serveur (Java)...
call gradlew.bat spotlessApply shadowJar
if errorlevel 1 goto :err
if not exist "server\desktop\build\libs\slimevr.jar" goto :err

echo.
echo [2/6] Construction de l'interface...
call pnpm.cmd i
if errorlevel 1 goto :err
call pnpm.cmd build
if errorlevel 1 goto :err

echo.
echo [3/6] Preparation de Java (embarque dans l'installeur)...
set "JH="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JH=%JAVA_HOME%"
if defined JH goto :havejava
for /f "tokens=2 delims==" %%J in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /c:"java.home"') do set "JH=%%J"
for /f "tokens=* delims= " %%A in ("%JH%") do set "JH=%%A"
:havejava
if not defined JH (
  echo Java introuvable.
  goto :err
)
if exist "%BM%\jre" rmdir /s /q "%BM%\jre"
"%JH%\bin\jlink.exe" --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --output "%BM%\jre" >nul 2>&1
if exist "%BM%\jre\bin\java.exe" goto :javaok
echo jlink indisponible, copie complete de Java...
if exist "%BM%\jre" rmdir /s /q "%BM%\jre"
xcopy "%JH%" "%BM%\jre\" /e /i /q /y >nul
if not exist "%BM%\jre\bin\java.exe" goto :err
:javaok

echo.
echo [4/6] Pilote SteamVR et plugin Wrangler...
if exist "%BM%\slimevr-openvr-driver-win64\driver.vrdrivermanifest" goto :driverok
if exist "%BM%\driver-zip" rmdir /s /q "%BM%\driver-zip"
mkdir "%BM%\driver-zip"
curl.exe -L -f -s -o "%BM%\driver.zip" "%DRIVER_URL%"
if errorlevel 1 goto :nodriver
tar -xf "%BM%\driver.zip" -C "%BM%\driver-zip"
if not exist "%BM%\driver-zip\slimevr\driver.vrdrivermanifest" goto :nodriver
move "%BM%\driver-zip\slimevr" "%BM%\slimevr-openvr-driver-win64" >nul
goto :driverok
:nodriver
echo ATTENTION : pilote SteamVR non telecharge. L'installeur sera cree sans lui :
echo sur l'autre PC, il faudra aussi installer SlimeVR officiel pour avoir le pilote.
:driverok

rem Plugin Wrangler (manettes Nintendo, Joy-Con 2 compris), page Plugins de BOBvr.
rem C'est la version Joy-Con 2 : pas de telechargement (ce serait l'ancien
rem Wrangler sans Joy-Con 2), le fichier doit rester dans build-mod\plugins.
if exist "%BM%\plugins\slimevr-wrangler.exe" goto :wranglerok
echo ATTENTION : %BM%\plugins\slimevr-wrangler.exe manque (Wrangler Joy-Con 2).
echo L'installeur sera cree sans le plugin Wrangler.
:wranglerok

echo.
echo [5/6] Creation de l'installeur...
cd /d "%GUI%" || goto :err
rem Numero de version = date et heure, pour que l'installeur mette a jour
rem une version deja installee
set "VER="
for /f %%V in ('powershell -NoProfile -Command "$d=Get-Date; '{0}.{1}.{2}' -f ($d.Year-2000), ($d.Month*100+$d.Day), ($d.Hour*100+$d.Minute)"') do set "VER=%%V"
if not defined VER set "VER=1.0.0"
echo Version de BOBvr 0.9 : %VER%
rem Chaque installeur est cree dans un nouveau dossier : un ancien dossier
rem bloque par un autre programme ne gene plus. Les anciens dossiers sont
rem supprimes quand c'est possible.
for /d %%D in ("dist\mod" "dist\mod-*") do rmdir /s /q "%%~D" >nul 2>&1
set "DIST=dist\mod-%VER%"
if exist "%DIST%" rmdir /s /q "%DIST%" >nul 2>&1
call pnpm.cmd exec electron-builder --win --config electron-builder-mod.yml -c.extraMetadata.version=%VER% -c.directories.output=%DIST%
if errorlevel 1 goto :err
if not exist "%DIST%\BOBvr-0.9-Installeur.exe" goto :err

echo.
echo [6/6] Copie dans le dossier du Bureau...
if not exist "%OUT%" mkdir "%OUT%"
copy /y "%DIST%\BOBvr-0.9-Installeur.exe" "%OUT%\" >nul
if errorlevel 1 goto :err
if exist "%SRC%\LISEZMOI-SlimeVR-Mod.txt" copy /y "%SRC%\LISEZMOI-SlimeVR-Mod.txt" "%OUT%\LISEZMOI.txt" >nul

echo.
echo Termine ! Le dossier "BOBvr 0.9 - Installeur" est sur ton Bureau.
echo Version %VER% : BOBvr 0.9 s'installe a cote de BOBvr 1.1 (raccourci
echo "BOBvr 0.9"). Pour SteamVR, active slimevr_09 quand tu utilises la 0.9.
explorer "%OUT%"
pause
exit /b 0

:err
echo.
echo Une erreur est survenue. Fais une capture de cette fenetre et envoie-la.
pause
exit /b 1
