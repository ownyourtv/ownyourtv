#!/usr/bin/env bash
# Build the launcher APK and install it on the TV as the default home screen.
# APK=<file> installs that file instead of building one, for example a release rebuilt with tools/release/rebuild.py:
#   APK=work/rebuilt/ownyourtv-160-rebuilt.apk TV_HOST=192.168.1.50 launcher/build-and-install.sh
set -euo pipefail
# Resolve the file named with APK= before the folder change below: a relative path starts in the folder this script is
# called from. The variable is read here, once, and an empty APK= counts as not given; APK is set again further down, to
# the file this run installs. Git Bash's pwd says /c/Users/..., which the Windows Python cannot open with
# MSYS_NO_PATHCONV=1 set; pwd -W gives C:/Users/... (as in tools/disable.sh). Elsewhere pwd has no -W, and an absolute
# path stays as it was given.
GIVEN_APK=${APK:-}
case "$GIVEN_APK" in
  ""|[A-Za-z]:[\\/]*) ;;
  /*) if APK_DIR=$(cd "$(dirname "$GIVEN_APK")" 2>/dev/null && pwd -W 2>/dev/null); then
        GIVEN_APK=${APK_DIR%/}/$(basename "$GIVEN_APK")
      fi ;;
  *) GIVEN_APK=$(pwd -W 2>/dev/null || pwd)/$GIVEN_APK ;;
esac
cd "$(dirname "$0")"
: "${TV_HOST:?set TV_HOST to the TV IP address, e.g. TV_HOST=192.168.1.50 $0}"
TOOLS="$(cd ../tools && (pwd -W 2>/dev/null || pwd))"   # absolute (Windows form on Git Bash, for Windows Python), so the venv's Python doesn't warn about "../" in its prefix
PY=$TOOLS/venv/bin/python
[ -x "$PY" ] || PY=$TOOLS/venv/Scripts/python.exe
# No venv yet: say how to make one (as tools/disable.sh does) instead of failing on the Windows path (#1142).
[ -x "$PY" ] || { echo "run: python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt" >&2; exit 1; }
export MSYS_NO_PATHCONV=1
# Below minSdk, `pm install` refuses the APK with INSTALL_FAILED_OLDER_SDK - and only after gradle has
# spent a minute building and b64push has pushed the APK to the TV (#576). Ask the TV first. The
# number comes from the build file, so it follows the launcher instead of a hard-coded copy here.
MIN_SDK=$(sed -n 's/^[[:space:]]*minSdk[[:space:]][[:space:]]*\([0-9]\{1,3\}\)[[:space:]]*$/\1/p' app/build.gradle 2>/dev/null | head -n 1 || true)
TV_SDK=$("$PY" -I "$TOOLS/tv.py" 'getprop ro.build.version.sdk' 2>/dev/null | tr -dc '0-9' || true)
if [ -n "$MIN_SDK" ] && [ -n "$TV_SDK" ] && [ "$TV_SDK" -lt "$MIN_SDK" ]; then
  echo "ERROR: this TV runs SDK $TV_SDK and the launcher is built with minSdk $MIN_SDK (app/build.gradle)," >&2
  echo "so pm install would answer INSTALL_FAILED_OLDER_SDK. Nothing was built, pushed or disabled." >&2
  echo "The debloat half of the repo still applies to that set, from its own home screen; the launcher" >&2
  echo "half would need your own build with a lower minSdk (docs/TROUBLESHOOTING.md)." >&2
  exit 1
fi
# A file given with APK= is installed as it is: nothing is built, whatever SKIP_BUILD says, so this computer needs no
# JDK and no Android SDK for it. A path that names no file stops the script here, before anything on the TV changes.
if [ -n "$GIVEN_APK" ]; then
  if [ ! -f "$GIVEN_APK" ]; then
    echo "ERROR: APK=$APK is not a file on this computer (looked for $GIVEN_APK)." >&2
    echo "Nothing was built, installed or changed on the TV. Check the path and run this again; a relative path starts" >&2
    echo "in the folder you run this script from." >&2
    exit 1
  fi
# SKIP_BUILD=1 installs the APK already built (tools/docker-build.sh builds it in Docker, with no JDK here).
elif [ "${SKIP_BUILD:-}" != 1 ]; then
# macOS: java_home or Homebrew; Linux: the java on PATH.
# `/usr/libexec/java_home -v 17` means "17 or newer", so on a Mac whose only JDK is newer it prints
# that one and exits 0, and the Homebrew fallback below never runs. Gradle 8.9 then stops with
# "Unsupported class file major version" (68 for JDK 24) before it reads a line of this project.
# Homebrew's openjdk@17 is keg-only and is never registered where java_home would find it, so check
# the version it answers with and fall through when it is not a 17. `java -version` goes to a
# variable rather than through `grep -q`, whose early exit can SIGPIPE the JVM under `set -o pipefail`.
# A JRE (Temurin ships one) answers as a 17 but has no jlink, which the Android Gradle plugin needs,
# so skip it too and fall through to Homebrew (#1255).
if [ -z "${JAVA_HOME:-}" ]; then
  JH="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
  if [ -n "$JH" ]; then
    case "$("$JH/bin/java" -version 2>&1 || true)" in *'version "17.'*) ;; *) JH="" ;; esac
  fi
  if [ -n "$JH" ] && [ ! -x "$JH/bin/jlink" ]; then JH=""; fi
  if [ -z "$JH" ] && [ -d /opt/homebrew/opt/openjdk@17 ]; then JH=/opt/homebrew/opt/openjdk@17; fi
  if [ -z "$JH" ]; then JH="$(java -XshowSettings:properties -version 2>&1 | awk '/java.home/ {print $3}')"; fi
  JAVA_HOME="$JH"
fi
export JAVA_HOME
# Android Studio's default SDK location on macOS, then on Linux, then Homebrew's command-line tools.
# Homebrew lives in /opt/homebrew on Apple silicon and in /usr/local on Intel, and a Mac that moved from one to
# the other can still have its Homebrew in /usr/local. Without the second, such a Mac got the first written
# into local.properties, and Gradle stopped with "SDK location not found".
export ANDROID_HOME="${ANDROID_HOME:-$(for d in ~/Library/Android/sdk ~/Android/Sdk /opt/homebrew/share/android-commandlinetools /usr/local/share/android-commandlinetools; do [ -d "$d" ] && echo "$d" && break; done)}"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export PATH="$JAVA_HOME/bin:$PATH"
# local.properties is a Java properties file, where a backslash is an escape. Git Bash on Windows hands us
# C:\Users\...\Sdk, which Gradle then reads as a broken path ("The filename, directory name, or volume label
# syntax is incorrect"), and since the file is only written when missing, build-and-install.ps1 kept failing
# on it too. Forward slashes work everywhere.
[ -f local.properties ] || echo "sdk.dir=$(printf '%s' "$ANDROID_HOME" | tr '\\' '/')" > local.properties
./gradlew assembleRelease -q --console=plain
elif [ ! -f app/build/outputs/apk/release/app-release.apk ]; then
  echo "ERROR: SKIP_BUILD=1 but there is no app/build/outputs/apk/release/app-release.apk; build it first (tools/docker-build.sh)." >&2
  exit 1
fi
APK=app/build/outputs/apk/release/app-release.apk
if [ -n "$GIVEN_APK" ]; then APK=$GIVEN_APK; fi
# OwnYourTV: the application ID is the one written in the APK this script installs (tools/apk_package.py reads
# it), whichever build made it, and Home's full component is built from it. The Java package stays
# com.gathin.tvhome, so the short form <package>/.MainActivity would not resolve. An APK it cannot read stops
# the script here, before anything is sent to the TV.
LAUNCHER_PKG=$("$PY" -I ../tools/apk_package.py "$APK") || {
  echo "ERROR: the application ID could not be read out of $APK (see above), so it is not clear which app this would" >&2
  echo "install. Nothing was installed or changed on the TV: build the launcher again and run this again." >&2; exit 1; }
LAUNCHER_HOME=$LAUNCHER_PKG/com.gathin.tvhome.MainActivity
# Which app owns Home differs by build (com.google.android.tvlauncher on Android TV,
# com.google.android.apps.tv.launcherx on newer Google TV), so ask the TV instead of guessing.
# Only a launcher we recognise is accepted: the answer can also be Android's chooser ("android"),
# the setup wizard, or another third-party launcher, none of which should be disabled by accident.
# Pass STOCK_LAUNCHER=<package> to name it yourself, or STOCK_LAUNCHER=none to disable nothing.
# ColorOS TV's com.heytap.tv.launcher stays out of the list below: recognising it would disable
# the stock home, and the default applicationId is refused as Home on that firmware.
# docs/devices/oppo-k9-55-oppocnm632.md.
KNOWN_STOCK_LAUNCHERS="com.google.android.tvlauncher com.google.android.apps.tv.launcherx com.google.android.leanbacklauncher com.mitv.tvhome"
if [ -z "${STOCK_LAUNCHER:-}" ]; then
  HOME_PKG=$("$PY" -I ../tools/tv.py 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME' \
    | tail -n 1 | tr -d '\r' | cut -d/ -f1) || {
    echo "ERROR: could not ask the TV which launcher owns Home. Check TV_HOST and the debugging prompt on the TV," >&2
    echo "or pass STOCK_LAUNCHER=<package> yourself." >&2; exit 1; }
  case " $KNOWN_STOCK_LAUNCHERS " in
    *" $HOME_PKG "*) STOCK_LAUNCHER=$HOME_PKG ;;
    *)
      if [ "$HOME_PKG" = "$LAUNCHER_PKG" ]; then
        STOCK_LAUNCHER=none; echo "Home already belongs to this launcher; nothing will be disabled."
      elif [ "$HOME_PKG" = android ]; then
        # Android's chooser: two or more launchers tie and no default is set, which is where a TV lands
        # after tools/restore.sh followed by a re-applied list. Take the one known stock launcher among
        # the HOME claimants, if there is exactly one.
        CLAIMANTS=$("$PY" -I ../tools/tv.py 'cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME' \
          | tr -d '\r' | grep -o '[A-Za-z0-9_.]*/' | tr -d / | sort -u)
        FOUND=""; N=0
        for k in $KNOWN_STOCK_LAUNCHERS; do
          if printf '%s\n' "$CLAIMANTS" | grep -qx "$k"; then FOUND=$k; N=$((N + 1)); fi
        done
        if [ "$N" -eq 1 ]; then
          STOCK_LAUNCHER=$FOUND; echo "Home is Android's chooser; the stock launcher among the candidates is $STOCK_LAUNCHER."
        else
          echo "ERROR: Home is Android's launcher chooser and $N known stock launchers claim Home: pick a default on the TV first," >&2
          echo "or run again with STOCK_LAUNCHER=<package to disable> or STOCK_LAUNCHER=none." >&2; exit 1
        fi
      else
        echo "ERROR: Home currently resolves to '${HOME_PKG:-nothing}', which is not a stock launcher this script knows." >&2
        echo "  android                                  = Android's launcher chooser (two launchers tie); pick a default on the TV first" >&2
        echo "  com.google.android.tungsten.setupwraith  = Google TV's setup wizard; see docs/TROUBLESHOOTING.md" >&2
        echo "  anything else                            = another launcher is the default" >&2
        echo "Run again with STOCK_LAUNCHER=<package to disable> or STOCK_LAUNCHER=none." >&2; exit 1
      fi ;;
  esac
fi
echo "Stock launcher: $STOCK_LAUNCHER"
# TVs that were reported to lose Home at a cold boot with the stock launcher off (ro.product.device): the list of the
# on-TV setup (StockLaunchers.REFUSED_DEVICES, which says why; tests/test_home_setup_module.py holds them equal).
REFUSED_DEVICES="R4_GTV R3_GTV R3GS R10G"
if [ "$STOCK_LAUNCHER" != none ]; then
  if ! DEVICE=$("$PY" -I "$TOOLS/tv.py" 'getprop ro.product.device' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//' | tr '[:lower:]' '[:upper:]') ||
      [[ ! "$DEVICE" =~ ^[A-Z0-9_.-]+$ ]]; then
    echo "ERROR: could not read ro.product.device. Nothing was installed or disabled." >&2
    exit 1
  fi
  case " $REFUSED_DEVICES " in
    *" $DEVICE "*)
      echo "ERROR: this TV ($DEVICE) can show a black screen or restart over and over once its stock launcher is off." >&2
      echo "Nothing was installed or disabled. Keep the stock launcher and the setup wizard enabled: docs/TROUBLESHOOTING.md," >&2
      echo "'Home worked for days, then went black after a power cut'." >&2
      exit 1 ;;
  esac
fi
HOME_QUERY='cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
if [ "$STOCK_LAUNCHER" = none ]; then DISABLE_STOCK="echo stock launcher left alone"
else DISABLE_STOCK="pm disable-user --user 0 $STOCK_LAUNCHER"; fi
"$PY" -I ../tools/b64push.py "$APK" /data/local/tmp/tvhome.apk
# Install on its own: in the batch below a failed install (e.g. "not enough space" on a full /data)
# would not stop the stock launcher from being disabled.
OUT=$("$PY" -I ../tools/tv.py 'pm install -r /data/local/tmp/tvhome.apk; rm -f /data/local/tmp/tvhome.apk')
echo "$OUT"
case "$OUT" in
  *Success*) ;;
  *INSTALL_FAILED_OLDER_SDK*)
    # The pre-flight above missed it (a TV whose getprop did not answer, or an APK built elsewhere):
    # name the real cause instead of leaving the raw Failure line to be read as an ADB problem.
    echo "ERROR: pm install refused the APK as too new for this set (INSTALL_FAILED_OLDER_SDK): the TV runs an older SDK than the launcher's minSdk ${MIN_SDK:-in app/build.gradle}." >&2
    echo "The stock launcher was left untouched. Read both numbers and see docs/TROUBLESHOOTING.md." >&2
    exit 1 ;;
  *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
    # OwnYourTV: Android installs an update only over a version signed with the same key.
    echo "ERROR: pm install refused the APK: the launcher on this TV is signed with another key (INSTALL_FAILED_UPDATE_INCOMPATIBLE)." >&2
    echo "The stock launcher was left untouched. A TV moves to another key only by uninstalling the launcher, which removes its data and this TV's local sign-in information. Before uninstalling, enable the stock launcher and make it Home, then connect an account or save your recovery code privately. With neither an account nor the code, you may lose access to your guest earnings." >&2
    exit 1 ;;
  *) echo "ERROR: pm install failed; the stock launcher was left untouched." >&2; exit 1 ;;
esac
# Replacing the launcher while it is Home lets Android restart it mid-update, and on a TCL G03
# (Android 11) that instance came up with mOccludesParent=false: Home then left the previous app or
# HDMI picture on screen (#1101). `am start` below would only reuse it, so stop it first; the start
# then creates a fresh one. A force stop also takes the key helpers off the enabled list, so a helper
# that was on is written back (cleared first: Android binds again only when the list changes).
"$PY" -I ../tools/tv.py 's=$(settings get secure enabled_accessibility_services); a=$(settings get secure accessibility_enabled); am force-stop '"$LAUNCHER_PKG"'; case "$s" in *'"$LAUNCHER_PKG"'/*) settings put secure enabled_accessibility_services ""; settings put secure enabled_accessibility_services "$s"; settings put secure accessibility_enabled "$a" ;; esac' >/dev/null
# Start the launcher on its own, before the stock Home is touched. In the batch below a start that
# fails only prints an "Error:" line, and the stock launcher would be disabled anyway, leaving the TV
# with no usable Home (#239). "Status: ok" from `am start -W` means the activity really came up;
# the HOME resolution further down only names a component, it does not prove the activity starts.
# With STOCK_LAUNCHER=none the stock launcher stays enabled (stock_home_redirect): a MAIN+HOME start would
# make this launcher the home process until a restart, and Android then blocks the stock launcher's
# remote-button launches (BAL_BLOCK, #1274). The component alone still proves the activity comes up.
# OwnYourTV: the extra tells the launcher that a computer is installing it, so that it does not offer its own setup on
# the TV before it is Home. Its name is the same for every application ID; a release before 161 ignores it.
COMPUTER_INSTALL="--ez com.ownyourtv.launcher.COMPUTER_INSTALL true"
if [ "$STOCK_LAUNCHER" = none ]; then
  START_CMD="am start -W -n $LAUNCHER_HOME $COMPUTER_INSTALL"
else
  START_CMD="am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n $LAUNCHER_HOME $COMPUTER_INSTALL"
fi
START_OUT=$("$PY" -I ../tools/tv.py "$START_CMD")
echo "$START_OUT"
# Both halves matter: some builds answer "Status: ok" for a task that was merely brought to the
# front, and an activity that cannot start still prints "Error: Activity not started".
if ! printf '%s' "$START_OUT" | grep -q '^Status: ok[[:space:]]*$' || printf '%s' "$START_OUT" | grep -qi '^[[:space:]]*Error'; then
  echo "ERROR: the new launcher did not start (see above); $STOCK_LAUNCHER was left enabled." >&2
  exit 1
fi
# OwnYourTV: "install unknown apps" allowed for the launcher (the appops line), so that it may install its own
# updates without asking (Android 12+; contract section 8). A command the TV refuses prints nothing here; what the TV
# really gave is read back at the end.
printf '%s\n' \
  "pm grant $LAUNCHER_PKG android.permission.ACCESS_FINE_LOCATION 2>/dev/null && echo location-granted" \
  "appops set $LAUNCHER_PKG REQUEST_INSTALL_PACKAGES allow 2>/dev/null && echo install-allowed; appops write-settings >/dev/null 2>&1" \
  "cmd package compile -m speed -f $LAUNCHER_PKG" \
  "$DISABLE_STOCK" \
  "cmd package set-home-activity --user 0 $LAUNCHER_HOME" \
  | "$PY" -I ../tools/tv.py --batch

# Home's owner, or an empty string when the TV cannot be reached (pipefail would otherwise make a
# lost connection abort the script with no explanation).
query_home() {
  "$PY" -I ../tools/tv.py "$HOME_QUERY" 2>/dev/null | tail -n 1 | tr -d '\r' || true
}

# Put the stock launcher back and check that it took. A TV whose new Home does not start can only be
# rescued over ADB, so the commands go into a local file as well: when it is the connection that
# broke, the terminal that ran this script may never come back.
rollback_home() {
  if [ "$STOCK_LAUNCHER" = none ]; then
    echo "ERROR: Home is not the new launcher, and no stock launcher was disabled; nothing to roll back." >&2
    return 1
  fi
  "$PY" -I ../tools/tv.py "pm enable --user 0 $STOCK_LAUNCHER" >/dev/null 2>&1 || true
  # set-home-activity needs pkg/activity on Android 9, so resolve the component on the TV first.
  "$PY" -I ../tools/tv.py "cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK_LAUNCHER | tail -n 1)" >/dev/null 2>&1 || true
  BACK=$(query_home)
  case "$BACK" in
    "$STOCK_LAUNCHER"/*) echo "$STOCK_LAUNCHER owns Home again." >&2; return 0 ;;
  esac
  REC="${HOME:-$PWD}/ownyourtv-handover-$(printf '%s' "$TV_HOST" | tr -c 'A-Za-z0-9._-' '_').txt"
  {
    echo "# ownyourtv: the launcher handover on $TV_HOST did not finish. From the repo root:"
    echo "TV_HOST=$TV_HOST tools/tv.py 'pm enable --user 0 $STOCK_LAUNCHER'"
    echo "TV_HOST=$TV_HOST tools/tv.py 'cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK_LAUNCHER | tail -n 1)'"
    echo "# then check: TV_HOST=$TV_HOST tools/tv.py '$HOME_QUERY'"
  } > "$REC" 2>/dev/null || REC=""
  echo "ERROR: recovery is incomplete; Home still resolves to '${BACK:-nothing}'." >&2
  if [ -n "$REC" ]; then echo "The commands that finish it are in $REC; the TV still needs ADB for them." >&2
  else echo "Re-run once the TV answers: pm enable --user 0 $STOCK_LAUNCHER, then set its Home activity." >&2; fi
  return 1
}

# Order matters: the new launcher is started before the stock one is disabled, and the home
# preference is set after. Android drops the preference whenever the set of HOME apps changes, and
# on Google TV 14 the next candidate is the setup wizard's RecoveryActivity, which crash-loops
# system_server (see examples/xiaomi-tv-a-pro-2026). So check where Home ended up, and put the
# stock launcher back if it is not ours.
HOME_NOW=$(query_home)
case "$HOME_NOW" in
  "$LAUNCHER_PKG"/*) echo "Home now resolves to $HOME_NOW" ;;
  *)
    if [ -z "$HOME_NOW" ]; then
      echo "ERROR: the TV stopped answering while Home was being switched, so the outcome is unknown." >&2
    else
      echo "ERROR: Home resolves to $HOME_NOW, not to the new launcher." >&2
    fi
    rollback_home || true
    if [ -n "$HOME_NOW" ]; then
      echo "On Google TV this usually means com.google.android.tungsten.setupwraith also claims Home: add it to" >&2
      echo "your debloat list (see docs/TROUBLESHOOTING.md), apply the list, then run this script again." >&2
    fi
    exit 1 ;;
esac

# Optional accessibility services. Off unless asked for, and Android switches them off again on
# every reinstall, so pass the flag each time you run this script.
#   INPUT_KEY_SERVICE=1   the remote's Input button (KEYCODE_TV or TV_INPUT) opens the input switcher from any
#                         app; Google TV needs this once the stock launcher is gone (InputKeyService).
#                         It also handles input_key_keycodes and app_keys (config.xml or a theme; a YouTube button)
#   HOME_KEY_SERVICE=1    remotes whose Home button sends KEYCODE_ALL_APPS instead of HOME, e.g. Xiaomi
#                         sticks: the key is routed to the launcher (HomeKeyService)
#   RESTORE_KEY_SERVICES=1  retired: every install grants WRITE_SECURE_SETTINGS now; the setting is accepted and ignored
# TCL firmware (TclAppBoot) refuses to bind an app's accessibility service while the app is not running unless it
# holds the AUTO_START app-op, so grant it first; other TVs do not know the op and ignore it. Builds name it
# AUTO_START (G08, AU02) or APP_AUTO_START (G10), so set both. App-ops reach the disk lazily: without
# `appops write-settings` the next reboot drops the grant, TclAppBoot refuses the service again and Home falls back
# to the stock launcher (TCL 55Q6C, Google TV 14, UTT2.250416.001 AU02). A service that is
# already listed was refused while the APK was replaced, and binds again only once the list changes, so clear it,
# switch accessibility off and write it back (as tools/theme.sh does).
# OwnYourTV: "already listed" means this app's own helper, by its full component name. When another package's helper
# of the same name is listed (another OwnYourTV, upstream's com.gathin.tvhome launcher, any rebuild), nothing is
# switched on: both would take the remote's keys, and the Home key would open the other app. As in the grant below,
# the step prints its marker only when the list read back holds this helper, and a missing marker is a warning: the
# launcher is installed and is Home by then.
enable_service() {   # appends to enabled_accessibility_services without dropping other services
  svc=$LAUNCHER_PKG/com.gathin.tvhome.$1
  mark=$1-switched-on
  OUT=$("$PY" -I ../tools/tv.py "s=\$(settings get secure enabled_accessibility_services); o=; case \":\$s:\" in *:$svc:*) ;; *\"/com.gathin.tvhome.$1:\"*|*\"/.$1:\"*) o=1 ;; esac; [ -n \"\$o\" ] || { cmd appops set $LAUNCHER_PKG AUTO_START allow 2>/dev/null; cmd appops set $LAUNCHER_PKG APP_AUTO_START allow 2>/dev/null; appops write-settings 2>/dev/null; case \":\$s:\" in *:$svc:*) settings put secure enabled_accessibility_services ''; settings put secure accessibility_enabled 0; sleep 1; settings put secure enabled_accessibility_services \"\$s\" ;; :null:|::) settings put secure enabled_accessibility_services $svc ;; *) settings put secure enabled_accessibility_services \"\$s:$svc\" ;; esac; settings put secure accessibility_enabled 1; case \":\$(settings get secure enabled_accessibility_services):\" in *:$svc:*) echo $mark ;; esac; }")
  echo "$OUT"
  # Only a line that is the marker and nothing else counts, as for the grant below.
  found=0
  while IFS= read -r line; do
    if [ "${line%$'\r'}" = "$mark" ]; then found=1; break; fi
  done <<< "$OUT"
  if [ "$found" != 1 ]; then
    echo "WARNING: $1 was not switched on ($mark missing). Another app's $1 (a helper of the same name: another OwnYourTV, or the CleanYourTV launcher), if one is on in this TV, has to be switched off first, in the Accessibility settings of the TV; then run this again. The launcher is installed and is Home." >&2
  fi
}
if [ "${INPUT_KEY_SERVICE:-0}" = 1 ]; then enable_service InputKeyService; fi
if [ "${HOME_KEY_SERVICE:-0}" = 1 ]; then enable_service HomeKeyService; fi
# OwnYourTV: WRITE_SECURE_SETTINGS is granted on every install. The launcher takes over the TV's screensaver choice
# and its start delay with it, and with restore_key_services (config.xml or a theme) Home puts these helpers back after
# a force stop. Only ADB can grant it, and ADB is there only at install. It opens every secure and global setting, not
# only these.
# A refusal prints the TV's own reason here. A tv.py that cannot reach the TV fails, and must not stop the script bare.
SECURE=android.permission.WRITE_SECURE_SETTINGS
STEP="pm grant $LAUNCHER_PKG $SECURE && echo secure-settings-granted"
"$PY" -I ../tools/tv.py "$STEP" || true

# OwnYourTV: what the TV really gave, read back for all three permissions, because a grant that is answered without an
# error is not proof. Only Android user 0 counts: a TV can have a second user, whose lines are in the same dump. It is
# one command with one line per permission, so a lost connection leaves no line at all and cannot pass for a refusal.
# user0 says that the dump got as far as the app's state: a dumpsys that failed or ran out of time (DUMP TIMEOUT, exit
# status 0) counts nothing either. build-and-install.ps1 sends the same text (tests/test_install_permissions.py).
READ_BACK="echo user0=\$(dumpsys package $LAUNCHER_PKG | grep -c '^ *User 0:'); echo ACCESS_FINE_LOCATION=\$(dumpsys package $LAUNCHER_PKG | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'); echo WRITE_SECURE_SETTINGS=\$(dumpsys package $LAUNCHER_PKG | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'); echo REQUEST_INSTALL_PACKAGES=\$(appops get $LAUNCHER_PKG REQUEST_INSTALL_PACKAGES)"
# What an answer to it says of one permission: given, missing, or unread when the answer does not tell.
permission_state() {   # $1 = the answer, $2 = the permission
  dumped=0; value=""
  while IFS= read -r line; do
    line=${line%$'\r'}
    case "$line" in
      user0=[1-9]*) dumped=1 ;;
      "$2="*) value=${line#"$2="} ;;
    esac
  done <<< "$1"
  if [ "$2" = REQUEST_INSTALL_PACKAGES ]; then
    case "$value" in
      *"REQUEST_INSTALL_PACKAGES: allow"*) echo given ;;
      "") echo unread ;;
      *) echo missing ;;
    esac
  else
    case "$value" in
      [1-9]*) echo given ;;
      0) if [ "$dumped" = 1 ]; then echo missing; else echo unread; fi ;;
      *) echo unread ;;
    esac
  fi
}
PERMISSIONS="ACCESS_FINE_LOCATION REQUEST_INSTALL_PACKAGES WRITE_SECURE_SETTINGS"
FIRST=$("$PY" -I ../tools/tv.py "$READ_BACK") || FIRST=""
AGAIN=""
for p in $PERMISSIONS; do
  if [ "$(permission_state "$FIRST" "$p")" = missing ]; then
    case "$p" in
      REQUEST_INSTALL_PACKAGES) AGAIN="${AGAIN}appops set $LAUNCHER_PKG $p allow; appops write-settings >/dev/null 2>&1"$'\n' ;;
      *) AGAIN="${AGAIN}pm grant $LAUNCHER_PKG android.permission.$p"$'\n' ;;
    esac
  fi
done
# A missing one is given once more, with the TV's own reason on screen when it refuses, and read again.
SECOND=""
if [ -n "$AGAIN" ]; then
  echo "Not every permission was given; trying the missing ones once more."
  printf '%s' "$AGAIN" | "$PY" -I ../tools/tv.py --batch || true
  SECOND=$("$PY" -I ../tools/tv.py "$READ_BACK") || SECOND=""
fi
# The report. Neither a missing permission nor one that could not be checked is an error: the launcher is installed and
# is Home, and checks for itself what it holds.
GIVEN=""; MISSING=""; UNREAD=""
for p in $PERMISSIONS; do
  state=$(permission_state "$FIRST" "$p")
  if [ "$state" = missing ]; then state=$(permission_state "$SECOND" "$p"); fi
  case "$state" in
    given) GIVEN="$GIVEN${GIVEN:+, }$p" ;;
    missing) MISSING="$MISSING${MISSING:+ }$p" ;;
    *) UNREAD="$UNREAD${UNREAD:+, }$p" ;;
  esac
done
if [ -n "$GIVEN" ]; then echo "Permissions given, read back from the TV: $GIVEN."; fi
for p in $MISSING; do
  case "$p" in
    ACCESS_FINE_LOCATION) without="Home cannot show the name of the Wi-Fi network" ;;
    REQUEST_INSTALL_PACKAGES) without="the launcher cannot install its own updates without asking on the TV" ;;
    *) without="the launcher cannot take over the TV's screensaver nor put the key helpers back" ;;
  esac
  echo "WARNING: the TV did not give $p, also on a second try. The launcher is installed and is Home; without this permission $without." >&2
done
if [ -n "$UNREAD" ]; then
  echo "WARNING: could not be checked, because the TV did not answer in full: $UNREAD. The launcher is installed and is Home. Check by hand once the TV answers: tools/tv.py 'dumpsys package $LAUNCHER_PKG' and tools/tv.py 'appops get $LAUNCHER_PKG REQUEST_INSTALL_PACKAGES'" >&2
fi
echo "Installed. Press Home on the remote to see it."
