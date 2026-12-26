# Souhi Transport for Nukkit-MOT

> **Experimental.** On the tested MOT 1.26.60-R1 and 1.26.70 builds the
> authenticated Transport handshake succeeds, then the server asks for a
> second Bedrock encryption handshake. The TCP connector in Transport-WD
> does not negotiate that stream. These builds do not reach player spawn
> through this connector. Keep authentication and encryption enabled.

`transport-nk-mot` is the Nukkit-MOT backend for Souhi's shared Transport v2 protocol. It replaces the RakNet path between WaterdogPE and Nukkit-MOT with an authenticated, encrypted TCP connection and sends Bedrock batches through MOT's normal `Network.processBatch` and `Player.handleDataPacket` pipeline.

> The protocol is shared with [`transport-wd`](https://github.com/souhiac/transport-wd), [`transport-pm`](https://github.com/souhiac/transport-pm), [`transport-nk`](https://github.com/souhiac/transport-nk), and [`transport-pnx`](https://github.com/souhiac/transport-pnx). Configure the same secret key on WaterdogPE and Nukkit-MOT.

This backend is separate from the Cloudburst Nukkit backend, `transport-nk`. It targets the published `com.nukkit-mot:nukkit-mot:1.26.60-R1` artifact and was checked against upstream commit [`c077b481c4c69b2e6a9974ab297583ecdfc70e87`](https://github.com/MemoriesOfTime/Nukkit-MOT/commit/c077b481c4c69b2e6a9974ab297583ecdfc70e87).

## Architecture

```mermaid
flowchart LR
    C[Bedrock client] --> W[WaterdogPE<br/>transport-wd]
    W <-->|TCP + encrypted Transport v2| T[transport-nk-mot]
    T --> N[MOT Network.processBatch]
    N --> S[MOT Player session and packet handlers]
```

```mermaid
sequenceDiagram
    participant W as WaterdogPE
    participant T as Transport MOT
    participant N as MOT Network and Player session
    W->>T: TCP connect + v2 handshake
    T-->>W: Authenticated handshake response
    W->>T: Encrypted forwarded login metadata
    T->>N: Build signed login and queue it
    W->>T: Encrypted ForwardPacket(compressed batch)
    T->>N: Network.processBatch, then Player.handleDataPacket
    N-->>T: Outgoing compressed Bedrock batch
    T-->>W: Encrypted ForwardPacket
```

Each TCP connection has its own Transport encryption state and MOT player session. After the handshake, the backend creates the signed Bedrock login chain from the proxy-vouched username and XUID, and adds `Waterdog_XUID` and `Waterdog_IP` to the client claims. Decoded packets are queued in arrival order and run on the server tick.

The plugin rejects native RakNet player sessions while keeping RakNet Query active, and disables the native NetherNet player listener. WaterdogPE is the only supported player entry point.

## Transport v2 protocol

| ID | Packet | Direction | Payload |
|---:|---|---|---|
| `0x01` | `LoginPacket` | WaterdogPE → MOT | Player IP and port, protocol, XUID, username, compressed client data |
| `0x02` | `DisconnectPacket` | Both | UTF-8 reason |
| `0x03` | `ForwardPacket` | Both | One compressed Bedrock batch |
| `0x04` | `HandshakePacket` | WaterdogPE → MOT | Version, capabilities, 16-byte nonce, HMAC-SHA-256 proof |
| `0x05` | `LatencyPacket` | Both | Timestamp and latency fields |
| `0x08` | `HandshakeResponsePacket` | MOT → WaterdogPE | Version, capabilities, both nonces, HMAC-SHA-256 proof |

The handshake authenticates both peers before login metadata is accepted. HKDF-SHA-256 derives separate keys for each direction. ChaCha20-Poly1305 protects each frame with a direction-bound sequence number. The shared secret is never sent or logged.

## Compression

`ForwardPacket` carries the original Bedrock compression prefix and compressed batch. The backend preserves that payload and asks MOT to decode it with the negotiated protocol and player session. Outgoing MOT packets use the session's negotiated compression and return as Transport `ForwardPacket`s.

Use Zlib or no compression, and set `use-zstd: false` in WaterdogPE. This backend does not support Zstandard batches.

## Configuration

On first start, edit `plugins/SouhiTransportMOT/config.yml`:

```yaml
secret-key: ""
bind-address: "127.0.0.1"
port: 19140
max-frame-bytes: 2097152
handshake-timeout-seconds: 5
login-timeout-seconds: 30
tcp-no-delay: true
```

Set `secret-key` to the existing Transport key configured in WaterdogPE. The plugin refuses to start with an empty or placeholder value and does not generate or log a key.

`max-frame-bytes` is the maximum Transport plaintext frame size, from 64 KiB to 16 MiB, matching WaterdogPE's supported range. The default is 2 MiB on both ends. The decoder also accounts for the AEAD tag, sequence header, and TCP length field. `login-timeout-seconds` bounds the time allowed for MOT's login and resource-pack exchange.

Configure MOT before starting the plugin:

```yaml
# nukkit-mot.yml
network-settings:
  use-waterdog: true
```

Also keep `xbox-auth=true` in `server.properties`. These settings are required
for plugin startup. A successful startup alone does not establish a player session.

Add the backend to WaterdogPE's `servers` map:

```yaml
nukkit-mot:
  address: 127.0.0.1:19140
  server_type: tcp
```

Then choose `nukkit-mot` in `listener.priorities`, or use `/server nukkit-mot`.

## Installation

1. Build the plugin and copy `build/libs/transport-nk-mot-<version>.jar` into MOT's `plugins/` directory.
2. Set `network-settings.use-waterdog: true` in `nukkit-mot.yml` and keep `xbox-auth=true` in `server.properties`.
3. Start MOT once, then set the plugin's `secret-key` to the existing WaterdogPE key.
4. Keep the TCP listener bound to a private interface, reachable only from WaterdogPE.
5. Add the TCP server entry and matching secret key to WaterdogPE's Transport configuration, with `use-zstd: false`.
6. Restart MOT and WaterdogPE to load their configuration changes.

## Build and tests

Requirements: JDK 21. The plugin bytecode targets Java 17, matching MOT's main artifact; MOT also ships Java 21 multi-release classes. MOT is a `compileOnly` dependency from its published Maven artifact and is not bundled in the plugin JAR.

```powershell
.\gradlew.bat --no-daemon clean test jar
```

The tests cover framing limits and overhead, handshake agreement and rejection, directional encryption and replay checks, proxy-forwarded MOT identity claims, and MOT's normal batch decoder.

## Validation

- CI builds the plugin and runs the unit tests on every push and pull request to `main`.
- Live validation against WaterdogPE has not been performed: a real login and gameplay check is still pending. Verify the backend with your WaterdogPE and MOT versions before deploying a release.

## Releases

GitHub Actions runs the tests and builds the plugin JAR on pushes and pull requests to `main`. Pushing a `vX.Y.Z` tag triggers a release build; the workflow checks the tag against `build.gradle.kts` and `plugin.yml`, then attaches the JAR to the GitHub release.
