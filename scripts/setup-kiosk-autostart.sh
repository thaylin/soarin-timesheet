#!/usr/bin/env bash
# =====================================================================================
# setup-kiosk-autostart.sh - turn a Raspberry Pi desktop into the sign-in kiosk.
#
# Run this ON THE KIOSK COMPUTER, logged in as the desktop user who will be signed in at
# the kiosk (NOT as root, NOT on the server Pi unless it is also the kiosk screen).
# After the next login, Chromium opens full-screen on the kiosk page automatically.
#
# Usage:
#     scripts/setup-kiosk-autostart.sh http://<server-address>:8080/   # set up
#     scripts/setup-kiosk-autostart.sh --no-blank http://<server>:8080/ # ...and stop the screen going blank
#     scripts/setup-kiosk-autostart.sh --remove                          # undo everything
#     scripts/setup-kiosk-autostart.sh --help
#
# Don't have the repository on the kiosk? Download just this script:
#     curl -fsSL https://raw.githubusercontent.com/thaylin/soarin-timesheet/main/scripts/setup-kiosk-autostart.sh -o setup-kiosk.sh
#     bash setup-kiosk.sh http://<server-address>:8080/
#
# What it installs (only in your own home folder - nothing system-wide):
#   ~/.local/bin/soarin-kiosk                 small launcher: waits for the server, then opens
#                                              Chromium in kiosk mode on the kiosk page
#   ~/.config/autostart/soarin-kiosk.desktop  tells the desktop to run the launcher at login
#   ~/.local/share/soarin-kiosk-chromium/     a separate, private Chromium profile
#
# Why these choices:
#   * ~/.config/autostart/*.desktop is the standard "start at login" mechanism. Raspberry Pi
#     OS runs it on both the Wayland (labwc) and X11 desktops. We deliberately do NOT create
#     ~/.config/labwc/autostart: labwc would then IGNORE the system one and you'd lose the
#     taskbar and desktop icons.
#   * A separate Chromium profile means the kiosk window can't merge into a normal Chromium
#     window that's already open, and it never touches your own bookmarks or logins.
#   * --incognito: no history or autofill is kept, so student IDs typed at the kiosk aren't
#     remembered (FERPA - see README "Privacy and FERPA").
#
# To get back to the desktop while the kiosk is showing: press Alt+F4 (closes the kiosk
# browser until the next login). To stop it starting at all: run with --remove.
# =====================================================================================
set -euo pipefail

LAUNCHER="$HOME/.local/bin/soarin-kiosk"
DESKTOP_FILE="$HOME/.config/autostart/soarin-kiosk.desktop"
PROFILE_DIR="$HOME/.local/share/soarin-kiosk-chromium"

usage() {
    sed -n '/^# Usage:/,/^# Don.t have/p' "$0" | sed 's/^# \{0,1\}//' | sed '$d'
}

die() {
    echo "Error: $*" >&2
    exit 1
}

# ---- parse arguments ----------------------------------------------------------------
remove=false
no_blank=false
url=""
for arg in "$@"; do
    case "$arg" in
        --remove) remove=true ;;
        --no-blank) no_blank=true ;;
        -h|--help) usage; exit 0 ;;
        -*) die "unknown option '$arg' (try --help)" ;;
        *) url="$arg" ;;
    esac
done

if [ "$(id -u)" -eq 0 ]; then
    die "run this as the kiosk's desktop user, not as root (no sudo). It only changes your own home folder."
fi

# ---- remove ---------------------------------------------------------------------------
if [ "$remove" = true ]; then
    rm -f -- "$DESKTOP_FILE" "$LAUNCHER"
    rm -rf -- "$PROFILE_DIR"
    echo "Kiosk autostart removed. Chromium will no longer open the kiosk at login."
    echo "(If you also used --no-blank, re-enable screen blanking in Raspberry Pi Configuration > Display.)"
    exit 0
fi

# ---- checks ---------------------------------------------------------------------------
[ -n "$url" ] || { usage; echo; die "please give the kiosk address, e.g. http://192.168.1.50:8080/"; }
case "$url" in
    http://*|https://*) ;;
    *) die "the address must start with http:// or https:// (got '$url')" ;;
esac
# The address goes into a launcher script; refuse characters that could break out of quotes.
case "$url" in
    *[\"\'\`\$\\\ ]*) die "the address contains characters that aren't allowed (quotes, \$, spaces...)" ;;
esac

browser=""
for candidate in chromium chromium-browser; do
    if command -v "$candidate" >/dev/null 2>&1; then
        browser="$(command -v "$candidate")"
        break
    fi
done
[ -n "$browser" ] || die "Chromium isn't installed. Install it with: sudo apt install chromium"
command -v curl >/dev/null 2>&1 || die "curl isn't installed. Install it with: sudo apt install curl"

if curl -fsS -o /dev/null --max-time 5 "$url"; then
    echo "OK: the kiosk page answers at $url"
else
    echo "Warning: couldn't reach $url right now. Setup will continue; at login the kiosk"
    echo "         waits up to 3 minutes for the server before opening anyway."
fi

# ---- write the launcher ----------------------------------------------------------------
mkdir -p "$(dirname "$LAUNCHER")" "$(dirname "$DESKTOP_FILE")"

cat > "$LAUNCHER" <<LAUNCHER_EOF
#!/usr/bin/env bash
# Soarin kiosk launcher - installed by setup-kiosk-autostart.sh. Remove with that script's --remove.
# Waits until the timesheet server answers (it may still be booting after a power cut),
# then opens the kiosk page full-screen in a private Chromium profile.
KIOSK_URL="$url"
for _ in \$(seq 1 90); do
    curl -fsS -o /dev/null --max-time 2 "\$KIOSK_URL" && break
    sleep 2
done
exec "$browser" \\
    --kiosk "\$KIOSK_URL" \\
    --incognito \\
    --user-data-dir="$PROFILE_DIR" \\
    --no-first-run \\
    --noerrdialogs \\
    --disable-session-crashed-bubble \\
    --disable-infobars \\
    --disable-features=Translate \\
    --password-store=basic \\
    --check-for-update-interval=31536000
LAUNCHER_EOF
chmod 755 "$LAUNCHER"

# ---- register it to start at login ----------------------------------------------------
cat > "$DESKTOP_FILE" <<DESKTOP_EOF
[Desktop Entry]
Type=Application
Name=Soarin sign-in kiosk
Comment=Opens the shop sign-in kiosk full-screen at login (installed by setup-kiosk-autostart.sh)
Exec=$LAUNCHER
Terminal=false
X-GNOME-Autostart-enabled=true
DESKTOP_EOF

echo "Installed:"
echo "  $LAUNCHER"
echo "  $DESKTOP_FILE"

# ---- optional: stop the screen blanking -----------------------------------------------
if [ "$no_blank" = true ]; then
    if command -v raspi-config >/dev/null 2>&1; then
        echo "Turning off screen blanking (asks for your password - this one change needs sudo)..."
        # raspi-config's non-interactive mode: do_blanking 1 = blanking disabled.
        if sudo raspi-config nonint do_blanking 1; then
            echo "Screen blanking disabled (takes effect after a reboot)."
        else
            echo "Couldn't change it automatically - use Raspberry Pi Configuration > Display > Screen Blanking: Off."
        fi
    else
        echo "raspi-config not found - turn off screen blanking in your desktop's display/power settings."
    fi
fi

echo
echo "Done. Log out and back in (or reboot) and the kiosk will open full-screen."
echo "Press Alt+F4 to get back to the desktop; run this script with --remove to undo."
