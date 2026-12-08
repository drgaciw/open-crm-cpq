# UI-CRM-SLDS design contract

> **Status:** Phases 0–3 done · Phase 4 code done, browser UAT open · Phase 5 deferred
> **Last updated:** 2026-12-05 (SLDS 2 Cosmos-style visual retheme)
> **Machine-readable companion:** [`UI-CRM-SLDS-design-tokens.html`](UI-CRM-SLDS-design-tokens.html) (the same tokens as CSS, JSON and live component specimens)

| | |
| --- | --- |
| Story | [UI-CRM-SLDS](https://app.notion.com/p/416f7cb4e4df819893e2fd47a9ae8b07) (BC-12) |
| Plan SSOT | [SLDS 2 Agentic UI → Open CRM Angular UX](https://app.notion.com/p/416f7cb4e4df81ec86aef44507fb5015) |
| Source artifact | `slds2-agentic-ui-reference.html` (SLDS 2 Components for Web · Agentic UI Reference) |
| Token source of truth | `:root` in [`frontend/apps/crm/src/styles.scss`](../../frontend/apps/crm/src/styles.scss) |
| Status tone map | `CRM_STATUS_TONES` in [`frontend/libs/shared/models/src/lib/status-tokens.ts`](../../frontend/libs/shared/models/src/lib/status-tokens.ts) |
| Visual gate | [`visual-gate.md`](visual-gate.md) (Playwright baselines, 1440×900) |
| Decision | 2026-11-12 via Cloudflare Clef: SLDS2-inspired Material Cosmos, no LWC, agent panel UI shell before Jev flags |

If this document and `styles.scss` disagree, **`styles.scss` wins**; fix this document in the same PR.

---

## 1. Brief

| Field | Value |
| --- | --- |
| Container | Angular 22 CRM shell (`frontend/apps/crm`) |
| Theme | SLDS2-inspired Material Cosmos: semantic `--crm-*` CSS variables + Angular Material (M3, density `-2`) |
| Data model | CRM/CPQ REST via gateway (`/api/v1/...`) |
| Permissions | Seller OAuth / existing CRM roles; no new Salesforce FLS |
| Interaction | Keyboard + visible focus; writes stay confirm/reject where already required |
| Non-goals | LWC runtime, vendored SLDS CSS, any `--slds-*` / `--slds-c-*` property, Salesforce Sans / logos / icons, enabling `opencrm.jev.*.enabled`, backend changes |

---

## 2. Rules for agents and contributors

Use RFC 2119 keywords. These are the rules a coding agent should check before opening a PR.

### MUST

1. Use `var(--crm-*)` for every color, radius, shadow, spacing step and font size in new styles.
2. Use the documented **literal fallback** when a component style supplies one: `var(--crm-space-md, 12px)`, not an old value (see [§8 Known drift](#8-known-drift-and-review-findings)).
3. Resolve status / stage colors through `CRM_STATUS_TONES`, never through a local hex map.
4. Use `PageHeaderComponent` for list and record headers; record pages use the `record` variant (highlights panel).
5. Use `DataTableComponent` inside `ListViewComponent` for CRM list pages.
6. Keep text contrast ≥ 4.5:1 (≥ 3:1 for text ≥ 18.66px bold / 24px regular and for non-text UI such as icons and focus rings). Check [§6](#6-contrast-matrix) before adding a new pair.
7. Give every interactive element a visible `:focus-visible` state using the standard focus treatment (§3.6).
8. Preserve existing `data-testid` values and aria attributes; e2e and UAT scripts rely on them.
9. Update the visual baselines (`npm run visual:update`) and get owner sign-off for any visible change.

### MUST NOT

1. Add hardcoded palette hex in feature styles (only inside a `var(--crm-*, <fallback>)`).
2. Build a one-off detail header when the record `PageHeader` exists.
3. Ship unstyled native `<select>` / `<input>` as a long-term filter bar; use Material outline fields.
4. Add Salesforce proprietary tokens, assets or LWC markup.
5. Flip any `opencrm.jev.*.enabled` flag from UI work.
6. Tick a visual acceptance box from unit tests or a compiling SCSS build alone.

### SHOULD

- Space with the 4px scale only (§3.3). Off-scale values (6px, 14px, 0.95rem) are legacy; do not copy them.
- Prefer Material component `*-overrides` mixins in `styles.scss` over `::ng-deep`.

---

## 3. Tokens

All values are defined on `:root` in `styles.scss`. Base font size is **13px**, set on `body` only (`body { font-size: var(--crm-font-size-sm) }`). The root keeps the browser default **16px**, so the `rem` values below resolve against 16px. Never set a font size on `html`: before D10 the rule covered `html, body`, so every `rem` resolved against 13px and body text rendered at 10.56px.

### 3.1 Color

| Token | Value | Role |
| --- | --- | --- |
| `--crm-color-brand` | `#066afe` | Links, brand buttons, active tab, focus |
| `--crm-color-brand-strong` | `#0250d9` | Brand hover / pressed; text on brand container |
| `--crm-color-brand-container` | `#eef4ff` | Selected rows / nav, soft brand fill |
| `--crm-color-on-brand` | `#ffffff` | Text on brand / danger / success fills |
| `--crm-color-ink` | `#181818` | Body text |
| `--crm-color-muted` | `#5c5c5c` | Secondary text, table headers |
| `--crm-color-weak` | `#747474` | Placeholders, icons (white surfaces only, see §6) |
| `--crm-color-line` | `#e5e5e5` | Borders, dividers, row lines |
| `--crm-color-line-strong` | `#c9c9c9` | Field and neutral-button borders |
| `--crm-color-canvas` | `#f3f3f3` | Page background |
| `--crm-canvas-band` | `linear-gradient(#cfe9fe 0, #f3f3f3 240px)` | Cosmos band, top 240px of the content area |
| `--crm-color-surface` | `#ffffff` | Cards, panels, global header |
| `--crm-color-success` | `#2e844a` | Success fill, icon, border |
| `--crm-color-success-ink` | `#194e31` | Success text on container |
| `--crm-color-success-container` | `#cdefc4` | Success soft fill |
| `--crm-color-success-strong` | `#194e31` | Strong success text |
| `--crm-color-success-strong-container` | `#91db8b` | Strong success fill (Won / Accepted) |
| `--crm-color-warning` | `#dd7a01` | Warning icon / border (not for text) |
| `--crm-color-warning-ink` | `#8c4b02` | Warning text |
| `--crm-color-warning-container` | `#fef1cd` | Warning soft fill |
| `--crm-color-danger` | `#ba0517` | Error text, destructive fill |
| `--crm-color-danger-container` | `#feded8` | Error soft fill |
| `--crm-color-info` | `#0b5cab` | Info text / icon |
| `--crm-color-info-container` | `#d8e6fe` | Info soft fill |
| `--crm-color-accent` | `#7526e3` | Purple accent (Contacts, secondary pipeline tone) |
| `--crm-color-accent-container` | `#f2e9fd` | Purple soft fill |
| `--crm-color-teal` | `#0b827c` | Teal accent (Leads) |
| `--crm-color-teal-ink` | `#056764` | Teal text on container |
| `--crm-color-teal-container` | `#c2f5ee` | Teal soft fill |
| `--crm-color-neutral` | `#5c5c5c` | Neutral pill text |
| `--crm-color-neutral-container` | `#f3f3f3` | Neutral fill, table header band, row hover |
| `--crm-color-muted-container` | `#f3f3f3` | Legacy alias of neutral container |
| `--crm-color-track` | `#e5e5e5` | Progress / stage-path track (legacy name) |
| `--crm-color-empty` | `#747474` | Empty-state icons (legacy name) |

### 3.2 Typography

| Token | Value | px | Use |
| --- | --- | --- | --- |
| `--crm-font-family` | `-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif` | | All UI text |
| `--crm-font-size-xs` | `0.75rem` | 12 | Table headers, field labels, badges, breadcrumbs |
| `--crm-font-size-sm` | `0.8125rem` | 13 | Body, buttons, tabs, inputs |
| `--crm-font-size-md` | `0.875rem` | 14 | Emphasis, highlight values, empty-state title |
| `--crm-font-size-lg` | `1.25rem` | 20 | Record names, dialog titles |
| `--crm-font-size-xl` | `1rem` | 16 | Card, toolbar and form-section titles |
| `--crm-font-size-title` | `1.125rem` | 18 | Page-header and list-view titles |
| `--crm-font-weight-semibold` | `600` | | Labels, buttons, active tab |
| `--crm-font-weight-bold` | `700` | | Headings, card titles |

Body line-height is `1.5`. Letter-spacing is `0` everywhere except uppercase eyebrow labels.

**Component type sizes not yet tokenised** (use these literals until a token exists):

| Element | Size | Weight | Line-height |
| --- | --- | --- | --- |
| Page header title (page variant) | `1.125rem` (18px) | 700 | 1.25 |
| Page header title (record variant) | `1.375rem` (22px) | 600 | 1.25 |
| Card title / toolbar title / form section title | `1rem` (16px) | 700 / 600 / 600 | — |
| Headline small (Material) | `1.5rem` (24px) | 700 | — |

### 3.3 Spacing (4px base)

| Token | px | Typical use |
| --- | --- | --- |
| `--crm-space-xxs` | 2 | Label → value gap, nav-tab gap |
| `--crm-space-xs` | 4 | Icon-button gaps, badge clusters, stage-path gap |
| `--crm-space-sm` | 8 | Default inline gap, table cell side padding, button groups |
| `--crm-space-md` | 12 | Toolbar padding, form-row gap, identity gap |
| `--crm-space-lg` | 16 | Card padding, section spacing, table outer cell padding |
| `--crm-space-xl` | 24 | Record header side padding, global `.page-container` padding |
| `--crm-space-xxl` | 32 | Empty-state vertical padding, highlight column gap |
| `--crm-page-max` | 1400 | Max content width |

The 2026-12-05 scale is denser than the previous one (`md` 16→12, `lg` 24→16, `xl` 48→24).

### 3.4 Shape and elevation

| Token | Value | Use |
| --- | --- | --- |
| `--crm-radius-xs` | `4px` | Small chips, tiles |
| `--crm-radius-sm` | `4px` | Skip link, small tiles |
| `--crm-radius-md` | `8px` | Inputs, menus, snackbars, object icons |
| `--crm-radius-lg` | `20px` | Cards, list views, record header, dialogs |
| `--crm-radius-pill` | `9999px` | Buttons, search trigger |
| `--crm-radius-badge` | `15rem` | Status pills, chips |
| `--crm-shadow-card` | `0 2px 2px rgba(0, 0, 0, 0.1)` | Cards, list views, nav bar |

### 3.5 Fixed component dimensions

| Element | Value |
| --- | --- |
| Global header (toolbar) height | 52px, grid `1fr / minmax(0, 36rem) / 1fr` |
| Navigation tab bar height | 44px; tab underline 3px |
| Global loading strip | 3px |
| Side drawer width | 280px (`over` mode at all widths) |
| Button height / horizontal padding | 32px / 16px |
| Form field / search input height | 32px |
| Icon button (table row action) | 32 × 32px |
| Table header row / body row | 32px / 36px |
| Status badge height | 22px (label line-height 18px) |
| Object icon (page / list) | 32 × 32px, glyph 20px |
| Object icon (record header) | 48 × 48px, glyph 28px |
| Stage-path step min height | 36px |
| Empty state min height | 240px (200px ≤ 600px); icon 48px (40px) |
| Agent panel max width | 520px |
| Form shell max width | 800px |
| Mobile breakpoint | `max-width: 767.98px` |

### 3.6 Focus

| Token | Value |
| --- | --- |
| `--crm-focus-ring` | `#066afe` (a **color**, not a shorthand) |
| `--crm-focus-ring-shadow` | `0 0 0 3px rgba(6, 106, 254, 0.4)` |

Standard treatment (global in `styles.scss`):

```css
:focus-visible {
  outline: 1px solid var(--crm-focus-ring);
  outline-offset: 1px;
  box-shadow: var(--crm-focus-ring-shadow);
}
```

Use an inset variant (`outline-offset: -3px`) only where an outer ring would be clipped (table rows inside `overflow: hidden` cards).

---

## 4. Status tones

Status / stage pills use a soft container fill, `--crm-color-ink` label text and a 1px inset border of the tone ink at 35% (`color-mix`). The **ink** column is the tone used for that border, and for text when a tone is used outside the badge.

| Tone | Ink | Container | Ink on container |
| --- | --- | --- | --- |
| `info` | `--crm-color-info` `#0b5cab` | `--crm-color-info-container` `#d8e6fe` | 5.32:1 |
| `infoStrong` | `--crm-color-brand-strong` `#0250d9` | `--crm-color-brand-container` `#eef4ff` | 6.03:1 |
| `success` | `--crm-color-success-ink` `#194e31` | `--crm-color-success-container` `#cdefc4` | 7.69:1 |
| `successStrong` | `--crm-color-success-strong` `#194e31` | `--crm-color-success-strong-container` `#91db8b` | 5.84:1 |
| `warning` | `--crm-color-warning-ink` `#8c4b02` | `--crm-color-warning-container` `#fef1cd` | 5.98:1 |
| `danger` | `--crm-color-danger` `#ba0517` | `--crm-color-danger-container` `#feded8` | 5.33:1 |
| `accent` | `--crm-color-accent` `#7526e3` | `--crm-color-accent-container` `#f2e9fd` | 5.68:1 |
| `teal` | `--crm-color-teal-ink` `#056764` | `--crm-color-teal-container` `#c2f5ee` | 5.62:1 |
| `muted` | `--crm-color-muted` `#5c5c5c` | `--crm-color-muted-container` `#f3f3f3` | 6.03:1 |
| `neutral` | `--crm-color-neutral` `#5c5c5c` | `--crm-color-neutral-container` `#f3f3f3` | 6.03:1 |

---

## 5. Component specifications

Exact values from the component sources. Spacing is written as token (px).

### 5.1 Crosswalk: SLDS 2 need → Angular

| SLDS 2 / Figma need | Open CRM component | Status |
| --- | --- | --- |
| Global Header | `ToolbarComponent` (global header) + `NavTabsComponent` + `SidebarComponent` (drawer) | Done |
| Page Header | `PageHeaderComponent` (page / record variants) | Done |
| List View | `ListViewComponent` + `DataTableComponent` | Done |
| Card | `mat-card` (themed) | Done; shared record-section card later |
| Data Table | `DataTableComponent` | Done (no custom cell templates yet) |
| Form Element / Input / Combobox | Material outline fields + `.crm-form-shell` / `.crm-dialog-form` (§5.12) | Done |
| Tabs | Material tabs (themed) | Done |
| Modal / Prompt / Toast | `ConfirmDialogComponent`, Material dialog, `NotificationService` (snackbar) | Done |
| Spinner / Empty State | `LoadingService` strip + `EmptyStateComponent` | Done |
| Badge | `StatusBadgeComponent` | Done |
| Path | `StagePathComponent` | Exists; deal / approval adoption later |
| Activity Timeline / Feed / Chat | Custom composition (ADR-030) | Phase 5 |
| Agent / advisory strip | `AgentPanelComponent` (flag-off shell) | Done |
| Inline advisory chip + decision actions | `AdvisoryChipComponent`, `AdvisoryActionsComponent`, `DecisionAuditService` | Done (Lead, Opportunity, Quote) |

### 5.2 Shell

| Part | Spec |
| --- | --- |
| Global header | 52px, `surface`, 1px `line` bottom border, padding `0 md(12)`, column gap `md(12)`, utilities gap `xs(4)`, icon buttons `muted` → `brand` on hover |
| Search trigger | 32px, pill, `canvas` fill, `weak` text 13px, padding `0 md(12)`, gap `sm(8)`; hover border `line-strong`; focus: `surface` fill + `brand` border + focus shadow |
| Nav bar | 44px, `surface`, 1px `line` bottom, `shadow-card`, padding `0 lg(16)`, gap `lg(16)`; app name 18px / 600 |
| Nav tab | padding `0 md(12)`, 13px / 400 `muted`; 3px transparent top + bottom borders; hover `canvas` fill + `line-strong` underline; active `ink` 600 + `brand` underline |
| Drawer | 280px, `surface`, 1px `line` right; active link `brand-container` fill + `brand` text + 3px inset `brand` left bar |
| Content | `canvas` with `--crm-canvas-band` 240px at top; `.page-container` max 1400px, centered |

### 5.3 Page header

| Part | Page variant | Record variant |
| --- | --- | --- |
| Container | No chrome, margin-bottom `lg(16)` | `surface`, 1px `line`, radius `lg(20)`, `shadow-card` |
| Top padding | `xs(4) 0` | `lg(16) xl(24)` (≤ 768px: `md(12) lg(16)`) |
| Object icon | 32px, radius `md(8)`, glyph 20px | 48px, radius `md(8)`, glyph 28px |
| Icon fill | `brand` by default; `--success` `--warning` `--danger` `--info` `--accent` `--teal` `--neutral` modifiers | same |
| Breadcrumb | 12px `muted`, margin-bottom `sm(8)`, links `brand` | same |
| Object label | 13px `muted`, margin-bottom `xxs(2)` | same |
| Title | 18px / 700 `ink` | 22px / 600 (≤ 768px 20px, ≤ 480px 18px) |
| Identity gap / actions gap | `md(12)` / `sm(8)` | same |
| Highlights | — | margin-top `lg(16)`, padding-top `md(12)`, 1px `line` top; gap `md(12)` row × `xxl(32)` column; each item 112–240px wide, label 12px `muted`, value 14px `ink` |

### 5.4 List view and data table

| Part | Spec |
| --- | --- |
| List view card | `surface`, 1px `line`, radius `lg(20)`, `shadow-card`, `overflow: hidden` |
| Header | padding `lg(16) lg(16) 0`, gap `md(12)`; icon 32px (Accounts `brand`, Contacts `accent`, Leads `teal`, Opportunities `warning`; CPQ: Quotes `info`, Products `teal`, Price Books `neutral`, Product Bundles `accent`); title 18px / 700; subtitle 12px `muted` |
| Toolbar (filters) | padding `sm(8) lg(16) md(12)`, left padding aligned to title (`16 + 32 + 12 = 60px`); gap `sm(8)` × `lg(16)` |
| Table header | 32px, `neutral-container` fill, 12px / 600 `muted`, 1px `line` column separators |
| Table row | 36px, 13px `ink`, 1px `line` row border, hover `neutral-container` |
| Cell padding | `sm(8)` sides; first / last cell `lg(16)` outer side |
| Primary (record link) cell | `brand`; on clickable-row hover `brand-strong` + underline |
| Select / actions columns | 48px; action icon button 32px, `muted`; destructive menu item `danger` |
| Empty row | padding `xl(24) lg(16)`, 13px `muted` |

### 5.5 Buttons

All 32px high, pill, 13px / 600, padding `0 16px`, no uppercase, tracking 0.

| Variant | Markup | Rest | Hover |
| --- | --- | --- | --- |
| Brand | `mat-flat-button` | `brand` fill, `on-brand` text | `brand-strong` fill |
| Neutral | `mat-stroked-button` | `surface` fill, 1px `line-strong`, `brand` text | `neutral-container` fill |
| Tonal | `mat-tonal-button` | `brand-container` fill, `brand-strong` text | — |
| Text | `mat-button` | transparent, `brand` text | — |
| Destructive | `mat-flat-button color="warn"` or `.crm-button-destructive` | `danger` fill, `on-brand` text | — |

### 5.6 Form fields

Outlined Material fields: **32px** container (6px + 20px line + 6px, set with `mat.form-field-overrides` in `styles.scss`; selects use a 13px/20px trigger), radius `md(8)`, 13px input text `ink`, label `muted`, placeholder `weak`, subscript 12px. Outline `line-strong` → hover `weak` → focus `brand` (caret `brand`); error outline and text `danger`.

Form shell (`.crm-form-shell`): max 800px; section title 16px / 600, margin `lg(16) 0 sm(8)` (first: top 0); form row gap `md(12)`, margin-bottom `sm(8)`; sticky actions bar with `md(12)` gap, `md(12)` vertical padding, margin-top `lg(16)`, 1px `line` top border, `surface` fill.

### 5.7 Cards, tabs, dialog, toast

| Component | Spec |
| --- | --- |
| Card | radius `lg(20)`, `surface`, 1px `line`, `shadow-card`; title 16px / 700; subtitle 13px `muted` |
| Tabs | 13px / 600; active `ink` with 3px `brand` indicator (hover `brand-strong`); inactive `muted`; divider `line` |
| Dialog | radius `lg(20)`, `surface`; title 20px / 700 `ink`; body 13px `ink` |
| Menu | radius `md(8)`, `surface`, items 13px `ink`, icons `muted`, divider `line` |
| Toast (snackbar) | radius `md(8)`; default `ink` fill + white text; `.success-snackbar` `success` fill; `.error-snackbar` `danger` fill |
| Chip | radius `badge`, outline `line-strong`, label 12px `ink`, selected `brand-strong` |

### 5.8 Status badge

22px high, radius `badge`, horizontal padding `sm(8)`, 12px / 600 `ink` label, tone container fill, `inset 0 0 0 1px color-mix(in srgb, <tone ink> 35%, transparent)`, `white-space: nowrap`.

### 5.9 Stage path

Steps share the row equally, gap `xs(4)`, min height 36px, pill radius, 1px border, 13px text.

| State | Fill | Border | Text |
| --- | --- | --- | --- |
| Upcoming | `track` | `line` | `muted` |
| Completed | `success-container` | `success` | `success-strong` |
| Active | `brand` | `brand-strong` | `on-brand`, 600 |
| Lost / danger | `danger-container` | `danger` | `danger`, 600 |

### 5.10 Empty state

Centered column, gap `sm(8)`, padding `xxl(32) xl(24)` (≤ 600px `xl(24) lg(16)`), min height 240px. Icon 48px `weak` with `xs(4)` bottom margin; title 14px / 600 `ink`; message 13px `muted`, max 400px, line-height 1.5; action margin-top `md(12)`, min-width 120px.

### 5.11 Agent panel (advisory shell, flag-off)

| Part | Spec (target values; see §8 for current drift) |
| --- | --- |
| Container | max 520px, margin-bottom `md(12)`, `surface`, 1px dashed `line`, radius `md(8)`, `overflow: hidden` |
| Header | padding `md(12)`, gap `sm(8)`, 1px `line` bottom (none when collapsed), fill `brand` at 4% (`color-mix`) |
| Title | 14px / 600 `ink`; icon `brand` |
| Body | padding `md(12)`; state row gap `sm(8)`, 14px `muted` (error `danger`, warn `warning-ink`) |
| Evidence | margin-top `md(12)`, padding-top `sm(8)`, 1px `line` top; eyebrow 12px / 600 uppercase, tracking 0.04em, `muted`; list 13px `ink` |
| Actions | right-aligned, gap `sm(8)`, margin-top `md(12)`, padding-top `sm(8)`, 1px `line` top |
| States | loading · empty · error · ready · disabled · validation · collapsed; never auto-submits or mutates records |
| Labels | chip text "Advisory, not a decision"; default disabled copy "AI advice is not turned on for this area." |

**Inline advisory chip (`app-advisory-chip`).** Sits next to the field or action it advises on (lead score, deal
probability, quote Submit). Height 24px, `pill` radius, padding 0 `sm(8)`, 12px / 600; `brand` 8% fill, `brand` 40% border,
`brand-strong` text; icon `auto_awesome` 14px. Text: "Suggests: <label> <confidence>%"; a recorded decision adds
"· Accepted / Dismissed / Overridden". Below the per-area confidence threshold (default 0.6) it is muted
(`muted-container` fill, `line` border, `muted` text, 400) and reads "Low confidence: …". With the area's Jev flag off it
shows a static muted "AI advice off" chip. Clicking it expands and focuses the docked agent panel.

**Decision actions (`app-advisory-actions`).** Inside the panel under the advisory: Dismiss (text), Override (stroked),
Accept (flat), right-aligned, gap `sm(8)`, 1px `line` top. Override asks for a reason inline (no modal); the confirm button
stays disabled until the reason is non-blank. Once recorded, the buttons give way to a status line ("You accepted this
advisory"). Accepting never applies the advisory (ADR-015).

**Decision prompt (`app-advisory-prompt`).** An inline banner (not a modal) shown when a gated action is pressed while a
confident, undecided advisory disagrees with it: Qualify or Convert on a lead the score advisory rates level 0 or 1,
and Submit on a quote with an unreviewed approval tier advisory. `brand-container` fill, 1px `brand` 40% border with a
4px `brand` left rule, radius `md(8)`, padding `md(12)` `lg(16)`; heading 14px bold, message 13px with the
"Advisory, not a decision." label in `muted`; "Review advisory" (stroked) opens the panel, "<Action> anyway" (flat) runs
the action as asked. It never blocks and is never shown for a low-confidence advisory. Mark won has no advisory today, so
it never prompts.

**Confidence thresholds.** `ADVISORY_CONFIDENCE_THRESHOLDS` (injection token, keyed by area such as `lead-score`,
`approval-tier`) sets the per-area threshold; unset or out-of-range areas use 0.6. Below it a chip is muted and the
prompt is suppressed.

**Audit trail.** Client telemetry only (owner decision, 2026-12-05): `DecisionAuditService` keeps the last 200 entries in
`localStorage` (`crm.decisionAudit.v1`) and dispatches each as a `crm:decision-audit` window event. An entry holds record
type and id, area, advisory id (`model:rubric:computedAt`), suggested value, confidence, outcome, reason and time. `actor`
is null because the SPA holds no identity (ADR-016); no API call is made.

### 5.12 Dialog form

Every create / edit / reject dialog uses one pattern: global classes in `styles.scss` next to `.crm-form-shell`, no per-component layout CSS. Title (20px / 700 `ink`), radius `lg(20)` and 13px body come from `mat.dialog-overrides` (§5.7); width is set by the caller's `MatDialogConfig`, so the dialog content sets no `min-width`.

```html
<h2 mat-dialog-title>New price book</h2>
<mat-dialog-content>
  <p class="crm-dialog-form__intro">…</p>                                  <!-- optional -->
  <div class="error-banner crm-dialog-banner" role="alert">…</div>         <!-- optional -->
  <form class="crm-dialog-form">
    <mat-form-field appearance="outline">…</mat-form-field>
    <div class="crm-dialog-form__row"><mat-form-field …/><mat-form-field …/></div>
  </form>
</mat-dialog-content>
<mat-dialog-actions align="end" class="crm-dialog-actions">
  <button mat-button mat-dialog-close>Cancel</button>
  <button mat-flat-button>Create</button>                                  <!-- destructive: color="warn" -->
</mat-dialog-actions>
```

| Class | Spec |
| --- | --- |
| `.crm-dialog-form` | On the `<form>`: flex column, gap `xs(4)` (fields keep their subscript space); every outline field inside is `width: 100%` |
| `__row` | Field grid: flex, wrap, gap `md(12)`; each child `flex: 1 1 180px`, so two fields share a row and stack on narrow dialogs |
| `__toggles` | Slide-toggle / checkbox row: gap `xl(24)`, padding `sm(8) 0`, centred |
| `__section-title` | 16px / 600 `ink`, margin `md(12) 0 xs(4)` (first: top 0) |
| `__intro` | Lead sentence above the form: 13px `ink`, margin-bottom `md(12)` |
| `__meta` | Context line (e.g. "Group: …", "Status · ID"): 13px `muted`, margin-bottom `sm(8)` |
| `.error-line` | Inside the form: stacks several messages in one `mat-error` (signal forms) |
| `.crm-dialog-banner` | Server error banner: gap `sm(8)`, padding `sm(8) md(12)`, radius `md(8)`, 13px, `danger` on `danger-container`, margin-bottom `md(12)`; `--warning` (`warning-ink` on `warning-container`), `--success` (`success-ink` on `success-container`). Keep the legacy `error-banner` class beside it: UAT scripts select `.error-banner[role="alert"]` |
| `.crm-dialog-actions` | On `<mat-dialog-actions align="end">`: right-aligned; Material's 8px (`sm`) button gap. Cancel = `mat-button` (text) or `mat-stroked-button` (neutral); primary = `mat-flat-button` (brand, §5.5); destructive = `mat-flat-button color="warn"`. Never `mat-raised-button` (it renders as a white protected button, not brand) |

Component styles may keep only what the pattern cannot express (for example the monospace DRL editor in the rule dialog), and only with `var(--crm-*)` values.

---

## 6. Contrast matrix

WCAG 2.2 ratios for the pairs the UI uses. AA requires 4.5:1 for normal text and 3:1 for large text and non-text UI.

| Foreground | Background | Ratio | Verdict |
| --- | --- | --- | --- |
| ink `#181818` | surface `#ffffff` | 17.76 | Pass |
| ink `#181818` | canvas `#f3f3f3` | 16.00 | Pass |
| muted `#5c5c5c` | surface / canvas | 6.69 / 6.03 | Pass |
| muted `#5c5c5c` | canvas band top `#cfe9fe` | 5.33 | Pass |
| weak `#747474` | surface `#ffffff` | 4.67 | Pass |
| weak `#747474` | canvas `#f3f3f3` | **4.21** | **Fail for text** (search-trigger placeholder) |
| brand `#066afe` | surface `#ffffff` | 4.67 | Pass |
| on-brand `#ffffff` | brand `#066afe` | 4.67 | Pass |
| brand `#066afe` | brand-container `#eef4ff` | **4.23** | **Fail for text** (active drawer link) |
| brand-strong `#0250d9` | brand-container `#eef4ff` | 6.03 | Pass |
| brand `#066afe` | canvas band top `#cfe9fe` | 3.72 | Large text / non-text only |
| white | success `#2e844a` | 4.65 | Pass |
| white | danger `#ba0517` | 6.73 | Pass |
| white | info / accent / teal | 6.70 / 6.68 / 4.67 | Pass |
| white | warning `#dd7a01` | 3.06 | Icon glyphs only; never text |
| line-strong `#c9c9c9` | surface `#ffffff` | 1.66 | Below 3:1 non-text; matches SLDS, field labels carry meaning |

---

## 7. Do not use

| Instead of | Use |
| --- | --- |
| `color: #066afe` | `color: var(--crm-color-brand)` |
| Local `{ won: '#2e844a' }` maps | `CRM_STATUS_TONES.success` |
| `padding: 6px 14px` / `0.95rem` | Nearest scale step (`--crm-space-sm`, `--crm-font-size-md`) |
| `--crm-gradient-canvas` | `--crm-canvas-band` (the only defined name) |
| Orange or 2px focus outlines | Standard focus treatment (§3.6) |
| `--crm-color-warning` for text | `--crm-color-warning-ink` |
| `--crm-color-brand` text on `brand-container` | `--crm-color-brand-strong` |
| Detached detail headers | `PageHeaderComponent` record variant |
| Native `<select>` filter bars | Material outline field in the list-view toolbar |
| `--slds-*` / LWC markup | `--crm-*` tokens + Angular Material |

---

## 8. Known drift and review findings

Found while reviewing this contract against `main` on 2026-12-05. **Status:** D1–D7, D9 and D10 fixed in the Phase 2 drift PR (all 10 baselines updated, mostly for D10); D8 needs no code change. D2 settled on 16px (`lg`) for both the shell and the global `.page-container`.

| # | Where | Finding | Fix |
| --- | --- | --- | --- |
| D1 | `shell.component.ts` `.content` | References `--crm-gradient-canvas`, which is not defined; works only because the literal fallback matches `--crm-canvas-band`. | Use `var(--crm-canvas-band)`. |
| D2 | `shell.component.ts` vs `styles.scss` | Shell `.page-container` padding is `lg(16)` (`md(12)` on mobile); global `.page-container` and the previous version of this contract say `xl(24)`. The component style wins inside the shell. | Decide one value; this contract records **16px** as current behavior. |
| D3 | `agent-panel.component.ts` | Pre-retheme fallbacks (`#d8e0ed`, `#1b5fd1`, `#17254b`, `#52627b`, `16px` for `space-md`, `8px` for `radius-sm`); title `0.95rem`; chip `11px`. Rendered radius is now 4px, not the intended 8px. | Switch to `radius-md` and current fallbacks; title `--crm-font-size-md`; chip `--crm-font-size-xs`. |
| D4 | `sidebar.component.ts` | Fallbacks `16px` / `24px` for `space-md` / `space-lg` (old scale); nav-group label `0.7rem` (11.2px). | Update fallbacks; use `--crm-font-size-xs`. |
| D5 | Focus styles | Four treatments coexist: global 1px + 3px shadow, toolbar / nav 2px outline, data-table row 3px inset, stage path 3px. The `styles.scss` comment still says "3px solid". | Converge on §3.6; keep the inset variant only for clipped rows; update the comment. |
| D6 | Contrast | `weak` on `canvas` (4.21) for the search placeholder; `brand` on `brand-container` (4.23) for the active drawer link. | Placeholder `muted`; active link text `brand-strong`. |
| D7 | `stage-path.component.ts` | Off-scale `6px 14px` padding, `6px` gap, `999px` radius, weight 500. | `sm(8) lg(16)` (or `md(12)`), `--crm-radius-pill`, weight 400/600. |
| D8 | Status badge vs §4 | Label text is `ink`, not the tone ink; the tone ink is used only for the 35% border. Earlier wording implied tone-ink text. | Documented as-is in §4; no code change needed. |
| D10 | `styles.scss` `html, body` | The base `font-size` was set on `html` as well as `body`, so `rem` resolved against 13px: body text 10.56px, `xs` 9.75px, `lg` 16.25px. Found by Codex review on #1198. | Base size on `body` only; root stays 16px. |
| D9 | Type scale | 16px, 18px and 22px titles are literals in several components. | Add `--crm-font-size-xl` (16px) and `--crm-font-size-title` (18px) tokens. |

---

## 9. Acceptance by phase

### Phase 0: tokens and design note ✅

- [x] This design note exists
- [x] `:root` semantic tokens in CRM `styles.scss`
- [x] Dashboard consumes tokens for chrome / KPI accents / alerts
- [x] No LWC or full SLDS CSS dependency added

### Phase 1: shell and record header ✅

- [x] Shell surfaces `LoadingService` as a global progress strip
- [x] `PageHeaderComponent` supports optional `[breadcrumb]` and `[highlights]` slots (additive)
- [x] Account (organization) detail uses the shared record page header
- [x] Sidebar / shell chrome use `--crm-*` tokens; Accounts nav label matches the page title
- [x] Focus-visible treatment on interactive controls (Phase 0 global styles)

### Phase 2: CRM lists on DataTable ✅

- [x] `DataTableComponent` optional `rowActions` / `rowAction` / `rowActionsAriaLabel` / `visible` / `rowActionsDisabled` (additive; CPQ callers unchanged)
- [x] Contacts list uses shared `DataTable` + row menu (edit / delete)
- [x] Accounts (organizations) list uses shared `DataTable` + Material outline filters (`data-testid` preserved)
- [x] Leads list uses shared `DataTable` + status-gated row actions (tabs / priority filter kept)
- [x] Opportunities (deals) list uses shared `DataTable` + Material org / owner filters (`data-testid` preserved)
- [x] Status / stage maps + `StatusBadgeComponent` use `CRM_STATUS_TONES` / `--crm-*` tokens
- [x] CRM create / edit forms use shared `PageHeader` + `.crm-form-shell` (sticky actions)
- [x] Browser UAT of the four lists (`uat-crm-smoke.mjs` DataTable asserts)
  - Evidence: [DRG-751](https://linear.app/drgamtd-workspace/issue/DRG-751), main `1b17bc8f`, 2026-11-14 6:04 PM CT, attachment "DRG-751 uat-crm-smoke log (final run)": `PASS` for `organizations`, `contacts`, `leads`, `deals list shows app-data-table`.

### Phase 3: agent panel shell, flag-off ✅

- [x] `AgentPanelComponent` with loading / empty / error / ready / disabled / validation + collapse
- [x] Lead detail wraps score advisory in the agent panel (snackbar dismiss / acknowledge; no record mutation)
- [x] Deal detail shows a labelled disabled panel (probability out of scope per ADR-015)
- [x] Quote detail DRAFT tier suggestion uses the agent panel + tools slot (on demand; never auto-submits)
- [x] No `opencrm.jev.*.enabled` flips in this change
- [x] Playwright smoke: agent panel open / close and labelled disabled state
  - Evidence (live CRM): DRG-751 run (same as above): `PASS lead detail agent panel present + collapsible`, `PASS deal detail agent panel disabled + labelled`.
  - Evidence (`MOCKED_TRANSPORT_PROOF`, real Chromium `159.0.8154.6`, SHA `82800db8`, 2026-12-08, `frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=mock --port=4217`): `PASS P3-1` — Quote `DRAFT` (`/quotes/103`) panel expand/collapse + tools slot + advisory `Accept` (0 auto-submit calls), Lead detail (`/leads/201`) present + collapsible, Opportunity/Deal detail (`/deals/301`) labelled disabled (`"AI advice is not turned on for this area."`) + `"AI advice off"` chip, and explicit **absent** state (`0` panels) verified on Contact detail (`/contacts/401`) and non-`DRAFT` (`SENT`) Quote detail (`/quotes/102`). See [`docs/plans/drg-752-jev-advisory-uat-verification.md`](../plans/drg-752-jev-advisory-uat-verification.md).
  - Remaining live-stack gap: `LIVE_SERVICE_PROOF` (`--mode=live`) failed closed (HTTP `502` on `/api/v1/quotes`, `/api/v1/products`, `/api/v1/leads`) because live gateway + CPQ backend services are not booted on this host (`127.0.0.1:8081` left untouched per `AGENTS.md`). Quote `DRAFT` live-stack UAT remains pending a booted gateway + `quote-service`.

### Phase 4: CPQ sales workspace (Quote detail) ⚠️ code done, browser UAT open

- [x] Quote detail composes Page Header + cards (header / totals) + line-item table + inputs / comboboxes (edit) + Material tabs (Lines / Pricing / Documents) + toast (`NotificationService`)
- [x] `PageHeaderComponent` `[highlights]` shows Status, Total and ARR
- [x] Line items wrapped in `data-testid="quote-lines-table"`; bulk-select (select-all + per-row) only when `canEditLines()`, with "Remove selected" (`toggleLineSelection` / `toggleSelectAllLines` / `onRemoveSelectedLines`). Chosen over a `DataTableComponent` migration because it has no custom-cell-template slot for the inline row editor. Selection clears on reload.
- [x] `QuotesDetailComponent` coordinates a line-level dirty / error signal (`lineEditInvalid`, backed by `editFormInvalid` mirroring `editForm.statusChanges`) that disables Submit while an open line edit is invalid
- [x] Toast on successful Calculate / Submit / Send via `NotificationService`; failures stay on the inline `actionError` banner
- [x] UAT `data-testid`s preserved (`ramp-stale-banner`, `ramp-governance-banner`, `quote-more-actions`); documents / ramp / header-edit selectors unchanged, now scoped to their tab (Documents / Pricing / outside tabs)
- [x] `--crm-*` tokens only in new styles; no hardcoded hex added
- [x] No Jev flag flips; CPQ lifecycle actions (Calculate / Submit / Approve / Reject / Send / Accept / Expire / Cancel / Clone / Delete) unchanged and gated as before
- [x] Quote-service-down stays labelled via the error banner / Retry (no silent empty)
- [x] Vitest for quotes-detail Phase 4 green (`cpq-quotes` 167/167, 2026-11-12)
- [ ] Browser UAT of Quote detail tabs + bulk-select + toasts
  - `MOCKED_TRANSPORT_PROOF` PASS (real Chromium `159.0.8154.6`, SHA `82800db8`, 2026-12-08, `frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=mock --port=4217`, 6/6 journeys, 0 `pageerror`/console errors): `P4-1` (`PageHeader` highlights Status/Total/ARR + `Lines`/`Pricing`/`Documents` tabs), `P4-2` (`quote-lines-table` per-row + select-all + `"Remove selected"` + invalid inline line edit disables `Submit`, save re-enables `Submit`), `P4-3` (Calculate / Submit / Send toasts + HTTP `503` `.error-banner[role="alert"]` + Retry recovery), `JEV-1` (Catalog `"New Product"` create + reload `/catalog` search persistence), `COPY-1` (`"Opportunities"` copy). See [`docs/plans/drg-752-jev-advisory-uat-verification.md`](../plans/drg-752-jev-advisory-uat-verification.md).
  - **Open (`LIVE_SERVICE_PROOF` pending):** Checkbox stays unchecked until live gateway + `quote-service` + `product-service` are booted and exercised without mocks (`--mode=live` honestly failed closed with HTTP `502` on `82800db8`; `127.0.0.1:8081` untouched per `AGENTS.md`). Excluded from goal Done by `quote_service_full_cpq`. The DRG-751 log has no Quote detail tabs, bulk-select or toast check (`/quotes shell` loading is not that evidence).

**Follow-up (non-blocking; Jev `yes_with_followup`, conf 0.36):** add custom cell templates to `DataTableComponent`, then migrate quote lines off `quote-lines-table`.

### Phase 5: blueprint compositions ⏳ later

- [ ] Activity timeline / feed / chat / sales-stage path compositions (custom Angular; not assumed base components)

### 2026-12-05 retheme ⚠️ pending visual sign-off

- [x] Tokens remapped to §3 values; all prior token names still defined
- [x] Roboto link removed; system font stack; Material Icons kept
- [x] Material theme: custom `#066afe` primary palette, density `-2`, system overrides and component overrides (button, icon-button, card, form-field, tabs, table, paginator, chips, toolbar, sidenav, list, menu, dialog, snack-bar)
- [ ] Visual baselines committed under `frontend/e2e/visual/baselines/` and diff reviewed
- [ ] Owner sign-off on the rendered result

**Verification rule:** visual changes are verified by screenshot baselines (`frontend/e2e/visual`, see [`visual-gate.md`](visual-gate.md)) **and** owner sign-off. Unit tests and SCSS builds prove the theme compiles, not that it looks like SLDS 2.

---

## 10. Goal Definition of Done (Jev rubric)

Evaluated 2026-11-13 via `frontend/e2e/lib/decide.mjs` → OpenRouter `typesafe/jev-1.13` (raw judgement; no confidence gate). Criteria are scored `hard_gate` / `soft_gate` / `deferred` / `exclude`, with severities from `cosmetic_only` to `violates_explicit_hold_or_safety`.

**Done rule:** every hard gate needs current-state evidence before `UpdateGoal(complete)`. Deferred / excluded rows must not be used to shrink or inflate the bar.

| ID | Gate (conf) | Severity | Criterion | Current evidence |
| --- | --- | --- | --- | --- |
| `jev_flags_off` | hard (1.00) | hold / safety | No `opencrm.jev.*.enabled` flips; agent panel stays advisory-only | Phase 3, 4 |
| `design_contract_checkboxes` | hard (1.00) | blocks release | Phase 2–4 hard-gate boxes `[x]` only after evidence | This doc |
| `p4_quote_down_labelled` | hard (1.00) | blocks release | Quote-service-down stays labelled | Phase 4 + `MOCKED_TRANSPORT_PROOF` (`P4-3` 503 banner + Retry) |
| `uat_jev_local_green` | hard (1.00) | blocks release | `frontend/e2e/uat-jev-local.mjs` green without backend Jev flags | `MOCKED_TRANSPORT_PROOF` (`JEV-1` PASS); live `uat-jev-local.mjs` (`LIVE_SERVICE_PROOF`) pending booted gateway + CPQ stack |
| `p3_panel_playwright` | hard (0.97) | blocks release | Agent panel open / close + labelled empty / disabled / absent | Live CRM (DRG-751) + `MOCKED_TRANSPORT_PROOF` (`P3-1` incl. Quote `DRAFT` & absent states); live Quote `DRAFT` pending booted `quote-service` |
| `p4_pageheader_highlights` | hard (0.97) | blocks release | Quote header highlights for status + key totals | Phase 4 + `MOCKED_TRANSPORT_PROOF` (`P4-1`) |
| `no_lwc_slds_vendor` | hard (0.97) | blocks release | No LWC / SLDS CSS / `--slds-c-*` | Phase 0, retheme |
| `p2_list_browser_uat` | hard (0.96) | blocks release | Browser UAT of four DataTable lists | DRG-751 |
| `p4_dirty_gate` | hard (0.96) | blocks release | Dirty / line-error gates Submit; toast on Calculate / Submit / Send | Phase 4 (Vitest + `MOCKED_TRANSPORT_PROOF` `P4-2`/`P4-3`; live `quote-service` pending) |
| `p4_tabs` | hard (0.93) | blocks release | Quote tabs: lines / pricing-or-ramp / documents-or-approvals | Phase 4 (Vitest + `MOCKED_TRANSPORT_PROOF` `P4-1`; live `quote-service` pending) |
| `uat_crm_smoke_green` | hard (0.83) | blocks release | `frontend/e2e/uat-crm-smoke.mjs` green on live `:4200` | DRG-751 |
| `tdd_fix_loop` | hard (0.76) | blocks release | UAT / product failures fixed red→green or explicitly waived | Attest via `DOD_TDD_ATTESTED` |
| `p4_lines_datatable` | hard → satisfied via follow-up | blocks release¹ | `quote-lines-table` + bulk-select accepted; cell-template migration is a follow-up | Phase 4 |
| `p4_vitest_green` | hard (0.52)² | blocks release | Phase 4 quotes-detail Vitest green | 167/167 |
| `phase5_timeline` | deferred (0.92) | noticeable gap | Activity timeline / feed / chat / path | Later story |
| `quote_service_full_cpq` | exclude (0.88) | — | Full CPQ / quote-service lifecycle green | Not required |
| `commit_push_required` | exclude (0.76) | — | Commit / push | Not a gate |
| `p23_vitest_green` | exclude (0.32)² | — | Staged P2–3 Vitest stay-green | Keep green in practice |

¹ Originally hard at 0.75; 2026-11-13 re-ask returned `yes_with_followup`.
² Low gate confidence; treat `p4_vitest_green` as hard until waived.

Raw JSON: session artifact `/tmp/ui-crm-slds-dod-rubric-jev.json` (not committed).

### Completion validation (mandatory)

Before marking the goal complete, run after UAT + Vitest:

```bash
UAT_SMOKE_LOG=/tmp/uat-crm-smoke.log \
UAT_JEV_LOG=/tmp/uat-jev-local.log \
CPQ_QUOTES_TEST_LOG=/tmp/cpq-quotes-test.log \
DOD_TDD_ATTESTED=1 \
node scripts/verification/ui-crm-slds-goal-dod.mjs --with-jev
```

Exit `0` with `complete: true` is required. `UpdateGoal(complete)` is forbidden while any hard gate is a mechanical `FAIL`. Jev `WEAK` / `FAIL_JEV` on a mechanical pass is advisory. Report: `/tmp/ui-crm-slds-goal-dod-report.json`.

---

## 11. Changelog

| Date | Change |
| --- | --- |
| 2026-11-12 | Contract created; Phases 0–3 and Phase 4 code delivered |
| 2026-11-13 | Jev DoD rubric added |
| 2026-11-14 | DRG-751 UAT evidence recorded |
| 2026-12-05 | SLDS 2 Cosmos retheme: token values, Material overrides, visual-gate verification rule |
| 2026-12-05 | Drift D1–D7, D9 fixed; `--crm-font-size-xl` / `--crm-font-size-title` added |
| 2026-12-05 | Compact fields: form fields, selects and the search input at 32px |
| 2026-12-05 | Decisioning UX slice 2: inline decision prompt before Qualify / Convert / Submit; per-area confidence thresholds |
| 2026-12-05 | Decisioning UX slice 1: inline advisory chip, Accept / Dismiss / Override with reason, client-side decision audit trail; "Advisory, not a decision" label |
| 2026-12-05 | Restructured: agent rules (§2), exact token values (§3), status tone contrast (§4), component specs (§5), contrast matrix (§6), drift findings (§8), DoD evidence column (§10), HTML token companion |
| 2026-12-05 | §5.12 Dialog form: shared `.crm-dialog-form` / `.crm-dialog-banner` / `.crm-dialog-actions` classes; all 15 CPQ create / edit / reject dialogs migrated, per-dialog CSS and raw hex removed, primary actions `mat-flat-button` |
| 2026-12-08 | DRG-752: recorded real Chromium `MOCKED_TRANSPORT_PROOF` evidence (`frontend/e2e/uat-drg-752-phase4-jev.mjs`, 6/6 PASS on isolated port `4217`) under Phases 3–4 and §10 while keeping `LIVE_SERVICE_PROOF` / Phase 4 live checkbox honestly pending booted gateway + CPQ stack |
