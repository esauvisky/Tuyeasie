# Tuyeasie

Tuya will sell you a smart plug, then ask for a developer account, a cloud project and an expiring API trial before it admits the thing has a local key. Tuyeasie skips that part.

When enough people started using it, Tuya even banned our account-creation API endpoints to keep the lock-in going. So we reverse-engineered Smart Life a second time, switched to the same guest flow their own app uses, and added a built-in updater in case they get creative again.

Tuyeasie is an Android app that pairs a Tuya device from your phone and adds it to Home Assistant with local control. No Smart Life app, no IoT portal, no `tinytuya wizard`.

### Demo video

https://github.com/user-attachments/assets/8f3c6d8b-b455-4325-b91d-92f2a32dade3

## Quick start (1-minute setup)

https://github.com/user-attachments/assets/5b8c5b6d-fb3d-4311-a162-6141abe97b28

1. Install the APK from [GitHub Releases](https://github.com/esauvisky/Tuyeasie/releases/latest).
2. Finish the 3-step setup: pick the 2.4 GHz Wi-Fi your devices should join, optionally connect Home Assistant (the app searches your LAN and **Create a token** opens the admin token page; skip it if you only want local keys), and either start with a temporary guest session or sign in with an existing Tuya account.
3. Open **Pair**, put the device in pairing mode, tap it, and give it a name.
4. With Home Assistant connected, tap **Add** on the integration you want (or **Install** if Tuya Local or Local Tuya is missing).

Devices go into Home Assistant through [Tuya Local](https://github.com/make-all/tuya-local) or [Local Tuya](https://github.com/xZetsubou/hass-localtuya); with Home Assistant Marketplace or HACS available, the app installs whichever is missing inline. The phone and Home Assistant must be on the same network. Pairing uses the internet once; after that the device is controlled locally.

## How it works

Tuya firmware requires a one-time cloud handshake during pairing to generate and return each device's local key. Instead of sending you through Tuya's developer portal and expiring IoT trial, Tuyeasie uses Tuya's Android App SDK (the same one Smart Life uses) with a background guest session to pair the device and read its local key, device ID, schema, and LAN protocol version.

- **Local after setup.** Once Tuyeasie hands those credentials to Home Assistant (Tuya Local, Local Tuya, ONVIF, or Generic Camera), all control happens 100% over your LAN. Tuyeasie is not in the loop afterwards, and you can block the device from the internet on your router/VLAN just like any other local Tuya setup.
- **What happens if Tuya blocks the API again.** Your already-paired Home Assistant devices keep working locally without interruption, because Home Assistant already has their local keys and talks directly to them on your LAN. Only pairing *new* devices (or cloud-side actions inside Tuyeasie like renaming or unpairing) touches Tuya's servers.
- **Why this auth flow is harder for Tuya to break.** Tuyeasie uses the same guest-session flow Smart Life uses for its own "Try Now" mode (except for strong-bind devices like cameras and locks, where Tuya requires a registered email account).

## Features

- **Pair from your phone, no signup required.** Bluetooth and Wi-Fi hotspot pairing without Smart Life or a Tuya developer account. Uses a single Tuya account per phone: starts with a temporary guest session for normal devices, and upgrades in place (or transfers devices to an existing account) only when a camera, lock, or other strong-bind device requires a registered account.
- **Home Assistant is optional.** Leave it empty to just pair devices and grab their local keys. Connect it and the app finds Home Assistant on your network automatically.
- **Add to Home Assistant & switch profiles.** Recommends [Tuya Local](https://github.com/make-all/tuya-local) when a matching profile exists (showing which profile was picked and letting you switch profiles afterwards) and [Local Tuya](https://github.com/xZetsubou/hass-localtuya) for everything else (one entity per data point, plus IR blaster remotes that learn and send codes).
- **Install missing integrations inline.** Missing Tuya Local or Local Tuya rows show right on the device page with an **Install** button using Home Assistant Marketplace (or [HACS](https://hacs.xyz) on older Home Assistant versions).
- **One-tap IP updates.** When a device gets a new IP on your LAN, Tuyeasie spots the stale Home Assistant entries (Tuya Local, ONVIF, and Generic Camera) and updates them in one tap.
- **Fast, live discovery & clean device page.** Product picture, IP, real Tuya LAN protocol version, online status, and tap-to-copy local key up top. Probes common ports plus Tuya UDP and ONVIF in seconds with live results, with a full 65k port scan and raw identifiers under **Network and advanced**.
- **Read and write data points.** View the device's schema and live values, with controls for booleans, enums, numbers, bitmaps, strings, and raw hex.
- **Built-in GitHub updates.** Checks GitHub Releases on launch, renders the changelog, downloads the APK with progress, and opens Android's installer.
- **Move settings between devices.** Export your Tuya session/account, Home Assistant, Wi-Fi, device, and camera settings, then import them on another phone or tablet (encrypted with your own passphrase, or an extractable app-wide key if left empty).

## Cameras

Tuyeasie is not just for cameras, but they get extra attention. It discovers ONVIF services and RTSP streams automatically (main and substreams) and enables ONVIF during pairing when the camera exposes a switch for it.

Choose how each camera goes into Home Assistant:

- **Tuya Local** for device controls and settings.
- **ONVIF** for the camera's supported video and control features.
- **Generic Camera** for each verified RTSP stream, with entity IDs derived from the device name (such as `camera.garage_camera` and `camera.garage_camera_substream`).

These can be combined: use Tuya Local for controls and ONVIF or Generic Camera for video, or add several integrations for the same device.

## Technical details (for nerds)

- **Pairing & key extraction:** Supports Bluetooth multi-mode and Wi-Fi AP hotspot onboarding using Tuya's consumer Android SDK rather than the developer IoT portal. Once activated, the device's `devId`, `localKey`, `productId`, and DP schema are read once; Tuya's session and credentials are stored locally in Android `EncryptedSharedPreferences`. Devices that Tuya requires a registered account for (such as cameras and locks) are detected automatically during pairing.
- **Real LAN protocol version & discovery:** Tuya's cloud only reports the *cloud* protocol version (`2.2`/`2.3`), not the LAN version. Tuyeasie listens on UDP `6666`/`6667` and actively probes UDP `7000` (for silent protocol 3.5 devices) to read the actual LAN version (`3.3`/`3.4`/`3.5`), local IP, product key, and UUID. It never sends `auto` to Tuya Local (which can hang for minutes on 3.5 devices), instead trying explicit versions sequentially so single-connection Tuya devices are never contended. Service discovery checks common ports plus WS-Discovery (UDP `3702`), with an optional full 65,535-port TCP sweep.
- **Camera DP & ONVIF probing:** Camera DP IDs vary across products, so Tuyeasie resolves them dynamically by schema code before enabling ONVIF. It repairs malformed ONVIF XML from budget camera firmware during probing and verifies main/substream RTSP feeds before registering them.
- **Home Assistant automation & IP updates:** Talks directly to Home Assistant's REST config-flow, options-flow, reconfigure, and WebSocket APIs (including installing missing `tuya_local` / `localtuya` through Home Assistant Marketplace or HACS). On sync, it reads the configured host of Tuya Local, ONVIF, and Generic Camera entries so an IP change on the LAN can be pushed to all of them in one tap.
- **Encrypted backups:** Exported settings backups keep identifiers readable while sealing tokens, passwords, session data, and stream URLs with AES-256-GCM (PBKDF2-HMAC-SHA256, 210,000 iterations when a passphrase is provided).

## Limitations

- Android only.
- The device must be in pairing mode. If it is already in Smart Life, remove it there first.
- The phone must be near the device while pairing.
- Some camera firmware returns malformed ONVIF XML. The app repairs it for its own probing, but Home Assistant's ONVIF integration may still time out on it. Use Generic Camera for those cameras.
- The app includes a Tuya App SDK key, which Tuya's SDK requires.

## License

MIT.
