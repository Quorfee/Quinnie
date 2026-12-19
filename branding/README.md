# Quinnie Branding

Machine-readable brand tokens live in [`brand.json`](brand.json).

## Colours

| Token | Name | Hex | RGB | HSL |
|---|---|---|---|---|
| `pale` | Warm Cream | `#F6EFE9` | `rgb(246, 239, 233)` | `hsl(28°, 42%, 94%)` |
| `dark` | Espresso Brown | `#3E2217` | `rgb(62, 34, 23)` | `hsl(17°, 46%, 17%)` |

- **WCAG Contrast Ratio:** `12.75:1` (AAA)

### Modes

| Mode | Foreground | Background |
|---|---|---|
| **Light Mode** *(dark on pale)* | `#3E2217` | `#F6EFE9` |
| **Dark Mode** *(pale on dark — OLED-friendly for Wear OS)* | `#F6EFE9` | `#3E2217` |

## Typography

- **Brand Font:** **Fredoka** (variable rounded sans-serif, designed by Milena Brandão & Hafontia)
- **License:** SIL Open Font License 1.1 ([`fonts/OFL.txt`](fonts/OFL.txt))
- **Local Variable Font:** [`fonts/Fredoka[wdth,wght].ttf`](fonts/Fredoka%5Bwdth,wght%5D.ttf) (`wght` 300–700, `wdth` 75–125)
- **Google Fonts:** https://fonts.google.com/specimen/Fredoka

### Recommended Styles

| Role | Weight (`wght`) | Width (`wdth`) |
|---|---|---|
| Wordmark (`Quinnie`) | `700` | `110` |
| Byline (`by Quorfee`) | `450` | `105` |
| Headings / UI titles | `600` | `100` |
| Body / UI labels | `400` | `100` |

### Web Embed

```html
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Fredoka:wdth,wght@75..125,300..700&display=swap">
```

```css
font-family: "Fredoka", ui-rounded, system-ui, sans-serif;
```

## Assets

### Lockups & Logos
- `1797459408979.gif` — Horizontal lockup with byline (`Quinnie by Quorfee`, GIF)
- `1797459413854.jpg` — Horizontal lockup with byline (`Quinnie by Quorfee`)
- `1797459418140.jpg` — Horizontal lockup, mark left (`★ Quinnie`)
- `1797459422232.jpg` — Horizontal lockup, mark right (`Quinnie ★`)
- `1797459424398.jpg` — Stacked lockup (`★` over `Quinnie`)

### Icons (`icons/`)
- **Original PNG pack (`icons/png/`):** `starfish-{32,48,64,96,128,192,256,512}x*.png` — circular badge icons
- **Vector SVGs (`icons/svg/`):**
  - `starfish-mark.svg` — espresso brown (`#3E2217`) mark on transparent (`512×512`, 20 cubic Béziers)
  - `starfish-mark-pale.svg` — warm cream (`#F6EFE9`) mark on transparent (`512×512`)
  - `starfish-badge-cream.svg` — espresso mark on warm cream circle (`512×512`)
  - `starfish-badge-espresso.svg` — warm cream mark on espresso circle (`512×512`)
- **Android & Wear OS VectorDrawables (`icons/android/`):**
  - `ic_launcher_foreground.xml` — adaptive icon foreground (`108dp`, mark sized inside `66dp` safe zone)
  - `ic_launcher_monochrome.xml` — Android 13+ themed / monochrome launcher layer (`108dp`)
  - `ic_stat_quinnie.xml` — tintable notification & Wear OS complication silhouette (`24dp`)
- **Transparent Marks & Desktop/Web:**
  - `icons/starfish-mark-dark-512x512.png` — espresso mark on transparent (`512×512`)
  - `icons/starfish-mark-pale-512x512.png` — warm cream mark on transparent (`512×512`)
  - `icons/favicon.ico` — multi-resolution ICO (`16`, `32`, `48`, `64`, `128`, `256` px)

