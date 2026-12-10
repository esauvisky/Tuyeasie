# Tuyeasie

Tuya will sell you a smart plug, then ask for a developer account, a cloud project and an expiring API trial before it admits the thing has a local key. Tuyeasie skips that part.

When enough people started using it, Tuya even banned our account-creation API endpoints to keep the lock-in going. So we reverse-engineered the official Tuya app a second time, switched to the same guest flow their own app uses, and added a built-in updater in case they get creative again.

Tuyeasie is an Android app that pairs a Tuya device from your phone and adds it to Home Assistant with local control. No official Tuya app, no IoT portal, no `tinytuya wizard`.

### Demo video

https://github.com/user-attachments/assets/8f3c6d8b-b455-4325-b91d-92f2a32dade3

## Quick start (1-minute setup)

1. Install the APK from [GitHub Releases](https://github.com/esauvisky/Tuyeasie/releases/latest).
2. Finish the 1-minute setup ([watch the video](https://github.com/user-attachments/assets/5b8c5b6d-fb3d-4311-a162-6141abe97b28)): pick your 2.4 GHz Wi-Fi, optionally connect Home Assistant (skip it if you only want local keys), and optionally connect an existing Tuya account (if you want your existing paired devices to be handled by Tuyeasie).
3. Open **Pair**, put the device in pairing mode, and tap it to pair.
4. Once the device is added, tap **Add** on the integrations you want.

Devices go into Home Assistant through [Tuya Local](https://github.com/make-all/tuya-local) or [Local Tuya](https://github.com/xZetsubou/hass-localtuya). The phone and Home Assistant must be on the same network. You only need an internet connection for the initial pairing. Once that's done, the device is controlled locally and you can cut off its online access.

## Features

- **No-signup pairing:** Bluetooth and Wi-Fi hotspot onboarding using a background guest session (only asks for a registered account when a strong-bind device like a camera or lock requires one).
- **Home Assistant is optional:** Leave it blank to just pair devices and copy local keys.
- **Tuya Local & Local Tuya:** Suggests the best integration for your device and lets you change Tuya Local profiles later if the default one doesn't fit.
- **IP updates:** Spots stale Home Assistant hosts (Tuya Local, ONVIF, Generic Camera) when a device changes IP and updates them in one tap.
- **Fast, live discovery:** Probes common ports plus Tuya UDP and ONVIF in seconds, with a full 65k port scan and raw identifiers under **Network and advanced**.
- **Read and write data points:** Inspect schemas and control booleans, enums, numbers, bitmaps, strings, and raw hex directly.
- **Built-in GitHub updates:** Checks GitHub Releases on launch, shows the changelog, downloads the APK, and opens Android's installer.
- **Portable backups:** Export/import accounts, sessions, HA, Wi-Fi, and camera settings between devices.

## Cameras

Tuyeasie is not just for cameras, but they get extra attention. It discovers ONVIF services and RTSP streams automatically (main and substreams) and enables ONVIF during pairing when the camera exposes a switch for it.

Choose how each camera goes into Home Assistant:

- **Tuya Local** for device controls and settings.
- **ONVIF** for the camera's supported video and control features.
- **Generic Camera** for each verified RTSP stream, with entity IDs derived from the device name (such as `camera.garage_camera` and `camera.garage_camera_substream`).

These can be combined: use Tuya Local for controls and ONVIF or Generic Camera for video, or add several integrations for the same device.

## How it works (for nerds)

Tuya firmware requires a one-time cloud handshake during pairing to generate each device's local key. Instead of sending you through Tuya's developer portal and expiring IoT trial, Tuyeasie uses Tuya's consumer Android SDK (the same one the Tuya Smart app uses) with a background guest session to pair the device and read its `devId`, `localKey`, `productId`, and DP schema once.

- **100% local after setup:** Once Tuyeasie hands the credentials to Home Assistant (Tuya Local, Local Tuya, ONVIF, or Generic Camera), all control runs over your LAN. Tuyeasie is not in the loop afterwards, and you can block the device from the internet on your router/VLAN.
- **If Tuya breaks the API again:** Already-paired Home Assistant devices keep working locally without interruption because HA already has their local keys. Only pairing *new* devices (or cloud actions inside Tuyeasie like renaming or unpairing) touches Tuya's servers, and Tuyeasie uses the same guest flow Tuya's own app relies on for its "Try Now" mode.
- **Local storage & strong-bind detection:** Sessions and credentials stay in Android `EncryptedSharedPreferences`. Devices that Tuya forces onto a registered email account (cameras, locks) are detected automatically during pairing.
- **Real LAN protocol version & discovery:** Tuya's cloud only reports the *cloud* protocol version (`2.2`/`2.3`), not the LAN version. Tuyeasie listens on UDP `6666`/`6667` and actively probes UDP `7000` (for silent protocol 3.5 devices) to read the actual LAN version (`3.3`/`3.4`/`3.5`), IP, product key, and UUID. It never sends `auto` to Tuya Local (which can hang for minutes on 3.5 devices), instead trying explicit versions sequentially so single-connection Tuya devices are never contended.
- **Camera DP & ONVIF probing:** Resolves camera DP IDs dynamically by schema code before enabling ONVIF, repairs malformed ONVIF XML from budget camera firmware during probing, and verifies main/substream RTSP feeds before registering them.
- **Home Assistant automation & IP updates:** Drives Home Assistant's REST config/options/reconfigure flows and WebSocket API directly (including Marketplace/HACS installs), and reads each entry's configured host on sync so IP changes can be pushed in one tap.
- **Encrypted backups:** Exported backups keep identifiers readable while sealing tokens, passwords, session data, and stream URLs with AES-256-GCM (PBKDF2-HMAC-SHA256, 210,000 iterations when a passphrase is set).

## Limitations

- Android only.
- The device must be put into pairing mode. If it is already paired in another app (like Smart Life), remove it there first.
- Existing-account sign-in only works with Tuya Smart (`com.tuya.smart`) accounts; Smart Life (`com.tuya.smartlife`) uses a separate account database. Any Tuya/Smart Life hardware still pairs directly in Tuyeasie once put into pairing mode.
- The phone must be near the device while pairing.
- Some camera firmware returns malformed ONVIF XML. The app repairs it for its own probing, but Home Assistant's ONVIF integration may still time out on it. Use Generic Camera for those cameras.

## License

MIT.
