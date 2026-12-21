# Bundled font licenses

All fonts added for non-English script support are free and open source under the
**SIL Open Font License, Version 1.1 (OFL-1.1)**. The full license text for each font
family is stored beside this notice.

| File in `app/src/main/res/font/` | Family | Source | License | Notes |
| --- | --- | --- | --- | --- |
| `ndot57_regular.otf`, `ndot57_caps_regular.otf` | NDot 57 | existing project asset | already covered by project notices | Primary English/Latin display + caps font (unchanged) |
| `matrix_sans_print.ttf` | Matrix Sans Print Regular | https://github.com/FriedOrange/MatrixSans (v1.820, `MatrixSansPrint-Regular.ttf`) | OFL-1.1 (`OFL-MatrixSans.txt`) | Latin Extended + Cyrillic: `tr`, `pl`, `vi`, `ru`, `uk` |
| `vazirmatn.ttf` | Vazirmatn | https://github.com/rastikerdar/vazirmatn (Google Fonts `ofl/vazirmatn`) | OFL-1.1 (`OFL-Vazirmatn.txt`) | Arabic/Persian (`ar`, `fa`) with full shaping; static weight 400 |
| `noto_sans_devanagari.ttf` | Noto Sans Devanagari | https://github.com/notofonts/devanagari (Google Fonts `ofl/notosansdevanagari`) | OFL-1.1 (`OFL-NotoSansDevanagari.txt`) | Devanagari (`hi`); static wght 400/wdth 100 |
| `noto_sans_thai.ttf` | Noto Sans Thai | https://github.com/notofonts/thai (Google Fonts `ofl/notosansthai`) | OFL-1.1 (`OFL-NotoSansThai.txt`) | Thai (`th`); static wght 400/wdth 100 |
| `dotgothic16.ttf` | DotGothic16 Regular | https://github.com/fontworks-fonts/DotGothic16 (Google Fonts `ofl/dotgothic16`) | OFL-1.1 (`OFL-DotGothic16.txt`) | Japanese (`ja`) 16×16 dot-gothic; subset to characters used in app strings + ASCII |
| `galmuri11.ttf` | Galmuri11 | https://github.com/quiple/galmuri (v2.40.4) | OFL-1.1 (`OFL-Galmuri.txt`) | Korean (`ko`) pixel font; subset to characters used in app strings + ASCII |
| `noto_sans_sc.ttf` | Noto Sans SC | https://github.com/notofonts/noto-cjk (Google Fonts `ofl/notosanssc`) | OFL-1.1 (`OFL-NotoSansSC.txt`) | Simplified Chinese (`zh-rCN`); static wght 400, subset to used characters + ASCII; internal name changed to `CatSmoker CJK SC` (OFL reserved-name safety) |
| `noto_sans_tc.ttf` | Noto Sans TC | https://github.com/notofonts/noto-cjk (Google Fonts `ofl/notosanstc`) | OFL-1.1 (`OFL-NotoSansTC.txt`) | Traditional Chinese (`b+zh+Hant`); static wght 400, subset to used characters + ASCII; internal name changed to `CatSmoker CJK TC` |

Notes:
- Ark Pixel 12px was evaluated for Chinese/Korean but rejected: its OTF tables missed 17
  Simplified / 50 Traditional Chinese characters used by the app strings, and its Korean
  face lacked Hangul coverage. Galmuri11 covers all Korean strings; Noto Sans SC/TC cover
  all Chinese strings.
- Subset CJK fonts keep all Unicode layout features (`layout_features='*'`) and cover every
  non-symbol character present in that locale's `strings*.xml` files; emoji/symbols render
  through Android's system fallback like they already did with NDot.
- `body*` text styles continue to use `FontFamily.SansSerif` for legibility; the bundled
  fonts are applied to `display*`, `headline*`, `title*` and `label*` styles per active
  locale.
