# VoltWatch design

Design reference for the dashboard in `api/src/main/resources/static/`.

## What is in this folder

| File | What it is |
| --- | --- |
| `styleguide.html` | Style guide. Open it straight from disk. It links the real `style.css` and fonts, so it always matches the app: colour tokens for both themes, type scale, spacing grid, components and their states, schematic symbols, the scope chart and the motion specs (the current-flow animation runs live). |
| `screenshots/` | Final PNGs of the running dashboard at 1440 px and 375 px, light and dark, with Battery-03 overheating and Node-07 offline. |
| `frames/` | The live schematic for each device type exported as standalone SVG (styles inlined), for editing in Figma. |

## Design decisions

- **The page is a schematic sheet.** Dot grid, frame with zone markers (1–6, A–D) and a title block, like KiCad.
  Light theme is KiCad's paper colours, dark theme is a dark EDA sheet. Both come from the same semantic
  tokens (`light-dark()`), nothing is hard-coded in components.
- **Show the circuit, not cards.** The selected device is drawn as its real circuit: source → INA219 shunt →
  load → ground, with the DS18B20 thermally coupled to the cell. Values are written as LTspice probes
  (`V(bat)=12.62V`, `I(R_shunt)=1.57A`, `T(cell)=31.5°C`) so it is clear what is measured where.
  Dashes move along the wires with the current (faster for more current, reversed for negative current,
  stopped and grey when offline). With reduced motion there are static arrows instead.
- **Instruments for the numbers.** Live values look like a bench multimeter (mode label, big tabular digits,
  separate unit, OVER / HOLD annunciators). History is an oscilloscope: 10 × 8 divisions, CH1 voltage yellow,
  CH2 current cyan, CH3 temperature magenta, 1-2-5 scale per channel, limits as dashed cursors.
- **Same colour for the same signal everywhere.** Voltage is yellow in the schematic label, the meter, the
  scope and the stats table; current cyan; temperature magenta.
- **Never colour alone.** Status is icon + word, over-limit values also say OVER/UNDER, scope traces end with
  their channel number.
- **Material 3 behaviour.** 8 px grid, 48 px touch targets, state layers (8/10/12 %) for hover/focus/pressed,
  emphasized easing `cubic-bezier(0.2, 0, 0, 1)`, 100 ms transitions, tonal surfaces instead of shadows.
- **Fonts.** IBM Plex Mono for values and net names, IBM Plex Sans Condensed for headings and UI. SIL Open
  Font License 1.1 (`api/src/main/resources/static/fonts/OFL.txt`), Latin-1 subsets, about 120 KB in total.

## Importing into Figma

- **PNGs:** drag the files from `screenshots/` onto the Figma canvas. Each one becomes an image layer; put it
  in a frame of the same width (1440 or 375) to use it as a reference.
- **SVGs:** drag a file from `frames/` onto the canvas (or File → Place image). Figma turns it into editable
  vector layers: wires, symbols and labels can be moved and recoloured. If the IBM Plex fonts are not installed
  locally, Figma will ask to replace them; the `fonts` folder only has web fonts (woff2), so install the desktop
  version from IBM's Plex release on GitHub, or pick IBM Plex Mono from Figma's own font list.
- **Colour tokens:** the hex values are at the top of `style.css` (primitives). Add them as Figma colour
  styles with the same names (`--wire`, `--ch1`, ...) so the files and the code use the same words.
