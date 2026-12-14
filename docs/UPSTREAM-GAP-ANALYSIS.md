# UPSTREAM-GAP-ANALYSIS.md — deepseek-harness потенціал vs мобільний застосунок

Date: 2026-12-14. Sources: upstream repo `deepseek-ai/deepseek-harness` (shallow clone,
master), reference gateway `dsh-Remote/gateway.js` (ADAPTIVE_RPC_METHODS =
єдина досяжна з телефону RPC-поверхня + plugin HTTP-роути), живі curl-перевірки
проти gateway `192.168.2.166:8788` (Default профіль). Companion:
`FULL-PARITY.md` (dsh-Remote web vs app), `IMPLEMENTATION-BACKLOG.md`,
`plans/next-work-after-1.3.0.md`.

## Вердикт

Ядро потенціалу хоста для мобільного remote-клієнта закрите майже повністю:
із 53 adaptive-RPC методів застосунок використовує 35 наживо; із решти 18 —
7 недоступні/порожні на поточному хості або застарілі (не прогалини), а 11 —
реальні відсутні можливості (задачі #13–#19). Підсистеми хоста, що не мають
gateway-поверхні, телефоном не досяжні в принципі без змін у gateway/хості —
вони перелічені окремо, щоб не виникало ілюзії «треба просто додати кнопку».

## 1. RPC-поверхня gateway (ADAPTIVE_RPC_METHODS, 53) — покриття

### Використовується (35)

agentPresets.list, permissionPresets.catalog, schedule.{create,edit,history,list,run,view},
session.{attachment,cancel,continue,create,deliveryStatus,fork,history,list,models,prompt,queueState,rename,search,selectModel,updateQueue},
skills.list, subagent.{interrupt,list},
goal.{clear,complete,create,edit,pause,resume} (динамічно `goal.$action`),
workspace.{archiveSession,create,list,pinSession,unarchiveSession,unpinSession}.
Поза списком, але використовується: `session.getCompactionStatus` (через command-status
operation — як у веб), events.mux/host + poll, ws-ticket.

### Відсутнє і досяжне — задачі створено

| Метод(и) | Що дає користувачу | Задача |
|---|---|---|
| `fileReferences.list` + `sessionReferenceResolver.candidates` | Хостова @-резолюція в композері: файли сесії + згадки інших сесій (mention-формат `@[Title](dsh-session:…)`) | #13 |
| `workspace.rename`, `workspace.delete`, `workspace.insertBefore`, `workspace.insertSessionBefore` | Перейменування воркспейсу, видалення реєстрації (не файлів), канонічний серверний порядок | #14 |
| `llm.providers`, `llm.discoverModels`, `settings.describe/mutate/openDocument`, `credentials.describe/set/unset` | Екран налаштувань провайдерів/ моделей (веб model-editor) | #15 (read), #16 (edit) |
| `host.describe` | Метадані хоста для діагностики (версія, cwd, attachedSessions) — curl-перевірено | #17 |

### Відсутнє, але зараз недоступне на хості (не задачі)

| Метод | Спостереження |
|---|---|
| `commands.list` | На живому хості: `not found` / порожня відповідь із sessionId. Веб його теж не кличе. Переглянути, коли хост віддасть каталог. |
| `schedule.catalog`, `schedule.deliveryLimits` | `not found` на живому хості; веб не використовує. |
| `session.getQueue` (legacy) | Витіснено `session.queueState` (modern adapter). Не прогалина. |
| `session.getModel` | Діагностичний список методів; `session.models` покриває. |

## 2. Plugin HTTP-роути gateway (`/remote/api/plugins/*`)

Використовується: `state`, `preflight` (план-діагностика, B23).
Відсутнє read-only: `market/indexes`, `market`, `details`, `readme` → задача **#17**
(лише читання; `operations`/`recover` — записи, лишаються desktop-side за рішенням).

## 3. Gateway-роути поза RPC

| Роут | Стан | Задача |
|---|---|---|
| `/handoff` GET/PUT/DELETE | Живий (`{ok:true,handoff:null}`), застосунок не використовує | #18 |
| `/api/dsh-context/detail` | Живий (веб insights context tab: події compaction/prune/inject) | #18 |
| `/diagnostics` | Живий і багатий (версія gateway, upstream flavor, mux/host reconnects, recent events) — застосунок показує лише локальні рядки | #17 |
| `/stats/summary`, `/crash-logs`, `/feedback`, `/announcements.json`, `/health`, `/fs/*`, `/workbench`, `/api/file-inbox`, `/api/session.export`, `/api/operations`, `/api/respond`, relay/e2ee, lan-pair | Використовуються | — |
| `/build.json`, `/update.json`, `/dsh-remote.apk` | Чужий update-канал оригінального застосунку; наш B7 іде через GitHub Releases — навмисно | — |

## 4. Підсистеми upstream без gateway-поверхні (не досяжні з телефону)

| Підсистема | Чому не задача мобільного застосунку |
|---|---|
| `terminal` (PTY), `computer-use`, `browser-use` | Агентні можливості хоста; PTY — давнє свідоме skip (немає host-протоколу для телефону). |
| `jobs`, `workflow` (скрипт-оркестрації), `forge` (PR/MR), `worktrees` (enter_worktree) | Агентні seam-и; workflow-увага на телефоні вже є через realtime-проєкції (B5). |
| `im`, `webhook`, `liveshare`, `ssh`, `mcp`, `lsp`, `acp` | Канали/інтеграції хоста; gateway їх не проксиює. Потребують upstream/gateway змін. |
| `office-kit` / `document` | Конвертація офісних файлів на хості; телефонна цінність — лише превʼю виводу, роуту немає. |
| `translation`, `read-aloud` (host TTS) | Read-aloud робиться краще локально: задача **#19** (Android TTS, без хоста). |
| `account` (sign-in через браузер) | Дані акаунта/балансу вже видно через cost-insights (B20); sign-in лишиться desktop-флоу. |
| `extensions` (plugin views у WebView) | Свідоме рішення безпеки: arbitrary code у WebView не шипимо. |
| `product-telemetry`, `otel`, `session-telemetry` | Спостережуваність хоста; телефонний еквівалент — локальна діагностика + crash logs (є). |
| `voice-input` (host STT провайдери) | Застосунок використовує on-device `SpeechRecognizer` — працює офлайн, хост не потрібен. |
| `feedback` (host) | Покрито B9 (POST /feedback). |

## 5. Свідомі межі (не прогалини, рішення зафіксовано раніше)

- **B25 «always allow»** — окрема upstream-спека: `docs/B25-UPSTREAM-SPEC.md`
  (issue #22). Аж ніяк не мобільна задача без підтримки хоста.

- Admin write-дії gateway (token rotate, device-keys, upstream switch, relay
  bind/enroll) — desktop-side. Виняток під питанням — `credentials.set/unset`
  у задачі #16: веб робить це client-авторизованим RPC; рішення за власником у PR.
- GenUI `echart` raw options — безпечний текстовий fallback.
- Повна i18n — long-tail (plановий крок S7 у blueprint).

## 6. Створені задачі за результатами аналізу

| # | Задача | Тип |
|---|---|---|
| #13 | Composer @-резолюція через хост (fileReferences + sessionMentions) | feature |
| #14 | Керування воркспейсами (rename/delete/reorder-sync) | feature |
| #15 | Model settings — read-only/providers екран | feature |
| #16 | Model settings — edit-слайс (mutate/credentials/discover) | feature, потрібне boundary-рішення |
| #17 | Read-only каталоги: plugin market + host.describe + /diagnostics | feature |
| #18 | Handoff continue-карта + context detail шит | feature |
| #19 | Read-aloud (on-device TTS) | feature, телефон-нативно |

Усі — `ready-for-agent`, з self-contained бріфами та критеріями в тілах issue.
Кроки в blueprint-плані: S9–S15 (додано мутацією плану, див. Audit trail там).
