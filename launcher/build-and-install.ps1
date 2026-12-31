# Windows version of build-and-install.sh: build the launcher APK and install it on the TV as the
# default home screen. Uses Android Studio's bundled JDK and the default SDK location unless
# JAVA_HOME / ANDROID_HOME are set.
#
# Usage: launcher\build-and-install.ps1 -TvHost 192.168.1.50 [-StockLauncher <package>|none] [-Apk <file>]
#        The stock launcher is detected from the TV when -StockLauncher is not given.
#        [-Apk <file>]        installs that file instead of building one, for example a release rebuilt with
#                             tools\release\rebuild.py: -Apk work\rebuilt\ownyourtv-160-rebuilt.apk
#        [-InputKeyService]   remote's Input button opens the input switcher (Google TV), plus config.xml
#                             input_key_keycodes and app_keys; re-pass on every install
#        [-HomeKeyService]    remotes whose Home button sends KEYCODE_ALL_APPS (Xiaomi sticks)
#        [-RestoreKeyServices] retired: every install grants WRITE_SECURE_SETTINGS now; the switch is accepted and ignored
param(
    [string]$TvHost = $env:TV_HOST,
    [string]$StockLauncher = '',
    [string]$Apk = '',
    [switch]$InputKeyService,
    [switch]$HomeKeyService,
    [switch]$RestoreKeyServices
)
$ErrorActionPreference = 'Stop'
# Pipe plain UTF-8 to native commands; the default here prepends a BOM that corrupts the first command.
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
if (-not $TvHost) { throw 'pass -TvHost <tv ip> or set $env:TV_HOST' }
$env:TV_HOST = $TvHost
# Resolve the file named with -Apk before the folder change below: a relative path starts in the folder this script is
# called from. It goes into its own variable, because PowerShell reads $Apk and the $apk further down as one. An empty
# -Apk counts as not given, and a path that names no file stops the script here, before anything is sent to the TV.
$givenApk = ''
if ($Apk) {
    if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) { throw "-Apk $Apk is not a file on this computer (looked for it from $((Get-Location).ProviderPath)). Nothing was built, installed or changed on the TV. Check the path and run this again; a relative path starts in the folder you run this script from." }
    $givenApk = (Resolve-Path -LiteralPath $Apk).ProviderPath
}
Set-Location $PSScriptRoot

# SKIP_BUILD=1 installs the APK already built (tools\docker-build.ps1 builds it in Docker, with no JDK here).
if ($givenApk) {
    # A file given with -Apk is installed as it is: nothing is built, whatever SKIP_BUILD says, so this computer needs
    # no JDK and no Android SDK for it.
} elseif ($env:SKIP_BUILD -ne '1') {
    if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
        $jbr = Get-ChildItem 'C:\Program Files\Android' -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName 'jbr' } | Where-Object { Test-Path "$_\bin\java.exe" } | Select-Object -First 1
        if (-not $jbr) { throw 'Set JAVA_HOME to a JDK 17+ (Android Studio ships one in its jbr folder)' }
        $env:JAVA_HOME = $jbr
    }
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
    if (-not (Test-Path local.properties)) {
        "sdk.dir=$($sdk -replace '\\', '\\')" | Out-File -Encoding ascii local.properties
    }

    .\gradlew.bat assembleRelease -q --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed' }
} elseif (-not (Test-Path 'app\build\outputs\apk\release\app-release.apk')) {
    throw 'SKIP_BUILD=1 but there is no app\build\outputs\apk\release\app-release.apk; build it first (tools\docker-build.ps1)'
}

$py = '..\tools\venv\Scripts\python.exe'
$apk = 'app\build\outputs\apk\release\app-release.apk'
if ($givenApk) { $apk = $givenApk }
# OwnYourTV: the application ID is the one written in the APK this script installs (tools\apk_package.py reads it),
# whichever build made it, and Home's full component is built from it. The Java package stays com.gathin.tvhome, so
# the short form <package>/.MainActivity would not resolve. An APK it cannot read stops the script here, before
# anything is sent to the TV.
$launcherPkg = & $py -I ..\tools\apk_package.py $apk
if ($LASTEXITCODE -ne 0 -or -not $launcherPkg) { throw "the application ID could not be read out of $apk (see above), so it is not clear which app this would install. Nothing was installed or changed on the TV: build the launcher again and run this again." }
$launcherPkg = "$launcherPkg".Trim()
$launcherHome = "$launcherPkg/com.gathin.tvhome.MainActivity"
# Which app owns Home differs by build; ask the TV, but only accept a launcher we recognise (the answer
# can also be Android's chooser "android", the setup wizard, or another third-party launcher).
# ColorOS TV's com.heytap.tv.launcher stays out of the list below: recognising it would disable
# the stock home, and the default applicationId is refused as Home on that firmware.
# docs/devices/oppo-k9-55-oppocnm632.md.
$knownStock = @('com.google.android.tvlauncher', 'com.google.android.apps.tv.launcherx', 'com.google.android.leanbacklauncher', 'com.mitv.tvhome')
if (-not $StockLauncher) {
    $homePkg = & $py -I ..\tools\tv.py 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME' | Select-Object -Last 1
    if ($LASTEXITCODE -ne 0 -or -not $homePkg) { throw 'could not ask the TV which launcher owns Home; check -TvHost and the debugging prompt, or pass -StockLauncher <package>' }
    $homePkg = "$homePkg".Trim().Split('/')[0]
    if ($knownStock -contains $homePkg) { $StockLauncher = $homePkg }
    elseif ($homePkg -eq $launcherPkg) { $StockLauncher = 'none'; Write-Host 'Home already belongs to this launcher; nothing will be disabled.' }
    elseif ($homePkg -eq 'android') {
        # Android's chooser: launchers tie and no default is set (a restore followed by a re-applied list
        # ends here). Take the one known stock launcher among the HOME claimants, if there is exactly one.
        $claimants = (& $py -I ..\tools\tv.py 'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME') -join "`n"
        if ($LASTEXITCODE -ne 0) { throw 'could not query Home claimants; stock launcher was left untouched' }
        $found = @($knownStock | Where-Object { $claimants -match ([regex]::Escape($_) + '/') })
        if ($found.Count -eq 1) { $StockLauncher = $found[0]; Write-Host "Home is Android's chooser; the stock launcher among the candidates is $StockLauncher." }
        else { throw "Home is Android's launcher chooser and $($found.Count) known stock launchers claim Home: pick a default on the TV first, or run again with -StockLauncher <package to disable> or -StockLauncher none." }
    }
    else { throw "Home currently resolves to '$homePkg', which is not a stock launcher this script knows (android = launcher chooser, com.google.android.tungsten.setupwraith = setup wizard, see docs/TROUBLESHOOTING.md; anything else = another launcher is the default). Run again with -StockLauncher <package to disable> or -StockLauncher none." }
}
Write-Host "Stock launcher: $StockLauncher"
if ($StockLauncher -eq 'none') {
    $disableStock = 'echo stock launcher left alone'
} else {
    # TVs that were reported to lose Home at a cold boot with the stock launcher off: the list of build-and-install.sh.
    # Asked for also when the stock package was given by hand.
    $refusedDevices = @('R4_GTV', 'R3_GTV', 'R3GS', 'R10G')
    $device = & $py -I ..\tools\tv.py 'getprop ro.product.device'
    if ($LASTEXITCODE -ne 0 -or "$device".Trim() -notmatch '^[a-zA-Z0-9_.-]+$') {
        throw 'Could not read ro.product.device safely. The stock launcher was left untouched. Check the TV connection and try again.'
    }
    if ($refusedDevices -contains "$device".Trim()) {
        throw "This TV ($("$device".Trim().ToUpperInvariant())) can show a black screen or restart over and over once its stock launcher is off. Nothing was installed or disabled. Keep the stock launcher and the setup wizard enabled: docs/TROUBLESHOOTING.md, 'Home worked for days, then went black after a power cut'."
    }
    $disableStock = "pm disable-user --user 0 $StockLauncher"
}

& $py -I ..\tools\b64push.py $apk /data/local/tmp/tvhome.apk
if ($LASTEXITCODE -ne 0) { throw 'APK upload failed' }
$out = & $py -I ..\tools\tv.py 'pm install -r /data/local/tmp/tvhome.apk; rm -f /data/local/tmp/tvhome.apk'
Write-Host $out
# OwnYourTV: Android installs an update only over a version signed with the same key.
if ("$out" -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') { throw 'pm install refused the APK: the launcher on this TV is signed with another key (INSTALL_FAILED_UPDATE_INCOMPATIBLE). The stock launcher was left untouched. A TV moves to another key only by uninstalling the launcher, which removes its data and this TV''s local sign-in information. Before uninstalling, enable the stock launcher and make it Home, then connect an account or save your recovery code privately. With neither an account nor the code, you may lose access to your guest earnings.' }
if ($LASTEXITCODE -ne 0 -or "$out" -notmatch 'Success') { throw 'pm install failed; the stock launcher was left untouched' }
# Stop the instance Android restarted mid-update, which can come up non-occluding (see build-and-install.sh,
# #1101), and write back a key helper the force stop took off the list. Through stdin: Windows PowerShell 5.1
# drops the inner double quotes from a native argument.
's=$(settings get secure enabled_accessibility_services); a=$(settings get secure accessibility_enabled); am force-stop ' + $launcherPkg + '; case "$s" in *' + $launcherPkg + '/*) settings put secure enabled_accessibility_services ""; settings put secure enabled_accessibility_services "$s"; settings put secure accessibility_enabled "$a" ;; esac' |
    & $py -I ..\tools\tv.py --batch | Out-Null
# Start the launcher on its own, before the stock Home is touched (see build-and-install.sh, #239):
# in the batch a failed start only prints an Error line and the stock launcher would be disabled anyway.
# With -StockLauncher none the stock launcher stays enabled (stock_home_redirect): a MAIN+HOME start would make this
# launcher the home process until a restart, and Android then blocks the stock launcher's button launches (#1274).
# OwnYourTV: the extra tells the launcher that a computer is installing it, so that it does not offer its own setup on
# the TV before it is Home. Its name is the same for every application ID; a release before 161 ignores it.
$computerInstall = '--ez com.ownyourtv.launcher.COMPUTER_INSTALL true'
$startCmd = if ($StockLauncher -eq 'none') { "am start -W -n $launcherHome $computerInstall" }
            else { "am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n $launcherHome $computerInstall" }
$start = (& $py -I ..\tools\tv.py $startCmd) -join "`n"
Write-Host $start
if ($LASTEXITCODE -ne 0 -or $start -notmatch '(?m)^Status: ok\s*$' -or $start -match '(?m)^\s*Error') {
    throw 'The new launcher did not start. The stock launcher was left enabled and Home was unchanged.'
}
# A command the TV refuses prints nothing here; what the TV really gave is read back at the end.
@(
    "pm grant $launcherPkg android.permission.ACCESS_FINE_LOCATION 2>/dev/null && echo location-granted",
    # OwnYourTV: "install unknown apps" allowed for the launcher, so that it may install its own updates without
    # asking (Android 12+; contract section 8).
    "appops set $launcherPkg REQUEST_INSTALL_PACKAGES allow 2>/dev/null && echo install-allowed; appops write-settings >/dev/null 2>&1",
    "cmd package compile -m speed -f $launcherPkg",
    $disableStock,
    "cmd package set-home-activity --user 0 $launcherHome"
) | & $py -I ..\tools\tv.py --batch
# A failed batch is not fatal here: the stock launcher may already be disabled, so fall through to the
# Home check, which rolls back when Home is not ours.
if ($LASTEXITCODE -ne 0) { Write-Warning "tv.py --batch failed (exit code $LASTEXITCODE); checking where Home ended up" }

$homeQuery = 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
# Home's owner, or '' when the TV cannot be reached: $null.Trim() would throw past the rollback.
function Get-HomeNow {
    $ErrorActionPreference = 'Continue'
    $line = @(& $py -I ..\tools\tv.py $homeQuery 2>$null) | Where-Object { $_ -match '\S' } | Select-Object -Last 1
    if ($LASTEXITCODE -ne 0) { return '' }
    "$line".Trim()
}
# Put the stock launcher back and check that it took. A TV whose new Home does not start can only be
# rescued over ADB, so the commands also go into a local file (build-and-install.sh does the same).
function Undo-Handover {
    if ($StockLauncher -eq 'none') {
        Write-Warning 'Home is not the new launcher, and no stock launcher was disabled; nothing to roll back.'
        return $false
    }
    $ErrorActionPreference = 'Continue'
    & $py -I ..\tools\tv.py "pm enable --user 0 $StockLauncher" 2>$null | Out-Null
    $enableExit = $LASTEXITCODE
    if ($enableExit -ne 0) { Write-Warning "stock launcher enable failed (exit code $enableExit); checking recovery" }
    # set-home-activity needs pkg/activity on Android 9, so resolve the stock component on the TV.
    & $py -I ..\tools\tv.py "cmd package set-home-activity --user 0 `$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $StockLauncher | tail -n 1)" 2>$null | Out-Null
    $setHomeExit = $LASTEXITCODE
    if ($setHomeExit -ne 0) { Write-Warning "stock Home restore failed (exit code $setHomeExit); checking recovery" }
    $back = Get-HomeNow
    if ($enableExit -eq 0 -and $setHomeExit -eq 0 -and $back -like "$StockLauncher/*") { Write-Warning "$StockLauncher owns Home again."; return $true }
    $homeDir = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { (Get-Location).Path }
    $rec = Join-Path $homeDir ("ownyourtv-handover-" + ($TvHost -replace '[^A-Za-z0-9._-]', '_') + '.txt')
    $lines = @(
        "# ownyourtv: the launcher handover on $TvHost did not finish. From the repo root:",
        "tools\venv\Scripts\python.exe tools\tv.py 'pm enable --user 0 $StockLauncher'   # with `$env:TV_HOST='$TvHost'",
        "tools\venv\Scripts\python.exe tools\tv.py 'cmd package set-home-activity --user 0 `$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $StockLauncher | tail -n 1)'",
        "# then check: tools\venv\Scripts\python.exe tools\tv.py '$homeQuery'"
    )
    try { $lines | Out-File -Encoding ascii $rec } catch { $rec = '' }
    Write-Warning "recovery is incomplete; Home still resolves to '$(if ($back) { $back } else { 'nothing' })'."
    if ($rec) { Write-Warning "The commands that finish it are in $rec; the TV still needs ADB for them." }
    else { Write-Warning "Re-run once the TV answers: pm enable --user 0 $StockLauncher, then set its Home activity." }
    return $false
}
# Order matters, see build-and-install.sh: start the new launcher, disable the stock one, set the
# preference last, then check where Home ended up and put the stock launcher back if it is not ours.
$homeNow = Get-HomeNow
if ($homeNow -notlike "$launcherPkg/*") {
    $reason = if ($homeNow) { "Home resolves to '$homeNow', not to the new launcher" } else { 'the TV stopped answering while Home was being switched, so the outcome is unknown' }
    $restored = Undo-Handover
    $hint = if ($homeNow) { ' On Google TV this usually means com.google.android.tungsten.setupwraith also claims Home: add it to your debloat list (see docs/TROUBLESHOOTING.md), apply it, then run this script again.' } else { '' }
    throw "$reason; $(if ($restored) { "$StockLauncher was re-enabled." } else { 'recovery is incomplete (see above).' })$hint"
}
Write-Host "Home now resolves to $homeNow"
# Optional accessibility services, appended to enabled_accessibility_services without dropping others.
# OwnYourTV: "already listed" means this app's own helper, by its full component name. When another package's helper
# of the same name is listed, nothing is switched on, and a missing marker is a warning (see build-and-install.sh).
function Enable-Service([string]$Name) {
    $svc = "$launcherPkg/com.gathin.tvhome.$Name"
    $helperMark = "$Name-switched-on"
    # Through stdin: Windows PowerShell 5.1 drops the inner double quotes from a native argument, and the
    # TV's shell then fails with "no closing quote" while the service stays off.
    # TCL names the op AUTO_START or APP_AUTO_START; without write-settings the grant is lost at the next reboot.
    $out = (('s=$(settings get secure enabled_accessibility_services); o=; case ":$s:" in *:' + $svc + ':*) ;; *"/com.gathin.tvhome.' + $Name + ':"*|*"/.' + $Name + ':"*) o=1 ;; esac; [ -n "$o" ] || { cmd appops set ' + $launcherPkg + ' AUTO_START allow 2>/dev/null; cmd appops set ' + $launcherPkg + ' APP_AUTO_START allow 2>/dev/null; appops write-settings 2>/dev/null; case ":$s:" in *:' + $svc + ':*) settings put secure enabled_accessibility_services ""; settings put secure accessibility_enabled 0; sleep 1; settings put secure enabled_accessibility_services "$s" ;; :null:|::) settings put secure enabled_accessibility_services ' + $svc + ' ;; *) settings put secure enabled_accessibility_services "$s:' + $svc + '" ;; esac; settings put secure accessibility_enabled 1; case ":$(settings get secure enabled_accessibility_services):" in *:' + $svc + ':*) echo ' + $helperMark + ' ;; esac; }') |
        & $py -I ..\tools\tv.py --batch) -join "`n"
    Write-Host $out
    if ($LASTEXITCODE -ne 0) { throw "could not enable $Name (tv.py exit code $LASTEXITCODE); Home is already the new launcher" }
    # Only a line that is the marker and nothing else counts: tv.py --batch echoes the step, which contains it too.
    if (($out -split '\r?\n') -cnotcontains $helperMark) { Write-Warning "$Name was not switched on ($helperMark missing). Another app's $Name (a helper of the same name: another OwnYourTV, or the CleanYourTV launcher), if one is on in this TV, has to be switched off first, in the Accessibility settings of the TV; then run this again. The launcher is installed and is Home." }
}
if ($InputKeyService) { Enable-Service 'InputKeyService' }
if ($HomeKeyService) { Enable-Service 'HomeKeyService' }
# OwnYourTV: WRITE_SECURE_SETTINGS is granted on every install. The launcher takes over the TV's screensaver choice
# and its start delay with it, and with restore_key_services (config.xml or a theme) Home puts these helpers back after
# a force stop. Only ADB can grant it, and ADB is there only at install. It opens every secure and global setting, not
# only these.
# A refusal prints the TV's own reason here. A tv.py that cannot reach the TV does not stop the script.
$secure = 'android.permission.WRITE_SECURE_SETTINGS'
$step = "pm grant $launcherPkg $secure && echo secure-settings-granted"
& $py -I ..\tools\tv.py $step

# OwnYourTV: what the TV really gave, read back for all three permissions, for Android user 0 only (see
# build-and-install.sh, which sends the same text; tests/test_install_permissions.py). It has no double quotes, which
# Windows PowerShell 5.1 would drop from a native argument.
$readBack = "echo user0=`$(dumpsys package $launcherPkg | grep -c '^ *User 0:'); echo ACCESS_FINE_LOCATION=`$(dumpsys package $launcherPkg | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'); echo WRITE_SECURE_SETTINGS=`$(dumpsys package $launcherPkg | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'); echo REQUEST_INSTALL_PACKAGES=`$(appops get $launcherPkg REQUEST_INSTALL_PACKAGES)"
# The TV's answer to it, or '' when the TV cannot be reached.
function Read-Permissions {
    $answer = (& $py -I ..\tools\tv.py $readBack) -join "`n"
    if ($LASTEXITCODE -ne 0) { return '' }
    $answer
}
# What an answer says of one permission: given, missing, or unread when the answer does not tell.
function Get-PermissionState([string]$Answer, [string]$Name) {
    $value = if ($Answer -cmatch "(?m)^$Name=(.*?)\s*$") { $Matches[1] } else { '' }
    if ($Name -eq 'REQUEST_INSTALL_PACKAGES') {
        if ($value -clike '*REQUEST_INSTALL_PACKAGES: allow*') { return 'given' }
        if ($value) { return 'missing' }
    } else {
        if ($value -match '^[1-9]') { return 'given' }
        if ($value -eq '0' -and $Answer -cmatch '(?m)^user0=[1-9]') { return 'missing' }
    }
    'unread'
}
$permissions = @('ACCESS_FINE_LOCATION', 'REQUEST_INSTALL_PACKAGES', 'WRITE_SECURE_SETTINGS')
$first = Read-Permissions
$again = @($permissions | Where-Object { (Get-PermissionState $first $_) -eq 'missing' } | ForEach-Object {
    if ($_ -eq 'REQUEST_INSTALL_PACKAGES') { "appops set $launcherPkg $_ allow; appops write-settings >/dev/null 2>&1" } else { "pm grant $launcherPkg android.permission.$_" }
})
# A missing one is given once more, with the TV's own reason on screen when it refuses, and read again.
$second = ''
if ($again.Count -gt 0) {
    Write-Host 'Not every permission was given; trying the missing ones once more.'
    $again | & $py -I ..\tools\tv.py --batch
    $second = Read-Permissions
}
# The report. Neither a missing permission nor one that could not be checked is an error: the launcher is installed and
# is Home, and checks for itself what it holds.
$state = @{}
foreach ($name in $permissions) {
    $state[$name] = Get-PermissionState $first $name
    if ($state[$name] -eq 'missing') { $state[$name] = Get-PermissionState $second $name }
}
$given = @($permissions | Where-Object { $state[$_] -eq 'given' })
$unread = @($permissions | Where-Object { $state[$_] -eq 'unread' })
if ($given.Count -gt 0) { Write-Host "Permissions given, read back from the TV: $($given -join ', ')." }
foreach ($name in @($permissions | Where-Object { $state[$_] -eq 'missing' })) {
    $without = switch ($name) {
        'ACCESS_FINE_LOCATION' { 'Home cannot show the name of the Wi-Fi network' }
        'REQUEST_INSTALL_PACKAGES' { 'the launcher cannot install its own updates without asking on the TV' }
        default { "the launcher cannot take over the TV's screensaver nor put the key helpers back" }
    }
    Write-Warning "the TV did not give $name, also on a second try. The launcher is installed and is Home; without this permission $without."
}
if ($unread.Count -gt 0) { Write-Warning "could not be checked, because the TV did not answer in full: $($unread -join ', '). The launcher is installed and is Home. Check by hand once the TV answers: tools\tv.py 'dumpsys package $launcherPkg' and tools\tv.py 'appops get $launcherPkg REQUEST_INSTALL_PACKAGES'" }
Write-Host 'Installed. Press Home on the remote to see it.'
