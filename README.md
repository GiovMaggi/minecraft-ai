# minecraft-ai

Play survival Minecraft with an AI friend. One command opens a world, and the AI joins it as its own
player: it chops wood, mines, builds, fights, and does what you ask in the chat, in any language.

It plays through the game itself. It does not look at your screen or use your mouse and keyboard.

## What you need

- **Linux** (Fedora, Debian, Ubuntu, Arch and their relatives) or **Windows 11**, x86-64, with about 8 GB of free memory
- **[Prism Launcher](https://prismlauncher.org)**, open, with your account and a separate offline account for the bot.
  To add one for the bot: *Accounts > Manage Accounts > Add Offline*.
- Install and sign in to the command-line AI you want to use. The default uses Haiku 5.5 at high effort
  with a Pro, Max, or Ultra subscription. GPT-6.1 Terra at medium effort uses the OpenAI CLI with a subscription sign-in.
  Each provider uses its own subscription limits.

## Install the terminal commands

**Linux**

```sh
curl -fsSL https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/refs/tags/v1.1.2/minecraftai.sh | sh -s -- install
```

The commands are installed in `~/.local/bin`. Open a new terminal if the installer adds it to your shell's PATH.

**Windows PowerShell**

```powershell
& ([scriptblock]::Create((irm https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/refs/tags/v1.1.2/minecraftai.ps1))) install
```

The installer adds the commands to your user PATH. The same names work on both systems.

| Command | What it does |
|---|---|
| `minecraftai` | Chooses your Prism instance and starts the most recent world |
| `minecraftkill` | Saves the world and closes the game and bot |
| `minecraftswitchcodex` | Selects GPT-6.1 Terra at medium effort |
| `minecraftswitchclaude` | Selects Haiku 5.5 at high effort |

The selection stays in effect until you switch again. If the game is running, both clients reconnect to
the saved world. A switch while stopped prepares the next launch. Run `minecraftai status` to see the
selected model.

The first time, it asks for two account names, exactly as Prism Launcher shows them: yours, and the bot's.
It remembers both accounts. Each start offers a numbered list of compatible Prism instances for your client.
Choose an existing Minecraft 26.3 instance or choose **0** for **Minecraft AI (you)**. Press Enter to reuse
your last selection. The list includes compatible instances in Prism's additional instance folders.
The first start can take a few minutes while Prism downloads the game.

By playing you accept the [Minecraft EULA](https://aka.ms/MinecraftEULA).

## Play

Type in the game chat (`T`):

| You type | What happens |
|---|---|
| `player, get some wood` | The bot does it. Start with `player` so it knows you mean it. |
| `player, follow me` / `come here` / `give me 5 torches` | It plays along with you |
| `player, stop` | It stops and waits |
| `newnew` | **Deletes this world for good** and starts a new one. It must be the whole message. |

You are an operator, so commands like `/gamemode creative` work. The bot is not: it always plays plain
survival. It is told which mode you are in, and in spectator mode it knows you are only watching.

## Commands

Pass an argument to `minecraftai`:

| Command | What it does |
|---|---|
| *(nothing)* | Open the world |
| `stop` | Save the world and close everything this opened |
| `status` | Show what is running |
| `watch` | Look through the bot's eyes |
| `newnew` | Same as typing it in the chat |
| `accounts` | Choose your account and the bot's again |
| `logs` | Follow the log |
| `report` | Write an error report file |

You can also run the launcher from a downloaded package using `./minecraftai.sh` or `.\minecraftai.ps1`.

## Good to know

- The release includes the mods, mod loader, Prism version metadata, and Java. First setup still needs
  Minecraft and its assets from Mojang. Sign-in and model inference use the installed CLI and its online service.
- The bot runs headlessly in **Minecraft AI**, which holds the shared world at `minecraft/server/world`.
  Your chosen Prism instance supplies the visible client. Provider switches and world resets reuse the
  instance selected for the running session.
- The world and dashboard bind to localhost. Run `status` for the dashboard URL (normally
  `http://127.0.0.1:8091/`). If it asks for a key, use `api.authKey` from the bot instance's
  `minecraft/config/mindcraft.json`.
- The model can invoke in-game tools. Filesystem, shell, voice, and network tools are disabled.
- For subscription-only billing, keep paid usage credits off in your provider account. The bot pauses when
  the provider rejects a turn at the usage limit. Mindcraft's separate hourly token cap starts disabled.
- **It is not perfect.** It can get lost, die, or misunderstand you. Its path-finding also knows where ores are
  without seeing them.

## When something goes wrong

The script says what is wrong and writes `error-report.txt`, with keys, email addresses and your user folder
redacted where recognized. Review it before attaching it to an issue. Everything is kept in `~/.local/share/minecraft-ai` on Linux and
`%LOCALAPPDATA%\minecraft-ai` on Windows.

The launcher checks the open Prism process, common install locations, and portable data folders.
Linux also supports the standard Flatpak install. Set `MINECRAFT_AI_PRISM` to an executable path or
`MINECRAFT_AI_PRISM_DATA` to a custom data folder if automatic detection misses your setup.

The launcher searches PATH and common native, npm, pnpm, and version-manager locations for a CLI
with an active subscription login. For a custom location, set `MINECRAFT_AI_CLI` for Haiku or
`MINECRAFT_AI_CODEX` for Terra to the full executable path.

**To remove it:** run `stop`, delete that folder, and remove the "Minecraft AI" and "Minecraft AI (you)" instances in Prism Launcher.
The world is in that instance, so it goes too.

## For developers

- `./build.sh` builds `minecraft-ai.jar` (JDK 25). The build is reproducible, and CI checks that the committed jar matches.
- `localci run --require-windows` runs unit tests and integration tests on Fedora, Debian, Ubuntu, Arch
  and Windows 11. The integration tests use a real Minecraft server with substitutes for Prism, the
  game clients, and the AI subscription.
- `scripts/install-hook.sh` runs the CI before every push.

## License

[MIT](LICENSE). The bundled parts keep their own licenses: see [NOTICE.md](NOTICE.md).
