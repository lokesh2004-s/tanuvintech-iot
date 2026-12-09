// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.

/**
 * Build-time branding (ARCHITECTURE.md §8, D10: no per-tenant white labeling).
 * Change the product name, logo and favicon here and in src/assets/tvt/ only.
 */
export const TVT_BRAND = {
  name: 'Tanuvintech',
  /** Logo with the product name, white, for dark toolbars (placeholder artwork). */
  logoTitle: 'assets/tvt/logo_title_white.svg',
  /** Square mark, white (placeholder artwork). */
  logo: 'assets/tvt/logo_white.svg',
  /** Favicon (placeholder artwork); index.html links it directly. */
  favicon: 'assets/tvt/favicon.svg',
  /**
   * Base for in-app help links. Tanuvintech documentation is not written yet; nginx serves a
   * placeholder page under /docs/ (deploy/nginx). Upstream documentation is never linked.
   */
  docsBaseUrl: '/docs'
} as const;
