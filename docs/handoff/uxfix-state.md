# wip/uxfix: state

Branch `wip/uxfix` from `beta20-int` @ d39377b, worktree `~/AndroidStudioProjects/cpwt-uxfix`. Not pushed.
The items are the manual author's «Found while writing» list (cpwt-manual/docs/handoff/manual-state.md), numbered as there.
Version, README, changelog and latest.json are unchanged. New and changed strings: the `// wip/uxfix` block at the end of en.tsv.

| # | Item | Status | What changed |
|---|---|---|---|
| 1 | Wrong paths in hints | done | Add-on «Видео» → Функции → Регион видео; ГБО → Машина и адаптер → ГБО (газ); Медиа → Система → Включать музыку при запуске; Голоса предупреждений → Звук и голос → Голосовые предупреждения; 3D → Мониторинг → Мотор. SSM1 «Отправьте журнал (Настройки → Система → Журнал обмена)». «Найден OpenPort 2.0: … Настройки → Машина и адаптер → Адаптер». «Крен и уклон» / G-метр notes: «Дополнения» and «Замеры» → «G-метр и крен». Empty screens: «кнопкой «Добавить»». Relay card: «долгое нажатие, «Добавить», «Выходы: кнопки и регуляторы»». Система → Доработки: «Форсунки («Машина и адаптер» → «Топливо»)». `UxPathsTest` checks every «Настройки → X», «Замеры» → «X», «Мониторинг» → X in string literals and every add-on settings path against the code. |
| 2 | «ЭБУ молчит» | done | Names OpenPort 2.0 / ELM327 (bus «Авто» or CAN), not the CAN adapter. One wording «Subaru примерно с 2008 года (Forester SH и новее)» in the hint, the ELM327 notes and the bus line. `NoAnswerTextTest` updated. |
| 3, 4, 6 | Settings split across tabs | done | Nothing moved. «Ещё: …» lines: Машина и адаптер → «Ещё: Функции → «Быстрый опрос», «AVCS», «Опрос АКПП»»; Функции (poll block) → «Ещё: Машина и адаптер → «Адаптер» и «Шина»»; Функции «Проверять обновления» ↔ Система «Обновление приложения»; Мониторинг → Шины → «Ещё: Настройки → Функции → «Давление в шинах (TPMS)», тот же переключатель»; Топливо → «Ещё: размер форсунок виден в Система → «Доработки машины»»; CAN block → «Это же поле — слева в «Топливо»». «Опрос АКПП» and «Только температура ATF» hidden with a manual gearbox. `UxCrossRefTest`. |
| 5 | «Обновление приложения» hint | done | Two lines: what the button does (download resumes, Android's installer, you confirm) and, by the «Проверять обновления» switch, whether the app looks by itself once a day. `UxUpdateHintTest`. |
| 7 | «3D-модель, цвет и номер» | done | Shown only with the 3D add-on on. `UxSmallTest`. |
| 8 | Names | done | «Голосовой помощник» for the switch and all hints («Имя помощника»…). CSV = «лог» (the «Запись лога» info said «журнал»), adapter = «журнал обмена». Tabs unchanged. `UxSmallTest`. |
| 9 | Unsaved fuel / LPG / assistant name | done | Draft kept in memory until «Сохранить» (`ui/FormDraft.kt`): only changed fields, the rest re-read; «Не сохранено: нажмите «Сохранить»» beside the button; a toast when the form leaves the screen with changes. `UxFormDraftTest`. |
| 10 | LPG «Перейти к настройкам» | done | LPG → «Машина и адаптер», media → «Система». `UxPathsTest`. |
| 11 | SSM1 as info | done | Tinted info card «Справка: Subaru до 1999 года (SSM1)». `UxSmallTest`. |
| 12 | Back in Settings | done | One press leaves Settings to the screen before (`data/SettingsBack.kt`); `SettingsMapTest` updated. `UxSettingsBackTest`. |
| 14 | First run | todo | |
| 15 | Video on the move | todo | |
| 16 | Names on Home / bars | todo | |
| 17 | ATF on the compact screen | todo | |
| 18 | ATF adaptation reset on «АКПП» | todo | |
| 19 | Defogger log | todo | |
| 20 | «Датчики» in demo | todo | |
| 22 | Backup with LPG refills | todo | |
| 24 | Demo trouble codes | todo | |
| 13, 21, 23, 25, 26 | — | left alone | As decided. |

## Commits
See `git log d39377b..wip/uxfix`.
