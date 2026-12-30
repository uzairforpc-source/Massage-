# Simple Call (Trrn Relay) Wire Protocol Specification (v3.0.0)

Simple Call bridges a physical dual-SIM Android Gateway (`com.trrn.relay`) and a native iOS CallKit companion (`com.trrn.relay.actor`) over local Wi-Fi, Hotspot, or VPN.

## 1. Transport & Discovery

| Layer | Transport | Port | Purpose |
| :--- | :--- | :--- | :--- |
| Discovery | mDNS / DNS-SD + UDP beacon | `5353` / `47805` | Advertises `_trrn._tcp` and sends `TRRN|<deviceId>|<ip>|<port>` presence beacons |
| Signaling | WebSocket (`ws://` local LAN) | `47800` | Handshake, auth, host status, call control, SMS sync, recordings, controls |
| Audio | UDP (directional AES-256-GCM) | `47804` | Bidirectional 16 kHz 16-bit mono audio, 20 ms frames (Opus / IMA ADPCM / PCM) |
| Mirror | TCP | `47806` | Length-prefixed screen mirroring packets |

### mDNS TXT Records (`_trrn._tcp`)

- `id`: Unique Gateway device ID (`trrn-xxxxxxxx`)
- `ip`: Gateway local IPv4 address
- `udp`: UDP audio port (`47804`)
- `v`: Protocol version (`1`)
- `carrier`: Active SIM carrier name
- `hal`: Audio HAL status (`SUPPORTED`, `UNSUPPORTED_TELEPHONY_SINK`, `UNSUPPORTED_VOICE_CALL_SOURCE`, `NO_ROOT_PRIVILEGE`)

## 2. Pairing & Discovery Priority

```text
trrn://pair?id=<deviceId>&name=<deviceName>&ip=<lanIp>&port=47800&token=<authToken>&pin=<6digitPin>&v=1
```

Discovery priority on Terminal/iOS:
1. Remembered/known Gateway IPs + token (fastest reconnect; 6-digit PIN disabled after binding)
2. UDP presence beacon (`:47805`) & mDNS `_trrn._tcp` discovery
3. Detected local subnet gateway (`.1`) and same-subnet scan, falling back to common hotspot IPs only if needed
4. Reconnect with exponential backoff: `1s, 2s, 4s, 8s, 16s, 30s` cap.

## 3. WebSocket Signaling Messages (`:47800`)

All messages are UTF-8 JSON objects containing a `type` field.

### Handshake, Auth & Audio Settings
- **Gateway -> Terminal (`HELLO`)**: `{ "type": "HELLO", "protocolVersion": 1, "deviceId": "...", "deviceName": "...", "role": "gateway", "timestamp": 1700000000000 }`
- **Terminal -> Gateway (`AUTH`)**: `{ "type": "AUTH", "protocolVersion": 1, "deviceId": "...", "token": "...", "pin": "482910" }`
- **Gateway -> Terminal (`AUTH_OK` | `AUTH_ERROR`)**: Grants `sessionToken`, `udpSessionKey`, `udpPort: 47804`, and `voiceBoostPercent` (default `160`, range `100..200`).
- **Gateway -> Terminal (`HOST_STATUS`)**: Reports SIM readiness, root/priv-app permissions, `audioHalStatus`, `audioDiagnostic`, `voiceBoostPercent`, connected terminal count, and active call state.
- **Terminal -> Gateway (`SET_VOICE_BOOST`)**: `{ "type": "SET_VOICE_BOOST", "voiceBoostPercent": 160 }` — bidirectional soft-knee limited voice boost on Android gateway.

### Call Flow, Safety & Recordings
- **Terminal -> Gateway (`DIAL`)**: `{ "type": "DIAL", "deviceId": "...", "number": "+14155550199", "simSlot": 0, "requestId": "req-1" }`
- **Emergency Guard**: Rejects emergency numbers (`911`, `112`, `999`, `000`, `110`, `119`, etc.) with `ERROR { code: "EMERGENCY_NUMBER_BLOCKED" }`.
- **Gateway -> Terminal (`CALL_STATE`)**: Emits `DIALING`, `RINGING`, `ACTIVE`, `ENDED`, or `FAILED`.
- **Gateway -> Terminal (`AUDIO_START` / `AUDIO_STOP`)**: Starts or stops UDP `:47804` streaming when entering/leaving `ACTIVE`.
- **Terminal -> Gateway (`HANGUP` / `ANSWER` / `REJECT` / `HOLD`)**: Call control via Android `TelecomManager` / `InCallService`.
- **Recordings**:
  - `RECORD_START` / `RECORD_STOP` -> `RECORDING_STATE`
  - `RECORDINGS_LIST` -> `RECORDINGS_DATA` (metadata list)
  - `RECORDING_GET { recordingId }` -> `RECORDING_FILE { recordingId, success, recordingBase64 }` (`.wav` saved atomically on iOS)
  - `RECORDING_DELETE { recordingId }` -> `RECORDINGS_DATA`
- **Bidirectional (`HEARTBEAT`)**: Every 5 seconds.
- **SMS**: `SMS_RECEIVED`, `SMS_SEND`, `SMS_SENT`, `SMS_DELETE`, `SMS_MARK_READ`.

## 4. UDP Audio Packet Format (`:47804`)

- **Payload**: 16,000 Hz, 1 channel (mono), signed 16-bit little-endian PCM, 20 ms per frame = **320 samples (640 bytes raw)**.
- **Header (12 bytes, big-endian)**:
  - Bytes `0..1`: Magic `0x5452` (`"TR"`)
  - Byte `2`: Protocol version (`0x01`)
  - Byte `3`: Flags:
    - `0x01` = AES-256-GCM encrypted raw PCM
    - `0x03` = AES-256-GCM encrypted IMA ADPCM (4:1 fallback)
    - `0x05` = AES-256-GCM encrypted Opus (RFC 6716 default)
  - Bytes `4..7`: `uint32` packet sequence number (checked against a **64-packet sliding replay window**)
  - Bytes `8..11`: `uint32` timestamp (ms)
- **Ciphertext & Directional Keys**:
  - Bytes `12..23`: 12-byte random GCM nonce (`4-byte session prefix + 8-byte monotonic counter`)
  - Remaining bytes: AES-256-GCM ciphertext + 128-bit GCM auth tag (AAD = 12-byte header)
  - **Directional keys**: Android and iOS derive separate AES-256 keys for each direction so reflected/crossed packets cannot decrypt:
    - Gateway → Terminal: `SHA-256("<udpSessionKey>:g2t")`
    - Terminal → Gateway: `SHA-256("<udpSessionKey>:t2g")`
  - Both Android and iOS must be updated to **3.0.0** together so directional keys match.
