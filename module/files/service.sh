#!/system/bin/sh
# Lets «Очки» see two and three taps on the glasses before the player does.
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
pm grant com.davnozdu.openvision android.permission.SET_MEDIA_KEY_LISTENER
