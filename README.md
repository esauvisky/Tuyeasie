# Tuyeasie

Tuya will sell you a smart plug, then ask for a developer account, a cloud project and an expiring API trial before it admits the thing has a local key. Tuyeasie skips that part.

When enough people started using it, Tuya even banned our account-creation API endpoints to keep the lock-in going. So we reverse-engineered Smart Life a second time, switched to the same guest flow their own app uses, and added a built-in updater in case they get creative again.

Tuyeasie is an Android app that pairs a Tuya device from your phone and adds it to Home Assistant with local control. No Smart Life app, no IoT portal, no `tinytuya wizard`.

<!-- DEMO VIDEO: upload /tmp/arec-07:33:55-demo.mp4 to GitHub and paste the asset URL here -->
**Demo video:** `<paste demo video URL>`

## Quick start

<!-- ONE-MINUTE SETUP VIDEO: upload /tmp/arec-07:32:13-one-minute-setup.mp4 to GitHub and paste the asset URL here -->
**1-minute setup video:** `<paste one-minute setup video URL>`

1. Install the APK from [GitHub Releases](https://github.com/esauvisky/Tuyeasie/releases/latest).
2. Finish the 3-step setup: pick the 2.4 GHz Wi-Fi your devices should join, optionally connect Home Assistant (the app searches your LAN and **Create a token** opens the admin token page; skip it if you only want local keys), and either start with a temporary guest session or sign in with an existing Tuya account.
3. Open **Pair**, put the device in pairing mode, tap it, and give it a name.
4. With Home Assistant connected, tap **Add** on the integration you want (or **Install** if Tuya Local or Local Tuya is missing).

Devices go into Home Assistant through [Tuya Local](https://github.com/make-all/tuya-local) or [Local Tuya](https://github.com/xZetsubou/hass-localtuya); with Home Assistant Marketplace or HACS available, the app installs whichever is missing inline. The phone and Home Assistant must be on the same network. Pairing uses the internet once; after that the device is controlled locally.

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

## Limitations

- Android only.
- The device must be in pairing mode. If it is already in Smart Life, remove it there first.
- The phone must be near the device while pairing.
- Some camera firmware returns malformed ONVIF XML. The app repairs it for its own probing, but Home Assistant's ONVIF integration may still time out on it. Use Generic Camera for those cameras.
- The app includes a Tuya App SDK key, which Tuya's SDK requires.

## License

MIT.
