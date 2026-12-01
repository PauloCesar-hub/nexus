# ADR-076 - Glass for what floats, solid content, and motion that answers an action

**Status:** Accepted
**Date:** 2026-12-01

## Context

The owner asked for animations and a cleaner look, inspired by Apple's Liquid Glass. ADR-068 still
applies: no UI library, no external font or CDN, and Nexus's own identity. Nothing is copied from
Apple: its icons, images and names are not used. The font is still each system's own.

## Decision

### Glass only for what floats over the content
- **The header, the project tabs and the Code menu** have blur, stronger colour, a bright upper edge
  and a soft shadow. The header now floats and stays in view. A fixed, soft background glow gives the
  glass some colour.
- **Lists, cards and forms stay solid.** Text stays easy to read, and long lists do not blur every
  row.
- **There is no real refraction** (light bending at the edges). It needs an SVG filter that only
  Chromium applies to `backdrop-filter`.
- **Calculated contrast** (4.5:1 is the usual minimum): at least 5.4:1 for the main, muted and link
  colours on the solid surfaces, 4.6:1 for a selected tab in the dark theme, and 4.7:1 for
  white text on main buttons, at the height of the text. Header text has at least 5.7:1 over white,
  black, the button colour and red. In the dark theme, that meant making the glass less
  see-through and the buttons' hover colour darker (it was 4.4:1 before).

### Motion
- **It answers something the person did:** a page opens, a menu opens, a button is pressed, a message
  appears. A new notification count also plays a small one.
- **It runs once, with no loops.** Page entrances take at most about 0.6 s. They change only opacity
  and transform, so nothing on the page moves out of place. Only a list's first 8 rows have one.
- **Entrance animations fill `backwards`, never `forwards` or `both`.** A transform left on an element
  would put its menus under what comes next.
- **The animations are only CSS, and they play when an element appears.** A refresh keeps the
  elements, so live updates and saves do not replay them, and an open editor is not affected.
- **There are no page or view transitions.** Those need JavaScript, and they block clicks.

### People can ask for less
- **`prefers-reduced-motion`:** no animations or transitions.
- **`prefers-reduced-transparency`, `prefers-contrast: more` and forced colours:** solid surfaces and no
  glow. With forced colours, selected tabs also get an outline.
- **Browsers without `backdrop-filter`** get an almost solid background.
- **`scroll-padding-top`** keeps keyboard focus from ending up under the floating header.

### Where it lives
- **The colours and theme values are in `globals.css`. The glass and motion are in `glass.css`,**
  loaded after it. A new theme value must go in all three theme blocks (light, dark, and dark
  from the system).

## Consequences
- **The floating header covers about 64 px** at the top while scrolling.
- **Blur uses the graphics card.** Three small areas are blurred, but this was not measured on slow
  computers or phones.
- **Any new floating element must use the same glass styles and be added to the last part of
  `glass.css`.** Otherwise it ignores what people asked for.

## Verification
On 2026-12-01, locally (macOS arm64, Node 26, Chrome), on throwaway containers:
- 243 unit tests, types, lint and the production build passed;
- `apps/web/e2e/design.mjs` (new) passed 23 of 23 checks: the animations end, leave no transform behind
  and do not replay after a comment; the menu stays on top; keyboard focus is never under the header;
  reduced motion, reduced transparency and more contrast work; five pages have no sideways scroll at
  360 px and 1280 px; and nothing is loaded from another site;
- `apps/web/e2e/scale.mjs` passed 25 of 25 checks, and `apps/web/e2e/smoke.mjs` passed 170 of 170;
- screenshots of five pages at 360 px and 1280 px, light and dark. Not every one was looked at.
  They showed three problems that the checks did not see, and all three were fixed: the selected tab
  was darker than its bar in the dark theme, the selected organization was hard to see in the light
  theme, and a tile's text almost touched its edge at 360 px.

**Not tested:** Safari and Firefox, a real phone, speed on slow machines, a screen reader, forced
colours, CI, kind and the Docker image.
