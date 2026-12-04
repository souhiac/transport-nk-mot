# Souhi Transport for Nukkit-MOT

`transport-nk-mot` is Souhi Transport v2's dedicated Nukkit-MOT backend. It uses an authenticated TCP connection from WaterdogPE, then hands Bedrock batches to Nukkit-MOT's regular `Network.processBatch` and `Player.handleDataPacket` pipeline.

This backend is separate from the [Cloudburst Nukkit backend](https://github.com/souhiac/transport-nk). It targets the published `com.nukkit-mot:nukkit-mot:1.26.60-R1` artifact and was checked against upstream commit [`c077b481c4c69b2e6a9974ab297583ecdfc70e87`](https://github.com/MemoriesOfTime/Nukkit-MOT/commit/c077b481c4c69b2e6a9974ab297583ecdfc70e87).

## Authentication and identity

The v2 handshake authenticates both peers before the backend accepts login metadata. HKDF-SHA-256 derives separate directional keys; ChaCha20-Poly1305 protects each frame with direction-bound sequence numbers. The shared key is never sent or logged.

After the authenticated handshake, the backend creates the signed Bedrock login chain from the proxy-vouched username and XUID, and adds `Waterdog_XUID` and `Waterdog_IP` to the client claims. MOT's Waterdog path requires `network-settings.use-waterdog: true`; with that setting and `xbox-auth: true`, MOT recognizes the proxy login as authenticated. The plugin fails closed if either setting is disabled.

The plugin rejects native RakNet player sessions while keeping RakNet Query active, and disables the native NetherNet player listener. Keep the TCP listener bound to a private interface and reachable only from WaterdogPE. The unit tests verify identity claims and encrypted framing, but do not replace a live Waterdog login and gameplay check.

## Packet and batch handling

`ForwardPacket` carries the original Bedrock compression prefix and compressed batch. The backend preserves that payload and asks MOT to decode it with the negotiated protocol and player session. Decoded packets are queued in arrival order and run on the server tick through `Player.handleDataPacket`. Outgoing MOT packets use the session's negotiated compression and return as Transport `ForwardPacket`s.

Use Zlib or no compression; configure `use-zstd: false` in WaterdogPE. This backend does not support Zstandard batches.

## Configuration

On first start, edit `plugins/SouhiTransportMOT/config.yml` and set `secret-key` to the existing Transport key configured in WaterdogPE. The plugin refuses to start with an empty or placeholder value and does not generate or log a key.

Configure MOT before starting the plugin:

```yaml
# nukkit-mot.yml
network-settings:
  use-waterdog: true
```

Keep `xbox-auth: true` in `server.properties`. The plugin disables native NetherNet players, rejects player sessions created by the native RakNet interface, and keeps RakNet Query available. Its authenticated TCP backend is the only supported player entry point.

The plugin configuration contains no secret:

```yaml
secret-key: ""
bind-address: "127.0.0.1"
port: 19140
max-frame-bytes: 2097152
handshake-timeout-seconds: 5
login-timeout-seconds: 30
tcp-no-delay: true
```

`max-frame-bytes` is the maximum Transport plaintext frame size, from 64 KiB to 16 MiB, matching WaterdogPE's supported range. The default is 2 MiB on both ends. The decoder also accounts for the AEAD tag, sequence header, and TCP length field. `login-timeout-seconds` bounds the time allowed for MOT's login and resource-pack exchange.

Add the backend to WaterdogPE's `servers` map:

```yaml
nukkit-mot:
  address: 127.0.0.1:19140
  server_type: tcp
```

Set the same existing secret on WaterdogPE, keep `use-zstd: false`, then choose `nukkit-mot` in `listener.priorities` or use `/server nukkit-mot`.

## Build and tests

Build and runtime requirements: JDK 21. The plugin bytecode targets Java 17, matching MOT's main artifact; MOT also includes Java 21 multi-release classes. The plugin compiles against MOT's published Maven artifact as a `compileOnly` dependency and bundles no MOT classes.

```powershell
.\gradlew.bat --no-daemon clean test jar
```

Tests cover framing limits and overhead, handshake agreement and rejection, directional encryption and replay checks, proxy-forwarded MOT identity claims, and MOT's normal batch decoder.

## Validation

CI builds and tests the plugin. Verify the backend against the intended WaterdogPE and MOT versions before deploying a release; the unit tests alone do not prove live login or gameplay.

## Releases

GitHub Actions runs tests and builds the plugin JAR on pushes and pull requests to `main`. A `vX.Y.Z` tag triggers another clean test/build; the workflow checks that the tag matches `build.gradle.kts` and `plugin.yml`, then attaches the JAR to a GitHub release.
