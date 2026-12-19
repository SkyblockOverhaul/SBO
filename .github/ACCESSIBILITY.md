# Accessibility

We want SBO to be usable by every player. This page describes what we aim for, where SBO falls short and how to tell us about problems.

## Our Commitment

- New screens and overlays should be readable at every Minecraft GUI scale.
- Information should not rely on color alone. Where color carries meaning, text or icons should carry it too.
- Text should have enough contrast against its background.
- Sounds and alerts should have a visual alternative, and the other way around.
- Overlays should be movable, resizable and possible to turn off.

## Supported Environments

SBO runs inside Minecraft Java Edition with Fabric. Supported Minecraft versions are listed in the [README](../README.md). SBO uses the input, font and rendering systems of Minecraft. It works with the accessibility options Minecraft already has, such as GUI scale and text background opacity.

## Known Limitations

- Most SBO screens are drawn by the mod. Screen readers and the Minecraft Narrator may not read them.
- Some screens can only be used with a mouse.
- Some older overlays may still use color as the only way to show a state.

We fix these as we touch the affected screens.

## Reporting Barriers

If something in SBO is hard or impossible for you to use, please tell us:

- Open an [issue](https://github.com/SkyblockOverhaul/SBO/issues) on GitHub, or
- Post in our [Discord](https://discord.gg/QvM6b9jsJD).

Please describe the screen or feature, what you tried to do and what stopped you. Mention any assistive tools you use. We treat accessibility barriers as bugs.
