# Видео с очков по Wi-Fi Direct на Android

Официально Meta DAT SDK 1.2.0 на Android передаёт видео только по Bluetooth
(meta-wearables-dat-android, обращения №138, 174, 181). 25.12.2026 проверено на живом устройстве:
приложение Meta AI выдаёт сторонней программе соединение Wi-Fi Direct, если его попросить.
Root, подмена имени программы и изменение Meta AI для этого не нужны.

## Как включается

1. Camera-модуль SDK выбирает канал в `StreamImplKt.streamLinkTargets()`: там всегда `listOf(1)`.
   Числа каналов: 0 — Bluetooth LE, 1 — Bluetooth Classic, 2 — Wi-Fi Direct.
2. Список лежит в поле `targetStates` в двух местах: `StreamImpl.connectivityManager`
   (`CapabilityConnectivityManager`) и его поле `lifecycle` (`CapabilityConnectionLifecycle`).
3. После `addStream()` и до `stream.start()` оба поля через reflection меняются на `listOf(2, 1)`:
   сначала Wi-Fi, при неудаче SDK через 15 с сам переходит на Bluetooth.
   Код: `tune()` в `app/src/main/java/com/davnozdu/openvision/camera/GlassesCamera.kt`.

## Что видно в журнале при успехе

- `GlassesCamera: asking for Wi-Fi first`
- `WifiDirectGroupOwnerImpl: createGroup onSuccess` — группу создаёт Meta AI, телефон 192.168.49.1, 5180 МГц
- `ConnectionSessionLogger: [logLinkSwitched] newLink=WI-FI`
- `ACDCService: requestWiFiLease: Successfully requested lease. peerIPAddress=/192.168.49.210 peerPort=20203`

От запроса до соединения прошло около 4 с.

## Проверка с компьютера

    adb shell su -c 'am start -n com.davnozdu.openvision/.ViewfinderActivity --ez sharp true --ez wifi true --ei kbit 1100'

## Замеры, 720×1280

| Предел, кбит/с | Приходит | Кадров в секунду |
|---|---|---|
| 1100 | 1000–1260 | 28–31 |
| 4000 | 3520–4080 | 29–31 |
| 5000 | 4220–4940 | 28–32 |
| 6000 | очки отвечают `INVALID BITRATE` | — |

Размер кадра меняется так же, полями `width` и `height` в `videoFormat` (проверка: `--ei wide 1080 --ei high 1920`):

| Кадр | Предел 5000 кбит/с |
|---|---|
| 720×1280 | 28–32 кадра |
| 1080×1920 | приходит 1088×1920, 22–26 кадров, 3750–4930 кбит/с |
| 1440×1920 | очки отвечают `INVALID RESOLUTION` |

Почему при 1080×1920 кадров меньше 30, пока не выяснено; размеры между 720 и 1080 не проверены. По умолчанию остаётся 720×1280.

Счётчик интерфейса `p2p0` при 5000 показал 5076 кбит/с: видео идёт именно по Wi-Fi.
По Bluetooth больше 1300 кбит/с не проходит.

Отказ Meta AI выглядел бы как ошибка 1002 (`APP_NOT_ALLOWED_TO_USE_WIFI_DIRECT`).

## Где проверено

OnePlus 15, Android 17, Meta AI 304.1.0.26.160, прошивка очков 131.0.0.194.408, режим разработчика, DAT SDK 1.2.0.
Это внутренности SDK: в новой версии поля могут измениться, тогда остаётся Bluetooth.

## 30 кадров при 1080×1920: проверить

SDK всегда просит очки стабилизировать живое видео (`EIS_MODE_EIS2`) и не говорит, с какой частотой снимать. Visor просит без стабилизации и называет частоту, и у него заявлены ровные 30 кадров при 4 Мбит/с. `camera/VideoTuning.kt` может отправить такую же просьбу после просьбы SDK; если очки откажут, вернётся обычная. На очках это ещё не измерено и по умолчанию выключено. Для замера у видоискателя есть параметры `steady` (1 без стабилизации, 2 как у SDK) и `filmed` (частота съёмки):

`adb shell su -c "am start -n com.davnozdu.openvision/.ViewfinderActivity --ez sharp true --ei fps 30 --ei steady 1 --ei filmed 30"`
