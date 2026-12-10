// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.

/**
 * Device access tokens in the UI (M3, docs/SECURITY.md "Device credentials"). Must match
 * org.tanuvintech.common.security.DeviceAccessTokens on the server.
 *
 * The server stores only a hash. It returns the plaintext only to the user who just set the token, until that
 * user closes the dialog that shows it (or 5 minutes pass); otherwise it returns a mask ("tvt-hidden:…") and
 * connection commands contain {@link DEVICE_TOKEN_PLACEHOLDER}.
 */
export const DEVICE_TOKEN_MASK_PREFIX = 'tvt-hidden:';
export const DEVICE_TOKEN_PLACEHOLDER = 'YOUR_ACCESS_TOKEN';
export const DEVICE_TOKEN_MIN_LENGTH = 16;
export const DEVICE_TOKEN_MAX_LENGTH = 256;

/** A plaintext token a user may choose, or the mask of the current token (meaning "keep it"). */
export const DEVICE_TOKEN_PATTERN = /^(tvt-hidden:[A-Za-z0-9_-]{1,8}|[A-Za-z0-9._~-]{16,256})$/;

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';

export const isMaskedDeviceToken = (value: string | null | undefined): boolean =>
  typeof value === 'string' && value.startsWith(DEVICE_TOKEN_MASK_PREFIX);

/** 24 characters from crypto.getRandomValues (CE used Math.random). */
export const generateDeviceToken = (length = 24): string => {
  const bytes = new Uint32Array(length);
  crypto.getRandomValues(bytes);
  let out = '';
  for (let i = 0; i < length; i++) {
    out += ALPHABET[bytes[i] % ALPHABET.length];
  }
  return out;
};
