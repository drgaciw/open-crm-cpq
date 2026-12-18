/**
 * Shared UAT suite helpers.
 *
 * Centralizes common list-search, row-menu, API-absence, string-normalization,
 * and negative-navigation primitives used across CRM and CPQ UAT suites.
 */
import { ApiCallError } from '../../lib/api.mjs';
import { goto } from '../../lib/browser.mjs';

/**
 * Build a boundary-safe RegExp for a run-unique record name so a numeric
 * counter suffix like `…-deal-3` never matches `…-deal-30`.
 *
 * @param {string} name
 * @returns {RegExp}
 */
export function named(name) {
  const escaped = String(name).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`${escaped}(?!\\d)`);
}

/**
 * Collapse consecutive whitespace into single spaces and trim both ends.
 *
 * @param {string | null | undefined} text
 * @returns {string}
 */
export function squash(text) {
  return String(text ?? '').replace(/\s+/g, ' ').trim();
}

/**
 * Locate the real `<input>` inside `<app-search-input>` by its exact accessible
 * name/placeholder.
 *
 * @param {import('playwright').Page} page
 * @param {string} placeholder
 * @returns {import('playwright').Locator}
 */
export function searchBox(page, placeholder) {
  return page.getByRole('textbox', { name: placeholder, exact: true });
}

function matchesSearchResponse(response, apiPath, query) {
  if (response.request().method() !== 'GET' || !response.ok()) return false;
  let url;
  try {
    url = new URL(response.url());
  } catch {
    return false;
  }
  const searchPath = `${apiPath.replace(/\/+$/, '')}/search`;
  if (url.pathname !== searchPath) return false;
  if (url.searchParams.has('q')) {
    return url.searchParams.get('q') === query;
  }
  if (url.search) {
    const encoded = encodeURIComponent(query);
    return response.url().includes(encoded) || Array.from(url.searchParams.values()).includes(query);
  }
  return true;
}

/**
 * Navigate to a list page, fill its search box (waiting for the matching
 * `GET <apiPath>/search` 2xx response when `apiPath` is provided), and return
 * the first visible row matching `matchText`.
 *
 * @param {import('playwright').Page} page
 * @param {object} options
 * @param {string} options.path App-relative list path.
 * @param {string} [options.apiPath] Backend resource base path (e.g. `/api/v1/organizations`). Omit for client-side search.
 * @param {string} options.searchPlaceholder Exact accessible name of the search textbox.
 * @param {string} options.query Search term to type.
 * @param {string | RegExp} [options.matchText] Text or RegExp to match on the row (defaults to `query`).
 * @param {boolean} [options.exactBoundary=false] When true and `matchText` is a string, wrap it in `named(matchText)`.
 * @param {(page: import('playwright').Page) => import('playwright').Locator} [options.rowLocator] Custom row locator factory (defaults to `page.getByRole('row')`).
 * @param {number} [options.timeout=10000] Timeout in ms for search response and row visibility.
 * @param {(page: import('playwright').Page, path: string) => Promise<void>} [options.gotoFn] Injectable navigation function for unit tests.
 * @returns {Promise<import('playwright').Locator>}
 */
export async function findRow(page, {
  path,
  apiPath,
  searchPlaceholder,
  query,
  matchText = query,
  exactBoundary = false,
  rowLocator,
  timeout = 10000,
  gotoFn = goto,
}) {
  await gotoFn(page, path);
  if (apiPath) {
    await Promise.all([
      page.waitForResponse((response) => matchesSearchResponse(response, apiPath, query), { timeout }),
      searchBox(page, searchPlaceholder).fill(query),
    ]);
  } else {
    await searchBox(page, searchPlaceholder).fill(query);
  }

  const hasText = matchText instanceof RegExp
    ? matchText
    : exactBoundary
      ? named(matchText)
      : matchText;
  const rows = rowLocator ? rowLocator(page) : page.getByRole('row');
  const row = rows.filter({ hasText }).first();
  await row.waitFor({ state: 'visible', timeout });
  return row;
}

/**
 * Return `true` when `GET <path>` answers 404, `false` when it succeeds, and
 * rethrow any other error.
 *
 * @param {{ get: (path: string) => Promise<unknown> }} api
 * @param {string} path
 * @returns {Promise<boolean>}
 */
export async function isGone(api, path) {
  try {
    await api.get(path);
    return false;
  } catch (error) {
    if (error instanceof ApiCallError && error.status === 404) return true;
    throw error;
  }
}

/**
 * Assert that `GET <path>` answers 404 after deletion, returning a short proof
 * string or throwing a clear Error if the record is still readable.
 *
 * @param {{ get: (path: string) => Promise<unknown> }} api
 * @param {string} path
 * @returns {Promise<string>}
 */
export async function expectGone(api, path) {
  if (await isGone(api, path)) return `GET ${path} -> 404`;
  throw new Error(`${path} is still readable through the API after delete`);
}

/**
 * Click a table row's action-menu trigger, wait for a menu item to become
 * visible, and return normalized item labels with leading Material icon
 * ligatures stripped.
 *
 * @param {import('playwright').Page} page
 * @param {import('playwright').Locator} row
 * @param {string} [triggerName] Exact accessible name of the menu button; falls back to the last button in `row`.
 * @returns {Promise<string[]>}
 */
export async function openRowMenu(page, row, triggerName) {
  const trigger = triggerName
    ? row.getByRole('button', { name: triggerName, exact: true })
    : row.getByRole('button').last();
  await trigger.click();
  const items = page.getByRole('menuitem');
  await items.first().waitFor({ state: 'visible' });
  return (await items.allInnerTexts()).map((t) => squash(t).replace(/^[a-z_]+\s+/, '').trim());
}

/**
 * Negative-assertion window verifying that no stray navigation leaves
 * `expectedPath` within `settleMs`.
 *
 * @param {import('playwright').Page} page
 * @param {string} expectedPath Expected `URL.pathname`.
 * @param {object} [options]
 * @param {number} [options.settleMs=500] Wait window in ms to give any stray navigation a chance to land.
 * @param {(message: string) => Error} [options.defectFn] Optional error factory (e.g. `defect` or `blocked`).
 * @returns {Promise<string>} The verified pathname.
 */
export async function assertNoNavigation(page, expectedPath, { settleMs = 500, defectFn } = {}) {
  await page.waitForTimeout(settleMs);
  const actualPath = new URL(page.url()).pathname;
  if (actualPath !== expectedPath) {
    const message = `expected to stay on ${expectedPath}, but navigated to ${actualPath}`;
    throw defectFn ? defectFn(message) : new Error(message);
  }
  return actualPath;
}
