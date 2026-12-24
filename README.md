# minecraft-ai

Play survival Minecraft with an AI friend. One command opens a world, and the AI joins it as its own
player: it chops wood, mines, builds, fights, and does what you ask in the chat, in any language.

It plays through the game itself. It does not look at your screen or use your mouse and keyboard.

## What you need

- **Linux** (Fedora, Debian, Ubuntu, Arch and their relatives) or **Windows 11**, x86-64, with about 8 GB of free memory
- **[Prism Launcher](https://prismlauncher.org)**, open, with your account and a separate offline account for the bot.
  To add one for the bot: *Accounts > Manage Accounts > Add Offline*.
- **The Anthropic CLI, signed in with a Pro, Max, or Ultra subscription.** The script uses Haiku 5.5 at high effort.
  Keep Usage credits disabled under Settings → Usage in your account for subscription-only billing.

## Start

**Linux**

```sh
curl -fsSL https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/main/minecraftai.sh | sh
```

**Windows** (PowerShell)

```powershell
irm https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/main/minecraftai.ps1 | iex
```

The first time, it asks for two account names, exactly as Prism Launcher shows them: yours, and the bot's.
It remembers them. The first start also downloads the game, which takes a few minutes. After that the bot
joins, your own Minecraft opens, and you are in the same world.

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

Add a word to the start command:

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

```sh
# Linux
curl -fsSL https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/main/minecraftai.sh | sh -s -- stop
```

```powershell
# Windows
& ([scriptblock]::Create((irm https://raw.githubusercontent.com/GiovMaggi/minecraft-ai/main/minecraftai.ps1))) stop
```

Or download the project and run `./minecraftai.sh` or `.\minecraftai.ps1` from its folder.

## Good to know

- The release includes the mods, mod loader, Prism version metadata, and Java. First setup still needs
  Minecraft and its assets from Mojang. Sign-in and model inference use the installed CLI and its online service.
- **Your own instances are not changed.** The bot gets its own instance, "Minecraft AI", and the world is inside
  it, in `minecraft/server/world`. You join with your most recently played instance for Minecraft 26.3; if you
  have none, a plain one is made.
- The world and dashboard bind to localhost. Run `status` for the dashboard URL (normally
  `http://127.0.0.1:8091/`). If it asks for a key, use `api.authKey` from the bot instance's
  `minecraft/config/mindcraft.json`.
- The model can invoke in-game tools. Filesystem, shell, voice, and network tools are disabled.
- With usage credits disabled, the bot pauses when the provider rejects a turn at the usage limit.
- **It is not perfect.** It can get lost, die, or misunderstand you. Its path-finding also knows where ores are
  without seeing them.

## When something goes wrong

The script says what is wrong and writes `error-report.txt`, with keys, email addresses and your user folder
redacted where recognized. Review it before attaching it to an issue. Everything is kept in `~/.local/share/minecraft-ai` on Linux and
`%LOCALAPPDATA%\minecraft-ai` on Windows.

If Prism Launcher is in an unusual place, set `MINECRAFT_AI_PRISM` (the program) and
`MINECRAFT_AI_PRISM_DATA` (its data folder).

**To remove it:** run `stop`, delete that folder, and delete the "Minecraft AI" instance in Prism Launcher.
The world is in that instance, so it goes too.

## For developers

- `./build.sh` builds `minecraft-ai.jar` (JDK 25). The build is reproducible, and CI checks that the committed jar matches.
- `localci run --require-windows` runs unit tests and integration tests on Fedora, Debian, Ubuntu, Arch
  and Windows 11. The integration tests use a real Minecraft server with substitutes for Prism, the
  game clients, and the AI subscription.
- `scripts/install-hook.sh` runs the CI before every push.

## License

[MIT](LICENSE). The bundled parts keep their own licenses: see [NOTICE.md](NOTICE.md).
