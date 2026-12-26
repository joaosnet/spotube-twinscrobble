# TwinScrobble design guide

How the plugin page looks, moves and speaks. The page is one file, [`login.html`](plugin/spotube_plugin_twinscrobble/src/loginPage/login.html), shown by Spotube in a WebView. Read this before changing it, and change this file in the same commit when a rule changes.

## The idea

**Two lights that overlap.** The logo is two circles, one orange and one red: you and your twin. Everything else stays quiet, warm and neutral, so the two lights mean something when they appear.

1. **One next step.** Each screen has one filled button. Anything else is outlined or smaller.
2. **Status before settings.** Who is connected, and what is waiting, come before any field.
3. **Calm when it works, clear when it fails.** A problem says what happened and what to do.

## Color

The page follows the light or dark setting of the system. Use the variables, never a loose color value.

| Token | Dark | Light | Use |
| :--- | :--- | :--- | :--- |
| `--bg` | `#0e0f11` | `#f6f2ea` | Page |
| `--card` | `#16171a` | `#fffdf8` | Cards, tab bar |
| `--raised` | `#212226` | `#ece5d8` | Small buttons, step numbers |
| `--field` | `#0a0b0c` | `#ffffff` | Text fields |
| `--line` | `#2b2c30` | `#ddd6c9` | Decorative hairlines |
| `--edge` | `#77736c` | `#857e72` | Borders of fields and large buttons |
| `--text` | `#f4f1ea` | `#1b1a18` | Text, links |
| `--muted` | `#a9a39a` | `#635d53` | Secondary text |
| `--action` / `--on-action` | `#f4f1ea` / `#141414` | `#1b1a18` / `#fffdf8` | Filled button, chosen tab |
| `--accent` | `#f08a57` | `#a4430f` | Step numbers |
| `--ok` | `#5fd3a0` | `#14704a` | Connected, nothing waiting |
| `--warn` | `#f0b35a` | `#854f00` | Waiting, needs attention |
| `--err` | `#ff8a7a` | `#b3261e` | Failed, disconnect confirmation |
| `--focus` | `#8fb3ff` | `#2456c9` | Focus ring |

- `--lb` (`#eb743b`) and `--lfm` (`#e0331f`) are the same in both themes. They belong to the logo, the service dots and the glow. **Never use them for text or buttons.**
- **The glow** (`.glow`) is orange from the top left and red from the top right. It appears only on "All set!" and on the "My twin" invitation, once per screen.
- Text needs a contrast of 4.5:1. Field borders, status dots and the focus ring need 3:1. `web/e2e/login-page.spec.ts` checks the main pairs in both themes.

## Type

System font only (`system-ui`): the page works offline and downloads nothing.

| Role | Size / line | Weight | Tracking |
| :--- | :--- | :--- | :--- |
| Page and glow title | 28 / 1.15 | 800 | `-0.025em` |
| Card title, account name | 18 / 1.35 | 700 | `-0.01em` |
| Body, large button | 15 / 1.5 | 400, 600 | 0 |
| Label, step, status, small button | 14 / 1.5 | 400, 600 | 0 |
| Hint, technical detail | 13 / 1.5 | 400 | 0 |
| Tag, step number | 12 | 500, 700 | 0 |

Text fields use 16px: with less, iOS zooms the page when the field takes focus.

## Space and shape

- Steps of 4px: 4, 8, 12, 16, 20, 24, 40. Small optical adjustments (2 or 6px) stay inside a component.
- One column, 600px at most, with 16px at the sides. "My twin" goes up to 960px. Cards have 20px inside and 12px between them.
- Radius: 16px for cards, 10px for fields, full for buttons, tabs and tags.
- Cards are separated by a hairline and a faint rim of light. No large shadows.
- Touch height: 48px for fields and large buttons, 44px for tabs, 40px for small buttons. The one text button (`.link`) is 32px.

## Components

- **Logo:** two circles, orange in front. Decorative, so it is hidden from screen readers. The page name is always written beside it.
- **Tabs:** one filled pill slides to the chosen side. Arrow keys, Home and End work.
- **Buttons:** `primary` (filled, one per screen), default (outlined), `small` (actions about an account or the queue), `small danger` (only the "yes" of a confirmation), `link` (a minor choice inside a form).
- **Steps:** numbered circles, one action each. Disappear once connected.
- **Account:** a ring with `✓` or `!`, then the name in larger text.
- **Queue:** a dot, a sentence, the last failure and its actions.
- **My twin:** the site in a frame that fills the rest of the screen, with no border, so it reads as part of the page. With `embed=1` the site uses this light or dark theme (`web/src/styles.css`); on its own it is always dark.

## States

Color never carries a state alone. There is always a symbol or a sentence with it.

| State | Looks like | Main action |
| :--- | :--- | :--- |
| First use | Steps and token field | Connect |
| Connecting | Button disabled, text changes | Close stays available |
| Connected | `✓` ring; glow card right after connecting | See my musical twin |
| Waiting | Amber dot, count, reason, time | Try now |
| Paused | Hollow dot | Resume |
| Token refused | `!` ring, reason, field open | Connect |
| Not saved | Red sentence under the field | Connect |

## Motion

- Only `transform`, `opacity` and color move. Curve: `cubic-bezier(.16, 1, .3, 1)`.
- Press 120ms (`scale(.98)`), tab 220ms, "All set!" 300ms. Nothing takes longer, loops or bounces.
- All motion is inside `prefers-reduced-motion: no-preference`.

## Words

- English, Portuguese and Spanish, always the three together, in the `T` map.
- Say what the person gets or does: "3 plays waiting to be sent", not "queue: 3".
- A failure has two parts: what happened, then what to do. The technical detail goes below, smaller.
- Buttons are verbs. No exclamation marks except in "All set!". No emoji.

## Do not

- Load fonts, images, scripts or styles from the internet.
- Add a second filled button to a screen, or a glow to an ordinary card.
- Use orange or red as decoration, or red for something that is not a failure or a disconnection.
- Remove the focus ring, or hide a label inside its field.

## Checking a change

1. `cd web && npx playwright test login-page` (needs `npm run build` first).
2. Look at first use, connected, waiting and token refused at 360px and 1100px, in light and dark.
3. Install the packaged `.smplug` and open the gear in Spotube. A browser is not the WebView.
