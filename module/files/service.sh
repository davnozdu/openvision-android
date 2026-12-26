#!/system/bin/sh
# Lets «Рая» see two and three taps on the glasses before the player does.
APP=com.davnozdu.openvision
META=com.facebook.stella
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
pm grant $APP android.permission.SET_MEDIA_KEY_LISTENER
# The assistant must be there when it is called: Android may not put it to sleep to save the battery.
cmd deviceidle whitelist +$APP >/dev/null
cmd appops set $APP RUN_ANY_IN_BACKGROUND allow

# An assistant called from the glasses works only on a phone that is awake. In a pocket its display need not shine:
# «Рая» writes a word into its own file. Waiting for it costs nothing.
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

# By so many percent of the slider.
brightness() {
    now=$(cmd display get-brightness --unit percentage | grep -oE '[0-9]+' | head -1)
    [ -n "$now" ] || return
    now=$((now + $1)); [ $now -gt 100 ] && now=100; [ $now -lt 1 ] && now=1
    cmd display set-brightness $now --unit percentage
}

grant() { for p in "$@"; do pm grant $APP android.permission.$p; done; }

# Android lets the microphone be opened from a pocket only by a service that the system started, not by one the app did.
call() {
    file=/data/data/$APP/files/call
    while true; do
        [ -f $file ] && inotifyd - $file:w 2>/dev/null | while read -r _; do
            case "$(cat $file)" in
                listen) am start-foreground-service --user 0 -n $APP/.AssistantService --ez listen true ;;
                # What the owner turned on in the app, «Доступ к телефону».
                access-phone) grant READ_CONTACTS CALL_PHONE READ_SMS READ_CALL_LOG ;;
                access-calendar) grant READ_CALENDAR WRITE_CALENDAR ;;
                access-place) grant ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION ACCESS_BACKGROUND_LOCATION ;;
                access-notifications) cmd notification allow_listener $APP/$APP.tools.NotificationReader ;;
                # Said aloud: «выключи вай-фай», «сделай экран темнее».
                wifi-on) svc wifi enable ;;
                wifi-off) svc wifi disable ;;
                bright-*) n=$(cat $file); n=${n#bright-}; case "$n" in ''|*[!0-9]*) ;; *) cmd display set-brightness "$n" --unit percentage ;; esac ;;
                brighter) brightness 20 ;;
                darker) brightness -20 ;;
                stay) am start-foreground-service --user 0 -n $APP/.AssistantService ;;
            esac >/dev/null 2>&1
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

# The owner left the assistant on, so it is there: after a restart of the phone, after Android or a swipe closed it.
# «Выключить» in the app is respected. A look once in a while costs nothing; the phone is not woken for it.
# If Android refuses, the tries become rarer.
keep() {
    seen= wait=10
    while true; do
        pid=$(pidof $APP)
        # The settings can be read only after the first unlocking. The same process as before needs no closer look.
        if { [ -z "$pid" ] || [ "$pid" != "$seen" ]; } && grep -q 'name="stay" value="true"' /data/data/$APP/shared_prefs/settings.xml 2>/dev/null; then
            if dumpsys activity services $APP/.AssistantService | grep -q isForeground=true; then seen=$pid wait=10
            else am start-foreground-service --user 0 -n $APP/.AssistantService >/dev/null 2>&1; sleep $wait; [ $wait -ge 600 ] || wait=$((wait * 2)); continue; fi
        fi
        sleep 20
    done
}

screen &
call &
phrase &
keep &
