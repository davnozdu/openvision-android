#!/system/bin/sh
[ "$ARCH" = arm64 ] || abort "Нужен телефон arm64"
pm path com.davnozdu.openvision >/dev/null 2>&1 || ui_print "Установите приложение «Очки», без него модуль ничего не делает"
set_perm_recursive "$MODPATH" 0 0 0755 0644
