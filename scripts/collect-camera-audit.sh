#!/data/data/com.termux/files/usr/bin/bash
set -eu
umask 077
command -v zip >/dev/null || { echo "Install zip in Termux: pkg install zip"; exit 1; }
OUT="$HOME/SCEAudit_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT"
echo "Enable the module in LSPosed for the apps used in this test."
echo "Use the front camera and the same lighting, no effects. Finish any active recording first."
test_camera() {
    local label="$1" pkg="$2" instructions="$3" start
    echo
    echo "$instructions"
    read -r -p "ENTER to force-stop $pkg and start the test: " _
    start=$(date '+%m-%d %H:%M:%S.000')
    printf '%s BEGIN %s\n' "$(date -Iseconds)" "$label" >> "$OUT/timeline.txt"
    su -c "am force-stop '$pkg'"
    echo "Open the app, select front camera, wait 5s, record for 15s, stop, then return here."
    read -r -p "ENTER after finishing the recording: " _
    su -c "logcat -b main -d -v threadtime -T '$start' SCEAudit:I '*:S'" > "$OUT/$label.txt" 2>&1
    printf '%s END %s\n' "$(date -Iseconds)" "$label" >> "$OUT/timeline.txt"
    grep -q "pkg=$pkg " "$OUT/$label.txt" || echo "WARNING: No module logs for $pkg; check LSPosed scope."
}
case "${1:-audit}" in
    front-video)
        variant="${2:-client_fixed}"
        case "$variant" in
            client_fixed) profile="A · AE fixo em 60 FPS" ;;
            client_repeat) profile="A · Cliente 4 após configurar a sessão" ;;
            client_sync) profile="A · AE e mínimo Samsung em 60 FPS" ;;
            client_repeat_fixed) profile="A tardio · AE fixo em 60 FPS" ;;
            client_repeat_sync) profile="A tardio · AE e mínimo Samsung em 60 FPS" ;;
            color_light) profile="Cor 1 · LightCondition + Tardio 1" ;;
            color_exposure) profile="Cor 2 · AE +0,75 EV aprox. + Tardio 1" ;;
            color_hq) profile="Cor 3 · Redução de ruído e nitidez HQ + Tardio 1" ;;
            client) profile="A · Cliente ISP 4" ;;
            mode) profile="B · Modo ISP 1" ;;
            both) profile="A + B · Cliente 4 e modo 1" ;;
            *) echo "Choose client_fixed, client_repeat, client_sync, client_repeat_fixed, client_repeat_sync, color_light, color_exposure, color_hq, client, mode or both." >&2; exit 2 ;;
        esac
        test_camera UHD60_STOCK com.sec.android.app.camera "Select Original Samsung in SamsungCameraEnhancer. Record front UHD60 SDR HEVC."
        test_camera "UHD60_${variant}" com.sec.android.app.camera "Select $profile in SamsungCameraEnhancer. Repeat front UHD60 SDR HEVC."
        ;;
    audit)
        test_camera SAMSUNG_FHD30 com.sec.android.app.camera "Samsung: FHD30 SDR"
        test_camera SNAPCHAT_HD com.snapchat.android "Snapchat: HD, no lens/filter"
        test_camera WHATSAPP com.whatsapp "WhatsApp: front video"
        test_camera SAMSUNG_UHD60 com.sec.android.app.camera "Samsung: UHD60 SDR"
        ;;
    *)
        echo "Usage: $0 [audit|front-video [client_fixed|client_repeat|client_sync|client_repeat_fixed|client_repeat_sync|color_light|color_exposure|color_hq|client|mode|both]]" >&2
        exit 2
        ;;
esac
DEST="/sdcard/Download/$(basename "$OUT").zip"
(cd "$OUT" && zip -q -r "$HOME/$(basename "$DEST")" .)
su -c "cp '$HOME/$(basename "$DEST")' '$DEST'"
echo "Saved: $DEST"
echo "Disable the module and restart the three apps after testing."
