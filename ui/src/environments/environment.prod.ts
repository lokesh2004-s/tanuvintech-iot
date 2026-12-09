// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech: product name from the Tanuvintech brand file.
import { TVT_BRAND } from '../app/tvt/brand';
export const environment = {
  appTitle: TVT_BRAND.name,
  production: true,
// @ts-ignore
  tbVersion: TB_VERSION,
// @ts-ignore
  supportedLangs: SUPPORTED_LANGS,
  defaultLang: 'en_US'
};
