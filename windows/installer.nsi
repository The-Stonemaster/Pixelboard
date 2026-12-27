; Installer for the current user. It asks for no administrator rights, and the program can replace its own
; file there when it updates itself (src/Updater.cs).
;
;     makensis -DVERSION=0.9 installer.nsi
;
; Drawings and the usage history in %APPDATA%\Pixelboard belong to the user, nothing here touches them.

Unicode true
!ifndef VERSION
  !error "VERSION is missing"
!endif
!define PROGRAM "src\bin\Release\net472\Pixelboard.exe"
!define UNINSTALL "Software\Microsoft\Windows\CurrentVersion\Uninstall\Pixelboard" ; also in src/Installation.cs

!include MUI2.nsh
!include FileFunc.nsh

Name "Pixelboard"
OutFile "src\bin\Release\Pixelboard-Setup.exe"
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\Pixelboard"
SetCompressor /SOLID lzma
ManifestDPIAware true
BrandingText "Pixelboard ${VERSION}"

VIProductVersion "${VERSION}.0.0"
VIAddVersionKey ProductName "Pixelboard"
VIAddVersionKey FileDescription "Pixelboard Setup"
VIAddVersionKey FileVersion "${VERSION}"
VIAddVersionKey ProductVersion "${VERSION}"
VIAddVersionKey LegalCopyright ""

!define MUI_ICON "src\app.ico"
!define MUI_UNICON "src\app.ico"
!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TEXT "Pixelboard ${VERSION} wird für dein Windows-Konto installiert, mit Einträgen im Startmenü und auf dem Desktop.$\r$\n$\r$\nBeim Start sucht Pixelboard auf GitHub nach neuen Versionen und bietet sie dir an. Dieses Setup brauchst du dafür nicht noch einmal.$\r$\n$\r$\nKlick auf Installieren."
!define MUI_FINISHPAGE_TITLE "Pixelboard ist installiert"
!define MUI_FINISHPAGE_TEXT "Du findest es im Startmenü und auf dem Desktop."
!define MUI_FINISHPAGE_RUN "$INSTDIR\Pixelboard.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Pixelboard starten"
!define MUI_UNCONFIRMPAGE_TEXT_TOP "Pixelboard wird entfernt. Deine Zeichnungen und der Nutzungsverlauf bleiben erhalten."

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "German"

; Windows locks the file of a running program against writing
!macro WAIT_UNTIL_CLOSED
  ${Do}
    ${IfNot} ${FileExists} "$INSTDIR\Pixelboard.exe"
      ${Break}
    ${EndIf}
    ClearErrors
    FileOpen $0 "$INSTDIR\Pixelboard.exe" a
    ${IfNot} ${Errors}
      FileClose $0
      ${Break}
    ${EndIf}
    MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "Pixelboard läuft noch. Schließ es und klick dann auf Wiederholen." /SD IDCANCEL IDRETRY +2
      Abort
  ${Loop}
!macroend

Section
  !insertmacro WAIT_UNTIL_CLOSED
  SetOutPath "$INSTDIR"
  File "${PROGRAM}"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\Pixelboard.lnk" "$INSTDIR\Pixelboard.exe"
  CreateShortcut "$DESKTOP\Pixelboard.lnk" "$INSTDIR\Pixelboard.exe"

  WriteRegStr HKCU "${UNINSTALL}" "DisplayName" "Pixelboard"
  WriteRegStr HKCU "${UNINSTALL}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINSTALL}" "DisplayIcon" "$INSTDIR\Pixelboard.exe"
  WriteRegStr HKCU "${UNINSTALL}" "Publisher" "Pixelboard"
  WriteRegStr HKCU "${UNINSTALL}" "URLInfoAbout" "https://github.com/The-Stonemaster/Pixelboard"
  WriteRegStr HKCU "${UNINSTALL}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINSTALL}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegStr HKCU "${UNINSTALL}" "QuietUninstallString" '"$INSTDIR\Uninstall.exe" /S'
  WriteRegDWORD HKCU "${UNINSTALL}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL}" "NoRepair" 1
  ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
  WriteRegDWORD HKCU "${UNINSTALL}" "EstimatedSize" $0
SectionEnd

Section Uninstall
  !insertmacro WAIT_UNTIL_CLOSED
  Delete "$INSTDIR\Pixelboard.exe"
  Delete "$INSTDIR\Pixelboard.exe.old" ; left by an update
  Delete "$INSTDIR\Pixelboard.exe.new"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Pixelboard.lnk"
  Delete "$DESKTOP\Pixelboard.lnk"
  DeleteRegKey HKCU "${UNINSTALL}"
SectionEnd
