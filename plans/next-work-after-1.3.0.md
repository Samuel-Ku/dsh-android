# Blueprint: робота після 1.3.0 (верифікація, VM-розбиття, харденинг, реліз 1.4.0)

Status: v2 — adversarial review враховано (REJECT → виправлено, див. Audit trail)
Owner: maintainer/lead (єдиний integrator; саб-агенти не мерджать самі)
Objective: закрити хвостові ризики 1.3.0 чесним порядком — спершу жива верифікація
мутацій, потім дешевші впорядкування (lint, Keystore), далі розбиття
`AppViewModel` (issue #3), і випустити 1.4.0 за явним cut-line.

## Pre-flight factuals

- Репо `main` @ origin (github.com/Samuel-Ku/dsh-android), gh залогінено як Samuel-Ku.
- 1.3.0: tag `v1.3.0`, versionCode 4; підпис — debug-ключ dragonborn
  (SHA-256 `37ACAA…`), той самий, що в 1.2.0. In-place апдейти працюють лише
  артефактами з цим ключем.
- ⚠ **Телефон зараз на RELEASE-білді 1.3.0**: не debuggable (`run-as`/`qa.sh flip`
  мертві), локально зібраний debug-APK має інший ключ → `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
  Єдиний артефакт, що задовольняє все (debuggable + той самий ключ + in-place):
  **dragonborn `assembleDebug`**. Деталі — Invariant 6.
- Локальні білди на цьому ПК зараз недосяжні (RAM/disk тиск) — важкі збірки на
  dragonborn за AGENTS.md §2.3 (rsync → `~/dsh-android-build`).
- `AppViewModel.kt` — 2496 рядків; один `_state: MutableStateFlow<AppUiState>`,
  один `var client` (сватається в `startClient` при зміні профілю).
- Токени лежать plain: ConfigStore (token + inboxKey), ProfilesStore (токени
  профілів), RelayStore (routeToken + deviceSecret). `ProfilesStore.readAll()`
  ковтає всі винятки → порожній список; `save()` не повертає статус.
- Lint baseline (звіт 2026-12-14): ~88 `NewApi` помилок у 9 сторах
  (`Files.move`) + `Models.kt` (`java.time`) + `ChatScreen.kt` (schedule editor).
  CI lint не ганяє (тільки тести + debug APK, `.github/workflows/android.yml`).
- Рядки: `values/strings.xml` + `values-uk` існують; нові шити — hardcoded EN.
- QA-телефон: parallel human use — `topResumedActivity` перед кожним ланцюжком,
  один bash-виклик на ланцюжок, `scripts/qa.sh shot|taptext` (AGENTS.md §2.4).
  Відомий баг інструмента: `taptext` хардкодить серійник у python-підпроцесі
  (`scripts/qa.sh:47`) — S1 містить chore-PR на фікс через `$DEVICE`.

## Invariants

1. **Verification gate (exact commands).** Кожен крок: зелений
   `:app:testDebugUnitTest :app:assembleDebug` (локально або dragonborn:
   `ssh dragonborn 'cd ~/dsh-android-build && export ANDROID_HOME=$HOME/Android/Sdk && ./gradlew :app:testDebugUnitTest :app:assembleDebug'`
   після rsync; `scripts/qa.sh check` НЕ годиться для lint/release кроків —
   там явні команди в тексті кроку). Merge — тільки із зеленим CI на PR.
2. Wire-протокол gateway не змінюємо; підпис релізів — dragonborn debug key, не міняти.
3. Мутації на живому хості — тільки S1, тільки в межах його write-set і з
   capture-before/restore-to-captured протоколом.
4. Спільні файли (`AppViewModel.kt`, `AppRoot.kt`, `ChatScreen.kt`, маніфест,
   білд-файли) — серійно, веде лише lead під час інтеграції (AGENTS.md §2.2).
   Паралельні кроки — непересічні файли + **жодних паралельних gradle у одному
   дереві**: паралельність = окремі worktrees або серійні білди на dragonborn.
5. Крок = одна гілка + один PR; винятки (fix-саб-PR у S1, S8) перелічені в кроках явно.
6. **Phone artifact rule.** Усі інстали на телефон — dragonborn-зібрані (ключ 37ACAA):
   `assembleDebug` — для `flip`/`run-as`/дампів файлів (debuggable + in-place);
   `assembleRelease` — лише для S8-дистрибуційних перевірок. Локальні білди на
   телефон не ставляться ніколи. Release-білд: доступні `shot`/`taptext`,
   НЕдоступні `flip`, `run-as`, дамп файлів застосунку.
7. Cut-line 1.4.0: **must** = S1, S6, S2, S3a, S3b, S4a, S4b. **should** (можуть
   поїхати в 1.4.1 без блокування релізу) = S5, S7. B25-спека (S0) код не блокує ніколи.

## Пінена архітектура контролерів (S2–S4)

Рішення, яке далі не переглядається без нової секції в цьому плані:

- **VM лишається як facade.** `AppUiState` — єдина зовнішня форма стану,
  `vm.xxx()` виклики в `AppRoot.kt`/`ChatScreen.kt` не змінюються. VM не видаляється.
- Кожен контролер володіє **власним** `MutableStateFlow<SectionState>`
  (data class секції). VM об'єднує їх `combine(...)` в `AppUiState`. Контролери
  `AppUiState` не бачать і не мутують напряму.
- **`client` живе тільки в ConnectionController.** Решта контролерів отримують
  `clientProvider: () -> GatewayApi?` (lambda, читається на кожен виклик — ніколи
  не захоплювати клієнт у конструкторі: profile switch сватає новий клієнт).
- Scope: контролери отримують `CoroutineScope` (VM-owned `viewModelScope`) у
  конструкторі; власних скоупів не створюють. `commandPollJob` і `legacyReasoning`
  належать ChatController; `realtimeJob` — ConnectionController; стори —
  конструкторні залежності власників.
- Facade VM: combine + init-оркестрація + `attentionInbox()` (похідний read-only
  обчислювач поверх section-стейтів) + тривіальні prefs-сетери
  (`setComposerPrefs`/`setNotifyPrefs`) — делегування в стори напряму.

### Таблиця методів VM → контролери (повна, за поточним файлом)

| Зона VM | Куди |
|---|---|
| Diagnostics/crash/test-notification/`diagnosticsText` | Support (S2) |
| Feedback submit/clear | Support (S2) |
| Doctor (target/start/prompt) | Support (S2) |
| Boards load (tasks/teams) | Support (S2) |
| Session cost load | Support (S2) |
| Plugins preflight run/clear + `loadPlugins` | Support (S2) |
| History/open/close/older/compaction, models+presets+slash catalog | Chat 3a |
| Send (+command poll), prepare/ensure attachment, outbox flush/discard | Chat 3a |
| Browser (open/load/mkdir/preview/download), session-file download | Chat 3a |
| Export (start/consume/clear), session note load/save | Chat 3a |
| `handleLegacyReasoningChunk` / legacy reasoning | Chat 3a |
| Questions/approvals відповіді, approval history, explainApproval | Chat 3b |
| Permission catalog/set, queue state/update/steer-all | Chat 3b |
| Subagents list/interrupt, goalAction, forkSession, forkTurnAt, askRevertTurn | Chat 3b |
| Turn diff load/close, inbox load/receive/reject, ops pending check/dismiss | Chat 3b |
| onFrame: chat-частина (session events, reasoning chunks) | Chat 3a/3b за методом-обробником |
| Connect/disconnect/startClient, realtime lifecycle/routing (sessions-частина) | Connection (S4a) |
| Profiles (switch/add/delete/auto-select/relay config), hosts overview | Connection (S4a) |
| `checkAppUpdate`, LAN discover/pair | Connection (S4a) |
| Peak schedule fetch/store apply | Connection (S4a) |
| Sessions list/workspaces/meta/pin/archive/unarchive, createSession/rename/cancelTurn | Sessions (S4b) |
| Host search, skills load/open/close, slash-Catalog споживач? (ні — Chat), agent presets load | Sessions (S4b) |
| Schedules CRUD/history/delivery, announcements load/vote/seen, inboxKey-ініт | Sessions (S4b) |
| Workbench load/bind/unbind/order | Sessions (S4b) |
| `attentionInbox()` | VM facade (derived, нікуди не переїжджає) |
| Prefs-сетери, `currentVersionName` | VM facade |

`checkAppUpdate` належить ТІЛЬКИ Connection (S4a) — із S2 прибрано.

## Dependency graph (v2)

```
S0 B25-спека (паралельно відразу, без коду)
S1 Live-верифікація мутацій (throwaway-сесія в scratch-workspace)
   └─ баги по зонах: fix-PR у зоні контролера є prerequisite для його кроку
S6 Lint zero + CI gate ──► S5 Keystore (стори на фінальній механіці запису)
S2 Support ──► S3a Chat (транспорт) ──► S3b Chat (рішення) ──► S4a Connection ──► S4b Sessions
S7 i18n (після S3b/S4b, бо рядки їдуть із файлами; серійно, спільний ChatScreen)
S8 Реліз 1.4.0 (+видалення plain-бэкапу S5, +FULL-PARITY/BACKLOG оновлення)
```

Паралельність: S0 — одразу. S6 ∥ S2 дозволено лише в різних worktrees + серійні
білди (інакше серійно). S7 — серійно після S4b (той самий ChatScreen). Cut-line —
Invariant 7.

---

## Step 0 — B25 upstream-спека (без коду, паралельно)

**Context.** B25 («always allow this session») заблоковано: host outcome vocabulary
= `allowed-once/rejected/cancelled/unavailable` (підтверджено в референсі).
Клієнтський guard `approvalOutcomeWire` уже відмовляється слати невідомі outcome-и.

**Tasks.**
1. `docs/B25-UPSTREAM-SPEC.md`: запропонований outcome (назва, скоуп session/tool,
   семантика відкликання, аудит-запис, сумісність), посилання на референс-якорі.
2. Issue у цьому репо з посиланням на спеку, лейбл `needs-info` (зі стандартної п'ятірки);
   явно зафіксувати: каналу подання в upstream-трекер хоста в нас немає — спека є каноном.

**Exit.** Спека в репо; issue відкрито; код не чіпаємо. Якщо хост підтримає outcome —
окремий `feat/always-allow-notification` після S8 (не в цьому плані).

**Rollback.** N/A (документ).

**Model tier.** default.

## Step 1 — Live-верифікація мутаційних поверхонь (ізольований scratch)

**Context.** Read-only поверхні 1.3.0 перевірено наживо 2026-12-14
(permission catalog, queue snapshot, boards/cost unavailable, doctor target,
export, notes, workbench roundtrip — усе в `docs/screenshots/qa-live-*.png`).
Мутації (`/permission` switch, queue edit/steer/remove, doctor-start, turn-diff
fork/revert, approval explain) не виконувались. Телефон зараз на release-білді —
для UI-прогону потрібен **dragonborn `assembleDebug`** (Invariant 6: debuggable +
той самий ключ, in-place, дані зберігаються).

**Write-set (вичерпний).** Тільки: (a) новий каталог `~/qa-scratch-bp1` на хості
(створити через fs/mkdir із застосунку — це і є тест B16), (b) одна throwaway-сесія
у цьому воркспейсі, (c) doctor-сесія, (d) fork-сесія від throwaway, (e) тестовий
zip у Downloads (видалити), (f) тестова нотатка (стерти). Жодних дій у
користувацьких сесіях/воркспейсах репозиторію.

**Capture-before (обов'язково до першої мутації).**
- Permission: `permissionPresetsCatalog` + current preset сесії — записати.
- Workbench: GET binding — записати (очікується unbound; якщо bound — НЕ unbind без
  фіксації початкового шляху, відновлювати саме його).
- Queue snapshot throwaway-сесії (очікується порожній).

**Tasks.**
1. Підготовка: dragonborn `assembleDebug` → install `-r` на телефон → foreground-перевірка
   → `qa.sh` тільки shot/taptext-ланцюжками одним викликом на операцію (+chore-фікс
   серійника в taptext, окремий маленький PR до цього репо-tooling).
2. Scratch: fs mkdir `qa-scratch-bp1` (B16 live) → створити сесію в ній →
   тестовий prompt, що пише файл у scratch (turn для diff).
3. Мутації по черзі з відновленням після кожної:
   - Permission: switch на read-only → дочекатись outcome (command poll у чаті) →
     switch назад на captured preset → дочекатись outcome.
   - Queue: надіслати prompt у зайняту сесію (довгий turn), зафіксувати snapshot →
     edit тексту → steer → remove; кожну дію — після re-read снапшоту (як у коді).
     Якщо turn завершився раніше — перезапустити staging, не форсити.
   - TurnDiff: відкрити diff (read-only скрін), Fork from here (нова сесія —
     у список created), Ask agent to revert (агент у scratch відкочує файл;
     перевірити вміст файлу після).
   - Doctor: target → Start diagnosis із симптомом → дочекатись completion →
     сесія в списку created → архівувати.
   - Approval summary: probe = prompt «створи файл qa.txt у поточному каталозі»
     (нешкідливий і якщо approve, і якщо deny). Якщо auto-review denial не стався —
     НЕ провокувати далі; exit-шлях: окремий known-gap issue з причиною
     (не footnote у звіті).
4. Рендер-only (без мутацій): Workbench-шит, Feedback-шит, Update-шит (Check for updates),
   Session cost на сесії з леджером, якщо з'явиться.
5. Restore-checklist (finally-еквівалент): preset = captured; workbench = captured;
   сесії [throwaway, doctor, fork] архівовані (перевірити в Archived-групі);
   qa-scratch-bp1 файл qa.txt видалено агентом/вручну; тестовий zip видалено;
   тестова нотатка стерта; телефон повернуто на **release 1.3.0** (in-place
   dragonborn release? — release збираємо лише в S8; для повернення — встановити
   опублікований 1.3.0 asset, той самий ключ, дані профілю лишаються).

**Verification.** `docs/screenshots/qa-live2-*.png` по поверхнях; звіт у PR:
матриця поверхня → пройдено/впало/пропущено+причина. Баги → окремі `fix/...` PR,
і fix у зоні контролера є prerequisite для його кроку (gate per-area).

**Exit.** Кожна поверхня чеклиста має скрін або recorded skip; restore-checklist
виконано і підтверджено скріншотами; хост-стан = captured-стан.

**Rollback.** Фактично — restore-checklist вище; кодових змін у кроці немає,
крім chore-PR (qa.sh) та fix-PR.

**Branch/PR.** `qa/live-verification-2` (+ `fix/*` за потребою). Owner: lead.

**Model tier.** default.

## Step 6 — Lint zero + CI gate (перед S5; паралельно з S2 у worktrees)

**Context.** ~88 `NewApi` помилок: 9 сторів на `Files.move`, `Models.kt`
(`java.time.ZoneId.of` у `ScheduleTiming.requireZone` — там уже є catch Throwable
як деградація на API<26), `ChatScreen.kt` schedule editor
(`ZoneId.systemDefault().id` без guard — потенційний краш на API 24–25).

**Tasks (per-site, без загальних рецептів).**
1. Стори: same-dir `renameTo` із **перевіркою результату** + fallback на
   перезапис/копіювання; зберегти семантику «помилки ковтаються» (тести це покривають).
2. `Models.kt` requireZone: на API<26 приймати будь-який непорожній рядок
   (валідацію лишитися хосту) — як уже задумано catch-ом, тільки явно через
   `Build.VERSION.SDK_INT`.
3. `ChatScreen.kt`: `ZoneId.systemDefault().id` → `TimeZone.getDefault().id`.
4. CI: додати `:app:lintDebug` після тестів у `.github/workflows/android.yml`.
   Заборонено: нові `@SuppressLint("NewApi")` (перевірка grep у PR-описі).

**Verification.** Dragonborn: `./gradlew :app:lintDebug` = 0 errors (явна команда,
не через qa.sh check); повний suite; усі стор-тести зелені без змін.

**Exit.** Lint 0 локально й у CI; CI-гейт увімкнено.

**Rollback.** Revert PR (CI-гейт — окремий коміт усередині PR).

**Branch/PR.** `chore/lint-zero`.

**Model tier.** default.

## Step 5 — Keystore: токени не в plain (після S6, до S2)

**Context.** Секрети: ConfigStore.token, ConfigStore.inboxKey (device key),
ProfilesStore.tokens, RelayStore.routeToken + deviceSecret — усі plain.
Стори ковтають помилки запису й читання (див. Pre-flight) — міграція поверх
такого контракту без crash-safety дасть stranded-онбординг: `ConfigStore.load()`
читається синхронно в конструкторі VM до async-reconcile профілів.

**Design (піниться тут).**
- Без нових залежностей: власний AES-GCM; ключ у AndroidKeyStore, alias `dsh_tokens_v1`,
  формат значення: `enc:v1:<base64 IV+ciphertext+tag>` у тих самих JSON-полях.
  EncryptedFile відхилено (deprecated Jetpack Security).
- Порядок міграції **по одному стору**: прочитати plain → зашифрувати →
  **round-trip verify** (дешифрувати й звірити) → тільки тоді стерти plain →
  прапорець стору. Запис-несертність сторів виправити: `save()` повертає Boolean.
- Crash-таблиця (хто перемагає): plain only → мігрувати; обидва → verify vault,
  перемагає vault, plain стирається на наступному старті; vault only → норма;
  decrypt fail → fallback plain (якщо лишився), інакше порожньо (наявна corrupt-поведінка).
- Порядок сторів: ProfilesStore **раніше** за ConfigStore (профілі — джерело
  reconcile); ConfigStore.datа не стирається, доки vault профілів не верифіковано.
- Plain-бэкап після міграції лишається рівно один реліз (явна поступка rollback-у),
  видалення — TASK у S8 (не «окремим кроком» без господаря). Fallback-індикатор:
  рядок у Diagnostics «Token storage: Keystore / plain (fallback)».
- Втрата ключа (key invalidation) = токени нечитабельні → наявний connect-флоу
  (перепідключення вручну) — окремий smoke-сценарій у верифікації.

**Verification.** Dragonborn: тести (fake vault: round-trip формату, міграція
старого plain-формату, краш-стани таблиці, fallback) + повний suite.
Ручний smoke **dragonborn debug**-артефактом поверх 1.3.0 (in-place !):
старт → міграція відбулась → підключення живе → дамп файлів через `run-as`:
plain-токенів немає, лише `enc:v1:`; Diagnostics-рядок показує Keystore.
Сценарій втрати ключа: перевстановити debug із стертою keystore-даними
(окремий емулятор/пристрій непридатний — на QA-телефоні `pm clear` окремого
ключа не чіпає; прийнятний стенд — новий debug-інстал у worktree-емулятора
або фіксація обмеження в PR без сцени).

**Exit.** Мігровані інстали: vault primary, plain лише як бэкап із прапором
(видалення в S8); fallback видимий у діагностиці; жодного silent-fallback.

**Rollback.** Revert коду безпечний, доки plain-бэкап на місці (саме тому він
живе реліз). Після видалення в S8 rollback = лише вперед (hotfix).

**Branch/PR.** `security/token-keystore`. Strongest-model review PR обов'язковий.

**Model tier.** strongest (рев'ю), default (реалізація).

## Step 2 — VM split 1/4: SupportController

**Context.** За піненою архітектурою (див. секцію вище): Support отримує
`clientProvider`, VM-`scope`, свої стори; власний `StateFlow<SupportSection>`
(діагностика, feedback, doctor, boards, cost, preflight, plugins-список).
`diagnosticsText()` переїжджає в Support разом із даними (doctorPromptText
залишається в data-шарі й викликається з Support).

**Tasks.** Перенесення методів за таблицею 1:1; VM facade делегує тими самими
сигнатурами; UI-файли не чіпаються. `checkAppUpdate` НЕ чіпаємо (належить Connection, S4a).

**Verification.** Dragonborn повний suite+APK; smoke (S1-стенд, throwaway-сесія
не потрібна — read-only шити): Diagnostics, Feedback (рендер), Doctor (рендер),
Boards, Cost, Plugins preflight (409-стан хоста показується текстом сервера).

**Exit.** Support-логіки у VM не лишилось, крім делегування; UI не змінено; CI зелений.

**Rollback.** Revert PR.

**Branch/PR.** `refactor/vm-support-controller`. Owner: lead (інтеграція).

**Model tier.** default.

## Step 3a — VM split 2/4: ChatController (транспорт)

**Context.** За таблицею: history/open/close/older/compaction, send + command poll,
attachments, browser/fs, export, session note, models/presets/slash, legacy reasoning,
outbox flush. `onFrame` — chat-частина маршрутизується сюди.

**Tasks.** Перенесення 1:1; нові юніт-тести контролера на фейковому `GatewayApi`
(перші VM-рівневі тести в репо: send→command poll outcome, approval-state
переходи на фейкових фреймах, history merge). UI не чіпаємо.

**Verification.** Повний suite (нові тести включно) + APK; smoke за S1-процедурою
на throwaway-сесії: стримінг відповіді, attach image/file, export, browser preview.

**Exit.** Транспортної chat-логіки у VM немає; smoke ок; CI зелений.

**Rollback.** Revert PR.

**Branch/PR.** `refactor/vm-chat-transport`.

**Model tier.** default.

## Step 3b — VM split 3/4: ChatController (рішення)

**Context.** approvals/questions/explain, permission, queue, subagents/goal,
turn-diff+fork/revert, inbox, ops receipts. `checkAppUpdate` сюди НЕ входить.

**Tasks.** Перенесення 1:1 + тести на фейковому GatewayApi: queue update sequence,
permission switch через sendCommand, approval decide/explain gating.

**Verification.** Повний suite + APK; smoke за S1-процедурою (throwaway):
approval Allow/Reject на контрольованому tool-провокації з scratch (див. S1 п.3 —
якщо не вдалося спровокувати, smoke-обсяг чесно зафіксувати в PR, не імітувати).

**Exit.** Рішень-логіки у VM немає; CI зелений.

**Rollback.** Revert PR.

**Branch/PR.** `refactor/vm-chat-decisions`.

**Model tier.** strongest.

## Step 4a — VM split 4/4a: ConnectionController

**Context.** connect/disconnect/startClient, realtime lifecycle і routing
sessions-частини фреймів, профілі, hosts overview, `checkAppUpdate`, LAN
discover/pair, peak schedule. Власник `var client` і `realtimeJob`.

**Tasks.** Перенесення за таблицею; VM init-reconcile лишається у facade,
але викликає методи контролера (міграційні хуки S5 уже в сторах, VM-init
не переписуємо логічно).

**Verification.** Повний suite + APK; smoke: cold start з Default, switch profile
Default↔QA-E2EE за наявності стека (`.qa-relay` stack-up — явна команда в PR;
якщо стек не піднявся, фіксація в PR текстом, не мовчазний пропуск),
update-check вручну (GitHub latest), pull-to-refresh.

**Exit.** Connection-логіки у VM немає (крім стартового виклику в init); CI зелений.

**Rollback.** Revert PR.

**Branch/PR.** `refactor/vm-connection-controller`.

**Model tier.** strongest (realtime lifecycle + profile reconciliation).

## Step 4b — VM split 4/4b: SessionsController + facade-фінал

**Context.** sessions list/workspaces/meta/pin/archive/search, schedules,
skills, announcements, workbench, agent presets. Після цього кроку VM —
тільки combine + init + facade-делегування + `attentionInbox()`.

**Tasks.** Перенесення за таблицею; зафіксувати підсумкову оцінку рядків VM
(ціль ≤800, не ≤300 — facade-методів ~120, це чесна арифметика після таблиці).

**Verification.** Повний suite + APK; smoke: cold start, grouped home,
archived toggle, workbench-шит, announcements-шит.

**Exit.** Бізнес-логіки у VM немає; issue #3 закривається цим PR; CI зелений;
`wc -l AppViewModel.kt` додати в PR-опис.

**Rollback.** Revert PR.

**Branch/PR.** `refactor/vm-sessions-controller`.

**Model tier.** default.

## Step 7 — i18n: витяжка рядків (після S4b, серійно)

**Context.** Hardcoded EN у нових UI-файлах + VM-side user-visible рядки
(помилки/фідбеки в `chatError`/`queueFeedback` тощо — включати в інвентар).
`ChatScreen.kt` — спільний файл: крок серійний після S3b/S4b, паралельності з S6 немає.

**Tasks.**
1. Інвентар файловим списком у PR: `ui/chat/{AttentionSheet,BoardsSheet,SupportSheets,
   SessionToolsSheets,WorkbenchSheet,BottomNavBar,ChatScreen(меню/діалоги),FileBrowserLite,
   TurnDiffSheet}.kt` + VM-рядки з таблиці.
2. Винести в `values/strings.xml`; UK — у `values-uk/strings.xml` для всього
   винесеного (рівень покриття фіксувати відсотком у PR).
3. Перекладацьке рев'ю — maintainer (самоперевірка), зазначено в PR.

**Verification.** Повний suite + APK; smoke двома локалізаціями (UK-система:
home/chat/нові шити без EN-дір у межах інвентаря); grep-доказ у PR.

**Exit.** У файлах інвентаря не лишилось user-visible hardcoded EN, крім
перелічених технічних винятків у PR-описі.

**Rollback.** Revert PR (ресурси адитивні).

**Branch/PR.** `feat/i18n-backlog-surfaces`.

**Model tier.** default.

## Step 8 — Реліз 1.4.0 (+ видалення plain-бэкапу S5, + документація)

**Context.** Cut-line за Invariant 7. Релізний ранбук (канонічний, із досвіду 1.3.0):
resource pre-check (`nproc`, `free -h`, `df -h ~` на dragonborn); rsync ЯК У
`qa.sh check` (з виключенням `.qa-relay` — ніколи не шипити токен/стейт на
dragonborn); `ANDROID_HOME=$HOME/Android/Sdk`; тести + `assembleRelease`;
pullback `app-release.apk` у `releases/dsh-android-<ver>.apk` (gitignored, не комітиться);
перевірка: apksigner fingerprint = попередньому релізу, badging version;
коміт bump → push → CI; `gh release create` із SHA-256 APK у нотатках.

**Tasks.**
1. Dogfood-тріage перед релізом: відкриті issues + feedback-колектор за вікно
   1.3.0 — розподілити (фікс тут / окрема issue / wontfix із причиною). Owner: maintainer.
2. Видалити plain-бэкап токенів (S5 task): код видаляє бэкап для мігрованих інсталів
   на першому старті 1.4.0; тест на фейк-vault.
3. Оновити `docs/FULL-PARITY.md` + `docs/IMPLEMENTATION-BACKLOG.md` (статуси кроків,
   B25-спека S0) — у цьому ж PR, не «потім».
4. Bump 1.4.0 (code 5), dragonborn build, перевірки підпису/версії, GitHub release.
5. Звірити трекер: #3 закрито в S4b; B25 — за станом S0/хоста.

**Verification.** Як у Invariant 1 + apksigner/badging команди з ранбуку;
`releases/latest` == 1.4.0 (curl-перевірка B7-шляху).

**Exit.** 1.4.0 опубліковано; plain-бэкапу немає в мігрованих інсталах;
docs і трекер актуальні.

**Rollback.** Реліз не відкочується; hotfix 1.4.1 тим самим шляхом.

**Branch/PR.** `release/1.4.0` (bump+docs), за потреби `feat/always-allow-notification`
(тільки якщо хост підтримає outcome зі S0).

**Model tier.** default.

---

## Post-1.4.0 backlog: upstream-gap steps (додано 2026-12-14 аналізом deepseek-harness)

Повний аналіз: `docs/UPSTREAM-GAP-ANALYSIS.md`. Ці кроки йдуть ПІСЛЯ S8 (1.4.0)
і не блокують cut-line 1.4.0. Кожен = окрема задача в трекері (issue #13–#19,
`ready-for-agent`, самодостатні бріфи там); тут — лише вузли графа й ролі.

| Step | Зміст | Issue | Залежить від | Tier |
|---|---|---|---|---|
| S9 | Composer @-резолюція через хост (fileReferences + sessionMentions) | #13 | — | default |
| S10 | Воркспейси: rename/delete/reorder-sync | #14 | — | default |
| S11 | Model settings read-only (providers/describe/credentials presence) | #15 | — | default |
| S12 | Model settings edit (mutate/credentials/discover) | #16 | S11 + boundary-рішення власника в PR | default |
| S13 | Plugin market read-only + host.describe + /diagnostics | #17 | — | default |
| S14 | Handoff continue + context detail шит | #18 | — | default |
| S15 | Read-aloud on-device TTS | #19 | — | default |

S9–S15 між собою паралельні лише в непересічних файлах (composer vs settings vs
діагностика); спільні `AppViewModel.kt`/`ChatScreen.kt` — серійно за lead (як S2–S4).
Недоступне на поточному хості (`commands.list`, `schedule.catalog`,
`schedule.deliveryLimits` → not found) задачею НЕ стає — перегляд лише коли хост віддасть.

## Plan mutation protocol

- Крок ділиться/пропускається/переставляється лише з записом у цю секцію
  (дата, причина, куди поділась робота) і схваленням власника репозиторію.
  Мовчазне пропускання заборонене.
- Порядок S2→S3a→S3b→S4a→S4b незмінний без окремої причини (спільний файл VM).
- Нові кроки — в кінець із власним бріфом (крім B25-шляху зі S0/S8).

## Audit trail

- 2026-12-14: v1 draft → adversarial review REJECT (8 critical, 10 major).
- 2026-12-14: v2 — враховано C1–C8, M1–M10 (артефакт-правило, пінена архітектура +
  таблиця методів, ізольований S1, crash-safe S5, серійні S6→S7 & S6 перед S5,
  дроблення S3/S4, S0-спека одразу, cut-line, точні команди, ранбук).
- 2026-12-14: upstream-gap аналіз (`docs/UPSTREAM-GAP-ANALYSIS.md`, клон
  deepseek-harness + живі curl-шейпи) → додано post-1.4.0 кроки S9–S15,
  задачі #13–#19 у трекері. Cut-line 1.4.0 не змінено.
- 2026-12-14: `/to-spec` → `docs/SPEC-UPSTREAM-GAPS.md`, issue #20
  (ready-for-agent). Шов тестування: існуючий GatewayApi (один шов), як у
  SPEC-POLISH; S9–S15 трекають цей спек.
- 2026-12-14: mutation S6 task 2 — zone-валідація через `java.util.TimeZone`
  IDs + offset-форми (`Z`, `±HH:MM`, `GMT±H[:MM]`) замість SDK_INT-gated
  `ZoneId.of`: зберігає JVM-тестову семантику без `@SuppressLint`, legacy
  TimeZone IDs (EST тощо) проходять клієнтську перевірку — хост лишається
  фінальним валідатором. S6 і S0 виконано одним заходом `/implement`
  (два коміти: спершу docs/S0, потім код S6), lint 0 errors, 367 тестів.
- 2026-12-14: live QA spec #20 поверхонь на телефоні (debug dragonborn,
  лок `scripts/phone-lock.sh`): S5 Keystore-міграція, #13 @, #19 read-aloud,
  #18 handoff PUT — PASS; model settings + editor, workspace mgmt — PASS;
  doctor/feedback/update шити — PASS. Знайдено й виправлено: Settings-діалог
  overflow (`ac0987b`), drawer не прокручувався в ландшафті (пункти нижче
  Task board недосяжні), market EOF на stale keep-alive пулі (GET retry-once
  + `connectionPool.evictAll()`; POST/Prompt ніколи не ретраїться).
  Turn-diff: кнопка/шит рендеряться; success-шлях недосяжний наживо —
  хост тримає `changes.summary` лише в пам'яті живої сесії (старі сесії →
  коректний 404), свіжих `workspace/changes` на хості не було. Context
  detail 404 → issue #23 (gateway routing, не клієнт).
- 2026-12-14: S2 SupportController (`refactor/vm-support-controller`, draft PR):
  diagnostics/crash/test-notification/feedback/doctor/boards/cost/preflight+
  plugins/market+host-gateway діагностика перенесено 1:1 у SupportController
  (власний StateFlow<SupportSection>, VM facade combine; clientProvider-lambda;
  діагностичний снапшот — facade). Market увімкнено в Support понад таблицю
  (план писався до spec #20; домен plugins). Smoke на телефоні: Diagnostics +
  test notification, Doctor, Feedback render, Boards/Cost (host unavailable
  тексти), Preflight sheet+list — PASS; Run preflight: хост 409 read-only
  (curl-підтверджено), error-банер не захоплено скролом шита — частково.
- 2026-12-14: S3a ChatController (транспорт) (`refactor/vm-chat-transport`):
  history/open/close/older/compaction, models+presets+slash, send+command
  poll, attachments/outbox, browser, export, session note, legacy reasoning,
  onFrame chat-частина — у ChatController (StateFlow<ChatSection>, facade
  combine у ланцюжку Support+Chat; `commandPollJob`/`legacyReasoning`
  переїхали; pending approvals/questions ingestion — сюди, рішення — S3b;
  HostChanged лишається у facade). Перші VM-рівневі тести репо:
  ChatControllerTest на Proxy-fake GatewayApi (history merge, approval/
  question frame transitions, send→command poll outcome) — 3/3 PASS, весь
  suite 378 PASS, lint PASS (локально). Відхилення: PresetsStore (Context-
  bound) і Context замінено провайдер-лямбдами в депах контролера —
  тестованості без Android runtime. Phone-smoke ВІДКЛАДЕНО: dragonborn
  недоступний під час сесії, локальний debug-ключ несумісний із телефонним
  інсталом без втрати даних.
- 2026-12-14: S3b ChatController (рішення, стек на S3a): відповіді
  approvals/questions, explain gating, ops receipts, forkSession, subagents,
  goal, permissions+queue, inbox, turn-diff+fork/revert — у ChatController;
  тимчасові хелпери S3a прибрані. Тести: decide, explain-gating, queue steer
  sequence, permission switch через sendCommand+poll (ChatControllerTest 7/7,
  suite 382). Smoke S3a+S3b виконано після відновлення dragonborn:
  throwaway-сесія (OK-reply без тулів — send+frame ingestion), Files
  browser, Permission/Prompt queue/Session note шити — PASS; сесію
  заархівовано після smoke (archived 14→15).
- 2026-12-14: S4a ConnectionController (`refactor/vm-connection-controller`):
  connect/disconnect/startClient (власник `client`+`realtimeJob`), профілі
  (switch/add/delete/auto-select/relay), hosts overview, checkAppUpdate,
  LAN discover/pair, peak schedule refresh, HostChanged routing — у
  ConnectionController з StateFlow<ConnectionSection>; init-reconcile лишився
  у facade і викликає контролера. Support/Chat читають клієнта через
  провайдери на `connection.client` (явні типи властивостей розривають цикл
  інференсу). Disconnect: reset усіх секцій через колбеки (семантика
  колишнього `_state.value = AppUiState()`).
- 2026-12-14: S4b SessionsController + facade-фінал
  (`refactor/vm-sessions-controller`): sessions/workspaces/meta/pin/archive/
  search, schedules+history+delivery, skills, announcements, workbench,
  agent presets, handoff+context detail, workspace mgmt — у
  SessionsController; @-resolution — у ChatController; model settings —
  у SupportController. VM = combine(5) + init + facade-делегування +
  attentionInbox + prefs-сетери (2057→~1000 рядків із AppUiState; ціль
  ≤800 із урахуванням ~220 рядків самого data class не досягнута —
  facade-методів ~120, чесна арифметика плану). Smoke: cold start grouped
  home (+handoff banner), archived toggle, Workbench/Announcements шити
  — PASS. Латентний S3a-баг presetsCount у diagnostics-снапшоті виправлено
  заодно (читав rest замість ChatSection).
  Smoke S4a (попередній пункт): cold start Default,
  pull-to-refresh, manual update-check — PASS; switch Default→QA-E2EE
  (stack-up піднято, relay phase online): reconcile+switchProfile
  спрацювали (адреса перемкнулась), але temp gateway degraded
  (attach-конфлікт із живим gateway) → «Unauthorized (showing cached)»;
  назад на Default — живі сесії одразу. E2EE-leg не верифіковано наживо,
  зафіксовано в PR текстом.
- 2026-12-15: S7 закрито PR #29 (ui/chat EN+UK, 571/571; AppRoot і
  controller-повідомлення — зафіксовані follow-up винятки). S8 реліз
  1.4.0: plain-бэкап видаляється на першому верифікованому encrypted-read
  у всіх трьох сторах (тест на фейк-vault; undecryptable зберігає бэкап);
  FULL-PARITY/BACKLOG оновлено; bump 1.4.0/code 5. Доге-триаж: відкриті
  #23 (gateway-side, не блокер), #22 (needs-info, апстрім), #12 (план,
  закриття після релізу); feedback-колектор локально порожній.
- 2026-12-15: S8 завершено — 1.4.0 опубліковано (tag `v1.4.0`, GitHub
  Release з APK, підпис 37ACAA… збережено, SHA-256 APK у нотатках
  релізу). Blueprint S0–S8 закрито; #12 закривається цим релізом.
- 2026-12-15: UK-smoke виконано наживо (per-app locale uk-UA): home/chat/
  меню/Diagnostics/Doctor/Feedback/Cost — українською; заодно закрито
  DiagRow-мітки в AppRoot і кнопку Send (+26 ресурсів). Обидва
  `.plain-backup` (profiles + config) видалено на першому запуску нової
  збірки на пристрої — S8 cleanup верифіковано on-device. Локаль і
  авто-орієнтацію відновлено, лок звільнено.
- 2026-12-15: i18n follow-up закрито PR #31 (AppRoot + controller-
  повідомлення через MessageLocalizer; 752/752 ресурсів). Патч-реліз
  1.4.1 (code 6) з цими фіксами + DiagRow/Send; UK spot-check drawer
  відкладено (телефон відсутній у adb).
- 2026-12-15: S7 i18n (`feat/i18n-backlog-surfaces`): усі прямі Text/
  contentDescription літерали в `ui/chat/*.kt` (інвентар плану +
  фактично створені після нього шити) витягнуто в ресурси: +363 рядки
  EN і UK (571/571, покриття витягнутого — 100%). Динаміку (when/if у
  Text, хедери шитів, BottomNav enum, статус/мітки-хелпери) перенесено
  вручну. Винятки-лічильники: host-дані (імена/статуси/версії), символи
  та емодзі, preview-семпли. НЕ витягнуто (окремий слідуючий крок,
  зафіксовано в PR): `AppRoot.kt` (68 місць) і controller-повідомлення
  (chatError/queueFeedback тощо, ~131 літерал — потрібен message-resolver
  шов). UK-smoke на телефоні відкладено: фабрика тримала пристрій.
