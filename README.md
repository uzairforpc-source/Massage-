# Simple Call (Trrn Relay) — Android Gateway, iOS CallKit App & Web Preview

Simple Call bridges a physical dual-SIM Android phone (holding the SIM cards) with a native iPhone app over a local Wi-Fi, Hotspot, or VPN connection. Calls, SMS/OTP messages, contacts, call logs, device controls, and live screen mirroring stay on your local network.

- **Android Gateway (`app/`)** — Kotlin + Jetpack Compose app (`applicationId`: `com.trrn.relay`, version `3.0.0` / build `31`) running WebSocket signaling on port `47800`, encrypted UDP audio (Opus / IMA ADPCM / PCM) on port `47804`, and TCP screen mirroring.
- **iOS Companion App (`ios/SimpleCallActor/`)** — Native Swift + SwiftUI + CallKit + AppIntents app (`com.trrn.relay.actor`, version `3.0.0` / build `31`) with Home Screen / Control Center widgets and Keychain-backed pairing storage.
- **Magisk Module (`magisk/`)** — Privileged permission and whitelist overlay for `com.trrn.relay` (grants `CAPTURE_AUDIO_OUTPUT`, `MODIFY_AUDIO_ROUTING`, and `MODIFY_PHONE_STATE`).
- **Interactive Web Preview (`src/`)** — React + TypeScript + Vite preview simulator for testing keypad T9 search, SIM switching, messaging/OTP filtering, call controls, blocking, and settings directly in the browser.

---

## Repository Layout

- `app/` — Android Gateway/Terminal app (Kotlin, Jetpack Compose, C ALSA mixer helper `app/src/main/cpp/trrn_mixer.c`)
- `ios/SimpleCallActor/` — Native iPhone app, CallKit integration, H.264 mirror viewer, and `MessagesWidget` extension
- `magisk/` — Magisk module files matching `com.trrn.relay`
- `.github/workflows/` — GitHub Actions CI workflows for building Android APK and iOS IPA artifacts
- `docs/PROTOCOL.md` — Wire protocol reference (`:47800` WebSocket + `:47804` encrypted UDP audio)
- `src/` — Web preview companion app and pure logic tests (`src/lib/dialerLogic.test.ts`)

---

## Important Security & Compatibility Notes

- **Directional UDP Audio Keys**: Both Android and iOS derive separate AES-GCM keys for each audio direction (`g2t` and `t2g`) plus a 64-packet sliding replay window. **Update and install Android and iOS `3.0.0` together** so call audio decrypts properly.
- **Local Network Transport**: Signaling currently runs over local `ws://` on your LAN/Hotspot/VPN (paired with 6-digit PIN onboarding disabled after binding, 256-bit random tokens stored in Keychain on iOS, role-gated commands, and directional AES-GCM UDP audio). Upgrading signaling to `wss://` requires a separate certificate-pinning/pairing flow so devices can verify each other locally without a public CA.
- **Signing Key**: `app/signing/trrn-debug.p12` is retained for compatibility with in-place updates. When ready, move the keystore into GitHub Actions Secrets and remove it from the repository.

---

## Running & Testing the Web Preview

```bash
# Start dev server on port 3000
npm run dev

# Run pure logic unit tests
npx --yes tsx --test src/lib/dialerLogic.test.ts

# Type-check & build production bundle
npm run lint
npm run build
```

Native Android (`.apk`) and iOS (`.ipa`) builds run via Android Studio / Xcode or the GitHub Actions workflows in `.github/workflows/`.
