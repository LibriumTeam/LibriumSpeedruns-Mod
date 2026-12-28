# Building Librium Speedruns

For installation and gameplay, see the [player guide](README.md). For test commands, coverage and known gaps, see [TESTING.md](TESTING.md).

## Compatibility

These are the targets for **Librium Speedruns 1.2.0**. The Java column refers to the game runtime. The build may need additional JDKs.

| Minecraft | Loader and dependencies | Java | Gradle project |
| --- | --- | --- | --- |
| 1.12.2 | Forge 14.23.5.2864 | 8 | `ports/forge-1.12.2` |
| 1.16.5 | Fabric Loader 0.20.1, Fabric API 0.42.0+1.16 | 8 | `ports/fabric-1.16.5` |
| 1.18.2 | Fabric Loader 0.20.1, Fabric API 0.77.0+1.18.2 | 17 | `ports/fabric-1.18.2` |
| 1.20.1 | Fabric Loader 0.20.1, Fabric API 0.92.13+1.20.1 | 17 | `ports/fabric-1.20.1` |
| 1.21.1 | Fabric Loader 0.20.1, Fabric API 0.116.19+1.21.1 | 21 | `ports/fabric-1.21.1` |
| 1.21.11 | Fabric Loader 0.20.1, Fabric API 0.141.6+1.21.11 | 21 | `ports/fabric-1.21.11` |
| 26.3 | Fabric Loader 0.20.1, Fabric API 0.166.0+26.3 | 25+ | Root |
| 26.4.1 | Fabric Loader 0.20.1, Fabric API 0.170.1+26.4.1 | 25+ | Root |

## Build a JAR

From the repository root, open a terminal in **Windows PowerShell 5.1** or **PowerShell 7**. The IntelliJ IDEA terminal works too.

```powershell
./build-mod.ps1 -List                   # Show available targets
./build-mod.ps1 -Version 26.3            # Build one target
./build-mod.ps1 -Version 1.20.1,1.21.1   # Build two targets
./build-mod.ps1 -All                     # Build every target
```

With no arguments, the script prompts for a version. Press Enter to use the default in [mod-ci.json](mod-ci.json). That file also selects the Gradle project and arguments for each target.

**Output:** `build/dist/speedruns-mod-<Minecraft>-<mod version>.jar`. The mod version comes from [gradle.properties](gradle.properties).

For all eight targets, install **JDK 8, 17, 21 and 25 or newer for 26.x**. The script checks toolchains before building and searches `~/.jdks`. To point it to a custom installation, set the corresponding variable before running the build:

```powershell
$env:JAVA_HOME_8_X64 = 'C:\path\to\jdk8'
```

## Local development

> [!WARNING]
> `config/librium-speedruns.json` contains a private device token. Never commit it, post it in issues or share it with another player. Use an isolated game profile and test accounts for development.

Close the game before editing the configuration. Set these fields in the existing JSON file, then restart Minecraft.

| Field | Local development | Default |
| --- | --- | --- |
| `site` | `http://localhost:4003` | `https://libriumhub.com` |
| `api` | `http://localhost:4001/speedruns` | `https://libriumhub.com/api/speedruns` |

Use absolute HTTP(S) URLs without a query string or fragment. **Changing the API clears the saved session.** Link the client again against the new backend. Enable speedruns on the backend and set `SPEEDRUNS_REALTIME_ENABLED=true` for live updates.

## How synchronization works

- **Assignment updates.** The client connects to the API’s `/realtime` endpoint over WebSocket. A change, cancellation or reconnect triggers a fresh `GET /mod/runs/current`. The REST response determines the current assignment. Manual refresh also works without WebSocket.
- **Session recovery.** Only one client per account receives live updates. A new connection replaces the previous one. Temporary network failures trigger retries. A revoked device or expired refresh session requires linking again.
- **Notification history.** `config/librium-speedruns-state.json` stores the last displayed run ID and revision to avoid duplicate prompts after a restart.
- **Timing.** The server determines the official time and status. After an abrupt disconnect it estimates the pause time from the last client signal.
- **Item detection.** The client compares inventory counts against the starting quantity. This check is not an anti-cheat mechanism. When retrying an operation with an unknown outcome, reuse its original `eventId` or `requestId`.
