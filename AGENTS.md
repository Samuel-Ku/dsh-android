# AGENTS.md — правила агентів і використання інструментів у DSH Android

Цей файл — канонічні правила для будь-якого агента (lead і субагентів),
який працює в цьому репозиторії. Джерело першої частини — документація
встановленого DSH (див. «Джерела» внизу); друга частина — проєктні правила,
вироблені практикою цієї сесії.

## 1. Agents Teamwork у DSH (модель дерева субагентів)

### 1.1 Одна модель дерева = одна команда

- Root-агент (`lead`) і всі його нащадки — **одне спільне дерево субагентів**
  (одна команда). Окремих ростів/команд усередині дерева немає.
- Справжня ідентичність — **Session id**. Імена — лише model-facing адреси:
  root = `lead`, іменований нащадок = повний slash-шлях від root
  (напр. `reviewer/checker`), безімянний — його Session id.
- `list_agents` показує дерево, статуси (`running` / `inactive`) і спільну
  ємність: `running` (зайняті слоти, включно зі starting/resident/stopping;
  root не рахується) та `limit` (максимум; може бути перевищено після
  зниження ліміту). Спостереження **не резервує** слотів.
- Статуси `running`/`inactive` — це лише активність ходу, **не** завершення
  задачі і не гарантія доставки. Рядки `corrupt` / `unsupported` /
  `unavailable` означають, що не прочиталися нащадки цього рядка, але сам
  рядок лишається адресуємим.
- Звичайний fork сесії веде **нове окреме дерево**.

### 1.2 Делегування: `subagent` і `subagent_fork`

- `subagent` — свіжий дочірній агент без історії батька.
- `subagent_fork` — дочірній агент, сіднений завершеними ходами батька
  (поточний in-flight хід він **не бачить**).
- Ім'я (`name`): 1–32 символи, маленькі літери/цифри/дефіси, починається
  з літери, не `lead`, унікальне серед дітей одного творця. Без імені
  надається перше вільне `agent-N`.
- Промпт субагенту має бути **самодостатнім**: він не shares контекст
  розмови батька (крім fork). Вказуй: мету, скоуп запису файлів, контракт
  API/сигнатури, критерії готовності, заборонені зони.
- Незалежні делегування стартуй **разом в одному повідомленні** і паралельно
  роби власну роботу; не полінгуй статус. Коли лишилось лише чекати —
  завершуй хід, completion notice запустить наступний.
- Root зобов'язаний **зібрати результати всіх потрібних тіммейтів** перед
  фінальною відповіддю та сам переглянути фінальний diff і прогнати тести.
- Ліміт дерева в цій інсталяції — 6 (running рахує включно з root):
  не спавни більше, ніж дозволяє `list_agents`.

### 1.3 Повідомлення, очікування, переривання

- `send_message({agent, message})` — адресат за ім'ям з `list_agents` або
  Session id. Прийняття (`messageId`) — **ніколи не є відповіддю**;
  відповідь приходить окремим повідомленням.
  - Працюючий адресат отримує повідомлення як steer на наступному кроці.
  - Неактивний адресат: стартує/відновлює хід **тільки він сам**,
    його творці лишаються офлайн.
  - Повідомлення не перетинають межі різних дерев; себе/неіснуючого
    адресата слати не можна (помилка).
- `wait_agent` чекає **тільки inbox самого викликача** (exact-caller).
  Зміни задач, статусів чи Team mode його **не завершують** і не стартують
  агентів. `timedOut: false` = є очікуваний вхід; результат містить лише
  `timedOut`, тіла повідомлень ним не приходять (вони будуть доставлені
  моделі після завершення коду). `timeout_ms`: 10 000…3 600 000.
- `interrupt_agent` (якщо присутній у композиції): лише предок може
  зупинити **поточний хід** нащадка. Черга повідомлень і володіння задачами
  не змінюються; нащадки цілі. Прийняття ≠ миттєва зупинка.
- Без Team mode кожна дитина наприкінці ходу сама шле свій результат
  делегатору через `send_message` — тому в промптах вимагай явного звіту.

### 1.4 Team mode і спільна дошка задач

Team mode **вимкнений за замовчуванням** для нових сесій (включно з forks).
Вмикається користувачем у root-сесії (**Use Agent Teams** у меню моделі);
вибір зберігається й переживає рестарт, нащадки наслідують режим root.
Вимкнення ховає team-інструменти, але задачі лишаються.

Коли Team mode увімкнено, усі члени дерева мають однакові 4 інструменти
дошки задач (`team_task_create`, `team_task_list`, `team_task_get`,
`team_task_update`) і працюють так:

1. `team_task_list` — огляд (фільтри `status`, `owner`/`unowned`,
   `ready`, пагінація `cursor`/`limit` ≤ 100).
2. `team_task_get` — повна актуальна задача **перед** зміною чи виконанням.
3. `team_task_update action=claim` з `expected_revision` — старт роботи.
   Claim можливий лише для `pending` задачі, чиї `blocked_by` — `completed`;
   інакше `TEAM_TASK_BLOCKED`.
4. Виконання в межах заявлених `write_scopes`.
5. `team_task_update action=complete` з актуальною ревізією.

Правила дошки:

- **Кожна зміна — compare-and-set**: stale ревізія → помилка
  (`TEAM_TASK_STALE_REVISION`); ніколи не перезаписуй сліпо — перечитай
  задачу (`team_task_get`) і спробуй з новою ревізією.
- Дії: `claim`, `release`, `edit`, `set_dependencies`, `complete`,
  `reopen`, `reassign`, `delete`. Статуси: `pending`, `in_progress`,
  `completed`. Видалена задача лишається в історії, зникає з активного
  списку.
- **`reassign` — тільки root** (собі або будь-якому досяжному нащадку);
  решта членів самі клеймлять готові задачі. `owner` приймає імена з
  `list_agents`, `lead` або Session id; `owner` + `unowned` разом не можна.
- `write_scopes` — **advisory** підказки: workspace-relative префікси
  файлів/директорій, без абсолютних шляхів і `..`. Попередження про
  перекриття скоупів — не блокування і не замок.
- Готовність задачі **ніколи не стартує** власника; щоб дія відбулася після
  створення/зміни задачі — шли явний `send_message`.
- Володіння **не звільняється автоматично** (неактивність, переривання,
  падіння процесу цього не роблять) — звільняй/завершуй/призначай явно.
- Ліміт дошки `maxTasks` (default 256 живих задач) — вичерпання дає typed
  помилку, id не перевикористовуються.

### 1.5 Спільний checkout: обмеження, про які треба пам'ятати

- Усі члени команди ділять **один робочий каталог і файлову систему**:
  правки видимі всім одразу. Team mode **не дає** ізоляції робочих дерев,
  мерджів чи файлових локів.
- Тому: діли роботу на **непересічні скоупи запису**, записуй скоупи в
  задачі, порядок — через `blocked_by`. Bash, форматтери і генератори
  можуть обійти скоупи — фінальний diff переглядає і тестує root.
- Політика в промпті — координація, а не конфігурація/безпека: вона не
  може зупинити запис поверх чужих файлів.
- Нотиси доходять лише до живих локальних членів; холодні не
  відновлюються самі.
- Кожна зміна задачі розсилає клієнтам **повну дошку** (whole-view).
- `workflow`-інструмент — окремий механізм оркестрації багатьох субагентів
  скриптом; використовуй його лише коли користувач явно просить workflow
  або велику паралельну оркестрацію. Для 1–2 делегувань — звичайні
  `subagent`/`subagent_fork`.

## 2. Проєктні правила DSH Android

### 2.1 Принцип «своє і якісніше»

Функціонал береться з DSH Remote та інших застосунків, але **код пишеться
по-своєму**: ідіоматичний Kotlin/Compose, корутини/Flow, жодної
транслітерації оригінальних JS/Java. Сумісним лишається лише дротовий
протокол gateway. Кожна перенесена фіча має бити оригінал за швидкістю,
батареєю чи UX — або це обґрунтовано в `docs/FULL-PARITY.md`.

### 2.2 Паралельна робота субагентів

- Максимум субагентів — скільки дозволяє ємність дерева (див. `list_agents`).
  Спавни максимум паралельно лише з **непересічними скоупами запису**.
- Типовий поділ: шар даних (`data/**`, `net/**`) — воркер на кшталт
  dragonborn; UI-компоненти — окремі нові файли в `ui/chat/**`;
  фоновий шар — `notify/**`. **Спільні файли** (`AppViewModel.kt`,
  `ChatScreen.kt`, `AppRoot.kt`, маніфест, білд-файли) редагує тільки lead
  на етапі інтеграції.
- Контракти між паралельними задачами фіксуй **точними сигнатурами** в
  промпті (як pinned `GatewayClient`/`GatewayApi`) і одразу передавай їх
  виконавцям через `send_message`, якщо вони вже стартують.
- Паралельні gradle-збірки в одному дереві — заборонені (локи/кеш).
  Збірки ганяй по черзі, бажано на машині dragonborn (див. §2.3).

### 2.3 Машина dragonborn для важкої роботи

**dragonborn** — окрема машина в мережі, доступна по SSH (`ssh dragonborn`;
хост/користувач — у `~/.ssh/config` цього ПК). УВАГА: це **не** субагент
із таким ім'ям, а фізичний комп'ютер. Використовуй її для важких збірок,
тестів і довгих операцій, коли цьому ПК бракує ресурсів або треба
розпаралелити навантаження.

- На dragonborn встановлено: JDK, Android CLI + SDK 36
  (`~/Android/Sdk`), платформу 36 і build-tools 36.
- Перед вивантаженням перевіряй ресурси: `nproc`, `free -h`, `df -h ~`
  (диск машини заповнений ~85% — не качай зайвого).
- Синхронізація проєкту (не затирай remote-специфічне):
  `rsync -az --exclude=.git --exclude=app/build --exclude=.gradle --exclude=.kotlin --exclude=releases --exclude=local.properties <проєкт>/ dragonborn:~/dsh-android-build/`
- На remote `local.properties` має вказувати на remote-SDK або бути відсутнім
  при заданому `ANDROID_HOME=$HOME/Android/Sdk`.
- APK назад: `rsync dragonborn:~/dsh-android-build/app/build/outputs/apk/debug/app-debug.apk releases/`.
  **Підпис debug-ключа dragonborn відрізняється** від локального —
  на телефоні перед встановленням з іншої машини може знадобитись
  `adb uninstall` (дані застосунку втрачаються).

### 2.4 Пристрій для smoke-тестів

- Реальний телефон підключається по USB; серійник **не хардкодь** —
  спочатку `adb devices -l`.
- Перед кожним тапом перевіряй `topResumedActivity`: телефон можуть
  паралельно використовувати (чужий застосунок у форграунді перехоплює
  тапи й ввід!). Ланцюжок relaunch→tap→screenshot роби одним bash-викликом.
- Тестові токени після тестів стирай (`pm clear`), тимчасові gateway —
  зупиняй, `adb reverse` прибирай.
- Скріншоти для доказів конфліктів/UI клади в `docs/screenshots/`.

### 2.5 Git і комунікація

- Цей репозиторій **standalone**: власний git, жодного remote на dsh-Remote,
  не форк. Коміти робить lead після інтеграції та зеленої збірки.
- Питання користувачу — тільки через popup `ask_user_question` (одне
  питання = одне рішення, рекомендований варіант першим), ніколи прозою в
  чаті. Пряма інструкція діяти автономно скасовує уточнення, крім
  незворотних/справді неоднозначних кроків.
- Звіти агенти пишуть самодостатньо: файли, сигнатури, відхилення від
  контракту, результат тестів. Статус `inactive` ≠ провал.

## Джерела (встановлений DSH, `$DSH_INSTALL_DIR`)

- `docs/subsystems/subagent.md` — runtime субагентів, імена, повідомлення,
  ємність, Cordis API.
- `node_modules/@deepseek-ai/dsh-tool-subagent-control/README.md` —
  `send_message`, `wait_agent`, `list_agents`, `interrupt_agent`.
- `node_modules/@deepseek-ai/dsh-agent-team/README.md` — дошка задач,
  Team identity, durability, обмеження.
- `node_modules/@deepseek-ai/dsh-tool-agent-team/README.md` — чотири
  team_task_* інструменти та team policy.
- `docs/tool-catalog.md` (секції `team_task_create/get/list/update`) —
  точні схеми інструментів.

## Agent skills

### Issue tracker

Issues and specs live in GitHub Issues for this repo (via the `gh` CLI). See `docs/agents/issue-tracker.md`.

### Triage labels

Standard five-label vocabulary (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout: `GLOSSARY.md` + `docs/adr/` at the repo root. See `docs/agents/domain.md`.

### Manual QA tooling (phone)

Use `scripts/qa.sh` instead of hand-rolled adb chains — it encodes the
lessons from the manual-QA rounds:

- `shot <name>` — screencap+pull into `docs/screenshots/` (the `android`
  CLI screenshot path hits disk quota on this machine; `/tmp` writes are
  unreliable — keep QA artifacts inside the project dir).
- `taptext <text>` — tap by uiautomator node text instead of estimating
  screenshot coordinates (the ×1.04 guessing loop was the single biggest
  time sink in QA rounds).
- `flip <Default|QA-E2EE>` — switch the active profile by rewriting the
  store file via `run-as` (debug builds only) + relaunch.
- `stack-up` / `stack-down` — local relay broker + TLS proxy + temp
  gateway from preserved `.qa-relay/` state (enrollment and device
  pairing survive restarts). Also re-sets `adb reverse` forwarding.
- `check` — rsync to dragonborn, unit tests + debug APK + test count.

Operational rules learned the hard way:

- The phone is in parallel human use: verify `topResumedActivity` before
  every tap chain, and chain relaunch+tap+screenshot in ONE bash command
  (foreground changes between calls).
- `adb reverse` drops on USB re-enumeration — re-set it right before use.
- Two gateways against one DSH host cause attach/list conflicts
  ("already connected"); prefer the live gateway for QA, isolated
  instances only for pairing/E2EE-stack tests.
- Reference gateway/broker code anchors live in `docs/REFERENCE-MAP.md`;
  `AppViewModel.kt` is integration-owned and large — prefer new files and
  small hooks over growing it.
