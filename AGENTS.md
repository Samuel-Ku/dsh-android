# AGENTS.md — правила агентів і використання інструментів у DSH Android

Цей файл — проєктні правила для будь-якого агента (lead і субагентів),
який працює в цьому репозиторії; вироблені практикою сесій тут.
Загальну модель субагентів/команди не дублюємо — вона в глобальному
`~/.dsh/AGENTS.md` (див. §1).

## 1. Agents Teamwork у DSH

Не дублюємо тут: повна модель дерева субагентів, делегування,
повідомлення/очікування і дошка задач описані в глобальному
`~/.dsh/AGENTS.md` (інжектиться в кожну сесію) та в джерелах унизу
(`$DSH_INSTALL_DIR/docs/subsystems/subagent.md` тощо). Проєктно-специфічний
лишається лише поділ скоупів у §2.2.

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
- Foreground-верифікація перед тапами — у секції Manual QA tooling унизу.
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
