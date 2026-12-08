![Platform](https://img.shields.io/badge/platform-Android-green) ![Min SDK](https://img.shields.io/badge/min%20SDK-26-blue) ![License](https://img.shields.io/badge/license-GPL--3.0--or--later-lightgrey) [![Latest release](https://img.shields.io/github/v/release/jakobkreft/Aftergleam?color=orange&label=release)](https://github.com/jakobkreft/Aftergleam/releases) [![F-Droid](https://img.shields.io/f-droid/v/si.jakobkreft.aftergleam?label=F-Droid)](https://f-droid.org/packages/si.jakobkreft.aftergleam/)

[<img width="100%" height="auto" src="fastlane/metadata/android/en-US/images/featureGraphic.png" alt="Aftergleam feature graphic" />](https://f-droid.org/packages/si.jakobkreft.aftergleam/)


# Aftergleam - academic papers


A private reader for new research papers, ranked on your phone.

**[aftergleam.app](https://aftergleam.app)**

Hundreds of new papers appear every day. Aftergleam reads them and shows you the few worth
your time. It learns what you like from how you react, and the model is trained on your
device. There is no account and nothing about your reading leaves your phone.

<div>
  <a href="https://play.google.com/store/apps/details?id=si.jakobkreft.aftergleam">
    <img src="https://play.google.com/intl/en_us/badges/images/generic/en_badge_web_generic.png" alt="Get it on Google Play" height="80">
  </a>
  <a href="https://f-droid.org/packages/si.jakobkreft.aftergleam/">
    <img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="80">
  </a>
  <a href="https://github.com/jakobkreft/Aftergleam/releases/latest">
    <img src=".github/badge_github.png" alt="Get it on GitHub" height="80">
  </a>
</div>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="15%" alt="For you">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="15%" alt="Subjects">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="15%" alt="Popular">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="15%" alt="Ranking">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="15%" alt="Library">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="15%" alt="A paper">
</p>

## Features

- A short daily digest, ranked for you, with the reason each paper was picked
- Optional keywords: papers that mention a name you watch for, such as "H-Net" or
  "C. elegans", come first, from any field. A keyword can also need two words at once,
  such as "lanosterol + hypoxia", and its bell tells you when a new paper mentions it
- Explore, for papers just outside your usual reading
- Popular, for what other people are reading
- Read PDFs in the app, find any word in them, copy text from them, and keep them offline
- A reader view for arXiv papers: text that fits the screen at the size you choose, with
  figures, tables and equations, from arXiv's own HTML version of the paper
- Search, save, and import a BibTeX or RIS library from Zotero
- Export and restore your reading history as a plain file

## Sources

| Field | Server |
|---|---|
| Physics, mathematics, computer science, statistics, economics | arXiv |
| Biology and medicine | bioRxiv, medRxiv |
| Psychology, social science, education | PsyArXiv, SocArXiv, EdArXiv |
| Law | Law Archive |
| Chemistry | ChemRxiv |
| Earth sciences, ecology | EarthArXiv, EcoEvoRxiv |
| Cryptography | IACR ePrint |
| Portuguese and Spanish, from Latin America | SciELO, including SciELO Preprints |

Only the servers your subjects need are contacted.

## Privacy

No analytics, no ads, no account, and no server of our own. Your reactions, your reading
history and the model stay on your device. Fetching papers means asking the servers above for
them, so those servers see the requests. [PRIVACY.md](PRIVACY.md) lists exactly what is sent.

## Building

```sh
cd android
./gradlew assembleDebug
```

Any JDK 17 or newer will do. See [docs/development.md](docs/development.md) for tests and
releases, [docs/how-it-works.md](docs/how-it-works.md) for the ranking, and
[docs/results.md](docs/results.md) for what was measured.

## Support

Aftergleam is free, with no ads and nothing to sell. If it is useful to you, you can support
it on [Ko-fi](https://ko-fi.com/jakobk).

## License

[GNU General Public License v3.0 or later](LICENSE).

The reader view's stylesheet, in `android/app/src/main/assets/reader/`, is
[ar5iv-css](https://github.com/dginev/ar5iv-css) by Deyan Ginev, under the MIT licence.
