# Citroën ServiceBook

Workshop documentation for older Citroën cars and vans, **in English**, with a **VIN search** that takes you straight to the pages for your car.

**Open it:** https://wardy-uk1.github.io/Citroen-ServiceBook/

It covers 48 models, from the AX and BX through to the C4 Picasso (B78), C5 (X7), DS3/DS4/DS5, Berlingo, Dispatch and Relay. It includes repair procedures, parts diagrams and labour times, which all come from the same library that Citroën's dealer *Service Box* used.

## Android app (phone and tablet)

**Download:** the latest `ServiceBook-x.y.z.apk` from [Releases](https://github.com/wardy-uk1/Citroen-ServiceBook/releases). Open it on your phone to install.

- **Search by VIN** (typed in, or **scanned with the camera**). Text is read on the phone; no pictures are sent anywhere.
- **My garage**: save your cars, rename them, fix their VIN (⋮ → Edit VIN), open them with one tap.
- **Recently viewed**: your last few documents on the home screen, one tap to reopen. All models fold away under **Browse all models**, with a filter box.
- **Offline downloads**: download a whole model (documents, diagrams, labour times) so it works with no signal and keeps working even if the online backup disappears.
- **Search** your car's documents (titles and full text), grouped into parts, repair procedures and labour times. Works offline once the model is downloaded.
- **Find part numbers**: in the same search, type a part name ("oil filter") to get its part numbers, or a part number (with or without spaces) to find its diagram – opening it highlights the part. The first search on a car indexes its parts diagrams; after that it's instant. Recent searches for each car are kept under the search box.
- **Print / save as PDF** from any document.
- **Parts diagrams**: tap a number for a card with the part's name, number and quantity, **Copy**, and a search on eBay UK, Google, Autodoc or Euro Car Parts. Tap any part number in the list to copy it.
- **Bookmarks**: star any document or system (☆ at the top), with an optional note such as a torque figure. They're listed at the top of that car's page, and its My garage card shows how many there are.
- Tablet layout: the systems list and documents sit side by side.
- **Service history** for each car in My garage: date, mileage, cost, notes and the procedure you followed (Log this job on any document), with a reminder when the next service is due.
- **Back up / restore** My garage, service history and bookmarks to a file (⋮ menu).
- **Workshop manuals for every make** (home screen → *Workshop manuals – every make*): the 62 makes on [workshop-manuals.com](https://workshop-manuals.com) – Ford, VW, BMW, Vauxhall, Toyota and the rest – read inside the app, without the site's adverts. Pick a make, model and manual, or search for a model. Tap **Download this manual** on any manual to keep every page and picture on the phone; anything not downloaded is read live. Star pages to save them (with a note), and downloaded manuals are listed under Offline downloads.
- **Updates in the app**: it checks GitHub for a newer release when you open it (or from ⋮ → Check for updates), downloads it and opens Android's installer.

The app is in [`android/`](android). GitHub Actions builds it and publishes a release on every change. The APK is signed with the key in the repository secrets `SB_KEYSTORE_BASE64`, `SB_KEYSTORE_PASSWORD`, `SB_KEY_ALIAS` and `SB_KEY_PASSWORD`. Without them, builds use a temporary key and can't update an installed copy.

## Windows program

**Download:** `ServiceBook-Setup-x.y.z.exe` from the newest **ServiceBook for Windows** release in [Releases](https://github.com/wardy-uk1/Citroen-ServiceBook/releases), and run it. The installer isn't code-signed, so Windows may say it "protected your PC": click **More info → Run anyway**. After that the program updates itself.

- **Search by VIN**, or pick your model and version.
- Three panes: systems, documents, and the open document (parts diagrams with clickable part numbers, repair procedures, labour times).
- **My garage**: your saved cars.
- **Bookmarks**: star any document or system (☆ next to its name), with an optional note. They're listed at the top of the car's systems pane, and its My garage card shows how many there are.
- **Print** (with a page preview), or **save any document as a PDF**.
- **Parts diagrams**: click a number for a card with the part's name, number and quantity, **Copy**, and a search on eBay UK, Google, Autodoc or Euro Car Parts. Click any part number in the list to copy it.
- **Offline downloads**: keep whole models on your PC (Offline downloads on the home screen, or the button on any car), to use with no internet.
- **Search** each car's documents (titles and full text, typo-tolerant), online or offline – and **find part numbers**: a part name gives its numbers, a part number finds its diagram. Recent searches for each car are kept under the search box.
- **Service history** for each car in My garage: date, mileage, cost, notes and the procedure you followed (**Log this job** on any document), with a Windows notification two weeks before the next service and on the day.
- **Starts with Windows**, hidden in the system tray, so reminders arrive even if you haven't opened it; closing the window keeps it in the tray (right-click the tray icon to quit). Turn this off with ⋯ → **Start with Windows**.
- **Back up / restore** My garage, service history and bookmarks (⋯ menu). The backup file is the same as the Android app's, so you can move your cars, history and bookmarks between phone and PC.
- **Workshop manuals for every make** (home screen → *Workshop manuals – every make*): the 62 makes on [workshop-manuals.com](https://workshop-manuals.com), read inside the program without the site's adverts. Type a model and press Enter to search. **Download manual** keeps a whole manual on your PC, in the background; anything not downloaded is read live. Star pages (with a note) and print them.
- Light and dark, following Windows.

The program is in [`windows/`](windows) (Electron). GitHub Actions tests it and builds the installer on every change. `cd windows && npm install && npm start` runs it from source; `xvfb-run -a npm test` runs the end-to-end smoke test.

### Shared parts

| Folder | Used by |
|---|---|
| [`shared/renderer`](shared/renderer) | Draws repair procedures, parts diagrams (tappable hotspots), labour times and bulletins: one renderer for all the apps |
| [`shared/wm`](shared/wm) | The workshop-manuals.com reader: turns a page of the site into a clean in-app page (no adverts or scripts; links stay in the app) |
| [`shared/vin/rules.json`](shared/vin/rules.json) | VIN decoding rules for the apps (the website's copy is in `vin.js`) |

## Search by VIN

1. Type your 17-character VIN into **Search by VIN** at the top of the home page. You'll find it on your V5C logbook, at the bottom of the windscreen and on the driver's door pillar.
2. Press **Find my car**. ServiceBook works out the model, the model year and the engine.
3. If the VIN can't tell two versions apart (for example 5-seat C4 Picasso vs 7-seat Grand C4 Picasso), tap the one you've got.
4. You land on the documentation for exactly that car.

Your VIN is remembered on your device for next time. It is decoded entirely in your browser and never sent anywhere.

If your model or engine code isn't recognised yet, ServiceBook still says so and lets you pick from a list.

### How the VIN is read

| Characters | Meaning | Example (`VF73A9HC8EJ825012`) |
|---|---|---|
| 1–3 | Manufacturer (`VF7` / `VR7` = Citroën) | `VF7` |
| 4–5 | Model family | `3A` → C4 Picasso (B78) |
| 6–8 | PSA engine type code | `9HC` → 1.6 HDi (DV6C) |
| 10 | Model year | `E` → 2014 |
| 12–17 | Serial number | `825012` |

### Adding more cars

All the decoding rules are at the top of [`vin.js`](vin.js):

- `MODEL_CODES`: VIN characters 4–5 → model
- `ENGINE_CODES`: VIN characters 6–8 → words to look for in that model's engine list
- `BODY_HINTS`: friendlier names for versions the VIN can't tell apart

Add a line, commit, and the site updates itself within a minute or two.

## English

The whole site, documents included, opens in English. Other languages (French, German, Spanish, Italian) are still in the language menu if you need them.

## How it works

- This repo holds only the app: the home page, the VIN search and the English settings.
- The documentation itself (about 6 GB of pages and images) is loaded on demand from the [Citroën documentation backup](https://citroen-documentation-modern-backup.github.io/), so nothing large is stored here.
- It's a static site hosted free on GitHub Pages (Settings → Pages → *Deploy from a branch* → `main` / root).

Files added or changed compared to the original:

| File | What it does |
|---|---|
| `vin.js`, `vin.css` | VIN search panel |
| `index.html` | English title and fallback page, English by default, loads the VIN search |
| `assets/index-*.js` | Works from this repo's address; English labels and defaults; space on the home page for the VIN search |

## Credits

Based on [citroen-documentation-modern-backup](https://github.com/citroen-documentation-modern-backup/citroen-documentation-modern-backup.github.io). All documentation content belongs to Citroën / Stellantis. This is an unofficial, non-commercial project and isn't affiliated with Citroën.
