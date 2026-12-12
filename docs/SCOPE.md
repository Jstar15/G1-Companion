# Scope — what we build, what we skip

**Rule:** this is a **UI reskin**. All functionality is G1 Companion's own (Parakeet/Zipformer ASR,
our translation, our audio chain, our BLE layer). Nothing talks to Even's servers, ever.

---

## A. Not required (excluded from the clone)

| Route / page | Why excluded | Consequence |
|---|---|---|
| `/login` | no Even account, no backend | app opens straight to Home |
| `/sign_up`, `/sign_up/email`, `/sign_up/region_select` | ditto | — |
| `/forget_password` | ditto | — |
| `/account` + `/account/nick_name` · `/email` · `/birthday` · `/password` | account management is meaningless without a server | account icon in the top bar becomes a no-op or opens "About G1 Companion" |
| `/store_page` | commerce | My G1 → Store row removed (or inert) |
| `/refer_a_friend_page` | growth/marketing | — |
| `/my_glasses/learn_explore` | Even content marketing | — |
| `/settings/whats_new` | release notes for their app | — |
| `/pdfview`, `/webview` | generic containers only used by store/legal | — |
| `/debug/*`, `/health`, `/log`, `/firmware`, `/common` | developer/test routes | not surfaced |
| `/settings/privacy_legal` | static legal copy for their product | not cloned (we ship our own notice later if needed) |

**Net effect:** the nav graph starts at Home; the person icon and Store/Inbox rows disappear unless
listed below as deferred.

## B. Deferred (decide later, not in Wave 1)

| Route / page | Note |
|---|---|
| `/my_glasses/inbox` + `/my_glasses/inbox_detail` | maps to phone-notification forwarding — genuinely useful, but needs a NotificationListenerService; revisit in Wave 3 |
| `/notification_experience_page` | marketing-style explainer for notifications |
| `/hand_out_map_setting` | map hand-off preference; we have our own map settings |
| `/settings/privacy_legal` | static; add our own when we ship publicly |
| `/settings/voice_control` | depends on their voice stack; ours differs |

## C. Kept, but UI-only (no server behaviour)

| Route | Behaviour in our app |
|---|---|
| `/onboarding_page`, `/onboarding_page_simple` | shown once on first run, "Pair your G1" → our pairing sheet |
| `/guide/connect_glasses` | real: drives our `G1BLEManager` scan/pair |
| `/splash_screen` | real: bootstraps BLE + engine warm-up |

## D. Consequence for the goal queue

Removed goals: **G4** (auth), **G29** (account), **G9** (store/refer), parts of **G8** (learn/explore),
**G28** partially (privacy/what's-new). Renumbering happens in `MIGRATION_STATE.md`; the goal count
drops from 31 to **26**.
