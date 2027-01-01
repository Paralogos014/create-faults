# Create: Faults · Third-party notices

**Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.**

Developed and maintained independently by Create: Faults contributors. The project is not endorsed by the Create or Aeronautics teams.

Contact the maintainers at [pn_industry@163.com](mailto:pn_industry@163.com).

## Original project notice

The original v0.15.3 release carried this copyright notice under the [MIT license](LICENSE):

Copyright (c) 2026 极夜科工（Polar-Night Industry）

## Scope of the MIT license

The [project license](LICENSE) covers original contributions to Create: Faults, including its code, data, artwork and documentation. The original notices for upstream recipe data are retained below. The license does not grant rights to third-party trademarks, external mods, game assets or third-party content visible in documentation screenshots.

## Recipe adaptations distributed with the mod

- **Create 6.0.10-280** — Copyright (c) The Create Team / The Creators of Create. [Bundled terms](LICENSES/Create.md) · [Upstream](https://github.com/Creators-of-Create/Create/blob/mc1.21.1-6.0.10/LICENSE.md)
- **Create: Aeronautics, Simulated and Offroad 1.3.2** — Copyright (c) The Simulated Team / The Creators of Aeronautics. [Bundled terms](LICENSES/Aeronautics.md) · [Upstream](https://github.com/Creators-of-Aeronautics/Simulated-Project/blob/main/LICENSE.md)

Some recipes under `data/create_faults/recipe/` adapt upstream layouts and ingredients. In `byproduct/`, files beginning with `aero_`, `simulated_` and `offroad_` correspond to those three mods. The other variants there and the top-level `calibrated_*.json` recipes target Create. Changes include ingredient substitutions, precision bushings, and mod or item availability conditions. The two upstream license files are reproduced from the corresponding releases. Both projects apply MIT to their recipe data and reserve rights in the asset directories specified in those files. No upstream art license is granted here.

## External software

Install the dependencies separately. Minecraft, NeoForge, Create, the optional Aeronautics suite, Sable and supporting libraries are not bundled in either project JAR. Compatibility hooks, tags and resource identifiers refer to separately installed projects. Their own terms continue to apply.

- [Minecraft EULA](https://www.minecraft.net/en-us/eula) and [Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines)
- [NeoForge](https://github.com/NeoForged/NeoForge/tree/1.21.1) · LGPL v2.1 as declared by NeoForge 21.1.247
- [Sable 2.0.6](https://github.com/ryanhcode/sable/blob/main/LICENSE.md) · [PolyForm Shield 1.0.0](https://polyformproject.org/licenses/shield/1.0.0)

## Source checkout only

The Gradle 9.2.1 Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) is build tooling under Apache License 2.0. The source checkout includes `LICENSES/Apache-2.0.txt` and the original launcher notices. The Wrapper is excluded from both mod JARs.
