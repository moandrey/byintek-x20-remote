# BYINTEK X20 — IR Remote (Android APK)

Простой тёмный ИК-пульт для проектора **BYINTEK X20**: без рекламы, интернета и лишних библиотек.
Требуется Android 8.0+ и встроенный ИК-передатчик (`ConsumerIrManager`).

## Скачать и установить

Готовый APK: **[BYINTEK-X20.apk](https://github.com/moandrey/byintek-x20-remote/releases/latest)** (≈37 КБ).

Скопируйте APK на телефон и откройте (разрешите установку из неизвестных источников)
или установите по USB:

```powershell
adb install -r BYINTEK-X20.apk
```

## Протокол и коды

- Протокол: **Extended NEC (16-bit address, LSB-first, 38 кГц)**
- Адрес: `0xEF11` (пример для `+`: `decodedRawData = 0xEE11EF11`)

| Кнопка | Command | Address |
| --- | --- | --- |
| POWER | `0x1D` | `0xEF11` |
| MUTE | `0x02` | `0xEF11` |
| F− (фокус) | `0x1B` | `0xEF11` |
| Источник | `0x1F` | `0xEF11` |
| F+ (фокус) | `0x20` | `0xEF11` |
| ▲ Up | `0x09` | `0xEF11` |
| ▼ Down | `0x01` | `0xEF11` |
| ◀ Left | `0x0A` | `0xEF11` |
| ▶ Right | `0x08` | `0xEF11` |
| OK | `0x0B` | `0xEF11` |
| Назад | `0x0D` | `0xEF11` |
| MENU | `0x1E` | `0xEF11` |
| HOME | `0x1A` | `0xEF11` |
| − (Vol −) | `0x15` | `0xEF11` |
| + (Vol +) | `0x11` | `0xEF11` |

## Сборка

В репозитории есть GitHub Actions workflow `.github/workflows/build.yml`:
при push в `main` (или вручную через Actions → Build APK → Run workflow) он собирает
debug-APK и выкладывает его артефактом `BYINTEK-X20-Remote-APK`.

Локальная сборка (нужны JDK 17 и Android SDK 34):

```powershell
gradle assembleDebug
```

APK появится в `app/build/outputs/apk/debug/app-debug.apk`. В приложении используются
только системные API Android; разрешение на интернет не запрашивается.
