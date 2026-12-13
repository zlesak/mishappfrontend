import {describe, expect, it} from 'vitest';
import type {Locator} from '@playwright/test';
import {submitSearch} from './quiz-helpers';

/**
 * Covers how `submitSearch` takes hold of a row of the listing before it presses "Hledat".
 *
 * It used to count the rows and then ask for the first one in a second call. Several filters search
 * on their own as soon as their value is committed (a date picker on Enter, for one), so a search can
 * already be on its way when the helper looks. When that search empties the list between the two
 * calls, Playwright's `elementHandle` waits for a row that never comes back, without a timeout of its
 * own, and the test dies on its overall limit (zlesak/mishappfrontend#108, SRC-015 on CI).
 */
describe('submitSearch', () => {

  /** A row as the fake page knows it: connected while it is part of the current list. */
  type Row = {isConnected: boolean; dispose: () => Promise<void>};

  /**
   * A stand-in for a listing with its toolbar. It follows Playwright's rules for the calls the
   * helper may make: `count` and `elementHandles` look once, `elementHandle` waits until a row
   * matches, and `waitForFunction` polls until its predicate holds or its timeout runs out.
   *
   * @param initialRows   how many rows the list shows when the helper starts
   * @param inFlight      a search sent before the helper started; its (empty) result lands right
   *                      after the helper's first look at the list
   * @param renderDelayMs how long the search behind "Hledat" takes to render its result
   */
  function fakeListing({initialRows, inFlight, renderDelayMs = 20}: {initialRows: number; inFlight: boolean; renderDelayMs?: number}) {
    let rows: Row[] = [];
    let renders = 0;
    const listeners: Array<() => void> = [];
    const render = (count: number) => {
      rows.forEach((row) => (row.isConnected = false));
      rows = Array.from({length: count}, () => ({isConnected: true, dispose: async () => undefined}));
      renders++;
      listeners.splice(0).forEach((listener) => listener());
    };
    render(initialRows);
    renders = 0;

    let looked = false;
    const look = () => {
      if (!looked && inFlight) {
        looked = true;
        // The answer to the earlier search arrives after this look has been answered.
        queueMicrotask(() => render(0));
      }
      looked = true;
    };

    const rowsLocator = {
      count: async () => {
        const count = rows.length;
        look();
        return count;
      },
      elementHandles: async () => {
        const snapshot = [...rows];
        look();
        return snapshot;
      },
      first: () => ({
        elementHandle: () =>
          new Promise<Row>((resolve) => {
            const attempt = () => (rows.length > 0 ? resolve(rows[0]) : listeners.push(attempt));
            attempt();
          }),
      }),
    };

    const page = {
      waitForFunction: (predicate: (row: Row) => boolean, row: Row, {timeout}: {timeout: number}) =>
        new Promise<void>((resolve, reject) => {
          const started = Date.now();
          const poll = () => {
            if (predicate(row)) return resolve();
            if (Date.now() - started > timeout) return reject(new Error('waitForFunction timed out'));
            setTimeout(poll, 5);
          };
          poll();
        }),
    };

    const scope = {
      getByRole: (role: string) => {
        if (role === 'list') return {first: () => ({getByRole: () => rowsLocator})};
        return {click: async () => void setTimeout(() => render(2), renderDelayMs)};
      },
      page: () => page,
    };

    return {scope: scope as unknown as Locator, renders: () => renders};
  }

  /** Fails instead of hanging: the bug made the helper wait forever. */
  async function settles(promise: Promise<void>, ms = 2_000): Promise<'settled' | 'hung'> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const hung = new Promise<'hung'>((resolve) => (timer = setTimeout(() => resolve('hung'), ms)));
    try {
      return await Promise.race([promise.then(() => 'settled' as const), hung]);
    } finally {
      clearTimeout(timer);
    }
  }

  it('does not hang when a search already on its way empties the list while the helper looks', async () => {
    const listing = fakeListing({initialRows: 2, inFlight: true});
    expect(await settles(submitSearch(listing.scope))).toBe('settled');
    // The search behind "Hledat" still ran and rendered.
    await expect.poll(() => listing.renders()).toBeGreaterThanOrEqual(2);
  });

  it('waits until the search behind "Hledat" has replaced the rows that were there', async () => {
    const listing = fakeListing({initialRows: 2, inFlight: false, renderDelayMs: 50});
    await submitSearch(listing.scope);
    expect(listing.renders()).toBe(1);
  });

  it('just presses "Hledat" when the list is empty to begin with', async () => {
    const listing = fakeListing({initialRows: 0, inFlight: false});
    expect(await settles(submitSearch(listing.scope))).toBe('settled');
  });
});
