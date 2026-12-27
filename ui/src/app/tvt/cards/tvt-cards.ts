// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.

// The choice between cards and table, kept in this browser. Cards unless the user chose the table.
const KEY = 'tvt-list-view';

export const cardsPreferred = (): boolean => {
  try {
    return localStorage.getItem(KEY) !== 'table';
  } catch {
    return true;
  }
};

export const preferCards = (cards: boolean): void => {
  try {
    localStorage.setItem(KEY, cards ? 'cards' : 'table');
  } catch {
    // storage is off: the choice lasts until the page is left
  }
};
