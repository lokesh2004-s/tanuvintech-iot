<!-- SPDX-FileCopyrightText: Copyright Tanuvintech -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
# Tamil (ta_IN) translation: review status

**Status: machine draft, not reviewed.** Every Tamil string in
`ui/src/assets/locale/locale.constant-ta_IN.json` was drafted by an AI model in M8 (December 2026).
No native speaker has reviewed it yet. Do not describe the Tamil UI as reviewed or
professionally translated until this file says so.

## What is covered

- Reference: `en_US`. Scope: `ui/i18n/ta_IN.scope.json` (4,500 in-scope keys: 4,437 CE keys plus 63 `tvt-home.*` and `tvt-system.*` keys of the Tanuvintech Home pages).
- Out of scope, falling back to English at run time: OUT features (SCADA, IoT Hub, mobile
  apps, Edge, AI models, version control, OTA) and the phase-2 namespaces (tenant profiles,
  queues, the widget settings forms, rule-node configuration forms, units, dynamic forms).
  Each exclusion carries its reason in the scope file. LEDGER items `tvt_m8_ta_scope` and
  `tvt_m8_ta_phase2` track them.
- CI: `node tools/i18n/ta-in-check.mjs` fails on any missing in-scope key, empty value or
  placeholder, HTML tag or ICU plural mismatch.

## How to review

1. Open `docs/i18n/ta_IN-review.tsv` (columns: key, en_US, ta_IN, status). Every row starts as
   `machine-draft`.
2. Fix the Tamil in `locale.constant-ta_IN.json`. Keep `{{placeholders}}`, `${placeholders}`,
   HTML tags and the ICU `{ count, plural, ... }` structure exactly as in English.
3. Set the row's status to `reviewed` (or `changed`) in the TSV. Regenerate rows for new
   keys with `node tools/i18n/ta-in-check.mjs --review-tsv docs/i18n/ta_IN-review.tsv`
   (this resets every status to `machine-draft`, so merge your statuses back).
4. Run `node tools/i18n/ta-in-check.mjs` before committing.

## Glossary used in the draft

| English | Tamil | Note |
|---|---|---|
| device | சாதனம் | |
| asset | சொத்து | |
| customer | வாடிக்கையாளர் | |
| user | பயனர் | |
| tenant | குத்தகைதாரர் | literal "lessee"; reviewer may prefer another term |
| entity | உருப்படி | |
| dashboard | டாஷ்போர்டு | transliterated |
| widget | விட்ஜெட் | transliterated |
| alarm / alarm rule | அலாரம் / அலாரம் விதி | |
| rule chain / rule node | விதி சங்கிலி / விதி முனை | |
| calculated field | கணக்கிடப்பட்ட புலம் | |
| profile | சுயவிவரம் | |
| attribute | பண்புக்கூறு | |
| telemetry / time series | டெலிமெட்ரி / நேரத் தொடர் | |
| credentials / access token | நற்சான்றுகள் / அணுகல் டோக்கன் | |
| gateway | நுழைவாயில் | |
| notification | அறிவிப்பு | |
| argument | வாதம் | in calculated fields; reviewer may prefer உள்ளீடு |
| severity: Critical, Major, Minor, Warning, Indeterminate | நெருக்கடி, பெரியது, சிறியது, எச்சரிக்கை, தீர்மானிக்கப்படாதது | |
| acknowledge / clear (alarm) | ஒப்புக்கொள் / அழி | |

Kept in English on purpose: product and protocol names (MQTT, CoAP, LwM2M, SNMP, HTTP, JSON,
Slack, Microsoft Teams), "Edge", "topic", "payload" and the language names in the language list,
which are written in each language's own script.

## Points for the reviewer

- Numbers use Western digits with Indian grouping (1,23,456); moment's Tamil numerals are turned
  off in `ui/src/app/tvt/i18n/tvt-locale.ts`.
- Short time units in the time window (ஆ, மா, வா, நா, ம, நி, வி) are new abbreviations; check
  they read naturally.
- Confirmation dialogs use the pattern "…நீக்க விரும்புகிறீர்களா?" and warnings start with "கவனம்:".
