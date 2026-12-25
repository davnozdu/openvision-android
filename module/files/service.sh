#!/system/bin/sh
# Lets «Очки» see two and three taps on the glasses before the player does.
APP=com.davnozdu.openvision
META=com.facebook.stella
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
pm grant $APP android.permission.SET_MEDIA_KEY_LISTENER

# An assistant called from the glasses works only on a phone that is awake. In a pocket its display need not shine:
# «Очки» writes a word into its own file. Waiting for it costs nothing.
screen() {
    file=/data/data/$APP/files/screen
    while true; do
        [ -f $file ] && inotifyd - $file:w 2>/dev/null | while read -r _; do
            case "$(cat $file)" in
                dark) cmd display power-off 0 ;;
                # OnePlus ignores the key for sleep over the lock screen.
                sleep) dumpsys power | grep -q 'mWakefulness=Awake' && input keyevent KEYCODE_POWER; sleep 0.5; cmd display power-reset 0 ;;
                light) cmd display power-reset 0 ;;
            esac
        done
        sleep 10
    done
}

# The glasses wait for «Hey Meta» themselves and tell it to their own app, which writes one line into the log.
# Only this line of only this app is read, and nothing of what was said.
phrase() {
    while true; do
        pid=$(pidof $META)
        if [ -n "$pid" ]; then
            logcat -b main -v raw --pid="$pid" -T "$(date '+%m-%d %H:%M:%S.000')" -s DeviceAssistantMessageChannel:I | while read -r line; do
                case "$line" in "received START_INTERACTION"*) cmd activity broadcast -a $APP.HEY_META -p $APP >/dev/null ;; esac
            done &
            reader=$!
            while [ "$(pidof $META)" = "$pid" ] && kill -0 $reader 2>/dev/null; do sleep 60; done
            pkill -f "pid=$pid.*DeviceAssistantMessageChannel"
        fi
        sleep 10
    done
}

screen &
phrase &
