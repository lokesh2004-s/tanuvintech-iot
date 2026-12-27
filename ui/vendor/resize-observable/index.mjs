// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE or from the npm package @nghedgehog/core.
import { Observable } from 'rxjs';

/**
 * Watches an element's size: calls onResize and emits on every change until unsubscribed. It never completes.
 */
export function resizeObservable(element, onResize) {
  return new Observable(subscriber => {
    const observer = new ResizeObserver(entries => {
      onResize?.();
      subscriber.next(entries);
    });
    observer.observe(element);
    return () => observer.disconnect();
  });
}
