Fer forgé desktop app for Windows
=================================

This folder holds the app and its own Java runtime. You do not need to install Java.

Start
-----
Double-click the .exe file in this folder:
  FerForgeJudge.exe      the judge app (enroll with your one-time code, then send evaluations)
  FerForgeConsole.exe    the organizer console
  FerForgeProjector.exe  the live ranking for a projector

The judge app and the console ask for the server address in their window.
The projector reads it from the FERFORGE_HOST variable. In a Command Prompt:
  set FERFORGE_HOST=ferforge-1
  FerForgeProjector.exe

The server is reached over the team's private network (Tailscale). Your PC must be on it.

First start: Windows SmartScreen
--------------------------------
The app is not signed with a paid certificate, so Windows may show
"Windows protected your PC". Check the zip first (below). Then choose
"More info", then "Run anyway".

Check the zip before you open it
--------------------------------
Take the zip only from the project's release page. In PowerShell:
  Get-FileHash .\FerForgeJudge.zip -Algorithm SHA256
The result must equal the line for that zip in SHA256SUMS.txt on the release page.

What the app keeps on your PC
-----------------------------
Your judge key and settings are in the .ferforge folder of your user folder.
Nothing is written into this app folder, so it can stay read-only.
