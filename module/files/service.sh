#!/system/bin/sh
# Lets «Очки» see two and three taps on the glasses before the player does.
APP=com.davnozdu.openvision
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
pm grant $APP android.permission.SET_MEDIA_KEY_LISTENER

# An assistant called from the glasses works only on a phone that is awake. In a pocket its display need not shine:
# «Очки» writes a word into the log, and only its own lines are read here. Waits without using the processor.
awake() { dumpsys power | grep -q 'mWakefulness=Awake'; }
while true; do
    user=$(stat -c %u /data/data/$APP 2>/dev/null)
    [ -n "$user" ] && logcat -b main -v raw --uid="$user" -T "$(date '+%m-%d %H:%M:%S.000')" -s OchkiScreen:I | while read -r word; do
        [ -n "$guard" ] && kill "$guard" 2>/dev/null; guard=
        case "$word" in
            dark) cmd display power-off 0
                # Whatever happens to the app, the display comes back.
                ( sleep 200; cmd display power-reset 0 ) & guard=$! ;;
            # OnePlus ignores the key for sleep over the lock screen.
            sleep) awake && input keyevent KEYCODE_POWER; sleep 0.5; cmd display power-reset 0 ;;
            light) cmd display power-reset 0 ;;
        esac
    done
    sleep 10
done
