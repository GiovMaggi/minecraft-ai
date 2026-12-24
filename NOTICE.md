# Bundled parts

These are included unchanged, so this project keeps working if their own downloads disappear. The source code of
the ones marked * is attached to this project's [releases](https://github.com/GiovMaggi/minecraft-ai/releases).

| Part | Version | License | From |
|---|---|---|---|
| HeadlessMc LWJGL Java agent * | 0.2.0 | MIT ([text](vendor/licenses/headlessmc-lwjgl-MIT.txt)), includes LWJGL under [BSD-3-Clause](vendor/licenses/lwjgl-BSD-3-Clause.txt) | https://github.com/headlesshq/headlessmc-lwjgl |
| Mindcraft Unleashed * | 0.5.24 | MIT (in the jar) | https://github.com/mindcraft-ce/mindcraft-unleashed |
| Baritone API * | 1.20.0 | LGPL-3.0 ([text](vendor/licenses/baritone-LGPL-3.0.txt), [GPL-3.0](vendor/licenses/GPL-3.0.txt)) | https://github.com/cabaletta/baritone |
| Fabric API | 0.163.0+26.3 | Apache-2.0 (in the jar) | https://github.com/FabricMC/fabric |
| Fabric Language Kotlin | 1.14.2 | Apache-2.0 (in the jar) | https://github.com/FabricMC/fabric-language-kotlin |
| Fabric Loader, Intermediary | 0.19.5, 26.3 | Apache-2.0 (in the jar), CC0-1.0 | https://github.com/FabricMC |
| Mixin | 0.17.4+mixin.0.8.7 | MIT (in the jar) | https://github.com/FabricMC/Mixin |
| ASM | 9.10.1 | BSD-3-Clause ([text](vendor/licenses/asm-BSD-3-Clause.txt)) | https://asm.ow2.io |
| Version files in `vendor/prism` | 26.3 | facts from Prism Launcher's metadata | https://github.com/PrismLauncher/meta |
| Eclipse Temurin JRE * (in the releases) | 25.0.5.1+2 | GPL-2.0 with Classpath Exception (in the download) | https://adoptium.net |

The Baritone jar is a separate, replaceable file, as the LGPL asks: put another build of it in `vendor/mods` and
update `vendor/SHA256SUMS`.

Minecraft is made by Mojang and is not included. This project is not made or approved by Mojang, Microsoft, Prism
Launcher or any of the projects above.
