import { CommandPaletteItem } from '@frontend/shared-ui';

export type NavGroup = 'CRM' | 'CPQ';

export interface NavItem {
  readonly id: string;
  readonly group: NavGroup;
  readonly label: string;
  readonly route: string;
  readonly icon: string;
  readonly keywords?: readonly string[];
  readonly paletteLabel?: string;
  /** Shown as a tab in the desktop navigation bar; the rest live under the "More" tab. */
  readonly primary?: boolean;
}

export const NAV_GROUPS: readonly NavGroup[] = ['CRM', 'CPQ'];

export const NAV_ITEMS: readonly NavItem[] = [
  {
    id: 'nav-dashboard',
    primary: true,
    group: 'CRM',
    label: 'Dashboard',
    route: '/dashboard',
    icon: 'dashboard',
    keywords: ['home', 'overview'],
  },
  {
    id: 'nav-accounts',
    primary: true,
    group: 'CRM',
    label: 'Accounts',
    route: '/organizations',
    icon: 'business',
    keywords: ['organizations', 'companies', 'customers'],
  },
  {
    id: 'nav-contacts',
    primary: true,
    group: 'CRM',
    label: 'Contacts',
    route: '/contacts',
    icon: 'people',
    keywords: ['people', 'person'],
  },
  {
    id: 'nav-leads',
    primary: true,
    group: 'CRM',
    label: 'Leads',
    route: '/leads',
    icon: 'leaderboard',
    keywords: ['prospects'],
  },
  {
    id: 'nav-opportunities',
    primary: true,
    group: 'CRM',
    label: 'Opportunities',
    route: '/deals',
    icon: 'handshake',
    keywords: ['deals', 'pipeline'],
  },
  {
    id: 'nav-crm-wizard',
    group: 'CRM',
    label: 'CRM Wizard',
    route: '/crm-wizard',
    icon: 'auto_awesome',
    keywords: ['wizard', 'lifecycle', 'suspect', 'prospect', 'lead', 'opportunity'],
  },
  {
    id: 'nav-cpq-wizard',
    group: 'CPQ',
    label: 'CPQ Wizard',
    route: '/cpq-wizard',
    icon: 'auto_awesome',
    keywords: ['wizard', 'quote', 'configure', 'price', 'approval', 'handoff'],
  },
  {
    id: 'nav-catalog',
    group: 'CPQ',
    label: 'Catalog',
    route: '/catalog',
    icon: 'inventory_2',
    keywords: ['products', 'sku'],
  },
  {
    id: 'nav-quotes',
    primary: true,
    group: 'CPQ',
    label: 'Quotes',
    route: '/quotes',
    icon: 'request_quote',
    keywords: ['proposals', 'cpq'],
  },
  {
    id: 'nav-approvals',
    primary: true,
    group: 'CPQ',
    label: 'Approvals',
    route: '/approvals',
    icon: 'fact_check',
    keywords: ['deal desk', 'inbox', 'review'],
  },
  {
    id: 'nav-contracts',
    primary: true,
    group: 'CPQ',
    label: 'Contracts',
    route: '/contracts',
    icon: 'description',
    keywords: ['agreements', 'subscriptions', 'renewals'],
  },
  {
    id: 'nav-assets',
    group: 'CPQ',
    label: 'Assets',
    route: '/assets',
    icon: 'devices',
    keywords: ['entitlements', 'installed base'],
  },
  {
    id: 'nav-price-books',
    group: 'CPQ',
    label: 'Price Books',
    route: '/price-books',
    icon: 'menu_book',
    keywords: ['pricing', 'pricebooks', 'lists'],
  },
  {
    id: 'nav-pricing-customers',
    group: 'CPQ',
    label: 'Pricing Customers',
    route: '/pricing-customers',
    icon: 'groups',
    keywords: ['customers', 'accounts', 'pricing'],
  },
  {
    id: 'nav-rule-sets',
    group: 'CPQ',
    label: 'Rule Sets',
    route: '/rule-sets',
    icon: 'rule',
    keywords: ['rules', 'pricing rules', 'configuration'],
  },
  {
    id: 'nav-product-bundles',
    group: 'CPQ',
    label: 'Bundles',
    paletteLabel: 'Product Bundles',
    route: '/product-bundles',
    icon: 'inventory',
    keywords: ['bundles', 'packages', 'options'],
  },
  {
    id: 'nav-pricing-simulator',
    group: 'CPQ',
    label: 'Pricing Simulator',
    route: '/pricing/simulator',
    icon: 'science',
    keywords: ['simulate', 'bulk', 'pricing'],
  },
];

/** Desktop navigation-bar tabs, in NAV_ITEMS order. */
export const PRIMARY_NAV_ITEMS: readonly NavItem[] = NAV_ITEMS.filter(
  (item) => item.primary,
);

/** Destinations listed under the navigation bar's "More" tab, in NAV_ITEMS order. */
export const MORE_NAV_ITEMS: readonly NavItem[] = NAV_ITEMS.filter(
  (item) => !item.primary,
);

export function buildNavPaletteCommands(
  items: readonly NavItem[] = NAV_ITEMS,
): CommandPaletteItem[] {
  return items.map((item) => ({
    id: item.id,
    label: item.paletteLabel ?? item.label,
    category: item.group,
    icon: item.icon,
    keywords: item.keywords ? [...item.keywords] : undefined,
    route: [item.route],
  }));
}
