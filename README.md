<p align="center">
  <a href="src/main/resources/assets/speedruns-mod/icon.png"><img src="src/main/resources/assets/speedruns-mod/icon.png" width="160" height="160" alt="Librium Speedruns — a crowned runner reaching for a diamond"></a>
</p>

<h1 align="center">Librium Speedruns</h1>

<p align="center">
  <strong>How fast can you get the target item?</strong><br>
  A client-side mod for Minecraft Java Edition on Fabric and Forge.
</p>

<p align="center">
  <a href="https://libriumhub.com/speedruns/start">Start a challenge</a> ·
  <a href="https://libriumhub.com/speedruns/rules">Read the rules</a> ·
  <a href="https://libriumhub.com/speedruns/mod">Mod guide</a>
</p>

Each [LibriumHub challenge](https://libriumhub.com/speedruns) gives you a **server** and a **target item**. The mod shows you both before you join, starts the timer when you enter the server, and sends your time to LibriumHub when you obtain the item.

Already carrying the target? You’ll need to get **one more**. Moving an item between slots or dropping it and picking it back up won’t finish the run.

## 📦 Install the mod

1. Check which **Minecraft Java Edition** versions the server accepts. Pick a matching profile in your launcher.
2. Install the loader for that profile. On Fabric, add the matching **Fabric API** JAR to the profile’s `mods` folder.
3. Put the matching Librium Speedruns `.jar` in the profile’s `mods` folder. Launch the game and look for **Librium Speedruns** on the main menu.

| Loader | Supported Minecraft versions |
| :--- | :--- |
| **Fabric** + Fabric API | 1.16.5, 1.18.2, 1.20.1, 1.21.1, 1.21.11, 26.3, 26.4.1 |
| **Forge** | 1.12.2 |

Use **one build** for your exact game version. For example, on Minecraft 1.21.1 with mod version 1.2.0, use `speedruns-mod-1.21.1-1.2.0.jar`. See [exact dependency versions](DEVELOPMENT.md#compatibility) if you need help choosing a loader or Java version.

## 🏁 Your first run

The in-game buttons are in Russian. Their labels appear alongside the English instructions below.

1. **Link your account.** Open **Librium Speedruns** → **Привязать аккаунт** (Link account). Select **Открыть страницу привязки** (Open linking page), enter the one-time code shown in Minecraft, and confirm.
2. **Get a challenge.** Read the [rules](https://libriumhub.com/speedruns/rules), then [start a challenge](https://libriumhub.com/speedruns/start) on LibriumHub and choose to play with the mod.
3. **Check your target.** Open **Ваше задание** (Your assignment) in the mod menu. Check the server and item, then select **Начать и подключиться** (Start and connect).
4. **Get the item.** The timer starts when you join the server. Once you obtain the target, the mod detects it in your inventory and sends the result automatically.

> [!TIP]
> Already in a world? Press **J** when a challenge notification appears. You can change this shortcut in Minecraft’s controls.

## 💬 During a run

**What if I disconnect?** Your attempt pauses. Rejoin the assigned server to continue. LibriumHub keeps the official time.

**What if I die or cancel?** The attempt ends and the timer resets. You can retry the same challenge.

**Why can’t I see my assignment?** Select **Обновить задание** (Refresh assignment). If you linked a second client, select **Подключить этот клиент** (Connect this client) on the one you want to use. Only one client can receive live updates at a time.

---

[Build from source](DEVELOPMENT.md) · [Testing](TESTING.md) · [MIT License](LICENSE)
