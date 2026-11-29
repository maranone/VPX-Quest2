@echo off
rem Quest 2: lock GPU/CPU to level 5 (GPU 587 MHz). Resets on headset reboot - run again after each boot.
set ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe
rem Optional for Wi-Fi adb: set QUEST_IP=<your headset IP> before running
if defined QUEST_IP "%ADB%" connect %QUEST_IP%:5555
"%ADB%" shell "setprop debug.oculus.gpuLevel 5; setprop debug.oculus.cpuLevel 5; getprop debug.oculus.gpuLevel"
